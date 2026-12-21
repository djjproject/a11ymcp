#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

# Termux 온디바이스 전용 올인원 빌드 스크립트
# - 일반/CI 빌드(build_apk.sh)와 분리되어 있으며, 클론 직후 Termux에서 실행해도
#   필요 패키지 설치, android.jar 탐색, libtsnet.so / libllama_jni.so 자동 빌드까지 처리합니다.
# - 사용법:
#     bash build_apk_termux.sh                    # 기본: 자동 체크 + libllama_jni.so 포함
#     bash build_apk_termux.sh --no-llama         # 빠른 테스트용: libllama_jni.so 제외
#     bash build_apk_termux.sh --rebuild-llama    # libllama_jni.so 강제 재빌드 (Vulkan+OpenCL+CPU)
#     bash build_apk_termux.sh --rebuild-tsnet    # libtsnet.so 강제 재빌드
#     bash build_apk_termux.sh --install          # 빌드 후 ADB 연결 기기에 Full APK 설치
#     bash build_apk_termux.sh --no-setup         # pkg 자동 설치 생략
#     bash build_apk_termux.sh --jobs 2           # 네이티브 빌드 병렬 작업 수 (기본: 2, OOM 방지)

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs/arm64-v8a"
KEYSTORE="$BUILD_DIR/debug.keystore"
OUT_FULL="$BUILD_DIR/a11y-mcp-full.apk"
OUT_LITE="$BUILD_DIR/a11y-mcp-lite.apk"
OUT_DEBUG="$BUILD_DIR/a11y-mcp-debug.apk"
LLAMA_CACHE_DIR="${LLAMA_CACHE_DIR:-$HOME/.cache/a11ymcp_llama}"
TERMUX_PREFIX="${PREFIX:-/data/data/com.termux/files/usr}"

INCLUDE_LLAMA="${INCLUDE_LLAMA:-1}"
INSTALL_FULL=0
AUTO_SETUP=1
REBUILD_LLAMA=0
REBUILD_TSNET=0
BUILD_JOBS="${BUILD_JOBS:-2}"

while [ $# -gt 0 ]; do
  case "$1" in
    --no-llama) INCLUDE_LLAMA=0 ;;
    --with-llama) INCLUDE_LLAMA=1 ;;
    --rebuild-llama) INCLUDE_LLAMA=1; REBUILD_LLAMA=1 ;;
    --rebuild-tsnet) REBUILD_TSNET=1 ;;
    --install) INSTALL_FULL=1 ;;
    --no-setup) AUTO_SETUP=0 ;;
    --jobs)
      shift
      if [ $# -eq 0 ] || ! [[ "$1" =~ ^[0-9]+$ ]] || [ "$1" -lt 1 ]; then
        echo "ERROR: --jobs requires a positive integer" >&2
        exit 1
      fi
      BUILD_JOBS="$1"
      ;;
    -h|--help)
      cat <<'EOF'
Usage: bash build_apk_termux.sh [options]
  --with-llama       Include libllama_jni.so (default)
  --no-llama         Exclude libllama_jni.so (faster APK repack)
  --rebuild-llama    Force rebuild libllama_jni.so (Vulkan + OpenCL + CPU)
  --rebuild-tsnet    Force rebuild libtsnet.so via Go
  --install          Install signed Full APK via adb after build
  --no-setup         Skip automatic pkg install checks
  --jobs N           Parallel jobs for cmake --build (default: 2)
Env: INCLUDE_LLAMA=1|0, APP_VERSION_NAME, APP_VERSION_CODE, ANDROID_JAR, LLAMA_CACHE_DIR, BUILD_JOBS
EOF
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
  shift
done

case "$(printf '%s' "$INCLUDE_LLAMA" | tr '[:upper:]' '[:lower:]')" in
  0|false|no|off) INCLUDE_LLAMA=0 ;;
  *) INCLUDE_LLAMA=1 ;;
esac

ensure_termux_pkgs() {
  local need=()
  local check_list=(
    "aapt2:aapt2"
    "d8:d8"
    "apksigner:apksigner"
    "javac:openjdk-17"
    "python3:python"
    "git:git"
  )
  if [ "$INSTALL_FULL" -eq 1 ]; then
    check_list+=("adb:android-tools")
  fi
  if [ "$REBUILD_TSNET" -eq 1 ] || [ ! -f "$JNI_DIR/libtsnet.so" ]; then
    check_list+=("go:golang" "clang:clang")
  fi
  if [ "$INCLUDE_LLAMA" -eq 1 ] && { [ "$REBUILD_LLAMA" -eq 1 ] || [ ! -f "$JNI_DIR/libllama_jni.so" ]; }; then
    check_list+=(
      "clang++:clang"
      "cmake:cmake"
      "ninja:ninja"
      "glslc:shaderc"
    )
  fi

  local item cmd pkg
  for item in "${check_list[@]}"; do
    cmd="${item%%:*}"
    pkg="${item#*:}"
    if ! command -v "$cmd" >/dev/null 2>&1; then
      case " ${need[*]} " in
        *" $pkg "*) ;;
        *) need+=("$pkg") ;;
      esac
    fi
  done

  if [ "$INCLUDE_LLAMA" -eq 1 ] && { [ "$REBUILD_LLAMA" -eq 1 ] || [ ! -f "$JNI_DIR/libllama_jni.so" ]; }; then
    if [ ! -d "$TERMUX_PREFIX/include/vulkan" ]; then
      case " ${need[*]} " in *" vulkan-headers "*) ;; *) need+=("vulkan-headers") ;; esac
    fi
    if [ -f /vendor/lib64/libOpenCL.so ] && [ ! -d "$TERMUX_PREFIX/include/CL" ]; then
      case " ${need[*]} " in *" opencl-headers "*) ;; *) need+=("opencl-headers") ;; esac
    fi
  fi

  if [ "${#need[@]}" -eq 0 ]; then
    echo "[Setup] All required Termux tools are installed."
    return 0
  fi

  if [ "$AUTO_SETUP" -eq 0 ]; then
    echo "ERROR: Missing Termux packages: ${need[*]}" >&2
    echo "Run: pkg install -y ${need[*]}" >&2
    exit 1
  fi

  if ! command -v pkg >/dev/null 2>&1; then
    echo "ERROR: 'pkg' not found. Please install manually: ${need[*]}" >&2
    exit 1
  fi

  echo "[Setup] Installing missing Termux packages: ${need[*]}"
  pkg install -y "${need[@]}"
}

find_android_jar() {
  local candidates=()
  [ -n "${ANDROID_JAR:-}" ] && candidates+=("$ANDROID_JAR")
  [ -n "${ANDROID_HOME:-}" ] && candidates+=("$ANDROID_HOME/platforms/android-34/android.jar")
  [ -n "${ANDROID_SDK_ROOT:-}" ] && candidates+=("$ANDROID_SDK_ROOT/platforms/android-34/android.jar")
  candidates+=(
    "$TERMUX_PREFIX/var/lib/proot-distro/containers/debian/rootfs/root/android-sdk/platforms/android-34/android.jar"
    "$TERMUX_PREFIX/share/android-sdk/platforms/android-34/android.jar"
    "$HOME/android-sdk/platforms/android-34/android.jar"
    "$HOME/Android/Sdk/platforms/android-34/android.jar"
  )

  local p
  for p in "${candidates[@]}"; do
    if [ -n "$p" ] && [ -f "$p" ]; then
      ANDROID_JAR="$p"
      return 0
    fi
  done

  echo "ERROR: android.jar (API 34) not found." >&2
  echo "Set ANDROID_JAR=/path/to/platforms/android-34/android.jar or install Android SDK platform 34." >&2
  exit 1
}

build_tsnet_if_needed() {
  mkdir -p "$JNI_DIR"
  if [ "$REBUILD_TSNET" -eq 0 ] && [ -f "$JNI_DIR/libtsnet.so" ]; then
    return 0
  fi
  echo "[Native] Building libtsnet.so (arm64-v8a) via Termux Go..."
  (
    cd "$ROOT_DIR/tsnet_jni"
    CGO_ENABLED=1 \
    GOOS=android \
    GOARCH=arm64 \
    CC="$(command -v clang)" \
    CGO_LDFLAGS="-llog" \
    go build -buildmode=c-shared -trimpath -ldflags="-s -w" \
      -o "$JNI_DIR/libtsnet.so" .
  )
  ls -lh "$JNI_DIR/libtsnet.so"
}

build_llama_if_needed() {
  if [ "$INCLUDE_LLAMA" -eq 0 ]; then
    return 0
  fi
  mkdir -p "$JNI_DIR"
  if [ "$REBUILD_LLAMA" -eq 0 ] && [ -f "$JNI_DIR/libllama_jni.so" ]; then
    # Ensure libc++_shared.so is present if this libllama_jni.so depends on it
    if readelf -d "$JNI_DIR/libllama_jni.so" 2>/dev/null | grep -q "libc++_shared.so"; then
      if [ ! -f "$JNI_DIR/libc++_shared.so" ] && [ -f "$TERMUX_PREFIX/lib/libc++_shared.so" ]; then
        cp "$TERMUX_PREFIX/lib/libc++_shared.so" "$JNI_DIR/libc++_shared.so"
      fi
    fi
    return 0
  fi

  local llama_src="$LLAMA_CACHE_DIR/llama.cpp"
  local llama_build="$LLAMA_CACHE_DIR/build"
  mkdir -p "$LLAMA_CACHE_DIR" "$llama_build"

  if [ ! -d "$llama_src/.git" ]; then
    echo "[Native] Cloning llama.cpp into $llama_src..."
    git clone --depth 1 https://github.com/ggml-org/llama.cpp.git "$llama_src"
  fi

  local vk_lib="/system/lib64/libvulkan.so"
  if [ ! -f "$vk_lib" ]; then
    echo "ERROR: $vk_lib not found; cannot build Vulkan backend." >&2
    exit 1
  fi

  local opencl_args=("-DGGML_OPENCL=OFF")
  if [ -f /vendor/lib64/libOpenCL.so ] && grep -q "libOpenCL.so" /vendor/etc/public.libraries*.txt 2>/dev/null && [ -d "$TERMUX_PREFIX/include/CL" ]; then
    echo "[Native] OpenCL public library detected -> enabling GGML_OPENCL=ON (generic OpenCL 3.0 kernels)"
    opencl_args=(
      "-DGGML_OPENCL=ON"
      "-DGGML_OPENCL_EMBED_KERNELS=ON"
      "-DGGML_OPENCL_USE_ADRENO_KERNELS=OFF"
      "-DGGML_OPENCL_USE_ADRENO_BIN_KERNELS=OFF"
      "-DGGML_OPENCL_ADRENO_BIN_KERNELS_FETCH=OFF"
      "-DGGML_OPENCL_TARGET_VERSION=300"
      "-DOpenCL_INCLUDE_DIR=$TERMUX_PREFIX/include"
      "-DOpenCL_LIBRARY=/vendor/lib64/libOpenCL.so"
    )
  else
    echo "[Native] OpenCL public library not detected -> building Vulkan+CPU only"
  fi

  echo "[Native] Configuring llama_jni (jobs=${BUILD_JOBS})..."
  cmake -S "$ROOT_DIR/llama_jni" -B "$llama_build" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
    -DLLAMA_CPP_DIR="$llama_src" \
    -DGGML_VULKAN=ON \
    -DVulkan_INCLUDE_DIR="$TERMUX_PREFIX/include" \
    -DVulkan_LIBRARY="$vk_lib" \
    -DVulkan_GLSLC_EXECUTABLE="$(command -v glslc)" \
    "${opencl_args[@]}" \
    -DCMAKE_C_FLAGS="-march=armv8.2-a+dotprod+fp16 -fPIC" \
    -DCMAKE_CXX_FLAGS="-march=armv8.2-a+dotprod+fp16 -fPIC"

  echo "[Native] Building libllama_jni.so (jobs=${BUILD_JOBS}, OOM-safe)..."
  cmake --build "$llama_build" --target llama_jni -j"$BUILD_JOBS"

  cp "$llama_build/libllama_jni.so" "$JNI_DIR/libllama_jni.so"
  if command -v llvm-strip >/dev/null 2>&1; then
    llvm-strip --strip-unneeded "$JNI_DIR/libllama_jni.so" || true
  fi
  if readelf -d "$JNI_DIR/libllama_jni.so" 2>/dev/null | grep -q "libc++_shared.so"; then
    cp "$TERMUX_PREFIX/lib/libc++_shared.so" "$JNI_DIR/libc++_shared.so"
  fi
  ls -lh "$JNI_DIR/libllama_jni.so"
}

ensure_termux_pkgs
find_android_jar
build_tsnet_if_needed
build_llama_if_needed

rm -rf "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$BUILD_DIR/res.zip" \
  "$BUILD_DIR/unsigned-full.apk" "$BUILD_DIR/unsigned-lite.apk"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

VERSION_NAME="${APP_VERSION_NAME:-}"
if [ -z "$VERSION_NAME" ] && [ -f "$ROOT_DIR/VERSION" ]; then
  VERSION_NAME="$(tr -d '[:space:]' < "$ROOT_DIR/VERSION")"
fi
if [ -z "$VERSION_NAME" ]; then
  VERSION_NAME="$(git -C "$ROOT_DIR" describe --tags --always 2>/dev/null | sed 's/^v//' || echo '1.0.0')"
fi

if [ -n "${APP_VERSION_CODE:-}" ]; then
  VERSION_CODE="$APP_VERSION_CODE"
else
  COMMIT_COUNT="$(git -C "$ROOT_DIR" rev-list --count HEAD 2>/dev/null || echo 1)"
  VERSION_CODE=$(( COMMIT_COUNT + 100 ))
fi

echo "[Termux Build] Version: ${VERSION_NAME} (Lite: ${VERSION_NAME}-lite), versionCode=${VERSION_CODE}, includeLlama=${INCLUDE_LLAMA}"
echo "[Termux Build] ANDROID_JAR=$ANDROID_JAR"

echo "[1/6] aapt2 compile..."
aapt2 compile --dir "$ROOT_DIR/app/src/main/res" -o "$BUILD_DIR/res.zip"

echo "[2/6] aapt2 link (full & lite)..."
aapt2 link -I "$ANDROID_JAR" \
  --manifest "$ROOT_DIR/app/src/main/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "$VERSION_NAME" \
  -o "$BUILD_DIR/unsigned-full.apk" \
  "$BUILD_DIR/res.zip"

aapt2 link -I "$ANDROID_JAR" \
  --manifest "$ROOT_DIR/app/src/main/AndroidManifest.lite.xml" \
  --rename-manifest-package com.djjproject.a11ymcplite \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code "$VERSION_CODE" \
  --version-name "${VERSION_NAME}-lite" \
  -o "$BUILD_DIR/unsigned-lite.apk" \
  "$BUILD_DIR/res.zip"

echo "[3/6] javac..."
JAVA_SRCS=$(find "$ROOT_DIR/app/src/main/java" "$BUILD_DIR/gen" -name "*.java")
LIBS_CP=$(find "$ROOT_DIR/libs" -name "*.jar" 2>/dev/null | tr '\n' ':')
javac --release 17 -cp "${ANDROID_JAR}:${LIBS_CP}" -d "$BUILD_DIR/classes" $JAVA_SRCS

echo "[4/6] d8..."
CLASS_FILES=$(find "$BUILD_DIR/classes" -name "*.class")
LIBS_JARS=$(find "$ROOT_DIR/libs" -name "*.jar" 2>/dev/null | tr '\n' ' ')
d8 --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" $CLASS_FILES $LIBS_JARS

echo "[5/6] package dex & native libs..."
python3 - "$BUILD_DIR/unsigned-full.apk" "$BUILD_DIR/unsigned-lite.apk" "$BUILD_DIR/dex/classes.dex" "$JNI_DIR/libtsnet.so" "$INCLUDE_LLAMA" <<'PY'
import os, sys, zipfile
full_apk, lite_apk, dex_path, so_path, inc_llama_str = sys.argv[1:6]
include_llama = inc_llama_str == "1"
so_dir = os.path.dirname(so_path)
if include_llama and not os.path.exists(os.path.join(so_dir, "libllama_jni.so")):
    print(f"  WARN: libllama_jni.so not found in {so_dir} (local LLM disabled in this build)")
for apk_path in (full_apk, lite_apk):
    with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(dex_path, "classes.dex")
        if not os.path.exists(so_path):
            raise SystemExit(f"ERROR: Native library missing: {so_path}")
        zf.write(so_path, "lib/arm64-v8a/libtsnet.so")
        for extra in sorted(os.listdir(so_dir)):
            if not extra.endswith(".so") or extra == "libtsnet.so":
                continue
            if extra in ("libllama_jni.so", "libc++_shared.so") and not include_llama:
                continue
            zf.write(os.path.join(so_dir, extra), f"lib/arm64-v8a/{extra}")
print(f"  Packaged native libs (include_llama={include_llama})")
PY

echo "[6/6] apksigner (full & lite)..."
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_FULL" "$BUILD_DIR/unsigned-full.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_LITE" "$BUILD_DIR/unsigned-lite.apk"

apksigner verify "$OUT_FULL"
apksigner verify "$OUT_LITE"

cp "$OUT_FULL" "$OUT_DEBUG"
cp "$OUT_FULL" "$ROOT_DIR/a11ymcp-full.apk"
cp "$OUT_LITE" "$ROOT_DIR/a11ymcp-lite.apk"
cp "$OUT_FULL" "$ROOT_DIR/a11ymcp.apk"

echo "Built signed Full APK: $OUT_FULL (and $ROOT_DIR/a11ymcp-full.apk)"
echo "Built signed Lite APK: $OUT_LITE (and $ROOT_DIR/a11ymcp-lite.apk)"

if [ "$INSTALL_FULL" -eq 1 ]; then
  DEV="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
  if [ -z "$DEV" ]; then
    adb connect 127.0.0.1:5555 >/dev/null 2>&1 || true
    DEV="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
  fi
  if [ -n "$DEV" ]; then
    echo "Installing Full APK to $DEV..."
    adb -s "$DEV" install -r "$ROOT_DIR/a11ymcp-full.apk"
  else
    echo "WARN: No ADB device found; skipped install." >&2
  fi
fi

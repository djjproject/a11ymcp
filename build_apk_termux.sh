#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

# Termux 온디바이스 전용 빌드 스크립트
# - 일반/CI 빌드(build_apk.sh)와 분리해 Termux 환경변수, versionCode(+100), libllama_jni.so 포함/미포함 옵션을 제공합니다.
# - 사용법:
#     bash build_apk_termux.sh                # 기본: libllama_jni.so 포함
#     bash build_apk_termux.sh --no-llama     # 빠른 테스트용: libllama_jni.so 제외
#     INCLUDE_LLAMA=0 bash build_apk_termux.sh

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
ANDROID_JAR="${ANDROID_JAR:-/data/data/com.termux/files/usr/var/lib/proot-distro/containers/debian/rootfs/root/android-sdk/platforms/android-34/android.jar}"
KEYSTORE="$BUILD_DIR/debug.keystore"
OUT_FULL="$BUILD_DIR/a11y-mcp-full.apk"
OUT_LITE="$BUILD_DIR/a11y-mcp-lite.apk"
OUT_DEBUG="$BUILD_DIR/a11y-mcp-debug.apk"

INCLUDE_LLAMA="${INCLUDE_LLAMA:-1}"
INSTALL_FULL=0
for arg in "$@"; do
  case "$arg" in
    --no-llama) INCLUDE_LLAMA=0 ;;
    --with-llama) INCLUDE_LLAMA=1 ;;
    --install) INSTALL_FULL=1 ;;
    -h|--help)
      echo "Usage: bash build_apk_termux.sh [--with-llama | --no-llama] [--install]"
      echo "  Env: INCLUDE_LLAMA=1|0 (default: 1), APP_VERSION_NAME, APP_VERSION_CODE, ANDROID_JAR"
      exit 0
      ;;
    *)
      echo "Unknown option: $arg" >&2
      exit 1
      ;;
  esac
done
case "$(printf '%s' "$INCLUDE_LLAMA" | tr '[:upper:]' '[:lower:]')" in
  0|false|no|off) INCLUDE_LLAMA=0 ;;
  *) INCLUDE_LLAMA=1 ;;
esac

if [ ! -f "$ANDROID_JAR" ]; then
  echo "android.jar not found at $ANDROID_JAR" >&2
  exit 1
fi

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
python3 - "$BUILD_DIR/unsigned-full.apk" "$BUILD_DIR/unsigned-lite.apk" "$BUILD_DIR/dex/classes.dex" "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a/libtsnet.so" "$INCLUDE_LLAMA" <<'PY'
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
            if extra == "libllama_jni.so" and not include_llama:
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

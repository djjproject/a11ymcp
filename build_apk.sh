#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
ANDROID_JAR="${ANDROID_JAR:-/data/data/com.termux/files/usr/var/lib/proot-distro/containers/debian/rootfs/root/android-sdk/platforms/android-34/android.jar}"
KEYSTORE="$BUILD_DIR/debug.keystore"
OUT_FULL="$BUILD_DIR/a11y-mcp-full.apk"
OUT_LITE="$BUILD_DIR/a11y-mcp-lite.apk"
OUT_DEBUG="$BUILD_DIR/a11y-mcp-debug.apk"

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
COMMIT_COUNT="$(git -C "$ROOT_DIR" rev-list --count HEAD 2>/dev/null || echo 1)"
VERSION_CODE="${APP_VERSION_CODE:-$((COMMIT_COUNT + 220))}"
echo "Version: ${VERSION_NAME} (Lite: ${VERSION_NAME}-lite), versionCode=${VERSION_CODE}"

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
python3 - "$BUILD_DIR/unsigned-full.apk" "$BUILD_DIR/unsigned-lite.apk" "$BUILD_DIR/dex/classes.dex" "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a/libtsnet.so" <<'PY'
import os, sys, zipfile
full_apk, lite_apk, dex_path, so_path = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
for apk_path in (full_apk, lite_apk):
    with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
        zf.write(dex_path, "classes.dex")
        if not os.path.exists(so_path):
            raise SystemExit(f"ERROR: Native library missing: {so_path}")
        zf.write(so_path, "lib/arm64-v8a/libtsnet.so")
        so_dir = os.path.dirname(so_path)
        for extra in sorted(os.listdir(so_dir)):
            if extra.endswith(".so") and extra != "libtsnet.so":
                zf.write(os.path.join(so_dir, extra), f"lib/arm64-v8a/{extra}")
PY

echo "[6/6] apksigner (full & lite)..."
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_FULL" "$BUILD_DIR/unsigned-full.apk"
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_LITE" "$BUILD_DIR/unsigned-lite.apk"

cp "$OUT_FULL" "$OUT_DEBUG"
cp "$OUT_FULL" "$ROOT_DIR/a11ymcp-full.apk"
cp "$OUT_LITE" "$ROOT_DIR/a11ymcp-lite.apk"
cp "$OUT_FULL" "$ROOT_DIR/a11ymcp.apk"

echo "Built signed Full APK: $OUT_FULL (and $ROOT_DIR/a11ymcp-full.apk)"
echo "Built signed Lite APK: $OUT_LITE (and $ROOT_DIR/a11ymcp-lite.apk)"

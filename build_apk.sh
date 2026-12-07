#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
ANDROID_JAR="${ANDROID_JAR:-/data/data/com.termux/files/usr/var/lib/proot-distro/containers/debian/rootfs/root/android-sdk/platforms/android-34/android.jar}"
KEYSTORE="$BUILD_DIR/debug.keystore"
OUT_APK="$BUILD_DIR/a11y-mcp-debug.apk"

if [ ! -f "$ANDROID_JAR" ]; then
  echo "android.jar not found at $ANDROID_JAR" >&2
  exit 1
fi

rm -rf "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$BUILD_DIR/res.zip" "$BUILD_DIR/unsigned.apk"
mkdir -p "$BUILD_DIR/gen" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v -keystore "$KEYSTORE" -storepass android -alias androiddebugkey \
    -keypass android -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi

echo "[1/5] aapt2 compile..."
aapt2 compile --dir "$ROOT_DIR/app/src/main/res" -o "$BUILD_DIR/res.zip"

echo "[2/5] aapt2 link..."
aapt2 link -I "$ANDROID_JAR" \
  --manifest "$ROOT_DIR/app/src/main/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 1 \
  --version-name 1.0.0 \
  -o "$BUILD_DIR/unsigned.apk" \
  "$BUILD_DIR/res.zip"

echo "[3/5] javac..."
JAVA_SRCS=$(find "$ROOT_DIR/app/src/main/java" "$BUILD_DIR/gen" -name "*.java")
LIBS_CP=$(find "$ROOT_DIR/libs" -name "*.jar" 2>/dev/null | tr '\n' ':')
javac --release 17 -cp "${ANDROID_JAR}:${LIBS_CP}" -d "$BUILD_DIR/classes" $JAVA_SRCS

echo "[4/5] d8..."
CLASS_FILES=$(find "$BUILD_DIR/classes" -name "*.class")
LIBS_JARS=$(find "$ROOT_DIR/libs" -name "*.jar" 2>/dev/null | tr '\n' ' ')
d8 --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD_DIR/dex" $CLASS_FILES $LIBS_JARS

echo "[5/5] package & apksigner..."
python3 - "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/dex/classes.dex" "$ROOT_DIR/app/src/main/jniLibs/arm64-v8a/libtsnet.so" <<'PY'
import os, sys, zipfile
apk_path, dex_path, so_path = sys.argv[1], sys.argv[2], sys.argv[3]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, "classes.dex")
    if os.path.exists(so_path):
        zf.write(so_path, "lib/arm64-v8a/libtsnet.so")
PY

apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
  --out "$OUT_APK" "$BUILD_DIR/unsigned.apk"

echo "Built signed APK: $OUT_APK"

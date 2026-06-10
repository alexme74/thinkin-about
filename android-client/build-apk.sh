#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}}"
ANDROID_JAR="$SDK_ROOT/platforms/android-36/android.jar"
BUILD_TOOLS="$SDK_ROOT/build-tools/36.0.0"
KEYSTORE="$ROOT_DIR/debug.keystore"
DEFAULT_SERVER_URL="${DEFAULT_SERVER_URL:-http://10.0.2.2:8080}"

if [ ! -f "$ANDROID_JAR" ]; then
  echo "Missing Android platform: $ANDROID_JAR" >&2
  exit 1
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/compiled" "$BUILD_DIR/gen" "$BUILD_DIR/generated-buildconfig/com/thinkinabout" "$BUILD_DIR/classes" "$BUILD_DIR/dex"

cat > "$BUILD_DIR/generated-buildconfig/com/thinkinabout/BuildConfig.java" <<EOF
package com.thinkinabout;

public final class BuildConfig {
    public static final String DEFAULT_SERVER_URL = "$DEFAULT_SERVER_URL";

    private BuildConfig() {
    }
}
EOF

"$BUILD_TOOLS/aapt2" compile --dir "$ROOT_DIR/src/main/res" -o "$BUILD_DIR/compiled/resources.zip"
"$BUILD_TOOLS/aapt2" link \
  -o "$BUILD_DIR/ThinkinAbout-unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$ROOT_DIR/AndroidManifest.xml" \
  --java "$BUILD_DIR/gen" \
  --min-sdk-version 23 \
  --target-sdk-version 36 \
  --auto-add-overlay \
  -R "$BUILD_DIR/compiled/resources.zip"

javac_sources=()
while IFS= read -r -d '' file; do
  javac_sources+=("$file")
done < <(find "$ROOT_DIR/src/main/java" "$BUILD_DIR/gen" "$BUILD_DIR/generated-buildconfig" -name '*.java' -print0)

javac -encoding UTF-8 -source 17 -target 17 \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD_DIR/classes" \
  "${javac_sources[@]}"

dex_sources=()
while IFS= read -r -d '' file; do
  dex_sources+=("$file")
done < <(find "$BUILD_DIR/classes" -name '*.class' -print0)

"$BUILD_TOOLS/d8" \
  --min-api 23 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/dex" \
  "${dex_sources[@]}"

(cd "$BUILD_DIR/dex" && zip -q -r "$BUILD_DIR/ThinkinAbout-unsigned.apk" classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/ThinkinAbout-unsigned.apk" "$BUILD_DIR/ThinkinAbout-aligned.apk"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -storepass android \
    -alias androiddebugkey \
    -keypass android \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Android Debug,O=Thinkin About,C=US" >/dev/null
fi

"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass pass:android \
  --key-pass pass:android \
  --out "$BUILD_DIR/ThinkinAbout-debug.apk" \
  "$BUILD_DIR/ThinkinAbout-aligned.apk"

"$BUILD_TOOLS/apksigner" verify "$BUILD_DIR/ThinkinAbout-debug.apk"
echo "Built $BUILD_DIR/ThinkinAbout-debug.apk"

#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}}"
ANDROID_JAR="$SDK_ROOT/platforms/android-36/android.jar"
BUILD_TOOLS="$SDK_ROOT/build-tools/36.0.0"
KEYSTORE="$ROOT_DIR/release.keystore"
SIGNING_PROPS="$ROOT_DIR/release-signing.properties"
DEFAULT_SERVER_URL="${DEFAULT_SERVER_URL:-https://thinkin-about.onrender.com}"

if [ ! -f "$ANDROID_JAR" ]; then
  echo "Missing Android platform: $ANDROID_JAR" >&2
  exit 1
fi

if [ ! -f "$SIGNING_PROPS" ]; then
  STORE_PASS="$(openssl rand -base64 24 | tr -d '\n')"
  cat > "$SIGNING_PROPS" <<EOF
RELEASE_STORE_PASS='$STORE_PASS'
RELEASE_KEY_PASS='$STORE_PASS'
EOF
  chmod 600 "$SIGNING_PROPS"
fi

# shellcheck disable=SC1090
source "$SIGNING_PROPS"
RELEASE_KEY_PASS="$RELEASE_STORE_PASS"

if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair \
    -keystore "$KEYSTORE" \
    -storepass "$RELEASE_STORE_PASS" \
    -alias thinkin-about-release \
    -keypass "$RELEASE_KEY_PASS" \
    -keyalg RSA \
    -keysize 4096 \
    -validity 10000 \
    -dname "CN=Thinkin About,O=Thinkin About,C=US" >/dev/null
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
  -o "$BUILD_DIR/ThinkinAbout-release-unsigned.apk" \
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
  --release \
  --min-api 23 \
  --lib "$ANDROID_JAR" \
  --output "$BUILD_DIR/dex" \
  "${dex_sources[@]}"

(cd "$BUILD_DIR/dex" && zip -q -r "$BUILD_DIR/ThinkinAbout-release-unsigned.apk" classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$BUILD_DIR/ThinkinAbout-release-unsigned.apk" "$BUILD_DIR/ThinkinAbout-release-aligned.apk"

"$BUILD_TOOLS/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass "pass:$RELEASE_STORE_PASS" \
  --key-pass "pass:$RELEASE_KEY_PASS" \
  --out "$BUILD_DIR/ThinkinAbout-release.apk" \
  "$BUILD_DIR/ThinkinAbout-release-aligned.apk"

"$BUILD_TOOLS/apksigner" verify "$BUILD_DIR/ThinkinAbout-release.apk"
echo "Built $BUILD_DIR/ThinkinAbout-release.apk"

#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
APK="$ROOT_DIR/build/ThinkinAbout-debug.apk"

if [ ! -f "$APK" ]; then
  "$ROOT_DIR/build-apk.sh"
fi

adb install -r "$APK"

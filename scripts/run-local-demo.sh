#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"

"$ROOT_DIR/server/build.sh"
"$ROOT_DIR/android-client/build-apk.sh"

echo
echo "Start the server:"
echo "  $ROOT_DIR/server/run.sh"
echo
echo "Start the emulator:"
echo "  emulator -avd Pixel_8_API_36"
echo
echo "Install the APK:"
echo "  $ROOT_DIR/android-client/install-apk.sh"

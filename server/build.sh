#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT_DIR/build"
SRC_DIR="$ROOT_DIR/src/main/java"

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/classes" "$BUILD_DIR/dist"

sources=()
while IFS= read -r -d '' file; do
  sources+=("$file")
done < <(find "$SRC_DIR" -name '*.java' -print0)

javac -encoding UTF-8 -d "$BUILD_DIR/classes" "${sources[@]}"
jar --create --file "$BUILD_DIR/dist/thinkin-about-server.jar" --main-class com.thinkinabout.server.ThoughtServer -C "$BUILD_DIR/classes" .

echo "Built $BUILD_DIR/dist/thinkin-about-server.jar"

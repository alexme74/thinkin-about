#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
JAR="$ROOT_DIR/build/dist/thinkin-about-server.jar"

if [ ! -f "$JAR" ]; then
  "$ROOT_DIR/build.sh"
fi

PORT="${1:-${PORT:-8080}}"
DATA_FILE="${2:-${DATA_FILE:-$ROOT_DIR/data/thoughts.jsonl}}"

java -jar "$JAR" "$PORT" "$DATA_FILE"

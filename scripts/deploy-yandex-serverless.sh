#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"

: "${YC_FOLDER_ID:?Set YC_FOLDER_ID to your Yandex Cloud folder id}"
: "${YC_SERVICE_ACCOUNT_ID:?Set YC_SERVICE_ACCOUNT_ID to the runtime service account id for the serverless container}"

REGISTRY_NAME="${REGISTRY_NAME:-thinkin-about-registry}"
CONTAINER_NAME="${CONTAINER_NAME:-thinkin-about}"
IMAGE_NAME="${IMAGE_NAME:-thinkin-about-server}"
IMAGE_TAG="${IMAGE_TAG:-$(date +%Y%m%d%H%M%S)}"
MEMORY="${MEMORY:-512M}"
CORES="${CORES:-1}"
CONCURRENCY="${CONCURRENCY:-8}"
TIMEOUT="${TIMEOUT:-30s}"

require_command() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "Missing required command: $1" >&2
    exit 1
  fi
}

require_command yc
require_command docker

yc config set folder-id "$YC_FOLDER_ID" >/dev/null

if ! yc container registry get --name "$REGISTRY_NAME" >/dev/null 2>&1; then
  yc container registry create --name "$REGISTRY_NAME" >/dev/null
fi

REGISTRY_ID="$(yc container registry get --name "$REGISTRY_NAME" --format json | sed -n 's/.*"id": *"\([^"]*\)".*/\1/p' | head -1)"
IMAGE_URI="cr.yandex/${REGISTRY_ID}/${IMAGE_NAME}:${IMAGE_TAG}"

yc container registry configure-docker >/dev/null
docker build -t "$IMAGE_URI" "$ROOT_DIR"
docker push "$IMAGE_URI"

if ! yc serverless container get --name "$CONTAINER_NAME" >/dev/null 2>&1; then
  yc serverless container create --name "$CONTAINER_NAME" >/dev/null
fi

yc serverless container revision deploy \
  --container-name "$CONTAINER_NAME" \
  --image "$IMAGE_URI" \
  --service-account-id "$YC_SERVICE_ACCOUNT_ID" \
  --memory "$MEMORY" \
  --cores "$CORES" \
  --concurrency "$CONCURRENCY" \
  --execution-timeout "$TIMEOUT" \
  --environment PORT=8080 >/dev/null

yc serverless container allow-unauthenticated-invoke --name "$CONTAINER_NAME" >/dev/null

URL="$(yc serverless container get --name "$CONTAINER_NAME" --format json | sed -n 's/.*"url": *"\([^"]*\)".*/\1/p' | head -1)"

echo "Deployed $IMAGE_URI"
echo "Server URL: $URL"
echo "Health check: $URL/health"
echo
echo "Build Android against this backend:"
echo "DEFAULT_SERVER_URL=$URL ./android-client/build-release-apk.sh"

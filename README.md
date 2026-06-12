# Thinkin' About

Client-server Android app for comparing a user's thought with thoughts submitted by other users.

## What is included

- `server/`: Java HTTP server, ready to push to GitHub or deploy on a VM.
- `android-client/`: Native Android client that builds to a debug APK using Android SDK tools.

The Android emulator can reach a server running on this Mac at `http://10.0.2.2:8080`, which is the default client URL.

## App behavior

- The Android client uses the build-time `DEFAULT_SERVER_URL`; the connection UI is intentionally hidden.
- The options menu switches between light and dark styles and changes the app language.
- The Android client includes a custom launcher icon.
- Supported UI languages: English, Russian, Spanish, Chinese, Hindi, Arabic, Portuguese, French, German, and Japanese.
- User accounts are created automatically by the server from the app's local client id; no credentials are entered by the user.
- Each client can post 3 thoughts per UTC day.
- Thoughts are active for 30 minutes.
- Matching only compares against active thoughts from other clients.
- The history view shows the current user's saved thoughts and how many similar active thoughts exist right now.

## Build

```sh
./server/build.sh
./android-client/build-apk.sh
./android-client/build-release-apk.sh
```

The debug APK is created at:

```sh
android-client/build/ThinkinAbout-debug.apk
```

The signed release APK is created at:

```sh
android-client/build/ThinkinAbout-release.apk
```

The release build uses `android-client/release.keystore` and `android-client/release-signing.properties`. Both are intentionally ignored by Git. Keep them backed up; Android updates must be signed with the same key.

## Run locally

Terminal 1:

```sh
./server/run.sh
```

Terminal 2:

```sh
emulator -avd Pixel_8_API_36
./android-client/install-apk.sh
```

Open the app and submit a thought. The first thought is saved; later thoughts are compared with active thoughts from other clients.

## API

Health check:

```sh
curl http://localhost:8080/health
```

Create or refresh an automatic account:

```sh
curl -X POST http://localhost:8080/accounts \
  -H 'Content-Type: application/json' \
  -d '{"clientId":"demo-client"}'
```

Create and compare a thought:

```sh
curl -X POST http://localhost:8080/thoughts \
  -H 'Content-Type: application/json' \
  -d '{"clientId":"demo-client","text":"I keep thinking about building better habits"}'
```

List history for a client:

```sh
curl 'http://localhost:8080/thoughts?clientId=demo-client'
```

The server returns `activeSimilarCount` for history rows, `remainingToday` after posting, and `429 daily_limit_reached` after the third thought in the same UTC day.
Account data is persisted in `server/data/accounts.jsonl`; thought history is persisted in `server/data/thoughts.jsonl`.

## Deploy Server To Yandex Cloud

This repo includes a root `Dockerfile` and `scripts/deploy-yandex-serverless.sh` for Yandex Cloud Serverless Containers.

The server reads the `PORT` environment variable and persists prototype data to a local JSONL file. Serverless Containers are suitable for a prototype, but their local filesystem should be treated as ephemeral. For production persistence, move thought storage to Yandex Managed Service for PostgreSQL or another durable store.

Steps:

```sh
yc init
docker --version
yc --version
```

Create or choose:

- a Yandex Cloud folder id
- a service account id that can deploy the container and pull the image

Then deploy:

```sh
export YC_FOLDER_ID=your-folder-id
export YC_SERVICE_ACCOUNT_ID=your-service-account-id
./scripts/deploy-yandex-serverless.sh
```

The script builds and pushes the Docker image to Yandex Container Registry, creates or updates a Serverless Container, allows public unauthenticated access, and prints the HTTPS server URL.

After deployment, rebuild the Android release APK against the Yandex backend URL:

```sh
DEFAULT_SERVER_URL=https://YOUR-YANDEX-CONTAINER-URL ./android-client/build-release-apk.sh
```

Health check:

```sh
curl https://YOUR-YANDEX-CONTAINER-URL/health
```

## GitHub

This folder is Git-ready. To publish it:

```sh
git init
git add .
git commit -m "Initial Thinkin About app"
git branch -M main
git remote add origin git@github.com:YOUR_USER/thinkin-about.git
git push -u origin main
```

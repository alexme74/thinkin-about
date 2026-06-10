# Thinkin' About

Client-server Android app for comparing a user's thought with thoughts submitted by other users.

## What is included

- `server/`: Java HTTP server, ready to push to GitHub or deploy on a VM.
- `android-client/`: Native Android client that builds to a debug APK using Android SDK tools.

The Android emulator can reach a server running on this Mac at `http://10.0.2.2:8080`, which is the default client URL.

## App behavior

- The connection URL is hidden in the Android options menu under `Connection`.
- The options menu also switches between light and dark styles.
- Each client can post 3 thoughts per UTC day.
- Thoughts are active for 30 minutes.
- Matching only compares against active thoughts from other clients.
- The history view shows your thoughts and how many similar active thoughts exist right now.

## Build

```sh
./server/build.sh
./android-client/build-apk.sh
```

The APK is created at:

```sh
android-client/build/ThinkinAbout-debug.apk
```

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

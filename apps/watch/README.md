# still.fail on a watch

A small app for Android watches: Wear OS, and ColorOS Watch (OPPO's watches sold in China: Android 11, 32-bit, no
Google services, apps side-loaded with adb). It shows the chats that wait on you, an agent's latest messages, and lets
you answer: an options card's options, a quick reply, or words from the system's keyboard or a speech recognizer.

It does not run the client core (`client/core-ts`, docs/client-core.md): a watch is too small for the core's background
sync of every station's history. It talks to the stations itself, the core's way, through a small Rust library
(`client/watch`):

- **Sign-in**: still.fail cloud's device login (`POST /v1/auth/device`, cloud/src/login.ts). The watch shows a QR of its
  `verification_uri`; the person opens it on a phone signed in to still.fail and confirms. Tokens are refreshed with
  `/v1/auth/refresh`.
- **Credential**: the watch's own iroh key (32 random bytes, kept in its preferences) and a member credential issued for
  it (`POST /v1/workspaces/:ws/credential`), asked again after 20 hours or when a station refuses it.
- **Stations**: iroh, ALPN `stillfail/admin/1`, the credential on the first stream, one request a stream
  (station/src/mesh/serve.ts). Used: `GET /chats`, `GET /threads/:id/entries`, `POST /threads/:id/messages`,
  `PUT /threads/:id/closed-card`, `PUT /threads/:id/read`.
- **Notices**: no push (FCM needs Google services). WorkManager reads the chats every 15 minutes and shows a notice for
  a chat newly waiting on you, or an agent's new message in a chat of yours.

## Build

Needs rustup with `armv7-linux-androideabi` and `aarch64-linux-android`, `cargo install cargo-ndk`, the Android SDK
(`ANDROID_HOME`, with an NDK) and JDK 17:

```sh
apps/watch/build.sh      # app/build/outputs/apk/release/app-release.apk, armeabi-v7a and arm64-v8a
```

For an emulator, add `x86_64-linux-android`, build the library for it
(`cargo ndk -t x86_64 -P 28 -o apps/watch/app/src/main/jniLibs build -p stillfail-watch --release` in `client/`) and
`./gradlew assembleRelease -Pabis=x86_64`.

## Install on the watch

On the watch: Settings → About → tap the version number 7 times; then Developer options → ADB debugging / wireless
debugging. Then `adb connect <watch ip>:5555` (or the pairing port the watch shows) and
`adb install -r app-release.apk`.

## Not yet

- Live updates: the app reads again every 10–20 s while open (the station's `GET /events` stream would do it at once).
- Locked workspaces: a new device needs an owner's approval (`lock_unconfirmed`); the app does not ask for it yet.
- Several workspaces: the first one is used.

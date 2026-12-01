#!/usr/bin/env bash
# The watch app's APK (README.md): the Rust library (client/watch) for both ABIs, then Gradle.
# Needs: rustup with armv7-linux-androideabi and aarch64-linux-android, cargo-ndk, ANDROID_HOME with an NDK, JDK 17.
# Out: app/build/outputs/apk/release/app-release.apk
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
: "${ANDROID_HOME:?set ANDROID_HOME}"
export ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/* | sort -V | tail -1)}
(
  cd "$here/../../client"
  CARGO_PROFILE_RELEASE_STRIP=true cargo ndk -t armeabi-v7a -t arm64-v8a -P 28 \
    -o "$here/app/src/main/jniLibs" build -p stillfail-watch --release
)
# cargo-ndk copies the iroh fork's own cdylibs beside ours; only ours is loaded.
find "$here/app/src/main/jniLibs" -name '*.so' ! -name 'libstillfail_watch.so' -delete
cd "$here"
./gradlew --no-daemon -q assembleRelease
ls -l app/build/outputs/apk/release/app-release.apk

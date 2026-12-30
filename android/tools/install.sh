#!/usr/bin/env bash
# Build Pacer Beep and put it on the phone over USB. Picks the real phone, never an emulator.
set -euo pipefail
cd "$(dirname "$0")/.."; ADB=/c/dev/android-sdk/platform-tools/adb
S=$("$ADB" devices | awk '$2=="device" && $1 !~ /^emulator/ {print $1; exit}'); [ -n "$S" ] || { echo "Phone not found: plug it in and allow USB debugging."; exit 1; }
"$HOME/.gradle/wrapper/dists/gradle-9.3.1-all/9ot9r568e8zfvvd4mn8rbu1j0/gradle-9.3.1/bin/gradle" --offline -q assembleRelease
"$ADB" -s "$S" install -r app/build/outputs/apk/release/app-release.apk

#!/usr/bin/env bash
# Builds the installable app file (APK). Needs Java 17 and the Android SDK.
# Run from the project folder:  ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
if [ -z "${ANDROID_HOME:-}" ] && [ ! -f local.properties ]; then
  echo "Can't find the Android SDK. Set ANDROID_HOME, e.g.  export ANDROID_HOME=\$HOME/Android/Sdk"
  exit 1
fi
./gradlew assembleDebug --console=plain
APK=app/build/outputs/apk/debug/app-debug.apk
echo
echo "Done: $APK"
echo "To put it on a phone plugged in by USB:  adb install -r $APK"

#!/bin/zsh
set -e

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"

if [ ! -d "$ANDROID_HOME/platforms/android-35" ]; then
  echo "MISSING_ANDROID_SDK: $ANDROID_HOME/platforms/android-35"
  echo "Run: sdkmanager --sdk_root=\"$ANDROID_HOME\" \"platforms;android-35\" \"build-tools;35.0.0\" \"platform-tools\""
  exit 2
fi

echo "sdk.dir=$ANDROID_HOME" > "$ROOT_DIR/local.properties"

gradle -p "$ROOT_DIR" :core-domain:test :app:assembleDebug
echo "APK_READY: $ROOT_DIR/app/build/outputs/apk/debug/app-debug.apk"

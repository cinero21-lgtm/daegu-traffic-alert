#!/usr/bin/env bash
# 사용법: bash scripts/release-android.sh   (프로젝트 루트에서)
# 빌드번호 +1 → APK 빌드 → dist/DTA-b{N}.apk 로 간소화 복사 + SHA256
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
NUM_FILE="$ROOT/android/build-number.txt"
N=$(( $(tr -d '[:space:]' < "$NUM_FILE") + 1 ))
echo "$N" > "$NUM_FILE"

ENV_FILE="${HOME}/Library/Application Support/DaeguTrafficAlert/.env"
if [ -f "$ENV_FILE" ]; then
  while IFS='=' read -r k v; do
    case "$k" in ITS_API_KEY|GOOGLE_MAPS_API_KEY|DAEGU_BACKEND_URL) export "$k=$v";; esac
  done < "$ENV_FILE"
fi
JAVA17="/opt/homebrew/Cellar/openjdk@17/17.0.20.1/libexec/openjdk.jdk/Contents/Home"
[ -d "$JAVA17" ] && export JAVA_HOME="$JAVA17" PATH="$JAVA17/bin:$PATH"

(cd "$ROOT/android" && gradle :core-domain:test :app:assembleDebug --no-daemon -q)
mkdir -p "$ROOT/dist"
OUT="$ROOT/dist/DTA-b${N}.apk"
cp "$ROOT/android/app/build/outputs/apk/debug/app-debug.apk" "$OUT"
( cd "$ROOT/dist" && shasum -a 256 "DTA-b${N}.apk" >> SHA256SUMS.txt )
echo "BUILD=$N APK=$OUT"

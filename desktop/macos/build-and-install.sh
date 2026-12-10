#!/bin/zsh
set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
BUILD_DIR="$PROJECT_ROOT/desktop/build"
APP_NAME="DaeguTrafficAlert.app"
BUNDLE_DIR="$BUILD_DIR/$APP_NAME"
INSTALL_DIR="${INSTALL_DIR:-$HOME/Applications}"

rm -rf "$BUNDLE_DIR"
mkdir -p "$BUNDLE_DIR/Contents/MacOS"
mkdir -p "$BUNDLE_DIR/Contents/Resources/app"

# 1. T-800 .icns 아이콘 생성 (ic08=256, ic09=512, ic10=1024 PNG 청크 포맷)
MASTER_PNG="$PROJECT_ROOT/assets/t800_ref_master.png"
mkdir -p "$BUILD_DIR/icon_tmp"
sips -s format png -z 256 256 "$MASTER_PNG" --out "$BUILD_DIR/icon_tmp/256.png" >/dev/null
sips -s format png -z 512 512 "$MASTER_PNG" --out "$BUILD_DIR/icon_tmp/512.png" >/dev/null
cp "$MASTER_PNG" "$BUILD_DIR/icon_tmp/1024.png"

python3 - "$BUILD_DIR/icon_tmp" "$BUNDLE_DIR/Contents/Resources/DaeguTrafficAlert.icns" <<'PY'
import os, struct, sys
src_dir, out_icns = sys.argv[1], sys.argv[2]
chunks = []
for tag, fname in [(b"ic08", "256.png"), (b"ic09", "512.png"), (b"ic10", "1024.png")]:
    with open(os.path.join(src_dir, fname), "rb") as f:
        data = f.read()
    chunks.append(tag + struct.pack(">I", 8 + len(data)) + data)
body = b"".join(chunks)
with open(out_icns, "wb") as f:
    f.write(b"icns" + struct.pack(">I", 8 + len(body)) + body)
PY

# 2. Swift 네이티브 바이너리 컴파일
TMPDIR=/tmp swiftc -O -target arm64-apple-macosx13.0 \
  "$SCRIPT_DIR/main.swift" \
  -framework AppKit -framework WebKit -framework Foundation \
  -o "$BUNDLE_DIR/Contents/MacOS/DaeguTrafficAlert"

# 3. Info.plist 및 앱 런타임(backend, desktop/web, assets) 번들 내장
cp "$SCRIPT_DIR/Info.plist" "$BUNDLE_DIR/Contents/Info.plist"
cp -R "$PROJECT_ROOT/backend" "$BUNDLE_DIR/Contents/Resources/app/"
rm -rf "$BUNDLE_DIR/Contents/Resources/app/backend/data" "$BUNDLE_DIR/Contents/Resources/app/backend/tests"
mkdir -p "$BUNDLE_DIR/Contents/Resources/app/desktop"
cp -R "$PROJECT_ROOT/desktop/web" "$BUNDLE_DIR/Contents/Resources/app/desktop/"
cp -R "$PROJECT_ROOT/assets" "$BUNDLE_DIR/Contents/Resources/app/"

echo "BUNDLE_BUILT: $BUNDLE_DIR"

if [ "${BUILD_ONLY:-0}" = "1" ]; then
  exit 0
fi

# 4. macOS ~/Applications (및 쓰기 가능 시 /Applications) 설치
mkdir -p "$INSTALL_DIR"
rm -rf "$INSTALL_DIR/$APP_NAME"
cp -R "$BUNDLE_DIR" "$INSTALL_DIR/$APP_NAME"
echo "INSTALLED_USER: $INSTALL_DIR/$APP_NAME"

if [ -w "/Applications" ]; then
  rm -rf "/Applications/$APP_NAME"
  cp -R "$BUNDLE_DIR" "/Applications/$APP_NAME"
  echo "INSTALLED_SYSTEM: /Applications/$APP_NAME"
fi

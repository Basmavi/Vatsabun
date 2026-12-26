#!/bin/bash
# Vatsabun iOS derlemesi (Xcode projesi gerekmez). macOS + Xcode komut satiri araclari.
# Cikti: depo kokunde Vatsabun.ipa (imzasiz/ad-hoc; iDroid icin).
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$(cd .. && pwd)"
OUT="$PWD/build"
APP="$OUT/Payload/Vatsabun.app"
rm -rf "$OUT"
mkdir -p "$APP"

KEY="$(printf '%s' "${KLIPY_KEY:-}" | tr -cd 'A-Za-z0-9_.-')"
REPO="$(printf '%s' "${GITHUB_REPOSITORY:-}" | tr -cd 'A-Za-z0-9_./-')"
MAIL="$(printf '%s' "${CONTACT_EMAIL:-}" | tr -cd 'A-Za-z0-9_.@+-')"
BN="$(printf '%s' "${BUILD_NUMBER:-10}" | tr -cd '0-9')"
printf 'let klipyKey = "%s"\nlet githubRepo = "%s"\nlet contactEmail = "%s"\n' "$KEY" "$REPO" "$MAIL" > "$OUT/Secrets.swift"

echo "== WebRTC (M125) =="
curl -fsSL --retry 3 -o "$OUT/webrtc.zip" https://github.com/stasel/WebRTC/releases/download/125.0.0/WebRTC-M125.xcframework.zip
echo "4da2f9c7b7481a82249ea61dfcceae7caac6890e0a0412389684765435113ae8  $OUT/webrtc.zip" | shasum -a 256 -c -
unzip -q "$OUT/webrtc.zip" -d "$OUT/webrtc"
FW="$OUT/webrtc/WebRTC.xcframework/ios-arm64"
test -d "$FW/WebRTC.framework"

echo "== zstd =="
git clone --quiet --depth 1 --branch v1.5.6 https://github.com/facebook/zstd.git "$OUT/zstd"
(
  cd "$OUT/zstd/lib"
  xcrun -sdk iphoneos clang -arch arm64 -miphoneos-version-min=15.0 -O2 -DZSTD_DISABLE_ASM \
    -I. -Icommon -c common/*.c compress/*.c decompress/*.c
  xcrun -sdk iphoneos ar rcs libzstd.a ./*.o
)

echo "== swift =="
printf '#include <zstd.h>\n' > "$OUT/bridge.h"
if ! xcrun -sdk iphoneos swiftc -swift-version 5 -target arm64-apple-ios15.0 -parse-as-library -O -wmo \
    -import-objc-header "$OUT/bridge.h" -I "$OUT/zstd/lib" -L "$OUT/zstd/lib" -lzstd \
    -F "$FW" -framework WebRTC -Xlinker -rpath -Xlinker @executable_path/Frameworks \
    ./*.swift "$OUT/Secrets.swift" -o "$APP/Vatsabun" > "$OUT/build.log" 2>&1; then
  cat "$OUT/build.log"
  {
    echo "## iOS derleme hatasi"
    echo '```'
    grep -E "error:" "$OUT/build.log" | sed "s#$ROOT/##" | head -40 || head -40 "$OUT/build.log"
    echo '```'
  } >> "${GITHUB_STEP_SUMMARY:-/dev/stdout}"
  exit 1
fi

cp Info.plist "$APP/Info.plist"
cp icons/*.png "$APP/"
/usr/libexec/PlistBuddy -c "Set :CFBundleVersion $BN" "$APP/Info.plist"
mkdir -p "$APP/Frameworks"
cp -R "$FW/WebRTC.framework" "$APP/Frameworks/"
codesign --force --sign - "$APP/Frameworks/WebRTC.framework"
codesign --force --sign - "$APP"
(cd "$OUT" && zip -qr "$ROOT/Vatsabun.ipa" Payload)
echo "Tamam: Vatsabun.ipa"

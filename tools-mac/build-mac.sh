#!/bin/bash
# Builds Papyrio.app (Apple Silicon, ad-hoc signed) and zips it. Run on macOS: tools-mac/build-mac.sh
# The Google client secret is read from OKUR_GOOGLE_CLIENT_SECRET (written into src/main/google-secret.js for the build only).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
VER=$(node -p "require('$ROOT/desktop/package.json').version")
OUT=${OUT:-$ROOT/dist}
W=$(mktemp -d)
mkdir -p "$OUT"

cd "$ROOT/desktop"
npm ci --no-audit --no-fund
cp -R node_modules/electron/dist/Electron.app "$W/Papyrio.app"
npm prune --omit=dev --no-audit --no-fund
rm -rf node_modules/pdf-lib/{dist,es,src,ts3.4}      # only the CommonJS build is used

APP="$W/Papyrio.app"; C="$APP/Contents"
mv "$C/MacOS/Electron" "$C/MacOS/Papyrio"
cp "$ROOT/tools-mac/Papyrio.icns" "$C/Resources/Papyrio.icns"; rm -f "$C/Resources/electron.icns"
for d in "$C"/Frameworks/Electron\ Framework.framework/Versions/A/Resources/*.lproj; do
  n=$(basename "$d" .lproj); case "$n" in en|tr|en_GB) ;; *) rm -rf "$d";; esac
done
rm -rf "$C/Resources/default_app.asar"
mkdir -p "$C/Resources/app"
cp -R src package.json node_modules "$C/Resources/app/"
cp -RL assets "$C/Resources/app/"      # assets/map is a link to the map page of the Android app
test -s "$C/Resources/app/assets/map/map.js"
if [ -n "${OKUR_GOOGLE_CLIENT_SECRET:-}" ]; then
  printf "'use strict';\nmodule.exports = %s;\n" "$(node -p "JSON.stringify(process.env.OKUR_GOOGLE_CLIENT_SECRET)")" > "$C/Resources/app/src/main/google-secret.js"
fi

VER="$VER" C="$C" python3 - <<'PY'
import plistlib, glob, os
C = os.environ['C']; VER = os.environ['VER']
p = C + '/Info.plist'
d = plistlib.load(open(p, 'rb'))
d.update({'CFBundleExecutable': 'Papyrio', 'CFBundleName': 'Papyrio', 'CFBundleDisplayName': 'Papyrio', 'CFBundleIdentifier': 'app.papyrio.reader', 'CFBundleIconFile': 'Papyrio.icns',
          'CFBundleShortVersionString': VER, 'CFBundleVersion': VER, 'LSApplicationCategoryType': 'public.app-category.books', 'NSHumanReadableCopyright': 'Papyrio'})
d.pop('ElectronAsarIntegrity', None)
d['CFBundleDocumentTypes'] = [{'CFBundleTypeName': 'E-kitap', 'CFBundleTypeRole': 'Viewer', 'LSHandlerRank': 'Alternate', 'LSItemContentTypes': ['org.idpf.epub-container','com.adobe.pdf','public.plain-text','public.rtf','public.html','com.microsoft.word.doc','org.openxmlformats.wordprocessingml.document'], 'CFBundleTypeExtensions': ['epub','mobi','azw3','azw','pdf','txt','rtf','html','htm','doc','docx']}]
d.pop('NSMicrophoneUsageDescription', None); d.pop('NSCameraUsageDescription', None)
plistlib.dump(d, open(p, 'wb'))
fw = C + '/Frameworks/'
for app in sorted(glob.glob(fw + 'Electron Helper*.app')):
    old = os.path.basename(app)[:-4]; new = old.replace('Electron Helper', 'Papyrio Helper')
    na = fw + new + '.app'
    os.rename(app, na); os.rename(na + '/Contents/MacOS/' + old, na + '/Contents/MacOS/' + new)
    hp = na + '/Contents/Info.plist'
    h = plistlib.load(open(hp, 'rb'))
    h['CFBundleExecutable'] = new; h['CFBundleName'] = new; h['CFBundleDisplayName'] = new
    h['CFBundleIdentifier'] = 'app.papyrio.reader.helper' + new.replace('Papyrio Helper', '').replace(' (', '.').replace(')', '').lower()
    plistlib.dump(h, open(hp, 'wb'))
PY

codesign --force --deep --sign - "$APP"
(cd "$W" && ditto -c -k --keepParent Papyrio.app "$OUT/Papyrio-$VER-Mac-AppleSilikon.zip")
echo "$OUT/Papyrio-$VER-Mac-AppleSilikon.zip"

#!/usr/bin/env bash
# Builds the SystemUI overlays that empty the car's volume bar (gen.py: one per family of SystemUI) and copies them into
# the car version's assets. Needs the Android SDK build-tools, the API 28 platform, Python 3 and the AOSP platform key
# (platform.pk8 next to platform.x509.pem in ../../keys, or in $KEYS).
# Usage: overlay/volume/build.sh
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"; KEYS="${KEYS:-../../keys}"
BT="$(ls -d "$SDK"/build-tools/* | sort | tail -1)"
AJ="$SDK/platforms/android-28/android.jar"
# Windows: apksigner.bat, and python3 may be the Store's stub
SIGNER="$BT/apksigner"; [ -e "$SIGNER" ] || SIGNER="$BT/apksigner.bat"
PY=python3; "$PY" -c "" 2>/dev/null || PY=python; "$PY" -c "" 2>/dev/null || PY="py -3"
$PY gen.py
for v in a9 swi165 swi68 swi68r46 swi133; do
  OUT="$(mktemp -d)"; B="build/$v"
  "$BT/aapt2" compile --dir "$B/res" -o "$OUT/stub.zip"
  "$BT/aapt2" link -o "$OUT/stub.apk" --manifest "$B/AndroidManifest.xml" -I "$AJ" --stable-ids "$B/stable-ids.txt" "$OUT/stub.zip"
  "$BT/aapt2" compile --dir "$v/res" -o "$OUT/res.zip"
  "$BT/aapt2" link -o "$OUT/unsigned.apk" --manifest "$v/AndroidManifest.xml" -I "$AJ" -I "$OUT/stub.apk" "$OUT/res.zip" --min-sdk-version 28 --target-sdk-version 28
  "$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
  "$SIGNER" sign --key "$KEYS/platform.pk8" --cert "$KEYS/platform.x509.pem" --out "../../app/src/car/assets/overlay_volume_$v.apk" "$OUT/aligned.apk"
done
echo "app/src/car/assets/overlay_volume_*.apk updated (bump VolumeOverlay.BUNDLED_VERSION and gen.py's versionCode together)"

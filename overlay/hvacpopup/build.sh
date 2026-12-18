#!/usr/bin/env bash
# Builds the SystemUI overlay of the steering wheel's climate popup (its drawings replaced by transparent images of the
# same sizes, MG4Dash drawing the panel itself: ui/PopupPanel.kt) and copies it into the car version's assets.
# Resources are replaced by their names only: no stub SystemUI is needed (#113 concerns layouts only). Needs the
# Android SDK build-tools, the API 28 platform and the AOSP platform key (platform.pk8 next to platform.x509.pem in
# ../../keys).
# Usage: overlay/hvacpopup/build.sh
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-$LOCALAPPDATA/Android/Sdk}"
BT="$(ls -d "$SDK"/build-tools/* | sort | tail -1)"
AJ="$SDK/platforms/android-28/android.jar"
SIGNER="$BT/apksigner"; [ -e "$SIGNER" ] || SIGNER="$BT/apksigner.bat"
OUT="$(mktemp -d)"
"$BT/aapt2" compile --dir res -o "$OUT/res.zip"
"$BT/aapt2" link -o "$OUT/unsigned.apk" --manifest AndroidManifest.xml -I "$AJ" "$OUT/res.zip" --min-sdk-version 28 --target-sdk-version 28
"$BT/zipalign" -f 4 "$OUT/unsigned.apk" "$OUT/aligned.apk"
"$SIGNER" sign --key ../../keys/platform.pk8 --cert ../../keys/platform.x509.pem --out ../../app/src/car/assets/overlay_hvacpopup.apk "$OUT/aligned.apk"
echo "app/src/car/assets/overlay_hvacpopup.apk updated (bump HvacPopupOverlay.BUNDLED_VERSION and the manifest versionCode together)"

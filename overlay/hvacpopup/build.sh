#!/usr/bin/env bash
# Builds the SystemUI overlay of the steering wheel's climate popup (black background, bottom line about the centre
# button) and copies it into the car version's assets. Resources are replaced by their names only: no stub SystemUI
# is needed (#113 concerns layouts only). Needs the Android SDK build-tools, the API 28 platform and the AOSP
# platform key (platform.pk8 next to platform.x509.pem in ../../keys).
# The background is SystemUI's icon_bg_eh32_dialog_not_tai.png (A9_Systemui_V1.0.0.222) with its grey taken down to
# black: levels (v - 58) * 255 / 197 on each channel, alpha kept. Style A (30/11): icon_middle_eh32_dialog_not_tai is
# SystemUI's cross image with four framed symbols and unlit lamps added; icon_fan_large_dialog is a power symbol
# in the original fan colour (MG4Dash lights the lamps, ui/PopupLeds.kt).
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

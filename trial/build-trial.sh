#!/bin/bash
# Builds build/duress-trial-v1.apk, which carries version 2 inside it for the self-update test.
# Both must be signed with the same key, so always build them together with this script.
set -euo pipefail
cd "$(dirname "$0")"
ASSET=app/src/main/assets/update.apk
APK=app/build/outputs/apk/debug/app-debug.apk
trap 'rm -f "$ASSET"' EXIT

rm -f "$ASSET"
./gradlew assembleDebug -PtrialVersion=2 "$@"
mkdir -p "$(dirname "$ASSET")" build
cp "$APK" "$ASSET"
./gradlew assembleDebug -PtrialVersion=1 "$@"
cp "$APK" build/duress-trial-v1.apk

# Check what was built instead of trusting it.
TOOLS="$ANDROID_HOME/build-tools/37.0.0"
CHECK=$(mktemp -d)
trap 'rm -f "$ASSET"; rm -rf "$CHECK"' EXIT
unzip -q build/duress-trial-v1.apk assets/update.apk -d "$CHECK"
check() {
  local info signer
  info=$("$TOOLS/aapt2" dump badging "$1" | sed -n 1p)
  case "$info" in
    *"name='com.civicmaps.duress.trial' versionCode='$2'"*) ;;
    *) echo "Unexpected APK: $info" >&2; exit 1 ;;
  esac
  # Without this, Android will not put a very low alarm volume back after the siren.
  "$TOOLS/aapt2" dump permissions "$1" | grep "android.permission.MODIFY_AUDIO_SETTINGS" >/dev/null ||
    { echo "MODIFY_AUDIO_SETTINGS is missing" >&2; exit 1; }
  signer=$("$TOOLS/apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p')
  echo "$signer" > "$CHECK/signer$2"
  echo "version $2 signed by $signer"
}
check build/duress-trial-v1.apk 1
check "$CHECK/assets/update.apk" 2
cmp "$CHECK/signer1" "$CHECK/signer2" || { echo "The signing keys differ" >&2; exit 1; }
ls -l build/duress-trial-v1.apk

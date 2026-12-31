#!/bin/bash
# Builds build/duress-trial-v$FIRST.apk, which carries version $NEXT inside it for the self-update test.
# Both must be signed with the same key, so always build them together with this script.
set -euo pipefail
cd "$(dirname "$0")"
# Raise FIRST by two for each new trial, so it installs over the last one's update.
FIRST=11
NEXT=$((FIRST + 1))
OUT=build/duress-trial-v$FIRST.apk
ASSET=app/src/main/assets/update.apk
APK=app/build/outputs/apk/debug/app-debug.apk
trap 'rm -f "$ASSET"' EXIT

rm -f "$ASSET"
./gradlew assembleDebug -PtrialVersion="$NEXT" "$@"
mkdir -p "$(dirname "$ASSET")" build
cp "$APK" "$ASSET"
./gradlew assembleDebug -PtrialVersion="$FIRST" "$@"
cp "$APK" "$OUT"

# Check what was built instead of trusting it.
TOOLS="$ANDROID_HOME/build-tools/37.0.0"
CHECK=$(mktemp -d)
trap 'rm -f "$ASSET"; rm -rf "$CHECK"' EXIT
unzip -q "$OUT" assets/update.apk -d "$CHECK"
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
  # Play Protect refuses to install an app from a file if it declares any of these.
  local manifest
  manifest=$("$TOOLS/aapt2" dump xmltree --file AndroidManifest.xml "$1")
  if grep -E "BIND_ACCESSIBILITY_SERVICE|BIND_NOTIFICATION_LISTENER_SERVICE|(READ|RECEIVE)_SMS" <<< "$manifest"; then
    echo "Play Protect would block this app" >&2; exit 1
  fi
  signer=$("$TOOLS/apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p')
  echo "$signer" > "$CHECK/signer$2"
  echo "version $2 signed by $signer"
}
check "$OUT" "$FIRST"
check "$CHECK/assets/update.apk" "$NEXT"
cmp "$CHECK/signer$FIRST" "$CHECK/signer$NEXT" || { echo "The signing keys differ" >&2; exit 1; }
ls -l "$OUT"

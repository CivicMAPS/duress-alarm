#!/bin/bash
# Checks what was built instead of trusting it: ./check-apk.sh <apk> <application id> [with-map]
set -euo pipefail
tools="$ANDROID_HOME/build-tools/37.0.0"
info=$("$tools/aapt2" dump badging "$1" | sed -n 1p)
case "$info" in *"name='$2' "*) ;; *) echo "Unexpected app: $info" >&2; exit 1 ;; esac
manifest=$("$tools/aapt2" dump xmltree --file AndroidManifest.xml "$1")
# Play Protect refuses to install an app from a file if it declares any of these.
if grep -E "BIND_ACCESSIBILITY_SERVICE|BIND_NOTIFICATION_LISTENER_SERVICE|(READ|RECEIVE)_SMS" <<< "$manifest"; then
  echo "Play Protect would block this app" >&2; exit 1
fi
# A debuggable app lets anyone with the phone and a cable read its files.
if grep -E ":debuggable\(0x[0-9a-f]+\)=true" <<< "$manifest"; then echo "This is a debug build" >&2; exit 1; fi
# Sign-on tokens must never reach a backup or travel without HTTPS.
for off in allowBackup usesCleartextTraffic; do
  grep -E ":$off\(0x[0-9a-f]+\)=false" <<< "$manifest" >/dev/null || { echo "$off must be false" >&2; exit 1; }
done
if grep -q AttributionIdInitializer <<< "$manifest"; then echo "A map library reports its use to Google" >&2; exit 1; fi
# A map key belongs only in a build that was given one. Never printed.
key=$(grep -A2 'com.google.android.geo.API_KEY' <<< "$manifest" | grep -oP ':value\(0x[0-9a-f]+\)="\K[^"]+' || true)
case "${3:-}" in
  with-map) [ -n "$key" ] || { echo "The map key is missing" >&2; exit 1; } ;;
  "") [ -z "$key" ] || { echo "There is a map key in a build that should have none" >&2; exit 1; } ;;
  *) echo "Unknown: $3" >&2; exit 1 ;;
esac
echo "$2 is fine${3:+, $3}"

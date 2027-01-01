#!/bin/bash
# Makes the key that signs the test copy, once, and keeps it in this folder. Run it in your own CloudShell.
#   bash test-key.sh          the fingerprints Google asks for. Not secret.
#   bash test-key.sh secret   the value for the GitHub secret TEST_SIGNING_KEY. Never share or photograph it.
set -euo pipefail
umask 077
file=${TEST_KEY_FILE:-$HOME/duress-test-key.p12}
if [ ! -s "$file" ]; then
  work=$(mktemp -d)
  trap 'rm -rf "$work"' EXIT
  openssl req -x509 -newkey rsa:4096 -sha256 -nodes -days 10950 -subj "/CN=Duress Alarm test copy" -keyout "$work/key" -out "$work/cert" 2>/dev/null
  # The GitHub secret protects the key. The password is only there because Android's tools want one.
  openssl pkcs12 -export -name test -inkey "$work/key" -in "$work/cert" -passout pass:duress-test -out "$work/p12"
  mv "$work/p12" "$file"
fi
if [ "${1:-}" = secret ]; then
  base64 < "$file" | tr -d '\n'
  echo
else
  for hash in 1 256; do
    openssl pkcs12 -in "$file" -passin pass:duress-test -nokeys -clcerts 2>/dev/null | openssl x509 -noout -fingerprint -sha$hash | sed "s/.*=/SHA-$hash fingerprint: /"
  done
fi

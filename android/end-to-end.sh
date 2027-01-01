#!/bin/bash
# Runs the app's own sign-on, connection and alarm code against a real server and database.
# Needs PostgreSQL as in server/README.md, and `npm ci` done in server/.
set -euo pipefail
cd "$(dirname "$0")"
coproc SERVER { cd ../server && exec node --no-warnings test/endToEnd.ts; }
pid=$SERVER_PID
trap 'exec {SERVER[1]}>&-; wait "$pid" || true' EXIT
read -r -t 30 server look <&"${SERVER[0]}"
./gradlew testDrillDebugUnitTest --tests '*EndToEndTest*' -Pserver="$server" -Plook="$look" "$@"
# A skipped test also passes, so check that it ran.
grep -q 'tests="2" skipped="0" failures="0" errors="0"' app/build/test-results/testDrillDebugUnitTest/TEST-com.civicmaps.duress.EndToEndTest.xml
echo "End to end: passed"

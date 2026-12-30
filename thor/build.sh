#!/usr/bin/env bash
# The APK for players: not debuggable, signed, with the graphics driver and both server addresses. Installs and publishes nothing.
#   thor/build.sh [OUT.apk]      THOR_SERVER and THOR_REPORTS are the addresses, TURNIP the folder with thor-turnip.zip
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../android"
export JAVA_HOME="${JAVA_HOME_17:-$HOME/android/jdk17}" ANDROID_HOME="${ANDROID_HOME:-$HOME/android/sdk}"
server="${THOR_SERVER:-wss://ico.tobygames.duckdns.org}" reports="${THOR_REPORTS:-https://reports.tobygames.duckdns.org}"
turnip="${TURNIP:-$HOME/android/ico-build/turnip}"; [ -f "$turnip/thor-turnip.zip" ] || { echo "no graphics driver: thor/turnip/build.sh first" >&2; exit 1; }
nice sh ./gradlew --daemon -q assembleRelease -PthorSign -PthorTurnip="$turnip" -PthorServer="$server" -PthorReports="$reports" -PicoNativeJobs="${JOBS:-12}"
apk=app/build/outputs/apk/release/app-release.apk; out="${1:-$PWD/../../ico-thor.apk}"; cp "$apk" "$out"; echo "$out"

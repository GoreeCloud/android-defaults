#!/usr/bin/env bash
# Disposable CI only: one test-only identity, no installer or user package mutation.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || exit 2
[[ "$#" == 1 ]] || exit 2
case "$1" in 26|35) ;; *) exit 2 ;; esac
source ci/emulator-only.sh
serial="$(goreecloud_require_disposable_emulator "$1")"
[[ "$(adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]] || exit 2
a=(adb -s "$serial")
pkg=com.goreecloud.apkinstaller.verifierprobe
apk="${RUNNER_TEMP:?}/gc-packageguard-app/probe-test.apk"
[[ "$(sha256sum "$apk" | cut -d' ' -f1)" == "${GC_PACKAGEGUARD_APP_DIGEST:?}" ]] || exit 2
"$ANDROID_HOME/build-tools/36.0.0/apksigner" verify --min-sdk-version 26 "$apk"
"$ANDROID_HOME/build-tools/36.0.0/aapt" dump badging "$apk" | grep -F "package: name='$pkg'"
permissions="$("$ANDROID_HOME/build-tools/36.0.0/aapt" dump permissions "$apk")"
! grep -q uses-permission <<<"$permissions"
if "${a[@]}" shell pm path "$pkg" | grep -q '^package:'; then
  echo 'Probe package already present; refusing mutation' >&2; exit 2
fi
cleanup() { "${a[@]}" uninstall "$pkg" >/dev/null 2>&1 || true; }
trap cleanup EXIT
"${a[@]}" install -t "$apk"
result="$(timeout 90 "${a[@]}" shell am instrument -w -r -e expectedApi "$1" "$pkg/.PackageGuardAppProbe" | tr -d '\r')"
printf '%s\n' "$result"
grep -Fxq "PACKAGEGUARD_APP: API$1 9/9 sandbox assertions passed" <<<"$result"
grep -Fxq 'INSTRUMENTATION_CODE: -1' <<<"$result"
! grep -Eq 'PACKAGEGUARD_APP_FAILED|INSTRUMENTATION_FAILED|Process crashed' <<<"$result"
"${a[@]}" uninstall "$pkg"
! "${a[@]}" shell pm path "$pkg" | grep -q '^package:'
trap - EXIT
echo 'PACKAGEGUARD_APP: disposable probe removed'

#!/usr/bin/env bash
# Only disposable CI emulators; never target a personal handset or default ADB serial.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || {
  echo "Device mutation is restricted to GitHub-hosted disposable CI." >&2; exit 2;
}
source ci/emulator-only.sh
serial="$(goreecloud_require_disposable_emulator 35)"
[[ "$(adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]] || {
  echo "Exactly one disposable emulator must be attached." >&2; exit 2;
}
adb_target=(adb -s "$serial")
fixture=com.goreecloud.apkinstaller.fixture
pkg=com.goreecloud.apkinstaller
work="$(mktemp -d)"
cleanup() {
  "${adb_target[@]}" shell rm -f /data/local/tmp/gc-apk-installer-fixture.apk >/dev/null 2>&1 || true
  "${adb_target[@]}" uninstall "$fixture" >/dev/null 2>&1 || true
  "${adb_target[@]}" shell appops set --user 0 "$pkg" REQUEST_INSTALL_PACKAGES default >/dev/null 2>&1 || true
  rm -rf "$work"
}
# A fresh fixture identity is required before any changes.
if "${adb_target[@]}" shell pm path "$fixture" | grep -q '^package:'; then
  echo "Fixture package already present; refusing mutation." >&2; exit 2
fi
if "${adb_target[@]}" shell pm path "$pkg" | grep -q '^package:'; then
  echo "Installer already present; refusing mutation." >&2; exit 2
fi
trap cleanup EXIT
gradle -p apk-installer :app:assembleDebug :app:assembleDebugAndroidTest --no-daemon --stacktrace
bash apk-installer/ci/build-fixture.sh "$work/fixture.apk"
"${adb_target[@]}" push "$work/fixture.apk" /data/local/tmp/gc-apk-installer-fixture.apk
"${adb_target[@]}" install -t apk-installer/app/build/outputs/apk/debug/app-debug.apk
"${adb_target[@]}" install -t apk-installer/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"${adb_target[@]}" shell appops set --user 0 "$pkg" REQUEST_INSTALL_PACKAGES deny
"${adb_target[@]}" shell am instrument -w -r -e disposableEmulator true -e class com.goreecloud.apkinstaller.InstallerDeviceTest "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$work/results.txt"
grep -q 'OK (4 tests)' "$work/results.txt"
! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' "$work/results.txt"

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
bundle="${RUNNER_TEMP:?}/gc-apk-bundle"
bash apk-installer/ci/verify-ci-bundle.sh "$bundle" "${GC_APK_BUNDLE_DIGEST:?}"
adb_target=(adb -s "$serial")
fixture=com.goreecloud.apkinstaller.fixture
launch_fixture=com.goreecloud.apkinstaller.launchfixture
pkg=com.goreecloud.apkinstaller
work="$(mktemp -d)"
# Read only the bounded events tail from the already verified disposable target.
# Never clear the logs, emit raw reasons, dismiss windows or change test results.
event_evidence() {
  local phase="$1" summary
  echo "GC_APK_ANDROID_EVENT_PHASE: $phase"
  if summary=$(timeout 15 "${adb_target[@]}" logcat -b events -d -t 1000 -v brief -s am_anr:I am_crash:I '*:S' 2>/dev/null |
      python3 -B apk-installer/ci/summarize_android_events.py); then
    printf '%s\n' "$summary"
  else
    echo "GC_APK_ANDROID_EVENTS: collection unavailable"
  fi
}
cleanup() {
  "${adb_target[@]}" shell rm -f /data/local/tmp/gc-apk-installer-fixture.apk /data/local/tmp/gc-apk-installer-launch-fixture.apk >/dev/null 2>&1 || true
  "${adb_target[@]}" uninstall "$fixture" >/dev/null 2>&1 || true
  "${adb_target[@]}" uninstall "$launch_fixture" >/dev/null 2>&1 || true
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
if "${adb_target[@]}" shell pm path "$launch_fixture" | grep -q '^package:'; then
  echo "Launch fixture already present; refusing mutation." >&2; exit 2
fi
trap cleanup EXIT
"${adb_target[@]}" push "$bundle/fixture.apk" /data/local/tmp/gc-apk-installer-fixture.apk
"${adb_target[@]}" push "$bundle/launch-fixture.apk" /data/local/tmp/gc-apk-installer-launch-fixture.apk
"${adb_target[@]}" install -t "$bundle/app.apk"
"${adb_target[@]}" install -t "$bundle/test.apk"
"${adb_target[@]}" shell appops set --user 0 "$pkg" REQUEST_INSTALL_PACKAGES deny
event_evidence before-instrumentation
if ! "${adb_target[@]}" shell am instrument -w -r -e disposableEmulator true -e class com.goreecloud.apkinstaller.InstallerDeviceTest,com.goreecloud.apkinstaller.FocusDiagnosticsTest "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$work/results.txt"; then
  event_evidence instrumentation-command-failed
  exit 1
fi
event_evidence after-instrumentation
grep -q 'OK (8 tests)' "$work/results.txt"
grep -Fq 'GC_APK_CHECKPOINT: Open action launched exact newly installed fixture and retained completion' "$work/results.txt"
! grep -Eq 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed' "$work/results.txt"

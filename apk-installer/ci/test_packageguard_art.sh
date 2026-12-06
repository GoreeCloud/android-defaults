#!/usr/bin/env bash
# No package install, user APK, permission change, or physical device access.
set -euo pipefail
cd "$(dirname "$0")/../.."
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] || exit 2
source ci/emulator-only.sh
[[ "$#" -le 1 ]] || exit 2
expected_api="${1:-35}"
case "$expected_api" in
  26|35) ;;
  *) exit 2 ;;
esac
serial="$(goreecloud_require_disposable_emulator "$expected_api")"
[[ "$(adb devices | awk 'NR>1 && $2=="device"{print $1}')" == "$serial" ]] || exit 2
adb_target=(adb -s "$serial")
bundle="${RUNNER_TEMP:?}/gc-packageguard-art"
files=(positive.apk other.apk tampered.apk certificate.txt probe.jar)
[[ "$(sha256sum "$bundle/SHA256SUMS" | cut -d' ' -f1)" == "${GC_PACKAGEGUARD_ART_DIGEST:?}" ]] || exit 2
[[ "$(awk '{print $2}' "$bundle/SHA256SUMS" | paste -sd ' ' -)" == "${files[*]}" ]] || exit 2
(cd "$bundle"; sha256sum -c SHA256SUMS)
cert="$(cat "$bundle/certificate.txt")"
[[ "$cert" =~ ^[a-f0-9]{64}$ ]] || exit 2
remote="$("${adb_target[@]}" shell mktemp -d /data/local/tmp/gc-pg-art.XXXXXXXX | tr -d '\r')"
[[ "$remote" =~ ^/data/local/tmp/gc-pg-art\.[A-Za-z0-9]{8}$ ]] || exit 2
cleanup() {
  for name in "${files[@]}"; do
    "${adb_target[@]}" shell rm -f "$remote/$name" >/dev/null 2>&1 || true
  done
  "${adb_target[@]}" shell rmdir "$remote" >/dev/null 2>&1 || true
}
trap cleanup EXIT
for name in "${files[@]}"; do
  "${adb_target[@]}" push "$bundle/$name" "$remote/$name"
  local_hash="$(sha256sum "$bundle/$name" | cut -d' ' -f1)"
  remote_hash="$("${adb_target[@]}" shell sha256sum "$remote/$name" | cut -d' ' -f1 | tr -d '\r')"
  [[ "$local_hash" == "$remote_hash" ]] || exit 2
done
# Shell-context ART experiment only, not app sandbox/provider qualification.
result="$(timeout 90 "${adb_target[@]}" shell dalvikvm -cp "$remote/probe.jar" PackageGuardApiProbe "$remote/positive.apk" "$remote/other.apk" "$remote/tampered.apk" "$cert")"
printf '%s\n' "$result"
grep -Fxq 'PACKAGEGUARD_API: 9/9 verification assertions passed' <<<"$result"
printf 'PACKAGEGUARD_ART: API%s emulator shell-context probe passed; not app admission\n' "$expected_api"

#!/usr/bin/env bash
# Only verify explicitly named, disposable APKs. No network, device mutation or credentials.
set -euo pipefail
[[ "$#" == 2 ]] || { echo "Usage: verify-ci-bundle.sh DIRECTORY MANIFEST_SHA256" >&2; exit 2; }
bundle="$1"
expected="$2"
[[ "$expected" =~ ^[0-9a-f]{64}$ && -d "$bundle" && ! -L "$bundle" ]] || exit 2
: "${GITHUB_SHA:?}" "${GITHUB_RUN_ID:?}" "${ANDROID_HOME:?}"
[[ "$GITHUB_SHA" =~ ^[0-9a-f]{40}$ && "$GITHUB_RUN_ID" =~ ^[1-9][0-9]*$ ]] || exit 2
cd "$bundle"
# Reject additional entries, nonregular files and symlinks before using any file.
shopt -s dotglob nullglob
entries=(*)
[[ ${#entries[@]} == 7 ]] || { echo "Unexpected bundle entry count." >&2; exit 2; }
for name in app.apk test.apk fixture.apk launch-fixture.apk source-commit run-id SHA256SUMS; do
  [[ -f "$name" && ! -L "$name" && -s "$name" ]] || exit 2
done
[[ "$(stat -c %s SHA256SUMS)" -le 512 && "$(stat -c %s source-commit)" == 41 && "$(stat -c %s run-id)" -le 32 ]] || exit 2
for name in app.apk test.apk fixture.apk launch-fixture.apk; do
  [[ "$(stat -c %s "$name")" -le 134217728 ]] || exit 2
done
[[ "$(sha256sum SHA256SUMS | cut -d' ' -f1)" == "$expected" ]] || exit 2
# Compare a freshly generated manifest, rather than accepting paths from an artifact.
sha256sum app.apk test.apk fixture.apk launch-fixture.apk source-commit run-id | cmp - SHA256SUMS
printf '%s\n' "$GITHUB_SHA" | cmp - source-commit
printf '%s\n' "$GITHUB_RUN_ID" | cmp - run-id
tools="$ANDROID_HOME/build-tools/36.0.0"
signer() {
  local cert
  cert=$("$tools/apksigner" verify --print-certs "$1" | sed -n 's/^Signer #[0-9][0-9]* certificate SHA-256 digest: //p')
  [[ "$cert" =~ ^[0-9a-f]{64}$ ]] || exit 2
  printf '%s\n' "$cert"
}
app_cert=$(signer app.apk)
test_cert=$(signer test.apk)
fixture_cert=$(signer fixture.apk)
launch_cert=$(signer launch-fixture.apk)
[[ "$app_cert" == "$test_cert" && "$fixture_cert" != "$app_cert" && "$launch_cert" != "$app_cert" && "$launch_cert" != "$fixture_cert" ]] || exit 2
"$tools/aapt" dump badging app.apk | grep -F "package: name='com.goreecloud.apkinstaller'"
"$tools/aapt" dump badging test.apk | grep -F "package: name='com.goreecloud.apkinstaller.test'"
"$tools/aapt" dump badging fixture.apk | grep -F "package: name='com.goreecloud.apkinstaller.fixture'"
fixture_entries=$(unzip -Z1 fixture.apk)
if grep -Eq '(^classes.*\.dex$|^lib/)' <<< "$fixture_entries"; then exit 2; fi
fixture_permissions=$("$tools/aapt" dump permissions fixture.apk)
if grep -Fq 'uses-permission:' <<< "$fixture_permissions"; then exit 2; fi
"$tools/aapt" dump badging launch-fixture.apk | grep -F "package: name='com.goreecloud.apkinstaller.launchfixture'"
"$tools/aapt" dump badging launch-fixture.apk | grep -F "launchable-activity: name='com.goreecloud.apkinstaller.launchfixture.LaunchActivity'"
launch_entries=$(unzip -Z1 launch-fixture.apk)
[[ "$(grep -Ec '^classes.*\.dex$' <<< "$launch_entries")" == 1 ]]
grep -Fxq classes.dex <<< "$launch_entries"
! grep -Eq '^lib/' <<< "$launch_entries"
launch_permissions=$("$tools/aapt" dump permissions launch-fixture.apk)
! grep -Fq 'uses-permission:' <<< "$launch_permissions"
echo "Verified exact prerequisite APKs, source/run identity, separate inert fixture signer and checksums."

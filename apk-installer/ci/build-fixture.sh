#!/usr/bin/env bash
# Create a data-only synthetic APK, with its own disposable signing key.
# This script performs no ADB or device operations and never reads personal signing keys.
set -euo pipefail
umask 077
[[ "$#" == 1 ]] || { echo 'Usage: build-fixture.sh OUTPUT.apk' >&2; exit 2; }
out="$1"
[[ ! -e "$out" && ! -L "$out" ]] || { echo 'Refusing to overwrite fixture output.' >&2; exit 2; }
: "${ANDROID_HOME:?Android SDK required}"
tools="$ANDROID_HOME/build-tools/36.0.0"
platform="$ANDROID_HOME/platforms/android-37.1/android.jar"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cat >"$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.goreecloud.apkinstaller.fixture" android:versionCode="1" android:versionName="1.0">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
  <application android:label="APK Installer QA Fixture" android:hasCode="false" android:allowBackup="false"/>
</manifest>
XML
"$tools/aapt" package -f -M "$work/AndroidManifest.xml" -I "$platform" -F "$work/unsigned.apk"
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
# The password is a public test constant; key material exists only in this temp directory.
keytool -genkeypair -noprompt -alias fixture -keystore "$work/fixture.p12" -storetype PKCS12 \
  -storepass fixture-test-only -keypass fixture-test-only -keyalg RSA -keysize 2048 \
  -validity 30 -dname 'CN=GoreeCloud disposable APK fixture' >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/fixture.p12" --ks-key-alias fixture \
  --ks-pass pass:fixture-test-only --key-pass pass:fixture-test-only --out "$work/fixture.apk" "$work/aligned.apk"
"$tools/apksigner" verify --print-certs "$work/fixture.apk"
"$tools/aapt" dump badging "$work/fixture.apk" | grep -F "package: name='com.goreecloud.apkinstaller.fixture'"
# Refuse unexpected executable code or permissions in the inert fixture.
if unzip -Z1 "$work/fixture.apk" | grep -Eq '(^classes.*\.dex$|^lib/)'; then
  echo 'Unexpected executable code in fixture.' >&2; exit 1
fi
if "$tools/aapt" dump permissions "$work/fixture.apk" | grep -Fq 'uses-permission:'; then
  echo 'Unexpected permission in fixture.' >&2; exit 1
fi
# noclobber also guards the publication race.
(set -o noclobber; cat "$work/fixture.apk" > "$out")
echo "Synthetic fixture verified: $out"

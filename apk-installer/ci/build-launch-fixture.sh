#!/usr/bin/env bash
# Build only a reviewed, permission-free synthetic activity; no device operations.
set -euo pipefail
umask 077
[[ "$#" == 1 && ! -e "$1" && ! -L "$1" ]] || exit 2
out="$1"
: "${ANDROID_HOME:?Android SDK required}"
tools="$ANDROID_HOME/build-tools/36.0.0"
platform="$ANDROID_HOME/platforms/android-37.1/android.jar"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
mkdir "$work/classes" "$work/dex"
cat > "$work/AndroidManifest.xml" <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.goreecloud.apkinstaller.launchfixture" android:versionCode="1" android:versionName="1.0">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
  <application android:label="APK Installer Launch Fixture" android:allowBackup="false" android:theme="@android:style/Theme.Material.Light.NoActionBar">
    <activity android:name=".LaunchActivity" android:exported="true">
      <intent-filter>
        <action android:name="android.intent.action.MAIN"/>
        <category android:name="android.intent.category.LAUNCHER"/>
      </intent-filter>
    </activity>
  </application>
</manifest>
XML
cat > "$work/LaunchActivity.java" <<'JAVA'
package com.goreecloud.apkinstaller.launchfixture;
public final class LaunchActivity extends android.app.Activity {
    @Override public void onCreate(android.os.Bundle state) {
        super.onCreate(state);
        android.widget.TextView view = new android.widget.TextView(this);
        view.setText("GoreeCloud launch fixture opened");
        setContentView(view);
    }
}
JAVA
javac --release 8 -classpath "$platform" -d "$work/classes" "$work/LaunchActivity.java"
"$tools/d8" --min-api 26 --lib "$platform" --output "$work/dex" "$work/classes/com/goreecloud/apkinstaller/launchfixture/LaunchActivity.class"
"$tools/aapt2" link -I "$platform" --manifest "$work/AndroidManifest.xml" -o "$work/unsigned.apk"
(cd "$work/dex"; zip -q -0 "$work/unsigned.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
keytool -genkeypair -noprompt -alias fixture -keystore "$work/fixture.p12" -storetype PKCS12 \
  -storepass fixture-test-only -keypass fixture-test-only -keyalg RSA -keysize 2048 \
  -validity 30 -dname 'CN=GoreeCloud disposable launch fixture' >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/fixture.p12" --ks-key-alias fixture \
  --ks-pass pass:fixture-test-only --key-pass pass:fixture-test-only --out "$work/signed.apk" "$work/aligned.apk"
"$tools/apksigner" verify "$work/signed.apk"
"$tools/aapt" dump badging "$work/signed.apk" | grep -F "launchable-activity: name='com.goreecloud.apkinstaller.launchfixture.LaunchActivity'"
permissions=$("$tools/aapt" dump permissions "$work/signed.apk")
! grep -Fq 'uses-permission:' <<< "$permissions"
(set -o noclobber; cat "$work/signed.apk" > "$out")

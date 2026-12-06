#!/usr/bin/env python3
"""Build an isolated test-only APK with synthetic assets. No device operations."""
import hashlib
import os
from pathlib import Path
import sys
import tempfile
import zipfile
from test_packageguard_api import EXPECTED, PROBE
from test_packageguard_host import TOOLS, SIGNER, run

PKG = "com.goreecloud.apkinstaller.verifierprobe"
FILES = ("positive.apk", "other.apk", "tampered.apk", "certificate.txt")
SOURCE = Path(__file__).resolve().with_name("PackageGuardAppProbe.java")
MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android"
 package="com.goreecloud.apkinstaller.verifierprobe" android:versionCode="1" android:versionName="test-only">
 <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
 <application android:label="PackageGuard disposable probe" android:hasCode="true"
 android:testOnly="true" android:allowBackup="false" android:debuggable="true"/>
 <instrumentation android:name=".PackageGuardAppProbe" android:targetPackage="com.goreecloud.apkinstaller.verifierprobe"/>
</manifest>
"""

def checked(args):
    result = run(args, timeout=90)
    if result.returncode:
        raise RuntimeError("Probe build failed: " + Path(str(args[0])).name + ": " + result.stderr[-1200:])
    return result.stdout

def main():
    os.umask(0o077)
    if len(sys.argv) != 4:
        raise SystemExit("Usage: prepare_packageguard_app.py <pinned-jar> <sealed-art-dir> <new-output-dir>")
    jar = Path(sys.argv[1]).resolve(strict=True)
    if jar.stat().st_size != 506609 or hashlib.sha256(jar.read_bytes()).hexdigest() != EXPECTED:
        raise RuntimeError("Candidate mismatch")
    art = Path(sys.argv[2]).resolve(strict=True)
    checks = dict((name, h) for h, name in (l.split() for l in (art/"SHA256SUMS").read_text().splitlines()))
    if set(checks) != set(FILES) | {"probe.jar"}:
        raise RuntimeError("Unexpected fixture manifest")
    out = Path(sys.argv[3]).absolute()
    out.mkdir(mode=0o700, exist_ok=False)
    platform = Path(os.environ["ANDROID_HOME"]) / "platforms/android-37.1/android.jar"
    with tempfile.TemporaryDirectory(prefix="gc-packageguard-app-") as temp:
        p = Path(temp)
        assets = p/"assets"
        assets.mkdir()
        for name in FILES:
            f = art/name
            if not f.is_file() or not 0 < f.stat().st_size <= 1048576:
                raise RuntimeError("Fixture bounds")
            raw = f.read_bytes()
            if hashlib.sha256(raw).hexdigest() != checks[name]:
                raise RuntimeError("Fixture hash mismatch")
            (assets/name).write_bytes(raw)
        (p/"AndroidManifest.xml").write_text(MANIFEST)
        # Same reviewed probe body, packaged only to permit direct Java reference.
        src = p/"PackageGuardApiProbe.java"
        src.write_text("package " + PKG + ";\n" + PROBE.read_text())
        classes = p/"classes"
        classes.mkdir()
        checked(["javac","--release","8","-cp",str(jar)+os.pathsep+str(platform),
                 "-d",classes,src,SOURCE])
        inputs = sorted(classes.rglob("*.class"))
        if len(inputs) != 2:
            raise RuntimeError("Unexpected probe classes")
        dex = p/"dex"
        dex.mkdir()
        checked([TOOLS/"d8","--release","--min-api","26","--lib",platform,
                 "--output",dex,jar,*inputs])
        if sorted(x.name for x in dex.iterdir()) != ["classes.dex"]:
            raise RuntimeError("Unexpected DEX output")
        raw_apk = p/"unsigned.apk"
        checked([TOOLS/"aapt","package","-f","-M",p/"AndroidManifest.xml","-I",platform,
                 "-A",assets,"-F",raw_apk])
        with zipfile.ZipFile(raw_apk,"a",zipfile.ZIP_STORED) as z:
            z.write(dex/"classes.dex","classes.dex")
        checked([TOOLS/"zipalign","-f","4",raw_apk,p/"aligned.apk"])
        key = p/"probe.p12"
        checked(["keytool","-genkeypair","-noprompt","-alias","probe","-keystore",key,
                 "-storetype","PKCS12","-storepass","fixture-test-only","-keypass","fixture-test-only",
                 "-keyalg","RSA","-keysize","2048","-validity","30","-dname","CN=Disposable verifier probe"])
        apk = out/"probe-test.apk"
        checked([SIGNER,"sign","--ks",key,"--ks-key-alias","probe","--ks-pass","pass:fixture-test-only",
                 "--key-pass","pass:fixture-test-only","--out",apk,p/"aligned.apk"])
        checked([SIGNER,"verify","--min-sdk-version","26",apk])
        badging = checked([TOOLS/"aapt","dump","badging",apk])
        permissions = checked([TOOLS/"aapt","dump","permissions",apk])
        if ("package: name='"+PKG+"'") not in badging or "uses-permission" in permissions:
            raise RuntimeError("Unexpected package identity or permissions")
        with zipfile.ZipFile(apk) as z:
            names = z.namelist()
            if len(names)!=len(set(names)) or "classes.dex" not in names or any(n.startswith("lib/") for n in names):
                raise RuntimeError("Unexpected archive")
            for name in FILES:
                if hashlib.sha256(z.read("assets/"+name)).hexdigest()!=checks[name]:
                    raise RuntimeError("Embedded fixture differs")
        print("PACKAGEGUARD_APP_PREP: test-only identity, no requested permissions, signed assets verified")
        print(hashlib.sha256(apk.read_bytes()).hexdigest())

if __name__ == "__main__":
    main()

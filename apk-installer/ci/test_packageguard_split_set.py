#!/usr/bin/env python3
"""Host-only exact-current-signer controls for synthetic split APK sets.

No imported APKs, personal keys, network, ADB, or installation authority.
Matching current certificates is not a lineage, trust, or installability verdict.
"""
import hashlib
import os
from pathlib import Path
import struct
import tempfile
import zipfile

from test_packageguard_host import CERT, MAX_FIXTURE, SIGNER, TOOLS, run

APIS = (26, 28, 35)
PACKAGE = "com.goreecloud.apkinstaller.splitfixture"
PASSWORD = "fixture-test-only"


def checked(args, timeout=30):
    result = run(args, timeout=timeout)
    if result.returncode:
        raise RuntimeError("Synthetic fixture tool failed: " + Path(str(args[0])).name)
    return result.stdout


def key(path):
    checked(["keytool", "-genkeypair", "-noprompt", "-alias", "fixture",
             "-keystore", path, "-storetype", "PKCS12",
             "-storepass", PASSWORD, "-keypass", PASSWORD, "-keyalg", "RSA",
             "-keysize", "2048", "-validity", "30",
             "-dname", "CN=GoreeCloud disposable split fixture"])


def make(root, name, attrs, signing_key):
    manifest = root / (name + ".xml")
    unsigned = root / (name + "-unsigned.apk")
    aligned = root / (name + "-aligned.apk")
    signed = root / (name + ".apk")
    manifest.write_text(
        '<manifest xmlns:android="http://schemas.android.com/apk/res/android" '
        f'package="{PACKAGE}" android:versionCode="42" {attrs}>'
        '<uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>'
        '<application android:hasCode="false" android:allowBackup="false"/>'
        '</manifest>', encoding="utf-8")
    platform = Path(os.environ["ANDROID_HOME"]) / "platforms/android-37.1/android.jar"
    checked([TOOLS / "aapt2", "link", "-I", platform, "--manifest", manifest, "-o", unsigned])
    checked([TOOLS / "zipalign", "-f", "4", unsigned, aligned])
    checked([SIGNER, "sign", "--ks", signing_key, "--ks-key-alias", "fixture",
             "--ks-pass", "pass:" + PASSWORD, "--key-pass", "pass:" + PASSWORD,
             "--min-sdk-version", "26", "--out", signed, aligned])
    if not 0 < signed.stat().st_size <= MAX_FIXTURE:
        raise RuntimeError("Fixture exceeds synthetic size budget")
    with zipfile.ZipFile(signed) as z:
        if any(n.startswith("classes") and n.endswith(".dex") or n.startswith("lib/")
               for n in z.namelist()):
            raise RuntimeError("Executable code in fixture")
    return signed


def signer(path, api):
    if api not in APIS or not 0 < path.stat().st_size <= MAX_FIXTURE:
        raise RuntimeError("Outside fixture bounds")
    result = run([SIGNER, "verify", "--min-sdk-version", str(api),
                  "--max-sdk-version", str(api), "--print-certs", path])
    if result.returncode == 1:
        if "DOES NOT VERIFY" not in result.stderr + result.stdout:
            raise RuntimeError("Unexpected verifier failure")
        return None
    if result.returncode != 0:
        raise RuntimeError("Verifier execution failed")
    matches = CERT.findall(result.stdout)
    if len(matches) != 1:
        raise RuntimeError("Expected one current signer for synthetic fixture")
    return matches[0]


def consistent(paths, api):
    # Reference policy only: independently verify each selected APK on the
    # exact API, require one current signer per fixture and exact equality.
    evidence = [signer(path, api) for path in paths]
    return len(evidence) >= 2 and None not in evidence and len(set(evidence)) == 1


def check(condition, label):
    if not condition:
        raise RuntimeError("Failed control: " + label)
    print("PASS " + label, flush=True)


def main():
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix="gc-split-signer-") as tmp:
        root = Path(tmp)
        first, second = root / "first.p12", root / "second.p12"
        key(first)
        key(second)
        base = make(root, "base", "", first)
        feature_attrs = 'split="feature" android:isFeatureSplit="true"'
        feature = make(root, "feature", feature_attrs, first)
        config = make(root, "config", 'split="config.en" configForSplit="feature"', first)
        unrelated = make(root, "other", feature_attrs, second)
        originals = {p: hashlib.sha256(p.read_bytes()).hexdigest()
                     for p in (base, feature, config, unrelated)}
        raw = bytearray(feature.read_bytes())
        with zipfile.ZipFile(feature) as z:
            entry = z.getinfo("AndroidManifest.xml")
            off = entry.header_offset
            if raw[off:off + 4] != b"PK\x03\x04":
                raise RuntimeError("Unexpected local header")
            n, e = struct.unpack_from("<HH", raw, off + 26)
            start = off + 30 + n + e
            if entry.compress_size <= 0 or start + entry.compress_size > len(raw):
                raise RuntimeError("Fixture bounds")
            raw[start + entry.compress_size // 2] ^= 1
        bad = root / "tampered.apk"
        bad.write_bytes(raw)
        for api in APIS:
            check(consistent([base, feature, config], api), f"API {api} matching signed selected set")
            check(signer(unrelated, api) is not None and signer(unrelated, api) != signer(base, api),
                  f"API {api} independently valid different signer")
            check(not consistent([base, unrelated, config], api), f"API {api} mixed signer rejected")
            check(not consistent([base, bad, config], api), f"API {api} tampered member rejected")
        check(all(hashlib.sha256(p.read_bytes()).hexdigest() == d for p, d in originals.items()),
              "original fixtures unchanged")
        print("PACKAGEGUARD_SPLIT_HOST: 13/13 controls passed; no installation or trust verdict")


if __name__ == "__main__":
    main()

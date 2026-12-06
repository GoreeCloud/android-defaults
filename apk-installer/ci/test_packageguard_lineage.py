#!/usr/bin/env python3
"""Host-only reference fixtures for authorized APK signer rotation.

Uses only ephemeral keys and an inert synthetic package, never owner keys
or device data. Signature/lineage evidence is not a trust or install verdict.
"""
import hashlib
import os
from pathlib import Path
import re
import tempfile
import zipfile

from test_packageguard_host import CERT, SIGNER, TOOLS, generate, run

LINEAGE_CERT = re.compile(
    r"^Signer #[0-9]+ in lineage certificate SHA-256 digest: ([0-9a-f]{64})$", re.M
)


def checked(args):
    result = run(args, timeout=90)
    if result.returncode:
        raise RuntimeError(f"Synthetic {Path(str(args[0])).name} operation failed: {result.returncode}")
    return result.stdout


def current_cert(apk, sdk):
    output = checked([SIGNER, "verify", "--min-sdk-version", str(sdk),
                      "--max-sdk-version", str(sdk), "--verbose", "--print-certs", apk])
    certs = CERT.findall(output)
    if len(certs) != 1:
        raise RuntimeError("Expected one current signer at the selected API")
    return certs[0]


def require(condition, message):
    if not condition:
        raise RuntimeError(message)


def main():
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix="gc-packageguard-lineage-") as temporary:
        root = Path(temporary)
        seed = root / "seed.apk"
        digest = generate(seed)
        with zipfile.ZipFile(seed) as source, zipfile.ZipFile(
            root / "unsigned.apk", "w", zipfile.ZIP_STORED
        ) as target:
            for entry in source.infolist():
                if not entry.filename.upper().startswith("META-INF/"):
                    target.writestr(entry.filename, source.read(entry))
        aligned = root / "aligned.apk"
        checked([TOOLS / "zipalign", "-f", "4", root / "unsigned.apk", aligned])
        # Public test password; no persistent or user signing material.
        for name in ("old", "new", "other"):
            checked(["keytool", "-genkeypair", "-noprompt", "-alias", name,
                     "-keystore", root / (name + ".p12"), "-storetype", "PKCS12",
                     "-storepass", "fixture-test-only", "-keypass", "fixture-test-only",
                     "-keyalg", "RSA", "-keysize", "2048", "-validity", "30",
                     "-dname", "CN=GoreeCloud disposable " + name])

        def key(name):
            return ["--ks", root / (name + ".p12"), "--ks-key-alias", name,
                    "--ks-pass", "pass:fixture-test-only", "--key-pass", "pass:fixture-test-only"]

        apks = {name: root / (name + ".apk") for name in ("old", "new", "other", "rotated")}
        for name in ("old", "new", "other"):
            checked([SIGNER, "sign", *key(name), "--out", apks[name], aligned])
        lineage = root / "lineage.bin"
        checked([SIGNER, "rotate", "--out", lineage, "--old-signer", *key("old"),
                 "--new-signer", *key("new")])
        checked([SIGNER, "sign", "--lineage", lineage, "--rotation-min-sdk-version", "28",
                 *key("old"), "--next-signer", *key("new"), "--out", apks["rotated"], aligned])
        before = {name: hashlib.sha256(apk.read_bytes()).hexdigest()
                  for name, apk in apks.items()}
        certs = {name: current_cert(apks[name], 35) for name in ("old", "new", "other")}
        require(len(set(certs.values())) == 3, "Fixture signer identities must differ")
        for name in certs:
            require(all(current_cert(apks[name], api) == certs[name] for api in (26, 28)),
                    "Independent signer identity differs by API")
        print("PASS three independent positive signer identities", flush=True)
        require(current_cert(apks["rotated"], 26) == certs["old"],
                "Pre-rotation API must retain old signer")
        print("PASS API 26 uses original signer", flush=True)
        require(all(current_cert(apks["rotated"], api) == certs["new"] for api in (28, 35)),
                "Rotation-capable API must use new signer")
        print("PASS API 28 and 35 use rotated signer", flush=True)
        checked([SIGNER, "verify", "--min-sdk-version", "26", "--max-sdk-version", "35",
                 apks["rotated"]])
        embedded = LINEAGE_CERT.findall(checked([SIGNER, "lineage", "--in",
                                                 apks["rotated"], "--print-certs"]))
        require(embedded == [certs["old"], certs["new"]], "Embedded lineage order mismatch")
        print("PASS verified rotated APK has expected ordered lineage", flush=True)
        require(certs["other"] not in embedded, "Unrelated signer admitted to lineage")
        print("PASS unrelated valid signer is outside lineage", flush=True)
        # The same leaf certificate by itself is not evidence of rotation from the old key.
        leaf_only = run([SIGNER, "lineage", "--in", apks["new"], "--print-certs"])
        require(leaf_only.returncode == 1 and not LINEAGE_CERT.search(leaf_only.stdout),
                "Leaf-only fixture unexpectedly claims lineage")
        print("PASS leaf-only APK has no proof of predecessor", flush=True)
        require(hashlib.sha256(seed.read_bytes()).hexdigest() == digest and
                all(hashlib.sha256(apks[name].read_bytes()).hexdigest() == h
                    for name, h in before.items()), "Fixture changed during verification")
        print("PASS original fixture bytes unchanged", flush=True)
        print("PACKAGEGUARD_LINEAGE: 7/7 groups passed; no device/update eligibility verdict", flush=True)


if __name__ == "__main__":
    main()

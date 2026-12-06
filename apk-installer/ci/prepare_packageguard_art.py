#!/usr/bin/env python3
"""Prepare only synthetic fixtures and a standalone DEX probe, never an app APK."""
import hashlib
import os
from pathlib import Path
import struct
import sys
import zipfile
from test_packageguard_api import EXPECTED, PROBE
from test_packageguard_host import TOOLS, certificate, generate, run


def checked(args):
    result = run(args, timeout=90)
    if result.returncode:
        raise RuntimeError("Preparation command failed: " + Path(str(args[0])).name)


def main():
    os.umask(0o077)
    if len(sys.argv) != 3:
        raise SystemExit("Usage: prepare_packageguard_art.py <pinned-jar> <new-directory>")
    jar = Path(sys.argv[1]).resolve(strict=True)
    if not jar.is_file() or jar.stat().st_size != 506609 or hashlib.sha256(jar.read_bytes()).hexdigest() != EXPECTED:
        raise RuntimeError("Candidate provenance mismatch")
    out = Path(sys.argv[2]).absolute()
    out.mkdir(mode=0o700, exist_ok=False)
    first, other, bad = [out / name for name in ("positive.apk", "other.apk", "tampered.apk")]
    generate(first)
    generate(other)
    expected = certificate(first)
    if certificate(other) == expected:
        raise RuntimeError("Expected independent signers")
    raw = bytearray(first.read_bytes())
    with zipfile.ZipFile(first) as archive:
        entry = archive.getinfo("AndroidManifest.xml")
        off = entry.header_offset
        if raw[off:off+4] != b"PK\x03\x04":
            raise RuntimeError("Unexpected ZIP header")
        n, e = struct.unpack_from("<HH", raw, off+26)
        start = off+30+n+e
        if entry.compress_size <= 0 or start+entry.compress_size > len(raw):
            raise RuntimeError("Fixture entry bounds")
        raw[start+entry.compress_size//2] ^= 1
    bad.write_bytes(raw)
    (out / "certificate.txt").write_text(expected + "\n")
    classes = out / "classes"
    classes.mkdir()
    checked(["javac", "--release", "8", "-cp", jar, "-d", classes, PROBE])
    checked([TOOLS / "d8", "--release", "--min-api", "26", "--lib",
             Path(os.environ["ANDROID_HOME"]) / "platforms/android-37.1/android.jar",
             "--output", out / "probe.jar", jar, classes / "PackageGuardApiProbe.class"])
    with zipfile.ZipFile(out / "probe.jar") as archive:
        if archive.namelist() != ["classes.dex"]:
            raise RuntimeError("Unexpected DEX bundle entries")
    files = ["positive.apk", "other.apk", "tampered.apk", "certificate.txt", "probe.jar"]
    (out / "SHA256SUMS").write_text("".join(
        hashlib.sha256((out / name).read_bytes()).hexdigest() + "  " + name + "\n"
        for name in files))
    print("PACKAGEGUARD_ART_PREP: exact pinned candidate, synthetic fixtures and DEX ready")


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Offline host-only API probe of an exact Google Maven apksig candidate.

No APK inputs, owner signing keys, network calls or Android device operations.
The candidate JAR is not a production or Android-test dependency.
"""
import hashlib
import os
from pathlib import Path
import struct
import sys
import tempfile
import zipfile
from test_packageguard_host import certificate, generate, run

EXPECTED = "7ae2e5980c77d853e3513074ee7c822bbdcdcde1668889d17faa7fe8bc8aa821"
PROBE = Path(__file__).resolve().with_name("PackageGuardApiProbe.java")


def main():
    os.umask(0o077)
    if len(sys.argv) != 2:
        raise SystemExit("Usage: test_packageguard_api.py <reviewed apksig-9.5.0.jar>")
    jar = Path(sys.argv[1]).resolve(strict=True)
    if not jar.is_file() or jar.stat().st_size != 506609 or hashlib.sha256(jar.read_bytes()).hexdigest() != EXPECTED:
        raise RuntimeError("Candidate JAR differs from independently verified Google Maven artifact")
    with tempfile.TemporaryDirectory(prefix="gc-packageguard-api-") as temporary:
        root = Path(temporary)
        first, second, bad = root / "positive.apk", root / "other.apk", root / "tampered.apk"
        hashes = {first: generate(first), second: generate(second)}
        expected = certificate(first)
        raw = bytearray(first.read_bytes())
        with zipfile.ZipFile(first) as archive:
            entry = archive.getinfo("AndroidManifest.xml")
            offset = entry.header_offset
            if raw[offset:offset+4] != b"PK\x03\x04":
                raise RuntimeError("Unexpected local header")
            name, extra = struct.unpack_from("<HH", raw, offset+26)
            start = offset+30+name+extra
            if entry.compress_size <= 0 or start+entry.compress_size > len(raw):
                raise RuntimeError("Fixture entry bounds")
            raw[start+entry.compress_size//2] ^= 1
        bad.write_bytes(raw)
        result = run(["java", "--class-path", jar, PROBE, first, second, bad, expected], timeout=90)
        if result.returncode != 0 or "PACKAGEGUARD_API: 9/9" not in result.stdout:
            raise RuntimeError("JVM compatibility probe failed: " + result.stderr[-1500:])
        print(result.stdout, end="", flush=True)
        if any(hashlib.sha256(path.read_bytes()).hexdigest() != value for path, value in hashes.items()):
            raise RuntimeError("Original fixture changed")
        print("PASS original signed fixtures unchanged", flush=True)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
"""Host-only PackageGuard reference tests with disposable inert APKs.

No input APKs, personal signing keys, network calls or ADB operations.
Signature validity and current certificate equality do not establish trust
or Android signing-lineage compatibility.
"""
import hashlib
import os
from pathlib import Path
import re
import struct
import subprocess
import tempfile
import zipfile

HERE = Path(__file__).resolve().parent
TOOLS = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "36.0.0"
SIGNER = TOOLS / "apksigner"
FIXTURE = HERE / "build-fixture.sh"
CERT = re.compile(r"^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$", re.M)
MAX_FIXTURE = 1024 * 1024


def run(args, timeout=30):
    return subprocess.run([str(x) for x in args], capture_output=True, text=True,
                          timeout=timeout, check=False)


def verify(path):
    return run([SIGNER, "verify", "--min-sdk-version", "26", "--verbose", "--print-certs", path])


def certificate(path):
    result = verify(path)
    if result.returncode != 0:
        raise RuntimeError("Signed positive fixture failed verification")
    certs = CERT.findall(result.stdout)
    if len(certs) != 1:
        raise RuntimeError("Expected exactly one verified fixture signer")
    return certs[0]


def require_rejected(path):
    result = verify(path)
    if result.returncode != 1:
        raise RuntimeError("Expected signature-verification rejection, not tool failure")
    if not re.search(r"DOES NOT VERIFY|ApkFormatException|ZipFormatException|Malformed|ZIP|zip|signature",
                     result.stdout + result.stderr, re.I):
        raise RuntimeError("Missing recognizable rejection evidence")
    print("PASS rejects", path.name, flush=True)


def generate(path):
    result = run(["bash", FIXTURE, path], timeout=90)
    if result.returncode != 0 or not path.is_file() or not 0 < path.stat().st_size <= MAX_FIXTURE:
        raise RuntimeError("Inert fixture generation failed")
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix="gc-packageguard-host-") as temporary:
        root = Path(temporary)
        one, two = root / "signed.apk", root / "other-signer.apk"
        initial = {one: generate(one), two: generate(two)}
        first, second = certificate(one), certificate(two)
        print("PASS independently signed positive fixtures", flush=True)
        if certificate(one) != first:
            raise RuntimeError("Current certificate is not repeatable")
        print("PASS same-current-certificate comparison", flush=True)
        if first == second:
            raise RuntimeError("Independent signers unexpectedly equal")
        print("PASS distinguishes two valid APKs with different current certificates", flush=True)

        raw = bytearray(one.read_bytes())
        with zipfile.ZipFile(one) as archive:
            item = archive.getinfo("AndroidManifest.xml")
            off = item.header_offset
            if raw[off:off + 4] != b"PK\x03\x04" or item.compress_size <= 0:
                raise RuntimeError("Unexpected fixture local header")
            name_len, extra_len = struct.unpack_from("<HH", raw, off + 26)
            pos = off + 30 + name_len + extra_len
            if not pos + item.compress_size <= len(raw):
                raise RuntimeError("Fixture entry out of bounds")
            raw[pos + item.compress_size // 2] ^= 1
            (root / "tampered.apk").write_bytes(raw)
            with zipfile.ZipFile(root / "unsigned-repack.apk", "w", zipfile.ZIP_DEFLATED) as out:
                for entry in archive.infolist():
                    if not entry.filename.upper().startswith("META-INF/"):
                        out.writestr(entry.filename, archive.read(entry))
        original = one.read_bytes()
        if original[-22:-18] != b"PK\x05\x06":
            raise RuntimeError("Expected comment-free disposable ZIP")
        (root / "truncated.apk").write_bytes(original[:-22])
        (root / "trailing-data.apk").write_bytes(original + b"GC synthetic trailing bytes")
        for name in ("tampered.apk", "truncated.apk", "trailing-data.apk", "unsigned-repack.apk"):
            require_rejected(root / name)
        for path, digest in initial.items():
            if hashlib.sha256(path.read_bytes()).hexdigest() != digest:
                raise RuntimeError("Original fixture changed")
        if certificate(one) != first or certificate(two) != second:
            raise RuntimeError("Positive controls failed after negative controls")
        print("PASS originals unchanged and both positive controls still verify", flush=True)
        print("PACKAGEGUARD_HOST: 8/8 control groups passed; no trust/lineage verdict", flush=True)


if __name__ == "__main__":
    main()

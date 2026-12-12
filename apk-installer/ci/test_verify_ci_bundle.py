#!/usr/bin/env python3
"""Offline negative controls for the same-run CI bundle admission script."""
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

VERIFIER = Path(__file__).resolve().with_name("verify-ci-bundle.sh")
NAMES = ("app.apk", "test.apk", "fixture.apk", "launch-fixture.apk", "source-commit", "run-id")


class BundleRejectionTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="gc-apk-bundle-test-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.bundle = self.root / "bundle"
        self.bundle.mkdir()
        for name in NAMES[:4]:
            (self.bundle / name).write_bytes(b"synthetic test bytes only")
        (self.bundle / "source-commit").write_text("a" * 40 + "\n")
        (self.bundle / "run-id").write_text("123\n")
        # A marker distinguishes rejection before cryptographic inspection from
        # a test that merely fails because the SDK is unavailable.
        sdk = self.root / "sdk"
        tools = sdk / "build-tools" / "36.0.0"
        tools.mkdir(parents=True)
        self.marker = self.root / "signer-invoked"
        signer = tools / "apksigner"
        signer.write_text('#!/bin/bash\ntouch "$GC_TEST_SIGNER_MARKER"\nexit 99\n')
        signer.chmod(0o700)
        self.env = dict(os.environ, GITHUB_SHA="a" * 40, GITHUB_RUN_ID="123",
                        ANDROID_HOME=str(sdk), GC_TEST_SIGNER_MARKER=str(self.marker))
        self.digest = self.seal()

    def seal(self):
        manifest = "".join(
            hashlib.sha256((self.bundle / name).read_bytes()).hexdigest() + "  " + name + "\n"
            for name in NAMES
        )
        (self.bundle / "SHA256SUMS").write_text(manifest)
        return hashlib.sha256(manifest.encode()).hexdigest()

    def invoke(self, digest):
        return subprocess.run(["bash", str(VERIFIER), str(self.bundle), digest],
                              env=self.env, capture_output=True, text=True, timeout=10)

    def reject(self, digest=None):
        result = self.invoke(digest if digest is not None else self.digest)
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.marker.exists(), "Malformed input reached signer")

    def test_valid_metadata_reaches_signer_control(self):
        self.assertNotEqual(self.invoke(self.digest).returncode, 0)
        self.assertTrue(self.marker.exists(), "Control must reach stub signer")

    def test_missing_launch_fixture(self):
        (self.bundle / "launch-fixture.apk").unlink()
        self.reject()

    def test_changed_launch_fixture(self):
        (self.bundle / "launch-fixture.apk").write_bytes(b"tampered launch fixture")
        self.reject()

    def test_symlink_launch_fixture(self):
        (self.bundle / "launch-fixture.apk").unlink()
        (self.bundle / "launch-fixture.apk").symlink_to("fixture.apk")
        self.reject()

    def test_wrong_digest(self):
        self.reject("0" * 64)

    def test_changed_apk(self):
        (self.bundle / "app.apk").write_bytes(b"tampered")
        self.reject()

    def test_extra_entry(self):
        (self.bundle / "extra").touch()
        self.reject()

    def test_hidden_entry(self):
        (self.bundle / ".extra").touch()
        self.reject()

    def test_missing_entry(self):
        (self.bundle / "test.apk").unlink()
        self.reject()

    def test_symlink(self):
        (self.bundle / "test.apk").unlink()
        (self.bundle / "test.apk").symlink_to("app.apk")
        self.reject()

    def test_wrong_source_even_if_resealed(self):
        (self.bundle / "source-commit").write_text("b" * 40 + "\n")
        self.reject(self.seal())

    def test_wrong_run_even_if_resealed(self):
        (self.bundle / "run-id").write_text("124\n")
        self.reject(self.seal())

    def test_empty_apk(self):
        (self.bundle / "fixture.apk").write_bytes(b"")
        self.reject(self.seal())

    def test_oversized_apk(self):
        with (self.bundle / "app.apk").open("wb") as stream:
            stream.truncate(134217729)
        self.reject()

    def test_path_substitution_in_manifest(self):
        path = self.bundle / "SHA256SUMS"
        manifest = path.read_text().replace("app.apk", "../app.apk")
        path.write_text(manifest)
        self.reject(hashlib.sha256(manifest.encode()).hexdigest())


if __name__ == "__main__":
    unittest.main(verbosity=2)

#!/usr/bin/env python3
"""Read-only compiled debug APK manifest contract, not a malware detector."""
import os
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET

A = "{http://schemas.android.com/apk/res/android}"
PACKAGE = "com.goreecloud.apkinstaller"
INTERNAL = PACKAGE + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
EXPECTED = {
    ("activity", PACKAGE + ".MainActivity"): ("true", None),
    ("activity", PACKAGE + ".ConfirmationActivity"): ("false", None),
    ("receiver", PACKAGE + ".InstallResultReceiver"): ("false", None),
    ("receiver", "androidx.profileinstaller.ProfileInstallReceiver"): ("true", "android.permission.DUMP"),
    ("provider", "androidx.startup.InitializationProvider"): ("false", None),
    ("provider", "androidx.core.content.FileProvider"): ("false", None),
}
MAX_XML = 256 * 1024


def require(condition, reason):
    if not condition:
        raise ValueError(reason)


def inspect(xml):
    require(0 < len(xml) <= MAX_XML and b"<!DOCTYPE" not in xml.upper()
            and b"<!ENTITY" not in xml.upper(), "Unexpected XML")
    root = ET.fromstring(xml)
    require(root.tag == "manifest" and root.get("package") == PACKAGE, "Unexpected package")
    permission_nodes = [e for e in root if e.tag.startswith("uses-permission")]
    require(all(e.tag == "uses-permission" and set(e.attrib) == {A + "name"}
                for e in permission_nodes), "Permission attributes changed")
    permissions = [e.get(A + "name") for e in permission_nodes]
    require(sorted(permissions) == sorted(["android.permission.REQUEST_INSTALL_PACKAGES", INTERNAL]),
            "Permission contract changed")
    definitions = root.findall("permission")
    require(len(definitions) == 1 and definitions[0].get(A + "name") == INTERNAL
            and definitions[0].get(A + "protectionLevel") in ("0x2", "signature", "2"),
            "Internal permission contract changed")
    queries = root.findall("queries")
    require(len(queries) == 1, "Query contract changed")
    intents = []
    for intent in queries[0]:
        require(intent.tag == "intent" and len(intent) == 2, "Unexpected visibility query")
        actions = intent.findall("action")
        categories = intent.findall("category")
        require(len(actions) == len(categories) == 1, "Unexpected visibility intent")
        intents.append((actions[0].get(A + "name"), categories[0].get(A + "name")))
    require(sorted(intents) == sorted([
        ("android.intent.action.MAIN", "android.intent.category.LAUNCHER"),
        ("android.intent.action.MAIN", "android.intent.category.INFO"),
    ]), "Query contract changed")
    apps = root.findall("application")
    require(len(apps) == 1, "Unexpected application count")
    app = apps[0]
    require(app.get(A + "debuggable") == "true" and app.get(A + "allowBackup") == "false",
            "Debug/backup contract changed")
    require(app.get(A + "permission") is None and app.get(A + "sharedUserId") is None
            and root.get(A + "sharedUserId") is None, "Unexpected application privilege")
    observed = {}
    for e in app:
        if e.tag in ("activity", "activity-alias", "service", "receiver", "provider"):
            key = (e.tag, e.get(A + "name"))
            require(key not in observed, "Duplicate component")
            observed[key] = (e.get(A + "exported"), e.get(A + "permission"))
            if e.tag == "provider":
                expected_authority = {
                    "androidx.core.content.FileProvider": PACKAGE + ".test-fixture",
                    "androidx.startup.InitializationProvider": PACKAGE + ".androidx-startup",
                }.get(key[1])
                require(e.get(A + "readPermission") is None and e.get(A + "writePermission") is None,
                        "Provider access contract changed")
                require(expected_authority is not None and e.get(A + "authorities") == expected_authority,
                        "Provider authority changed")
                require(e.get(A + "grantUriPermissions", "false") ==
                        ("true" if key[1] == "androidx.core.content.FileProvider" else "false"),
                        "Provider URI grant changed")
    require(observed == EXPECTED, "Component exposure contract changed")
    return {"permissions": len(permissions), "components": len(observed), "visibility_queries": len(intents)}


def main():
    require(len(sys.argv) == 2, "Expected one built debug APK")
    path = Path(sys.argv[1])
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= 134217728,
            "Outside artifact bounds")
    analyzer = Path(os.environ["ANDROID_HOME"]) / "cmdline-tools/latest/bin/apkanalyzer"
    require(analyzer.is_file(), "SDK manifest analyzer unavailable")
    result = subprocess.run([str(analyzer), "manifest", "print", str(path.resolve())],
                            capture_output=True, timeout=30, check=True)
    print("APK_MANIFEST_CONTRACT:", inspect(result.stdout), "debug artifact only; not malware clearance")


if __name__ == "__main__":
    main()

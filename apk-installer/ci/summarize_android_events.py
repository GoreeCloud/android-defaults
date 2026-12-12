#!/usr/bin/env python3
"""Sanitized evidence from Android API 35 am_anr/am_crash events.

The event schema starts with user, pid, package/process and flags. Reasons,
exception messages, paths, unknown identities and timestamps are never emitted.
This is retrospective evidence, not proof that an event caused a UI failure.
"""
from collections import Counter
import re
import sys

MAX_BYTES = 2 * 1024 * 1024
MAX_LINES = 2000
KNOWN = {
    "com.goreecloud.apkinstaller": "installer",
    "com.goreecloud.apkinstaller.test": "instrumentation",
    "com.goreecloud.apkinstaller.fixture": "fixture",
    "com.goreecloud.apkinstaller.launchfixture": "launch-fixture",
    "com.android.systemui": "system-ui",
    "system_server": "system-server",
    "android": "android",
    "com.android.launcher3": "launcher",
    "com.google.android.apps.nexuslauncher": "launcher",
    "com.google.android.gms": "play-services",
    "com.google.android.gms.persistent": "play-services",
    "com.google.android.packageinstaller": "package-installer",
    "com.android.packageinstaller": "package-installer",
    "com.google.android.permissioncontroller": "permission-controller",
    "com.android.permissioncontroller": "permission-controller",
}
LINE = re.compile(rb"^[VDIWEF]/(am_anr|am_crash)\s*\(\s*[0-9]+\):\s*\[([0-9]+),\s*([0-9]+),\s*([^,\]\r\n]{1,160}),\s*(-?[0-9]+),")


def summarize(raw):
    if len(raw) > MAX_BYTES or raw.count(b"\n") > MAX_LINES:
        return {"status": "bounded-input-exceeded", "counts": {}}
    counts = Counter()
    malformed = 0
    for line in raw.splitlines():
        if not re.match(rb"^[VDIWEF]/(?:am_anr|am_crash)(?:\s|\()", line):
            continue
        match = LINE.match(line)
        if match is None or len(line) > 65536:
            malformed += 1
            continue
        tag = match[1].decode("ascii")
        identity = KNOWN.get(match[4].decode("ascii", errors="replace").strip(), "other")
        counts[tag + ":" + identity] += 1
    return {"status": "observed", "counts": dict(sorted(counts.items())), "unparsed": malformed}


def main():
    import json
    data = sys.stdin.buffer.read(MAX_BYTES + 1)
    result = summarize(data)
    print("GC_APK_ANDROID_EVENTS " + json.dumps(result, sort_keys=True))
    return 0 if result["status"] == "observed" else 2


if __name__ == "__main__":
    sys.exit(main())

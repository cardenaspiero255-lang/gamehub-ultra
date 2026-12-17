#!/usr/bin/env python3
"""Select the fixed Gradle build graph for one device-validation matrix shard."""

import os
import subprocess
import sys


COMMON_ARGS = [
    "--build-cache",
    "--parallel",
    "--max-workers=12",
    "--configuration-cache",
    "--configuration-cache-problems=fail",
    "--stacktrace",
]


def gradle_command(shard):
    if shard == "release-apk":
        tasks = [":app:assembleRelease"]
    elif shard == "ui":
        tasks = [":app:assembleDebug", ":app:assembleDebugAndroidTest"]
    elif shard in {"baseline", "macro-startup", "macro-library", "macro-settings"}:
        tasks = [
            ":app:assembleNonMinifiedRelease",
            ":baseline-profile:assembleNonMinifiedRelease",
        ]
    else:
        raise ValueError("Unsupported device-validation shard.")

    return ["gradle", *tasks, *COMMON_ARGS]


def main():
    shard = os.environ.get("VALIDATION_SHARD", "")
    try:
        command = gradle_command(shard)
    except ValueError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 2
    return subprocess.run(command, check=False).returncode


if __name__ == "__main__":
    raise SystemExit(main())

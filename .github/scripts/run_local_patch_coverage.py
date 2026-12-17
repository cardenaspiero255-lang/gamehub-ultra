#!/usr/bin/env python3
"""Resolve trusted GitHub revision metadata and invoke the local JaCoCo patch gate."""

import argparse
import os
import subprocess
import sys
from pathlib import Path


def resolve_revisions(env, *, run=None):
    runner = run or subprocess.run
    head = (env.get("PATCH_HEAD_SHA") or env.get("GITHUB_SHA") or "").strip()
    if not head or any(char not in "0123456789abcdefABCDEF" for char in head) or len(head) != 40:
        raise ValueError("A full trusted patch HEAD SHA is required.")

    base = (env.get("PATCH_BASE_SHA") or "").strip()
    if not base or (set(base) == {"0"}):
        result = runner(
            ["git", "rev-parse", f"{head}^"],
            check=False,
            text=True,
            capture_output=True,
        )
        if result.returncode != 0:
            raise ValueError("Unable to resolve the patch base commit.")
        base = result.stdout.strip()

    if len(base) != 40 or any(char not in "0123456789abcdefABCDEF" for char in base):
        raise ValueError("A full trusted patch BASE SHA is required.")
    return base, head


def build_command(env, *, xml_path, minimum=90.0, run=None):
    base, head = resolve_revisions(env, run=run)
    script = Path(__file__).with_name("local_patch_coverage.py")
    return [
        sys.executable,
        str(script),
        "--xml",
        str(xml_path),
        "--base",
        base,
        "--head",
        head,
        "--min-patch-line",
        str(minimum),
    ]


def main(argv=None):
    parser = argparse.ArgumentParser()
    parser.add_argument("--xml", required=True, type=Path)
    parser.add_argument("--min-patch-line", type=float, default=90.0)
    args = parser.parse_args(argv)
    try:
        command = build_command(
            os.environ,
            xml_path=args.xml,
            minimum=args.min_patch_line,
        )
    except ValueError as error:
        print(f"::error::{error}", file=sys.stderr)
        return 2
    return subprocess.run(command, check=False).returncode


if __name__ == "__main__":
    raise SystemExit(main())

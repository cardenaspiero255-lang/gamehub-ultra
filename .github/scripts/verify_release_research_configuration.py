#!/usr/bin/env python3
"""Validate trusted release research configuration without shell secret expansion."""

import os
import sys


def validate_configuration(env, *, set_ready=False):
    """Return (accepted, generic_messages); never include credential values."""
    messages = []
    publishable_key = env.get("SUPABASE_PUBLISHABLE_KEY", "")
    if not isinstance(publishable_key, str) or not publishable_key.strip():
        return False, [
            "::error::SUPABASE_PUBLISHABLE_KEY is empty or whitespace-only; "
            "refusing trusted release."
        ]

    supabase_url = env.get("SUPABASE_URL", "")
    if not isinstance(supabase_url, str) or not supabase_url.strip():
        messages.append(
            "::notice::SUPABASE_URL is empty; Android uses the checked-in "
            "production fallback."
        )

    if set_ready:
        github_env = env.get("GITHUB_ENV", "")
        if not isinstance(github_env, str) or not github_env.strip():
            return False, messages + [
                "::error::GITHUB_ENV is unavailable; release readiness cannot be recorded."
            ]
        try:
            with open(github_env, "a", encoding="utf-8") as output:
                output.write("RESEARCH_RELEASE_READY=true\n")
        except OSError:
            return False, messages + [
                "::error::Unable to record release research readiness."
            ]

    return True, messages


def main(argv=None):
    args = sys.argv[1:] if argv is None else argv
    accepted, messages = validate_configuration(
        os.environ,
        set_ready="--set-ready" in args,
    )
    for message in messages:
        print(message)
    return 0 if accepted else 1


if __name__ == "__main__":
    raise SystemExit(main())

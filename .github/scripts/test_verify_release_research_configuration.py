#!/usr/bin/env python3
"""Regression tests for the trusted release research configuration guard."""

import os
import tempfile
import unittest
from unittest.mock import patch

from verify_release_research_configuration import validate_configuration


class VerifyReleaseResearchConfigurationTests(unittest.TestCase):
    def test_missing_publishable_key_fails_without_leaking_value(self):
        ok, messages = validate_configuration({"SUPABASE_PUBLISHABLE_KEY": ""})
        self.assertFalse(ok)
        self.assertTrue(any("empty or whitespace-only" in item for item in messages))
        self.assertNotIn("SUPABASE_PUBLISHABLE_KEY=", "\n".join(messages))

    def test_whitespace_only_publishable_key_fails(self):
        ok, messages = validate_configuration({"SUPABASE_PUBLISHABLE_KEY": " \t\n "})
        self.assertFalse(ok)
        self.assertTrue(messages)

    def test_valid_key_and_url_pass(self):
        ok, messages = validate_configuration({
            "SUPABASE_PUBLISHABLE_KEY": "sb_publishable_example",
            "SUPABASE_URL": "https://example.supabase.co",
        })
        self.assertTrue(ok)
        self.assertEqual(messages, [])

    def test_missing_url_is_nonfatal_and_reports_checked_in_fallback(self):
        ok, messages = validate_configuration({
            "SUPABASE_PUBLISHABLE_KEY": "sb_publishable_example",
        })
        self.assertTrue(ok)
        self.assertTrue(any("checked-in production fallback" in item for item in messages))

    def test_set_ready_writes_only_after_valid_configuration(self):
        with tempfile.NamedTemporaryFile(mode="w+", encoding="utf-8") as output:
            ok, messages = validate_configuration({
                "SUPABASE_PUBLISHABLE_KEY": "sb_publishable_example",
                "SUPABASE_URL": "https://example.supabase.co",
                "GITHUB_ENV": output.name,
            }, set_ready=True)
            self.assertTrue(ok)
            output.seek(0)
            self.assertEqual(output.read(), "RESEARCH_RELEASE_READY=true\n")

    def test_set_ready_without_github_env_fails_closed(self):
        ok, messages = validate_configuration({
            "SUPABASE_PUBLISHABLE_KEY": "sb_publishable_example",
        }, set_ready=True)
        self.assertFalse(ok)
        self.assertTrue(any("GITHUB_ENV" in item for item in messages))


if __name__ == "__main__":
    unittest.main()

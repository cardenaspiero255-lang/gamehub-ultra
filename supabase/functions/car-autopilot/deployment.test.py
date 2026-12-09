"""Verify Supabase deployment configuration using the Python standard library.

This test runs offline in GitHub Actions. No Supabase credentials are accessed.
"""
from pathlib import Path
import tomllib
import unittest

SUPABASE = Path(__file__).resolve().parents[2]
CONFIG = SUPABASE / "config.toml"
CAR_ENTRYPOINT = SUPABASE / "functions/car-autopilot/index.mjs"
EPIC_ENTRYPOINT = SUPABASE / "functions/epic-oauth-exchange/index.ts"
EPIC_HANDLER = SUPABASE / "functions/epic-oauth-exchange/handler.ts"
MIGRATION = SUPABASE / "migrations/20261013180000_car_autopilot_dispatch.sql"
EPIC_MIGRATION = SUPABASE / "migrations/20261208190000_epic_oauth_states.sql"


class DeploymentContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.parsed = tomllib.loads(CONFIG.read_text(encoding="utf-8"))

    def test_only_reviewed_jwt_exceptions_are_public(self):
        functions = self.parsed.get("functions")
        self.assertIsInstance(functions, dict)
        expected = {"car-autopilot", "epic-oauth-exchange"}
        actual = {
            name for name, spec in functions.items()
            if spec.get("verify_jwt") is False
        }
        self.assertEqual(actual, expected)

        self.assertEqual(
            functions["car-autopilot"].get("entrypoint"),
            "./functions/car-autopilot/index.mjs",
        )
        self.assertEqual(
            functions["epic-oauth-exchange"].get("entrypoint"),
            "./functions/epic-oauth-exchange/index.ts",
        )

        handler = EPIC_HANDLER.read_text(encoding="utf-8")
        self.assertIn('action === "begin"', handler)
        self.assertIn('action !== "exchange"', handler)
        self.assertIn("consume_epic_oauth_state", handler)
        self.assertIn("validAuthorizationCode", handler)
        self.assertIn("no-store", handler)

    def test_entrypoints_resolve_to_real_local_files(self):
        for name, expected_path in (
            ("car-autopilot", CAR_ENTRYPOINT),
            ("epic-oauth-exchange", EPIC_ENTRYPOINT),
        ):
            value = self.parsed["functions"][name].get("entrypoint")
            entrypoint = (SUPABASE / value).resolve(strict=True)
            self.assertEqual(entrypoint, expected_path.resolve(strict=True))
            self.assertIn("Deno.serve(", entrypoint.read_text(encoding="utf-8"))

    def test_reviewed_sql_migrations_are_present(self):
        self.assertTrue(MIGRATION.is_file())
        sql = MIGRATION.read_text(encoding="utf-8")
        self.assertIn("pg_advisory_xact_lock", sql)
        self.assertIn("security invoker", sql.lower())
        self.assertIn("enable row level security", sql.lower())

        self.assertTrue(EPIC_MIGRATION.is_file())
        epic_sql = EPIC_MIGRATION.read_text(encoding="utf-8")
        self.assertIn("enable row level security", epic_sql.lower())
        self.assertIn("consume_epic_oauth_state", epic_sql)
        self.assertIn("grant execute", epic_sql.lower())


if __name__ == "__main__":
    unittest.main()

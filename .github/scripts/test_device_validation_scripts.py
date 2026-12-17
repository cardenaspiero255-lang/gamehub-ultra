#!/usr/bin/env python3
"""Contract tests for the extracted device-validation shard commands."""

import pathlib
import subprocess
import unittest

from run_device_validation_build import gradle_command


ROOT = pathlib.Path(__file__).resolve().parent


class DeviceValidationScriptTests(unittest.TestCase):
    def test_release_apk_uses_release_assembly(self):
        command = gradle_command("release-apk")
        self.assertIn(":app:assembleRelease", command)
        self.assertNotIn(":app:assembleDebug", command)

    def test_ui_shard_builds_debug_and_android_test_apks(self):
        command = gradle_command("ui")
        self.assertIn(":app:assembleDebug", command)
        self.assertIn(":app:assembleDebugAndroidTest", command)

    def test_baseline_and_macro_shards_build_non_minified_release(self):
        for shard in ("baseline", "macro-startup", "macro-library", "macro-settings"):
            command = gradle_command(shard)
            self.assertIn(":app:assembleNonMinifiedRelease", command)
            self.assertIn(":baseline-profile:assembleNonMinifiedRelease", command)

    def test_unknown_shard_is_rejected(self):
        with self.assertRaises(ValueError):
            gradle_command("unexpected")

    def test_validation_script_has_valid_bash_syntax(self):
        script = ROOT / "validate_device_validation_shard.sh"
        result = subprocess.run(
            ["bash", "-n", str(script)],
            capture_output=True,
            text=True,
            check=False,
        )
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_validation_script_covers_every_matrix_shard(self):
        source = (ROOT / "validate_device_validation_shard.sh").read_text(encoding="utf-8")
        for shard in ("release-apk", "ui", "baseline", "macro-startup", "macro-library", "macro-settings"):
            self.assertIn(shard, source)
        self.assertIn("Required performance tests were skipped", source)
        self.assertIn("adb uninstall", source)


if __name__ == "__main__":
    unittest.main()

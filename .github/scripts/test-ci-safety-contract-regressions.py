#!/usr/bin/env python3
from __future__ import annotations

import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ANDROID = ROOT / ".github/workflows/android.yml"
SMOKE = ROOT / ".github/workflows/supabase-research-smoke.yml"
COVERAGE = ROOT / ".github/workflows/coverage.yml"
COVERAGE_POST = ROOT / ".github/workflows/coverage-post-processing.yml"
SHADOW_METRICS = ROOT / ".github/workflows/ci-metrics-shadow.yml"
CHECKER = ROOT / ".github/scripts/check-ci-safety-contract.py"
CONTRACT = ROOT / ".github/scripts/test-ci-safety-contract.sh"
DEVICE_BUILD_SCRIPT = ROOT / ".github/scripts/run_device_validation_build.py"
DEVICE_VALIDATE_SCRIPT = ROOT / ".github/scripts/validate_device_validation_shard.sh"
RELEASE_GUARD_SCRIPT = ROOT / ".github/scripts/verify_release_research_configuration.py"
PATCH_RUNNER_SCRIPT = ROOT / ".github/scripts/run_local_patch_coverage.py"
SETTINGS = ROOT / "settings.gradle.kts"
APP_GRADLE = ROOT / "app/build.gradle.kts"


def run_contract(root: Path) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["bash", str(root / ".github/scripts/test-ci-safety-contract.sh")],
        cwd=root,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        check=False,
    )


def current_contract_must_pass() -> None:
    result = run_contract(ROOT)
    if result.returncode != 0:
        raise SystemExit(
            "Current optimized workflows must satisfy the CI contract.\n"
            f"--- contract output ---\n{result.stdout}"
        )


def robolectric_mirror_contract_cases() -> None:
    """Require the rate-limit mitigation for both Robolectric download paths."""
    settings = SETTINGS.read_text(encoding="utf-8")
    app_gradle = APP_GRADLE.read_text(encoding="utf-8")
    mirror_url = "https://maven-central.storage-download.googleapis.com/maven2/"

    resolution = settings.split("dependencyResolutionManagement", 1)[1]
    repositories = resolution.split("repositories {", 1)[1].split("\n    }", 1)[0]
    mirror_index = repositories.find('maven("' + mirror_url + '")')
    central_index = repositories.find("mavenCentral()")
    if mirror_index < 0 or central_index < 0 or mirror_index > central_index:
        raise SystemExit("Robolectric Maven mirror must precede Maven Central for Gradle dependencies")
    mirror_block = repositories[mirror_index:central_index]
    if 'includeGroup("org.robolectric")' not in mirror_block:
        raise SystemExit("Robolectric mirror must be content-filtered to org.robolectric")
    required_mirror_groups = (
        "org.robolectric",
        "org.jetbrains.kotlin",
        "org.jetbrains.kotlinx",
        "org.mockito",
        "junit",
        "org.bouncycastle",
        "net.bytebuddy",
        "com.google.guava",
        "org.hamcrest",
        "org.jspecify",
        "com.google.auto.value",
        "org.ow2",
        "org.ow2.asm",
        "org.conscrypt",
        "org.yaml",
        "com.google.testparameterinjector",
        "org.objenesis",
        "com.squareup",
        "com.google.code.findbugs",
        "com.almworks.sqlite4java",
        "com.ibm.icu",
        "com.google.errorprone",
        "com.google.j2objc",
        "com.abovevacant",
    )
    missing_groups = [
        group for group in required_mirror_groups
        if f'includeGroup("{group}")' not in mirror_block
    ]
    if missing_groups:
        raise SystemExit(
            "Google Maven Central mirror is missing required test dependency groups: "
            + ", ".join(missing_groups)
        )

    runtime_url = app_gradle.find('"robolectric.dependency.repo.url"')
    runtime_id = app_gradle.find('"robolectric.dependency.repo.id"')
    if runtime_url < 0 or runtime_id < 0:
        raise SystemExit("Robolectric runtime repository properties are missing")
    runtime_config = app_gradle[runtime_url:runtime_id]
    if mirror_url not in runtime_config:
        raise SystemExit("Robolectric runtime downloads must use the Google Maven Central mirror")
    if '"googleMavenCentral"' not in app_gradle[runtime_id:runtime_id + 120]:
        raise SystemExit("Robolectric runtime repository ID must identify the configured mirror")
    print("Robolectric mirror configured for Gradle artifacts and runtime SDK downloads.")



def coverage_retry_behavior_cases() -> None:
    """Exercise the actual YAML run block with a fake Gradle and zero network access."""
    import os

    extractor = r'''
require "yaml"
workflow = YAML.safe_load(File.read(ARGV.fetch(0)), aliases: true)
step = workflow.fetch("jobs").fetch("coverage-shard").fetch("steps")
  .find { |candidate| candidate["name"] == "Run packed coverage shards" }
abort("packed coverage step not found") unless step
print(step.fetch("run"))
'''
    parsed = subprocess.run(
        ["ruby", "-e", extractor, str(COVERAGE)],
        text=True, capture_output=True, check=False,
    )
    if parsed.returncode != 0:
        raise SystemExit(f"Cannot load coverage runner for regression test: {parsed.stderr}")

    fake_gradle = r'''#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$MOCK_GRADLE_CALLS"
attempt="$(wc -l < "$MOCK_GRADLE_CALLS")"
case "$MOCK_CASE" in
  transient)
    if [ "$attempt" -eq 1 ]; then
      echo "Could not get resource 'https://repo.maven.apache.org/maven2/org/robolectric/robolectric/4.17/robolectric-4.17.pom'." >&2
      echo "Received status code 429 from server: Too Many Requests" >&2
      exit 42
    fi
    ;;
  always429)
    echo "Could not get resource 'https://repo.maven.apache.org/maven2/example.pom'." >&2
    echo "Received status code 429 from server: Too Many Requests" >&2
    exit 42
    ;;
  java429)
    if [ "$attempt" -eq 1 ]; then
      echo "java.io.IOException: Server returned HTTP response code: 429 for URL: https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar" >&2
      exit 42
    fi
    ;;
  mirrorJava429)
    if [ "$attempt" -eq 1 ]; then
      echo "java.io.IOException: Server returned HTTP response code: 429 for URL: https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar" >&2
      exit 42
    fi
    ;;
  mirrorAlways429)
    echo "Could not get resource 'https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/nativeruntime-dist-compat/1.0.19/nativeruntime-dist-compat-1.0.19.jar'." >&2
    echo "Received status code 429 from server: Too Many Requests" >&2
    exit 42
    ;;
  buildfailure)
    echo "Compilation failed" >&2
    exit 24
    ;;
  other429)
    echo "Could not get resource 'https://unrelated.example/artifact'." >&2
    echo "Received status code 429 from server: Too Many Requests" >&2
    exit 19
    ;;
  *)
    exit 99
    ;;
esac
exit 0
'''
    fake_sleep = r'''#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$MOCK_SLEEP_CALLS"
'''
    for scenario, expected_status, expected_attempts, expected_sleeps in (
        ("transient", 0, 2, 1),
        ("java429", 0, 2, 1),
        ("mirrorJava429", 0, 2, 1),
        ("mirrorAlways429", 42, 3, 2),
        ("always429", 42, 3, 2),
        ("buildfailure", 24, 1, 0),
        ("other429", 19, 1, 0),
    ):
        with tempfile.TemporaryDirectory(prefix="gamehub-coverage-retry-") as raw:
            root = Path(raw)
            (root / "bin").mkdir()
            for name, code in (("gradle", fake_gradle), ("sleep", fake_sleep)):
                target = root / "bin" / name
                target.write_text(code, encoding="utf-8")
                target.chmod(0o755)
            (root / "coverage-test-classes.txt").write_text(
                "com.example.TestStub\n", encoding="utf-8"
            )
            calls = root / "gradle-calls"
            sleeps = root / "sleep-calls"
            env = dict(os.environ)
            env.update({
                "RUNNER_TEMP": str(root),
                "COVERAGE_RUNNER_INDEX": "4",
                "MOCK_GRADLE_CALLS": str(calls),
                "MOCK_SLEEP_CALLS": str(sleeps),
                "MOCK_CASE": scenario,
                "PATH": str(root / "bin") + os.pathsep + env["PATH"],
            })
            result = subprocess.run(
                ["bash", "-c", parsed.stdout], cwd=ROOT, env=env,
                text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                timeout=15, check=False,
            )
            call_lines = calls.read_text(encoding="utf-8").splitlines() if calls.exists() else []
            sleep_lines = sleeps.read_text(encoding="utf-8").splitlines() if sleeps.exists() else []
            if (
                result.returncode != expected_status
                or len(call_lines) != expected_attempts
                or len(sleep_lines) != expected_sleeps
                or not all(
                    ":app:testDebugUnitTest" in line and "--tests com.example.TestStub" in line
                    for line in call_lines
                )
            ):
                raise SystemExit(
                    f"Coverage retry scenario {scenario} failed: status={result.returncode}, "
                    f"attempts={len(call_lines)}, sleeps={len(sleep_lines)}; "
                    f"expected=({expected_status}, {expected_attempts}, {expected_sleeps})"
                    f"\n{result.stdout[-1500:]}"
                )
    print("Coverage Maven-429 retries verified; real Gradle failures remain blocking.")


def android_dependency_retry_behavior_cases() -> None:
    """Exercise the actual Android test step with fake Gradle and no network."""
    import os

    extractor = r'''
require "yaml"
workflow = YAML.safe_load(File.read(ARGV.fetch(0)), aliases: true)
step = workflow.fetch("jobs").fetch("android-test-shard").fetch("steps")
  .find { |candidate| candidate["name"] == "Run packed Android unit shards" }
abort("packed Android unit step not found") unless step
print(step.fetch("run"))
'''
    parsed = subprocess.run(
        ["ruby", "-e", extractor, str(ANDROID)],
        text=True, capture_output=True, check=False,
    )
    if parsed.returncode != 0:
        raise SystemExit(f"Cannot parse Android CI test runner: {parsed.stderr}")

    fake_gradle = r'''#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$MOCK_GRADLE_CALLS"
attempt="$(wc -l < "$MOCK_GRADLE_CALLS")"
case "$MOCK_CASE" in
  missing_robolectric)
    if [ "$attempt" -eq 1 ]; then
      echo "Could not find org.robolectric:robolectric:4.17." >&2
      exit 42
    fi
    ;;
  missing_mockito)
    if [ "$attempt" -eq 1 ]; then
      echo "Could not find org.mockito:mockito-core:5.14.2." >&2
      exit 42
    fi
    ;;
  transient429)
    if [ "$attempt" -eq 1 ]; then
      echo "Could not get resource 'https://repo.maven.apache.org/maven2/example.pom'." >&2
      echo "Received status code 429 from server: Too Many Requests" >&2
      exit 42
    fi
    ;;
  mirrorTransient429)
    if [ "$attempt" -eq 1 ]; then
      echo "Could not get resource 'https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/nativeruntime-dist-compat/1.0.19/nativeruntime-dist-compat-1.0.19.jar'." >&2
      echo "Received status code 429 from server: Too Many Requests" >&2
      exit 42
    fi
    ;;
  java429)
    if [ "$attempt" -eq 1 ]; then
      echo "java.io.IOException: Server returned HTTP response code: 429 for URL: https://repo.maven.apache.org/maven2/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar" >&2
      exit 42
    fi
    ;;
  mirrorJava429)
    if [ "$attempt" -eq 1 ]; then
      echo "java.io.IOException: Server returned HTTP response code: 429 for URL: https://maven-central.storage-download.googleapis.com/maven2/org/robolectric/android-all-instrumented/14-robolectric-10818077-i7/android-all-instrumented-14-robolectric-10818077-i7.jar" >&2
      exit 42
    fi
    ;;
  unrelated429)
    echo "Could not get resource 'https://unrelated.example/artifact'." >&2
    echo "Received status code 429 from server: Too Many Requests" >&2
    exit 19
    ;;
  always_missing)
    echo "Could not find org.robolectric:robolectric:4.17." >&2
    exit 36
    ;;
  build_failure)
    echo "Compilation failed" >&2
    exit 24
    ;;
  unrelated_missing)
    echo "Could not find org.example:unknown:1.0." >&2
    exit 19
    ;;
  *)
    exit 99
    ;;
esac
exit 0
'''
    fake_sleep = r'''#!/usr/bin/env bash
set -euo pipefail
printf '%s\n' "$*" >> "$MOCK_SLEEP_CALLS"
'''
    for scenario, expected_status, expected_attempts, expected_sleeps in (
        ("missing_robolectric", 0, 2, 1),
        ("missing_mockito", 0, 2, 1),
        ("transient429", 0, 2, 1),
        ("mirrorTransient429", 0, 2, 1),
        ("java429", 0, 2, 1),
        ("mirrorJava429", 0, 2, 1),
        ("always_missing", 36, 3, 2),
        ("build_failure", 24, 1, 0),
        ("unrelated_missing", 19, 1, 0),
        ("unrelated429", 19, 1, 0),
    ):
        with tempfile.TemporaryDirectory(prefix="gamehub-android-dep-retry-") as raw:
            root = Path(raw)
            (root / "bin").mkdir()
            for name, code in (("gradle", fake_gradle), ("sleep", fake_sleep)):
                executable = root / "bin" / name
                executable.write_text(code, encoding="utf-8")
                executable.chmod(0o755)
            (root / "android-test-classes.txt").write_text(
                "com.example.TestStub\n", encoding="utf-8"
            )
            calls = root / "gradle-calls"
            sleeps = root / "sleep-calls"
            env = dict(os.environ)
            env.update({
                "RUNNER_TEMP": str(root),
                "ANDROID_RUNNER_INDEX": "2",
                "MOCK_GRADLE_CALLS": str(calls),
                "MOCK_SLEEP_CALLS": str(sleeps),
                "MOCK_CASE": scenario,
                "PATH": str(root / "bin") + os.pathsep + env["PATH"],
            })
            result = subprocess.run(
                ["bash", "-c", parsed.stdout], cwd=ROOT, env=env,
                text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                timeout=15, check=False,
            )
            invocations = calls.read_text(encoding="utf-8").splitlines() if calls.exists() else []
            sleep_lines = sleeps.read_text(encoding="utf-8").splitlines() if sleeps.exists() else []
            correct_args = all(
                ":app:testDebugUnitTest" in cmd
                and "--tests com.example.TestStub" in cmd
                and "--configuration-cache-problems=fail" in cmd
                and ("--refresh-dependencies" in cmd) == (i > 0)
                for i, cmd in enumerate(invocations)
            )
            if (
                result.returncode != expected_status
                or len(invocations) != expected_attempts
                or len(sleep_lines) != expected_sleeps
                or not correct_args
            ):
                raise SystemExit(
                    f"Android dependency retry {scenario} failed: "
                    f"status={result.returncode}, attempts={len(invocations)}, "
                    f"sleeps={len(sleep_lines)}, args={correct_args}; "
                    f"expected=({expected_status}, {expected_attempts}, {expected_sleeps})"
                    f"\n{result.stdout[-1200:]}"
                )
    print("Android dependency retries verified; unrelated/test failures remain blocking.")


def reject_mutation(
    label: str,
    *,
    android_replace: tuple[str, str] | None = None,
    smoke_replace: tuple[str, str] | None = None,
    coverage_replace: tuple[str, str] | None = None,
    post_replace: tuple[str, str] | None = None,
    script_replace: dict[str, tuple[str, str]] | None = None,
) -> None:
    with tempfile.TemporaryDirectory(prefix="gamehub-ci-contract-") as raw:
        temp = Path(raw)
        (temp / ".github/workflows").mkdir(parents=True)
        (temp / ".github/scripts").mkdir(parents=True)

        android = ANDROID.read_text(encoding="utf-8")
        smoke = SMOKE.read_text(encoding="utf-8")
        coverage = COVERAGE.read_text(encoding="utf-8")
        post = COVERAGE_POST.read_text(encoding="utf-8")

        for replacement, target_name in (
            (android_replace, "android"),
            (smoke_replace, "smoke"),
            (coverage_replace, "coverage"),
            (post_replace, "post"),
        ):
            if replacement is None:
                continue
            old, new = replacement
            source = {
                "android": android,
                "smoke": smoke,
                "coverage": coverage,
                "post": post,
            }[target_name]
            if old not in source:
                raise SystemExit(
                    f"Fixture drift for {label}: {target_name} needle missing"
                )
            source = source.replace(old, new, 1)
            if target_name == "android":
                android = source
            elif target_name == "smoke":
                smoke = source
            elif target_name == "coverage":
                coverage = source
            else:
                post = source

        (temp / ".github/workflows/android.yml").write_text(
            android,
            encoding="utf-8",
        )
        (temp / ".github/workflows/supabase-research-smoke.yml").write_text(
            smoke,
            encoding="utf-8",
        )
        (temp / ".github/workflows/coverage.yml").write_text(
            coverage,
            encoding="utf-8",
        )
        (temp / ".github/workflows/coverage-post-processing.yml").write_text(
            post,
            encoding="utf-8",
        )
        shutil.copy2(
            SHADOW_METRICS,
            temp / ".github/workflows/ci-metrics-shadow.yml",
        )
        shutil.copy2(
            CHECKER,
            temp / ".github/scripts/check-ci-safety-contract.py",
        )
        shutil.copy2(
            CONTRACT,
            temp / ".github/scripts/test-ci-safety-contract.sh",
        )
        for source in (DEVICE_BUILD_SCRIPT, DEVICE_VALIDATE_SCRIPT, RELEASE_GUARD_SCRIPT, PATCH_RUNNER_SCRIPT):
            shutil.copy2(source, temp / ".github/scripts" / source.name)
        for relative, replacement in (script_replace or {}).items():
            target = temp / relative
            content = target.read_text(encoding="utf-8")
            old, new = replacement
            if old not in content:
                raise SystemExit(f"Fixture drift for {label}: script needle missing: {relative}")
            target.write_text(content.replace(old, new, 1), encoding="utf-8")

        result = run_contract(temp)
        if result.returncode == 0:
            raise SystemExit(
                f"Unsafe CI mutation was accepted: {label}"
            )


def main() -> None:
    current_contract_must_pass()
    robolectric_mirror_contract_cases()
    coverage_retry_behavior_cases()
    android_dependency_retry_behavior_cases()

    reject_mutation(
        "quality lint made advisory",
        android_replace=(
            "      - name: Run fast quality gates\n        shell: bash\n",
            "      - name: Run fast quality gates\n"
            "        continue-on-error: true\n"
            "        shell: bash\n",
        ),
    )
    reject_mutation(
        "quality retry bound weakened",
        android_replace=(
            "          QUALITY_MAX_ATTEMPTS=3\n",
            "          QUALITY_MAX_ATTEMPTS=1\n",
        ),
    )
    reject_mutation(
        "packed quality worker removed",
        android_replace=(
            "          logical_shards=(0 1 2 3 4 5)\n",
            "          logical_shards=(0 1 2 3 4)\n",
        ),
    )
    reject_mutation(
        "packed quality failure propagation removed",
        android_replace=(
            '          exit "$status"\n',
            '          echo "$status"\n',
        ),
    )
    reject_mutation(
        "performance physical shard removed",
        android_replace=(
            "        shard: [release-apk, ui, baseline, macro-startup, macro-library, macro-settings]\n",
            "        shard: [release-apk, ui, baseline, macro-startup, macro-library]\n",
        ),
    )
    reject_mutation(
        "device physical parallelism reduced",
        android_replace=(
            "      max-parallel: 6\n      matrix:\n        # Four real performance checks run on independent API 35 emulators.\n        # Keeps baseline + cold-start + library + settings with no serial waves.\n        shard: [release-apk, ui, baseline, macro-startup, macro-library, macro-settings]",
            "      max-parallel: 4\n      matrix:\n        # Four real performance checks run on independent API 35 emulators.\n        # Keeps baseline + cold-start + library + settings with no serial waves.\n        shard: [release-apk, ui, baseline, macro-startup, macro-library, macro-settings]",
        ),
    )
    reject_mutation(
        "runtime install overlap removed",
        android_replace=(
            "          SDK_PID=$!\n",
            "          SDK_PID=0\n",
        ),
    )
    reject_mutation(
        "release update validation removed",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'adb install -r "$APK"',
                'echo "skip release update validation"',
            ),
        },
    )
    reject_mutation(
        "UI instrumentation removed",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                ":app:connectedDebugAndroidTest",
                ":app:fakeConnectedDebugAndroidTest",
            ),
        },
    )
    reject_mutation(
        "baseline rule disabled",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'RULE="BaselineProfile"',
                'RULE="DisabledBaseline"',
            ),
        },
    )
    reject_mutation(
        "macrobenchmark rule disabled",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'RULE="Macrobenchmark"',
                'RULE="DisabledMacro"',
            ),
        },
    )
    reject_mutation(
        "packed startup macro removed",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'LOGICAL_SHARDS=("$VALIDATION_SHARD")',
                "LOGICAL_SHARDS=()",
            ),
        },
    )
    reject_mutation(
        "packed settings macro removed",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'macro-settings) EXPECTED_METHOD="navigationToSettings"',
                'macro-settings) EXPECTED_METHOD="navigationToLibrary"',
            ),
        },
    )
    reject_mutation(
        "benchmark skipped-test failure removed",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'raise SystemExit(f"Required performance tests were skipped: {skipped}")',
                "print(skipped)",
            ),
        },
    )
    reject_mutation(
        "release research-key whitespace guard weakened",
        android_replace=(
            "        run: python3 .github/scripts/verify_release_research_configuration.py",
            "        run: echo skip release research guard",
        ),
    )
    reject_mutation(
        "release APK artifact research guard removed",
        android_replace=(
            "      - name: Verify release research configuration\n"
            "        if: matrix.shard == 'release-apk' && (github.event_name != 'pull_request' || (github.actor != 'dependabot[bot]' && github.event.pull_request.head.repo.full_name == github.repository))\n",
            "      - name: Verify release research configuration\n"
            "        continue-on-error: true\n"
            "        if: matrix.shard == 'release-apk' && (github.event_name != 'pull_request' || (github.actor != 'dependabot[bot]' && github.event.pull_request.head.repo.full_name == github.repository))\n",
        ),
    )
    reject_mutation(
        "release bundle Gradle task removed",
        android_replace=(
            "          gradle :app:bundleRelease \\\n",
            "          echo :app:bundleRelease \\\n",
        ),
    )
    reject_mutation(
        "device fan-in no longer blocks on all shards",
        android_replace=(
            "        if: needs.device-validation-shard.result != 'success'\n",
            "        if: false\n",
        ),
    )
    reject_mutation(
        "build fan-in loses release bundle result",
        android_replace=(
            "needs.release-bundle.result != 'success'",
            "needs.quality.result != 'success'",
        ),
    )
    reject_mutation(
        "debug artifact current-run binding removed",
        android_replace=(
            "          name: gamehub-ultra-debug\n          path: ${{ runner.temp }}/phase3-debug-reuse\n",
            "          name: gamehub-ultra-debug\n          run-id: 1\n          path: ${{ runner.temp }}/debug-artifact\n",
        ),
    )
    reject_mutation(
        "smoke physical concurrency raised",
        smoke_replace=(
            "      max-parallel: 4\n",
            "      max-parallel: 8\n",
        ),
    )
    reject_mutation(
        "smoke logical shard count reduced",
        smoke_replace=(
            '      SMOKE_SHARD_COUNT: "64"\n',
            '      SMOKE_SHARD_COUNT: "32"\n',
        ),
    )
    reject_mutation(
        "smoke logical lanes reduced",
        smoke_replace=(
            "          logical_shards_per_runner = 8\n",
            "          logical_shards_per_runner = 4\n",
        ),
    )
    reject_mutation(
        "Android test physical concurrency raised",
        android_replace=(
            "      max-parallel: 4\n",
            "      max-parallel: 8\n",
        ),
    )
    reject_mutation(
        "Android physical unit runner removed",
        android_replace=(
            "        runner: [0, 1, 2, 3, 4, 5, 6, 7]\n",
            "        runner: [0, 1, 2, 3, 4, 5, 6]\n",
        ),
    )
    reject_mutation(
        "Android logical unit shard count reduced",
        android_replace=(
            '      ANDROID_LOGICAL_SHARD_COUNT: "64"\n',
            '      ANDROID_LOGICAL_SHARD_COUNT: "32"\n',
        ),
    )
    reject_mutation(
        "Android unit fork count reduced",
        android_replace=(
            '      GAMEHUB_UNIT_TEST_FORKS: "8"\n',
            '      GAMEHUB_UNIT_TEST_FORKS: "4"\n',
        ),
    )
    reject_mutation(
        "Android unit coverage instrumentation re-enabled",
        android_replace=(
            '      GAMEHUB_ENABLE_UNIT_TEST_COVERAGE: "false"\n',
            '      GAMEHUB_ENABLE_UNIT_TEST_COVERAGE: "true"\n',
        ),
    )
    reject_mutation(
        "coverage physical concurrency raised",
        coverage_replace=(
            "      max-parallel: 7\n",
            "      max-parallel: 8\n",
        ),
    )
    reject_mutation(
        "coverage physical runner removed",
        coverage_replace=(
            "        runner: [0, 1, 2, 3, 4, 5, 6, 7]\n",
            "        runner: [0, 1, 2, 3, 4, 5, 6]\n",
        ),
    )
    reject_mutation(
        "coverage logical shard count reduced",
        coverage_replace=(
            '      COVERAGE_LOGICAL_SHARD_COUNT: "64"\n',
            '      COVERAGE_LOGICAL_SHARD_COUNT: "32"\n',
        ),
    )
    reject_mutation(
        "coverage unit instrumentation disabled",
        coverage_replace=(
            '      GAMEHUB_ENABLE_UNIT_TEST_COVERAGE: "true"\n',
            '      GAMEHUB_ENABLE_UNIT_TEST_COVERAGE: "false"\n',
        ),
    )
    reject_mutation(
        "compiled coverage class artifact removed",
        coverage_replace=(
            "      - name: Upload compiled coverage classes\n",
            "      - name: Upload compiled coverage classes disabled\n",
        ),
    )
    reject_mutation(
        "coverage class reuse root removed",
        coverage_replace=(
            '          GAMEHUB_COVERAGE_CLASS_ROOT: ${{ runner.temp }}/coverage-classes\n',
            "",
        ),
    )
    reject_mutation(
        "coverage packed tests made advisory",
        coverage_replace=(
            "      - name: Run packed coverage shards\n        shell: bash\n",
            "      - name: Run packed coverage shards\n"
            "        continue-on-error: true\n"
            "        shell: bash\n",
        ),
    )
    reject_mutation(
        "coverage test command replaced by inert text",
        coverage_replace=(
            "          gradle :app:testDebugUnitTest",
            "          echo :app:testDebugUnitTest",
        ),
    )
    reject_mutation(
        "coverage aggregation command replaced by inert text",
        coverage_replace=(
            "          gradle :app:createShardedDebugUnitTestCoverageReport",
            "          echo :app:createShardedDebugUnitTestCoverageReport",
        ),
    )
    reject_mutation(
        "coverage patch threshold weakened",
        coverage_replace=(
            "--min-patch-line 90",
            "--min-patch-line 50",
        ),
    )
    reject_mutation(
        "Codecov pull-request provenance removed",
        post_replace=(
            "          override_pr: ${{ github.event.workflow_run.pull_requests[0].number || '' }}\n",
            "",
        ),
    )

    reject_mutation(
        "coverage parallel regression to two waves",
        coverage_replace=(
            "      max-parallel: 7\n",
            "      max-parallel: 4\n",
        ),
    )
    reject_mutation(
        "benchmark artifact upload made advisory",
        android_replace=(
            "        if: always() && (matrix.shard == 'baseline' || startsWith(matrix.shard, 'macro-'))\n",
            "        if: always()\n",
        ),
    )
    reject_mutation(
        "SDK selector deletes runner-installed tools",
        android_replace=(
            "          printf '%s\\n' \"$SDK_BIN\" >> \"$GITHUB_PATH\"\n",
            "          rm -rf \"$SDK_ROOT/cmdline-tools/latest\"\n          printf '%s\\n' \"$SDK_BIN\" >> \"$GITHUB_PATH\"\n",
        ),
    )
    reject_mutation(
        "startup benchmark method mapped to library",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'macro-startup) EXPECTED_METHOD="coldStartup"',
                'macro-startup) EXPECTED_METHOD="navigationToLibrary"',
            ),
        },
    )
    reject_mutation(
        "library benchmark method mapped to settings",
        script_replace={
            ".github/scripts/validate_device_validation_shard.sh": (
                'macro-library) EXPECTED_METHOD="navigationToLibrary"',
                'macro-library) EXPECTED_METHOD="navigationToSettings"',
            ),
        },
    )

    print(
        "CI safety regression suite passed: packed parallel gates fail closed."
    )


if __name__ == "__main__":
    main()

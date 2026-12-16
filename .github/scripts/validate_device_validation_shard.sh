#!/usr/bin/env bash
set -euo pipefail
case "$VALIDATION_SHARD" in
  release-apk)
    APK="$(find app/build/outputs/apk/release -type f -name '*.apk' -print -quit)"
    test -n "$APK"
    test -s "$APK"
    adb install "$APK"
    adb shell pm path com.cardenaspiero255.gamehubultra | grep -q "base.apk"
    adb shell monkey -p com.cardenaspiero255.gamehubultra 1 >/dev/null
    adb install -r "$APK"
    adb shell pm path com.cardenaspiero255.gamehubultra | grep -q "base.apk"
    adb shell dumpsys package com.cardenaspiero255.gamehubultra | grep -q "versionCode"
    adb uninstall com.cardenaspiero255.gamehubultra
    if adb shell pm path com.cardenaspiero255.gamehubultra 2>/dev/null | grep -q "base.apk"; then
      exit 1
    fi
    ;;
  ui)
    gradle :app:connectedDebugAndroidTest \
      --build-cache \
      --max-workers=12 \
      --configuration-cache \
      --configuration-cache-problems=fail \
      --stacktrace
    ;;
  baseline|macro-*)
    # Every matrix runner owns exactly one logical benchmark.
    LOGICAL_SHARDS=("$VALIDATION_SHARD")

    AGGREGATE_LOG="$RUNNER_TEMP/performance-validation.log"
    : > "$AGGREGATE_LOG"
    PERF_ARCHIVE="$RUNNER_TEMP/performance-reports"
    mkdir -p "$PERF_ARCHIVE"

    for LOGICAL_SHARD in "${LOGICAL_SHARDS[@]}"; do
      rm -rf \
        baseline-profile/build/outputs/androidTest-results \
        baseline-profile/build/reports/androidTests

      TEST_FILTER_ARGS=()
      if [ "$LOGICAL_SHARD" = "baseline" ]; then
        RULE="BaselineProfile"
        EXPECTED_METHOD=""
      else
        RULE="Macrobenchmark"
        case "$LOGICAL_SHARD" in
          macro-startup) EXPECTED_METHOD="coldStartup" ;;
          macro-library) EXPECTED_METHOD="navigationToLibrary" ;;
          macro-settings) EXPECTED_METHOD="navigationToSettings" ;;
          *) echo "Unknown logical performance shard: $LOGICAL_SHARD"; exit 2 ;;
        esac
        TEST_FILTER_ARGS+=(
          "-Pandroid.testInstrumentationRunnerArguments.class=com.cardenaspiero255.gamehubultra.baselineprofile.GameHubMacrobenchmark#$EXPECTED_METHOD"
        )
      fi
      export EXPECTED_METHOD LOGICAL_SHARD

      echo "=== logical performance shard: $LOGICAL_SHARD ===" | tee -a "$AGGREGATE_LOG"
      gradle :baseline-profile:connectedNonMinifiedReleaseAndroidTest \
        -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules="$RULE" \
        "${TEST_FILTER_ARGS[@]}" \
        -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR \
        -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.skipBenchmarksOnEmulator=false \
        --build-cache \
        --max-workers=12 \
        --configuration-cache \
        --configuration-cache-problems=fail \
        --stacktrace 2>&1 | tee -a "$AGGREGATE_LOG"

      if grep -Fq "[EmulatorConsole]: Failed to start Emulator console" "$AGGREGATE_LOG"; then
        exit 1
      fi

      python3 - <<'PY'
from pathlib import Path
import os
import xml.etree.ElementTree as ET

reports = list(
    Path("baseline-profile/build/outputs/androidTest-results").rglob("TEST-*.xml")
)
baseline_cases = []
macro_cases = []
for report in reports:
    try:
        root = ET.parse(report).getroot()
    except ET.ParseError:
        continue
    for case in root.iter("testcase"):
        classname = case.attrib.get("classname", "")
        if classname.endswith("BaselineProfileGenerator"):
            baseline_cases.append(case)
        if classname.endswith("GameHubMacrobenchmark"):
            macro_cases.append(case)

shard = os.environ["LOGICAL_SHARD"]
required = baseline_cases if shard == "baseline" else macro_cases
label = "BaselineProfileGenerator" if shard == "baseline" else "GameHubMacrobenchmark"
if len(required) < 1:
    raise SystemExit(f"Expected at least one {label} case for {shard}, found {len(required)}")

expected_method = os.environ.get("EXPECTED_METHOD", "")
if expected_method:
    names = [case.attrib.get("name", "") for case in required]
    if expected_method not in names:
        raise SystemExit(
            f"Expected macrobenchmark {expected_method}, found {names}"
        )

skipped = [
    f"{case.attrib.get('classname', '<unknown>')}#{case.attrib.get('name', '<unknown>')}"
    for case in required
    if case.find("skipped") is not None
]
if skipped:
    raise SystemExit(f"Required performance tests were skipped: {skipped}")

print(
    f"Executed {label} cases for {shard}:",
    [case.attrib.get("name") for case in required],
)
PY

      archive="$PERF_ARCHIVE/$LOGICAL_SHARD"
      mkdir -p "$archive"
      if [ -d baseline-profile/build/outputs/androidTest-results ]; then
        cp -R baseline-profile/build/outputs/androidTest-results "$archive/"
      fi
      if [ -d baseline-profile/build/reports/androidTests ]; then
        cp -R baseline-profile/build/reports/androidTests "$archive/"
      fi
    done
    ;;
esac

#!/usr/bin/env python3
from __future__ import annotations

import subprocess
import sys
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

import local_patch_coverage as gate
import run_local_patch_coverage as runner


class LocalPatchCoverageTest(unittest.TestCase):
    def test_parse_added_lines_tracks_only_new_side_lines(self) -> None:
        diff = """diff --git a/app/src/main/java/com/example/Foo.kt b/app/src/main/java/com/example/Foo.kt
--- a/app/src/main/java/com/example/Foo.kt
+++ b/app/src/main/java/com/example/Foo.kt
@@ -8,2 +8,3 @@
 old
+newA
+newB
 keep
"""
        self.assertEqual(
            gate.parse_added_lines(diff),
            {"app/src/main/java/com/example/Foo.kt": {9, 10}},
        )

    def test_patch_coverage_ignores_non_executable_added_lines(self) -> None:
        report = ET.fromstring(
            """<report>
              <package name="com/example">
                <sourcefile name="Foo.kt">
                  <line nr="9" mi="0" ci="4" mb="0" cb="0"/>
                  <line nr="10" mi="3" ci="0" mb="0" cb="0"/>
                </sourcefile>
              </package>
            </report>"""
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {
                "app/src/main/java/com/example/Foo.kt": {9, 10, 11},
                ".github/workflows/coverage.yml": {1},
            },
        )
        self.assertEqual(stats.executable, 2)
        self.assertEqual(stats.covered, 1)
        self.assertAlmostEqual(stats.percent, 50.0)

    def test_unmapped_executable_looking_addition_fails_closed(self) -> None:
        report = ET.fromstring('<report><package name="com/example"><sourcefile name="Foo.kt"><line nr="9" mi="0" ci="1"/></sourcefile></package></report>')
        stats = gate.calculate_patch_line_coverage(report, {"app/src/main/java/com/example/Foo.kt": {9, 10}}, {"app/src/main/java/com/example/Foo.kt": "\n" * 8 + "val covered = 1\nval missing = expensiveCall()\n"})
        self.assertEqual(stats.unmapped_files, ("app/src/main/java/com/example/Foo.kt:10",))
        self.assertFalse(gate.meets_threshold(stats, 90.0))


    def test_unmapped_kotlin_declarations_are_not_treated_as_executable(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = 1
private fun adviseInternal(
    question: String,
    context: Context,
): Result {
    return Result()
}
fun interface Recommender {
    fun recommend(
        observation: Observation,
    ): Recommendation
}
private companion object {
    const val LIMIT = 6
}
),
): String? =
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {
                "app/src/main/java/com/example/Foo.kt": {
                    1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17
                }
            },
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())


    def test_multiline_const_initializer_marks_operator_continuations_and_final_expression_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
private const val WINDOW_MS =
    1_000L +
    500L +
    EXTRA_WINDOW_MS
RuntimeObject
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 7))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:6",),
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_jacoco_omitted_line_in_mapped_file_is_not_assumed_executable(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="9" mi="0" ci="1"/></sourcefile></package></report>'
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {9, 10}},
            {"app/src/main/java/com/example/Foo.kt": "\n" * 8 + "val covered = 1\nval declarationOnly = 2\n"},
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)
        self.assertEqual(stats.unmapped_files, ())



    def test_nested_kotlin_call_closures_are_structural_not_missing_instrumentation(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="2"/></sourcefile></package></report>'
        )
        source = "val route = dispatch()\n    ))\n"
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)

    def test_missing_executable_cleanup_remains_a_hard_failure(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="2"/></sourcefile></package></report>'
        )
        source = "val route = dispatch()\n    readControl?.revoke()\n"
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ("app/src/main/java/com/example/Foo.kt:2",))

    def test_bare_kotlin_when_else_arrow_is_not_executable(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2}},
            {
                "app/src/main/java/com/example/Foo.kt":
                    "val covered = expensiveCall()\nelse ->\n"
            },
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_kotlin_continuations_and_typed_literal_declarations_are_not_false_unmapped(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
readiness =
beforeStart = {
"com.example.ACTION"
private var monitorJob: Job? = null
private var lastReport: Report? = null
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 7))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_kotlin_boolean_continuations_and_else_if_header_are_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
) ||
) &&
} else if (
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3, 4}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_multiline_function_type_constructor_parameter_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
class Holder(
    private val callback: suspend (
        String,
        PerformanceProfile
    ) -> Unit
)
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 8))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_car47_adaptive_callback_signature_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '<line nr="3" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
class AdaptiveAwareGameSelectionStateRepository(
    private val delegate: GameSelectionStateRepository,
    private val onExplicitGameProfileSelection: suspend (
        String,
        PerformanceProfile
    ) -> Unit
)
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 9))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 2)
        self.assertEqual(stats.covered, 2)


    def test_multiline_const_initializer_tracks_operator_ended_continuations(self) -> None:
        source = """private const val COMBINED_LIMIT =
    BASE_LIMIT +
    2 *
    SCALE_LIMIT
val runtime = expensiveCall()
"""
        self.assertEqual(
            gate._multiline_const_initializer_lines(source.splitlines()),
            {2, 3, 4},
        )

    def test_mapped_compose_body_remains_blocking_patch_coverage(self) -> None:
        source = """@Composable
internal fun ExampleCard(
    enabled: Boolean,
) {
    Text("hello")
    if (enabled) {
        Text("enabled")
    }
}
"""
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="5" mi="4" ci="0"/>'
            '<line nr="6" mi="2" ci="0"/>'
            '<line nr="7" mi="4" ci="0"/>'
            '</sourcefile></package></report>'
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 9))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.executable, 3)
        self.assertEqual(stats.covered, 0)
        self.assertAlmostEqual(stats.percent, 0.0)

    def test_multiline_function_type_boundaries_and_nested_generics(self) -> None:
        source = """val covered = expensiveCall()
class Holder(
    private val callback: suspend (
        Map<String, List<PerformanceProfile>>,
        String,
        String,
        String,
        String,
        String,
        String,
        String,
        PerformanceProfile
    ) -> Map<String, List<PerformanceProfile>>
)
RuntimeObject
"""
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 16))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ("app/src/main/java/com/example/Foo.kt:15",))
        self.assertFalse(gate.meets_threshold(stats, 90.0))

    def test_function_type_does_not_hide_initializer_or_later_expressions(self) -> None:
        for ending in (
            ") -> Unit = createCallback()",
            ") -> Unit\nRuntimeObject",
        ):
            with self.subTest(ending=ending):
                source = "val callback: (\nString\n" + ending
                self.assertNotIn(
                    len(source.splitlines()),
                    gate._multiline_function_type_signature_lines(source.splitlines()),
                )

    def test_function_type_never_hides_mapped_uncovered_code(self) -> None:
        source = "private val callback: (\nString\n) -> Unit"
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="4" ci="0"/></sourcefile></package></report>'
        )
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 0)
        self.assertFalse(gate.meets_threshold(stats, 90.0))

    def test_enum_when_branch_label_omitted_by_jacoco_is_not_false_unmapped(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = "val covered = expensiveCall()\nSTOP_TTS ->\n"
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_kotlin_structural_if_and_enum_continuations_are_not_false_unmapped(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
if (
PackageManager.PERMISSION_GRANTED
LEGACY_MOVE_TO_FOREGROUND,
SessionCoachGamePresence.ACTIVE,
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 7))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:6",),
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_multiline_kotlin_when_condition_arrow_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
) ->
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)



    def test_kotlin_named_lambda_parameter_header_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
save = { packageName, config, onSaved ->
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:3",),
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_multiline_string_concatenation_without_jacoco_counter_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '<line nr="4" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val explanation =
    "Usé la fórmula cuadrática con discriminante " +
    formatNumber(discriminant)
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3, 4}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 2)
        self.assertEqual(stats.covered, 2)


    def test_multiline_const_initializer_continuation_without_jacoco_counter_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
const val ACTIVE_LATEST_THERMAL_PREDICTION =
    ACTIVE_PREFIX + KEY_LATEST_THERMAL_PREDICTION
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)


    def test_unmapped_kotlin_lambda_headers_and_generated_getters_are_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
) { task ->
get() = gateway.supportsProviderPartitioning
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)

    def test_unmapped_inline_comparator_lambda_body_is_structural_but_normal_call_is_not(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
compareByDescending<Item> {
    score(it.id)
}.thenBy { it.index }
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3, 4, 5}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:5",),
        )
        self.assertFalse(gate.meets_threshold(stats, 90.0))

    def test_unmapped_multiline_expression_continuations_are_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '<line nr="5" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val count = maxOf(
    previous,
    candidates[index].independentSourceCount
)
val key = prefix + request.originalText
    .lowercase()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 8))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())

    def test_unmapped_finally_shutdown_call_is_structural_but_normal_call_still_blocks(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
try {
    work()
} finally {
    executor.shutdownNow()
}
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 8))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            (
                "app/src/main/java/com/example/Foo.kt:3",
                "app/src/main/java/com/example/Foo.kt:7",
            ),
        )

    def test_compose_dispose_callback_call_can_be_marked_as_synthetic_callsite_only(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
DisposableEffect(Unit) {
    onDispose {
        Registry.clear()
    }
}
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 8))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:7",),
        )

    def test_unmapped_nested_generic_comparator_body_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
compareByDescending<IndexedValue<UltraResearchProvider>> {
    score(it.value.id, domain)
}.thenBy { it.index }
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3, 4}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())

    def test_property_declaration_followed_by_generated_getter_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val supportsProviderPartitioning: Boolean
    get() = researchGateway.supportsProviderPartitioning
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": {1, 2, 3}},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())

    def test_multiline_generated_getter_header_is_structural_but_real_call_is_not(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val score: Double
    get() =
        reliability * 0.50 +
            novelty
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 7))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)
        self.assertEqual(
            stats.unmapped_files,
            ("app/src/main/java/com/example/Foo.kt:6",),
        )

    def test_multiline_getter_calls_are_not_hidden_as_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val score: Double
    get() =
        calculateScore()
realCall()
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 6))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.executable, 1)
        self.assertEqual(stats.covered, 1)
        self.assertEqual(
            stats.unmapped_files,
            (
                "app/src/main/java/com/example/Foo.kt:4",
                "app/src/main/java/com/example/Foo.kt:5",
            ),
        )

    def test_parenthesized_multiline_concat_suffix_is_structural(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Foo.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '<line nr="2" mi="0" ci="1"/>'
            '<line nr="3" mi="0" ci="1"/>'
            '<line nr="4" mi="0" ci="1"/>'
            '<line nr="5" mi="0" ci="1"/>'
            '<line nr="7" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        source = """val covered = expensiveCall()
val key = prefix +
    (if (fresh) {
        "fresh"
    } else {
        "stable"
    }) + ":" +
    request.originalText
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {"app/src/main/java/com/example/Foo.kt": set(range(1, 9))},
            {"app/src/main/java/com/example/Foo.kt": source},
        )
        self.assertEqual(stats.unmapped_files, ())

    def test_epic_state_encoding_call_without_jacoco_counter_is_unmapped(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example/store"><sourcefile name="StoreConnectionActivity.kt">'
            '<line nr="1" mi="0" ci="1"/>'
            '</sourcefile></package></report>'
        )
        path = "app/src/main/java/com/example/store/StoreConnectionActivity.kt"
        source = """webView.loadUrl(
    EpicConstants.EPIC_WEB_ORIGIN + "/id/login" +
        "?redirectUrl=" + redirect +
        "&state=" + Uri.encode(state)
)
"""
        stats = gate.calculate_patch_line_coverage(
            report,
            {path: {1, 2, 3, 4, 5}},
            {path: source},
        )
        self.assertEqual(
            stats.unmapped_files,
            (f"{path}:4",),
            "Uri.encode(state) is executable and must remain subject to patch coverage",
        )

    def test_threshold_is_blocking_below_minimum(self) -> None:
        stats = gate.PatchCoverage(executable=10, covered=8)
        self.assertFalse(gate.meets_threshold(stats, 90.0))
        self.assertTrue(gate.meets_threshold(gate.PatchCoverage(10, 9), 90.0))

    def test_interface_abstract_properties_are_not_false_unmapped_coverage(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Vendor.kt">'
            '<line nr="6" mi="0" ci="1"/></sourcefile></package></report>'
        )
        source = """interface VendorOptionalAdapter {
    val family: VendorSocFamily
    val adapterId: String
    fun readOnlyCapabilities(): VendorReadOnlySnapshot?
}
val decision = evaluateVendor()
"""
        path = "app/src/main/java/com/example/Vendor.kt"
        stats = gate.calculate_patch_line_coverage(
            report, {path: set(range(1, 7))}, {path: source}
        )
        self.assertEqual(stats.unmapped_files, ())
        self.assertEqual((stats.covered, stats.executable), (1, 1))
        self.assertTrue(gate.meets_threshold(stats, 90.0))

    def test_executable_typed_property_initializer_still_blocks_unmapped_coverage(self) -> None:
        report = ET.fromstring(
            '<report><package name="com/example"><sourcefile name="Vendor.kt">'
            '<line nr="1" mi="0" ci="1"/></sourcefile></package></report>'
        )
        path = "app/src/main/java/com/example/Vendor.kt"
        source = "val observed = getObserved()\nval dangerous: Boolean = expensiveCall()\n"
        stats = gate.calculate_patch_line_coverage(
            report, {path: {1, 2}}, {path: source}
        )
        self.assertEqual(stats.unmapped_files, (path + ":2",))
        self.assertFalse(gate.meets_threshold(stats, 90.0))

    def test_no_executable_patch_lines_passes(self) -> None:
        stats = gate.PatchCoverage(executable=0, covered=0)
        self.assertTrue(gate.meets_threshold(stats, 90.0))


if __name__ == "__main__":
    unittest.main()


class CoverageRunnerRevisionTests(unittest.TestCase):
    def test_explicit_patch_revisions_are_preserved(self):
        with patch("run_local_patch_coverage.subprocess.run") as run:
            base, head = runner.resolve_revisions({
                "PATCH_BASE_SHA": "a" * 40,
                "PATCH_HEAD_SHA": "b" * 40,
            })
        self.assertEqual(base, "a" * 40)
        self.assertEqual(head, "b" * 40)
        run.assert_not_called()

    def test_missing_or_zero_base_resolves_from_head_parent(self):
        completed = subprocess.CompletedProcess(
            args=["git", "rev-parse", "b" * 40 + "^"],
            returncode=0,
            stdout="c" * 40 + "\n",
            stderr="",
        )
        with patch(
            "run_local_patch_coverage.subprocess.run",
            return_value=completed,
        ) as run:
            base, head = runner.resolve_revisions({
                "PATCH_BASE_SHA": "0" * 40,
                "PATCH_HEAD_SHA": "b" * 40,
            })
        self.assertEqual(base, "c" * 40)
        self.assertEqual(head, "b" * 40)
        run.assert_called_once()

    def test_missing_head_fails_closed(self):
        with self.assertRaises(ValueError):
            runner.resolve_revisions({"PATCH_BASE_SHA": "a" * 40})




class CoverageWorkflowRevisionContractTests(unittest.TestCase):
    def test_pull_request_coverage_builds_and_measures_exact_head_sha(self):
        workflow = (
            Path(__file__).resolve().parents[1] / "workflows" / "coverage.yml"
        ).read_text(encoding="utf-8")
        checkout_steps = workflow.split("- name: Checkout")[1:]
        self.assertEqual(len(checkout_steps), 2)
        for checkout in checkout_steps:
            step = checkout.split("\\n      - name:", 1)[0]
            self.assertNotIn("ref: ${{ github.event.pull_request.head.sha", step)
        self.assertEqual(workflow.count("git rev-parse HEAD^{tree}"), 2)
        self.assertEqual(
            workflow.count('git rev-parse "${PR_HEAD_SHA}^{tree}"'),
            2,
        )
        self.assertIn(
            "PATCH_HEAD_SHA: ${{ github.event.pull_request.head.sha || github.sha }}",
            workflow,
        )

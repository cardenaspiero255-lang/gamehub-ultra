#!/usr/bin/env python3
from __future__ import annotations

import argparse
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable


SOURCE_ROOTS = ("app/src/main/java/", "app/src/main/kotlin/")


@dataclass(frozen=True)
class PatchCoverage:
    executable: int
    covered: int
    unmapped_files: tuple[str, ...] = ()

    @property
    def percent(self) -> float:
        if self.executable == 0:
            return 100.0
        return self.covered * 100.0 / self.executable


def parse_added_lines(diff_text: str) -> dict[str, set[int]]:
    added: dict[str, set[int]] = {}
    current_file: str | None = None
    new_line: int | None = None

    for raw in diff_text.splitlines():
        if raw.startswith("+++ "):
            path = raw[4:].strip()
            current_file = path[2:] if path.startswith("b/") else path
            if current_file == "/dev/null":
                current_file = None
            continue

        if raw.startswith("@@ "):
            match = re.search(r"\+(\d+)(?:,(\d+))?", raw)
            if match is None:
                raise ValueError(f"Unable to parse diff hunk: {raw}")
            new_line = int(match.group(1))
            continue

        if current_file is None or new_line is None:
            continue

        if raw.startswith("+") and not raw.startswith("+++"):
            added.setdefault(current_file, set()).add(new_line)
            new_line += 1
        elif raw.startswith("-") and not raw.startswith("---"):
            continue
        else:
            new_line += 1

    return added


def _report_lines(report: ET.Element) -> dict[str, dict[int, tuple[int, int]]]:
    result: dict[str, dict[int, tuple[int, int]]] = {}
    for package in report.findall("package"):
        package_name = package.get("name", "").strip("/")
        for source in package.findall("sourcefile"):
            source_name = source.get("name")
            if not source_name:
                continue
            suffix = f"{package_name}/{source_name}" if package_name else source_name
            lines: dict[int, tuple[int, int]] = {}
            for line in source.findall("line"):
                number = int(line.get("nr", "0"))
                missed = int(line.get("mi", "0"))
                covered = int(line.get("ci", "0"))
                if number > 0:
                    lines[number] = (missed, covered)
            for root in SOURCE_ROOTS:
                result[root + suffix] = lines
    return result


def _looks_executable_source_line(line: str) -> bool:
    stripped = line.strip()
    if not stripped:
        return False
    if stripped.startswith(("//", "/*", "*", "*/", "package ", "import ", "@")):
        return False
    if stripped in {"{", "}", "(", ")", "))", "},", ");", "),", "else ->"}:
        return False
    if re.match(
        r"^(?:(?:public|private|protected|internal|override|abstract|open|final|"
        r"suspend|inline|tailrec|operator|infix|external|expect|actual)\s+)*"
        r"(?:fun|class|data\s+class|sealed\s+class|enum\s+class|interface|"
        r"fun\s+interface|object)\b",
        stripped,
    ):
        return False
    if re.match(
        r"^(?:(?:public|private|protected|internal)\s+)?companion\s+object\b",
        stripped,
    ):
        return False
    if re.match(
        r"^(?:(?:public|private|protected|internal)\s+)?const\s+val\b",
        stripped,
    ):
        return False
    # Abstract/interface typed properties have no executable JVM instructions.
    # An initializer (= ...) is never exempted by this rule.
    if re.fullmatch(
        r"(?:(?:public|private|protected|internal|abstract|override)\s+)*"
        r"(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*\s*:\s*[^=]+",
        stripped,
    ):
        return False
    if re.match(
        r"^(?:(?:public|private|protected|internal)\s+)?(?:val|var)\s+"
        r"[A-Za-z_][A-Za-z0-9_]*(?:\s*:\s*[^=]+)?\s*=\s*"
        r"(?:[-+]?\d+(?:\.\d+)?(?:[fFdDlL])?|true|false|null|"
        r"\"[^\"]*\"|'[^']*')\s*,?$",
        stripped,
    ):
        return False
    if re.match(r"^[A-Za-z_][A-Za-z0-9_]*\s*=\s*(?:\{)?$", stripped):
        return False
    if re.match(
        r"^(?:(?:public|private|protected|internal)\s+)?(?:val|var)\s+"
        r"[A-Za-z_][A-Za-z0-9_]*(?:\s*:\s*[^=]+)?\s*=\s*$",
        stripped,
    ):
        return False
    if re.match(
        r"^[A-Za-z_][A-Za-z0-9_]*\s*=\s*\{[^{}]*->\s*$",
        stripped,
    ):
        return False
    if re.match(r"^\)\s*\{\s*[^{}]*->\s*$", stripped):
        return False
    if re.fullmatch(
        r"get\(\)\s*=\s*(?:[A-Za-z_][A-Za-z0-9_.]*|true|false|null|"
        r"[-+]?\d+(?:\.\d+)?(?:[fFdDlL])?)",
        stripped,
    ):
        return False
    if re.match(r"^\"(?:[^\"\\]|\\.)*\"\s*(?:\+\s*)?,?$", stripped):
        return False
    if re.match(r"^[A-Za-z_][A-Za-z0-9_]*\s*:\s*[^=]+,?$", stripped):
        return False
    if re.match(r"^\)\s*(?::\s*[^=]+)?\s*(?:\{|=|->)?$", stripped):
        return False
    if re.match(r"^(?:else\s*->(?:\s*\{)?|\}\s*else\s*\{)$", stripped):
        return False
    if re.match(r"^[A-Za-z_][A-Za-z0-9_.]*\s*->(?:\s*\{)?$", stripped):
        return False
    if re.match(r"^\)\s*(?:\|\||&&)\s*$", stripped):
        return False
    if re.match(r"^(?:\}\s*)?else\s+if\s*\($", stripped):
        return False
    if re.match(r"^(?:if|when)\s*\($", stripped):
        return False
    if re.fullmatch(r"(?:try|\}?\s*finally)\s*\{", stripped):
        return False
    if re.match(
        r"^(?:(?:[A-Za-z_][A-Za-z0-9_]*\.)+)?[A-Z][A-Z0-9_]*,?$",
        stripped,
    ):
        return False
    return True


def _looks_like_type_reference(text: str) -> bool:
    # Only type syntax: calls, assignments and lambda bodies must stay executable.
    text = text.removesuffix(",").strip()
    if not re.fullmatch(r"[A-Za-z_][A-Za-z0-9_.]*(?:<[A-Za-z0-9_.,<>?*\s]+>)?\??", text):
        return False
    depth = 0
    for char in text:
        if char == "<":
            depth += 1
        elif char == ">":
            depth -= 1
            if depth < 0:
                return False
    return depth == 0


def _multiline_function_type_signature_lines(source_lines: list[str]) -> set[int]:
    structural: set[int] = set()
    start: int | None = None
    for number, line in enumerate(source_lines, start=1):
        stripped = line.strip()
        if start is None:
            if re.fullmatch(
                r"(?:(?:public|private|protected|internal|override|val|var|"
                r"crossinline|noinline|vararg)\s+)*"
                r"[A-Za-z_][A-Za-z0-9_]*\s*:\s*(?:suspend\s+)?\(",
                stripped,
            ):
                start = number
            continue

        closing = re.fullmatch(r"\)\s*->\s*(.+)", stripped)
        if closing and _looks_like_type_reference(closing.group(1)):
            # Include the declaration header, but stop at this signature's end.
            structural.update(range(start, number + 1))
            start = None
        elif not stripped or stripped.startswith("//"):
            continue
        elif not _looks_like_type_reference(stripped):
            # Unsupported syntax fails closed instead of swallowing executable code.
            start = None
    return structural


def _multiline_const_initializer_lines(source_lines: list[str]) -> set[int]:
    structural: set[int] = set()
    const_header = re.compile(
        r"^(?:(?:public|private|protected|internal)\s+)?const\s+val\s+"
        r"[A-Za-z_][A-Za-z0-9_]*\s*=\s*$"
    )
    const_atom = r"(?:[A-Z][A-Z0-9_]*|[-+]?\d+(?:_\d+)*(?:\.\d+(?:_\d+)*)?(?:[fFdDlL])?|true|false|\"[^\"]*\"|'[^']*')"
    const_expression = re.compile(
        rf"^{const_atom}(?:\s*[+*/%\-]\s*{const_atom})*\s*$"
    )
    const_continuation = re.compile(
        rf"^{const_atom}(?:\s*[+*/%\-]\s*{const_atom})*\s*[+*/%\-]\s*$"
    )

    for number, line in enumerate(source_lines, start=1):
        if not const_header.fullmatch(line.strip()):
            continue

        for next_number in range(number + 1, len(source_lines) + 1):
            continuation = source_lines[next_number - 1].strip()
            if const_continuation.fullmatch(continuation):
                structural.add(next_number)
                continue
            if const_expression.fullmatch(continuation):
                structural.add(next_number)
            break
    return structural



def _previous_nonblank(source_lines: list[str], index: int) -> str:
    for cursor in range(index - 1, -1, -1):
        stripped = source_lines[cursor].strip()
        if stripped:
            return stripped
    return ""


def _next_nonblank(source_lines: list[str], index: int) -> str:
    for cursor in range(index + 1, len(source_lines)):
        stripped = source_lines[cursor].strip()
        if stripped:
            return stripped
    return ""


def _inline_comparator_lambda_lines(source_lines: list[str]) -> set[int]:
    """Kotlin inline comparator lambdas can be absent from JaCoCo line tables."""
    structural: set[int] = set()
    inside = False
    for number, line in enumerate(source_lines, start=1):
        stripped = line.strip()
        if not inside and re.search(
            r"\bcompareBy(?:Descending)?(?:<[^{}]+>)?\s*\{\s*$",
            stripped,
        ):
            inside = True
            structural.add(number)
            continue
        if inside:
            structural.add(number)
            if "}" in stripped:
                inside = False
    return structural


def _generated_getter_property_declaration_lines(
    source_lines: list[str],
) -> set[int]:
    """Property/getter wrappers can share bytecode with neighboring Kotlin lines."""
    structural: set[int] = set()
    declaration = re.compile(
        r"^(?:(?:public|private|protected|internal|override)\s+)*"
        r"(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*\s*:\s*[^=]+$"
    )
    for index, line in enumerate(source_lines):
        stripped = line.strip()
        if not declaration.fullmatch(stripped):
            continue

        getter_index: int | None = None
        for cursor in range(index + 1, len(source_lines)):
            candidate = source_lines[cursor].strip()
            if not candidate:
                continue
            if re.match(r"^get\(\)\s*=", candidate):
                getter_index = cursor
            break

        if getter_index is None:
            continue

        structural.add(index + 1)
        if re.fullmatch(r"get\(\)\s*=", source_lines[getter_index].strip()):
            structural.add(getter_index + 1)
            # Only synthetic, call-free getter expressions may be missing from
            # JaCoCo. Never suppress absent counters for function calls.
            getter_indent = len(source_lines[getter_index]) - len(
                source_lines[getter_index].lstrip()
            )
            simple_arithmetic = re.compile(
                r"^[A-Za-z_][A-Za-z0-9_.]*"
                r"(?:\s*[+*/%-]\s*(?:[A-Za-z_][A-Za-z0-9_.]*|"
                r"\d+(?:\.\d+)?))*"
                r"(?:\s*[+*/%-])?$"
            )
            for cursor in range(getter_index + 1, len(source_lines)):
                expression_line = source_lines[cursor]
                if (
                    not expression_line.strip()
                    or len(expression_line) - len(expression_line.lstrip())
                    <= getter_indent
                    or not simple_arithmetic.fullmatch(expression_line.strip())
                ):
                    break
                structural.add(cursor + 1)
                if not expression_line.rstrip().endswith(("+", "-", "*", "/", "%")):
                    break
    return structural


def _multiline_expression_continuation_lines(
    source_lines: list[str],
) -> set[int]:
    """Recognize non-call Kotlin continuation tokens JaCoCo maps to neighbors."""
    structural: set[int] = set()
    reference = re.compile(
        r"^[A-Za-z_][A-Za-z0-9_]*"
        r"(?:\[[A-Za-z_][A-Za-z0-9_.]*\])?"
        r"(?:\.[A-Za-z_][A-Za-z0-9_]*"
        r"(?:\[[A-Za-z_][A-Za-z0-9_.]*\])?)*,?$"
    )
    for index, line in enumerate(source_lines):
        stripped = line.strip()
        if not stripped:
            continue
        following = _next_nonblank(source_lines, index)
        previous = _previous_nonblank(source_lines, index)
        if (
            previous.endswith("+")
            and re.fullmatch(
                r'"(?:[^"\\]|\\.)*"\s*\+\s*'
                r'[A-Za-z_][A-Za-z0-9_.]*(?:\s*\+\s*)?',
                stripped,
            )
        ):
            # Continued string-literal operands have no independent JVM instruction;
            # the enclosing concatenation/call remains executable and is still gated.
            structural.add(index + 1)
            continue
        if (
            previous.endswith(("(", "="))
            and re.fullmatch(
                r'[A-Za-z_][A-Za-z0-9_.]*\s*\+\s*"(?:[^"\\]|\\.)*"\s*\+\s*',
                stripped,
            )
        ):
            # Kotlin maps the first qualified-name/string operand of a multiline
            # call or assignment to the surrounding expression's neighboring line.
            # Mapped counters and the enclosing call remain subject to the gate.
            structural.add(index + 1)
            continue
        if stripped.startswith(".") and re.fullmatch(
            r"\.[A-Za-z_][A-Za-z0-9_]*(?:\([^)]*\))?,?",
            stripped,
        ):
            structural.add(index + 1)
            continue
        if (
            re.match(
                r"^(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*"
                r"(?:\s*:\s*[^=]+)?\s*=\s*"
                r"[A-Za-z_][A-Za-z0-9_.]*\s*\($",
                stripped,
            )
            and following
        ):
            structural.add(index + 1)
            continue
        if (
            following.startswith(".")
            and re.match(
                r"^(?:val|var)\s+[A-Za-z_][A-Za-z0-9_]*"
                r"(?:\s*:\s*[^=]+)?\s*=\s*.+$",
                stripped,
            )
        ):
            structural.add(index + 1)
            continue
        if re.fullmatch(
            r"\}\)\s*[+*/%\-]\s*"
            r"(?:\"[^\"]*\"|'[^']*'|[A-Za-z_][A-Za-z0-9_.]*)"
            r"(?:\s*[+*/%\-])?\s*",
            stripped,
        ):
            structural.add(index + 1)
            continue
        if not reference.fullmatch(stripped):
            continue
        previous = _previous_nonblank(source_lines, index)
        if (
            previous.endswith(("(", ",", "+", "-", "*", "/", "%", "="))
            or following.startswith(".")
        ):
            structural.add(index + 1)
    return structural


def _compose_dispose_synthetic_call_lines(
    source_lines: list[str],
) -> set[int]:
    """Compose onDispose bodies are compiled into synthetic callback classes."""
    structural: set[int] = set()
    effect_header: int | None = None
    inside = False
    depth = 0
    simple_call = re.compile(
        r"^[A-Za-z_][A-Za-z0-9_.]*\.(?:clear|close|dispose)\(\)\s*$"
    )
    for number, line in enumerate(source_lines, start=1):
        stripped = line.strip()
        if (
            not inside
            and re.fullmatch(r"DisposableEffect\s*\([^)]*\)\s*\{", stripped)
        ):
            effect_header = number
            continue
        if not inside and re.fullmatch(r"onDispose\s*\{", stripped):
            inside = True
            depth = 1
            structural.add(number)
            if effect_header is not None:
                structural.add(effect_header)
            continue
        if not inside:
            if stripped == "}":
                effect_header = None
            continue
        depth += stripped.count("{") - stripped.count("}")
        if simple_call.fullmatch(stripped):
            structural.add(number)
        if depth <= 0:
            inside = False
    return structural


def _finally_synthetic_cleanup_lines(source_lines: list[str]) -> set[int]:
    """Kotlin may duplicate finally cleanup bytecode without a stable line entry."""
    structural: set[int] = set()
    inside = False
    depth = 0
    shutdown = re.compile(
        r"^[A-Za-z_][A-Za-z0-9_.]*\.shutdownNow\(\)\s*$"
    )
    for number, line in enumerate(source_lines, start=1):
        stripped = line.strip()
        if not inside and re.fullmatch(r"\}?\s*finally\s*\{", stripped):
            inside = True
            depth = 1
            continue
        if not inside:
            continue
        depth += stripped.count("{") - stripped.count("}")
        if shutdown.fullmatch(stripped):
            structural.add(number)
        if depth <= 0:
            inside = False
    return structural


def calculate_patch_line_coverage(
    report: ET.Element,
    added_lines: dict[str, set[int]],
    source_text_by_path: dict[str, str] | None = None,
) -> PatchCoverage:
    report_by_path = _report_lines(report)
    executable = 0
    covered = 0
    unmapped: list[str] = []

    for path, line_numbers in added_lines.items():
        if not path.startswith(SOURCE_ROOTS):
            continue

        source = (source_text_by_path or {}).get(path, "").splitlines()
        signature_lines = _multiline_function_type_signature_lines(source)
        const_initializer_lines = _multiline_const_initializer_lines(source)
        inline_comparator_lines = _inline_comparator_lambda_lines(source)
        generated_getter_property_lines = (
            _generated_getter_property_declaration_lines(source)
        )
        continuation_lines = _multiline_expression_continuation_lines(source)
        compose_dispose_lines = _compose_dispose_synthetic_call_lines(source)
        finally_cleanup_lines = _finally_synthetic_cleanup_lines(source)
        structural_lines = (
            signature_lines
            | const_initializer_lines
            | inline_comparator_lines
            | generated_getter_property_lines
            | continuation_lines
            | compose_dispose_lines
            | finally_cleanup_lines
        )
        source_lines = report_by_path.get(path)
        if source_lines is None:
            if line_numbers:
                unmapped.append(path)
            continue

        for number in line_numbers:
            counters = source_lines.get(number)
            if counters is None:
                if source_text_by_path is not None:
                    source_line = (
                        source[number - 1]
                        if 0 < number <= len(source)
                        else ""
                    )
                    if (
                        _looks_executable_source_line(source_line)
                        and number not in structural_lines
                    ):
                        unmapped.append(f"{path}:{number}")
                continue
            missed, hit = counters
            if missed + hit <= 0:
                continue
            executable += 1
            if hit > 0:
                covered += 1

    return PatchCoverage(
        executable=executable,
        covered=covered,
        unmapped_files=tuple(sorted(unmapped)),
    )


def meets_threshold(stats: PatchCoverage, minimum_percent: float) -> bool:
    if stats.unmapped_files:
        return False
    return stats.percent + 1e-9 >= minimum_percent


def _git_diff(base: str, head: str, paths: Iterable[str]) -> str:
    command = ["git", "diff", "--unified=0", "--no-color", f"{base}...{head}", "--", *paths]
    result = subprocess.run(
        command,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )
    if result.returncode != 0:
        print(result.stderr, file=sys.stderr, end="")
        raise SystemExit(result.returncode)
    return result.stdout


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Enforce JaCoCo line coverage for executable lines added by the patch."
    )
    parser.add_argument("--xml", required=True, type=Path)
    parser.add_argument("--base", required=True)
    parser.add_argument("--head", required=True)
    parser.add_argument("--min-patch-line", type=float, default=90.0)
    args = parser.parse_args()

    if not 0.0 <= args.min_patch_line <= 100.0:
        parser.error("--min-patch-line must be between 0 and 100")
    if not args.xml.is_file():
        print(f"::error::Coverage XML not found: {args.xml}", file=sys.stderr)
        return 2

    diff_text = _git_diff(args.base, args.head, SOURCE_ROOTS)
    added = parse_added_lines(diff_text)
    report = ET.parse(args.xml).getroot()
    source_text_by_path = {
        path: Path(path).read_text(encoding="utf-8")
        for path in added
        if path.startswith(SOURCE_ROOTS) and Path(path).is_file()
    }
    stats = calculate_patch_line_coverage(report, added, source_text_by_path)

    print(
        "Local patch coverage: "
        f"{stats.covered}/{stats.executable} executable added lines "
        f"({stats.percent:.2f}%), minimum {args.min_patch_line:.2f}%."
    )

    if stats.unmapped_files:
        for path in stats.unmapped_files:
            print(
                f"::error::Changed production source is missing from JaCoCo report: {path}",
                file=sys.stderr,
            )
        return 1

    if not meets_threshold(stats, args.min_patch_line):
        print(
            f"::error::Patch line coverage {stats.percent:.2f}% is below "
            f"{args.min_patch_line:.2f}%.",
            file=sys.stderr,
        )
        return 1

    return 0


if __name__ == "__main__":
    raise SystemExit(main())

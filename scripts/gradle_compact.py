#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# https://www.apache.org/licenses/LICENSE-2.0
"""
Runs a Gradle command and filters the output to minimize token consumption:
- Suppresses repetitive task UP-TO-DATE / SKIPPED lines
- Preserves W3C table summaries and top failure reasons
- Preserves regression / progression gates and baseline notifications
- Preserves compilation errors, test failures, and build status
"""
import sys
import subprocess

def main():
    if len(sys.argv) < 2:
        print("Usage: gradle_compact.py <gradle-task> [args...]")
        sys.exit(1)

    cmd = ["./gradlew"] + sys.argv[1:]
    proc = subprocess.Popen(
        cmd,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        bufsize=1
    )

    w3c_table_lines = []
    error_lines = []
    summary_lines = []
    in_top_failures = False
    in_regressions = False
    in_progressions = False

    for line in proc.stdout:
        line_clean = line.rstrip()
        stripped = line_clean.strip()

        # Capture W3C summary table lines
        if stripped.startswith("|") or "----------------------------------------------------------------------------------" in stripped:
            w3c_table_lines.append(stripped)
            continue

        # Capture baseline messages
        if stripped.startswith("[ExpectedPassManager]") or "expected passes]" in stripped:
            w3c_table_lines.append(stripped)
            continue

        # Capture regression section
        if stripped.startswith("REGRESSIONS DETECTED"):
            in_regressions = True
            w3c_table_lines.append(stripped)
            continue
        if in_regressions:
            if stripped.startswith("- [") or stripped.startswith("... and"):
                w3c_table_lines.append(stripped)
                continue
            elif not stripped:
                continue
            else:
                in_regressions = False

        # Capture progression section
        if stripped.startswith("PROGRESSIONS DETECTED"):
            in_progressions = True
            w3c_table_lines.append(stripped)
            continue
        if in_progressions:
            if stripped.startswith("+ [") or stripped.startswith("... and") or "Run with -PupdateExpectedPass=true" in stripped:
                w3c_table_lines.append(stripped)
                continue
            elif not stripped:
                continue
            else:
                in_progressions = False

        # Capture top failure reasons section
        if stripped.startswith("Top failure reasons:"):
            in_top_failures = True
            w3c_table_lines.append(stripped)
            continue
        if in_top_failures:
            if stripped.startswith("- ["):
                w3c_table_lines.append(stripped)
                continue
            elif not stripped:
                continue
            else:
                in_top_failures = False

        # Capture build result summary
        if any(keyword in line_clean for keyword in [
            "BUILD SUCCESSFUL", "BUILD FAILED", "actionable tasks", 
            "tests completed", "There were failing tests"
        ]):
            summary_lines.append(line_clean)
            continue

        # Capture failures / errors
        if any(err_kw in line_clean for err_kw in [
            "FAILED", "FAILURE", "Error:", "error:", "[Fatal Error]", 
            "Exception", "AssertionFailedError", "> Compilation", "REGRESSION:"
        ]):
            error_lines.append(line_clean)
            continue

    proc.wait()

    # Output formatting:
    # 1. Any failures/errors (capped to most relevant 25 lines to prevent token explosion)
    if error_lines:
        print("=== FAILURES / ERRORS ===")
        if len(error_lines) > 25:
            for el in error_lines[:20]:
                print(el)
            print(f"... and {len(error_lines) - 20} more failure lines.")
        else:
            for el in error_lines:
                print(el)
        print()

    # 2. W3C table if present
    if w3c_table_lines:
        print("\n".join(w3c_table_lines))
        print()

    # 3. Gradle summary lines
    if summary_lines:
        for sl in summary_lines:
            print(sl)

    sys.exit(proc.returncode)

if __name__ == "__main__":
    main()

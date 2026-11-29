<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Agent Rules: Dágny

**Tech Stack & Architecture**
- **Java**: Java 25 LTS (OpenJDK 25, preconfigured in `PATH`/`JAVA_HOME`).
- **Engine**: XSLT 3.0 & XPath 3.1 bytecode engine using Java 25 `java.lang.classfile` API.
- **Data Model**: Struct-of-Arrays (SoA) `FlatNodeStore`, two-tier `NamePool`, Woodstox StAX parser.
- **Parser**: ANTLR 4 for XPath 3.1 expressions.
- **Testing**: JUnit 5 (JUnit Jupiter) + AssertJ. W3C Test-Harness via `@TestFactory` Dynamic Tests.
- **Build**: Gradle multi-project (`:runtime`, `:compiler`, `:test-harness`, `build-logic`).

**Development Principles & Refactoring**
- **No Backwards Compatibility Required**: Backwards compatibility for internal/legacy APIs, deprecations, or compatibility shims is explicitly NOT desired. Replace and remove superseded code directly and cleanly instead of preserving legacy classes or bridges.

**W3C & QT3 Test-Harness**
- **Subproject**: `:test-harness` contains the official test suite runners:
  - **W3C Conformance Suite**: `W3cConformanceTest` (`:test-harness:w3cTest`) executing the W3C XSLT 3.0 test catalog.
  - **QT3 Test Suite**: `Qt3ConformanceTest` (`:test-harness:qt3Test`) executing XPath 3.1 and Functions & Operators test catalog.
- **Runner**: Always use `./scripts/gradle_compact.py` instead of raw `./gradlew` for token-optimized output and regression gating.
- **Regression Gating**: Tests are gated against `test-harness/src/test/resources/expected-pass.txt`. Any test case that previously passed and now fails triggers a build failure (`REGRESSIONS DETECTED`).
- **Commands**:
  - Full check with regression gate: `./scripts/gradle_compact.py check` (or skip W3C with `-PskipW3c=true`).
  - Unit tests only: `./scripts/gradle_compact.py test` (or `:compiler:test`, `:runtime:test`).
  - Run specific W3C test set: `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="<set-name>"`
  - Run specific W3C test case: `./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="<case-name>"`
  - Run QT3 test set: `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set-name>"`
  - Update baseline with new progressions: `./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true`

**Git & Governance**
- **Commits**: Conventional Commits (`feat:`, `fix:`, `test:`, `refactor:`, `chore:`). Compact, imperative mood.
- **Commit Footer**: Every commit MUST end with:
  ```text
  ---
  Generated-by: Antigravity
  ```
- **Authorship**: Never include AI/agent in author or `Co-Authored-By`.
- **Untracked Docs**: `docs/worklogs/PHASE_1_W3C_TYPSYSTEM_UND_SPEC_COMPLIANCE.md`, `docs/worklogs/PHASE_2_STATE_ISOLATION_UND_LOOM_READINESS.md` and following are local scratchpads. NEVER stage or commit them!

**Workflow & Interaction**
- **Verification**: Run `./scripts/gradle_compact.py check` before finishing tasks. For targeted W3C tests, use `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="<set>"`.
- **User Questions**: When asking the user a question, block and wait for answer; do NOT invoke tools concurrently.
- **Conciseness**: Keep responses brief, structured, and use GitHub markdown links (`file://`).

# Execution Rules for Gradle Tests via Python
When using Python scripts or `python -c` via `run_command` to run Gradle tests and filter output:
1. **Unbuffered Python:** Always invoke Python with `-u` (`python3 -u ...`) so filtered output streams immediately and does not trigger an idle timeout.
2. **Disable Gradle Daemon for Agent Runs:** Always pass `--no-daemon` and `--console=plain` to `./gradlew` inside the Python wrapper so child processes close their file descriptors cleanly when tests finish.
3. **WaitMsBeforeAsync & Persistent Mode:** Set `WaitMsBeforeAsync` on `run_command` to the maximum value (or set `RunPersistent: true`) for long test suites.
4. **Timeout Handling in Python:** If `subprocess.run` or `subprocess.Popen` is used inside Python, set `timeout=1800` (30 minutes) and stream lines via `Popen(..., stdout=subprocess.PIPE, text=True)` instead of blocking silently with `capture_output=True`.

---
name: gradle-test-runner
description: Runs Gradle verification, W3C, and QT3 tests with token-optimized compact output and regression gating
---

# Gradle Compact Test Runner

Use `./scripts/gradle_compact.py` instead of raw `./gradlew` to run build, test, and verification tasks. It suppresses task chatter and passing test spam, while preserving:
- Compilation errors and stack traces
- Failing tests with assertion messages and regression detections
- W3C and QT3 test result tables and top failure reasons
- Links to HTML/XML reports

## Commands

- **Full Project Verification** (runs unit tests and W3C suite against versioned `expected-pass.txt` regression gate):
  ```bash
  ./scripts/gradle_compact.py check
  ```
  *(To run verification with a specific W3C test set: `./scripts/gradle_compact.py check -PtestSet="<set-name>"`; to skip W3C in check: `-PskipW3c=true`)*

- **Unit Tests**:
  ```bash
  ./scripts/gradle_compact.py test
  ```

- **Single Module Unit Tests**:
  ```bash
  ./scripts/gradle_compact.py :compiler:test
  ./scripts/gradle_compact.py :runtime:test
  ```

- **W3C Conformance Test Set**:
  ```bash
  ./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="<set-name>"
  ```

- **QT3 Test Suite (XPath 3.1 / Functions & Operators)**:
  ```bash
  ./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set-name>"
  ```

- **Update Expected Pass Baseline**:
  ```bash
  ./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true
  ./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set-name>" -PupdateExpectedPass=true
  ```

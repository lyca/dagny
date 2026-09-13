---
name: gradle-test-runner
description: Runs Gradle verification and W3C tests with token-optimized compact output
---

# Gradle Compact Test Runner

Use `./scripts/gradle_compact.py` instead of raw `./gradlew` to run build, test, and verification tasks. It suppresses task chatter and passing test spam, while preserving:
- Compilation errors and stack traces
- Failing tests with assertion messages
- W3C test result tables and top failure reasons
- Links to HTML/XML reports

## Commands

- **Full Project Verification**:
  ```bash
  ./scripts/gradle_compact.py check
  ```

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

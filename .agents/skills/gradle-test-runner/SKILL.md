---
name: gradle-test-runner
description: Runs Gradle verification, W3C, and QT3 tests with token-optimized compact output and regression gating
---

# Gradle Compact Test Runner

Use `./scripts/gradle_compact.py` instead of raw `./gradlew` to suppress passing-test spam while preserving compile errors, failing assertions, `expected-pass.txt` regressions, W3C/QT3 result tables, and report links.

- Full check (unit + W3C regression gate): `./scripts/gradle_compact.py check` (skip W3C: `-PskipW3c=true`)
- Unit tests: `./scripts/gradle_compact.py test` (or `:compiler:test`, `:runtime:test`)
- W3C set / case: `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="<set>"` / `-PtestCase="<case>"`
- QT3 set: `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set>"`
- Update baseline: add `-PupdateExpectedPass=true` to `:test-harness:w3cTest` or `:test-harness:qt3Test`

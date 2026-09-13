<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Agent Rules: Dagný

**Tech Stack & Architecture**
- **Java**: Java 25 LTS (OpenJDK 25, preconfigured in `PATH`/`JAVA_HOME`).
- **Engine**: XSLT 3.0 & XPath 3.1 bytecode engine using Java 25 `java.lang.classfile` API.
- **Data Model**: Struct-of-Arrays (SoA) `FlatNodeStore`, two-tier `NamePool`, Woodstox StAX parser.
- **Parser**: ANTLR 4 for XPath 3.1 expressions.
- **Testing**: JUnit 5 (JUnit Jupiter) + AssertJ. W3C Test-Harness via `@TestFactory` Dynamic Tests.
- **Build**: Gradle multi-project (`:runtime`, `:compiler`, `:test-harness`, `build-logic`).

**Git & Governance**
- **Commits**: Conventional Commits (`feat:`, `fix:`, `test:`, `refactor:`, `chore:`). Compact, imperative mood.
- **Commit Footer**: Every commit MUST end with:
  ```text
  ---
  Generated-by: Antigravity
  ```
- **Authorship**: Never include AI/agent in author or `Co-Authored-By`.
- **Untracked Docs**: `PROJECT_PROGRESS.md` and `SESSION_CONTEXT.md` are local scratchpads. NEVER stage or commit them!

**Workflow & Interaction**
- **Verification**: Run `./gradlew check` before finishing tasks. For W3C tests, use `./gradlew w3cTest -PtestSet="<set>"`.
- **User Questions**: When asking the user a question, block and wait for answer; do NOT invoke tools concurrently.
- **Conciseness**: Keep responses brief, structured, and use GitHub markdown links (`file://`).

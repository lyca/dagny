<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Agent Rules: Dagny

**Core & Tech Stack**
- **Java Version**: Java 25 LTS (OpenJDK 25) with modern platform features (Foreign Function & Memory / FFM API `Arena` & `MemorySegment`, Stream Gatherers, Pattern Matching).
- **Architecture**: Ahead-of-Time (AOT) Java source generation via CodeModel compiled to bytecode via `javax.tools.JavaCompiler` targeting XSLT 3.0 and XPath 3.1.
- **Data Model**: Struct-of-Arrays (SoA) primitive `NodeStore` (32-bit `nodeId`), Two-Tier `NamePool` (System Pool < 1024, Dynamic Pool >= 1024), continuous zero-copy text buffers / off-heap memory mapping.
- **XML Parsing**: Woodstox (StAX / StAX2) for high-speed streaming tree construction.
- **Grammar**: ANTLR 4 for XPath 3.1 grammar and AST parsing.
- **Tests**: Use JUnit 5 (JUnit Jupiter) exclusively (assertj-core for assertions).

**Build**
- **Build System**: Gradle multi-project build using Kotlin DSL (`*.gradle.kts`).
- **Conventions**: Convention plugins inside `build-logic` (`buildlogic.java-common-conventions`, `buildlogic.java-library-conventions`) to guarantee Configuration Cache compatibility and strict project isolation.
- **Toolchain**: Enforce Java 25 language version via toolchain in `build-logic`.
- **Dependency Management**: Centralized Gradle Version Catalog in `gradle/libs.versions.toml`.
- **Group ID**: `de.lyca.dagny`.
- **Build & Verification**: Execute `./gradlew check` and `./gradlew test`.

**Structure**
- `:runtime`: Primitive `FlatNodeStore` (SoA topology, off-heap FFM support), Two-Tier `NamePool`, XDM sequence and item model, Woodstox StAX loader, XPath 3.1 built-in function library, and streaming serializers.
- `:compiler`: ANTLR 4 XPath 3.1 lexer/parser, XSLT 3.0 document AST, pattern matcher & priority resolution, CodeModel Java code generation, and runtime compiler facade.
- `:test-harness`: W3C test suite runner (XSLT30TS / QT3TS test catalog runner), test fixtures, and end-to-end integration tests.
- `build-logic`: Reusable Gradle convention plugins for shared build configuration.

**PRs, Commits & Governance**
- **Attribution**: Autonomous agent PRs MUST append footer: `\n---\nGenerated-by: <Agent>`
- **Authorship**: NO AI in `Co-Authored-By`. Humans act as authors.
- **Commits**: USE Conventional Commits (`feat:`, `fix:`, etc.). Keep messages COMPACT. Imperative mood. Explain *why*.
- **Security**: NO secrets. NO new external dependencies outside `test` scope without user consent.

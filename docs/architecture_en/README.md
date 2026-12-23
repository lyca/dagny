<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Dagný – Architecture Documentation (arc42)

This documentation describes the software architecture of **Dagný** (`de.lyca.dagny`), an XSLT 3.0 and XPath 3.1 compiler and runtime engine built on **Java 25 LTS**, structured according to the official [arc42 template](https://arc42.org/).

> *Note: This is the English translation of the arc42 architecture documentation. The original German version is available in [`docs/architecture/`](../architecture/README.md).*

> **Documentation baseline:** Verified against repository state `main` (`1.0.0`, following completion of phases 36–104): **266** `:runtime` main classes (~67.5 kLOC), **268** `:compiler` main classes + ANTLR 4 grammar (~62.9 kLOC), and **43** `:test-harness` main classes (~8.5 kLOC) — **577** main classes (~138.8 kLOC) and **801** verified Java source files in total including tests (**0 LOC baseline violations**, maximum `848` LOC), **80.22% line / 61.08% branch** aggregated JaCoCo coverage, and **14 JMH benchmark classes** (**106** `@Benchmark` methods).

---

## Executive Summary & Architecture Highlights

Dagný aims to combine **full W3C XSLT 3.0 and XPath 3.1 conformance** with **native JVM throughput**, **XML security-by-design**, and a **minimal memory footprint**:

- **Direct JEP 484 Bytecode Synthesis:** Instead of interpreting templates or pulling in external bytecode libraries, [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) compiles stylesheets directly via the Java 25 Class-File API (`java.lang.classfile`) into **Hidden Classes with `ClassData`** (`GeneratedStylesheet_<N>`), guarded by `TransformOptions.strictBytecodeOnly()` and strict decoupling via `CompilerServices` (`ServiceLoader`).
- **SoA `FlatNodeStore` & Off-Heap FFM `MemorySegmentNodeStore`:** XML documents are loaded via Woodstox StAX (`XmlTreeLoader`) object-free into parallel primitive arrays (~25 B/node topology footprint, $O(1)$ subtree skipping via `subtreeEnd`, zero-copy text access via `CharSequenceSlice`); starting at `10 MB`, `AdaptiveNodeStoreBuilder` transparently switches to off-heap `MemorySegment`s (Java 25 FFM) with deterministic `Arena` cleanup.
- **Two-Tier `NamePool` & Persistent Zero-Alloc Structures:** 32-bit fingerprints with child overlays (`createChildPool()`), 32-way HAMT (`MapItem`), 32-way vector trie (`PersistentSequenceVector` in `ArrayItem`), unified `XdmKeyIndex`/`IntObjectHashMap`, $O(N+M)$ KMP UCA matching, zero-alloc serializers (`CharMapTable` + span bulk-writes), and iterative stack-safe tree traversals.
- **Virtual-Thread Readiness (Project Loom):** Strictly immutable [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java) and [`Executable`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java) artifacts, **0 `ThreadLocal`s** and **0 `synchronized`** blocks in production code (`ArchitectureMetricsTest`), isolated `PackageRegistry` snapshots, `ScopedValue<Controller>` (`Controller.CURRENT`), and strictly bounded static caches.
- **Security-by-Design & JAXP SPI (XSLT & XPath):** Consistent [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`), `WoodstoxFactoryCache`, `SafeHttpLoader`, and full support for all 8 JAXP adapters (`Stream`/`SAX`/`DOM`/`StAX` `Source` & `Result`), `getAssociatedStylesheet(...)`, and `XPathFactory`.
- **True StAX Streaming (`streamable="yes"`):** Static W3C posture/sweep analysis (`StreamabilityChecker`) paired with a forward-only StAX cursor pipeline (`StaxStreamCursor`, `StreamingTemplateDispatcher`) for documents > 100 MB within `-Xmx64m`.
- **Verified Conformance:** **100.0%** of the executable W3C XSLT 3.0 test suite (**10,915 / 10,915** tests) and **99.6%** of the executable QT3 XPath 3.1 / F&O test suite (**20,173 / 20,245** tests; **99.8%** excluding XQuery-only `fn:load-xquery-module`).

---

## Key Metrics at a Glance

| Dimension | Metric / Technology | Anchored In |
| :--- | :--- | :--- |
| **Runtime Platform** | Java 25 LTS (`JavaLanguageVersion.of(25)`), Gradle 9.7.1 | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) |
| **Bytecode Backend** | Java 25 Class-File API (JEP 484), `defineHiddenClassWithClassData` | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) |
| **Tree Model** | SoA `FlatNodeStore` (25 B/node) & Off-Heap FFM `MemorySegmentNodeStore` | [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java), [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) |
| **XML Parser & Security** | Woodstox `7.1.0` + `stax2-api` `4.2.2`, `XmlSecurityPolicy`, `SafeHttpLoader` | [`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java), [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) |
| **XPath Frontend** | ANTLR `4.13.2` (`XPath31.g4`, 621 lines) | [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4) |
| **W3C XSLT 3.0** | **10,915 / 10,915** (**100.0%**, 233 test sets) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 / F&O** | **20,173 / 20,245** (**99.6%**, 419 test sets) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Coverage & Doc Gates** | **80.22% line / 61.08% branch** aggregated (ratchet ≥ 80% / ≥ 60%); `javadoc` (`-Xdoclint:all,-missing -Werror`) | [`build.gradle.kts`](../../build.gradle.kts), [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) |
| **JMH Benchmark Suite** | **14** JMH classes (**106** `@Benchmark` methods, `jmhCompare` / `jmhQuickCompare`, `-prof gc`) | [`test-harness/build.gradle.kts`](../../test-harness/build.gradle.kts), [`scripts/jmh_summary.py`](../../scripts/jmh_summary.py) |
| **Loom & Code Hygiene** | **0** `ThreadLocal`s, **0** `synchronized`, **0** LOC baseline violations (801 files ≤ 850 LOC, max `848`) | [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java), [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) |

---

## Table of Contents (arc42 Sections 1–12)

| # | Chapter | Focus Areas |
| :-: | :--- | :--- |
| **1** | [Introduction and Goals](01_introduction_and_goals.md) | Problem statement, XSLT 3.0 / XPath 3.1 scope, top-5 quality goals, stakeholders |
| **2** | [Architecture Constraints](02_architecture_constraints.md) | Java 25 LTS, JEP 484, Gradle multi-project build, regression gating, conventions |
| **3** | [System Scope and Context](03_system_scope_and_context.md) | Business & technical context, JAXP SPI, Direct Pipeline API, Woodstox, ANTLR 4 |
| **4** | [Solution Strategy](04_solution_strategy.md) | SoA tree, Two-Tier `NamePool`, bytecode synthesis & method-splitting, streaming, `ScopedValue` |
| **5** | [Building Block View](05_building_block_view.md) | Level 1 (modules), Level 2/3 (all actual `:runtime`, `:compiler`, and `:test-harness` packages) |
| **6** | [Runtime View](06_runtime_view.md) | Stylesheet compilation, zero-copy XML ingestion, template dispatch, StAX streaming |
| **7** | [Deployment View](07_deployment_view.md) | JAR artifacts, 3 SPI registrations (XSLT/XPath/`CompilerServices`), JDK 25 / off-heap runtime, Loom model |
| **8** | [Crosscutting Concepts](08_crosscutting_concepts.md) | SoA & off-heap FFM, `NamePool`, XDM 3.1 tries, `sealed XPathException`, streamability, `XmlSecurityPolicy`, zero-alloc |
| **9** | [Architecture Decisions](09_architecture_decisions.md) | ADR-001 through ADR-011 (JEP 484, SoA, NamePool, ANTLR 4, Woodstox, UCA, Loom, Basic Scope, FFM, Security, Iterative/Tries) |
| **10** | [Quality Requirements](10_quality_requirements.md) | Quality tree, W3C/QT3 conformance scenarios, JaCoCo/Javadoc/security gates & 14 JMH suites (106 methods) |
| **11** | [Risks and Technical Debt](11_risks_and_technical_debt.md) | JVM 64 KB limit, 0 open technical debts (TD-01 & TD-02 closed), system boundaries & completed phases 36–104 |
| **12** | [Glossary](12_glossary.md) | Domain and architecture terms (XDM, SoA, FFM, `XmlSecurityPolicy`, `CharMapTable`, `PersistentSequenceVector`, JEP 484, etc.) |

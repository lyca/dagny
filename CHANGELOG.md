<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Changelog

All notable changes to **Dagný** (`de.lyca.dagny`) will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [0.1.0] - 2026-12-21

Initial public release of **Dagný**, a high-performance XSLT 3.0 and XPath 3.1 compiler and runtime engine for **Java 25 LTS**.

### Added

- **Java 25 LTS Bytecode Compiler (JEP 484):** Direct JVM bytecode synthesis via `java.lang.classfile` into unloadable Hidden Classes (`defineHiddenClassWithClassData`) with automatic method-splitting (`ChunkManager`), primitive `long`/`double`/`int` unboxing, and strict bytecode-only verification guards.
- **W3C XSLT 3.0 & XPath 3.1 Conformance:**
  - **100.0%** executable W3C XSLT 3.0 conformance (`10,915 / 10,915` tests) covering the XSLT 3.0 Basic Processor plus optional Streaming, Higher-Order Functions, Dynamic Evaluation (`xsl:evaluate`, `fn:transform`), Packages (`xsl:package`, `xsl:use-package`, `xsl:override`, `xsl:accept`, `xsl:expose`), and Backwards Compatibility profiles.
  - **99.6%** executable W3C QT3 XPath 3.1 & F&O conformance (`20,173 / 20,247` tests; 99.8% excluding XQuery-only `fn:load-xquery-module`).
- **Zero-Allocation SoA Tree Model & Off-Heap FFM Tier:**
  - Primitive Struct-of-Arrays `FlatNodeStore` (~25 B/node topology footprint, $O(1)$ subtree skipping) with single-pass Woodstox StAX2 ingestion.
  - Automatic Java 25 Foreign Function & Memory (FFM) off-heap tier (`MemorySegmentNodeStore`, default threshold ≥ 10 MB via `-Ddagny.nodestore.offheap.thresholdBytes`) with deterministic `Arena` cleanup via `TransformResourceTracker`.
  - Two-tier lock-free `NamePool` with per-invocation child overlays.
- **True StAX Streaming Pipeline (`streamable="yes"`):** Static W3C posture and sweep analysis (`StreamabilityChecker`, `XTSE3430`) and forward-only `StaxStreamCursor` execution capable of transforming `> 100 MB` XML documents within `-Xmx64m`.
- **Project Loom & Concurrency Safety:**
  - Strictly immutable compiled stylesheets (`CompiledStylesheet`, `DagnyTemplates`) and XPath expressions (`DagnyXPathExpression`).
  - Thread-confined execution state via `ScopedValue<Controller>` (`Controller.CURRENT`, `PackageRegistry.CURRENT`) with **0 `ThreadLocal`s** and **0 `synchronized` blocks** across `:runtime` and `:compiler`.
- **Security-by-Design:** Immutable `XmlSecurityPolicy` (`DEFAULT` and `STRICT_SECURE`), full JAXP `FEATURE_SECURE_PROCESSING` and `ACCESS_EXTERNAL_*` enforcement, and timeout/redirect-hardened `SafeHttpLoader` protecting against XXE, entity expansion (Billion Laughs), and SSRF across all loaders.
- **Standard JAXP SPI & Direct Pipeline API:**
  - Drop-in `javax.xml.transform.TransformerFactory` (`DagnyTransformerFactory`) and `javax.xml.xpath.XPathFactory` (`DagnyXPathFactory`) SPI providers supporting `StreamSource`/`StreamResult`, `SAXSource`, `DOMSource`/`DOMResult`, and native zero-copy `NodeStore`/`Sequence` evaluation.
  - Direct low-latency `XmlTreeLoader` → `XsltLoader` → `BytecodeCompiler` → `XmlSerializer` API.
- **XDM 3.1 Collections, Formatting & Serializers:** Persistent 32-way HAMT `MapItem`, 32-way `PersistentSequenceVector` `ArrayItem`, iterative stack-safe tree traversals, JDK-native UCA collation & CLDR number/date-time formatting, and zero-allocation serializers (`xml`, `html`, `xhtml`, `text`, `json`, `adaptive`).
- **Performance & Quality Gates:**
  - 14 JMH benchmark suites (106 benchmarks) comparing against Saxon-HE 12.5 and JDK Xalan/DOM, demonstrating lower heap allocation across all 18 `jmhQuickCompare` scenarios.
  - Aggregated multi-module JaCoCo coverage gate (≥ 80% line / ≥ 60% branch), Checkstyle `14.5.0` (0 warnings), strict Javadoc gate (`-Xdoclint:all,-missing -Werror`), and 850 LOC file-size architecture gate.
- **Distribution & Packaging:** Reproducible JAR builds (`-jar`, `-sources.jar`, `-javadoc.jar`) with JPMS `Automatic-Module-Name` (`de.lyca.dagny.runtime`, `de.lyca.dagny.compiler`), Apache-2.0 `LICENSE`/`NOTICE` bundling, Maven publishing, and conditional in-memory PGP signing.

[Unreleased]: https://github.com/lyca/dagny/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/lyca/dagny/releases/tag/v0.1.0

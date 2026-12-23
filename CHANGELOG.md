<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Changelog

All notable changes to **Dagný** (`de.lyca.dagny`) will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

## [1.0.0] - 2026-12-23

First stable major release of **Dagný** (`de.lyca.dagny`), closing all remaining technical debt (`TD-02`) and adding full `namespace::` axis capability, complete JAXP `Source`/`Result` & `getAssociatedStylesheet(...)` support, and JDK-native `FULLY-NORMALIZED` Unicode normalization.

### Added

- **Configurable XPath `namespace::` Axis (`xsl:supports-namespace-axis`):**
  - Enabled `xsl:supports-namespace-axis` by default (`"yes"`) in `FunctionIntrospectionHelper` / `ProcessorCapabilities` and exposed `"supports-namespace-axis"` configuration via `DagnyTransformerFactory`, `TransformOptions`, and `Controller`.
  - Enforces spec-compliant `XPST0010` when `supports-namespace-axis` is explicitly disabled, verified across heap, off-heap FFM, and streaming execution (`NamespaceAxisSupportTest`).
- **Complete JAXP Adapters & `getAssociatedStylesheet(...)` (closes `TD-02`):**
  - Added `StAXSource` (`XMLStreamReader` & `XMLEventReader`) support across `XmlTreeLoader.loadNodeStore(XMLStreamReader, ...)`, `StaxSourceLoader`, `DagnyTransformerFactory`, `DagnyTransformer`, and `DagnyXPathInputResolver`.
  - Added 100% iterative, stack-safe `SaxResultWriter` (`SAXResult` with `ContentHandler` & `LexicalHandler`) and `StaxResultWriter` (`StAXResult` with `XMLStreamWriter` & `XMLEventWriter`), verified at ≥ 5,000 nesting levels without `StackOverflowError`.
  - Implemented `DagnyTransformerFactory.getAssociatedStylesheet(...)` via `AssociatedStylesheetResolver` per W3C *Associating Style Sheets with XML documents 1.0*, fully hardened with `XmlSecurityPolicy` and `URIResolver` support.
  - Updated `DagnyTransformerFactory.getFeature(...)` to return `true` for all 8 JAXP `Source`/`Result` features (`Stream`, `SAX`, `DOM`, `StAX`).
- **JDK-Native `FULLY-NORMALIZED` Unicode Support (Zero Extra Dependencies):**
  - Added `UnicodeNormalizer` with full W3C CharMod-Norm composing-character detection (including `Canonical_Combining_Class != 0` and canonical composition second-characters such as `U+09BE` and Hangul V/T-Jamo) without adding ICU4J.
  - Enabled `fn:normalize-unicode($arg, 'FULLY-NORMALIZED')` (F&O 3.1 §7.4.6) and XSLT 3.0 serialization `normalization-form="fully-normalized"` with `SERE0012` validation (`output-0193`, `fn-normalize-unicode` **43 / 43 = 100%** in QT3).

### Changed

- **Conformance & Quality Metrics:**
  - **W3C XSLT 3.0:** **10,915 / 10,915 (100.0%)** executable tests passing.
  - **QT3 XPath 3.1 & F&O:** **20,173 / 20,245 (99.6%; 99.8% excluding XQuery-only `fn:load-xquery-module`)** executable tests passing with `<additional_normalization_form>` dependency filtering in `W3cCatalogLoader`.
  - **Coverage & Architecture Gates:** **80.22% line / 61.08% branch** aggregated JaCoCo coverage across **801** Java files (0 LOC baseline violations, max `848` LOC), 0 `ThreadLocal`s, 0 `synchronized` blocks, and **0 open technical debts**.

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

[Unreleased]: https://github.com/lyca/dagny/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/lyca/dagny/compare/v0.1.0...v1.0.0
[0.1.0]: https://github.com/lyca/dagny/releases/tag/v0.1.0

<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 9. Architecture Decisions (ADRs)

This chapter documents the eleven foundational architecture decisions of Dagný in a structured ADR format (*Context – Decision – Consequences*).

---

## ADR-001: Java 25 Class-File API (JEP 484) & Hidden Classes instead of ASM / ByteBuddy

- **Status:** Accepted and implemented ([`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java)).
- **Context:** Dagný synthesizes executable JVM bytecode for every XSLT stylesheet (templates, mode dispatch switches, XPath expressions, patterns, AVTs). External bytecode libraries such as ASM or ByteBuddy must be updated with each new JDK release (here Java 25, class-file version 69), introduce transitive dependencies, and can interfere with classloader conflicts in host applications.
- **Decision:** Use the standardized **Java 25 Class-File API (`java.lang.classfile`, JEP 484)** for bytecode generation as well as **`MethodHandles.Lookup.defineHiddenClassWithClassData`** to instantiate `GeneratedStylesheet_<N>` as an unloadable **Nestmate Hidden Class** with an embedded [`StylesheetConstantPool`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) (`ConstantDescs.BSM_CLASS_DATA_AT`).
- **Consequences:**
  - **(+)** Zero external bytecode dependencies; guaranteed future-proofing with the JDK class-file format.
  - **(+)** Clean unloading of short-lived stylesheets by the garbage collector without `URLClassLoader` leaks or static constant maps.
  - **(-)** Strict binding to **Java 25 LTS** as the minimum runtime version; no support for older LTS versions (Java 17/21).

---

## ADR-002: Struct-of-Arrays (`FlatNodeStore`) instead of Object-Based DOM

- **Status:** Accepted and implemented ([`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java)).
- **Context:** Classic DOM representations (`org.w3c.dom.Node`) allocate a separate Java object per XML element, attribute, text node, and namespace with an object header (12–16 B), pointer fields, and individual `String` instances. On large XML documents, GC scans and cache misses dominate transformation time.
- **Decision:** Represent the entire XML document as a **Struct-of-Arrays (SoA)** indexed by sequential `int nodeId`s across parallel primitive arrays (`parent[]`, `prevSibling[]`, `firstAttribute[]`, `nodeKind[]`, `nameCode[]`, `subtreeEnd[]`, `textOffset[]`), a shared `char[] textBuffer` with zero-copy [`CharSequenceSlice`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/CharSequenceSlice.java), and lazily virtualized namespace nodes (`VIRTUAL_NS_BIT = 0x4000_0000`).
- **Consequences:**
  - **(+)** Only **25 bytes/node** topology footprint (`NodeStoreMemoryBenchmarkTest`), >85% heap savings for namespaces (`NamespaceHeapOverheadTest`), and $O(1)$ subtree skipping via `subtreeEnd[id] + 1`.
  - **(+)** High CPU cache locality during sequential axis scans (`AxisNavigator`).
  - **(-)** The tree is immutable after construction (`FlatNodeStoreBuilder`); temporary handling (`TransientNodeRegistry` / `CopyRuntime`) exists separately for intermediate result fragments.

---

## ADR-003: Two-Tier `NamePool` with Child Overlay to Avoid Lock Contention

- **Status:** Accepted and implemented ([`NamePool`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java)).
- **Context:** XSLT stylesheets and XML documents compare QNames millions of times in patterns, axis steps, and dispatch tables. `String.equals` on `(uri, localName)` is too expensive, while a single global synchronized `NamePool` leads to lock contention and unbounded memory growth under concurrent Virtual Thread transformations.
- **Decision:** Build a **Two-Tier `NamePool`**: Tier 1 (`< 1024`) assigns fixed compile-time constants for standard vocabularies (HTML5, XSLT, XSD, standard attributes); Tier 2 (`>= 1024`) stores dynamic QNames via `AtomicInteger` + `volatile QNameEntry[]` with a 32-bit `fingerprint` `(uriCode << 20) | (localNameCode & 0xFFFFF)`. In addition, `createChildPool()` creates document-/compilation-local **child overlays** that read known parent entries below `parent*Bound` lock-free and keep new names local.
- **Consequences:**
  - **(+)** Allocation-free QName/fingerprint comparisons as pure `int` operations in the steady state (`NamePoolAndNodeStoreBenchmarkTest`: 0 B allocation).
  - **(+)** No lock contention or heap leaks on short-lived XML documents with dynamic tag names.
  - **(-)** Hard bit limits per pool: max 4,095 namespace URIs (`12 bits`) and 1,048,575 local names (`20 bits`).

---

## ADR-004: ANTLR 4 as Parser Frontend for XPath 3.1 and XSLT Patterns

- **Status:** Accepted and implemented ([`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4), [`XPathParser`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java)).
- **Context:** XPath 3.1 has a complex, context-sensitive grammar (maps, arrays, inline functions, lookup `?`, arrow `=>`, simple map `!`, reserved function names vs. QNames). A hand-written recursive-descent parser is hard to maintain at 100% specification coverage.
- **Decision:** Use **ANTLR 4.13.2** with a unified lexer/parser grammar (`XPath31.g4`, 621 lines, `-visitor -no-listener`, including native rules for arrow `=>`, unary lookup `?`, and keyword disambiguation), complemented by pre-validation token/delimiter checks (`XPathSyntaxValidator`), producing a sealed `XPathNode` AST (29 records) with exact `XPST0003` positions.
- **Consequences:**
  - **(+)** High grammar transparency and rapid adaptability for XPath 3.1 / QT3 edge cases.
  - **(+)** Clean separation between parsing (`XPathParser`), 3-pass analysis (`XPathStaticAnalyzer`), and bytecode synthesis (`XPathBytecodeCompiler`).
  - **(-)** Runtime dependency on `org.antlr:antlr4-runtime:4.13.2` in `:compiler` and moderate parse overhead for purely dynamic `xsl:evaluate`.

---

## ADR-005: Woodstox StAX as High-Speed XML Parser

- **Status:** Accepted and implemented ([`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java), [`StreamingSourceRuntime`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java)).
- **Context:** The `com.sun.xml.internal` StAX parser bundled in the JDK is significantly slower than Woodstox, has limited StAX2 extensions, and provides less precise control over DTD metadata, entity limits, and name interning.
- **Decision:** Use **Woodstox (`woodstox-core:7.1.0` + `stax2-api:4.2.2`)** encapsulated behind [`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java) for both single-pass tree ingestion into `FlatNodeStore` / `MemorySegmentNodeStore` and the forward-only streaming pipeline (`StaxStreamCursor`).
- **Consequences:**
  - **(+)** ≥ 1.5x faster stylesheet/XML loading with ≥ 50% less heap allocation compared to classic DOM ingestion (`CompilerLoadingPerformanceTest`).
  - **(+)** Policy-driven DoS/Billion-Laughs protection via [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`DEFAULT`: `10_000` entities / depth `64`; `STRICT_SECURE`: `1_000` / `16`) and precise DTD tracking (`DtdMetadata.createDtdResolver(policy)`).
  - **(-)** Only external runtime dependency in module `:runtime`.

---

## ADR-006: JDK 25 Native Unicode Normalization, UCA Collation & Localization (Omitting ICU4J)

- **Status:** Accepted and implemented (`de.lyca.dagny.runtime.collation.*`, `de.lyca.dagny.runtime.fn.*`, `de.lyca.dagny.runtime.format.*`).
- **Context:** XSLT 3.0 and F&O 3.1 require Unicode normalization (`NFC`/`NFD`/`NFKC`/`NFKD` as well as optional `FULLY-NORMALIZED` in `fn:normalize-unicode` and during serialization including `SERE0012`), the Unicode Collation Algorithm (`http://www.w3.org/2013/collation/UCA`), and locale-aware date, number, and `xsl:number` formatting. However, adding **ICU4J** would pull in a ~14 MB third-party JAR as a runtime dependency.
- **Decision:** Deliberately omit ICU4J in favor of a **purely JDK 25-based implementation**:
  - `java.text.Normalizer` combined with [`UnicodeNormalizer`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/UnicodeNormalizer.java) (an immutable static composing-character `BitSet` table across `0x0000..0x10FFFF` covering all `ccc != 0` code points, starter composition-second characters such as `U+09BE`, and Hangul V/T-Jamo) for all Unicode normalization forms including `FULLY-NORMALIZED` in `fn:normalize-unicode` (`UriCollectionAndMiscFunctions`) and serialization (`XmlTextEscaper`, `XmlSerializer`),
  - `java.text.RuleBasedCollator`, `CollationElementIterator`, and `java.util.Locale` (JDK CLDR) as the foundation for [`UcaCollation`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollation.java) and [`UcaCollationKeyBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java),
  - Custom specialized formatters for W3C specification rules (`DateTimePictureFormatter`, `IntegerFormatter`, `XsltDecimalFormatter`, `NumberFormatter`).
- **Consequences:**
  - **(+)** Lean `:runtime` artifact without a heavyweight ICU4J dependency.
  - **(+)** Full coverage of all W3C XSLT 3.0 tests (including `SERE0012` under `normalization-form="fully-normalized"`), all QT3 `fn-normalize-unicode` tests (**43 / 43 = 100%**), and all `misc-UCACollation` tests (**72 / 72 = 100%**).
  - **(-)** Future JDK/Unicode major upgrades require refreshing the static composing-character range table in `UnicodeNormalizer` (automatically guarded by the exhaustive JDK `Normalizer` verification in [`UnicodeNormalizerTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/fn/UnicodeNormalizerTest.java)).

---

## ADR-007: Stateless `CompiledStylesheet` Instances & `ScopedValue<Controller>` for Loom Scalability

- **Status:** Accepted and implemented ([`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java), [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java)).
- **Context:** Earlier development stages (documented in `arc-reviews`) used global static caches and `ThreadLocal`s, causing memory leaks (preventing Hidden Class unloading), cross-thread contamination, and incompatibility with thousands of short-lived Virtual Threads (Project Loom).
- **Decision:** Strictly extract all mutable state out of [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java) and [`Executable`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java), completely eliminate all `ThreadLocal`s and all `synchronized` blocks in production code (**0 `ThreadLocal`s** and **0 `synchronized`**, enforced by [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)), and replace global `PackageRegistry` singletons with factory-local immutable snapshots. Per transformation, a dedicated `Controller` is bound via **`ScopedValue.where(Controller.CURRENT, controller)`** (and `PackageRegistry.CURRENT`); static caches are strictly bounded (`WoodstoxFactoryCache` ≤ 64, `XPathRegexCache` ≤ 512, `CollationRegistry` ≤ 1024).
- **Consequences:**
  - **(+)** Unrestricted, lock-free reusability of `DagnyTemplates` and `CompiledStylesheet` across thousands of concurrent Virtual Threads.
  - **(+)** Guaranteed automatic scope cleanup at the end of `transform(...)` — no lingering thread state.
  - **(-)** Code outside a `Controller.CURRENT` scope must explicitly bind via `Controller.run(...)` or `CompiledStylesheet.transform(...)`.

---

## ADR-008: Focus on XSLT 3.0 Basic / Streaming / HOF Conformance (Non-Schema-Aware Processor)

- **Status:** Accepted and implemented ([`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java), [`StaticChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StaticChecker.java)).
- **Context:** The W3C XSLT 3.0 specification distinguishes between a *Basic XSLT 3.0 Processor* (plus optional feature sets such as Streaming, Higher-Order Functions, Dynamic Evaluation) and a *Schema-Aware XSLT 3.0 Processor* (full PSVI tree model, `xsl:import-schema`, runtime XSD 1.1 validation). A complete XSD 1.1 engine would multiply the complexity of the type system, `FlatNodeStore`, and bytecode synthesis.
- **Decision:** Explicitly position Dagný as a **Non-Schema-Aware XSLT 3.0 Processor** with full support for the feature groups **Streaming**, **Higher-Order Functions**, **Dynamic Evaluation (`xsl:evaluate`)**, and **Backwards Compatibility**. Schema-aware directives (`xsl:import-schema`, `validation`, `type` attributes) are rejected per specification with **`XTSE1650` / `XTSE1660`**.
- **Consequences:**
  - **(+)** Lean SoA data model (`FlatNodeStore` needs no per-node XSD type annotations) and achieving **100.0% conformance** across the entire non-schema-aware portion of the W3C XSLT 3.0 suite (10,915 / 10,915 tests).
  - **(-)** Stylesheets requiring XSD schema validation or user-defined XSD types (`schema-element(...)`, `schema-attribute(...)`) fall outside the system scope.

---

## ADR-009: Automatic Off-Heap Tier via Java 25 FFM (`MemorySegmentNodeStore`)

- **Status:** Accepted and implemented ([`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java), [`AdaptiveNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java), [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java)).
- **Context:** Even with only 25 B/node topology overhead, very large non-streamable XML documents (e.g., 10–500 MB) allocate large, long-lived `int[]` and `char[]` arrays in the JVM heap, leading to humongous allocations and elevated GC pressure under concurrent workloads.
- **Decision:** Introduce a second off-heap storage tier fully compatible with the `NodeStore` interface, built on the finalized **Java 25 Foreign Function & Memory API (`java.lang.foreign.MemorySegment` / `Arena`)**. `AdaptiveNodeStoreBuilder` starts on heap (`FlatNodeStoreBuilder`) and transparently switches to `MemorySegmentNodeStoreBuilder` once `dagny.nodestore.offheap.thresholdBytes` (default `10 MB`) is exceeded. The `Arena` lifecycle is deterministically closed at the end of every transformation via `TransformResourceTracker` (plus a `Cleaner` fallback for shared stores).
- **Consequences:**
  - **(+)** Large non-streamable documents no longer burden the JVM heap with massive array allocations; zero-copy text access via `OffHeapCharSequenceSlice`.
  - **(+)** Small documents (< 10 MB) retain the minimal startup overhead of heap arrays.
  - **(-)** Increased lifecycle responsibility when using the direct API outside `Controller` (explicit `close()` on `MemorySegmentNodeStore` or automatic `Cleaner` fallback).

---

## ADR-010: End-to-End Security-by-Design Hardening (`XmlSecurityPolicy` & `SafeHttpLoader`)

- **Status:** Accepted and implemented ([`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java), [`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java), [`SafeHttpLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java)).
- **Context:** XML and XSLT engines are classic attack vectors for XXE, SSRF, unbounded redirect chains, and Billion Laughs DoS — especially through secondary loading paths (`xsl:import`/`include`, `fn:doc`, `fn:unparsed-text`, `fn:json-doc`, `xsl:source-document`, `fn:transform`, `xsl:output` parameters).
- **Decision:** Consolidate all security rules into an immutable record `XmlSecurityPolicy` (`DEFAULT` and `STRICT_SECURE`), propagate them end-to-end from `DagnyTransformerFactory` (`FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_DTD`, `ACCESS_EXTERNAL_STYLESHEET`, `access-external-resources`) into all runtime and compiler loaders, and replace all raw `URL.openStream()` calls with `SafeHttpLoader` (timeouts, max 5 redirects, per-hop protocol validation).
- **Consequences:**
  - **(+)** Consistent protection against XXE, SSRF, and entity expansion across all 9 loading interfaces (`JaxpSecurityHardeningTest`, `XmlSecurityPolicyTest`).
  - **(+)** Lock-free factory management via `AtomicReference<SecurityState>` and `WoodstoxFactoryCache`.
  - **(-)** When `FEATURE_SECURE_PROCESSING = true` is explicitly enabled, intentional external HTTP/file accesses must be explicitly permitted via `ACCESS_EXTERNAL_*` attributes.

---

## ADR-011: Unified Sealed `XPathException`, Persistent XDM Tries & Iterative Traversals

- **Status:** Accepted and implemented ([`XPathException`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java), [`PersistentSequenceVector`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/PersistentSequenceVector.java), [`UcaSubstringMatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaSubstringMatcher.java), [`DomResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java)).
- **Context:** Historical parallel exception classes (`XsltException`/`XdmException`), $O(N)$ copies in `ArrayItem`, quadratic UCA substring matching, and recursive tree traversals posed maintainability, performance, and `StackOverflowError` risks on large or deeply nested inputs.
- **Decision:** Consolidate the error hierarchy into a single sealed `XPathException` (`StaticError`, `DynamicError`, `TypeError`), introduce persistent 32-way tries for `ArrayItem` (`PersistentSequenceVector`) and `MapItem` (`MapHamtNode`), KMP-based $O(N+M)$ UCA matching, unified `XdmKeyIndex`/`IntObjectHashMap`, and convert all tree traversals (Deep-Equal, Accumulator, Copy/Snapshot, Key/ID index, JSON↔XML, `DomResultWriter`, and in Phase 99 also [`DagnyDomBridge`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java)) to iterative algorithms.
- **Consequences:**
  - **(+)** Exhaustive Java 25 pattern matching on error and XDM types; zero `StackOverflowError` at 6,000–10,000+ tree levels (including `DOMSource`/`DOMResult`); linear or $O(\log_{32} N)$ scaling on large arrays, groups, keys, and UCA strings.
  - **(+)** With Phase 99 completed, the last former tree recursion in `DagnyDomBridge` (`TD-01`) has also been completely eliminated.

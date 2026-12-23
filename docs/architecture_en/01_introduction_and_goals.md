<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 1. Introduction and Goals

## 1.1 Requirements Overview

**Dagný** (`de.lyca.dagny`) is a highly conformant **XSLT 3.0 and XPath 3.1 compiler and runtime engine** built on **Java 25 LTS**. The system's goal is to execute modern XML, HTML, text, and JSON transformations on the JVM without the classic bottlenecks of object-based DOM trees or purely interpretive evaluation.

In contrast to the legacy Xalan engine bundled with the JDK (XSLT 1.0 only) and interpretive processors, Dagný combines:
1. a complete **XSLT 3.0 / XPath 3.1 frontend** (packages, streaming, higher-order functions, maps/arrays, JSON, `xsl:try`/`xsl:catch`, `xsl:iterate`, `xsl:merge`, accumulators),
2. **direct JVM bytecode synthesis** via the Java 25 Class-File API (JEP 484) into unloadable **Hidden Classes**,
3. a **Struct-of-Arrays (SoA) tree model** (`FlatNodeStore` on heap plus an automatic off-heap tier [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) via Java 25 FFM) with primitive arrays and bit-packed QName references (`NamePool`),
4. **standard JAXP compatibility** (`javax.xml.transform.TransformerFactory` & `javax.xml.xpath.XPathFactory` including `FEATURE_SECURE_PROCESSING` and `DOMSource`/`DOMResult`) alongside a low-latency Direct Pipeline API.

---

## 1.2 Feature Scope (W3C XSLT 3.0 & XPath 3.1)

Dagný implements the feature set of an **XSLT 3.0 Basic Processor** including the optional feature groups **Streaming**, **Higher-Order Functions**, **Dynamic Evaluation**, **Backwards Compatibility**, and **Namespace Axis** (`xsl:supports-namespace-axis` default `"yes"`, configurable via `DagnyTransformerFactory` attributes, `TransformOptions`, and `FunctionIntrospectionHelper.CURRENT_CAPABILITIES`):

| Domain | Covered Language Constructs & APIs | Key Implementation |
| :--- | :--- | :--- |
| **Modular Stylesheets & Packages** | `xsl:import`, `xsl:include`, `xsl:package`, `xsl:use-package` (SemVer ranges), `xsl:accept`, `xsl:override`, `xsl:expose`, shadow attributes (`_attr`), `use-when`, static parameters | [`PrecedenceResolver`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PrecedenceResolver.java), [`PackageLinker`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java), [`ModuleReader`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleReader.java) |
| **Streaming (`streamable="yes"`)** | Static posture/sweep analysis (`XTSE3430`), `xsl:mode streamable="yes"`, `xsl:source-document streamable="yes"`, `xsl:fork`, `xsl:merge`, `xsl:accumulator`, `fn:stream-available`, `fn:snapshot`, `fn:copy-of` | [`StreamabilityChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java), [`StaxStreamCursor`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java), [`StreamingTemplateDispatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingTemplateDispatcher.java) |
| **XPath 3.1 & Higher-Order Functions** | Inline functions (`function(...) { ... }`), named function refs (`fn#arity`), partial application (`?`), arrow operator (`=>`), simple map (`!`), FLWOR (`for`, `let`, `some`, `every`), all 13 XPath axes including configurable `namespace::` axis (`xsl:supports-namespace-axis="yes"`, `XPST0010` when disabled) | [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4), [`XPathHofBytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathHofBytecodeCompiler.java) |
| **Maps, Arrays & JSON** | `map{...}`, `array{...}`, `map:*` / `array:*` F&O functions, lookup (`?key`), `fn:parse-json`, `fn:json-doc`, `fn:json-to-xml`, `fn:xml-to-json`, `xsl:map`, `xsl:map-entry` | [`MapItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java) (32-way HAMT), [`ArrayItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java) (`PersistentSequenceVector`), [`JsonParser`](../../runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java) (iterative) |
| **Control Flow & Error Handling** | `xsl:try`/`xsl:catch` (`rollback-output`, `$err:code`/`description`/`value`), `xsl:iterate`/`xsl:next-iteration`/`xsl:break`/`xsl:on-completion`, `xsl:for-each-group`, `xsl:analyze-string`, `xsl:assert`, `xsl:on-empty`/`on-non-empty` | [`TryScopeManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java), [`FlowInstructionCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java) |
| **Dynamic Evaluation & Transformation** | `xsl:evaluate` (with dynamic context/variable binding), `fn:transform`, `fn:load-xquery-module` (rejected/F&O-compliant where unsupported), dynamic `xsl:result-document` pipelines | [`AuxBodyBytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/AuxBodyBytecodeCompiler.java), [`ResultDocumentHandler`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/ResultDocumentHandler.java) |
| **Serialization & Formatting** | Output methods `xml`, `html`, `xhtml`, `text`, `json`, `adaptive`, `xsl:character-map`, `fn:serialize`, `fn:format-number`, `fn:format-dateTime`, `fn:format-integer`, `xsl:number`, UCA collation | [`XmlSerializer`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java), [`CollationRegistry`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java) |

---

## 1.3 Quality Goals (Top 5)

Dagný's architectural decisions derive directly from five prioritized quality goals:

| Priority | Quality Goal | Description & Architecture Lever | Measurable Evidence |
| :-: | :--- | :--- | :--- |
| **1** | **W3C Specification Conformance** | Exact implementation of XSLT 3.0, XPath 3.1, and XPath/XQuery Functions & Operators 3.1 semantics including static/dynamic error codes (`XTSE*`, `XTDE*`, `XPST*`, `XPTY*`, `FO*`). | **100.0%** W3C XSLT 3.0 (**10,915 / 10,915**); **99.6%** QT3 XPath 3.1 (**20,173 / 20,247**); automated regression gate via `ExpectedPassManager`. |
| **2** | **Memory Efficiency & Zero-Allocation** | Minimizing JVM heap pressure and avoiding GC pauses via primitive SoA arrays (`FlatNodeStore`), off-heap FFM storage for large documents (`MemorySegmentNodeStore`), zero-copy slices (`CharSequenceSlice` / `OffHeapCharSequenceSlice`), zero-alloc serializers (`CharMapTable` + span bulk-writes), and iterative, stack-safe tree traversals. | **25 B/node** topology footprint (`NodeStoreMemoryBenchmarkTest`); **0 B** allocation in steady-state dispatch & NamePool lookup (`TemplateDispatchBenchmarkTest`, `NamePoolAndNodeStoreBenchmarkTest`); **>100 MB** XML streaming within **`-Xmx64m`**; off-heap switchover starting at 10 MB. |
| **3** | **Throughput via Native Bytecode Synthesis** | Eliminating interpretive overhead via JEP 484 bytecode generation for templates, dispatch switches, patterns, AVTs, XPath expressions, compile-time `SequenceType` pre-binding, and slot variables including primitive unboxing as well as $O(N+M)$ KMP UCA matching. | **>= 1.5x** loader speedup & **>= 50%** less heap vs. DOM (`CompilerLoadingPerformanceTest`); $O(1)$ template dispatch independent of rule count; `StrictBytecodeAuditTest` (`strictBytecodeOnly()`); 14 JMH benchmark classes (106 methods) vs. JDK Xalan and Saxon-HE 12.5. |
| **4** | **Thread Safety & Project Loom Compatibility** | Unrestricted reusability of compiled stylesheets across arbitrary platform and Virtual Threads without monitor pinning, lock contention, or `ThreadLocal` leaks. | **0 `ThreadLocal`s** and **0 `synchronized`** in production code (enforced by `ArchitectureMetricsTest`); immutable `CompiledStylesheet`/`Executable`; isolated `PackageRegistry` snapshots; `ScopedValue<Controller>` & bounded lock-free caches. |
| **5** | **Standard Interoperability & Security-by-Design** | Seamless integration into existing Java XML stacks via JAXP SPI (XSLT & XPath) with hardened XXE/SSRF/Billion-Laughs protection as well as a low-allocation Direct Pipeline API. | `META-INF/services/javax.xml.transform.TransformerFactory` & `javax.xml.xpath.XPathFactory`; `StreamSource`/`StreamResult`/`SAXSource`/`DOMSource`/`DOMResult`; `XmlSecurityPolicy`, `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, `SafeHttpLoader` (`JaxpSecurityHardeningTest`). |

---

## 1.4 Stakeholders

| Role / Group | Expectations & Architectural Concerns | Relevant Artifacts / Sections |
| :--- | :--- | :--- |
| **JVM Application Developers (Integrators)** | Standard-compliant JAXP drop-in replacement for Xalan (`TransformerFactory`), predictable error codes, safe concurrency with Virtual Threads. | [Chapter 3](03_system_scope_and_context.md), [Chapter 7](07_deployment_view.md) |
| **High-Throughput / Pipeline Operators** | Low memory consumption for large XML documents (`streamable="yes"`), minimal latency for repeated transformations of the same stylesheet. | [Chapter 4](04_solution_strategy.md), [Chapter 6](06_runtime_view.md), [Chapter 10](10_quality_requirements.md) |
| **Compiler & Engine Maintainers** | Clean separation between compile time (`:compiler`) and runtime (`:runtime`), clear building block boundaries without legacy ballast, testable bytecode generation. | [Chapter 5](05_building_block_view.md), [Chapter 8](08_crosscutting_concepts.md), [Chapter 9](09_architecture_decisions.md) |
| **QA & Conformance Leads** | Traceable conformance metrics against W3C/QT3, protected baselines against regressions, objective performance thresholds. | [Chapter 2](02_architecture_constraints.md), [Chapter 10](10_quality_requirements.md), [Chapter 11](11_risks_and_technical_debt.md) |

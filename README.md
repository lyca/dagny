<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Dagný

> **Dagný** (`de.lyca.dagny`) is a high-performance, spec-compliant **XSLT 3.0 and XPath 3.1** compiler and runtime engine built for **Java 25 LTS**.
> It synthesizes native JVM bytecode directly via the **Java 25 Class-File API (JEP 484)** into unloadable Hidden Classes and executes transformations over a zero-allocation, primitive Struct-of-Arrays (**SoA**) tree model (`FlatNodeStore` on heap with an automatic Java 25 FFM off-heap tier `MemorySegmentNodeStore`).

- **100.0%** executable **W3C XSLT 3.0** conformance (`10,915 / 10,915` tests)
- **99.6%** executable **W3C QT3 XPath 3.1 & F&O** conformance (`20,173 / 20,245` tests; **99.8%** excluding XQuery-only `fn:load-xquery-module`)
- **0 `ThreadLocal`s & 0 `synchronized` blocks** in `:runtime` and `:compiler` — thread-confined via `ScopedValue<Controller>` (Project Loom ready) and **0 LOC baseline violations** across all **801** Java files (≤ 850 LOC, max `848` LOC)
- **80.2% line / 61.1% branch** aggregated multi-module JaCoCo unit-test coverage (`jacocoAggregatedVerification` ratchet ≥ 80% / ≥ 60%) & strict **`javadoc` gate** (`-Xdoclint:all,-missing -Werror`) with JPMS `Automatic-Module-Name` metadata
- **25 B/node** SoA tree topology footprint with $O(1)$ subtree skipping, automatic **Off-Heap FFM** tiering (≥ 10 MB), and zero-allocation steady-state hot paths
- **Security-by-Design** — consistent XXE, SSRF, and entity-expansion hardening (`XmlSecurityPolicy`, `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, `SafeHttpLoader`) across all resource loaders

---

## Key Features & XSLT 3.0 / XPath 3.1 Capabilities

### Architecture Highlights

- **⚡ Zero-Allocation SoA Tree Topology (`FlatNodeStore`) & Off-Heap FFM Tier (`MemorySegmentNodeStore`)**
  Contiguous primitive arrays (`int[]`, `byte[]`) store node topology, inline attributes, `NamePool` codes, and text offsets (`CharSequenceSlice`) with a ~25 B/node topology footprint and $O(1)$ subtree skipping via `subtreeEnd` backpatching. For large non-streamable documents (default ≥ `10 MB`, configurable via `dagny.nodestore.offheap.thresholdBytes`), [`AdaptiveNodeStoreBuilder`](runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java) transparently switches to off-heap Java 25 FFM `MemorySegment`s ([`MemorySegmentNodeStore`](runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java)) with deterministic `Arena` cleanup via `TransformResourceTracker`. Single-pass ingestion via cached Woodstox StAX2 (`7.1.0`, `WoodstoxFactoryCache`) applies `xsl:strip-space` during tree construction.
- **🏷️ Two-Tier `NamePool` & Persistent Zero-Allocation Structures**
  Tier 1 pre-allocates system codes (`< 1024`) for HTML5, XML, XSD, and XSLT names; Tier 2 packs dynamic QNames into 32-bit fingerprints and 64-bit keys with lock-free child-overlays (`NamePool.createChildPool()`). XDM collections and runtime internals use persistent 32-way tries (`MapItem` 32-way HAMT, `ArrayItem` 32-way `PersistentSequenceVector`), primitive `IntObjectHashMap`/`XdmKeyIndex`, $O(N+M)$ KMP UCA substring matching, zero-allocation serializers (`CharMapTable` + span bulk-writes), and iterative stack-safe tree traversals.
- **🚀 Java 25 Class-File API Bytecode Synthesis (JEP 484)**
  [`BytecodeCompiler`](compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) compiles template dispatch (`NodeKind` + 32-bit fingerprint switches), XPath 3.1 expressions (with primitive `long`/`double`/`int` unboxing), patterns, AVTs, and slot-based local variables directly into JVM Hidden Classes (`defineHiddenClassWithClassData`) with automatic method-splitting (`ChunkManager`), strict bytecode-only verification guards (`TransformOptions.strictBytecodeOnly()`), and `ServiceLoader`-based `CompilerServices` decoupling between `:runtime` and `:compiler`.
- **🌊 True StAX Streaming Pipeline (`streamable="yes"`)**
  Static W3C posture and sweep analysis (`StreamabilityChecker`, `XTSE3430`) paired with a forward-only StAX cursor pipeline (`StaxStreamCursor`, `StreamingTemplateDispatcher`) transforms `> 100 MB` XML documents within `-Xmx64m`.
- **🧵 Thread-Safe & Project-Loom-Ready**
  Compiled stylesheets (`CompiledStylesheet`, `Executable`, `DagnyTemplates`) and compiled XPath expressions (`DagnyXPathExpression`) are strictly immutable. Execution state is isolated per invocation via `ScopedValue` (`Controller.CURRENT`, `PackageRegistry.CURRENT`) with factory-local `PackageRegistry` snapshots, bounded static caches (`WoodstoxFactoryCache`, `XPathRegexCache`, `CollationRegistry`), and **zero `ThreadLocal`s / zero `synchronized` blocks** across `:runtime` and `:compiler` (enforced by [`ArchitectureMetricsTest`](compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)).
- **🛡️ Security-by-Design (`XmlSecurityPolicy` & `SafeHttpLoader`)**
  Unified immutable [`XmlSecurityPolicy`](runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`DEFAULT` and `STRICT_SECURE` entity-expansion limits, strict external DTD/XXE blocking, `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_DTD`, `ACCESS_EXTERNAL_STYLESHEET`, `access-external-resources`) paired with timeout-hardened [`SafeHttpLoader`](runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java) (connect/read timeouts, max 5 redirects, per-hop protocol validation) across all XML, stylesheet, `fn:doc`, `fn:unparsed-text`, `fn:json-doc`, and streaming loaders.
- **🔌 Standard JAXP Drop-In (`TransformerFactory` & `XPathFactory`) & Direct Low-Latency API**
  Implements `javax.xml.transform.TransformerFactory` and `javax.xml.xpath.XPathFactory` (Java SPI `META-INF/services/javax.xml.transform.TransformerFactory` & `META-INF/services/javax.xml.xpath.XPathFactory`), supporting all 8 JAXP `Source`/`Result` adapters (`StreamSource`/`StreamResult` with `OutputProperties` encoding, `SAXSource`/`SAXResult`, `DOMSource`/`DOMResult`, `StAXSource`/`StAXResult`), `getAssociatedStylesheet(...)`, `FEATURE_SECURE_PROCESSING`, and native zero-copy `NodeStore`/`Sequence` evaluation alongside the direct `XmlTreeLoader` → `XsltLoader` → `BytecodeCompiler` → `XmlSerializer` pipeline.

### XSLT 3.0 & XPath 3.1 Feature Matrix

Dagný implements the **XSLT 3.0 Basic Processor** specification including optional **Streaming**, **Higher-Order Functions**, **Dynamic Evaluation**, **Backwards Compatibility**, and **Namespace Axis** (`xsl:supports-namespace-axis`, default `"yes"`, configurable via `DagnyTransformerFactory` attribute `"supports-namespace-axis"` / `TransformOptions`) profiles:

| Domain | Supported Language Constructs, Functions & APIs |
| :--- | :--- |
| **Modularity & Packages** | `xsl:package`, `xsl:use-package` (SemVer ranges), `xsl:override`, `xsl:accept`, `xsl:expose`, visibilities (`public`, `private`, `final`, `abstract`), `xsl:import`, `xsl:include`, static parameters, `use-when`, shadow attributes (`_attr="{...}"`) |
| **W3C Streaming** | `xsl:mode streamable="yes"`, `xsl:source-document streamable="yes"`, static posture & sweep analysis (`XTSE3430`), `xsl:fork`, `xsl:merge`, `xsl:accumulator` (`fn:accumulator-before`, `fn:accumulator-after`), `fn:stream-available`, `fn:snapshot`, `fn:copy-of` |
| **Control Flow & Error Handling** | `xsl:iterate` (`xsl:next-iteration`, `xsl:break`, `xsl:on-completion`), `xsl:for-each-group`, `xsl:analyze-string`, `xsl:try` / `xsl:catch` (`rollback-output`, `$err:code`, `$err:description`, `$err:value`), `xsl:assert`, `xsl:on-empty` / `xsl:on-non-empty` |
| **Dynamic Eval & Output** | `xsl:evaluate`, `fn:transform`, `xsl:result-document` (multi-output pipelines), Text Value Templates (`expand-text="yes"`), Attribute Value Templates (`{...}`) |
| **XPath 3.1 & XDM 3.1** | First-class Maps (`map{...}`, `map:*`), Arrays (`[...]` / `array{...}`, `array:*`), lookup operator (`?key`), Higher-Order Functions (inline `function(...) { ... }`, named function refs `fn#arity`, partial application `?`, dynamic calls, `fn:for-each`, `fn:filter`, `fn:fold-left`, `fn:fold-right`, `fn:sort`), arrow operator (`=>`), string constructors (`` ``[...]`` ``), simple map (`!`), FLWOR (`for`, `let`, `some`, `every`), all 13 XPath axes (including configurable `namespace::` axis with `xsl:supports-namespace-axis="yes"` default and `XPST0010` when disabled) |
| **JSON, Math & Formatting** | `fn:parse-json`, `fn:json-doc`, `fn:json-to-xml`, `fn:xml-to-json`, `xsl:map` / `xsl:map-entry`, `math:*` functions, output methods `xml`, `html`, `xhtml`, `text`, `json`, `adaptive`, `xsl:character-map`, `fn:serialize`, JDK-native Unicode normalization (`NFC`/`NFD`/`NFKC`/`NFKD`/`FULLY-NORMALIZED` incl. `SERE0012`), UCA collation & CLDR formatting (`fn:format-number`, `fn:format-dateTime`, `fn:format-integer`, `xsl:number`) |

---

## W3C Conformance Status

Conformance is continuously verified via [`W3cConformanceTest`](test-harness/src/test/java/de/lyca/dagny/harness/w3c/W3cConformanceTest.java) against the pinned `w3c/xslt30-test` catalog (commit `fddf1cf920087e791f13315d68dfbe874d97dc56`, including converted QT3 tests in `qt3-xslt.zip`):

| Suite | Gradle Task | Executable Result | Catalog Scope | Regression Baseline |
| :--- | :--- | :---: | :--- | :--- |
| **W3C XSLT 3.0** | `:test-harness:w3cTest` | **10,915 / 10,915 (100.0%)** | 233 test sets (~10,922 catalog entries incl. skipped spec-dependency/placeholder cases) | [`expected-pass.txt`](test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 & F&O** | `:test-harness:qt3Test` | **20,173 / 20,245 (99.6%)** | 419 test sets (20,321 catalog entries incl. 76 skipped dependency/placeholder cases; `unicode-90` excluded by default) | [`expected-pass-qt3.txt`](test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Unit, Arch, Coverage & Doc Gates** | `:runtime:test`, `:compiler:test`, `:test-harness:test`, `checkstyleMain`, `verifyFileSizeLimits`, `jacocoAggregatedVerification`, `:runtime:javadoc`, `:compiler:javadoc` | **100% passing** | Unit tests (**80.22%** line / **61.08%** branch aggregated), `ArchitectureMetricsTest` (0 `ThreadLocal`, 0 `synchronized`), `JaxpSecurityHardeningTest`, Checkstyle `14.5.0` (0 warnings), `javadoc` (`-Xdoclint:all,-missing -Werror`), 850 LOC limit (0 violations across 801 files), `StreamingLargeFileMemoryIntegrationTest` (`-Xmx64m`), SoA/NamePool/dispatch allocation & throughput gates | Enforced in `check` |

Every passing test case is locked in `expected-pass.txt` / `expected-pass-qt3.txt` via [`ExpectedPassManager`](test-harness/src/main/java/de/lyca/dagny/harness/w3c/ExpectedPassManager.java). Any regression triggers an immediate build failure (`REGRESSIONS DETECTED`).

---

## Architecture Overview & arc42 Documentation

```mermaid
flowchart TD
    XML["XML Input / Stream"] -->|"Woodstox StAX2 &<br/>XmlSecurityPolicy"| Loader["XmlTreeLoader"]
    Pool["NamePool<br/>(Two-Tier & Child-Overlay)"] --> Loader
    Pool --> XsltLoader
    Loader -->|"Zero-Copy Heap /<br/>Off-Heap FFM (≥ 10 MB)"| Store["NodeStore<br/>(FlatNodeStore / MemorySegmentNodeStore)"]
    XML -->|Forward-Only StAX| StreamCursor["StaxStreamCursor"]

    XSLT["XSLT 3.0 Stylesheet / Packages"] -->|"use-when, Shadow Attrs,<br/>PackageLinker"| XsltLoader["XsltLoader"]
    XsltLoader -->|"ANTLR 4 XPath31Parser"| Model["Stylesheet AST & Static Analyzer"]
    Model -->|Posture & Sweep Analysis| StreamCheck["StreamabilityChecker"]
    StreamCheck --> Compiler["BytecodeCompiler<br/>(Java 25 JEP 484)"]

    subgraph JVM["JVM Hidden Class (ClassData)"]
        Compiler -->|defineHiddenClassWithClassData| Bytecode["CompiledStylesheet<br/>(GeneratedStylesheet_N)"]
    end

    Store --> ExecCtx["Execution Context<br/>(Controller / DynamicContext via ScopedValue)"]
    StreamCursor --> ExecCtx
    Bytecode --> ExecCtx

    ExecCtx -->|Streaming Output| Serializer["Multi-Output Serializer<br/>(XmlSerializer & ResultDocumentHandler)"]
    Serializer --> Out["XML / HTML / XHTML / Text / JSON / Adaptive"]
```

### Detailed Architecture Documentation (arc42)

A comprehensive **arc42 architecture documentation** is available at **[`docs/architecture_en/README.md`](docs/architecture_en/README.md)**:

> **Note (German Edition):** A German version of the arc42 documentation is available separately at **[`docs/architecture/README.md`](docs/architecture/README.md)** (*Deutsche Fassung*).

| # | Chapter | Focus Areas |
| :-: | :--- | :--- |
| **1** | [Introduction and Goals](docs/architecture_en/01_introduction_and_goals.md) | Problem statement, XSLT 3.0 / XPath 3.1 scope, top-5 quality goals, stakeholders |
| **2** | [Architecture Constraints](docs/architecture_en/02_architecture_constraints.md) | Java 25 LTS, JEP 484, Gradle multi-project build, regression gating |
| **3** | [System Scope and Context](docs/architecture_en/03_system_scope_and_context.md) | Business & technical context, JAXP SPI (`TransformerFactory` & `XPathFactory`), Direct Pipeline API, Woodstox, ANTLR 4 |
| **4** | [Solution Strategy](docs/architecture_en/04_solution_strategy.md) | SoA tree model, Two-Tier `NamePool`, bytecode synthesis & method-splitting, streaming, `ScopedValue` |
| **5** | [Building Block View](docs/architecture_en/05_building_block_view.md) | Level 1 modules & Level 2/3 packages across `:runtime`, `:compiler`, and `:test-harness` |
| **6** | [Runtime View](docs/architecture_en/06_runtime_view.md) | Stylesheet compilation, zero-copy ingestion, template dispatch, StAX streaming |
| **7** | [Deployment View](docs/architecture_en/07_deployment_view.md) | JAR artifacts, 3 SPI registrations (XSLT/XPath/`CompilerServices`), JDK 25 / Off-Heap runtime, Loom model |
| **8** | [Crosscutting Concepts](docs/architecture_en/08_crosscutting_concepts.md) | SoA & Off-Heap FFM, `NamePool`, XDM 3.1 tries, `sealed XPathException`, streamability, `XmlSecurityPolicy`, zero-alloc |
| **9** | [Architecture Decisions](docs/architecture_en/09_architecture_decisions.md) | ADR-001 to ADR-011 (JEP 484, SoA, NamePool, ANTLR 4, Woodstox, JDK-native UCA, Loom, Basic Scope, FFM Off-Heap, Security, Iterative/Tries) |
| **10** | [Quality Requirements](docs/architecture_en/10_quality_requirements.md) | Quality tree, W3C/QT3 conformance scenarios, JaCoCo/Javadoc/architecture/security gates & 14 JMH suites (106 benchmarks) |
| **11** | [Risks and Technical Debt](docs/architecture_en/11_risks_and_technical_debt.md) | JVM 64 KB method limit, 0 open technical debts (TD-01 & TD-02 closed), system boundaries & completed phases 36–104 |
| **12** | [Glossary](docs/architecture_en/12_glossary.md) | Domain and architecture glossary (XDM, SoA, FFM, `XmlSecurityPolicy`, `CharMapTable`, `PersistentSequenceVector`, JEP 484) |

---

## Project Structure

The project is organized as a Gradle 9.7.1 multi-module build targeting Java 25 LTS:

| Module | Path | Description |
| :--- | :--- | :--- |
| **`:runtime`** | [`runtime/`](runtime/) | Stateless & thread-confined runtime: `FlatNodeStore`, off-heap FFM `MemorySegmentNodeStore`, `NamePool`, `XmlTreeLoader`, `WoodstoxFactoryCache`, `XmlSecurityPolicy`, `SafeHttpLoader`, `AxisNavigator`, persistent XDM 3.1 maps/arrays/sequences, `sealed XPathException`, `Controller`/`Executable`/`CompiledStylesheet`, StAX streaming runtime, F&O library, JDK-native UCA collation, and zero-alloc `XmlSerializer`. |
| **`:compiler`** | [`compiler/`](compiler/) | XSLT 3.0 & XPath 3.1 compiler: ANTLR 4 `XPath31.g4` parser, `XsltLoader` & `PackageLinker`, 3-pass static analyzer, `StreamabilityChecker`, JEP 484 `BytecodeCompiler`, `CompilerServices` SPI provider, and complete JAXP SPI providers (`de.lyca.dagny.jaxp` incl. `Stream`/`SAX`/`DOM`/`StAX` sources & results, `getAssociatedStylesheet(...)`, and `FEATURE_SECURE_PROCESSING`). |
| **`:test-harness`** | [`test-harness/`](test-harness/) | W3C XSLT 3.0 & QT3 test runner (`W3cConformanceTest`), regression gate (`ExpectedPassManager`), 14 JMH benchmark classes (106 `@Benchmark` methods in `de.lyca.dagny.benchmark`), and deterministic memory/allocation integration tests. |
| **`build-logic`** | [`build-logic/`](build-logic/) | Gradle convention plugins configuring Java 25 toolchain (`JavaLanguageVersion.of(25)`), UTF-8/`-parameters`/`-Werror`, `javadoc` (`-Xdoclint:all,-missing -Werror`), Checkstyle `14.5.0` (0 warnings), JaCoCo `0.8.16`, `verifyFileSizeLimits` (850 LOC ratchet), JUnit Jupiter `5.12.0`, and AssertJ `3.27.3`. |

---

## Quickstart

### Installation (Gradle & Maven)

Dagný requires **Java 25 LTS**. Adding `de.lyca.dagny:compiler` automatically brings in `de.lyca.dagny:runtime` transitively (along with Woodstox StAX2 and `antlr4-runtime`).

**Gradle (Kotlin DSL):**

```kotlin
dependencies {
    implementation("de.lyca.dagny:compiler:1.0.0")
}
```

**Maven:**

```xml
<dependency>
    <groupId>de.lyca.dagny</groupId>
    <artifactId>compiler</artifactId>
    <version>1.0.0</version>
</dependency>
```

> Release notes are maintained in [`CHANGELOG.md`](CHANGELOG.md). For vulnerability reporting and hardening guidance, see [`SECURITY.md`](SECURITY.md).

### 1. XSLT 3.0 via Standard JAXP (Drop-In Replacement)

When `:compiler` is on the classpath, `TransformerFactory.newInstance()` automatically discovers [`DagnyTransformerFactory`](compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java) via `META-INF/services/javax.xml.transform.TransformerFactory`:

```java
import de.lyca.dagny.jaxp.DagnyTransformerFactory;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

// 1. Instantiate Dagný's JAXP TransformerFactory (or use TransformerFactory.newInstance())
TransformerFactory factory = new DagnyTransformerFactory();

// 2. Compile the stylesheet into an immutable, thread-safe Templates instance
Templates templates = factory.newTemplates(new StreamSource(new StringReader(xsltCode)));

// 3. Create a lightweight Transformer and execute (safe across Virtual Threads)
Transformer transformer = templates.newTransformer();
StringWriter output = new StringWriter();
transformer.transform(
        new StreamSource(new StringReader(xmlInput)),
        new StreamResult(output)
);

System.out.println(output);
```

### 2. Standalone XPath 3.1 via Standard JAXP (`XPathFactory` SPI)

When `:compiler` is on the classpath, `XPathFactory.newInstance()` automatically discovers [`DagnyXPathFactory`](compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java) via `META-INF/services/javax.xml.xpath.XPathFactory` (supporting both DOM and native `DagnyXPathFactory.DAGNY_OBJECT_MODEL_URI` inputs):

```java
import de.lyca.dagny.jaxp.DagnyXPathFactory;
import org.xml.sax.InputSource;

import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathFactory;
import java.io.StringReader;
import java.util.List;

// 1. Discover Dagný's JAXP XPathFactory (or specify DAGNY_OBJECT_MODEL_URI)
XPathFactory xpathFactory = XPathFactory.newInstance();
XPath xpath = xpathFactory.newXPath();

// 2. Compile an XPath 3.1 expression into an immutable, thread-safe XPathExpression
XPathExpression compiled = xpath.compile("sum(/order/item/@price)");
Double total = compiled.evaluateExpression(new InputSource(new StringReader(orderXml)), Double.class);

// 3. Evaluate modern XPath 3.1 features (maps, arrays, HOFs, arrows, JSON)
List<?> squares = xpath.evaluateExpression("for-each(1 to 3, function($x) { $x * $x })", (Object) null, List.class);
Integer jsonVal = xpath.evaluateExpression("parse-json('{\"k\":42}')?k", (Object) null, Integer.class);
String upper = xpath.evaluate("'hello' => upper-case()", (Object) null);
```

### 3. Using the Direct Low-Latency Pipeline

For maximum control without JAXP wrapper overhead, wire `:compiler` and `:runtime` directly with an isolated child [`NamePool`](runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java):

```java
import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

import java.io.StringReader;
import java.io.StringWriter;

NamePool namePool = NamePool.getDefault().createChildPool();

// 1. Parse XSLT 3.0 stylesheet and compile into a JVM Hidden Class (JEP 484)
XsltLoader xsltLoader = new XsltLoader(namePool);
Stylesheet stylesheet = xsltLoader.load(new StringReader(xsltCode));
CompiledStylesheet compiled = new BytecodeCompiler(namePool).compile(stylesheet);

// 2. Load XML into zero-allocation FlatNodeStore (or use loadNodeStore(...) for adaptive off-heap FFM ≥ 10 MB)
XmlTreeLoader xmlLoader = new XmlTreeLoader(namePool);
FlatNodeStore store = xmlLoader.load(new StringReader(xmlInput), compiled.getWhitespaceFilter());

// 3. Stream output directly into any Appendable
StringWriter out = new StringWriter();
compiled.transform(store, new XmlSerializer(out));
```

---

## Build, Conformance Testing & Benchmarks

### Prerequisites

- **Java 25 LTS** (e.g., OpenJDK 25, Eclipse Temurin 25, Oracle JDK 25)
- **Linux, macOS, or Windows** (uses the included Gradle Wrapper `./gradlew`)

### Build & Unit Tests

```bash
# Run unit and performance-gate tests across all modules (excludes long-running W3C/QT3 suites)
./gradlew test

# Token-compact runner with regression gating (recommended for CI / automated workflows)
./scripts/gradle_compact.py test

# Full verification including W3C XSLT 3.0 conformance regression gate
./scripts/gradle_compact.py check

# Run check without the full W3C XSLT 3.0 suite
./scripts/gradle_compact.py check -PskipW3c=true

# Generate aggregated multi-module JaCoCo report (HTML/XML) and verify ≥ 80% line / ≥ 60% branch floor
./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification

# Verify strict Javadoc gate (-Xdoclint:all,-missing -Werror) on library modules
./scripts/gradle_compact.py :runtime:javadoc :compiler:javadoc
```

### W3C XSLT 3.0 & QT3 XPath 3.1 Conformance Suites

On first run, `:test-harness:w3cTest` and `:test-harness:qt3Test` automatically download and cache the pinned `w3c/xslt30-test` archive under `$GRADLE_USER_HOME/caches/dagny/w3c-ts/`:

```bash
# Run the full W3C XSLT 3.0 Conformance Suite (10,915 executable tests)
./scripts/gradle_compact.py :test-harness:w3cTest

# Run the W3C QT3 XPath 3.1 & F&O Suite (20,245 executable tests)
./scripts/gradle_compact.py :test-harness:qt3Test

# Run a targeted W3C or QT3 test set / individual test case
./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="stream"
./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="accept-001"
./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-transform"

# Record new progressions into the baseline file
./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true
```

### JMH Microbenchmarks

`:test-harness` includes **14 JMH (`1.37`) benchmark classes** (**106 `@Benchmark` methods** + `ReusableStringBuilderWriter`) comparing Dagný against JDK Xalan and Saxon-HE 12.5 across transformations, XSLT 3.0 features, streaming, pattern/key dispatch, off-heap FFM storage, concurrency, virtual threads, ingestion, axis navigation, compiler loading, and memory/dispatch microbenchmarks.

#### Representative `jmhQuickCompare` Highlights (Dagný vs. Saxon-HE 12.5 & JDK Xalan/DOM)

Measured on OpenJDK `25.0.4+7-LTS` (AMD Ryzen 7 3700U, 8 logical cores) via `./gradlew :test-harness:jmhQuickCompare` (`-f 1 -wi 4 -w 500ms -i 5 -r 500ms -prof gc`, 18 cross-engine scenarios / 47 benchmarks). In this run, Dagný allocates **less heap memory than Saxon-HE 12.5 in all 18 of 18 scenarios** (up to **4.9×–5.3×** less) and leads on median latency/throughput in **13 of 18** scenarios against Saxon-HE 12.5 (and all 5 runtime/ingestion scenarios against JDK Xalan/DOM):

| Scenario | Dagný Median | Saxon-HE 12.5 Median | vs. Saxon (med) | vs. Xalan/DOM (med) | Dagný Alloc | Saxon Alloc |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: |
| **XSLT 3.0 · Regex & Text** | `2,240.7 µs/op` | `12,918.4 µs/op` | **5.77×** | — | `1,570.7 KiB/op` | `4,161.5 KiB/op` |
| **VirtualThread Fan-Out · Regex** | `22.22 ms/op` | `102.34 ms/op` | **4.61×** | — | `15,750.2 KiB/op` | `48,647.0 KiB/op` |
| **Transform · End-to-End (1,000 books)** | `2,461.6 µs/op` | `8,706.2 µs/op` | **3.54×** | **1.14×** | `1,075.4 KiB/op` | `1,315.8 KiB/op` |
| **Concurrent (8T) · Dynamic QNames** | `33,787.6 ops/s` | `9,867.5 ops/s` | **3.42×** | **1.69×** | `15.7 KiB/op` | `46.5 KiB/op` |
| **XML Ingestion (500 books)** | `709.9 µs/op` | `2,364.5 µs/op` | **3.33×** | **2.19×** | `219.5 KiB/op` | `286.4 KiB/op` |
| **VirtualThread Fan-Out · Orders** | `28.94 ms/op` | `61.35 ms/op` | **2.12×** | **1.81×** | `11,613.1 KiB/op` | `18,595.7 KiB/op` |
| **XSLT 3.0 · JSON Pipeline** | `2,185.5 µs/op` | `4,130.1 µs/op` | **1.89×** | — | `2,352.8 KiB/op` | `3,255.1 KiB/op` |
| **Large Doc Off-Heap · Transform (> 10 MB)** | `86.33 ms/op` | `150.06 ms/op` | **1.74×** | — | `16,478.4 KiB/op` | `81,242.2 KiB/op` |
| **Streaming (`streamable="yes"`, 100k)** | `272.94 ms/op` | `382.91 ms/op` | **1.40×** | — | `67,619.0 KiB/op` | `158,835.5 KiB/op` |
| **Compiler Loading (100 templates, JEP 484)** | `73,554.5 µs/op` | `68,964.6 µs/op` | `0.94×` | `0.95×` | `5,610.7 KiB/op` | `5,661.9 KiB/op` |

> *Note: `jmhQuickCompare` is a single-fork (`-f 1`) fast check; throughput/latency ratios vary with host CPU boost clocks. For publication-grade multi-fork confidence intervals, run `./gradlew :test-harness:jmhCompare`. Reproduce this summary with:*
> `./gradlew :test-harness:jmhQuickCompare && python3 -u scripts/jmh_summary.py --show-median --median-ratios test-harness/build/reports/jmh/quick-compare.json`

```bash
# Run the default TransformationBenchmark suite (2 forks, 5x1s warmup, 5x1s measurement)
./gradlew :test-harness:jmh

# Run a specific JMH benchmark pattern with custom JMH arguments
./gradlew :test-harness:jmh -PjmhArgs="-f 2 -wi 5 -i 5 .*AxisNavigationBenchmark.*"

# Run with GC allocation profiling (-prof gc: gc.alloc.rate.norm B/op, gc.count) and JSON report export
# Writes test-harness/build/reports/jmh/results.json (override path via -PjmhResultFile=...)
./gradlew :test-harness:jmhGc -PjmhArgs="-f 1 -wi 3 -w 500ms -i 3 -r 500ms .*TransformationBenchmark.*"

# Run a fast (~3-5 min) curated cross-processor check (single fork, representative params, -prof gc)
# Writes test-harness/build/reports/jmh/quick-compare.json
./gradlew :test-harness:jmhQuickCompare

# Run the full curated cross-processor comparison suite (2 forks, all parameter sizes, -prof gc)
# Writes test-harness/build/reports/jmh/compare.json
./gradlew :test-harness:jmhCompare

# Run the full benchmark suite with -prof gc and JSON report generation
./gradlew :test-harness:jmhReport

# Render Markdown comparison tables (incl. symmetric medians, Δ Baseline, Δ Alloc & optional CI alloc gate)
python3 -u scripts/jmh_summary.py --show-median --median-ratios test-harness/build/reports/jmh/quick-compare.json
python3 -u scripts/jmh_summary.py --show-median --median-ratios --fail-on-alloc-regression 5.0 current.json baseline.json
```

---

## License

Dagný is licensed under the **[Apache License, Version 2.0](LICENSE)**.

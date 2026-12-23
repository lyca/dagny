<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 10. Quality Requirements

## 10.1 Quality Tree

The quality tree breaks down the quality goals defined in [Chapter 1](01_introduction_and_goals.md) into concretely measurable sub-characteristics and their verification mechanisms in the repository:

```mermaid
flowchart TD
    Q["Dagný Quality"] --> Conf["Specification Conformance"]
    Q --> Perf["Throughput & Latency"]
    Q --> Mem["Memory Efficiency & Streaming"]
    Q --> Conc["Concurrency & Security"]
    Q --> Maint["Maintainability & Standard API"]

    Conf --> ConfW3C["W3C XSLT 3.0: 100.0%\n(10,915 / 10,915)"]
    Conf --> ConfQT3["QT3 XPath 3.1: 99.6%\n(20,173 / 20,247)"]
    Conf --> Gate["ExpectedPassManager\nRegression Gating"]

    Perf --> JMH["14 JMH Benchmarks (106 Methods)\n(vs. Xalan & Saxon-HE 12.5 + -prof gc)"]
    Perf --> LoaderSpeed["CompilerLoadingPerfTest\n>= 1.5x Speedup vs. DOM"]
    Perf --> O1Dispatch["TemplateDispatchBenchTest\nO(1) Scaling (< 4x at 20x Rules)"]
    Perf --> StrictBC["StrictBytecodeAuditTest\n(strictBytecodeOnly)"]

    Mem --> SoAFootprint["NodeStoreMemoryBenchTest\n25 B/Node Topology (-39%)"]
    Mem --> OffHeap["MemorySegmentNodeStore\n(Off-Heap FFM >= 10 MB)"]
    Mem --> NsHeap["NamespaceHeapOverheadTest\n> 85% Heap & > 99% GC Savings"]
    Mem --> ZeroAlloc["0 B Steady-State Allocation\n(NamePool & Dispatch)"]
    Mem --> StreamMem["StreamingLargeFileTest\n> 100 MB XML within -Xmx64m"]

    Conc --> NoTL["0 ThreadLocals & 0 synchronized\n(ScopedValue & ArchitectureMetricsTest)"]
    Conc --> ChildPool["Lock-Free Child-Overlay NamePool\n& Bounded Static Caches"]
    Conc --> SecHard["XmlSecurityPolicy & SafeHttpLoader\n(JaxpSecurityHardeningTest)"]

    Maint --> JAXP["JAXP XSLT/XPath SPI & Direct Pipeline\n(Stream/SAX/DOM/StAX & getAssociatedStylesheet)"]
    Maint --> Decouple["Strictly Separated :runtime / :compiler\n(CompilerServices ServiceLoader)"]
    Maint --> BuildGates["Build Quality Gates\njavac & javadoc -Werror, Checkstyle 14.5,\nVerifyFileSizeLimits (0 Violations, 801 Files),\nJaCoCo 0.8.16 (>= 80% Line / >= 60% Branch)"]
```

---

## 10.2 Measurable Conformance and Quality Scenarios

### 1. W3C & QT3 Conformance Scenarios (Verified)

Both conformance suites execute via [`W3cConformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/w3c/W3cConformanceTest.java) (`@TestFactory`) against the `w3c/xslt30-test` catalog pinned to commit SHA `fddf1cf920087e791f13315d68dfbe874d97dc56`:

| Suite / Gradle Task | Scope & Coverage | Current Result | Duration & JVM Profile | Baseline File |
| :--- | :--- | :--- | :--- | :--- |
| **W3C XSLT 3.0** (`:test-harness:w3cTest`) | 233 test sets (Basic + Streaming + HOF + Dynamic Eval + Backwards Compatibility; 6 placeholder sets skipped; `sf-reverse-001` skipped due to confirmed W3C catalog bug) | **10,915 / 10,915 passed (100.0%, 0 failures)** | ~496 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 & F&O** (`:test-harness:qt3Test`) | 419 test sets (converted via `qt3-xslt.zip`; 20,321 catalog entries incl. 76 skipped dependency/placeholder cases; `unicode-90` excluded by default) | **20,173 / 20,245 passed (99.6%, 72 remaining failures)** | ~233 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Unit Tests & Gate Suite** (`:runtime:test`, `:compiler:test`, `:test-harness:test`) | Unit tests + `:test-harness` gates (`ResultAssertionTest`, `StreamingLargeFileMemoryIntegrationTest`, 6 `*BenchmarkTest`s) | **100% passing** | a few seconds | integrated in `gradle_compact.py check` |

### 2. Automated Regression and Performance Scenarios

| Quality Attribute | Concrete Scenario & Measurement Method | Target / Threshold | Automated Check |
| :--- | :--- | :--- | :--- |
| **Regression Freedom** | Running `./scripts/gradle_compact.py check` after code changes | **0 regressions** against `expected-pass.txt`; hard build failure (`REGRESSIONS DETECTED`) on violation | [`ExpectedPassManager`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/ExpectedPassManager.java) |
| **SoA Topology Footprint** | Building a `FlatNodeStore` with 10,000 / 100,000 nodes | **25 B/node** vs. 41 B/node baseline (**~39% / ≥ 38%** reduction) | [`NodeStoreMemoryBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmarkTest.java) |
| **Namespace Heap Overhead** | XML with dense `xmlns` declarations (`100` / `500` elements) | **< 30 B/element** (pure), **< 20 B/node** (mixed); **> 85%** / **> 75%** heap savings & **> 99%** fewer GC objects vs. `Map<Integer, Map<String, String>>` | [`NamespaceHeapOverheadTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamespaceHeapOverheadTest.java) |
| **Steady-State Zero-Allocation** | Repeated `NamePool` lookups, namespace iteration, and template dispatch measured via `ThreadMXBean.getThreadAllocatedBytes` | **0 bytes** allocated on steady-state hot path; **O(1) dispatch scaling** (200 rules vs. 10 rules ratio **< 4.0x**) | [`NamePoolAndNodeStoreBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmarkTest.java), [`TemplateDispatchBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmarkTest.java) |
| **Loader Throughput & Heap** | Single-pass Woodstox → `FlatNodeStore` vs. 4-pass DOM ingestion (`20` / `100` / `300` templates) | **≥ 50%** lower heap allocation and **≥ 1.5x** throughput speedup | [`CompilerLoadingPerformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/CompilerLoadingPerformanceTest.java) |
| **Streaming Memory Limit** | Transforming a **> 100 MB XML document** (600,000 items) in an isolated child JVM process with **`-Xmx64m -XX:+ExitOnOutOfMemoryError`** | Successful streaming execution without `OutOfMemoryError` (while full tree materialization fails as a negative control) | [`StreamingLargeFileMemoryIntegrationTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java) |

### 3. Static Build Quality Gates, Architecture Guards & Test Coverage

| Quality Attribute | Tooling & Configuration | Enforced Standard | Automated Check |
| :--- | :--- | :--- | :--- |
| **Strict `javac` Lints & `javadoc` Gate** | `javac`: `-Xlint:all,-serial,-processing,-classfile -Werror` (UTF-8, `-parameters`); `javadoc`: `-Xdoclint:all,-missing -quiet -Werror` (in `:runtime:check` & `:compiler:check`) | **0 compiler & Javadoc warnings** in all hand-written sources of `:runtime`, `:compiler`, and `:test-harness`; ANTLR 4 artifacts isolated in separate `generatedAntlr` source set (`-Xlint:none`) | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts), [`runtime/build.gradle.kts`](../../runtime/build.gradle.kts), [`compiler/build.gradle.kts`](../../compiler/build.gradle.kts) |
| **Checkstyle & License Consistency** | Gradle `checkstyle` plugin with **Checkstyle `14.5.0`** (`maxWarnings = 0`, `isIgnoreFailures = false`) | Consistent `SPDX-License-Identifier: Apache-2.0` header (`RegexpHeader`), UTF-8 line endings without tabs, no wildcard/unused/redundant imports, consistent `@Override` annotations, `UpperEll`, `OuterTypeFilename` | [`config/checkstyle/checkstyle.xml`](../../config/checkstyle/checkstyle.xml) |
| **Architecture File-Size Guard** | Cacheable Gradle task `verifyFileSizeLimits` (hooked into `check`) | Hard limit **850 LOC** on all Java source files (**801** files checked, maximum `848` LOC); [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) is **completely empty (0 legacy violations)**; new classes stay under 500 LOC | [`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt), [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) |
| **Architecture, Loom & Bytecode Guards** | JUnit 5 architecture and audit tests in `:compiler:test` | **0 `synchronized`** in production code, **0 `:compiler`/ANTLR dependencies** in `:runtime`, **0 misclassified `DynamicError`** for `XPTY*`/`XTTE*`/`XPST*`/`XTSE*`, 100% bytecode hot paths under `TransformOptions.strictBytecodeOnly()` | [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java), [`StrictBytecodeAuditTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/StrictBytecodeAuditTest.java) |
| **Security, DOM & Off-Heap Gates** | Dedicated hardening and integration test suites | Enforcement of `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, XXE/Billion-Laughs/redirect protection, `DOMSource`/`DOMResult` (including iterative `DomResultWriter` & iterative `DagnyDomBridge` at 6,000+ DOM levels), off-heap FFM `Arena` lifecycle, stack safety at 10,000+ levels, and $O(\log_{32} N)$/`50k` `ArrayItem` scaling | [`JaxpSecurityHardeningTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/JaxpSecurityHardeningTest.java), [`XmlSecurityPolicyTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicyTest.java), [`JaxpDomSourceResultTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/JaxpDomSourceResultTest.java), [`DagnyDomBridgeIterativeTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridgeIterativeTest.java), [`OffHeapTransformTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/OffHeapTransformTest.java), [`DeepCopyIterativeTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/transform/DeepCopyIterativeTest.java), [`ArrayItemTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/xdm/ArrayItemTest.java) |
| **Aggregated JaCoCo Coverage Gate** | **JaCoCo `0.8.16`** via `jacocoAggregatedReport` & `jacocoAggregatedVerification` (hooked into root `check` and CI artifact upload `jacoco-report`) | Aggregates `:runtime:test`, `:compiler:test`, and `:test-harness:test` (excl. `**/XPath31*.class` & `**/benchmark/**`). **Ratchet gate: ≥ 80% line / ≥ 60% branch**. Verified Release 1.0.0 actuals: **80.22% line** (`58,545 / 72,983`), **61.08% branch** (`41,616 / 68,132`), **80.90% method**, **98.23% class** — per-module breakdown: `:runtime` **79.64% / 61.54%**, `:compiler` **81.38% / 61.36%**, `:test-harness` (`harness.w3c`) **73.26% / 53.17%** (`JacocoTaskExtension` disabled on `w3cTest`/`qt3Test`) | [`build.gradle.kts`](../../build.gradle.kts), [`.github/workflows/ci.yml`](../../.github/workflows/ci.yml) |

---

## 10.3 JMH Benchmark Suite (Comparison vs. JDK Xalan & Saxon-HE 12.5)

In package `de.lyca.dagny.benchmark`, `:test-harness` provides **14 JMH benchmark classes** (`jmh-core:1.37`, + `ReusableStringBuilderWriter`) with **106 `@Benchmark` methods**, guarded for compile and runtime health by [`BenchmarkSmokeTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java):

- `./gradlew :test-harness:jmh` – runs the default benchmark (`TransformationBenchmark`, `@Fork(2)`, `5×1s` warmup/measurement; customizable via `-PjmhArgs=...`, `-PjmhProf=...`, `-PjmhResultFile=...`).
- `./gradlew :test-harness:jmhGc` – runs JMH with `-prof gc` (`gc.alloc.rate.norm` in `B/op`, `gc.count`) and exports a structured JSON report to `test-harness/build/reports/jmh/results.json`.
- `./gradlew :test-harness:jmhCompare` – runs the curated cross-processor comparison suite (Dagný vs. Saxon-HE 12.5 & JDK Xalan, excluding `legacy*`) with `-prof gc` and writes `test-harness/build/reports/jmh/compare.json`.
- `./gradlew :test-harness:jmhQuickCompare` – runs a fast (~3–5 min) curated comparison subset (`-f 1 -wi 4 -w 500ms -i 5 -r 500ms`, 18 scenarios / 47 benchmarks incl. JAXP paths, `-prof gc`) to `test-harness/build/reports/jmh/quick-compare.json`.
- `./gradlew :test-harness:jmhReport` – runs the full benchmark suite (`.*Benchmark.*`) with `-prof gc` and JSON report export to `test-harness/build/reports/jmh/results.json`.
- [`scripts/jmh_summary.py`](../../scripts/jmh_summary.py) – renders compact Markdown comparison tables from JMH JSON reports including symmetric medians (`--show-median`, `--median-ratios`), before/after deltas (`Δ Baseline`, `Δ Alloc`), and a deterministic allocation regression gate (`--fail-on-alloc-regression <PCT>`).

| JMH Benchmark Class | Compared Systems / Metric | Unit |
| :--- | :--- | :--- |
| [`TransformationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java) | Axis A (In-Memory) & Axis B (End-to-End, 100/1,000 `<book>` → HTML) with reusable output writer: Dagný Direct/JAXP vs. JDK Xalan vs. Saxon-HE | `µs/op` |
| [`XmlIngestionBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/XmlIngestionBenchmark.java) | XML ingestion (500 `<book>` elements): `dagnyFlatNodeStore` vs. `jdkStandardDom` vs. `saxonTinyTree` | `µs/op` |
| [`AxisNavigationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java) | Axis traversal (descendant, child, following-sibling, attribute, text): Dagný direct `FlatNodeStore` loops & `AxisNavigator` (zero-alloc `IntCounter`) vs. JDK DOM vs. Saxon-HE `XdmNode` | `µs/op` |
| [`CompilerLoadingBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java) | Stylesheet loader & full compilation (`20`/`100`/`300` templates): single-pass Woodstox vs. 4-pass DOM, Dagný Bytecode/JAXP vs. Saxon-HE vs. JDK Xalan | `µs/op` |
| [`NamePoolAndNodeStoreBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmark.java) | QName/fingerprint lookup (2,000 QNames) vs. `ConcurrentHashMap<Integer, String>` + namespace iteration | `ns/op` |
| [`NamespaceHeapBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamespaceHeapBenchmark.java) | Loading and namespace iteration under dense `xmlns` declarations (`100`/`500` elements) | `µs/op` |
| [`NodeStoreMemoryBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java) | Heap (`FlatNodeStore`) vs. off-heap FFM (`MemorySegmentNodeStore`) construction & reads (`10k`/`100k`/`500k` nodes) | `ms/op` |
| [`TemplateDispatchBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmark.java) | Dispatch throughput and scaling at `10` / `50` / `200` template rules across tree depth 20 | `ns/op` |
| [`Xslt30FeatureBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/Xslt30FeatureBenchmark.java) | XSLT 3.0 features (Maps/Arrays/HOF, JSON pipeline, `for-each-group`/`iterate`, regex/text, deep-copy & UCA sort): Dagný vs. Saxon-HE | `µs/op` |
| [`StreamingThroughputBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java) | `xsl:mode streamable="yes"` streaming throughput vs. in-memory Dagný & Saxon-HE (`50k`/`200k` elements) | `ms/op` |
| [`PatternAndKeyDispatchBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/PatternAndKeyDispatchBenchmark.java) | Complex XSLT match patterns (predicates, union, positional) & `xsl:key` lookups: Dagný vs. Saxon-HE | `µs/op` |
| [`LargeDocumentOffHeapBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/LargeDocumentOffHeapBenchmark.java) | > 10 MB XML ingestion & transformation with adaptive FFM off-heap spillover vs. heap & Saxon-HE | `ms/op` |
| [`ConcurrentTransformationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java) | Multi-threaded scaling (shared `Templates`, child/overlay `NamePool`, dynamic QNames): Dagný vs. Saxon-HE vs. JDK Xalan | `ops/s`, `ms/op` |
| [`VirtualThreadFanOutBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java) | Project Loom virtual-thread fan-out (`ScopedValue` context, regex & catalog batches): Dagný vs. Saxon-HE vs. JDK Xalan | `ms/op` |

### Reference Results (`jmhQuickCompare`, Dagný vs. Saxon-HE 12.5 & JDK Xalan/DOM)

Excerpt from a verified post-Phase-93 `jmhQuickCompare` run (OpenJDK `25.0.4+7-LTS`, AMD Ryzen 7 3700U, 8 logical cores, JMH `1.37`, `-f 1 -wi 4 -w 500ms -i 5 -r 500ms -prof gc`, 18 scenarios / 47 benchmarks). Dagný achieves **lower heap allocation than Saxon-HE 12.5 in all 18 of 18 scenarios** (up to **4.9×–5.3×** less) and leads on median latency/throughput in **13 of 18** scenarios against Saxon-HE 12.5 as well as all 5 runtime/ingestion scenarios against JDK Xalan/DOM:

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

> *Reproduction:* `./gradlew :test-harness:jmhQuickCompare && python3 -u scripts/jmh_summary.py --show-median --median-ratios test-harness/build/reports/jmh/quick-compare.json` (use `:test-harness:jmhCompare` for tight multi-fork confidence intervals).

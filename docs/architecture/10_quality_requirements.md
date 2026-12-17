<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 10. Qualitätsanforderungen

## 10.1 Qualitätsbaum

Der Qualitätsbaum strukturiert die in [Kapitel 1](01_introduction_and_goals.md) definierten Qualitätsziele in konkret messbare Teilmerkmale und deren Nachweis-Mechanismen im Repository:

```mermaid
flowchart TD
    Q["Dagný Qualität"] --> Conf["Spezifikationskonformität"]
    Q --> Perf["Durchsatz & Latenz"]
    Q --> Mem["Speichereffizienz & Streaming"]
    Q --> Conc["Nebenläufigkeit & Security"]
    Q --> Maint["Wartbarkeit & Standard-API"]

    Conf --> ConfW3C["W3C XSLT 3.0: 100,0 %\\n(10.915 / 10.915)"]
    Conf --> ConfQT3["QT3 XPath 3.1: 99,6 %\\n(20.173 / 20.247)"]
    Conf --> Gate["ExpectedPassManager\\nRegressions-Gating"]

    Perf --> JMH["14 JMH-Benchmarks (101 Methoden)\\n(vs. Xalan & Saxon-HE 12.5 + -prof gc)"]
    Perf --> LoaderSpeed["CompilerLoadingPerfTest\\n>= 1,5x Speedup vs. DOM"]
    Perf --> O1Dispatch["TemplateDispatchBenchTest\\nO(1)-Skalierung (< 4x bei 20x Regeln)"]
    Perf --> StrictBC["StrictBytecodeAuditTest\\n(strictBytecodeOnly)"]

    Mem --> SoAFootprint["NodeStoreMemoryBenchTest\\n25 B/Knoten Topologie (-39 %)"]
    Mem --> OffHeap["MemorySegmentNodeStore\\n(Off-Heap FFM >= 10 MB)"]
    Mem --> NsHeap["NamespaceHeapOverheadTest\\n> 85 % Heap- & > 99 % GC-Ersparnis"]
    Mem --> ZeroAlloc["0 B Steady-State Allokation\\n(NamePool & Dispatch)"]
    Mem --> StreamMem["StreamingLargeFileTest\\n> 100 MB XML bei -Xmx64m"]

    Conc --> NoTL["0 ThreadLocals & 0 synchronized\\n(ScopedValue & ArchitectureMetricsTest)"]
    Conc --> ChildPool["Lock-freier Child-Overlay NamePool\\n& begrenzte statische Caches"]
    Conc --> SecHard["XmlSecurityPolicy & SafeHttpLoader\\n(JaxpSecurityHardeningTest)"]

    Maint --> JAXP["JAXP XSLT/XPath SPI & Direct Pipeline\\n(Stream/SAX/DOMSource & DOMResult)"]
    Maint --> Decouple["Strikt getrennte :runtime / :compiler\\n(CompilerServices ServiceLoader)"]
    Maint --> BuildGates["Build-Quality-Gates\\njavac -Xlint -Werror, Checkstyle 14.5,\\nVerifyFileSizeLimits (0 Altlasten), JaCoCo 0.8.16"]
```

---

## 10.2 Messbare Konformitäts- und Qualitätsszenarien

### 1. W3C- & QT3-Konformitätsszenarien (verifiziert)

Beide Konformitätssuiten laufen über [`W3cConformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/w3c/W3cConformanceTest.java) (`@TestFactory`) gegen den auf Commit-SHA `fddf1cf920087e791f13315d68dfbe874d97dc56` gepinnten Katalog von `w3c/xslt30-test`:

| Suite / Gradle-Task | Umfang & Scope | Aktuelles Ergebnis | Dauer & JVM-Profil | Baseline-Datei |
| :--- | :--- | :--- | :--- | :--- |
| **W3C XSLT 3.0** (`:test-harness:w3cTest`) | 233 Test-Sets (Basic + Streaming + HOF + Dynamic Eval + Backwards Compatibility; 6 Platzhalter-Sets übersprungen; `sf-reverse-001` wegen bestätigtem W3C-Katalogfehler übersprungen) | **10.915 / 10.915 bestanden (100,0 %, 0 Fehler)** | ~496 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 & F&O** (`:test-harness:qt3Test`) | 419 Test-Sets (konvertiert via `qt3-xslt.zip`; 20.321 Katalogeinträge inkl. 74 übersprungener Platzhalter; `unicode-90` standardmäßig ausgeschlossen) | **20.173 / 20.247 bestanden (99,6 %, 74 Restfehler)** | ~233 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Unit-Tests & Gate-Suite** (`:runtime:test`, `:compiler:test`, `:test-harness:test`) | Unit-Tests + `:test-harness`-Gates (`ResultAssertionTest`, `StreamingLargeFileMemoryIntegrationTest`, 6 `*BenchmarkTest`s) | **100 % bestanden** | wenige Sekunden | integriert in `gradle_compact.py check` |

### 2. Automatisierte Regressions- und Performance-Szenarien

| Qualitätsmerkmal | Konkretes Szenario & Messmethode | Zielwert / Schwellwert | Automatisierte Prüfung |
| :--- | :--- | :--- | :--- |
| **Regressionsfreiheit** | Ausführung von `./scripts/gradle_compact.py check` nach Code-Änderungen | **0 Regressionen** gegen `expected-pass.txt`; bei Verstoß harter Build-Abbruch (`REGRESSIONS DETECTED`) | [`ExpectedPassManager`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/ExpectedPassManager.java) |
| **SoA-Topologie-Footprint** | Aufbau eines `FlatNodeStore` mit 10.000 / 100.000 Knoten | **25 B/Knoten** gegenüber 41 B/Knoten-Baseline (**~39 % / ≥ 38 %** Reduktion) | [`NodeStoreMemoryBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmarkTest.java) |
| **Namespace-Heap-Overhead** | XML mit dichten `xmlns`-Deklarationen (`100` / `500` Elemente) | **< 30 B/Element** (pure), **< 20 B/Knoten** (mixed); **> 85 %** bzw. **> 75 %** Heap-Ersparnis & **> 99 %** weniger GC-Objekte vs. `Map<Integer, Map<String, String>>` | [`NamespaceHeapOverheadTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamespaceHeapOverheadTest.java) |
| **Steady-State Zero-Allocation** | Wiederholte `NamePool`-Lookups, Namespace-Iteration und Template-Dispatch gemessen über `ThreadMXBean.getThreadAllocatedBytes` | **0 Bytes** Allokation im Steady-State-Hot-Path; **O(1)-Dispatch-Skalierung** (200 Regeln vs. 10 Regeln Ratio **< 4,0x**) | [`NamePoolAndNodeStoreBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmarkTest.java), [`TemplateDispatchBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmarkTest.java) |
| **Loader-Durchsatz & Heap** | Single-Pass Woodstox → `FlatNodeStore` vs. 4-Pass-DOM-Ingestion (`20` / `100` / `300` Templates) | **≥ 50 %** geringere Heap-Allokation und **≥ 1,5x** Durchsatz-Speedup | [`CompilerLoadingPerformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/CompilerLoadingPerformanceTest.java) |
| **Streaming-Speichergrenze** | Transformation eines **> 100-MB-XML-Dokuments** (600.000 Items) im isolierten Child-JVM-Prozess mit **`-Xmx64m -XX:+ExitOnOutOfMemoryError`** | Erfolgreiche Streaming-Ausführung ohne `OutOfMemoryError` (während vollständige Baum-Materialisierung als Negativkontrolle scheitert) | [`StreamingLargeFileMemoryIntegrationTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java) |

### 3. Statische Build-Quality-Gates, Architektur-Guards & Test-Coverage

| Qualitätsmerkmal | Tooling & Konfiguration | Durchgesetzter Standard | Automatisierte Prüfung |
| :--- | :--- | :--- | :--- |
| **Strikte `javac`-Lints** | `-Xlint:all,-serial,-processing,-classfile -Werror` (UTF-8, `-parameters`) auf Java 25 LTS | **0 Compiler-Warnungen** in allen handgeschriebenen Quellen von `:runtime`, `:compiler` und `:test-harness`; ANTLR-4-Artefakte werden im separaten `generatedAntlr`-SourceSet isoliert (`-Xlint:none`) | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts), [`compiler/build.gradle.kts`](../../compiler/build.gradle.kts) |
| **Checkstyle & Lizenz-Konsistenz** | Gradle `checkstyle`-Plugin mit **Checkstyle `14.5.0`** (`maxWarnings = 0`, `isIgnoreFailures = false`) | Einheitlicher `SPDX-License-Identifier: Apache-2.0`-Header (`RegexpHeader`), UTF-8-Zeilenende ohne Tabs, keine Wildcard-/ungenutzten/redundanten Imports, konsistente `@Override`-Annotationen, `UpperEll`, `OuterTypeFilename` | [`config/checkstyle/checkstyle.xml`](../../config/checkstyle/checkstyle.xml) |
| **Architektur-Dateigrößen-Guard** | Cacheable Gradle-Task `verifyFileSizeLimits` (eingehängt in `check`) | Hardlimit **850 LOC** auf allen Java-Quelldateien (**747** Dateien geprüft, Maximum `847` LOC); [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) ist **vollständig leer (0 Altlasten)**; neue Klassen bleiben unter 500 LOC | [`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt), [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) |
| **Architektur-, Loom- & Bytecode-Guards** | JUnit-5-Architektur- und Audit-Tests in `:compiler:test` | **0 `synchronized`** im Produktionscode, **0 `:compiler`/ANTLR-Abhängigkeiten** in `:runtime`, **0 fehlklassifizierte `DynamicError`** für `XPTY*`/`XTTE*`/`XPST*`/`XTSE*`, 100 % Bytecode-Hot-Paths unter `TransformOptions.strictBytecodeOnly()` | [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java), [`StrictBytecodeAuditTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/StrictBytecodeAuditTest.java) |
| **Security-, DOM- & Off-Heap-Gates** | Spezifische Härtungs- und Integrations-Testsuiten | Durchsetzung von `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, XXE-/Billion-Laughs-/Redirect-Schutz, `DOMSource`/`DOMResult` (inkl. iterativem `DomResultWriter`), Off-Heap-FFM-`Arena`-Lifecycle sowie Stack-Safety bei 10.000+ Ebenen und $O(\log_{32} N)$/`50k`-`ArrayItem`-Skalierung | [`JaxpSecurityHardeningTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/JaxpSecurityHardeningTest.java), [`XmlSecurityPolicyTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicyTest.java), [`JaxpDomSourceResultTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/JaxpDomSourceResultTest.java), [`OffHeapTransformTest`](../../compiler/src/test/java/de/lyca/dagny/jaxp/OffHeapTransformTest.java), [`DeepCopyIterativeTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/transform/DeepCopyIterativeTest.java), [`ArrayItemTest`](../../runtime/src/test/java/de/lyca/dagny/runtime/xdm/ArrayItemTest.java) |
| **Code-Coverage-Reporting** | Gradle `jacoco`-Plugin (**JaCoCo `0.8.16`** für Java 25) via `./gradlew test jacocoTestReport` | Erzeugt XML- & HTML-Coverage-Reports (`build/reports/jacoco/test/`) für `:runtime` (zuzüglich breiter Abdeckung durch `w3cTest`/`qt3Test`) und `:compiler` (ohne `generatedAntlr`); `JacocoTaskExtension` auf `w3cTest`/`qt3Test` deaktiviert | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts), [`test-harness/build.gradle.kts`](../../test-harness/build.gradle.kts) |

---

## 10.3 JMH-Benchmark-Suite (Vergleich gegen JDK Xalan & Saxon-HE 12.5)

Im Paket `de.lyca.dagny.benchmark` stellt `:test-harness` **14 JMH-Benchmark-Klassen** (`jmh-core:1.37`) mit insgesamt **101 `@Benchmark`-Methoden** bereit, deren Kompilier- und Laufzeitfähigkeit dauerhaft über [`BenchmarkSmokeTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java) abgesichert ist:

- `./gradlew :test-harness:jmh` – startet den Standard-Benchmark (`TransformationBenchmark`, `@Fork(2)`, `5×1s` Warmup/Measurement; anpassbar via `-PjmhArgs=...`, `-PjmhProf=...`, `-PjmhResultFile=...`).
- `./gradlew :test-harness:jmhGc` – aktiviert `-prof gc` (`gc.alloc.rate.norm` in `B/op`, `gc.count`) und exportiert automatisch einen strukturierten JSON-Report nach `test-harness/build/reports/jmh/results.json`.
- `./gradlew :test-harness:jmhReport` – führt die komplette Benchmark-Suite (`.*Benchmark.*`) mit `-prof gc` und JSON-Report-Export nach `test-harness/build/reports/jmh/results.json` aus.

| JMH-Benchmark-Klasse | Verglichene Systeme / Messgröße | Einheit |
| :--- | :--- | :--- |
| [`TransformationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java) | Achse A (In-Memory) & Achse B (End-to-End, 100/1.000 `<book>` → HTML) mit wiederverwendbarem Ausgabepuffer: Dagný Direct/JAXP vs. JDK Xalan vs. Saxon-HE | `µs/op` |
| [`XmlIngestionBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/XmlIngestionBenchmark.java) | XML-Ingestion (500 `<book>`-Elemente): `dagnyFlatNodeStore` vs. `jdkStandardDom` vs. `saxonTinyTree` | `µs/op` |
| [`AxisNavigationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java) | Achs-Traversierung (descendant, child, following-sibling, attribute, text): Dagný direkte `FlatNodeStore`-Schleifen & `AxisNavigator` (Zero-Alloc-`IntCounter`) vs. JDK DOM vs. Saxon-HE `XdmNode` | `µs/op` |
| [`CompilerLoadingBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java) | Stylesheet-Loader & Vollkompilierung (`20`/`100`/`300` Templates): Single-Pass Woodstox vs. 4-Pass-DOM, Dagný Bytecode/JAXP vs. Saxon-HE vs. JDK Xalan | `µs/op` |
| [`NamePoolAndNodeStoreBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmark.java) | QName-/Fingerprint-Lookup (2.000 QNames) vs. `ConcurrentHashMap<Integer, String>` + Namespace-Iteration | `ns/op` |
| [`NamespaceHeapBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamespaceHeapBenchmark.java) | Laden und Namespace-Iteration unter dichten `xmlns`-Deklarationen (`100`/`500` Elemente) | `µs/op` |
| [`NodeStoreMemoryBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java) | Heap (`FlatNodeStore`) vs. Off-Heap-FFM (`MemorySegmentNodeStore`) Konstruktion & Zugriffe (`10k`/`100k`/`500k` Knoten) | `ms/op` |
| [`TemplateDispatchBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmark.java) | Dispatch-Durchsatz und Skalierung bei `10` / `50` / `200` Template-Regeln über Baumtiefe 20 | `ns/op` |
| [`Xslt30FeatureBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/Xslt30FeatureBenchmark.java) | XSLT-3.0-Features (Maps/Arrays/HOF, JSON-Pipeline, `for-each-group`/`iterate`, Regex/Text, Deep-Copy & UCA-Sort): Dagný vs. Saxon-HE | `µs/op` |
| [`StreamingThroughputBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java) | `xsl:mode streamable="yes"` Streaming-Durchsatz vs. In-Memory Dagný & Saxon-HE (`50k`/`200k` Elemente) | `ms/op` |
| [`PatternAndKeyDispatchBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/PatternAndKeyDispatchBenchmark.java) | Komplexe XSLT-Match-Patterns (Prädikate, Union, positional) & `xsl:key`-Lookups: Dagný vs. Saxon-HE | `µs/op` |
| [`LargeDocumentOffHeapBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/LargeDocumentOffHeapBenchmark.java) | > 10-MB-XML-Ingestion & Transformation mit adaptivem FFM-Off-Heap-Spillover vs. Heap & Saxon-HE | `ms/op` |
| [`ConcurrentTransformationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java) | Multi-Thread-Skalierung (geteiltes `Templates`, Child-/Overlay-`NamePool`, dynamische QNames): Dagný vs. Saxon-HE vs. JDK Xalan | `ops/s`, `ms/op` |
| [`VirtualThreadFanOutBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java) | Project-Loom-Virtual-Thread-Fan-Out (`ScopedValue`-Kontext, Regex- & Katalog-Batches): Dagný vs. Saxon-HE vs. JDK Xalan | `ms/op` |

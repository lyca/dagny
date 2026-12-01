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
    Q --> Conc["Nebenläufigkeit & Loom"]
    Q --> Maint["Wartbarkeit & Standard-API"]

    Conf --> ConfW3C["W3C XSLT 3.0: 100,0 %\n(10.915 / 10.915)"]
    Conf --> ConfQT3["QT3 XPath 3.1: 99,6 %\n(20.173 / 20.247)"]
    Conf --> Gate["ExpectedPassManager\nRegressions-Gating"]

    Perf --> JMH["8 JMH-Benchmarks\n(vs. Xalan & Saxon-HE 12.5)"]
    Perf --> LoaderSpeed["CompilerLoadingPerfTest\n>= 1,5x Speedup vs. DOM"]
    Perf --> O1Dispatch["TemplateDispatchBenchTest\nO(1)-Skalierung (< 4x bei 20x Regeln)"]

    Mem --> SoAFootprint["NodeStoreMemoryBenchTest\n25 B/Knoten Topologie (-39 %)"]
    Mem --> NsHeap["NamespaceHeapOverheadTest\n> 85 % Heap- & > 99 % GC-Ersparnis"]
    Mem --> ZeroAlloc["0 B Steady-State Allokation\n(NamePool & Dispatch)"]
    Mem --> StreamMem["StreamingLargeFileTest\n> 100 MB XML bei -Xmx64m"]

    Conc --> NoTL["0 ThreadLocals\n(ScopedValue<Controller>)"]
    Conc --> ChildPool["Lock-freier Child-Overlay NamePool"]

    Maint --> JAXP["JAXP SPI & Direct Pipeline"]
    Maint --> Decouple["Strikt getrennte :runtime / :compiler"]
```

---

## 10.2 Messbare Konformitäts- und Qualitätsszenarien

### 1. W3C- & QT3-Konformitätsszenarien (verifiziert)

Beide Konformitätssuiten laufen über [`W3cConformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/w3c/W3cConformanceTest.java) (`@TestFactory`) gegen den auf Commit-SHA `fddf1cf920087e791f13315d68dfbe874d97dc56` gepinnten Katalog von `w3c/xslt30-test`:

| Suite / Gradle-Task | Umfang & Scope | Aktuelles Ergebnis | Dauer & JVM-Profil | Baseline-Datei |
| :--- | :--- | :--- | :--- | :--- |
| **W3C XSLT 3.0** (`:test-harness:w3cTest`) | 233 Test-Sets (Basic + Streaming + HOF + Dynamic Eval + Backwards Compatibility; 6 Platzhalter-Sets übersprungen; `sf-reverse-001` wegen bestätigtem W3C-Katalogfehler übersprungen) | **10.915 / 10.915 bestanden (100,0 %, 0 Fehler)** | ~496 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 & F&O** (`:test-harness:qt3Test`) | 419 Test-Sets (konvertiert via `qt3-xslt.zip`; 20.321 Katalogeinträge inkl. 74 übersprungener Platzhalter; `unicode-90` standardmäßig ausgeschlossen) | **20.173 / 20.247 bestanden (99,6 %, 74 Restfehler)** | ~233 s (`-Xmx8g -XX:+UseParallelGC -Xss8m`) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Unit-Tests & Gate-Suite** (`:runtime:test`, `:compiler:test`, `:test-harness:test`) | Unit-Tests + 37 `:test-harness`-Tests (`ResultAssertionTest`, `StreamingLargeFileMemoryIntegrationTest`, 6 `*BenchmarkTest`s) | **100 % bestanden** | wenige Sekunden | integriert in `gradle_compact.py check` |

### 2. Automatisierte Regressions- und Performance-Szenarien

| Qualitätsmerkmal | Konkretes Szenario & Messmethode | Zielwert / Schwellwert | Automatisierte Prüfung |
| :--- | :--- | :--- | :--- |
| **Regressionsfreiheit** | Ausführung von `./scripts/gradle_compact.py check` nach Code-Änderungen | **0 Regressionen** gegen `expected-pass.txt`; bei Verstoß harter Build-Abbruch (`REGRESSIONS DETECTED`) | [`ExpectedPassManager`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/ExpectedPassManager.java) |
| **SoA-Topologie-Footprint** | Aufbau eines `FlatNodeStore` mit 10.000 / 100.000 Knoten | **25 B/Knoten** gegenüber 41 B/Knoten-Baseline (**~39 % / ≥ 38 %** Reduktion) | [`NodeStoreMemoryBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmarkTest.java) |
| **Namespace-Heap-Overhead** | XML mit dichten `xmlns`-Deklarationen (`100` / `500` Elemente) | **< 30 B/Element** (pure), **< 20 B/Knoten** (mixed); **> 85 %** bzw. **> 75 %** Heap-Ersparnis & **> 99 %** weniger GC-Objekte vs. `Map<Integer, Map<String, String>>` | [`NamespaceHeapOverheadTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamespaceHeapOverheadTest.java) |
| **Steady-State Zero-Allocation** | Wiederholte `NamePool`-Lookups, Namespace-Iteration und Template-Dispatch gemessen über `ThreadMXBean.getThreadAllocatedBytes` | **0 Bytes** Allokation im Steady-State-Hot-Path; **O(1)-Dispatch-Skalierung** (200 Regeln vs. 10 Regeln Ratio **< 4,0x**) | [`NamePoolAndNodeStoreBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmarkTest.java), [`TemplateDispatchBenchmarkTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmarkTest.java) |
| **Loader-Durchsatz & Heap** | Single-Pass Woodstox → `FlatNodeStore` vs. 4-Pass-DOM-Ingestion (`20` / `100` / `300` Templates) | **≥ 50 %** geringere Heap-Allokation und **≥ 1,5x** Durchsatz-Speedup | [`CompilerLoadingPerformanceTest`](../../test-harness/src/test/java/de/lyca/dagny/benchmark/CompilerLoadingPerformanceTest.java) |
| **Streaming-Speichergrenze** | Transformation eines **> 100-MB-XML-Dokuments** (600.000 Items) im isolierten Child-JVM-Prozess mit **`-Xmx64m -XX:+ExitOnOutOfMemoryError`** | Erfolgreiche Streaming-Ausführung ohne `OutOfMemoryError` (während vollständige Baum-Materialisierung als Negativkontrolle scheitert) | [`StreamingLargeFileMemoryIntegrationTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java) |

---

## 10.3 JMH-Benchmark-Suite (Vergleich gegen JDK Xalan & Saxon-HE 12.5)

Im Paket `de.lyca.dagny.benchmark` stellt `:test-harness` 8 JMH-Benchmark-Klassen (`jmh-core:1.37`) mit insgesamt 40 `@Benchmark`-Methoden bereit (`./gradlew :test-harness:jmh`):

| JMH-Benchmark-Klasse | Verglichene Systeme / Messgröße | Einheit |
| :--- | :--- | :--- |
| [`TransformationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java) | End-to-End-Transformation (100 `<book>` → HTML): `dagnyDirectBytecodeTransform` vs. `jdkTransformerTransform` vs. `saxonTransformerTransform` | `µs/op` |
| [`XmlIngestionBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/XmlIngestionBenchmark.java) | XML-Ingestion (500 `<book>`-Elemente): `dagnyFlatNodeStore` vs. `jdkStandardDom` vs. `saxonTinyTree` | `µs/op` |
| [`AxisNavigationBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java) | Achs-Traversierung (descendant, child, following-sibling, attribute, text): Dagný `AxisNavigator`/`FlatNodeStore` vs. JDK DOM | `µs/op` |
| [`CompilerLoadingBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java) | Stylesheet-Loader (`20`/`100`/`300` Templates): Single-Pass Woodstox vs. 4-Pass-DOM + volles `XsltLoader` | `µs/op` |
| [`NamePoolAndNodeStoreBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmark.java) | QName-/Fingerprint-Lookup (2.000 QNames) vs. `ConcurrentHashMap<Integer, String>` + Namespace-Iteration | `ns/op` |
| [`NamespaceHeapBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NamespaceHeapBenchmark.java) | Laden und Namespace-Iteration unter dichten `xmlns`-Deklarationen (`100`/`500` Elemente) | `µs/op` |
| [`NodeStoreMemoryBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java) | Konstruktion & Topologie-Speicherberechnung bei `10.000` / `100.000` Knoten | `ms/op` |
| [`TemplateDispatchBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmark.java) | Dispatch-Durchsatz und Skalierung bei `10` / `50` / `200` Template-Regeln über Baumtiefe 20 | `ns/op` |

# Session Context: Phase 79 – JMH-Warmup-Stabilisierung, Writer-Symmetrie & kuratiertes Reporting (`BENCH-POLISH`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 79** der Dagný-Architektur-Roadmap: **Bereinigung der verbliebenen methodischen Verzerrungen, Warmup-Drift und Writer-Asymmetrien über alle 14 JMH-Benchmark-Klassen in `test-harness/src/main/java/de/lyca/dagny/benchmark/` sowie Ergänzung eines praxistauglichen Vergleichs-Tasks (`jmhCompare`) und JSON-Auswertungsskripts (`scripts/jmh_summary.py`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Einheitliche, C2-stabile JMH-Defaults:**
   - Alle 14 Benchmark-Klassen müssen einheitlich mindestens `@Fork(2)`, `@Warmup(iterations = 5, time = 1)` und `@Measurement(iterations = 5, time = 1)` setzen (bei schweren Multi-Thread-Klassen wie `ConcurrentTransformationBenchmark` mindestens `@Warmup(iterations = 6, time = 1)`), damit C2-JIT-Kompilierung vor Beginn der Messiterationen abgeschlossen ist und Konfidenzintervalle realistisch bleiben.
2. **Eliminierung von `StringWriter`-(`synchronized StringBuffer`)-Rauschen:**
   - `java.io.StringWriter` kapselt intern einen `synchronized StringBuffer` und verfälscht damit sowohl `-prof gc` (`B/op`) als auch Multi-Thread-/Virtual-Thread-Messungen.
   - Führe einen gemeinsamen package-private `ReusableStringBuilderWriter` (ohne Synchronisation) ein und nutze ihn symmetrisch für Dagný, Saxon-HE und JDK Xalan — bei Multi-Thread-Benchmarks jeweils pro `@State(Scope.Thread)` bzw. pro Task-Ausführung ohne `StringBuffer`-Lock.
3. **Faire Symmetrie & saubere Trennung historischer Benchmarks:**
   - Alle verglichenen Prozessoren müssen über äquivalente API-Pfade und symmetrische Input-/Output-Wrapper gemessen werden.
   - Historische Pre-M6-Vergleichsmethoden (`legacyFourPassDomIngestion`, `legacySimulatedXsltLoader`) dürfen den regulären Vergleichs-Suite-Lauf nicht aufblähen.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 850 LOC pro bestehender Datei, ≤ 500 LOC pro neuer Klasse) und [`BenchmarkSmokeTest`](file:///projects/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java).
5. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-POLISH`)

1. **Unzureichendes Warmup in 10 von 14 Klassen (massive CI-Streuung):**
   - Phase 78 hat `@Fork(2)` / `@Warmup(5)` nur in `TransformationBenchmark`, `CompilerLoadingBenchmark`, `TemplateDispatchBenchmark` und `AxisNavigationBenchmark` gesetzt.
   - Die übrigen 10 Klassen (u. a. [`ConcurrentTransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java#L60-L66), [`VirtualThreadFanOutBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java#L56-L61), [`Xslt30FeatureBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/Xslt30FeatureBenchmark.java#L47-L52), [`NodeStoreMemoryBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L39-L44)) stehen weiter auf `@Fork(1)` und `@Warmup(2..3)`.
   - Konkreter Befund aus dem JMH-Lauf: `ConcurrentTransformationBenchmark.dagnyDirectChildPoolConcurrent` kletterte noch während der Messiterationen von `1.362` auf `5.549 ops/s`; `results.json` zeigte CI-Breiten von `± 200–500 %`.
2. **`StringWriter`-Rauschen & Writer-Asymmetrien:**
   - [`Xslt30FeatureBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/Xslt30FeatureBenchmark.java#L106-L119), [`PatternAndKeyDispatchBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/PatternAndKeyDispatchBenchmark.java#L93-L106), [`StreamingThroughputBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java#L126-L157), [`ConcurrentTransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java#L220-L286) und [`VirtualThreadFanOutBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java#L183-L204) nutzen pro Aufruf `new StringWriter(...)`.
   - In [`TransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java#L197-L224) schreiben `dagnyInMemoryBytecodeTransform` und `dagnyDirectEndToEndTransform` direkt in `outputWriter.buffer()` (`StringBuilder`), während Saxon, Xalan und `dagnyJaxpEndToEndTransform` das `Writer`-Interface nutzen.
3. **Methodische Feinheiten in Einzelbenchmarks:**
   - [`ConcurrentTransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java#L61-L62): `@BenchmarkMode({Mode.Throughput, Mode.AverageTime})` mit `TimeUnit.SECONDS` verdoppelt die Laufzeit und rundet `avgt` grob auf `0.001 s/op`; `nextDynamicSeq()` nutzt ein geteiltes `AtomicInteger` (`#L106`, `#L175`) statt thread-lokaler Zähler; bei den Katalog-Benchmarks fehlt ein `createTransformOverlay()`-Direct-Pfad, und beim Dynamic-QName-Szenario fehlt der Saxon-/Xalan-Vergleich.
   - [`CompilerLoadingBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java#L198-L231): `saxonCompile` nutzt einen bereits vorgewärmten `Processor`/`NamePool`, während `dagnyFullCompile` pro Aufruf einen neuen Child-`NamePool` erzeugt; `legacy*`-Methoden machen 25 % der Compile-Runs aus.
   - [`XmlIngestionBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/XmlIngestionBenchmark.java#L54-L76): `dagnyLoader` nutzt den globalen `NamePool.getDefault()`, während `jdkStandardDom` pro Iteration `domFactory.newDocumentBuilder()` neu erzeugt.
   - [`NodeStoreMemoryBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L181-L186): `countDescendants` allokiert `new int[]{0}` + Lambda (`~40 B/op`).
   - [`AxisNavigationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java#L347-L354): `domTextExtraction` filtert gezielt auf `getElementsByTagName("item")` statt wie Dagný/Saxon alle Descendant-Textknoten zu durchlaufen.
   - [`NamePoolAndNodeStoreBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmark.java#L61): Unbenutztes Feld `blackholeConsumer` und `16 B/op` durch `bh::consume` in `axisNavigatorNamespaceIteration`.
   - [`StreamingThroughputBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java#L50-L51): Javadoc beschreibt für 100k Elemente „automatically spilling“, obwohl `loadNodeStore(Path)` über `Files.size(path)` direkt `MemorySegmentNodeStoreBuilder` wählt.
4. **Laufzeit von `jmhReport` in [`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L99-L133):**
   - `fullSuiteJmhRunArgs` führt ~150 Benchmark×Param-Kombinationen mit `2 × (5 + 5)s` aus (~55–60 min) ohne kompakte Vergleichstabelle.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 79.1: Einheitliche JMH-Defaults & gemeinsamer `ReusableStringBuilderWriter` (`BENCH-POLISH`)
1. **Gemeinsame Writer-Hilfsklasse:**
   - Extrahiere `ReusableStringBuilderWriter` (aus `TransformationBenchmark`) als package-private Klasse in `test-harness/src/main/java/de/lyca/dagny/benchmark/ReusableStringBuilderWriter.java` (inkl. `reset()`, `length()`, `toString()`).
   - Stelle [`Xslt30FeatureBenchmark`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/Xslt30FeatureBenchmark.java), [`PatternAndKeyDispatchBenchmark`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/PatternAndKeyDispatchBenchmark.java), [`StreamingThroughputBenchmark`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java), [`ConcurrentTransformationBenchmark`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java) (im `ThreadWorkState`) und [`VirtualThreadFanOutBenchmark`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java) (lokaler unsynchronisierter `ReusableStringBuilderWriter` pro Task statt `StringWriter`) um.
   - Vereinheitliche [`TransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java#L197-L224) so, dass Dagný ebenfalls das `Writer`-Interface (`new XmlSerializer(outputWriter)`) verwendet (oder dokumentiere explizit eine dedizierte `StringBuilder`-Fast-Path-Variante).
2. **Stabile Klassen-Defaults:**
   - Setze `@Fork(2)`, `@Warmup(iterations = 5, time = 1)` und `@Measurement(iterations = 5, time = 1)` in allen 14 Benchmark-Klassen (bei `ConcurrentTransformationBenchmark` `@Warmup(iterations = 6, time = 1)`).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:test`
   - Commit: `bench(test-harness): standardize JMH warmup/fork defaults and replace StringWriter with ReusableStringBuilderWriter`

### Schritt 79.2: Bereinigung methodischer Asymmetrien & Mikrobenchmark-Hygiene (`BENCH-POLISH`)
1. **[`ConcurrentTransformationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/ConcurrentTransformationBenchmark.java):**
   - Beschränke `@BenchmarkMode` auf `Mode.Throughput` (`ops/s`) statt doppelter Ausführung mit grobem `s/op`-`AverageTime`.
   - Ersetze den geteilten `AtomicInteger dynamicSequence` durch einen rein thread-lokalen Sequenzzähler im `ThreadWorkState` (`workerId * 4096 + (localSeq++ & 0x0FFF)`), sodass jeder Thread garantiert disjunkte dynamische QNames ohne Cross-Thread-Atomic-Contention erzeugt.
   - Ergänze `dagnyDirectOverlayPoolConcurrent` (Catalog-Szenario) sowie `saxonDynamicQNamesConcurrent` und `jdkXalanDynamicQNamesConcurrent` zum direkten Vergleich unter dynamischen QNames.
2. **Mikro- & Ingestion-Bereinigungen:**
   - [`NodeStoreMemoryBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L181-L186): Ersetze `int[] count = {0}` + Lambda durch ein wiederverwendbares `IntCounter`-Feld im `@State` (0 B/op).
   - [`AxisNavigationBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java#L347-L354): Passe `domTextExtraction` so an, dass es (analog zu Dagný/Saxon) über die Descendant-Knoten iteriert oder dokumentiere & trenne die gezielte `getElementsByTagName("item")`-Variante sauber.
   - [`NamePoolAndNodeStoreBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NamePoolAndNodeStoreBenchmark.java#L61): Entferne das unbenutzte Feld `blackholeConsumer` und eliminiere die `16 B/op` Lambda-Allokation in `axisNavigatorNamespaceIteration` über einen wiederverwendbaren `IntConsumer`.
   - [`XmlIngestionBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/XmlIngestionBenchmark.java): Wiederverwendbarer `DocumentBuilder` (reset pro Aufruf) in `jdkStandardDom` und realistischer `NamePool.getDefault().createTransformOverlay()`-Pfad für Dagný.
   - [`CompilerLoadingBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java): Dokumentiere Warm-Pool vs. Fresh-Pool klar und prüfe eine symmetrische `saxonCompileFreshProcessor`- oder `dagnyFullCompileSharedBasePool`-Variante; korrigiere Javadoc in [`StreamingThroughputBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java#L49-L51).
3. **Smoke-Tests & Commit:**
   - Aktualisiere [`BenchmarkSmokeTest.java`](file:///projects/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java).
   - `./scripts/gradle_compact.py check`
   - Commit: `bench(test-harness): eliminate remaining asymmetries and microbenchmark allocation noise`

### Schritt 79.3: Kuratierter `jmhCompare`-Task & JSON-Auswertungsskript (`BENCH-POLISH`)
1. **[`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L99-L133):**
   - Ergänze einen kuratierten Task `jmhCompare` (`-prof gc`, JSON-Ausgabe nach `build/reports/jmh/compare.json`), der gezielt die Prozessor-Vergleichsklassen (`TransformationBenchmark`, `Xslt30FeatureBenchmark`, `PatternAndKeyDispatchBenchmark`, `StreamingThroughputBenchmark`, `LargeDocumentOffHeapBenchmark`, `ConcurrentTransformationBenchmark`, `VirtualThreadFanOutBenchmark`, `CompilerLoadingBenchmark` ohne `legacy*`, `XmlIngestionBenchmark`) ausführt.
2. **Auswertungsskript `scripts/jmh_summary.py`:**
   - Erstelle ein kompaktes Python-Skript (`python3 -u scripts/jmh_summary.py <results.json> [baseline.json]`), das automatisch Markdown-Vergleichstabellen aus JMH-JSON erzeugt: Dagný vs. Saxon-HE vs. JDK Xalan (Latenz/Durchsatz, Ratio, `gc.alloc.rate.norm` in KiB/op, CI-%-Warnung bei > 25 % Streuung sowie optionaler Vorher/Nachher-Diff gegen eine Baseline-JSON).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Smoke-Lauf: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 2 -w 300ms -i 3 -r 300ms .*PatternAndKeyDispatchBenchmark.*"` + `python3 -u scripts/jmh_summary.py test-harness/build/reports/jmh/compare.json`
   - Commit: `build(test-harness): add curated jmhCompare task and JSON benchmark summary script`

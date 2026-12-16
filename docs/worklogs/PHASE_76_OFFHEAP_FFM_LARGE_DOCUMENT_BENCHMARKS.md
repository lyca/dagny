# Session Context: Phase 76 – Off-Heap-FFM-Benchmarks (`MemorySegmentNodeStore`) für > 10-MB-Dokumente (`BENCH-FFM`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 76** der Dagný-Architektur-Roadmap: **Ausbau von [`NodeStoreMemoryBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L41-L152) und Ergänzung realistischer > 10-MB-End-to-End-Benchmarks für das automatische Off-Heap-FFM-Tiering ([`AdaptiveNodeStoreBuilder`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java#L15-L45) / `MemorySegmentNodeStore`) im Vergleich zu On-Heap `FlatNodeStore` und Saxon-HE `TinyTree`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Testen jenseits der 10-MB-Spillover-Schwelle:**
   - [`NodeStoreMemoryBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L43-L44) testet aktuell nur bis `100.000` Knoten (~2,5 MB Topologie) und ausschließlich `build*` + `descendant`-Zählung.
   - In der Praxis greift [`AdaptiveNodeStoreBuilder`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java#L33-L45) erst ab default `10 MB` (`dagny.nodestore.offheap.thresholdBytes`). Der Benchmark muss deshalb große Dokumente (z. B. `500.000`–`1.000.000` Knoten bzw. `15–25 MB` XML-Payload) unter realer XML-Ingestion, XPath-Navigation und vollständiger XSLT-Transformation messen.
2. **Deterministische `Arena`-Freigabe:**
   - `MemorySegmentNodeStore` belegt Off-Heap-Speicher über Java 25 FFM `Arena`. Benchmarks müssen `close()` / `TransformResourceTracker` sauber im `@TearDown(Level.Invocation)` oder im Try-with-Resources-Block der Benchmark-Methode aufrufen, damit kein natives Memory-Leak über tausende JMH-Iterationen entsteht!
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, [`OffHeapTransformTest`](file:///home/lars/git/dagny/compiler/src/test/java/de/lyca/dagny/jaxp/OffHeapTransformTest.java), [`NodeStoreMemoryBenchmarkTest`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmarkTest.java) und Checkstyle (`maxWarnings = 0`).
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-FFM`)

1. **Aktuelle Messwerte von [`NodeStoreMemoryBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java#L118-L136) (`10.000` / `100.000` Knoten):**
   - Aufbau: `FlatNodeStore` **0,851 ms** (`10k`) / **9,267 ms** (`100k`) vs. `MemorySegmentNodeStore` **1,443 ms** (`10k`) / **15,489 ms** (`100k`) (~1,7× Aufbau-Overhead off-heap).
   - Traversal (`descendant`-Zählung): `FlatNodeStore` **0,011 ms** / **0,122 ms** vs. `MemorySegmentNodeStore` **0,015 ms** / **0,136 ms** (nahezu gleichauf).
2. **Blinde Flecken:**
   - Der **Spillover-Pfad** von `AdaptiveNodeStoreBuilder.checkSpill(...)` (`fromFlatBuilder`) während eines realen `XmlTreeLoader.loadNodeStore(...)` ist im JMH-Benchmark überhaupt nicht abgedeckt.
   - Es fehlt die Messung, wie sich **Textzugriffe (`OffHeapCharSequenceSlice`)**, **Attribut-/Namespace-Reads** und **komplette XSLT-Transformationen** (inkl. GC-Pausen unter `-prof gc`) bei > 10 MB Dokumenten gegenüber On-Heap `FlatNodeStore` und Saxon-HE `TinyTree` verhalten.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 76.1: Erweiterung von `NodeStoreMemoryBenchmark` um Text-, Attribut- und große Knotenmengen (`BENCH-FFM`)
1. **Erweitere [`NodeStoreMemoryBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java):**
   - Ergänze `@Param({"10000", "100000", "500000"})` (oder eigene Large-Suite) und stelle sicher, dass `memorySegmentStore` im `@TearDown(Level.Trial)` bzw. `buildMemorySegmentStoreBenchmark` via `Blackhole` + sauberem `close()` freigegeben wird.
   - Füge Benchmarks für `textExtraction` (`getRawValue(id).length()`) und `attributeLookup` auf `FlatNodeStore` vs. `MemorySegmentNodeStore` hinzu, um `OffHeapCharSequenceSlice` gegen Heap-`CharSequenceSlice` direkt zu vermessen.
2. **Smoke-Tests & Commit:**
   - Erweitere [`BenchmarkSmokeTest.testNodeStoreMemoryBenchmark`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java#L31-L42).
   - Commit: `bench(test-harness): extend NodeStoreMemoryBenchmark with 500k nodes and off-heap text/attribute reads`

### Schritt 76.2: Neue `LargeDocumentOffHeapBenchmark` (> 10 MB End-to-End & Adaptive Spillover) (`BENCH-FFM`)
1. **Neue JMH-Klasse `LargeDocumentOffHeapBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 320 LOC`):**
   - Erzeuge im `@Setup` einen `> 12 MB` XML-Payload (`byte[]` / `String`, ca. 200.000 komplexe Elemente), sodass der Default-Threshold (`10 MB`) von `AdaptiveNodeStoreBuilder` überschritten wird.
   - Benchmarks (`Mode.AverageTime`, `TimeUnit.MILLISECONDS`, mit `-prof gc`-Kompatibilität):
     - `ingestHeapOnly`: `XmlTreeLoader.load(...)` (`FlatNodeStore`).
     - `ingestAdaptiveOffHeap`: `XmlTreeLoader.loadNodeStore(...)` (inkl. `AdaptiveNodeStoreBuilder`-Spillover auf `MemorySegmentNodeStore` + sauberem `close()`).
     - `ingestSaxonTinyTree`: `saxonDocBuilder.build(...)`.
     - `transformHeapOnly` vs. `transformOffHeap` vs. `transformSaxonInMemory` auf dem vor-geparsten > 12-MB-Baum (Ausgabe in `Writer.nullWriter()` / Counting-`Writer`, um `StringWriter`-Allokationsrauschen zu minimieren).
2. **Verifikation & Commit:**
   - Smoke-Test in `BenchmarkSmokeTest` + `./scripts/gradle_compact.py check`.
   - JMH-Lauf mit GC-Profiler: `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 3 -w 1s -i 5 -r 1s -prof gc .*LargeDocumentOffHeapBenchmark.*"`.
   - Commit: `bench(test-harness): add LargeDocumentOffHeapBenchmark for >10MB FFM spillover and transforms`

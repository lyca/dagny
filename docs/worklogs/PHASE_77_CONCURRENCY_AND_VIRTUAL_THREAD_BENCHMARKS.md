# Session Context: Phase 77 – Multi-Threaded- & Virtual-Thread-Skalierungsbenchmarks (`BENCH-CONC`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 77** der Dagný-Architektur-Roadmap: **Einführung dedizierter Multi-Thread- und Project-Loom-Virtual-Thread-JMH-Benchmarks zum Nachweis der Lock-freien Skalierung (`ScopedValue`, 0 `ThreadLocal`s, 0 `synchronized`, Child-Overlay-`NamePool`) im direkten Vergleich zu Saxon-HE 12.5 und JDK Xalan**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Abbildung realer Server-/Parallel-Szenarien:**
   - Dagný erzwingt über [`ArchitectureMetricsTest`](file:///home/lars/git/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) 0 `ThreadLocal`s und 0 `synchronized`-Blöcke in `:runtime` und `:compiler` sowie Execution-Isolation via `ScopedValue`.
   - Alle bisherigen 8 JMH-Klassen laufen ausschließlich **single-threaded (`Threads: 1 thread`)**. Die Konkurrenzfähigkeit unter paralleler Last (z. B. 1, 4, 8 Plattform-Threads sowie Batch-Fan-out über `Executors.newVirtualThreadPerTaskExecutor()`) ist bislang ungemessen.
2. **Thread-Safety-Verifikation unter Volllast:**
   - Ein einziges kompiliertes, unveränderliches `CompiledStylesheet` / `Templates` (Dagný vs. Saxon-HE `XsltExecutable` vs. JDK Xalan `Templates`) muss von allen Worker-Threads gleichzeitig ohne Datenkorruption, ohne `NamePool`-Contention und ohne Cache-Thrashing (`WoodstoxFactoryCache`, `XPathRegexCache`) ausgeführt werden.
   - Vergleiche zudem bei Dagný explizit die Verwendung eines geteilten `NamePool` vs. `NamePool.createChildPool()` pro Request/Thread unter dynamischer QName-Allokation.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 500 LOC pro neuer Klasse).
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-CONC`)

1. **Keine Multi-Thread-JMH-Abdeckung:**
   - Alle 51 vorhandenen `@Benchmark`-Methoden messen nur Single-Thread-Durchsatz (`Threads: 1`). Potenzielle Contention-Punkte (z. B. `ConcurrentHashMap`-Zugriffe in `NamePool` bei vielen parallelen Dokumenten mit neuen QNames, `WoodstoxFactoryCache`, `PackageRegistry` oder JVM-Memory-Bandwidth) werden unter Parallelität nicht sichtbar.
2. **Kein Virtual-Thread-Benchmark:**
   - `ScopedValue` ist speziell für tausende leichtgewichtige Virtual Threads ausgelegt (kein `ThreadLocal`-Memory-Leak, schnelle Vererbung/Bindung). Ein Benchmark für parallele Transformationen über `Executors.newVirtualThreadPerTaskExecutor()` gegen Saxon-HE (`Xslt30Transformer`) und JDK Xalan fehlt komplett.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 77.1: `ConcurrentTransformationBenchmark` (Multi-Thread-Skalierung `@Threads(1/4/8)`) (`BENCH-CONC`)
1. **Neue JMH-Klasse `ConcurrentTransformationBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 350 LOC`):**
   - `@BenchmarkMode(Mode.Throughput)` (`ops/s`) und `Mode.AverageTime` (`µs/op`).
   - Geteilter `@State(Scope.Benchmark)` für die unveränderlichen Templates (`CompiledStylesheet`, `DagnyTemplates`, `saxonExecutable`, `jdkTemplates`) und thread-lokale `@State(Scope.Thread)` für per-Thread-Arbeitsdaten / Child-`NamePool` (falls dynamische QNames getestet werden).
   - Vergleiche unter `-t 1`, `-t 4`, `-t 8`:
     - `dagnySharedTemplatesConcurrent`: `DagnyTemplates.newTransformer().transform(...)` (JAXP-Pfad).
     - `dagnyDirectChildPoolConcurrent`: `NamePool.createChildPool()` + `XmlTreeLoader` + `CompiledStylesheet.transform(...)`.
     - `saxonConcurrent`: `saxonExecutable.load30().transform(...)`.
     - `jdkXalanConcurrent`: `jdkTemplates.newTransformer().transform(...)`.
   - Zusätzlich: Szenario mit dynamischen/unterschiedlichen Element-QNames pro Thread, um Child-Overlay-`NamePool`-Skalierung ohne Global-Lock-Contention zu messen.
2. **Smoke-Tests & Commit:**
   - Smoke-Test in `BenchmarkSmokeTest` (inkl. paralleler 8-Thread-Korrektheitsprüfung).
   - Commit: `bench(test-harness): add ConcurrentTransformationBenchmark for multi-threaded scaling vs Saxon and Xalan`

### Schritt 77.2: `VirtualThreadFanOutBenchmark` (Project Loom & `ScopedValue`) (`BENCH-CONC`)
1. **Neue JMH-Klasse `VirtualThreadFanOutBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 280 LOC`):**
   - Misst den Durchsatz eines Batch-Fan-outs von z. B. `256` parallelen Transformationen über `Executors.newVirtualThreadPerTaskExecutor()` pro Benchmark-Operation (`Mode.AverageTime`, `ms/op`):
     - `dagnyVirtualThreads`: `CompiledStylesheet.transform(...)` / `DagnyTemplates` mit `ScopedValue`-Kontext pro Virtual Thread.
     - `saxonVirtualThreads`: `XsltExecutable.load30().transform(...)` über Virtual Threads.
     - `jdkXalanVirtualThreads`: `Templates.newTransformer().transform(...)` über Virtual Threads.
   - Verifiziert, dass `ScopedValue`-Bindung + `WoodstoxFactoryCache` + `XPathRegexCache` auf Virtual Threads ohne Carrier-Thread-Pinning skalieren.
2. **Verifikation & Commit:**
   - Smoke-Test in `BenchmarkSmokeTest` + `./scripts/gradle_compact.py check`.
   - JMH-Lauf: `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 3 -w 1s -i 5 -r 1s -t 8 .*ConcurrentTransformationBenchmark.*"` und `.*VirtualThreadFanOutBenchmark.*`.
   - Commit: `bench(test-harness): add VirtualThreadFanOutBenchmark for Project Loom ScopedValue execution`

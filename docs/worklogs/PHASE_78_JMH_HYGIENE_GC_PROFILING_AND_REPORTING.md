# Session Context: Phase 78 – JMH-Methodik-Bereinigung, GC-Allokations-Profiling & Report-Pipeline (`BENCH-HYG`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 78** der Dagný-Architektur-Roadmap: **Bereinigung methodischer Verzerrungen in [`AxisNavigationBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java#L94-L155), Stabilisierung der JMH-Iterations-/Fork-Konfiguration gegen hohe Konfidenzintervall-Streuung sowie Integration von `-prof gc` (Allokationsrate `gc.alloc.rate.norm`) und strukturiertem JSON-Report-Export in [`test-harness/build.gradle.kts`](file:///home/lars/git/dagny/test-harness/build.gradle.kts#L33-L45)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Eliminierung von Messartefakten in Mikrobenchmarks:**
   - In [`AxisNavigationBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java#L94-L155) erzeugen `dagnyChildCount`, `dagnyFollowingSiblingCount` und `dagnyAttributeCount` pro Aufruf `new AtomicInteger()` und führen atomare CAS-/Increment-Operationen im Lambda aus (`id -> count.incrementAndGet()`), während die DOM-Vergleichsmethoden einen primitiven `int count = 0` bzw. `NamedNodeMap.getLength()` verwenden. Dadurch erschienen `dagnyChildCount` (`1,487 µs` vs. `0,494 µs`) und `dagnyFollowingSiblingCount` (`1,723 µs` vs. `0,406 µs`) unnötig verzerrt.
   - Zudem muss zwischen reiner `NodeStore`-Iteration (direkte primitive Schleife) und `AxisNavigator.iterate(...)` unterschieden und für DOM + Dagný auch `XdmNode`/Saxon-Achsen-Vergleich erwogen bzw. sauber dokumentiert werden.
2. **Reproduzierbare JMH-Defaults & GC-Profiling:**
   - Kurze Läufe (`400ms`/`500ms`) führten in `CompilerLoadingBenchmark` (`± 160 %` CI) und `TemplateDispatchBenchmark.compiledBytecodeTransform` (`± 105 %` CI bei `200` Rules) zu sehr breiten Konfidenzintervallen.
   - [`test-harness/build.gradle.kts`](file:///home/lars/git/dagny/test-harness/build.gradle.kts#L33-L45) soll neben dem Standard-`jmh`-Task einen `jmhAll`- / `jmhGc`-Task (mit `-prof gc`, `-rf json`, `-rff build/reports/jmh/results.json`) bereitstellen, sodass Durchsatz **und** Allokation pro Operation (`B/op`) auf Knopfdruck protokolliert werden.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`) und alle Tests in `test-harness/src/test/java/de/lyca/dagny/benchmark/` müssen grün bleiben.
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-HYG`)

1. **Verzerrung durch `AtomicInteger` in [`AxisNavigationBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java#L75-L155):**
   - `dagnyDescendantCount` (`#L83`), `dagnyChildCount` (`#L96`), `dagnyFollowingSiblingCount` (`#L118`) und `dagnyAttributeCount` (`#L140`) allokieren jeweils `new AtomicInteger()` pro Benchmark-Aufruf.
   - Bei kurzen Operationen wie `dagnyAttributeCount` (`0,022 µs/op` vs. `domAttributeCount` `0,003 µs/op`) und `dagnyChildCount` (`1,487 µs/op` vs. `0,494 µs/op`) dominiert bzw. verfälscht die Allokation + Thread-sichere Inkrementierung neben den `getNextSibling`-Bounds-Checks das Messergebnis.
2. **Hohe Varianz bei komplexeren Benchmarks:**
   - `TemplateDispatchBenchmark.compiledBytecodeTransform` (`27.467 ± 44.728 ns/op` bei `10`, `1.368.400 ± 1.445.624 ns/op` bei `200`) und `CompilerLoadingBenchmark` (`± 65–160 %` CI) zeigen bei nur `1` Fork und kurzen Messfenstern starke JIT-/GC-Streuung; zudem misst `StringWriter`-Allokation Heap-Churn statt reiner Engine-Zeit.
3. **Kein JMH-Allokations- oder Report-Setup in [`test-harness/build.gradle.kts`](file:///home/lars/git/dagny/test-harness/build.gradle.kts#L33-L45):**
   - Aktuell existiert nur ein einzelner `tasks.register<JavaExec>("jmh")` ohne `-prof gc` und ohne JSON-Report-Ausgabe unter `build/reports/jmh/`.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 78.1: Bereinigung von `AxisNavigationBenchmark` & Stabilisierung der Warmup-/Writer-Noise (`BENCH-HYG`)
1. **Refactor [`AxisNavigationBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/AxisNavigationBenchmark.java):**
   - Ersetze `AtomicInteger` durch einen vorab allokierten/wiederverwendbaren `int[] count = new int[1]` im `@State` (oder lokalen nicht-atomaren Zähler / `IntCounter`), sowie ergänze direkte `FlatNodeStore`-Schleifen (`getFirstChild` / `getNextSibling` / `getFirstAttribute` / `getNextAttribute`) neben `AxisNavigator.iterate`, um den reinen `FlatNodeStore`-Zugriff vom `AxisNavigator`-Dispatcher zu trennen.
   - Prüfe, ob `domAttributeCount` (`NamedNodeMap.getLength()`) fair mit `dagnyAttributeCount` verglichen wird oder eine Attribut-Iteration (`attrs.item(i)`) ergänzt werden sollte.
2. **Varianz-Reduktion in `TemplateDispatchBenchmark` & `CompilerLoadingBenchmark`:**
   - Setze `@Fork(2)`, `@Warmup(iterations = 5, time = 1)` und `@Measurement(iterations = 5, time = 1)` als Klassen-Defaults (bei weiterhin überschreibbaren `-wi`/`-i`/`-f`-CLI-Flags) und verwende für reine Transform-Durchsatz-Benchmarks einen vor-dimensionierten/wiederverwendbaren `StringBuilder`/`Writer` im `@State`, wo `StringWriter`-Wachstum nicht explizit mitgemessen werden soll.
3. **Smoke-Tests & Commit:**
   - Verifiziere [`BenchmarkSmokeTest`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java).
   - Commit: `bench(test-harness): remove AtomicInteger noise in AxisNavigationBenchmark and stabilize JMH defaults`

### Schritt 78.2: Gradle-Tasks `jmhGc` / `jmhReport` & Smoke-Test-Vollständigkeit (`BENCH-HYG`)
1. **Erweitere [`test-harness/build.gradle.kts`](file:///home/lars/git/dagny/test-harness/build.gradle.kts#L33-L45):**
   - Ergänze im `jmh`-Task (oder über dedizierte Tasks `jmhGc` und `jmhReport`) Unterstützung für:
     - `-prof gc` (Ausgabe von `gc.alloc.rate.norm` in B/op und `gc.count`).
     - Automatischen JSON-Report-Export nach `layout.buildDirectory.file("reports/jmh/results.json")` (`-rf json -rff ...`, Verzeichnis vorab anlegen).
   - Dokumentiere die neuen Tasks kurz in [`README.md`](file:///home/lars/git/dagny/README.md#L268-L279) und [`docs/architecture_en/10_quality_requirements.md`](file:///home/lars/git/dagny/docs/architecture_en/10_quality_requirements.md#L80-L93) (sowie der deutschen Fassung).
2. **Smoke-Test-Guard:**
   - Stelle sicher, dass jede `@Benchmark`-Klasse in `de.lyca.dagny.benchmark` einen entsprechenden Smoke-Test in [`BenchmarkSmokeTest.java`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java) hat, damit `./scripts/gradle_compact.py check` Compile- und Laufzeit-Funktionsfähigkeit aller Benchmarks dauerhaft absichert.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 3 -w 500ms -i 3 -r 500ms .*TransformationBenchmark.*"`
   - Commit: `build(test-harness): add JMH GC profiling and JSON report generation tasks`

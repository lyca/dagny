# Session Context: Phase 90 – `jmh_summary.py` Median-/Allokations-Diff & `jmhQuickCompare`-Ergonomie (`BENCH-TOOLING`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 90** der Dagný-Architektur-Roadmap: **Feinschliff an der Benchmark-Auswertungs- und Regressions-Pipeline ([`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py), [`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L110-L150), [`VirtualThreadFanOutBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java#L56-L62) und [`StreamingThroughputBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java)) für rauschresistente Allokations-Diffs, schnellere tägliche Vergleichsläufe (`jmhQuickCompare`) und bessere Warmup-Stabilität**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Rauschresistente Performance-Beurteilung (`gc.alloc.rate.norm` + Median):**
   - Auf Laptop-/Boost-Clock-CPUs schwankt die Wanduhrzeit (`scoreError / score` oft > 30 %), während `gc.alloc.rate.norm` (`KiB/op`) mit **< 0,1 % Varianz** deterministisch bleibt.
   - `scripts/jmh_summary.py` muss daher neben dem JMH-Mittelwert auch den **Median** (aus `primaryMetric.rawData`) sowie im Baseline-Vergleich explizit **`Δ Alloc`** (`KiB/op`-Veränderung in %) ausweisen.
2. **Kein blindes `Δ Baseline: -` bei neuen Best-Varianten:**
   - Wenn im Szenario-Überblick (`Cross-Engine Comparison`) eine neu hinzugekommene Dagný-Variante gewinnt (z. B. `dagnyDirectOverlayPoolConcurrent` oder `dagnyFullCompileSharedBasePool`), die in der älteren Baseline noch nicht existierte, soll `jmh_summary.py` auf die beste Dagný-Variante desselben Szenarios aus der Baseline zurückfallen (mit Kennzeichnung), statt `-` auszugeben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`) und Verifikation von `scripts/jmh_summary.py` gegen echte JMH-JSON-Dateien.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-TOOLING`)

1. **[`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py):**
   - Zeigt im Baseline-Diff bislang nur das Zeit-/Durchsatz-Delta (`Δ Baseline`), **nicht** das extrem rauschfreie Allokations-Delta (`Δ Alloc`) und keinen Median aus `rawData`.
   - Bei neuen Best-Varianten in `Cross-Engine Comparison` (wie `dagnyFullCompileSharedBasePool` bei `templateCount=100` oder `dagnyDirectOverlayPoolConcurrent`) erschien `Δ Baseline: -`, obwohl für dasselbe Szenario Baseline-Werte existierten.
   - Für `StreamingThroughputBenchmark` fehlt eine `MB/s`-Durchsatz-Umrechnung bzw. Einordnung von Live-Heap vs. Gesamt-Allokation.
2. **[`VirtualThreadFanOutBenchmark.java#L59-L61`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java#L59-L61):**
   - Steht auf `@Warmup(iterations = 5, time = 1)`; im Messlauf zeigte `dagnyJaxpVirtualThreads` bei kürzerem Warmup noch spürbare C2-Konvergenz über die Messiterationen (`32,5 → 27,2 → 25,0 → 19,4 → 8,6 ms`). Erhöhung auf `@Warmup(iterations = 6, time = 1)` analog `ConcurrentTransformationBenchmark` verbessert die Stabilität.
3. **Laufzeit von `jmhCompare` in [`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L110-L141):**
   - `jmhCompare` umfasst mit `@Fork(2)` und allen Parametern ~78 Kombinationen (~25–30 min); für schnelle tägliche Entwicklungs-Checks fehlt ein kuratierter 5-Minuten-Task `jmhQuickCompare` (z. B. `-f 1 -wi 4 -w 500ms -i 5 -r 500ms`, repräsentative Parameter `bookCount=1000`, `templateCount=100`, `elementCount=100000` ohne doppelte Diagnose-Varianten).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 90.1: Erweiterung von `scripts/jmh_summary.py` um Median, `Δ Alloc` & Szenario-Fallback (`BENCH-TOOLING`)
1. **[`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py):**
   - Berechne aus `primaryMetric.rawData` (über alle Forks abgeflacht) den **Median** je Benchmark-Eintrag und ergänze eine kompakte Spalte oder Darstellung in `Detailed Results` (optional per `--show-median` oder standardmäßig bei `CI > 25 %`).
   - Ergänze im Baseline-Vergleich (sowohl in `Cross-Engine Comparison` als auch in `Detailed Results`) die Spalte **`Δ Alloc`** (prozentuale Veränderung von `gc.alloc.rate.norm`, z. B. `-77.8% (less)` / `+12.0% (more)`).
   - Fallback in `Cross-Engine Comparison`: Wenn die beste aktuelle Dagný-Methode keinen 1:1-Key in der Baseline hat, vergleiche gegen `pick_primary_engine_entry(baseline_scenario_entries, "Dagný")` (markiert mit `~`, z. B. `-58.1% (faster)~`).
   - Ergänze optionales CLI-Flag `--fail-on-alloc-regression <pct>` (Exit-Code 1, wenn eine Dagný-Methode > `<pct>` % mehr `B/op` allokiert als in der Baseline — ideales deterministisches CI-Gate unabhängig von CPU-Takt-Schwankungen!).
2. **Verifikation & Commit:**
   - Teste `python3 -u scripts/jmh_summary.py` im Einzel- und Baseline-Diff-Modus (inkl. `--fail-on-alloc-regression`) gegen bestehende JMH-JSON-Dateien.
   - Commit: `chore(benchmark): add median, allocation delta, scenario fallback, and alloc regression gate to jmh_summary.py`

### Schritt 90.2: Warmup-Angleichung, `jmhQuickCompare`-Task & Streaming-Peak-Heap-Dokumentation (`BENCH-TOOLING`)
1. **[`VirtualThreadFanOutBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/VirtualThreadFanOutBenchmark.java#L56-L62):**
   - Setze `@Warmup(iterations = 6, time = 1)` analog zu `ConcurrentTransformationBenchmark`.
2. **[`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L110-L150):**
   - Ergänze `tasks.register<JavaExec>("jmhQuickCompare")` (schreibt nach `build/reports/jmh/quick-compare.json`, `-prof gc`, repräsentative Parameter `bookCount=1000`, `templateCount=100`, `elementCount=100000`, Fokus auf die zentralen Prozessor-Vergleiche) für schnelle 3–5-Minuten-Checks während der Entwicklung.
   - Dokumentiere `jmhQuickCompare` und `scripts/jmh_summary.py` kurz in [`README.md`](file:///projects/dagny/README.md) (im JMH-Abschnitt).
3. **[`StreamingThroughputBenchmark.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/StreamingThroughputBenchmark.java):**
   - Dokumentiere im Klassen-Javadoc klar den Unterschied zwischen Gesamt-Allokationsrate (`gc.alloc.rate.norm` in `-prof gc`) und konstantem Peak-Live-Heap (`StreamingLargeFileMemoryIntegrationTest` unter `-Xmx64m`), sodass Benchmark-Berichte die Streaming-Kennzahlen korrekt einordnen.
4. **Tests & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `build(test-harness): add jmhQuickCompare task and align VirtualThreadFanOutBenchmark warmup`

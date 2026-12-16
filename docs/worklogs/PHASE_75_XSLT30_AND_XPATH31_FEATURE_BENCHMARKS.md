# Session Context: Phase 75 – XSLT-3.0- & XPath-3.1-Feature-Benchmarks gegen Saxon-HE (`BENCH-XSLT3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 75** der Dagný-Architektur-Roadmap: **Ausbau der JMH-Suite um realistische XSLT-3.0- und XPath-3.1-Feature-Workloads (Streaming, Maps/Arrays/HOF, JSON, Gruppierung/Regex/`xsl:iterate`, komplexe Pattern-Matches & `xsl:copy-of`) im direkten Vergleich zu Saxon-HE 12.5**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Keine Micro-Spielzeug-only-Abdeckung:**
   - [`TransformationBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java#L65-L79) deckt bislang ausschließlich ein 2-Template-XSLT-1.0-Muster (`match="book"`, `xsl:value-of`, AVT) ab.
   - Die neuen JMH-Suiten müssen die Kern-Optimierungen von Dagný aus den Phasen 44–73 (StAX-Streaming, persistent 32-way HAMT/Trie `MapItem`/`ArrayItem`, direktes `JsonToXmlConverter` ohne Re-Parsing, Hash-indiziertes `xsl:for-each-group`, `XPathRegexCache`, iterative `xsl:copy-of` & UCA-Sortierung) messbar machen.
2. **Faire, reproduzierbare Vergleichbarkeit mit Saxon-HE 12.5:**
   - Jede Benchmark-Klasse nutzt für Dagný und Saxon-HE identische Eingabedaten, identische Stylesheets (mit `version="3.0"`) und identische Output-Ziele (`StringWriter` bzw. `OutputStream`/`NullWriter` bei großen Streaming-Inputs).
   - Hinweis zu Saxon-HE: Saxon-HE 12.5 unterstützt kein XSLT-3.0-Streaming (`streamable="yes"` erfordert Saxon-EE); Streaming-Benchmarks vergleichen daher Dagný `streamable="yes"` (StAX-Pipeline) gegen Dagný In-Memory-Materialisierung und gegen Saxon-HE In-Memory-Transformation (bis zu mittleren Dokumentgrößen, bei denen beide im Heap laufen) sowie dokumentieren explizit den Speichervorteil.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 500 LOC pro neuer Benchmark-Klasse) und [`BenchmarkSmokeTest`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java).
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-XSLT3`)

1. **Fehlende XSLT-3.0-/XPath-3.1-Workloads in `de.lyca.dagny.benchmark`:**
   - Von den 8 bestehenden JMH-Klassen testet nur `TransformationBenchmark` tatsächliche XSLT-Ausführung; Streaming, Maps/Arrays/HOF, JSON, `xsl:for-each-group`, `xsl:analyze-string`, `xsl:iterate`, UCA-`xsl:sort`, `xsl:copy-of` und `xsl:key` haben zwar Konformitäts- und Unit-Tests, aber **keinen einzigen JMH-Durchsatzvergleich** gegen Saxon-HE 12.5.
2. **Streaming nur als OOM-Negativkontrolle abgesichert:**
   - [`StreamingLargeFileMemoryIntegrationTest`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java#L28-L72) und [`StreamingLargeFileRunner`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileRunner.java#L48-L89) prüfen ausschließlich das Überleben eines > 100-MB-Streams unter `-Xmx64m`, messen aber weder `MB/s` noch Latenz bei `xsl:source-document streamable="yes"`, `xsl:accumulator` oder `xsl:merge`.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 75.1: `Xslt30FeatureBenchmark` (Maps, Arrays, HOF, JSON, Grouping, Regex, Sort, Copy-of) (`BENCH-XSLT3`)
1. **Neue JMH-Klasse `Xslt30FeatureBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 450 LOC`):**
   - Benchmark-Szenarien (jeweils `dagny*` vs. `saxon*` auf vor-geparstem Eingabebaum bzw. String-Input):
     - **XDM 3.1 Maps/Arrays/HOF:** Aufbau & Aggregation mit `map:merge`, `array:for-each`, `fn:fold-left`, `fn:filter` über 1.000 Datensätze.
     - **JSON-Pipeline:** `fn:parse-json` + `fn:json-to-xml` + Transformation (testet Phase 70 direktes `FlatNodeStore`-Building ohne XML-Re-Parsing).
     - **Hash-Gruppierung & `xsl:iterate`:** `xsl:for-each-group group-by="..."` über 2.000 Elemente mit mehreren 100 Gruppen sowie `xsl:iterate` mit Akkumulator-Parametern.
     - **Regex & Text:** `xsl:analyze-string` / `fn:tokenize` über 500 Log-Zeilen (verifiziert `XPathRegexCache`).
     - **Deep Copy & UCA-Sortierung:** `xsl:copy-of` auf tiefem Teilbaum + `xsl:sort` mit UCA-Collation.
2. **Smoke-Tests & Commit:**
   - Smoke-Tests in `BenchmarkSmokeTest` (Output-Äquivalenz zwischen Dagný und Saxon-HE prüfen).
   - Commit: `bench(test-harness): add Xslt30FeatureBenchmark comparing XDM 3.1, JSON, grouping, and regex vs Saxon-HE`

### Schritt 75.2: `StreamingThroughputBenchmark` (`streamable="yes"` & `xsl:accumulator`) (`BENCH-XSLT3`)
1. **Neue JMH-Klasse `StreamingThroughputBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 300 LOC`):**
   - `@Param({"10000", "100000"})` Elemente (`~1,5 MB` / `~15 MB` XML im temporären File/Byte-Array im `@Setup` erzeugt).
   - Vergleiche:
     - `dagnyStreamingMode` (`xsl:mode streamable="yes"` bzw. `xsl:source-document streamable="yes"` mit `xsl:accumulator` + selektivem `xsl:copy-of`).
     - `dagnyInMemoryMode` (identische Logik ohne `streamable="yes"`, nutzt `FlatNodeStore` bzw. ab 10 MB `MemorySegmentNodeStore`).
     - `saxonInMemoryMode` (gleiches Stylesheet ohne `streamable="yes"` auf Saxon-HE 12.5, als Durchsatz-Referenz).
2. **Smoke-Tests & Commit:**
   - Smoke-Test in `BenchmarkSmokeTest` (identisches Aggregat-Ergebnis über alle drei Pfade verifizieren).
   - Commit: `bench(test-harness): add StreamingThroughputBenchmark for streamable XSLT 3.0 pipelines`

### Schritt 75.3: `PatternAndKeyDispatchBenchmark` (Prädikate, Modi, `xsl:key`) (`BENCH-XSLT3`)
1. **Neue JMH-Klasse `PatternAndKeyDispatchBenchmark` in `test-harness/src/main/java/de/lyca/dagny/benchmark/` (`<= 300 LOC`):**
   - Erweitert das einfache `node_i`-Match-Szenario von [`TemplateDispatchBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TemplateDispatchBenchmark.java#L106-L122) um:
     - Komplexe Pattern mit Attribut-/Positional-Prädikaten (`book[@lang='de' and price > 20]`), Union-Patterns (`a | b | c`), mehrere `xsl:mode`-Modi und `xsl:next-match`.
     - `xsl:key` + `key(...)`-Lookups über 5.000 Elemente (verifiziert Lazy-Indexing aus Phase 55/61) im Vergleich zu Saxon-HE 12.5.
2. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check` und gezielter JMH-Lauf auf alle drei neuen Klassen.
   - Commit: `bench(test-harness): add PatternAndKeyDispatchBenchmark for complex match patterns and xsl:key`

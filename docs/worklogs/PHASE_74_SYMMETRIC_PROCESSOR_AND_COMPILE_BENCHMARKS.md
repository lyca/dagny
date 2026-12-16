# Session Context: Phase 74 – Symmetrische Prozessor- & Compile-Zeit-Benchmarks gegen JDK Xalan und Saxon-HE (`BENCH-SYM1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 74** der Dagný-Architektur-Roadmap: **Herstellung echter methodischer Symmetrie in [`TransformationBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java#L43-L120) sowie Ergänzung vollständiger Stylesheet-Compile-Benchmarks in [`CompilerLoadingBenchmark`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java#L44-L174) im direkten Vergleich zwischen Dagný, JDK Xalan und Saxon-HE 12.5**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Saubere Trennung der Messachsen (kein Äpfel-mit-Birnen-Vergleich):**
   - **Achse A (In-Memory-Transformation ohne XML-Parsing):** Vorab geparstes Dokumentmodell → Transformation → Serialisierung (`CompiledStylesheet.transform(FlatNodeStore, ...)` vs. Saxon-HE `Xslt30Transformer.applyTemplates(XdmNode, Serializer)`).
   - **Achse B (End-to-End inkl. XML-Parsing & JAXP-API):** Roher XML-`String` (`StreamSource`) → vollständige Transformation → `StreamResult` (`DagnyTransformerFactory` JAXP-Drop-in + direkter `XmlTreeLoader`-Pfad vs. JDK Xalan `Templates` vs. Saxon-HE `XsltExecutable`).
   - **Achse C (Vollständige Stylesheet-Kompilierung):** `XsltLoader` + `BytecodeCompiler.compile(Stylesheet)` (inkl. Hidden-Class-Synthese via JEP 484) vs. Saxon-HE `XsltCompiler.compile(...)` vs. JDK Xalan `TransformerFactory.newTemplates(...)`.
2. **Funktionale Äquivalenz vor Performance-Messung:**
   - Alle verglichenen Methoden müssen in [`BenchmarkSmokeTest`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java#L82-L99) strukturell äquivalente HTML/XML-Ausgaben liefern und gegen unerwartete Exceptions oder Fallback-Pfade (`strictBytecodeOnly`) abgesichert sein.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` und `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 5 -w 1s -i 5 -r 1s .*(TransformationBenchmark|CompilerLoadingBenchmark).*"` müssen grün laufen.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; Checkstyle (`maxWarnings = 0`); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`BENCH-SYM1`)

1. **Methodische Asymmetrie in [`TransformationBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java#L96-L119):**
   - `dagnyDirectBytecodeTransform()` (`229,271 ± 27,022 µs/op`) transformiert einen **bereits im `@Setup` erzeugten `FlatNodeStore`** (`dagnyStore`) ohne XML-Parsing und ohne JAXP-Wrapper.
   - `jdkTransformerTransform()` (`513,851 ± 125,171 µs/op`) und `saxonTransformerTransform()` (`674,802 ± 441,266 µs/op`) übergeben pro Iteration `new StreamSource(new StringReader(xmlPayload))` und messen damit **XML-Parsing + Wrapper + Transformation + Serialisierung** gemeinsam.
   - Dagný über die Standard-JAXP-Schnittstelle ([`DagnyTransformerFactory`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L47)) sowie Saxon-HE auf vorab aufgebautem `XdmNode` werden gar nicht gemessen.
2. **Fehlende End-to-End-Kompilierungszeit in [`CompilerLoadingBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java#L156-L174):**
   - `modernXsltLoader()` (`21,6 ms` / `102,2 ms` / `273,6 ms` bei `20` / `100` / `300` Templates) misst nur das XML-/XPath-Parsing (`XsltLoader`), **nicht** die nachgelagerte JEP-484-Bytecode-Synthese (`BytecodeCompiler.compile`) und **nicht** die Vergleichszeiten von Saxon-HE (`XsltCompiler.compile`) oder JDK Xalan (`TransformerFactory.newTemplates`).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 74.1: Symmetrische In-Memory- & End-to-End-Messung in `TransformationBenchmark` (`BENCH-SYM1`)
1. **Erweitere [`TransformationBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/TransformationBenchmark.java):**
   - **In-Memory-Setup:** Ergänze ein im `@Setup` vorab aufgebautes `XdmNode saxonDocument` (`saxonProcessor.newDocumentBuilder().build(...)`).
   - **Benchmarks trennen / ergänzen:**
     - `dagnyInMemoryBytecodeTransform`: `dagnyCompiled.transform(dagnyStore, new XmlSerializer(writer))` (vor-geparst).
     - `saxonInMemoryTransform`: `Xslt30Transformer` auf dem vor-geparsten `saxonDocument` (`setInitialContextNode` / `applyTemplates(saxonDocument, out)`).
     - `dagnyDirectEndToEndTransform`: `new XmlTreeLoader(namePool).load(new StringReader(xmlPayload), dagnyCompiled.getWhitespaceFilter())` + `dagnyCompiled.transform(...)` (End-to-End ohne JAXP).
     - `dagnyJaxpEndToEndTransform`: `dagnyTemplates.newTransformer().transform(new StreamSource(new StringReader(xmlPayload)), new StreamResult(writer))` (JAXP-Drop-in gegen `jdkTransformerTransform` und `saxonTransformerTransform`).
   - Füge `@Param({"100", "1000"})` (`bookCount`) hinzu, um kleine vs. mittlere Dokumentgrößen abzubilden.
2. **Smoke-Tests & Verifikation:**
   - Aktualisiere [`BenchmarkSmokeTest.testTransformationBenchmark`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java#L82-L99) für alle neuen Benchmark-Methoden inkl. Gleichheitsprüfung der Ausgabestruktur.
   - `./scripts/gradle_compact.py :test-harness:test` und `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 5 -w 1s -i 5 -r 1s .*TransformationBenchmark.*"`.
   - Commit: `bench(test-harness): make TransformationBenchmark symmetric across in-memory and JAXP end-to-end paths`

### Schritt 74.2: Vollständiger Stylesheet-Compile-Vergleich in `CompilerLoadingBenchmark` (`BENCH-SYM1`)
1. **Erweitere [`CompilerLoadingBenchmark.java`](file:///home/lars/git/dagny/test-harness/src/main/java/de/lyca/dagny/benchmark/CompilerLoadingBenchmark.java):**
   - Ergänze die vollständige Stylesheet-Kompilierzeit für `20` / `100` / `300` Templates:
     - `dagnyFullCompile`: `NamePool.getDefault().createChildPool()` → `XsltLoader.load(...)` → `BytecodeCompiler.compile(stylesheet)`.
     - `dagnyJaxpNewTemplates`: `DagnyTransformerFactory.newTemplates(new StreamSource(new StringReader(xsltContent)))`.
     - `saxonCompile`: `saxonProcessor.newXsltCompiler().compile(new StreamSource(new StringReader(xsltContent)))`.
     - `jdkXalanCompile`: `jdkTransformerFactory.newTemplates(new StreamSource(new StringReader(xsltContent)))` (Hinweis: falls XSL-3.0-Attribute in `xsltContent` für Xalan nicht kompatibel sind, ein sauberes XSLT-1.0-kompatibles Stylesheet-Varianten-Flag oder getrennte XSLT-1.0-Compile-Methode bereitstellen).
2. **Smoke-Tests & Verifikation:**
   - Erweitere [`BenchmarkSmokeTest.testCompilerLoadingBenchmark`](file:///home/lars/git/dagny/test-harness/src/test/java/de/lyca/dagny/benchmark/BenchmarkSmokeTest.java#L154-L169).
   - `./scripts/gradle_compact.py check` und `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 5 -w 1s -i 5 -r 1s .*CompilerLoadingBenchmark.*"`.
   - Commit: `bench(test-harness): benchmark full stylesheet compilation against Saxon-HE and JDK Xalan`

# Session Context: Phase 95 – Unit-Test-Ausbau für Streaming-Analyse & Streaming-Runtime (`TEST-STREAM`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 95** der Dagný-Architektur-Roadmap: **Schließung der größten schnellen Unit-Test-Abdeckungslücke im Projekt im Bereich XSLT-3.0-Streaming (`de.lyca.dagny.compiler.streaming` aktuell `35,5 %` Line / `23,0 %` Branch; `de.lyca.dagny.runtime.streaming` `58,2 %` Line / `38,7 %` Branch; `XPathStreamedPathEvaluator` `18,2 %` Line) durch gezielte, schnelle JUnit-5-Tests für Streamability-Analyse, Path-Navigation und StAX-Cursor-Edge-Cases**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Echte Verhaltens- und Edge-Case-Tests (kein künstliches Coverage-Padding):**
   - Teste echte XSLT-3.0-§19-Streamability-Regeln (Postures: `grounded`, `striding`, `crawling`, `climbing`, `roaming`; Sweeps: `motionless`, `consuming`, `free-ranging`), `XTSE3430`-Ablehnungen, `streamability="..."`-Funktionen (`absorbing`, `inspection`, `filter`, `shallow-descent`, `deep-descent`, `ascent`, `unclassified`) und Streaming-Runtime-Pfade (`copy-of`, `snapshot`, `accumulator-before`/`after`, `xsl:iterate` + `xsl:break`, `skipSubtree`, DTD-/Entity-Security).
   - Falls Tests echte Bugs oder ungenaue Fehlercodes aufdecken, dokumentiere und fixe sie sauber im selben Commit (oder klar getrennt) mit Regressions-Assertion!
2. **Schnelle Ausführung:** Alle neuen Tests müssen als schnelle Unit-Tests (`< 2 s` gesamt) in `:compiler:test` bzw. `:runtime:test` laufen, damit Regressionen sofort bei `./scripts/gradle_compact.py test` auffallen (nicht erst im langen `w3cTest`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `jacocoAggregatedReport`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 500 LOC pro neuer Testklasse).
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`TEST-STREAM`)

1. **Aggregierte JaCoCo-Coverage im Streaming-Stack:**
   - [`de.lyca.dagny.compiler.streaming`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming): **35,5 % Line** (`738 / 2.079`, `1.341` missed), **23,0 % Branch**:
     - `XPathStreamabilityAnalyzer`: **26,4 % Line** (`376/511` missed), **17,4 % Branch** (`755/914` missed)
     - `StreamabilityChecker`: **41,6 % Line** (`301/515` missed), **28,5 % Branch**
     - `StreamingPathNavigator`: **21,0 % Line** (`245/310` missed), **14,3 % Branch**
     - `StreamabilityAstWalkers`: **35,7 % Line** (`173/269` missed)
     - `FunctionStreamabilityAnalyzer`: **33,9 % Line** (`162/245` missed)
   - [`XPathStreamedPathEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStreamedPathEvaluator.java): **18,2 % Line** (`261/319` missed), **10,7 % Branch**.
   - [`de.lyca.dagny.runtime.streaming`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming): **58,2 % Line** (`843 / 1.449`, `606` missed), **38,7 % Branch**:
     - `StaxStreamCursor`: **59,1 % Line** (`163/399` missed), **36,6 % Branch**.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 95.1: Unit-Tests für Statische Streamability-Analyse (`compiler.streaming`) (`TEST-STREAM`)
1. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/compiler/streaming/XPathStreamabilityAnalyzerTest.java` (≤ 450 LOC):**
   - Teste systematisch alle XPath-3.1-Konstrukte durch `XPathStreamabilityAnalyzer` & `StreamabilityAstWalkers`:
     - Alle Achsen (`child`, `descendant`, `attribute`, `self`, `parent`, `ancestor`, `ancestor-or-self`, `following-sibling` → `roaming`, `preceding-sibling` → `roaming`, `namespace`).
     - Prädikate (motionless `[@id='1']`, consuming `[child='x']`, positionell `[1]`/`[last()]`), `for`/`let`/Quantoren, `if`/`then`/`else`, `union`/`intersect`/`except`, `SimpleMapExpr` (`!`), Filter, Cast/InstanceOf, `copy-of(.)`/`snapshot(.)`/`head(.)`/`tail(.)`/`count(.)`/`exists(.)`/`string(.)`/`data(.)` sowie Mehrfach-Consuming-Erkennung (`(a, b)` → `free-ranging`!).
2. **Erweitere [`StreamabilityCheckerTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/streaming/StreamabilityCheckerTest.java) & neue `FunctionStreamabilityAnalyzerTest.java` (≤ 400 LOC):**
   - Decke alle `streamability`-Kategorien auf `xsl:function` (`absorbing`, `inspection`, `filter`, `shallow-descent`, `deep-descent`, `ascent`, `unclassified`, inkl. `XTSE3430`-Verletzungen).
   - Decke `xsl:mode streamable="yes"`, `xsl:source-document streamable="yes"`, `xsl:fork`, `xsl:merge`, `xsl:iterate`, `xsl:accumulator streamable="yes"` (pre-/post-descent, `phase="start|end"`, ungültige consuming Regeln → `XTSE3430`) und `StreamingFallbackPolicy` ab.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :compiler:test --tests "*Stream*"`
   - `./scripts/gradle_compact.py check`
   - Commit: `test(compiler): add comprehensive unit tests for XPath/function streamability analyzers and checker`

### Schritt 95.2: Unit-Tests für `StreamingPathNavigator`, `XPathStreamedPathEvaluator` & `StaxStreamCursor` (`TEST-STREAM`)
1. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/compiler/streaming/StreamingPathNavigatorAndEvaluatorTest.java` (≤ 450 LOC):**
   - Teste `StreamingPathNavigator` und `XPathStreamedPathEvaluator` End-to-End über `StaxStreamCursor` + `StreamContext`:
     - Mehrstufige Vorwärts-Pfade (`catalog/section/item`), Descendant-Pfade (`//item`), Wildcards (`*`, `ns:*`, `*:local`), Kind-Tests (`node()`, `text()`, `comment()`, `processing-instruction()`), Attribut- und Ancestor-Zugriffe (`@id`, `../@name`, `ancestor::section/@id`), Prädikate auf gestreamten Knoten, `copy-of(.)`, `snapshot(.)`, `outermost`/`innermost` sowie verschachtelte `xsl:for-each` / `xsl:apply-templates` / `xsl:iterate` + `xsl:break`.
2. **Erweitere `runtime/src/test/java/de/lyca/dagny/runtime/streaming/` (`StaxStreamCursorTest` / `StreamingSourceRuntimeTest`, ≤ 350 LOC):**
   - Teste `StaxStreamCursor`-Edge-Cases: `skipSubtree` bei beliebiger Tiefe, Prolog-Kommentare/PIs vor Root-Element (`deferredProlog`), `xml:space="preserve"` + `WhitespaceFilter`, `reset()` auf Dateibasis, `isStreamAvailable` (gültige Datei, fehlende Datei, blockiertes Protokoll durch `XmlSecurityPolicy`, Fragment-Identifier `#id`), DTD-/External-Entity-Ablehnung (`XmlSecurityPolicy`), sowie `StreamMaterializer` (`materializeSnapshotNode`, `materializeDocument`, `streamDocumentToSerializer`).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport` (Ziel: `compiler.streaming` ≥ 65 % Line, `runtime.streaming` ≥ 78 % Line).
   - `./scripts/gradle_compact.py check`
   - Commit: `test(runtime,compiler): expand streaming path navigation, streamed evaluator, and StaxStreamCursor unit tests`

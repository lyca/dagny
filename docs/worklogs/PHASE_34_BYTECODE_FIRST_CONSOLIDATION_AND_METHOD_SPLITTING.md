# Session Context: Phase 34 – Bytecode-First-Konsolidierung & Method-Splitting-Härtung (R-03)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 34** der Dagny-Architektur-Roadmap: **Minimierung der verbleibenden AST-Interpreter-Fallbacks (`Controller.evalSequence` / `PatternMatcherBridge`) zugunsten direkter JEP-484-Bytecode-Emission sowie Härtung des Method-Splittings gegen monolithische Einzel-Instruktionen (Risiko R-03 aus [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md))**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
3. **Keine Code-Duplikation:** Gemeinsame Laufzeit-Logik gehört in schlanke statische Helper-Methoden in `:runtime`, die vom generierten Bytecode direkt per `invokestatic` aufgerufen werden.
4. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (34.1, 34.2) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Technische Schulden laut `11_risks_and_technical_debt.md`

In [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) sind zwei eng verwandte Codegen-Punkte dokumentiert:
1. **R-03 (Monolithische Einzel-Instruktionen beim Method-Splitting):**
   - `InstructionChunker` und `ChunkManager` splitten Sequenzen von XSLT-Instruktionen an der 8.000-Byte-Schranke (`BytecodeSizeEstimator`).
   - Wenn jedoch **eine einzelne** XSLT-Instruktion sehr groß ist – z. B. ein `<xsl:choose>` mit 150 `<xsl:when>`-Zweigen, ein sehr großes `<xsl:map>`/`<xsl:element>` oder ein extrem tiefer XPath-Ausdruck (z. B. hunderte verkettete Sequenz-/String-Konkatenationen) –, wird diese Einzel-Instruktion aktuell noch als ein einziger Block in eine Methode emittiert.
2. **Restanteile von AST-Fallback-Evaluation (`CompilerRuntimeBridge` / `Controller.evalSequence`):**
   - Für bestimmte komplexe XPath-Teilausdrücke (z. B. `InlineFunctionExpr` in `XPathBytecodeCompiler.canEmitDirect()`, spezielle `FormatRuntime`-/Sort-/Grouping-Ausdrücke oder komplexe Pattern-Prädikate) legt der Compiler noch das AST-Objekt im Stylesheet-Konstantenpool ab und ruft zur Laufzeit `controller.evalSequence(...)` auf.
   - Zwar ist der Interpreter für `xsl:evaluate` (dynamische XPath-Strings zur Laufzeit) zwingend erforderlich, für statisch bekannte Stylesheet-Ausdrücke sollte die direkte Bytecode-Abdeckung (`canEmitDirect`) jedoch maximiert werden.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 34.1: Sub-Instruction Chunking für große `xsl:choose`-Kaskaden & Tiefe XPath-Ausdrücke (R-03)
1. **Splitting großer `<xsl:choose>`-Instruktionen:**
   - Erweitere `InstructionChunker` / `ControlFlowCompiler`, sodass ein `<xsl:choose>`, dessen geschätzte Gesamtgröße `BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE` überschreitet, seine `<xsl:when>`-Zweige automatisch in ausgelagerte `chunk_N`-Hilfsmethoden (oder Gruppen von Zweigen) aufteilt.
2. **Sub-Expression-Outlining im `XPathBytecodeCompiler`:**
   - Prüfe die AST-Tiefe bzw. geschätzte Bytecode-Größe vor der direkten Inlining-Emission eines XPath-Ausdrucks (`XPathBytecodeCompiler`): Überschreitet ein einzelner XPath-AST (z. B. ein `SequenceConstructorExpr` oder eine binäre Kette mit $> 200$ Knoten) eine sichere Bytecode-Schwelle, lagere Teilbäume in eigene synthetisierte Hilfsmethoden aus (oder falle kontrolliert auf konstantenpool-gestützte Auswertung zurück), damit niemals das 64-KB-Limit einer JVM-Methode gerissen werden kann.
3. **Unit-Test (`LargeStylesheetMethodLimitTest`):**
   - Ergänze einen Regressionstest mit einem einzigen `<xsl:choose>` mit 300 `<xsl:when>`-Zweigen sowie einem extrem großen XPath-Sequenzkonstruktor, der verifiziert, dass das generierte Class-File valide bleibt und kein `ClassFormatError` / `IndexOutOfBoundsException` in `java.lang.classfile` auftritt.
4. **Commit:** `feat(codegen): add sub-instruction method splitting for large xsl:choose cascades and deep XPath expressions`

### Schritt 34.2: Ausbau der direkten XPath- & Pattern-Bytecode-Abdeckung (`canEmitDirect`)
1. **Analyse und Erweiterung von `XPathBytecodeCompiler.canEmitDirect()`:**
   - Prüfe alle verbleibenden Fälle, in denen `XPathBytecodeCompiler.canEmitDirect(XPathNode)` aktuell `false` liefert (z. B. `InlineFunctionExpr` mit freien Variablen/Fokus-Isolation via `XPathHofBytecodeCompiler`, verbleibende Achsen/Filter in `XPathPathBytecodeCompiler` und `XPathFilterBytecodeCompiler`), und kompiliere diese direkt in JVM-Bytecode bzw. Methodenreferenzen.
2. **Direkte Bytecode-Lambdas/Callbacks für `GroupingRuntime` und `FormatRuntime`:**
   - Prüfe die verbleibenden `evalSequenceWithFocus`-Aufrufe in `GroupingRuntime` (`group-by`, `group-adjacent`, `xsl:sort`) und `FormatRuntime` (`xsl:number`), und ersetze AST-Fallbacks soweit möglich durch vorkompilierte Bytecode-Ausdrücke.
3. **Verifikation & Dokumentations-Update:**
   - Führe `./scripts/gradle_compact.py check` (inkl. `XPathBytecodeEquivalenceTest`, `w3cTest`, `qt3Test`) aus.
   - Aktualisiere Risiko **R-03** und den Punkt **Restanteile von AST-Fallback-Evaluation** in [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md).
4. **Commit:** `refactor(codegen,runtime): expand direct XPath bytecode emission and update technical debt documentation`

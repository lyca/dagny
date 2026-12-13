# Session Context: Phase 64 – Bytecode-AVTs in `AttributeSetDefinition` & vollständige `strictBytecodeOnly`-Guards (`MEDIUM-ARCH1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 64** der Dagny-Architektur-Roadmap: **Schließung der verbleibenden stillen AST-Interpreter-Schlupflöcher in [`ControllerEvaluationHelper.evaluateAvt`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L225-L257) und [`ControllerEvaluationHelper.matchesPattern`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L182-L223) unter `strictBytecodeOnly`, sowie Kompilierung der dynamischen AVTs (`name`, `namespace`, `separator`) in [`AttributeSetDefinition`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/AttributeSetDefinition.java#L48-L97) in echten JVM-Bytecode**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Kein stiller AST-Fallback im `strictBytecodeOnly`-Modus:** Wenn `ctrl.isStrictBytecodeOnly() && !ctrl.dynamicEvaluation()` aktiv ist, muss **jeder** Aufruf eines AST-Interpreters — egal ob `XPathEvaluator.eval`, `AstAvtEvaluator` oder `PatternMatcher` — deterministisch eine `IllegalStateException` werfen, damit `StrictBytecodeAuditTest` echte 100-%-Abdeckung garantiert.
2. **Echte Bytecode-Kompilierung statt Workarounds:** Dynamische AVTs in `<xsl:attribute-set>` (`name="{...}"`, `namespace="{...}"`, `separator="{...}"`) werden zur Compile-Zeit über den regulären AVT-/XPath-Bytecode-Compiler zu kompilierten Methoden übersetzt (keine `AstAvtEvaluator`-Ausführung zur Laufzeit!).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. `StrictBytecodeAuditTest` sowie W3C `attribute-set`, `for-each-group`, `number`, `result-document`) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-ARCH1`)

1. **`ControllerEvaluationHelper.evaluateAvt` & `matchesPattern` ignorieren `strictBytecodeOnly`:**
   - [`ControllerEvaluationHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L203-L257):
     - `evaluateAvt` (`#L239-L242`, `#L252-L255`) ruft direkt `ctrl.avtEvaluator().evaluate(...)` → [`AstAvtEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstAvtEvaluator.java#L24-L62) → `XPathEvaluator.eval` auf (und parst bei `String`-AVTs sogar per `AttributeValueTemplate.parse` neu!), ohne `ctrl.isStrictBytecodeOnly()` zu prüfen.
     - `matchesPattern` (`#L203-L208`, `#L216-L222`) fällt bei `current != null`, fehlendem `CompiledPatternRef` oder Non-Node-`Item` (z. B. `xsl:for-each-group group-starting-with` auf atomaren Sequenzen) lautlos auf `PatternMatcherBridge` (AST-Interpreter) zurück, ebenfalls ohne `strictBytecodeOnly`-Check.
2. **`AttributeSetDefinition.apply` interpretiert AVTs zur Laufzeit:**
   - [`AttributeSetDefinition.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/AttributeSetDefinition.java#L61-L76): Während `selectAst` (`#L79`) und `children` (`#L84`) bereits über `compiled.compiledXPathIndex` / `compiled.compiledBodyIndex` als Bytecode ausgeführt werden, laufen `nameTemplate`, `namespaceTemplate` und `separatorTemplate` über `c.evaluateAvt(...)` durch den AST-Interpreter!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 64.1: Bytecode-Kompilierung für `AttributeSetDefinition`-AVTs & Audit verbliebener `evaluateAvt`-Pfade (`MEDIUM-ARCH1`)
1. **AVT-Bytecode für [`AttributeSetDefinition`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/AttributeSetDefinition.java#L48-L97):**
   - Registriere und kompiliere dynamische AVT-Expressions von `AttributeInstruction` innerhalb von `AttributeSetDefinition` (über [`AuxExprPatternBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/AuxExprPatternBytecodeCompiler.java) / [`InstructionAvtCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionAvtCompiler.java) — entweder als kompilierte Hilfsmethoden pro dynamischem AVT oder durch direkte Bytecode-Kompilierung der gesamten `AttributeSetDefinition.apply`-Schleife / AVT-Expression-Slots in `CompiledStylesheet`).
   - In [`AttributeSetDefinition.apply`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/AttributeSetDefinition.java#L61-L76): Werte statische AVTs direkt als Literal-String aus und dynamische AVTs über den kompilierten Bytecode (ohne `c.evaluateAvt(...)` → `AstAvtEvaluator`!).
2. **Audit aller übrigen Laufzeit-`evaluateAvt`-Aufrufer:**
   - Prüfe per `grep`, ob neben `xsl:evaluate` (`AstDynamicEvaluator`) und `AttributeSetDefinition` noch irgendeine reguläre XSLT-Instruktion (`xsl:number`, `xsl:sort`, `xsl:result-document`, `xsl:source-document`, `xsl:element`, `xsl:attribute`, `xsl:processing-instruction`, `xsl:namespace`, `xsl:assert`, `xsl:for-each-group`) im kompilierten Bytecode noch einen nicht-`*Resolved`-Runtime-Helper mit `evaluateAvt(...)` aufruft. Falls ja: stelle die betroffenen Stellen auf die bereits vorhandenen `*Resolved`-Varianten mit Bytecode-AVTs um!
3. **Commit:** `perf(compiler): compile dynamic AttributeSetDefinition AVTs to bytecode`

### Schritt 64.2: `strictBytecodeOnly`-Guards in `ControllerEvaluationHelper` & erweiterter `StrictBytecodeAuditTest` (`MEDIUM-ARCH1`)
1. **Schärfung von [`ControllerEvaluationHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L182-L257):**
   - In `evaluateAvt(Controller, NodeStore, int, Object)` und `evaluateAvt(Controller, Item, Object)`: Wenn ein dynamisches AVT über `ctrl.avtEvaluator()` ausgewertet werden müsste und `ctrl.isStrictBytecodeOnly() && !ctrl.dynamicEvaluation()` gilt, wirf `IllegalStateException("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode: " + avt)`.
   - In `matchesPattern(Controller, NodeStore, int, Object, Item)` und `matchesPattern(Controller, Item, Object)`: Wenn auf `PatternMatcherBridge` zurückgefallen wird und `effCtrl.isStrictBytecodeOnly() && !effCtrl.dynamicEvaluation()` gilt, prüfe zunächst, ob `matchesPattern` auf Non-Node-`Item`s (z. B. `group-starting-with`/`group-ending-with` auf atomaren Sequenzen) über einen kompilierten Item-Pattern-Pfad abgedeckt ist; kompiliere ggf. auch den Item-Pattern-Pfad und wirf beim AST-Fallback deterministisch `IllegalStateException("Unexpected AST pattern matcher fallback in strictBytecodeOnly mode: " + fallbackPattern)`.
2. **Erweiterung von [`StrictBytecodeAuditTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/StrictBytecodeAuditTest.java):**
   - Ergänze im umfassenden Strict-Bytecode-Stylesheet:
     - `<xsl:attribute-set>` mit dynamischen AVTs (`name="{'a-' || @cat}"`, `namespace="{...}"`, `separator="{','}"`)
     - `<xsl:number>` mit dynamischem `format="{...}"`
     - `<xsl:element name="{...}" namespace="{...}">`, `<xsl:attribute name="{...}">`, `<xsl:processing-instruction name="{...}">`
     - `<xsl:for-each-group>` mit `group-starting-with` / `group-ending-with` (sowohl auf Knoten als auch auf atomaren Items)
     - `<xsl:analyze-string>` mit dynamischem `regex="{...}"` und `flags="{...}"`
   - Ergänze Negativ-Tests: Direkter Aufruf von `ctrl.evaluateAvt(...)` / `ctrl.matchesPattern(...)` mit rohem AST bei `strictBytecodeOnly = true` muss `IllegalStateException` werfen.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime,compiler): enforce strictBytecodeOnly guards on AVT and pattern matcher fallbacks`

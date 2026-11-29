# Session Context: Phase 14 – Dekomposition der zweiten Monolithen-Reihe (> 1.300 LOC -> < 800 LOC)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 14** der Dagny-Architektur-Roadmap: **Strukturelle Dekomposition der verbliebenen sechs > 1.300-LOC-Klassen (`TransformExpressionHelper`, `StaticChecker`, `NodePathFunctions`, `InstructionBuilder`, `BytecodeCompiler`, `ModelBuilder`) in kohäsive Module unter 800 LOC (und neue Klassen strikt unter 500 LOC)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze zum Ausführen von Tests den `gradle-test-runner` Skill (`python3 /projects/dagny/.agents/skills/gradle-test-runner/scripts/run_tests.py unit` bzw. `w3c` / `qt3`).
3. **Dateigrößen-Disziplin:**
   - Jede der 6 aufzubrechenden Großklassen muss nach dem Refactoring **unter 800 LOC** liegen.
   - Jede neu extrahierte Helferklasse darf **maximal 500 LOC** haben.
4. **Binär- und API-Kompatibilität für Bytecode-Entry-Points:**
   - Methoden auf `TransformRuntime` oder `TransformExpressionHelper`, die direkt per `invokestatic` vom Bytecode-Compiler oder von Tests aufgerufen werden, behalten ihre Signatur bzw. delegieren als Einzeiler an die neuen Helfer.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (14.1, 14.2, 14.3, 14.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Zielmetriken

Nachdem in Phase 10 alle Klassen über 1.500 LOC erfolgreich zerlegt wurden (und `XPathFunctionEvaluator.java` in Phase 13 verschlankt wird), verbleiben noch genau **6 Produktionsklassen über 1.300 LOC**:

| Klasse | Aktuelle Größe | Zielgröße |
| :--- | :---: | :---: |
| [`TransformExpressionHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java) | 1.552 LOC | **< 750 LOC** |
| [`StaticChecker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StaticChecker.java) | 1.502 LOC | **< 750 LOC** |
| [`NodePathFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodePathFunctions.java) | 1.471 LOC | **< 750 LOC** |
| [`InstructionBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/InstructionBuilder.java) | 1.422 LOC | **< 750 LOC** |
| [`BytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) | 1.415 LOC | **< 750 LOC** |
| [`ModelBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java) | 1.335 LOC | **< 750 LOC** |

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 14.1: Dekomposition von `TransformExpressionHelper.java` (1.552 LOC -> < 750 LOC) & `NodePathFunctions.java` (1.471 LOC -> < 750 LOC)
1. **`TransformExpressionHelper.java` (`de.lyca.dagny.runtime.transform`):**
   - Extrahiere die General- und Value-Comparison-Logik (`generalCompare`, `valueCompare`, `compareAtomic`, Collation- und UntypedAtomic-Konvertierung bei Vergleichen) in `TransformComparisonHelper.java` (< 500 LOC).
   - Extrahiere die Knotenmengen- und Range-Operationen (`union`, `intersect`, `except`, `nodeBefore`, `nodeAfter`, `isSameNode`, `rangeTo`, `concat`) oder die Typ-/Cast-Operationen (`instanceOf`, `treatAs`, `castAs`, `castableAs`) in `TransformNodeSetAndTypeHelper.java` (< 450 LOC).
   - `TransformExpressionHelper.java` behält die arithmetischen Operationen und delegiert die extrahierten Methoden schlank weiter (< 750 LOC).
2. **`NodePathFunctions.java` (`de.lyca.dagny.runtime.fn`):**
   - Extrahiere `id()`, `elementWithId()`, `idref()`, `generateId()`, `path()`, `root()`, `hasChildren()`, `innermost()`, `outermost()` in eine kohäsive Helferklasse `NodeIdAndHierarchyFunctions.java` (< 500 LOC) oder `NodeUriAndLangFunctions.java` (`baseUri`, `documentUri`, `resolveUri`, `lang`, `namespaceUriForPrefix`, `inScopePrefixes`, < 500 LOC).
   - `NodePathFunctions.java` sinkt unter 750 LOC.
3. **Verifikation & Commit:**
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(runtime): decompose TransformExpressionHelper and NodePathFunctions below 750 LOC`

### Schritt 14.2: Dekomposition von `StaticChecker.java` (1.502 LOC -> < 750 LOC)
1. **`StaticChecker.java` (`de.lyca.dagny.compiler.xslt.loader`):**
   - Analysiere die Validierungsbereiche in `StaticChecker.java`:
     - Extrahiere die Validierung von `<xsl:key>`, `<xsl:attribute-set>`, `<xsl:decimal-format>`, `<xsl:output>`, `<xsl:character-map>`, `<xsl:accumulator>` und `<xsl:mode>`-Deklarationen in `DeclarationStaticChecker.java` (< 480 LOC).
     - Extrahiere die XPath-/Variablen-/Funktionen-/Template-Signatur- und Zyklus-Prüfungen in `TemplateAndFunctionStaticChecker.java` (< 480 LOC).
   - `StaticChecker.java` orchestriert als Fassade (< 750 LOC).
2. **Verifikation & Commit:**
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(compiler): decompose StaticChecker into focused validation modules`

### Schritt 14.3: Dekomposition von `InstructionBuilder.java` (1.422 LOC -> < 750 LOC) & `ModelBuilder.java` (1.335 LOC -> < 750 LOC)
1. **`InstructionBuilder.java` (`de.lyca.dagny.compiler.xslt.loader`):**
   - Extrahiere das Parsen von Kontrollfluss-, Iterations-, Gruppierungs-, Merge-, Fork- und Try/Catch-Instruktionen (`xsl:for-each-group`, `xsl:iterate`, `xsl:merge`, `xsl:fork`, `xsl:try`, `xsl:analyze-string`, `xsl:choose`, `xsl:if`) in `ControlFlowInstructionBuilder.java` (< 500 LOC) bzw. `GroupingAndMergeInstructionBuilder.java` (< 450 LOC).
   - `InstructionBuilder.java` sinkt unter 750 LOC.
2. **`ModelBuilder.java` (`de.lyca.dagny.compiler.xslt.loader`):**
   - Extrahiere das Parsen von Top-Level-Deklarationen (`xsl:key`, `xsl:decimal-format`, `xsl:output`, `xsl:character-map`, `xsl:accumulator`, `xsl:mode`, `xsl:attribute-set`, `xsl:namespace-alias`, `xsl:preserve-space`/`strip-space`) in `TopLevelDeclarationBuilder.java` (< 500 LOC) und/oder Package-/Use-Package-Elementen in `PackageModelBuilder.java` (< 450 LOC).
   - `ModelBuilder.java` sinkt unter 750 LOC.
3. **Verifikation & Commit:**
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(compiler): modularize InstructionBuilder and ModelBuilder below 750 LOC`

### Schritt 14.4: Dekomposition von `BytecodeCompiler.java` (1.415 LOC -> < 750 LOC)
1. **`BytecodeCompiler.java` (`de.lyca.dagny.compiler.codegen`):**
   - Analysiere die Verantwortlichkeiten in `BytecodeCompiler.java`:
     - Extrahiere das Kompilieren von `<xsl:function>`-Definitionen, Coercion-Wrappern und Function-Registry-Initialisierung in `FunctionBytecodeCompiler.java` (< 450 LOC).
     - Extrahiere die Metadaten-/Initialisierungs-Codegen (`emitKeyDefinitions`, `emitDecimalFormats`, `emitOutputProperties`, `emitAccumulatorDefinitions`, `emitGlobalVariables`, `emitStripSpaceRules`, `emitAttributeSets`) in `StylesheetMetadataBytecodeCompiler.java` (< 480 LOC).
   - `BytecodeCompiler.java` verbleibt als klarer Orchestrator für die Class-File-Erzeugung (< 750 LOC).
2. **Verifikation & Commit:**
   - Prüfe per `wc -l`, dass keine der 6 Klassen mehr über 800 LOC liegt und alle neuen Dateien < 500 LOC sind.
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(compiler): extract function and metadata compilers from BytecodeCompiler`

# Session Context: Phase 48 – Rest-Pre-Binding, Legacy-Stacks, `MergePreparer`-Codegen & Monolith-Baseline (`MEDIUM-C1`, `MEDIUM-L1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 48** der Dagny-Architektur-Roadmap: **Beseitigung der letzten technischen Altlasten im Compiler und in der Runtime — namespace-blinde `SequenceTypeParser`-Fallbacks, Legacy-Override-Stacks in [`StreamContext`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamContext.java#L141,L394), interpretierte AVT-/Expression-Aufrufe in [`MergePreparer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java#L118-L363) sowie systematischer Abbau der verbleibenden 13 >850-LOC-Dateien in [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Keine Runtime-Syntax-Fallbacks:** Jeder `SequenceType` aus `xsl:function`/`xsl:param`/`xsl:variable` wird ausschließlich zur Compile-Zeit mit dem vollständigen `NamespaceResolver` des Deklarations-Elements gebunden.
2. **Kein Dead/Legacy-Code:** Keine `// Legacy stacks for manual overrides if needed`-Relikte mehr im Produktionscode.
3. **Messbarer Baseline-Abbau:** Jede dekomponierte Datei aus [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) muss unter 850 LOC fallen und aus der Baseline-Datei entfernt werden; alle neu extrahierten Klassen müssen <= 500 LOC bleiben.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`MEDIUM-C1`, `MEDIUM-L1`)

1. **Verbleibende Compiler-/Runtime-Altlasten (`MEDIUM-C1`):**
   - [`FunctionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FunctionBytecodeCompiler.java#L396) und [`FunctionDefinition.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L73) fallen noch auf `SequenceTypeParser.parse(String)` **ohne** `NamespaceResolver` zurück (benutzerdefinierte Präfixe für `xs:` oder Element-Namenstests in `as="..."` schlagen in diesem Fallback fehl).
   - [`StreamContext.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamContext.java#L141,L394) trägt noch `// Legacy stacks for manual overrides if needed`.
   - [`MergePreparer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java#L118-L230,L306-L363) wertet AVTs (`order`, `lang`, `case-order`, `data-type`, `collation`) sowie `for-each-item`, `for-each-source`, `select` und `merge-key`-Ausdrücke weiterhin über `TransformRuntime.evaluateAvt` / `ctrl.evalSequence` / `ControllerEvaluationHelper` aus statt direkter kompilierter Methodenaufrufe.
2. **13 historische >850-LOC-Monolithen in [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) (`MEDIUM-L1`):**
   - **Compiler (6 Prod + 1 Test):** `LoaderUtils` (1153), `OutputInstructionBuilder` (1105), `ModeDispatchCompiler` (1076), `PatternMatcher` (1065), `StaticTypeInferencer` (1025), `InstructionBytecodeCompiler` (877), `BytecodeCompilerTest` (1154).
   - **Runtime (5 Prod + 1 Test):** `CaptureSerializer` (1054), `BuiltInFunctions` (1033), `StaxStreamCursor` (933), `FlatNodeStore` (914), `DocumentRuntime` (899), `FlatNodeStoreTest` (924).

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 48.1: Pre-Binding-Lücken, `StreamContext`-Legacy & `MergePreparer`-Bytecode (`MEDIUM-C1`)
1. **Namespace-sicheres `SequenceType`-Pre-Binding:**
   - Entferne den namespace-losen Fallback in [`FunctionDefinition.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L73) und [`FunctionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FunctionBytecodeCompiler.java#L396): `FunctionDefinition.parsedReturnType()` wird stets im Loader mit dem lokalen `NamespaceResolver` vorgebunden; der Compiler konsumiert ausschließlich das vorgebundene `SequenceType`-Objekt.
2. **`StreamContext`-Bereinigung:**
   - Entferne die ungenutzten / veralteten `// Legacy stacks for manual overrides if needed` in [`StreamContext.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamContext.java#L141,L394) und stelle sicher, dass alle Aufrufer den regulären Focus-/Kontext-Pfad verwenden.
3. **`MergePreparer` auf direkte kompilierte Aufrufe umstellen:**
   - Kompiliere die AVTs und Expressions von `xsl:merge-source` und `xsl:merge-key` direkt zu typisierten Methoden (analog zu `SortCompiler` / `AvtBytecodeCompiler`) und reduziere [`MergePreparer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java) auf die reine Laufzeit-Orchestrierung ohne `TransformRuntime.evaluateAvt` / `ctrl.evalSequence`.
4. **Commit:** `refactor(compiler,runtime): remove namespace-blind SequenceType fallbacks, StreamContext legacy stacks, and MergePreparer AST calls`

### Schritt 48.2: Dekomposition der Compiler-Monolithen (`MEDIUM-L1`, Teil 1)
1. Zerlege die 6 Compiler-Produktionsdateien (und `BytecodeCompilerTest`) kohäsiv in klar abgegrenzte Package-Private-Kollaboratoren (<= 500 LOC je neuer Klasse) und entferne sie aus [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt):
   - `LoaderUtils` (1153) → z. B. QName-/Attribut-Parsing vs. Static-Shadow-/Use-When-Hilfen,
   - `OutputInstructionBuilder` (1105) → Deklarations-Parsing vs. `xsl:character-map`/Validierung,
   - `ModeDispatchCompiler` (1076) → Template-Bucketing vs. Switch-Emission,
   - `PatternMatcher` (1065) → Pattern-Priorität/Spezifität vs. Match-Auswertung,
   - `StaticTypeInferencer` (1025) → Ausdrucks- vs. Funktions-/Operator-Typinferenz,
   - `InstructionBytecodeCompiler` (877) → Kontrollfluss-/Deklarations-Dispatch auslagern,
   - `BytecodeCompilerTest` (1154) → thematische Testklassen aufteilen.
2. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(compiler): decompose remaining oversized compiler classes below 850 LOC limit`

### Schritt 48.3: Dekomposition der Runtime-Monolithen & Leeren der LOC-Baseline (`MEDIUM-L1`, Teil 2)
1. Zerlege die verbleibenden 5 Runtime-Produktionsdateien (und `FlatNodeStoreTest`) und leere [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) vollständig:
   - `CaptureSerializer` (1054) → Namespace-Fixup / Tree-Commit auslagern,
   - `BuiltInFunctions` (1033) → Funktionsgruppen-Registrierung modularisieren,
   - `StaxStreamCursor` (933) → Attribut-/Namespace-Snapshotter extrahieren,
   - `FlatNodeStore` (914) → Builder-/Serialisierungs- oder Axis-Hilfen sauber auslagern (ohne Hot-Path-Performance zu verlieren),
   - `DocumentRuntime` (899) → `unparsed-text*` / Collection-Resolution trennen,
   - `FlatNodeStoreTest` (924) → thematisch aufteilen.
2. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check` (inkl. LOC-Check mit leerer `file-size-baseline.txt`!)
   - Commit: `refactor(runtime): decompose remaining oversized runtime classes and clear file-size baseline`

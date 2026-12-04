# Session Context: Phase 40 – 64-KB-Dispatcher-Partitioning & Location-StackWalking (`HIGH-P2`, `MEDIUM-P4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 40** der Dagny-Architektur-Roadmap: **Schließen der verbleibenden 64-KB-Methodenlimit-Lücken in unpartitionierten `tableswitch`-Dispatchern und `xsl:break`-Schleifen sowie Entschlackung des emittierten Bytecodes durch Ablösung der per-Instruktion-`setCurrentLocation`-Aufrufe zugunsten nativer JVM-`LineNumberTable` + Lazy-`StackWalker`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **JVM-Bytecode-Limits (JVMS §4.7.3):** Keine synthetisierte Methode darf unabhängig von der Anzahl an `<xsl:function>`s, Hilfs-XPaths oder `<xsl:iterate>`-Verzweigungen das 65.535-Byte-Code-Limit erreichen können.
2. **Zero-Overhead Happy-Path:** Fehlermetadaten dürfen den regulären Ausführungs-Hot-Path nicht mit 4 Konstanten-Loads + Methodenaufruf pro Instruktion aufblähen.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Schritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten (`InstructionBytecodeCompiler` und `ModeDispatchCompiler` dürfen nicht wachsen!).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-P2`, `MEDIUM-P4`)

1. **`HIGH-P2` (Unpartitionierte `tableswitch`-Dispatcher & `hasBreak`-Chunking-Deaktivierung):**
   - Im Gegensatz zu `ModeDispatchCompiler` (`MAX_CASES_PER_PARTITION = 250`) erzeugen folgende Methoden weiterhin einen **einzigen monolithischen `tableswitch`** über das gesamte Stylesheet:
     - [`FunctionBytecodeCompiler.emitInvokeFunctionMethod`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FunctionBytecodeCompiler.java#L92-L120) (`invokeFunction`) und `emitInvokeInlineFunctionMethod`,
     - [`AuxExprPatternBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/AuxExprPatternBytecodeCompiler.java#L311-L340) (`invokeCompiledXPath`),
     - [`AuxExprPatternBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/AuxExprPatternBytecodeCompiler.java#L383-L412) (`invokeCompiledPattern`).
     Ab ~4.300 Hilfsausdrücken/Funktionen (~15 Bytes/Case) überschreitet das `Code`-Attribut 65.535 Bytes.
   - Zusätzlich deaktiviert [`InstructionChunker.hasBreak`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java#L60-L66) (aufgerufen in [`InstructionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L198)) das Chunking komplett, sobald irgendwo in einem Sequenzkonstruktor ein `xsl:break` vorkommt.
2. **`MEDIUM-P4` (Bytecode-Aufblähung durch `emitLocationMetadata`):**
   - [`InstructionBytecodeCompiler.emitLocationMetadata`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L209,L262-L275) emittiert **vor jeder einzelnen XSLT-Instruktion** sowohl `cob.lineNumber(line)` als auch `ldc moduleUri`, `ldc line`, `ldc column` + `invokestatic TransformRuntime.setCurrentLocation(...)`.
   - Das vergrößert das Code-Volumen jeder Template-/Chunk-Methode drastisch und behindert das C2-JIT-Inlining (`MaxInlineSize`/`FreqInlineSize`), obwohl `LineNumberTable` + `SourceFileAttribute` bereits im Bytecode stehen.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 40.1: Hierarchisches Dispatch-Partitioning & `xsl:break`-fähiges Chunking (`HIGH-P2`)
1. **Partitionierte Switch-Dispatcher (`FunctionBytecodeCompiler` & `AuxExprPatternBytecodeCompiler`):**
   - Extrahiere einen kleinen gemeinsamen Codegen-Helper (z. B. `PartitionedSwitchEmitter` < 150 LOC), der ab `> 250` Fällen automatisch ein zweistufiges `tableswitch`-Dispatching in private Sub-Dispatcher (`invokeCompiledXPath_part_N`, `invokeCompiledPattern_part_N`, `invokeFunction_part_N`, `invokeInlineFunction_part_N`) erzeugt.
2. **`xsl:break`-fähiges Instruction-Chunking (`InstructionChunker` / `InstructionBytecodeCompiler`):**
   - Erlaube Chunking auch bei `hasBreak(...) == true`, indem `BreakInstruction` einen Zustand im `Controller` setzt (bzw. `chunk_N` einen `boolean` „didBreak“ zurückgibt) und der Caller im Chunk-Loop bei `didBreak == true` sauber ausbricht, statt riesige `xsl:iterate`-Körper ungesplittet in eine Methode zu pressen.
3. **Regressionstest (`LargeDispatchScaleTest`):**
   - Kompiliere und execute ein Stylesheet mit `5.000` Hilfs-XPath-Ausdrücken (z. B. `5.000` `<xsl:sort>`/`<xsl:attribute-set>`/`<xsl:function>`-Deklarationen) sowie ein großes `xsl:iterate` mit `xsl:break` (> `12.000` geschätzte Bytes) und prüfe valide Classfile-Verifikation.
4. **Commit:** `feat(codegen): partition large function/aux-xpath switches and allow chunking with xsl:break`

### Schritt 40.2: Ablösung von `setCurrentLocation` durch `LineNumberTable` + Lazy-`StackWalker` (`MEDIUM-P4`)
1. **Reduktion von `emitLocationMetadata` ([`InstructionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L262-L275)):**
   - Setze im Bytecode `SourceFileAttribute` (Module-URI/Stylesheet-SystemId) auf Klassenebene und nutze pro Instruktion ausschließlich das kostenlose Bytecode-Attribut `cob.lineNumber(encodedLineAndCol)` (oder bei gleicher Zeile gar nichts).
   - Entferne die 3 `loadConstant` + `invokestatic TransformRuntime.setCurrentLocation`-Aufrufe aus dem Hot-Path (oder beschränke ein explizites Update auf grobe Grenzen wie `try/catch`- oder `xsl:assert`/`xsl:message`-Instruktionen).
2. **Lazy-Auflösung im Fehlerfall:**
   - Ermittle bei unbehandelten/gefangenen `XsltException`s (sofern `SourceLocation.UNKNOWN` vorliegt) per `StackWalker.getInstance()` im kompilierten `GeneratedStylesheet_*`-Frame die zugehörige `SourceLocation` aus dem `ClassFile`/`LineNumberTable`-Mapping.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check` (besonders W3C `error`- und `try-catch`-Testsets auf exakte `$err:line-number` / `$err:module` prüfen).
   - Commit: `perf(codegen): replace per-instruction setCurrentLocation calls with LineNumberTable and lazy StackWalker`

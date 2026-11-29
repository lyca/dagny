# Dagny – Arbeitsauftrag Phase 7: Bytecode-Kompilierung für Attribute Value Templates (`AvtBytecodeCompiler`)

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 7 der Architektur-Roadmap):**
Vollständige Bytecode-Kompilierung von **Attribute Value Templates (AVTs)** (`class="{$cls}"`, `id="item-{position()}"`, `<xsl:element name="{$el}">`, `<xsl:attribute name="{$attr}">`, `<xsl:result-document href="{$uri}">`, `<xsl:number>`, `<xsl:sort>`-AVTs).
Bisher speichert der Compiler `AttributeValueTemplate`-Objekte im Constant-Pool und delegiert sie zur Laufzeit über `TransformRuntime.evaluateAvt` → `CompilerRuntimeBridge` an `AstAvtEvaluator.evaluateAvt`, welcher wiederum für jeden `{...}`-Teil ein `XPathEvaluator.DynamicContext`-Objekt allokiert und den AST-Interpreter `XPathEvaluator.eval` aufruft!

Am Ende dieser Phase werden AVTs direkt über `XPathBytecodeCompiler` in JVM-Bytecode übersetzt.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) und QT3-Baseline (`expected-pass-qt3.txt`) dürfen zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Methodengröße & JVM-Limits**:
   - Neue Compiler-Klassen wie `AvtBytecodeCompiler` müssen strikt unter **500 LOC** bleiben.
4. **Verifikation & Atomare Commits**:
   - Jeder Zwischenschritt muss einzeln durch Unit-Tests und W3C-Tests verifiziert und mit dem angegebenen **Conventional Commit** abgeschlossen werden.
   - **WICHTIG:** Die Arbeitsauftrags- und Kontext-Dateien (`SESSION_CONTEXT*.md`, `PHASE_*.md`) dürfen **niemals** mit-committet werden (vor jedem Commit `git status` prüfen und nur die geänderten Produktiv-/Testdateien via `git add <file>` stagen!).

---

## 3. Test-Befehle

```bash
# 1. Alle Unit- und Äquivalenz-Tests (Compiler + Runtime)
./gradlew test

# 2. Einzelnes W3C-Test-Set oder einzelnen Testfall ausführen
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=<testSet> -Ddagny.w3c.caseFilter=<caseName>

# 3. Komplette W3C-Suite (am Phasen-Ende zur Regressionsprüfung)
./gradlew :test-harness:w3cTest
```

---

## 4. Aufgaben-Schritte

### Schritt 7.1: Statische Analyse aller AVT-Teilausdrücke & Runtime-Formatierungs-Helfer (`AvtRuntimeHelper`)

#### Problem & Ursache
1. In `../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstAvtEvaluator.java` (Zeilen 60–98 und 147–185) ist die XSLT-3.0-Konvertierungslogik für einen ausgewerteten `{expr}`-Teilausdruck eines AVTs (Zusammenfassen benachbarter Textknoten vor der Atomisierung, Atomisierung via `XdmCoercion.atomize`, XSLT-1.0-Backwards-Compatible-Modus: nur erstes Item vs. XSLT 3.0: Leerzeichen-separierte Verkettung aller atomisierten Items) zweimal per Copy-Paste im `compiler`-Modul implementiert!
2. Zudem müssen alle `AttributeValueTemplate.ExpressionPart.ast()`-Knoten beim Laden/Checken (`StaticChecker`) durch `XPathStaticAnalyzer` (inkl. `StaticNameResolver` für Variablen-Slots und QNames) laufen, damit `XPathBytecodeCompiler` sie direkt mit lokalen Slots kompilieren kann.

#### Aufgaben
1. **Zentrale Runtime-Methode `TransformRuntime.avtPartToString(Controller ctrl, Sequence seq)` (bzw. `appendAvtPart(Controller ctrl, StringBuilder sb, Sequence seq)`) in `runtime` bereitstellen**:
   - Extrahiere die W3C-konforme Sequenz-zu-AVT-String-Konvertierung (Zusammenfassen benachbarter `NodeKind.TEXT`-Knoten, `XdmCoercion.atomize`, Beachtung von `ctrl.isBackwardsCompatible()`, Leerzeichen-Trenner `' '` zwischen mehreren atomaren Items) einmalig und allokationsarm nach `runtime` (z. B. in `TransformExpressionHelper` / `TransformRuntime`).
   - Fast-Path für den häufigsten Fall (`seq.size() == 1` oder `seq instanceof AtomicItem`): Direkter Rückgabewert `item.stringValue()` ohne `ArrayList`- und ohne `StringBuilder`-Allokation!
2. **Vollständige `XPathStaticAnalyzer`-Verdrahtung für alle `AttributeValueTemplate`-Felder sicherstellen**:
   - Prüfe in `StaticChecker`, dass alle `AttributeValueTemplate`-Instanzen an `LiteralResultElement` (`avtAttributes`), `AttributeInstruction` (`nameTemplate`, `namespaceTemplate`, `separatorTemplate`), `ElementInstruction` (`nameTemplate`, `namespaceTemplate`), `NamespaceInstruction` (`nameTemplate`), `ProcessingInstructionInstruction` (`nameTemplate`), `ResultDocumentInstruction`, `NumberInstruction`, `MessageInstruction`, `AssertInstruction`, `SortInstruction` und `OutputInstruction` durch den statischen Analyzer (`StaticNameResolver` mit aktuellem `StaticVariableScope`) transformiert und zurückgeschrieben werden.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=attribute
```

#### Commit
```text
refactor(runtime,compiler): centralize AVT sequence formatting in runtime and resolve AVT ASTs statically
```

---

### Schritt 7.2: Aufbau von `AvtBytecodeCompiler` und direkte Emittierung für Literal Result Elements

#### Problem & Ursache
Bei jedem `<div class="{$cls}" data-id="row-{position()}">` (`LiteralResultElement` in `InstructionBytecodeCompiler.java`) wird aktuell für jedes dynamische Attribut das `AttributeValueTemplate` aus dem Constant-Pool geladen und `TransformRuntime.evaluateAvt(store, contextNode, avt)` aufgerufen.

#### Aufgaben
1. **Erstelle `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/AvtBytecodeCompiler.java` (< 300 LOC)**:
   - Implementiere `public static void emitAvtEvaluation(CodeBuilder cob, AttributeValueTemplate avt, String rawFallback, StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot)`:
     - **Fall 1 (Statisch / 0 ExpressionParts):** Lade den konstanten String direkt per `cob.loadConstant(avt.evaluateStatic())` auf den Stack.
     - **Fall 2 (Genau 1 `ExpressionPart`, keine `LiteralPart`s, z. B. `"{$var}"` oder `"{@id}"`):**
       Emittiere `XPathBytecodeCompiler.emitXPathEvaluation(cob, expPart.ast(), pool, controllerSlot, storeSlot, contextNodeSlot)` gefolgt von `TransformRuntime.avtPartToString(ctrl, seq)` – komplett ohne `StringBuilder`!
     - **Fall 3 (Gemischte `LiteralPart`s und `ExpressionPart`s, z. B. `"item-{$id}-{position()}"`):**
       Allokiere im Bytecode einen `new StringBuilder()`, hänge `LiteralPart`s direkt per `StringBuilder.append(String)` an und emittiere für jeden `ExpressionPart` `XPathBytecodeCompiler.emitXPathEvaluation(...)` + `TransformRuntime.appendAvtPart(ctrl, sb, seq)`, abgeschlossen durch `sb.toString()`.
2. **`LiteralResultElement`-Attribute in `InstructionBytecodeCompiler` auf `AvtBytecodeCompiler` umstellen**:
   - Ersetze in `InstructionBytecodeCompiler` den Aufruf von `evaluateAvt` bei `LiteralResultElement` durch `AvtBytecodeCompiler.emitAvtEvaluation(...)`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=attribute
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=element
```

#### Commit
```text
feat(codegen): introduce AvtBytecodeCompiler and compile literal result element AVTs to bytecode
```

---

### Schritt 7.3: Umstellung aller XSLT-Instruktions-AVTs (`InstructionAvtCompiler`, `FlowInstructionCompiler`) & Cleanup

#### Problem & Ursache
In `InstructionAvtCompiler.java`, `InstructionBytecodeCompiler.java` und `FlowInstructionCompiler.java` übergeben Instruktionen wie `xsl:attribute`, `xsl:element`, `xsl:namespace`, `xsl:processing-instruction`, `xsl:message`, `xsl:assert`, `xsl:number`, `xsl:result-document`, `xsl:sort` (`order`, `data-type`, `lang`, `case-order`, `collation`, `stable`) und `xsl:for-each-group` (`collation`) noch `Object nameAvt` / `AttributeValueTemplate` an Runtime-Methoden, die dann intern `TransformRuntime.evaluateAvt` aufrufen.

#### Aufgaben
1. **`InstructionAvtCompiler` auf `AvtBytecodeCompiler.emitAvtEvaluation` umstellen**:
   - Werte in `InstructionAvtCompiler` (`emitAttribute`, `emitElement`, `emitNamespace`, `emitProcessingInstruction`, `emitNumber`, `emitMessage`, `emitResultDocument`) alle AVTs direkt im Bytecode zu einem `String` auf dem Operand-Stack aus (beachte dabei die korrekte Auswertungsreihenfolge gemäß XSLT-Spezifikation, z. B. werden bei `<xsl:element name="{...}" namespace="{...}">` zuerst die Namens-/Namespace-AVTs ausgewertet, bevor der Kind-Sequenzkonstruktor läuft).
2. **Sort- und Grouping-AVTs in `FlowInstructionCompiler` umstellen**:
   - Werte dynamische AVTs an `<xsl:sort>` (`order`, `lang`, `data-type`, `case-order`, `collation`, `stable`) und `<xsl:for-each-group>` vor der Sortier-/Gruppierungsoperation über `AvtBytecodeCompiler.emitAvtEvaluation` aus.
3. **`AstAvtEvaluator` bereinigen**:
   - Lass `AstAvtEvaluator` (falls für Streaming-Sonderfälle noch über `CompilerRuntimeBridge` referenziert) intern direkt `TransformRuntime.avtPartToString` nutzen, sodass die doppelte 80-Zeilen-Schleife aus `AstAvtEvaluator.java` verschwindet.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
refactor(codegen): compile all instruction and sort AVTs via AvtBytecodeCompiler
```

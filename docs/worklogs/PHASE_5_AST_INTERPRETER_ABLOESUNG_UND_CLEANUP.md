# Dagny – Arbeitsauftrag Phase 5: Ablösung des XML-Re-Parsings & Rückbau des AST-Interpreters

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 5 der Architektur-Roadmap):**
1. Sofortige Abschaffung des XML-Text-Re-Parsings (`StringWriter` → `DocumentRuntime.loadXmlFragment`) bei temporären Bäumen und Variablen durch direkten In-Memory-Baumaufbau über `TreeBuilderSerializer` (`FlatNodeStoreBuilder`).
2. Kompilierung der letzten noch an `CompilerRuntimeBridge` / `AstInstructionEvaluator` delegierten Instruktions-Rümpfe (`xsl:sort`-Body, `xsl:accumulator-rule`-Body, `xsl:key`-Body) in Bytecode-Methoden der generierten Stylesheet-Klasse.
3. Vollständige Löschung des 1.481 Zeilen großen Legacy-Interpreters `AstInstructionEvaluator.java`, sodass Dagny zu 100 % ein echter Bytecode-Compiler ohne doppelte Ausführungs-Engine ist.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) darf zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Nach Abschluss dieser Phase darf es in der gesamten Codebase keine statischen Registries für Stylesheets, Funktionen oder Accumulators außerhalb von `Executable` und `Controller` mehr geben.
3. **Zero-Re-Parsing-Disziplin**:
   - Temporäre Bäume (Variablen ohne `@as`, Funktionen, Sort-Keys) dürfen **niemals** in einen XML-String serialisiert und anschließend über einen XML-Parser wieder eingelesen werden. Nutze ausschließlich `TreeBuilderSerializer` / `FlatNodeStoreBuilder`.
4. **Methodengröße & JVM-Limits**:
   - Halte generierte Methoden und Compiler-Klassen fokussiert (< 500 LOC pro Klasse).
5. **Verifikation & Atomare Commits**:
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

### Schritt 5.1: Ablösung von `parseFragmentToNode` (`StringWriter` + XML-Re-Parsing) durch `TreeBuilderSerializer`

#### Problem & Ursache
Obwohl `TreeBuilderSerializer` (`runtime/src/main/java/de/lyca/dagny/runtime/TreeBuilderSerializer.java`) bereits existiert und im Bytecode-Pfad (`TransformRuntime.popTreeBuilderAsDocument`) direkte `FlatNodeStore`-Bäume im Speicher baut, serialisieren mehrere Pfade in `AstInstructionEvaluator.java` (u. a. `parseFragmentToNode` in Zeilen 1277–1324, `evaluateVariable` in Zeilen 272–375 und `CompilerRuntimeBridge.evaluateInstructionsToString` in `CompilerRuntimeBridge.java:54-60`) Konstruktor-Ausgaben noch immer mit `CaptureSerializer` in einen `StringWriter`, kleben per String-Konkatenation künstliche `xmlns:`-Attribute in einen `<dagny-wrapper>`-String und jagen das Ganze durch den XML-Parser (`DocumentRuntime.loadXmlFragment`)!
Das ist extrem langsam, verliert Typ-Annotationen und erzeugt fehlerhafte Namespace-Knoten.

#### Aufgaben
1. **`parseFragmentToNode` und `CaptureSerializer`-Bäume durch `TreeBuilderSerializer` ersetzen**:
   - Ersetze in allen noch genutzten Pfaden, die einen temporären Dokumentknoten (Temporary Tree) oder eine Sequenz von konstruierten Items aus einem Sequenzkonstruktor erzeugen, den `CaptureSerializer` + `parseFragmentToNode`-Umweg durch `TreeBuilderSerializer` (`ctrl.pushTreeBuilder()` / `TransformRuntime.popTreeBuilderAsDocument(ctrl)` bzw. `popTreeBuilderAsSequence(ctrl, asType)`).
2. **`CompilerRuntimeBridge.evaluateInstructionsToString` auf direkten Serializer-/Sequence-Aufbau umstellen**:
   - Wo immer `evaluateInstructionsToString` für die Berechnung eines atomaren Sort- oder Key-Werts genutzt wird, nutze die direkte Auswertung ohne XML-Fragment-Re-Parsing.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=variable
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=copy
```

#### Commit
```text
perf(runtime): replace XML string serialization and re-parsing in temporary trees with TreeBuilderSerializer
```

---

### Schritt 5.2: Bytecode-Kompilierung für `xsl:sort`-, `xsl:key`- und `xsl:accumulator-rule`-Rümpfe

#### Problem & Ursache
`CompilerRuntimeBridge` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java:48-85`) delegiert zur Laufzeit noch an `AstInstructionEvaluator.evaluateInstructions`, wenn folgende Konstrukte anstelle eines `@select`-Attributs einen Sequenzkonstruktor (`List<XsltInstruction> body`) besitzen:
1. `<xsl:sort>` mit Kind-Instruktionen (`sortSpec.body()`),
2. `<xsl:key>` mit Kind-Instruktionen (`keyDef.body()`),
3. `<xsl:accumulator-rule>` mit Kind-Instruktionen (`rule.body()`),
4. Globale Variablen im `AccumulatorManager`-Vorlauf (`DagnyTransformer.java:326`).

#### Aufgaben
1. **Synthetische Bytecode-Helfermethoden für Instruktions-Bodies generieren**:
   - Kompiliere in `BytecodeCompiler` jeden nicht-leeren `body()` von:
     - `SortSpec` (in `<xsl:for-each>`, `<xsl:apply-templates>`, `<xsl:for-each-group>`, `<xsl:perform-sort>`),
     - `KeyDefinition` (`<xsl:key>`),
     - `AccumulatorRule` (`<xsl:accumulator-rule>`)
     in eine eigene synthetische Methode `private Sequence body_helper_N(Controller ctrl)` auf der generierten Stylesheet-Klasse (analog zu den Template- und Funktionsmethoden).
2. **Runtime-Lambdas/Callbacks auf die kompilierten Methoden umstellen**:
   - Übergib beim Registrieren von Keys (`KeyManager`), Accumulators (`AccumulatorManager`) und Sort-Spezifikationen (`SortKeySpec`) Methodenreferenzen/Lambdas, die direkt die kompilierte Bytecode-Methode auf der `ExecutableStylesheet`-Instanz aufrufen, statt `List<XsltInstruction>` an `CompilerRuntimeBridge.evaluateInstructions` zu übergeben.
3. **Globale Variablen für Pre-Descent-Accumulators über das kompilierte Stylesheet initialisieren**:
   - Stelle sicher, dass in `DagnyTransformer` die bereits in Bytecode kompilierten globalen Variablen (`initGlobals(ctrl)`) für die Accumulator-Auswertung genutzt werden, statt `AstInstructionEvaluator.evaluateVariable` aufzurufen.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=sort
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=key
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=accumulator
```

#### Commit
```text
refactor(codegen): compile sort, key, and accumulator instruction bodies to bytecode methods
```

---

### Schritt 5.3: Vollständiger Rückbau von `AstInstructionEvaluator` und Bereinigung von `CompilerRuntimeBridge`

#### Problem & Ursache
Nachdem alle Templates, Funktionen, globalen Variablen, Sort-Keys, Keys und Accumulator-Regeln vollständig in JVM-Bytecode kompiliert werden, ist der 1.481 Zeilen große `AstInstructionEvaluator` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java`) obsolet.
 Bisher enthielt er noch statische Hilfsmethoden (wie `registerFunctions`, `applyFunctionReturnAs`, `matchesPattern`), die nichts mit AST-Interpretation zu tun haben, aber unnötige Kopplungen an `AstInstructionEvaluator` aufrechterhalten.

#### Aufgaben
1. **Verbleibende Hilfsmethoden sauber migrieren**:
   - Verschiebe benötigte Laufzeit-Helfer wie `applyFunctionReturnAs` (Typprüfung/Konvertierung von Funktionsrückgabewerten) und Pattern-Matching-Brücken in passende Klassen in `runtime` (`TransformRuntime` / `PatternMatcher`) bzw. `Executable`.
   - Entferne `AstInstructionEvaluator.registerFunctions(...)` aus `DagnyTransformer.java` (da Funktionen seit Schritt 4.4 direkt am `Executable` / `Controller` registriert sind).
2. **`AstInstructionEvaluator.java` löschen**:
   - Lösche `compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java` vollständig.
   - Passe eventuelle alte Unit-Tests an, die noch direkt `AstInstructionEvaluator.evaluateStylesheet` aufgerufen haben, sodass sie über die echte Bytecode-Pipeline (`DagnyCompiler` / `DagnyTransformer`) laufen.
3. **Abschließender Voll-Lauf der Unit- und W3C-Testsuite**:
   - Führe `./gradlew test` und `./gradlew :test-harness:w3cTest` aus und stelle sicher, dass alle Unit-Tests und die gesamte W3C-Baseline fehlerfrei durchlaufen.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
refactor(compiler): remove legacy AstInstructionEvaluator and complete bytecode-only XSLT execution
```

# Dagny – Arbeitsauftrag Phase 4: XPath-3.1-Bytecode-Compiler & Direkte `xsl:function`-Codegen

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 4 der Architektur-Roadmap):**
Beseitigung des „Hybrid/Fake-Compiler“-Flaschenhalses bei der XPath-Auswertung und bei `<xsl:function>`-Aufrufen:
1. Alle XSLT-Instruktions-Compiler (`InstructionBytecodeCompiler`, `FlowInstructionCompiler`) müssen XPath-Ausdrücke konsequent über `XPathBytecodeCompiler.emitXPathEvaluation` kompilieren, statt vorberechnete ASTs pauschal an den Tree-Walking-Interpreter `TransformExpressionHelper.evaluateXPathAst` zu übergeben.
2. `XPathBytecodeCompiler` wird von den bisherigen ~15 % AST-Abdeckung auf mehrstufige Pfadausdrücke (`PathExpr`), Prädikate (`FilterExpr` / `StepExpr.predicates`), `IfExpr`, `UnaryExpr`, alle Vergleichsoperatoren (`<, <=, >, >=`), `ForExpr`/`LetExpr` und Standardfunktionen (`BuiltInFunctions`) ausgebaut.
3. Kompilierte `<xsl:function>`-Methoden erhalten eine echte `(Controller, Sequence[]) -> Sequence`-Signatur ohne den bisherigen `StringWriter`/`CaptureSerializer`-Umweg.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) darf zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Methodengröße & JVM-Limits (64-KB-Schutz)**:
   - Achte bei der Erweiterung der Bytecode-Generierung strikt darauf, dass große Templates oder komplexe XPath-Ausdrücke das 64-KB-Limit pro Methode nicht reißen. Lagere komplexe Teilausdrücke (z. B. tiefe FLWOR- oder Funktionskörper) bei Bedarf in private synthetische Hilfsmethoden auf der generierten Stylesheet-Klasse aus und halte Compiler-Klassen fokussiert (< 500 LOC).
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

### Schritt 4.1: Flächendeckende Anbindung von `XPathBytecodeCompiler.emitXPathEvaluation` in allen XSLT-Instruktionen

#### Problem & Ursache
Aktuell wird `XPathBytecodeCompiler.emitXPathEvaluation` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java:58`) fast nur in `compileValueOf`, `compileSequence` und einfachen `compileVariable`-Fällen aufgerufen.
In `InstructionBytecodeCompiler.java` und `FlowInstructionCompiler.java` rufen u. a. folgende Instruktionen noch direkt `emitXPathNode(cb, ast)` gefolgt von `TransformRuntime.evaluateXPathAst(...)` (also dem AST-Interpreter!) auf, selbst wenn der XPath-Ausdruck nur ein simples `$var`, `@attr` oder `child::item` ist:
- `xsl:if` / `xsl:choose` (`test`),
- `xsl:for-each` (`select`),
- `xsl:apply-templates` (`select`),
- `xsl:with-param` (`select`),
- `xsl:copy-of` (`select`),
- `xsl:Attribute` / `xsl:Element` / `xsl:Comment` / `xsl:ProcessingInstruction` (`select` / AVTs).

#### Aufgaben
1. **Einheitliche Hilfsmethode `emitXPathEvaluation` und `emitXPathBoolean` in `XPathBytecodeCompiler` bereitstellen**:
   - Ergänze neben `emitXPathEvaluation(CodeBuilder cb, String expr, XPathNode ast)` eine Methode `emitXPathBoolean(CodeBuilder cb, String expr, XPathNode ast)`, die für Boolesche Tests (`xsl:if`, `xsl:when`) direkt einen primitiven `boolean` (0/1) auf dem JVM-Operand-Stack hinterlässt (entweder durch direkte Bytecode-Kompilierung von Vergleichen oder durch Aufruf von `emitXPathEvaluation` + `TransformRuntime.effectiveBooleanValue(Sequence)`).
2. **Alle XPath-Auswertungen in `InstructionBytecodeCompiler` und `FlowInstructionCompiler` umstellen**:
   - Ersetze direkte Aufrufe von `emitXPathNode` + `MethodDescriptors.TR_EVAL_XPATH_AST` / `TR_EVAL_XPATH_BOOL_AST` durch `ctx.xpathCompiler.emitXPathEvaluation(...)` bzw. `ctx.xpathCompiler.emitXPathBoolean(...)`.
   - `emitXPathEvaluation` fällt intern ohnehin automatisch und sicher auf `emitXPathNode` + `TR_EVAL_XPATH_AST` zurück, wenn ein AST-Knoten noch nicht direkt in Bytecode übersetzt werden kann (`tryEmitCompiledXPath` liefert `false`).

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=select
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=boolean
```

#### Commit
```text
refactor(codegen): route all XSLT instruction XPath expressions through XPathBytecodeCompiler
```

---

### Schritt 4.2: Ausbau von `XPathBytecodeCompiler` für mehrstufige Pfade, Prädikate, `IfExpr` und alle Vergleiche

#### Problem & Ursache
`XPathBytecodeCompiler.tryEmitCompiledXPath` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java:90-299`) bricht bisher mit `return false` ab bei:
- `PathExpr` mit mehr als einem Schritt (`steps.size() != 1`, z. B. `a/b/c` oder `$var/item`),
- jedem `StepExpr` mit Prädikaten (`!step.predicates().isEmpty()`, z. B. `item[1]` oder `item[@id = 'x']`),
- `FilterExpr` (z. B. `$seq[1]`),
- `IfExpr` (`if (...) then ... else ...`),
- `UnaryExpr` (`-x`, `+x`),
- `BinaryExpr` mit `LT`, `LE`, `GT`, `GE`, `VALUE_LT`, `VALUE_LE`, `VALUE_GT`, `VALUE_GE`, `IDIV`, `MOD`, `CONCAT`, `TO`, `UNION`.

#### Aufgaben
1. **Erweiterung der Operatoren und `IfExpr` / `UnaryExpr` in `XPathBytecodeCompiler`**:
   - Unterstütze `IfExpr(cond, thenExpr, elseExpr)` durch direkte Emittierung von `emitXPathBoolean(cb, cond)` + `ifeq elseLabel` + `thenExpr` + `goto endLabel` + `elseExpr`.
   - Unterstütze `UnaryExpr` (`MINUS`, `PLUS`) über schlanke Runtime-Methoden in `TransformExpressionHelper` (`negateSequence(Sequence)`).
   - Unterstütze alle Vergleichsoperatoren (`LT`, `LE`, `GT`, `GE`, `VALUE_LT`, `VALUE_LE`, `VALUE_GT`, `VALUE_GE`), Arithmetik (`IDIV`, `MOD`), `CONCAT` (`||`), `TO` und `UNION` (`|`) in `tryEmitBinaryExpr` durch direkte Bytecode-Verknüpfung der kompilierten linken und rechten Teilausdrücke.
2. **Mehrstufige `PathExpr` (`a/b/c`, `$var/b`) und Positions-/Boolesche Prädikate (`[1]`, `[@attr]`) kompilieren**:
   - Kompiliere mehrstufige `PathExpr`, bei denen jeder Schritt ein kompilierbarer Achsenschritt oder Ausdruck ist, über eine flache Iterations-/FlatMap-Hilfsmethode oder eine generierte Schleife, die den Kontextknoten pro Schritt weiterschaltet, ohne in den AST-Interpreter zurückzufallen.
   - Unterstütze Prädikate (`StepExpr.predicates` und `FilterExpr`) insbesondere für den extrem häufigen Fall numerischer Positionsprädikate (`[1]`, `[last()]`) sowie allgemeiner Prädikat-Ausdrücke.
3. **Klassenschnitt beachten**:
   - Falls `XPathBytecodeCompiler.java` über 500 Zeilen wächst, gliedere die Pfad- und Prädikat-Kompilierung sauber in eine fokussierte Hilfsklasse `XPathPathBytecodeCompiler` im selben Package `de.lyca.dagny.compiler.codegen` aus.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=expr
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=predicate
```

#### Commit
```text
feat(codegen): compile multi-step paths, predicates, conditionals, and all comparison operators to bytecode
```

---

### Schritt 4.3: Bytecode-Kompilierung für `LetExpr`, `ForExpr` und Standard-Funktionsaufrufe (`FunctionCall`)

#### Problem & Ursache
`LetExpr` (`let $x := ... return ...`), `ForExpr` (`for $x in ... return ...`) und `FunctionCall` (Aufrufe von Built-in-Funktionen wie `count(...)`, `string(...)`, `position()`, `last()`, `not(...)`, `true()`, `false()`, `string-length(...)`, `normalize-space(...)`, `concat(...)`) fallen in `XPathBytecodeCompiler` noch komplett auf den AST-Interpreter zurück.

#### Aufgaben
1. **Built-in `FunctionCall`-Kompilierung**:
   - Wenn ein `FunctionCall` im Standard-Funktions-Namespace (`fn:` bzw. unpräfigiert) liegt und alle Argument-Ausdrücke kompilierbar sind:
     - Emittiere für die häufigsten parameterlosen und 1-/2-Argument-Funktionen (`true()`, `false()`, `position()`, `last()`, `count(x)`, `empty(x)`, `exists(x)`, `not(x)`, `string(x)`, `number(x)`, `boolean(x)`, `string-length(x)`, `normalize-space(x)`, `head(x)`, `tail(x)`) direkte Aufrufe auf `TransformExpressionHelper` / `Controller`.
     - Emittiere für übrige Built-in-Funktionen die Auswertung der Argumente in ein `Sequence[]` und rufe `BuiltInFunctions` über eine schlanke `TransformRuntime`-Brücke direkt auf, ohne die Argument-Teilbäume im AST-Interpreter auszuwerten.
2. **`LetExpr` und `ForExpr` in Bytecode übersetzen**:
   - Übersetze `LetExpr` durch Auswertung der Bindungs-Ausdrücke und Bindung im Variablen-Scope (`ctrl.bindVariable(qname, val)` bzw. Frame-Slot in einem `try/finally`-Scope mit `ctrl.markVariables()` / `ctrl.restoreVariables(mark)`).
   - Übersetze `ForExpr` analog in eine Bytecode-Schleife über die Eingabesequenz, die das Ergebnis in einem `SequenceBuilder` / `List<Item>` sammelt.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=for
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=fn
```

#### Commit
```text
feat(codegen): compile FLWOR expressions and built-in function calls directly to JVM bytecode
```

---

### Schritt 4.4: Direkte `Sequence`-Rückgabesignatur für `<xsl:function>` ohne `StringWriter`-Capture

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java` (Zeilen 447–472, `compileFunctionMethod` und Zeilen 827–867, `emitExecutableFunctionRegistrations`) ist die Kompilierung von `<xsl:function>` massiv suboptimal:
1. Generierte Funktionsmethoden haben die Signatur `public void func_N(Controller ctrl)` (`MTD_TEMPLATE`), d. h. sie geben `void` zurück und akzeptieren keine Funktionsparameter als Methodenargumente!
2. Bei jedem Funktionsaufruf zur Laufzeit wird im Lambda (`BytecodeCompiler.java:838-863`):
   - ein `StringWriter` und ein `CaptureSerializer` erzeugt,
   - `ctrl.pushOutput(captureSerializer)` aufgerufen,
   - jedes Argument per `ctrl.bindVariable(paramName, arg)` über die Hash-Map im `Controller` übergeben,
   - `func_N(ctrl)` aufgerufen und am Ende `StringItem.of(stringWriter.toString())` zurückgegeben!
3. Wegen dieser kaputten `StringItem`-Rückgabe (die jede Typinformation wie `xs:integer`, `NodeItem`, `MapItem`, `ArrayItem` oder Sequenzen mit mehreren Items zerstören würde!) hat `DagnyTransformer.java` (Zeile 272) einen Hardcoded-Workaround:
   `AstInstructionEvaluator.registerFunctions(executable.stylesheet());`
   Dadurch werden die im Bytecode generierten `func_N`-Methoden in Wahrheit **komplett ignoriert** und **alle `<xsl:function>`-Aufrufe im AST-Interpreter (`FunctionDefinition.evaluate`) ausgeführt!**

#### Aufgaben
1. **Echte Bytecode-Signatur für `<xsl:function>` einführen**:
   - Definiere in `MethodDescriptors` den Methodentyp `MTD_FUNCTION = MethodTypeDesc.of(CD_Sequence, CD_Controller, CD_Sequence.arrayType())` (`public Sequence func_N(Controller ctrl, Sequence[] args)`).
2. **`compileFunctionMethod` in `BytecodeCompiler` (`BytecodeCompiler.java:447-472`) umbauen**:
   - Binde die Funktionsparameter aus `args[0..k-1]` (inkl. Typ-Konvertierung/Prüfung gemäß `param.as()` und Parameter-Slot-Zuweisung im `Frame`).
   - Werte den Funktionsrumpf (`func.body()`) im Sequenz-Konstruktionsmodus aus:
     - Wenn der Funktionsrumpf aus einem einzelnen `<xsl:sequence select="..."/>` besteht (der häufigste Fall in XSLT 3.0!), emittiere direkt `ctx.xpathCompiler.emitXPathEvaluation(...)`, wende ggf. die `func.as()`-Sequenztyp-Konvertierung (`TransformRuntime.applyFunctionReturnAs`) an und führe `areturn` aus – **komplett ohne Serializer!**
     - Für komplexe Sequenzkonstruktoren mit mehreren Instruktionen nutze einen `SequenceCollectorSerializer` / `TreeBuilderSerializer` im `Controller`, der `Item`s und konstruierte Knoten direkt als `Sequence` sammelt (statt in einen `StringWriter` zu drucken!).
   - Behandle Memoisierung (`func.cache()` / `func.newEachTime()`) direkt im Prolog/Epilog über den `Controller`-Funktionscache aus Phase 2.
3. **Direkte Registrierung in `Executable` und direkte Bytecode-Aufrufe**:
   - Registriere die generierten `func_N(Controller, Sequence[])`-Methoden als `ExecutableFunction` in `Executable` (und binde sie an den `Controller` bzw. `XPathFunctionEvaluator`), sodass sowohl dynamische Aufrufe als auch direkte statische Funktionsaufrufe im Bytecode (`invokevirtual func_N`) direkt die kompilierte Methode rufen.
   - Stelle sicher, dass Rekursionstiefe (`enterFunction` / `exitFunction`), `override`-Präzedenz und Sichtbarkeitsregeln (`visibility`) exakt erhalten bleiben.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=function
```

#### Commit
```text
perf(codegen): compile xsl:function to direct Sequence-returning bytecode methods without StringWriter capture
```

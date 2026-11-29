# Dagny – Arbeitsauftrag Phase 8: Vollständige XPath-3.1-Bytecode-Abdeckung (Typ-Operatoren, Maps/Arrays, HOFs & Kontext-Funktionen)

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 8 der Architektur-Roadmap):**
Erweiterung der XPath-3.1-Bytecode-Kompilierung auf alle noch im AST-Interpreter (`XPathEvaluator`) verbliebenen Sprachkonstrukte:
1. Typ-Ausdrücke (`instance of`, `treat as`, `cast as`, `castable as`) und der Simple-Map-Operator (`!`),
2. Quantifizierte Ausdrücke (`some $x in ... satisfies ...`, `every $x in ... satisfies ...`),
3. XPath 3.1 Map- und Array-Konstruktoren (`map { ... }`, `[ ... ]`, `array { ... }`), Lookup-Ausdrücke (`$m?key`, `?*`) und Arrow-Operator (`=>`),
4. Kontextabhängige XSLT/XPath-Built-in-Funktionen (`name()`, `local-name()`, `key()`, `current-group()`, `current-grouping-key()`, `accumulator-before()`, `regex-group()`, etc.) sowie Higher-Order Functions (`InlineFunctionExpr`, `NamedFunctionRefExpr`, `DynamicFunctionCallExpr`).

Damit wird `XPathEvaluator` im regulären Transformationsbetrieb nahezu vollständig durch nativen JVM-Bytecode abgelöst.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) und QT3-Baseline (`expected-pass-qt3.txt`) dürfen zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Methodengröße & JVM-Limits**:
   - Halte `XPathBytecodeCompiler` und alle Spezial-Compiler (`XPathTypeBytecodeCompiler`, `XPathMapArrayBytecodeCompiler`, `XPathFunctionBytecodeCompiler`) strikt unter **500 LOC** pro Klasse!
4. **Verifikation & Atomare Commits**:
   - Jeder Zwischenschritt muss einzeln durch Unit-Tests und W3C-/QT3-Tests verifiziert und mit dem angegebenen **Conventional Commit** abgeschlossen werden.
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

### Schritt 8.1: Bytecode-Kompilierung für `InstanceOfExpr`, `TreatExpr`, `CastExpr`, `CastableExpr` und `QuantifiedExpr`

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java` fallen folgende sehr häufige XPath-Ausdrücke noch auf `emitInterpreterFallback` (`Controller.evalSequence`) zurück:
- `InstanceOfExpr` (`$x instance of xs:integer+`),
- `TreatExpr` (`$x treat as node()`),
- `CastExpr` (`$x cast as xs:double`),
- `CastableExpr` (`$x castable as xs:date`),
- `QuantifiedExpr` (`some $x in $seq satisfies ...`, `every $x in $seq satisfies ...`).

Selbst wenn die inneren Operanden bereits zu 100 % kompilierbar sind, zwingt ein äußeres `cast as xs:integer` oder `instance of element()` den gesamten Teilbaum zurück in den AST-Interpreter!

#### Aufgaben
1. **Erstelle `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java` (< 300 LOC)**:
   - Kompiliere `InstanceOfExpr(expr, sequenceType)`:
     - Werte `expr` via `XPathBytecodeCompiler.emitSubExpr` aus, lade das vorab geparste `SequenceType`-Objekt aus dem `StylesheetConstantPool` (bzw. für `emitTest` direkt als `boolean`-Ergebnis ohne `BooleanValue`-Boxing!) und rufe `TypeValidator.matchesSequenceType(ctrl, seq, seqType)` auf.
   - Kompiliere `TreatExpr(expr, sequenceType)`:
     - Werte `expr` aus und rufe `TypeValidator.treatAs(ctrl, seq, seqType)` (wirft `XPDY0050` bei Nichtübereinstimmung) auf.
   - Kompiliere `CastExpr(expr, targetType, allowEmpty)` und `CastableExpr(expr, targetType, allowEmpty)`:
     - Werte `expr` aus und rufe die entsprechende Runtime-Cast-Methode (inkl. In-Scope-Namespaces bei `xs:QName`/`xs:NOTATION`) auf. Unterstüze `InstanceOfExpr` und `CastableExpr` auch direkt in `XPathBytecodeCompiler.emitTest` als primitive `boolean`-Sprungbedingung!
2. **`QuantifiedExpr` (`some` / `every`) in `XPathFlworBytecodeCompiler.java` ergänzen**:
   - Kompiliere `QuantifiedExpr` analog zu `ForExpr` als geschachtelte `SequenceIterator`-Schleife über die `QuantBinding`s mit gebundenem `binding.slotIndex()`, die bei `some` beim ersten `true` (`emitTest != 0`) mit `1` kurzschließt (Short-Circuit) und bei `every` beim ersten `false` (`emitTest == 0`) mit `0` kurzschließt.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=type
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=boolean
```

#### Commit
```text
feat(codegen): compile instance-of, treat, cast, castable, and quantified expressions to bytecode
```

---

### Schritt 8.2: Bytecode-Kompilierung für `SimpleMapExpr` (`!`), `ArrowExpr` (`=>`), `MapConstructorExpr`, `ArrayConstructorExpr` und `LookupExpr` (`?`)

#### Problem & Ursache
XPath-3.1-Ausdrücke mit dem Simple-Map-Operator (`$nodes ! string(.)`), dem Arrow-Operator (`$str => normalize-space() => upper-case()`), Map-Konstruktoren (`map { 'a': 1 }`), Array-Konstruktoren (`[1, 2, 3]`, `array { $seq }`) und Postfix-Lookups (`$map?key`, `$arr?1`, `$map?*`) fallen in `XPathBytecodeCompiler` noch auf den AST-Interpreter zurück.

#### Aufgaben
1. **`ArrowExpr` (`target => fn(args...)`) in `XPathFunctionBytecodeCompiler` kompilieren**:
   - Ein `ArrowExpr(target, functionCall)` ist semantisch identisch mit einem `FunctionCallExpr`, bei dem `target` als erstes Argument vor `functionCall.arguments()` eingefügt wird. Binde `ArrowExpr` direkt in `XPathBytecodeCompiler` / `XPathFunctionBytecodeCompiler` ein.
2. **Erstelle `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathMapArrayBytecodeCompiler.java` (< 400 LOC)**:
   - **`MapConstructorExpr`:** Werte Schlüssel- und Wert-Ausdrücke pro Eintrag im Bytecode aus und baue das `MapItem` über einen `MapItem.Builder` / `TransformRuntime.createMapEntry(...)` (inkl. Prüfung auf `XQDY0137` bei doppelten Schlüsseln und `XPTY0004` bei Nicht-Singleton-Keys).
   - **`ArrayConstructorExpr`:**
     - Square-Array (`[a, b, c]`): Werte jeden Member-Ausdruck als eigene `Sequence` aus und erzeuge `ArrayItem.of(members)`.
     - Curly-Array (`array { expr }`): Werte `expr` zu einer `Sequence` aus und erzeuge `ArrayItem.fromSequence(seq)`.
   - **`LookupExpr` (`base?key`, `base?*`):** Werte `base` (bzw. Context-Item bei Unary-Lookup `?key`) und den Key-Specifier im Bytecode aus und rufe `TransformRuntime.lookup(ctrl, baseSeq, keySpec)` auf.
   - **`SimpleMapExpr` (`left ! right`):** Werte `left` aus, iteriere im Bytecode über jedes `Item` der linken Sequenz, setze den Iterations-Fokus (`position`, `last`, Context-Item/`nodeId`) im `Controller` (abgesichert mit `trying`/`catching`) und sammle die ausgewerteten `right`-Sequenzen in einem `Sequence.Builder`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=map
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=array
```

#### Commit
```text
feat(codegen): compile simple map (!), arrow (=>), map/array constructors, and lookup (?) expressions to bytecode
```

---

### Schritt 8.3: Bytecode-Kompilierung der kontextabhängigen Built-in-Funktionen (`EXCLUDED_SPECIAL_NAMES` / `EXCLUDED_ZERO_ARG_CONTEXT`)

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathFunctionBytecodeCompiler.java` (Zeilen 25–44) sind 48 häufig genutzte XSLT/XPath-Standardfunktionen pauschal in `EXCLUDED_SPECIAL_NAMES` und `EXCLUDED_ZERO_ARG_CONTEXT` vom Bytecode-Compiler ausgeschlossen:
- Kontext-Knoten-Funktionen mit 0 Argumenten: `name()`, `local-name()`, `namespace-uri()`, `node-name()`, `base-uri()`, `document-uri()`, `nilled()`, `has-children()`, `generate-id()`, `root()`, `path()`, `lang()`, `copy-of()`, `snapshot()`.
- XSLT-Kontextfunktionen: `current()`, `current-group()`, `current-grouping-key()`, `current-merge-group()`, `current-merge-key()`, `regex-group()`, `key()`, `accumulator-before()`, `accumulator-after()`, `system-property()`, `default-collation()`, `static-base-uri()`, `doc()`, `doc-available()`, `document()`, `id()`, `idref()`, `element-with-id()`, `unparsed-text()`, `serialize()`.

Sobald ein XPath-Ausdruck z. B. `local-name()` oder `current-group()` oder `key('k', @id)` enthält, fällt der Aufruf in den AST-Interpreter zurück!

#### Aufgaben
1. **0-Argument-Kontextfunktionen in `XPathFunctionBytecodeCompiler` freischalten**:
   - Stelle in `TransformRuntime` / `NodePathFunctions` direkte Methoden mit Signatur `(Controller, NodeStore, int) -> Sequence` für `name()`, `local-name()`, `namespace-uri()`, `node-name()`, `base-uri()`, `document-uri()`, `nilled()`, `has-children()`, `generate-id()`, `root()`, `path()`, `copy-of()`, `snapshot()` und `current()` bereit und kompiliere sie in `XPathFunctionBytecodeCompiler` direkt zu einem `invokestatic`-Aufruf!
   - Entferne `EXCLUDED_ZERO_ARG_CONTEXT` vollständig.
2. **XSLT-Spezialfunktionen (`current-group`, `current-grouping-key`, `regex-group`, `key`, `accumulator-before/after`, `doc`, `id`, `serialize`, etc.) direkt anbinden**:
   - Kompiliere die Argument-Ausdrücke dieser Funktionen über `XPathBytecodeCompiler.emitSubExpr` in Bytecode und rufe die entsprechende `TransformRuntime`-Methode unter Übergabe von `(controller, store, contextNode, ...)` direkt auf.
   - Reduziere `EXCLUDED_SPECIAL_NAMES` auf das absolute Minimum (oder eliminiere die Ausschlussliste vollständig, indem für Funktionen, die In-Scope-Namespaces wie `system-property` / `function-lookup` benötigen, die statische Namespace-Map aus `fn.inScopeNamespaces()` über den Constant-Pool mitgegeben wird).

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=for-each-group
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=key
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=regex
```

#### Commit
```text
feat(codegen): compile context-dependent XPath and XSLT built-in functions directly to bytecode
```

---

### Schritt 8.4: Bytecode-Kompilierung für `DynamicFunctionCallExpr`, `NamedFunctionRefExpr` und `InlineFunctionExpr`

#### Problem & Ursache
Higher-Order Functions (`$f($x)`, `fn:concat#2`, `my:func#1`, `function($a, $b) { $a + $b }` sowie Partial Function Application `fn:substring(?, 2)`) werden aktuell noch im AST-Interpreter ausgewertet.

#### Aufgaben
1. **`DynamicFunctionCallExpr` (`$f(arg1, arg2)` / `$map($key)` / `$arr($idx)`) kompilieren**:
   - Werte den Ziel-Ausdruck (`target`) und die Argument-Ausdrücke im Bytecode aus und rufe `TransformRuntime.invokeDynamicFunctionItem(ctrl, store, contextNode, targetSeq, argsArray)` auf (bzw. erzeuge bei `ArgumentPlaceholder` `?` eine partiell angewendete `FunctionItem`-Closure).
2. **`NamedFunctionRefExpr` (`name#arity`) kompilieren**:
   - Löse die Funktionsreferenz über eine Runtime-Hilfsmethode `TransformRuntime.resolveNamedFunctionRef(ctrl, eqName, arity, inScopeNs)` zu einem `FunctionItem` auf.
3. **`InlineFunctionExpr` (`function($x as xs:integer) as xs:integer { ... }`) kompilieren**:
   - Synthetisiere für jedes `InlineFunctionExpr` eine private Methode auf der generierten Stylesheet-Klasse (oder eine kompilierte `ClosureFunctionItem`-Fabrik), die die gebundenen freien Variablen aus dem aktuellen `Frame` (`ctrl.currentFrame().slotsSnapshot()` + benannte Variablen) sowie die Funktionsparameter entgegennimmt und den Funktionsrumpf im Bytecode ausführt.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet= higher-order-functions
./gradlew :test-harness:w3cTest
```

#### Commit
```text
feat(codegen): compile dynamic function calls, named function references, and inline function closures to bytecode
```

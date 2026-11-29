# Session Context: Phase 11 – Unboxed Primitive Codegen (`long` / `double` / `boolean` Fast-Paths)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 11** der Dagny-Architektur-Roadmap: **Unboxed Primitive Codegen (`long`, `double`, `boolean`) mithilfe der statischen Typinferenz (`StaticTypeInferencer` & `SequenceType`) zur Eliminierung von `IntegerValue`-/`DoubleValue`-/`Sequence`-Boxing in numerischen Berechnungen, Zählschleifen und Vergleichen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (Baseline in `../../test-harness/src/test/resources/expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (Baseline in `test-harness/src/test/resources/expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze zum Ausführen von Tests den `gradle-test-runner` Skill (`python3 /projects/dagny/.agents/skills/gradle-test-runner/scripts/run_tests.py unit` bzw. `w3c` / `qt3`).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten. Bestehende Compiler-Klassen wie `XPathBytecodeCompiler.java` (aktuell 461 LOC) dürfen **nicht** über 500 LOC anwachsen – lagere die unboxed Primitive-Emission sauber in eine eigene Helferklasse (`XPathPrimitiveBytecodeCompiler.java`) aus!
4. **Java 25 Idiomatik:** Nutze die JDK 25 Class-File API (`java.lang.classfile.CodeBuilder`), Pattern Matching (`switch` über `sealed interface XPathNode`), `TypeKind.LONG`, `TypeKind.DOUBLE`, `TypeKind.INT` und primitive JVM-Instruktionen (`ladd`, `lsub`, `lmul`, `lcmp`, `dadd`, `dsub`, `dmul`, `ddiv`, `dcmpg`, `dcmpl`).
5. **W3C-Arithmetik-Semantik beachten:**
   - `xs:integer`-Arithmetik (`+`, `-`, `*`, `idiv`, `mod`) muss bei `long`-Overflow (`Long.MIN_VALUE` / `Long.MAX_VALUE`) oder Division durch `0` (`idiv` / `mod`) exakt dieselben W3C-Fehlercodes (`FOAR0001` für Division by Zero, `FOAR0002` für Numeric Overflow bzw. Fallback/Coercion) werfen wie `TransformExpressionHelper`. Nutze für `+`, `-`, `*`, `idiv`, `mod` schlanke primitive Static-Helfer auf `PrimitiveMathRuntimeHelper` (z. B. `addExactLong(long, long)`, `subExactLong(long, long)`, `mulExactLong(long, long)`, `idivLong(long, long)`, `modLong(long, long)`), die im Fast-Path komplett ohne `Sequence`-Allokation (`(long, long) -> long`) arbeiten und nur im Overflow-/Zero-Divide-Fall die spezifikationskonforme W3C-Exception werfen!
   - **WICHTIG:** Der Operator `div` auf zwei `xs:integer`-Operanden liefert in XPath 3.1 ein **`xs:decimal`** (kein `xs:integer`!), darf also **nicht** als `ldiv` kompiliert werden (dafür ist `idiv` zuständig).
6. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (11.1, 11.2, 11.3) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

1. **Aktueller Stand in `XPathBytecodeCompiler.java`:**
   - Jeder Teilausdruck in `emitSubExpr(...)` legt eine geboxte `Sequence`-Referenz (`IntegerValue`, `DoubleValue`, `BooleanValue`) auf den JVM-Operandenstack.
   - Selbst für einen Ausdruck wie `($i + 1) * 2 < 100` oder `position() = 1` erzeugt der Compiler:
     1. `IntegerValue.of(1L)` / `Controller.getPosition()` -> geboxt in `IntegerValue`
     2. `TransformRuntime.add(Controller, Sequence, Sequence)` -> neues `IntegerValue`
     3. `TransformRuntime.multiply(Controller, Sequence, Sequence)` -> neues `IntegerValue`
     4. `TransformRuntime.generalCompare(...)` -> `BooleanValue` -> `TransformRuntime.test(Sequence)` -> `boolean`
2. **Vorhandene Infrastruktur:**
   - `StaticTypeInferencer.java` (`de.lyca.dagny.compiler.xpath.analyzer.StaticTypeInferencer`) berechnet bereits präzise `SequenceType`-Informationen (inkl. `ItemType.INTEGER`, `ItemType.DOUBLE`, `ItemType.BOOLEAN`, `Cardinality.EXACTLY_ONE`).
   - Für viele AST-Knoten lässt sich zudem strukturell deterministisch erkennen, ob sie garantiert einen einzelnen unboxed `long` (`xs:integer`, Kardinalität `1`) oder `double` (`xs:double`, Kardinalität `1`) produzieren:
     - Ganzzahlige `LiteralExpr` (`IntegerValue` innerhalb der `long`-Grenzen)
     - `FunctionCallExpr` auf `position()` und `last()` (ohne Argumente -> liefern in `Controller` direkt `int`/`long`!)
     - `FunctionCallExpr` auf `count(...)`, `string-length(...)` (mit 1 Argument)
     - Arithmetische `BinaryExpr` (`PLUS`, `MINUS`, `MULTIPLY`, `IDIV`, `MOD`) und `UnaryExpr` (`PLUS`, `MINUS`), deren Operanden beide garantiert ` exact-one xs:integer` (`long`) sind!
     - `VariableRefExpr`, sofern der statische Typ im Scope als `xs:integer` (mit `Cardinality.EXACTLY_ONE`, d. h. `as="xs:integer"`) bewiesen ist oder über einen unboxed Extractor `PrimitiveMathRuntimeHelper.unboxLong(Sequence)` entpackt wird.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 11.1: `PrimitiveMathRuntimeHelper` & Unboxed `long`-Emission (`canEmitLong` / `emitLong`)
1. **Runtime-Helfer `PrimitiveMathRuntimeHelper.java` (< 250 LOC) in `de.lyca.dagny.runtime.transform`:**
   - Implementiere reine primitive `static`-Methoden ohne jegliche Objekt-Allokation im Happy-Path:
     - `public static long addLong(long a, long b)` (nutzt `Math.addExact(a, b)`, wirft bei `ArithmeticException` den W3C-Fehler `FOAR0002` exakt analog zu `TransformExpressionHelper`)
     - `public static long subLong(long a, long b)` (`Math.subtractExact(a, b)`, `FOAR0002` bei Overflow)
     - `public static long mulLong(long a, long b)` (`Math.multiplyExact(a, b)`, `FOAR0002` bei Overflow)
     - `public static long negLong(long a)` (`a == Long.MIN_VALUE` -> `FOAR0002`, sonst `-a`)
     - `public static long idivLong(long a, long b)` (`b == 0` -> `FOAR0001`, `a == Long.MIN_VALUE && b == -1` -> `FOAR0002`, sonst `a / b`)
     - `public static long modLong(long a, long b)` (`b == 0` -> `FOAR0001`, `a == Long.MIN_VALUE && b == -1` -> `0L`, sonst `a % b`)
     - `public static long positionLong(Controller ctrl)` (prüft analog zu `ContextFunctionRuntimeHelper.evalPosition(ctrl)` ob Focus absent ist -> `XPDY0002`, sonst `(long) ctrl.position()`)
     - `public static long lastLong(Controller ctrl)` (prüft ob Focus absent ist -> `XPDY0002`, sonst `(long) ctrl.last()`)
     - `public static long countLong(Sequence seq)` (`seq == null ? 0L : (long) seq.size()`)
2. **Compiler-Helfer `XPathPrimitiveBytecodeCompiler.java` (< 450 LOC) in `de.lyca.dagny.compiler.codegen`:**
   - Implementiere `static boolean canEmitLong(XPathNode node, StylesheetConstantPool pool)`:
     - `true` für:
       - `LiteralExpr(IntegerValue iv)`
       - `FunctionCallExpr` für `position()` (0 Args), `last()` (0 Args), `count(arg)` (1 Arg, wenn `arg` kompilierbar und `!XPathAstAnalysis.needsStreamingGuard(node)` und `!XPathAstAnalysis.containsCurrentCall(node)`).
       - `UnaryExpr(PLUS | MINUS, op)` wenn `canEmitLong(op, pool)`.
       - `BinaryExpr(PLUS | MINUS | MULTIPLY | IDIV | MOD, left, right)` wenn `canEmitLong(left, pool) && canEmitLong(right, pool)`.
   - Implementiere `static void emitLong(CodeBuilder cob, XPathNode node, StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot)`:
     - Legt ein primitives `long` (`TypeKind.LONG`, 2 Stack-Slots) auf den JVM-Operandenstack.
     - Bei `BinaryExpr` (`PLUS`, `MINUS`, `MULTIPLY`, `IDIV`, `MOD`) mit `canEmitLong(node, pool)` in `XPathBytecodeCompiler.emitSubExpr(...)`:
       - Rufe `XPathPrimitiveBytecodeCompiler.emitLong(...)` auf und verpacke nur das **Endergebnis** am Wurzelknoten des numerischen Ausdrucks einmalig via `IntegerValue.of(long)`! Dadurch entfallen bei `($a + 1) * 2 - 3` sämtliche Zwischen-`IntegerValue`-Allokationen.
3. **Verifikation & Commit:**
   - Schreibe dedizierte Unit-Tests in `../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompilerTest.java` (inkl. Overflow-Tests `Long.MAX_VALUE + 1` -> `FOAR0002`, `10 idiv 0` -> `FOAR0001`, `position() + 1`, verschachtelte Integer-Arithmetik).
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `perf(compiler): emit unboxed long bytecode for integer arithmetic chains`

### Schritt 11.2: Unboxed Integer-Vergleiche (`lcmp`) in `emitTest` & `BinaryExpr`
1. **Direkte `lcmp`-Branches für Integer-Vergleiche:**
   - Erweitere `XPathPrimitiveBytecodeCompiler` um `static boolean canEmitLongComparison(BinaryExpr bin, StylesheetConstantPool pool)`:
     - Gilt für `BinaryOp` in `{EQ, NE, LT, LE, GT, GE, EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V}`, wenn sowohl `canEmitLong(bin.left(), pool)` als auch `canEmitLong(bin.right(), pool)` wahr sind (und `!XPathAstAnalysis.containsCurrentCall(bin)`).
     - Da beide Seiten garantiert genau ein `xs:integer` (`Cardinality.EXACTLY_ONE`) liefern, stimmen General Comparison (`=`, `<`, ...) und Value Comparison (`eq`, `lt`, ...) auf zwei `xs:integer`-Singletons semantisch zu 100 % überein!
   - Implementiere `static void emitLongComparisonTest(CodeBuilder cob, BinaryExpr bin, StylesheetConstantPool pool, int controllerSlot, int storeSlot, int contextNodeSlot)`:
     - Emittiert `emitLong(left)`, `emitLong(right)`, `cob.lcmp()`, gefolgt vom passenden Branch (`ifeq`, `ifne`, `iflt`, `ifle`, `ifgt`, `ifge`), und legt direkt `1` (`iconst_1`) oder `0` (`iconst_0`) auf den Stack – **komplett ohne `IntegerValue`-, `BooleanValue`- oder `Sequence`-Allokation**!
   - Binde `canEmitLongComparison` / `emitLongComparisonTest` sowohl in `XPathBytecodeCompiler.emitTest(...)` (für `<xsl:if>`, `<xsl:when>`, `IfExpr`, Filter-Prädikate) als auch in `XPathBytecodeCompiler.emitSubExpr(...)` (dort gefolgt von `BooleanValue.of(boolean)`) ein.
2. **Verifikation & Commit:**
   - Ergänze Unit-Tests für `position() = 1`, `position() < last()`, `count(item) > 0`, `(1 + 2 * 3) eq 7` sowohl in Boolean-Tests (`xsl:if`) als auch als Wertausdruck (`xsl:sequence select="1 + 1 = 2"`).
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `perf(compiler): emit direct lcmp bytecode for integer comparisons`

### Schritt 11.3: Unboxed `double`-Fast-Path (`dadd`, `dsub`, `dmul`, `ddiv`, `dcmpg`/`dcmpl`)
1. **Unboxed `double`-Arithmetik und -Vergleiche in `XPathPrimitiveBytecodeCompiler`:**
   - Implementiere `static boolean canEmitDouble(XPathNode node, StylesheetConstantPool pool)`:
     - `true` für `LiteralExpr(DoubleValue dv)`
     - `FunctionCallExpr` für `number(arg)` (1 Arg), wenn `arg` kompilierbar ist (`PrimitiveMathRuntimeHelper.numberDouble(Controller, Sequence)`).
     - `UnaryExpr(PLUS | MINUS, op)` wenn `canEmitDouble(op, pool)`.
     - `BinaryExpr(PLUS | MINUS | MULTIPLY | DIV | MOD, left, right)` wenn:
       - beide Operanden `canEmitDouble` sind, **oder**
       - ein Operand `canEmitDouble` und der andere `canEmitLong` ist (Numeric Type Promotion `xs:integer` -> `xs:double` via `cob.l2d()`!).
   - Implementiere `static void emitDouble(...)`:
     - Nutzt direkt die nativen JVM-Instruktionen `cob.dadd()`, `cob.dsub()`, `cob.dmul()`, `cob.ddiv()`, `cob.drem()`, `cob.dneg()` (IEEE 754 `double`-Semantik in Java entspricht in XPath 3.1 exakt `xs:double` inkl. `NaN`, `+INF`, `-INF`, `-0.0`!).
   - Implementiere `canEmitDoubleComparison` / `emitDoubleComparisonTest` für Vergleiche zwischen zwei `double`-Ausdrücken (bzw. `double` und `long` mit `l2d`). Achte zwingend auf IEEE-754-`NaN`-Semantik bei `<`, `<=`, `>`, `>=`, `=` (nutze `dcmpg` / `dcmpl` korrekt oder `PrimitiveMathRuntimeHelper.compareDouble(double, double, int)` für NaN-sichere Vergleiche: bei `NaN` sind `=`, `<`, `<=`, `>`, `>=` immer `false` und `!=` / `ne` immer `true`!).
2. **Verifikation & Commit:**
   - Schreibe Unit-Tests für `xs:double`-Arithmetik und `NaN`/`INF`/`-0.0`-Vergleiche in `XPathPrimitiveBytecodeCompilerTest`.
   - Führe `unit`, `w3c` und `qt3` vollständig aus.
   - **Commit:** `perf(compiler): add unboxed double arithmetic and comparison bytecode fast-paths`

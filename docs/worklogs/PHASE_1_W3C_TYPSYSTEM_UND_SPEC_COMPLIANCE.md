# Dagny – Arbeitsauftrag Phase 1: W3C-Typsystem, Vergleiche & Spec-Compliance

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 1 der Architektur-Roadmap):**
Behebung kritischer Verstöße gegen die W3C XPath 3.1 / XSLT 3.0 Spezifikation im Typsystem (`xs:integer`, `xs:float`-Promotion), in der `op:same-key`-Semantik von `MapItem`, bei Kardinalitätsprüfungen (`ArrayItem`, `to`, `||`) sowie bei der Berechnung von Default-Prioritäten in `PriorityCalculator` und `RuleBook` – ohne Risiko für die bestehende Compiler-Pipeline.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) darf zu keinem Zeitpunkt brechen; neu bestandene W3C-Tests werden am Ende der Phase in die Baseline aufgenommen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`. Gemeinsame Typ- und Vergleichsregeln gehören in klar geschnittene Klassen in `runtime` (`de.lyca.dagny.runtime.xdm.*`).
2. **Java 25 Idiomatik**:
   - Nutze `sealed interface`, `record` und *Exhaustive Pattern Matching for `switch`* (ohne `default`-Fallback bei versiegelten Typen), damit der Java-Compiler fehlende Typzweige statisch erkennt.
3. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Führe **keine** neuen `ThreadLocal`-Felder oder mutierbaren statischen Maps ein.
4. **Methodengröße & JVM-Limits**:
   - Halte Methoden und Hilfsklassen fokussiert (< 500 LOC pro Klasse), um Wartbarkeit und JIT-Inlining sicherzustellen.
5. **Verifikation & Atomare Commits**:
   - Jeder Zwischenschritt muss einzeln durch Unit-Tests und relevante W3C-Tests verifiziert und mit dem angegebenen **Conventional Commit** abgeschlossen werden.
   - **WICHTIG:** Die Arbeitsauftrags- und Kontext-Dateien (`SESSION_CONTEXT*.md`, `PHASE_*.md`) dürfen **niemals** mit-committet werden (vor jedem Commit `git status` prüfen und nur die geänderten Produktiv-/Testdateien via `git add <file>` stagen!).

---

## 3. Test-Befehle

Nutze für die Verifikation die folgenden Gradle-Befehle (bzw. den `gradle-test-runner` Skill):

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

### Schritt 1.1: Exaktes `xs:integer`-Casting und `FORG0001`-Propagierung in `NodeSequence`

#### Problem & Ursache
In `../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java` (`castStringToTargetType`, Zeilen 246–296) existieren zwei gravierende W3C-Konformitätsfehler bei der Atomisierung schema-annotierter Knoten:
1. Für `INTEGER_TYPES` (Zeilen 256–260) wird `raw.trim()` über `(long) Double.parseDouble(str)` geparst. Dadurch gehen bei Ganzzahlen $> 2^{53}$ (`9007199254740993`) stillschweigend die unteren Bits verloren, und Strings wie `"1e5"` oder `"3.14"` werden fälschlich als `xs:integer` akzeptiert.
2. Im `catch (Exception _)`-Block (Zeilen 293–295) werden ungültige lexikalische Werte bei expliziter Typ-Annotation verschluckt und stillschweigend als `UntypedAtomic.of(raw)` zurückgegeben, statt den vorgeschriebenen dynamischen Fehler `FORG0001` zu werfen.

#### Aufgaben
1. **`NodeSequence.castStringToTargetType` (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java`) korrigieren**:
   - Ersetze für `INTEGER_TYPES` den Aufruf `(long) Double.parseDouble(str)` durch exaktes Ganzzahl-Parsing:
     - Versuche zuerst `Long.parseLong(str)` → `IntegerItem.of(long)`.
     - Falls `NumberFormatException` wegen Überlauf auftritt, parse mit `new BigInteger(str)` → `IntegerItem.of(BigInteger)` (sofern das Subtyp-Constraint wie `xs:int`, `xs:long`, `xs:short`, `xs:byte`, `xs:unsignedLong` etc. eingehalten wird; bei Verletzung der Wertebereichsgrenzen des konkreten Subtyps ist `XsltErrorException` mit `FORG0001` zu werfen).
   - Entferne das stille Fallback `return UntypedAtomic.of(raw);` im `catch`-Block und wirf stattdessen eine `XsltErrorException("FORG0001", "Invalid lexical value '" + raw + "' for type " + typeName)`.
2. **Unit-Tests ergänzen**:
   - Erstelle/erweitere einen Test in `../../runtime/src/test/java/de/lyca/dagny/runtime/xdm`, der:
     - 64-Bit- und `BigInteger`-Werte $> 2^{53}$ verlustfrei atomisiert,
     - ungültige lexikalische Werte (z. B. `"abc"` oder `"1.5"` für `xs:integer`) auf `FORG0001` prüft.

#### Verifikation
```bash
./gradlew :runtime:test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=type
```

#### Commit
```text
fix(xdm): use exact integer parsing and propagate FORG0001 in NodeSequence atomization
```

---

### Schritt 1.2: W3C-konforme `xs:float`-Typ-Promotion und `sealed interface NumericItem`

#### Problem & Ursache
1. In `../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java` (`compareAtomicPair`, Zeilen 795–800) werden `FloatItem` und `DoubleItem` identisch behandelt (`a instanceof DoubleItem || a instanceof FloatItem || b instanceof DoubleItem || b instanceof FloatItem` → Konvertierung beider Seiten nach `double`).
   - Laut XPath 3.1 §B.2 (Numeric Type Promotion) muss der Vergleich von `xs:float` mit `xs:decimal` oder `xs:integer` beide Operanden zu **`xs:float`** (32-Bit IEEE 754) promoten, **nicht** zu `xs:double`. Durch den `double`-Upmix liefert `xs:float('1.1') eq 1.1` ein falsches Ergebnis (`false` statt `true`).
2. `NumericOperations` (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java`) verwendet noch manuelle `instanceof`-Kaskaden und ein privates `enum NumKind`, statt `NumericItem` als `sealed interface` mit erschöpfendem Pattern Matching zu nutzen.

#### Aufgaben
1. **`NumericItem` als `sealed interface` modellieren (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm`)**:
   - Erstelle (bzw. erweitere) `public sealed interface NumericItem extends AtomicItem permits IntegerItem, DecimalItem, FloatItem, DoubleItem`.
   - Lass `IntegerItem`, `DecimalItem`, `FloatItem` und `DoubleItem` dieses Interface implementieren.
2. **`NumericOperations` auf Exhaustive Pattern Matching umstellen (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java`)**:
   - Ersetze `classify(AtomicItem)` und `enum NumKind` durch direktes Pattern Matching über `NumericItem` (`switch (item) { case DoubleItem d -> ...; case FloatItem f -> ...; case DecimalItem dec -> ...; case IntegerItem i -> ...; }`).
   - Stelle eine zentrale statische Vergleichsmethode `NumericOperations.compare(NumericItem a, NumericItem b)` bereit, die exakt die W3C-Promotionshierarchie einhält:
     - Wenn einer der Operanden `DoubleItem` ist → Vergleich in `double` (inkl. korrekter `NaN`-Behandlung).
     - Sonst wenn einer der Operanden `FloatItem` ist → Promotion des anderen Operanden nach `float` (`i.toBigInteger().floatValue()` bzw. `dec.value().floatValue()`) und Vergleich in `float`.
     - Sonst wenn einer der Operanden `DecimalItem` ist → exakter Vergleich via `BigDecimal.compareTo`.
     - Sonst (`IntegerItem` vs. `IntegerItem`) → Fast-Path `Long.compare` bzw. `BigInteger.compareTo`.
3. **`TransformExpressionHelper.compareAtomicPair` bereinigen (`runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java:795-820`)**:
   - Delegiere numerische Vergleiche in `compareAtomicPair` direkt an `NumericOperations.compare(...)` (beachte dabei weiterhin die spezielle `NaN`-Semantik für `<, <=, >, >=, =, !=`).
4. **Unit-Tests ergänzen**:
   - Teste `xs:float('1.1') eq 1.1` (`true`), `xs:double('1.1') eq 1.1` (`false`), sowie `NaN`-Vergleiche für `xs:float` und `xs:double`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=expr
```

#### Commit
```text
fix(xpath): preserve xs:float type promotion in numeric comparisons
```

---

### Schritt 1.3: Transitive `op:same-key`-Semantik und kanonisches Hashing in `MapItem`

#### Problem & Ursache
In `../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java` (`ItemKey`, Zeilen 298–455) ist die Map-Key-Äquivalenz (`op:same-key` gemäß XPath 3.1 Functions & Operators §17.1.1) fehlerhaft implementiert:
1. `computeHash` (Zeile 313) berechnet den Hashcode für alle numerischen Typen über `Double.hashCode(toDouble(item))`.
2. `numericEquals` (Zeilen 428–450) vergleicht `IntegerItem` und `DecimalItem` exakt via `BigDecimal`, fällt aber bei Beteiligung von `FloatItem` oder `DoubleItem` auf `Double.compare(toDouble(a), toDouble(b)) == 0` zurück.
3. **Verletzung des `Object.hashCode`/`equals`-Kontrakts und der Transitivität:**
   - Für $a = \text{xs:integer}(9007199254740992)$, $b = \text{xs:double}(9007199254740992\text{e}0)$ und $c = \text{xs:integer}(9007199254740993)$ gilt aktuell: `numericEquals(a, b) == true` und `numericEquals(b, c) == true` (da beide `long`-Werte auf denselben `double` fallen), aber `numericEquals(a, c) == false`! Das korrumpiert `HashMap`-Buckets und verstößt gegen XPath 3.1 `op:same-key`.
   - Laut W3C XPath 3.1 F&O §17.1.1 gilt für alle numerischen Schlüssel (außer `NaN`, `+INF`, `-INF`): Zwei numerische Schlüssel $k_1, k_2$ sind genau dann `same-key`, wenn sie exakt denselben mathematischen Wert im unendlichen Dezimalraum (d. h. konvertiert über `new BigDecimal(double)` / `new BigDecimal(float)` – **nicht** `BigDecimal.valueOf(double)`!) besitzen.

#### Aufgaben
1. **Exakte mathematische `BigDecimal`-Repräsentation für endliche Zahlen in `MapItem.ItemKey` (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java`)**:
   - Konvertiere endliche numerische Schlüssel (`IntegerItem`, `DecimalItem`, endliche `FloatItem`/`DoubleItem`) für `op:same-key` in ihren exakten mathematischen `BigDecimal`-Wert:
     - `IntegerItem`: `BigDecimal.valueOf(long)` bzw. `new BigDecimal(BigInteger)`
     - `DecimalItem`: `dec.value()`
     - Endliches `DoubleItem`: `new BigDecimal(d.value())` (exakter binärer IEEE-754-Wert als Dezimalzahl!)
     - Endliches `FloatItem`: `new BigDecimal((double) f.value())`
   - Normalisiere den `BigDecimal` mit `stripTrailingZeros()` (und behandle `BigDecimal.ZERO` einheitlich), sodass `computeHash` über `canonicalBigDecimal.hashCode()` und `numericEquals` über `bdA.compareTo(bdB) == 0` sowohl **100 % transitiv** als auch **`hashCode`/`equals`-konsistent** sind.
   - Behandle `NaN` (`op:same-key(NaN, NaN)` ist `true`!), `+INF` und `-INF` explizit vor der `BigDecimal`-Konvertierung.
2. **Unit-Tests ergänzen**:
   - Teste Maps mit Schlüsseln $2^{53}$, $2^{53}+1$ und `xs:double(9007199254740992e0)`, sowie `NaN` als Map-Key (`map:get`, `map:contains`, `XQDY0137` bei doppelten Schlüsseln).

#### Verifikation
```bash
./gradlew :runtime:test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=map
```

#### Commit
```text
fix(xdm): enforce transitive op:same-key semantics and canonical numeric hashing in MapItem
```

---

### Schritt 1.4: Strikte Kardinalitäts- und `xs:integer`-Prüfungen für Arrays, `to` und `||`

#### Problem & Ursache
1. **`ArrayItem.invoke` (`runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java:128-139`)**:
   - Prüft nur `args.get(0).first()` und ignoriert sowohl die Kardinalität des Arguments (leere Sequenz `()` oder Sequenz mit $>1$ Items müssen `XPTY0004` werfen) als auch den exakten Typ (`$array(1.5)` oder `$array("1")` rufen einfach `Number.intValue()` bzw. `Integer.parseInt()` auf, statt bei Nicht-`xs:integer` `XPTY0004` zu werfen).
2. **Range-Operator `to` (`runtime/src/main/java/de/lyca/dagny/runtime/xpath/XPathOperatorEvaluator.java:142-151`)**:
   - Prüft nicht, ob die Operanden mehr als 1 Item enthalten (`(1, 2) to 5` muss `XPTY0004` werfen, aktuell wird stillschweigend `.first()` genommen) und prüft nicht, ob die atomisierten Operanden tatsächlich vom Typ `xs:integer` oder `xs:untypedAtomic` sind (`1.5 to 5` muss `XPTY0004` werfen).
3. **String-Concat-Operator `||` (`runtime/src/main/java/de/lyca/dagny/runtime/xpath/XPathOperatorEvaluator.java:153-158`)**:
   - Ruft `leftVal.stringValue()` direkt auf der Gesamtsequenz auf. Für Sequenzen mit mehr als einem Item (`('a', 'b') || 'c'`) schreibt XPath 3.1 (`fn:concat`-Semantik) zwingend `XPTY0004` vor.

#### Aufgaben
1. **`ArrayItem.invoke` (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java`) härten**:
   - Prüfe `args.size() == 1`.
   - Atomisiere das Argument `Sequence idxSeq = args.get(0)`. Wenn `idxSeq.isEmpty()` oder `idxSeq.size() > 1`, wirf `XsltErrorException("XPTY0004", "Array index must be a single xs:integer")`.
   - Atomisiere das einzelne Item (`NodeItem` / `UntypedAtomic` → Cast nach `xs:integer`, bei Fehler `FORG0001`/`XPTY0004`). Wenn das resultierende atomare Item kein `IntegerItem` ist (z. B. `DecimalItem`, `DoubleItem`, `StringItem`), wirf `XPTY0004`.
   - Wenn der Index außerhalb von `1..size()` liegt (auch bei `IntegerItem`-Werten außerhalb des `int`-Bereichs), wirf `FOAY0001`.
2. **Range-Operator `to` in `XPathOperatorEvaluator` (`runtime/src/main/java/de/lyca/dagny/runtime/xpath/XPathOperatorEvaluator.java`) härten**:
   - Wenn `leftVal.isEmpty() || rightVal.isEmpty()`, gib `EmptySequence.INSTANCE` zurück (sofern der andere Operand ebenfalls leer oder ein gültiger einzelner `xs:integer` ist – prüfe beide Operanden auf Kardinalität $\le 1$ und Typ `xs:integer`/`xs:untypedAtomic`, sonst `XPTY0004`).
3. **Concat-Operator `||` in `XPathOperatorEvaluator` härten**:
   - Atomisiere `leftVal` und `rightVal`. Wenn eine der beiden atomisierten Sequenzen mehr als 1 Item enthält (`size() > 1`), wirf `XPTY0004`.
   - Konvertiere das einzelne atomare Item (bzw. `""` bei leerer Sequenz) mit `stringValue()`.
4. **Unit-Tests ergänzen**:
   - Schreibe gezielte Negativ-Tests für `$arr(())`, `$arr((1, 2))`, `$arr(1.5)`, `(1, 2) to 5`, `1.5 to 5` und `('a', 'b') || 'c'`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=array
```

#### Commit
```text
fix(xpath): enforce cardinality and integer type checks for array invocation, range, and concat operators
```

---

### Schritt 1.5: W3C-konforme Default-Prioritäten für Predicate- und Union-Patterns

#### Problem & Ursache
1. **`PriorityCalculator` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java:17-34`)**:
   - `case Pattern.PredicatePattern _ -> 1.0;` (Zeile 32) vergibt pauschal Priorität `1.0`. Laut W3C XSLT 3.0 §6.4 hat ein Pattern der Form `.[P]` (ein `ContextItemPattern` gefolgt von einem oder mehreren Prädikaten) die Default-Priorität **`0.25`** (und ohne Prädikat `.` die Priorität `-0.5`).
2. **`RuleBook` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleBook.java:51-86`)**:
   - Wenn ein `<xsl:template match="foo | bar/baz">` kein explizites `priority`-Attribut besitzt, muss laut XSLT 3.0 §6.4 jeder Zweig eines Top-Level-`UnionPattern` (`|` / `union`) so behandelt werden, als wäre es eine separate Template-Regel mit ihrer **eigenen** Default-Priorität (hier `0.0` für `foo` und `0.5` für `bar/baz`).
   - Aktuell wird in `StylesheetParser` / `RuleBook` nur einmal die Priorität für das gesamte `UnionPattern` berechnet (`0.5`), bevor `addRuleForPattern` rekursiv über die `UnionPattern`-Zweige absteigt. Dadurch erhält `foo` fälschlich die Priorität `0.5` statt `0.0`.

#### Aufgaben
1. **`PriorityCalculator.calculateDefaultPriority` (`../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java`) korrigieren**:
   - Prüfe bei `Pattern.PredicatePattern pp`: Wenn das innerste Basis-Pattern (auch bei geschachtelten Prädikaten `.[P1][P2]`) ein `Pattern.ContextItemPattern` ist, gib **`0.25`** zurück (sonst `0.5`, bzw. bei eingeklammerten Top-Level-Patterns mit Prädikat `(P)[pred]` `0.5` gemäß Tabelle in XSLT 3.0 §6.4).
2. **Top-Level-`UnionPattern`-Prioritäten pro Zweig berechnen**:
   - Prüfe in `StylesheetParser` / `TemplateRule` / `RuleBook.addRule`: Wenn das Template **keine** explizite `@priority` im XML besaß und das `match`-Pattern auf Top-Level ein `Pattern.UnionPattern` ist, muss beim Aufspalten der Union-Zweige in `RuleBook` für jeden Top-Level-Zweig seine eigene Default-Priorität via `PriorityCalculator.calculateDefaultPriority(branch)` verwendet werden.
   - Wurde hingegen `@priority` explizit im `<xsl:template>` angegeben, behalten alle Zweige diese explizite Priorität.
3. **Unit- und W3C-Tests prüfen**:
   - Ergänze Unit-Tests in `PriorityCalculatorTest` / `RuleBookTest` für `match=".[@id]"` (`0.25`) und `match="a | b/c"` (`0.0` für `a`, `0.5` für `b/c`).
   - Führe die komplette W3C-Testsuite aus; falls durch die Spezifikationsfixes zusätzliche Tests grün werden, aktualisiere `expected-pass.txt` entsprechend.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
fix(xslt): align default template priorities for predicate and union patterns with XSLT 3.0 spec
```

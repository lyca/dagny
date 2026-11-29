# Session Context: Phase 18 – `fn:deep-equal` für Maps/Arrays (`FOTY0015`), Lookup (`?`), Array-HOFs & Cast-Konformität

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 18** der Dagny-Architektur-Roadmap: **Behebung der `FOTY0015`-Fehlklassifikation von Arrays/Maps in `fn:deep-equal`, Vervollständigung des XPath-3.1-Lookup-Operators (`?`) und der `array:*`-Higher-Order-Funktionen sowie Schließung der verbleibenden `CastExpr`/`CastableExpr`-, `xs:base64Binary`/`xs:hexBinary`- und `fn:round`-Lücken**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 800 LOC anwachsen.
4. **Keine Test-Hacks:** Nur saubere, generische Spezifikationslogik implementieren.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (18.1, 18.2, 18.3, 18.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Die QT3-Fehleranalyse zeigt in diesen vier Bereichen zusammen **über 400 fehlgeschlagene Tests**:
1. **`err:FOTY0015` bei `fn:deep-equal` auf `ArrayItem` / `MapItem` (~124 QT3-Fehler):**
   - In XPath 3.1 (F&O Section 14.2.1 `fn:deep-equal`) sind Maps und Arrays zwar Subtypen von `function(*)`, aber `fn:deep-equal` definiert explizite rekursive Gleichheitsregeln für `map(*)` und `array(*)`!
   - Der Fehlercode **`FOTY0015`** darf **nur** geworfen werden, wenn ein Item ein `FunctionItem` ist, das **weder** ein `MapItem` **noch** ein `ArrayItem` ist!
   - Prüfe außerdem, wo sonst `FOTY0015` (oder `FOTY0013` bei Atomisierung `fn:data()` – Achtung: Atomisierung eines `ArrayItem` flacht das Array in XPath 3.1 rekursiv ab und wirft **kein** `FOTY0013`, während Atomisierung eines `MapItem` oder normalen `FunctionItem` `FOTY0013` wirft!) ausgelöst wird.
2. **Lookup-Operator (`?`) & `array:*` Higher-Order Functions (~95 QT3-Fehler):**
   - In `prod-Lookup` (47 Fehler) scheitern Tests bei unärem Lookup (`?key`, `?1`, `?*` auf dem Context-Item `.`), Sequenz-Lookups (`($map1, $map2)?key`), Integer-Keys außerhalb der Array-Grenzen (`FOAY0001`), negativen/nicht-ganzzahligen Keys (`XPTY0004`) oder Lookup auf Knoten/atomaren Werten (`XPTY0004`).
   - In `array:filter#2`, `array:fold-left#3`, `array:fold-right#3`, `array:for-each#2`, `array:for-each-pair#3`, `array:sort#1/#2/#3` und `fn:apply#2` scheitern ~48 Tests (teilweise wegen `XPST0017` oder fehlender HOF-Callback-Invocation mit `DynamicCallContext`/Controller).
3. **`CastExpr` / `CastableExpr`, `xs:base64Binary` / `xs:hexBinary` & `fn:round` (~200+ QT3-Fehler):**
   - **`xs-base64Binary` (34 Fehler):** Strikte RFC-2045-/XSD-Base64-Validierung (Anzahl der Base64-Zeichen muss Vielfaches von 4 sein; Padding `=` nur am Ende; bei `==` müssen die unteren 4 Bits des zweiten Zeichens `0` sein; bei `=` müssen die unteren 2 Bits des dritten Zeichens `0` sein! Ungültige Strings werfen `FORG0001`).
   - **`fn-round` (47 Fehler):** `fn:round($arg, $precision)` mit negativer `$precision` (z. B. `round(1234, -2)` $\rightarrow$ `1200`), Half-toward-Positive-Infinity-Regel für `xs:decimal`/`xs:integer` vs. `xs:float`/`xs:double`, sowie Erhaltung von `-0.0e0` / `NaN` / `INF`.
   - **`prod-CastExpr` & `prod-CastableExpr`:** Edge-Cases bei abgeleiteten Typen (`xs:NMTOKEN`, `xs:Name`, `xs:NCName`, `xs:ID`, `xs:ENTITY`, `xs:language`, `xs:unsignedLong`, `xs:byte`, `xs:short`), `xs:QName` / `xs:NOTATION` (nur aus String-Literal bzw. in XPath 3.1 aus `xs:string`/`xs:untypedAtomic` mit gültigem In-Scope-Präfix, sonst `FONS0004` / `FORG0001` / `XPTY0004`).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 18.1: `fn:deep-equal` & Atomisierung (`fn:data`) für `ArrayItem` und `MapItem`
1. **Prüfe `fn-deep-equal-arrays-1..*` und die Implementierung von `fn:deep-equal`:**
   - Stelle sicher, dass `fn:deep-equal($p1, $p2[, $collation])`:
     - Für zwei **`ArrayItem`s**: `true` genau dann liefert, wenn beide dieselbe Länge (`size()`) haben und für jedes Member-Paar `(a.get(i), b.get(i))` rekursiv `deep-equal(a.get(i), b.get(i), collation)` gilt!
     - Für zwei **`MapItem`s**: `true` genau dann liefert, wenn beide dieselbe Anzahl Einträge haben und für jeden Schlüssel `k1` in `map1` ein nach Map-Key-Same-Key-Semantik passender Schlüssel `k2` in `map2` existiert, sodass die zugehörigen Werte rekursiv `deep-equal(v1, v2, collation)` sind!
     - Ein `ArrayItem` verglichen mit einem Nicht-Array (oder `MapItem` mit Nicht-Map) liefert `false` (sofern keines der beiden ein echtes Function-Item ist; enthält eines der beiden jedoch ein allgemeines `FunctionItem` – auch tief verschachtelt innerhalb eines Arrays oder einer Map! –, muss **`FOTY0015`** geworfen werden!).
   - Prüfe außerdem `XdmCoercion.atomize(...)` / `fn:data(...)`:
     - Ein `ArrayItem` wird bei der Atomisierung rekursiv Element für Element atomisiert!
     - Ein `MapItem` oder allgemeines `FunctionItem` wirft bei der Atomisierung **`FOTY0013`**.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-deep-equal` und `-PtestSet=fn-data` aus.
   - **Commit:** `fix(runtime): support recursive ArrayItem and MapItem comparison in fn:deep-equal without false FOTY0015`

### Schritt 18.2: Lookup-Operator (`?`), `array:*` HOF-Funktionen & `fn:apply`
1. **Vervollständigung des Lookup-Operators (`?`) in `MapArrayRuntimeHelper` & `XPathCollectionAndFilterEvaluator`:**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/prod/Lookup/_Lookup.xml`.
   - Stelle sicher, dass:
     - Unärer Lookup (`?key`, `?1`, `?*`, `?(expr)`) das aktuelle Context-Item auswertet (wirft `XPDY0002`, wenn Focus absent ist).
     - Wenn die linke Seite von `E?K` eine Sequenz aus mehreren Items ist, wird der Lookup auf **jedes Item** der Sequenz angewandt und die Ergebnisse werden in Reihenfolge konkateniert.
     - Ist ein Item auf der linken Seite weder ein `MapItem` noch ein `ArrayItem` (z. B. ein Knoten, Atom oder allgemeines FunctionItem), wird **`XPTY0004`** geworfen!
     - Ist das Ziel ein `ArrayItem`:
       - Bei `?*` werden alle Array-Members (`Sequence`) in Reihenfolge konkateniert.
       - Bei KeySpecifier `K` wird `K` atomisiert; jedes atomare Item muss ein `xs:integer` sein (sonst **`XPTY0004`**!). Liegt der 1-basierte Index außerhalb `[1 .. array.size()]`, wird **`FOAY0001`** geworfen!
2. **Registrierung & HOF-Aufruf von `array:filter#2`, `array:fold-left#3`, `array:fold-right#3`, `array:for-each#2`, `array:for-each-pair#3`, `array:sort#1/#2/#3` und `fn:apply#2`:**
   - Stelle sicher, dass alle `array:*`-Funktionen und `fn:apply#2` in `FunctionRegistry` registriert sind, im Bytecode-Compiler (`XPathFunctionBytecodeCompiler`) unterstützt werden und über `fn:function-lookup` sowie `NamedFunctionRef` (`array:sort#1`, `array:filter#2` etc.) gefunden werden.
   - Prüfe `../../test-harness/build/qt3-test-suite/fn/apply/_apply.xml` (`fn-apply-01..13`, Fehlercode **`FOAP0001`** wenn die Arity der Funktion nicht mit `array:size($array)` übereinstimmt!).
3. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=prod-Lookup`, `-PtestSet=fn-apply`, `-PtestSet=array-filter`, `-PtestSet=array-fold-left`, `-PtestSet=array-fold-right`, `-PtestSet=array-for-each`, `-PtestSet=array-sort` aus.
   - **Commit:** `fix(runtime,compiler): complete XPath 3.1 lookup operator, fn:apply, and array HOF functions`

### Schritt 18.3: `xs:base64Binary`, `fn:round` & `CastExpr`/`CastableExpr` Edge-Cases
1. **`xs:base64Binary` & `xs:hexBinary` (`../../test-harness/build/qt3-test-suite/xs/base64Binary`):**
   - Implementiere strikte Base64-Lexikal-Validierung nach XSD 1.0/1.1 Part 2 Section 3.2.16:
     - Nach Entfernen aller XML-Whitespaces (`#x9`, `#xA`, `#xD`, `#x20`) muss die Länge durch 4 teilbar sein.
     - Nur `[A-Za-z0-9+/]` sowie `=` am Ende erlaubt.
     - Bei `==` am Ende muss das vorletzte Base64-Zeichen aus `[AQgw]` sein (die unteren 4 Bits müssen `0000` sein!).
     - Bei einzelnem `=` am Ende muss das vorletzte Base64-Zeichen aus `[AEIMQUYcgkosw048]` sein (die unteren 2 Bits müssen `00` sein!).
     - Verstöße werfen **`FORG0001`**.
2. **`fn:round($arg[, $precision])` (`../../test-harness/build/qt3-test-suite/fn/round`):**
   - Prüfe die fehlgeschlagenen Tests in `fn-round`:
     - Negative `$precision` (z. B. `round(150, -2)` $\rightarrow$ `200`, `round(-150, -2)` $\rightarrow$ `-100`) auf `xs:integer`, `xs:decimal`, `xs:float`, `xs:double`.
     - Erhaltung des abgeleiteten Typs (ein `xs:short` oder `xs:integer` liefert `xs:integer`, ein `xs:float` liefert `xs:float`).
     - Extrem große `$precision`-Werte (z. B. `round(1.5, 1000000)` oder `round(1.5, -1000000)`) dürfen keinen `ArithmeticException`-Overflow oder OOM in `BigDecimal.setScale` auslösen!
3. **`prod-CastExpr` & `prod-CastableExpr` Top-Cluster:**
   - Analysiere die häufigsten verbleibenden Fehler in `prod-CastExpr`, `prod-CastableExpr` und `prod-CastExpr.derived` (z. B. `xs:Name`, `xs:NCName`, `xs:NMTOKEN`, `xs:language`, `xs:duration`-Subtypen, Float/Double-Underflow/Overflow, QName-Casts) und behebe diese in `XdmCoercion` / `TypeValidator`.
4. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=xs-base64Binary`, `-PtestSet=fn-round`, `-PtestSet=prod-CastExpr`, `-PtestSet=prod-CastableExpr`, `-PtestSet=prod-CastExpr.derived` aus.
   - **Commit:** `fix(runtime): harden xs:base64Binary validation, fn:round negative precision, and XSD type casts`

### Schritt 18.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 18 deep-equal, lookup, and cast conformance fixes`

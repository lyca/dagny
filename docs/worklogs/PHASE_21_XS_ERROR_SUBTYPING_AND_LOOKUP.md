# Session Context: Phase 21 – `xs:error`-Typsystem, Funktions-/Map-/Array-Subtyping (`InstanceofExpr`, `ArrayTest`) & Lookup-Abschluss

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 21** der Dagny-Architektur-Roadmap: **Vollständige Implementierung des XSD-1.1-/XPath-3.1-Leermengen-Union-Typs `xs:error`, präzises Subtyping für `function(...)`, `map(K, V)` und `array(T)` in `instance of` / `treat as`, sowie Schließung der verbleibenden `prod-Lookup`- und `prod-UnaryLookup`-Lücken**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`, Baseline 10.764) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`, Baseline 19.354) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe und `-PupdateExpectedPass=true` zum Aktualisieren der Baseline nach verifizierten 0 Regressionen).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen! Jede Konformitätsverbesserung muss streng auf der W3C XPath 3.1 / XSLT 3.0 Spezifikation beruhen.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (21.1, 21.2, 21.3, 21.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Die aktuelle Analyse der verbleibenden 893 QT3-Fehler zeigt in diesem Themenblock **~115 konzentrierte Fehler**:
1. **`xs-error` (23 Fehler):**
   - `xs:error` ist in XSD 1.1 / XPath 3.1 ein Built-in-Union-Typ mit leerem Wertebereich (kein Item ist jemals eine Instanz von `xs:error`).
   - Aktuell fehlen `xs:error#1` als Konstruktorfunktion (`XPST0017: Unknown function: xs:error#1` und `Unknown function reference: xs:error#1`) sowie die korrekte Cast-/Castable-/InstanceOf-Semantik:
     - `xs:error(())` $\rightarrow$ `()` (leere Sequenz), `xs:error($nonEmpty)` $\rightarrow$ **`FORG0001`** (bzw. `XPTY0004` bei $>1$ Item).
     - `() cast as xs:error?` $\rightarrow$ `()`, `$x cast as xs:error` $\rightarrow$ **`FORG0001`** (bei nicht-leerem `$x`) bzw. `XPTY0004` (bei `()` ohne `?`).
     - `$x castable as xs:error` $\rightarrow$ immer `false()`, `() castable as xs:error?` $\rightarrow$ `true()`.
     - `$x instance of xs:error` $\rightarrow$ immer `false()`, `() instance of xs:error?` / `xs:error*` $\rightarrow$ `true()`.
2. **`prod-InstanceofExpr` (20 Fehler) & `prod-ArrayTest` (13 Fehler):**
   - In `prod-ArrayTest` (`ArrayTest-012..015`) und `prod-InstanceofExpr` (`instanceof110`, `111`, `128` etc.):
     - Funktions-, Map- und Array-SequenceTypes (`function(xs:integer) as xs:string`, `map(xs:string, xs:integer+)`, `array(xs:integer)`):
       - **Kovarianz/Kontravarianz für `function(P1, ...) as R`:** Eine Funktion `F` matcht `function(P1, ...) as R` genau dann, wenn `arity(F) == N`, der Return-Typ von `F` Subtyp von `R` ist (kovariant) und jeder erwartete Parametertyp `Pi` Subtyp des Parametertyps von `F` ist (kontravariant!).
       - **`map(K, V)`:** Ein `MapItem` matcht `map(K, V)` genau dann, wenn **jeder** Key in der Map dem `AtomicItemType K` entspricht und **jeder** Value der Map dem `SequenceType V` entspricht (eine leere Map `map{}` matcht jeden `map(K, V)`!).
       - **`array(T)`:** Ein `ArrayItem` matcht `array(T)` genau dann, wenn **jedes** Member-Element im Array dem `SequenceType T` entspricht (ein leeres Array `[]` matcht jeden `array(T)`!).
     - Prüfe zudem `ArrayTest-012..015` auf etwaige Parser-/Grammatik-Lücken bei `array(T)`-Typausdrücken und `MapTest`/`ArrayTest` in `XPath31.g4` / `SequenceTypeParser`.
3. **`prod-Lookup` (37 Fehler) & `prod-UnaryLookup` (20 Fehler) = 57 Fehler:**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/prod/Lookup` und `prod/UnaryLookup/`:
     - Unärer Lookup (`?key`, `?1`, `?*`, `?(expr)`) innerhalb von Prädikaten (`$maps[?a = 1]`), Simple-Map-Ausdrücken (`$maps ! ?a`), Pfad-Schritten (`$maps/?a`) und auf verschachtelten Arrays/Maps.
     - Postfix-Lookup mit komplexen KeySpecifiers (`?(1, 2)`, `?()`, `?($k)`), Schlüssel-Atomisierung (`map{1: 'a'}?1` vs. `map{'1': 'a'}?('1')`), fehlende Map-Keys (liefern `()`, keinen Fehler!) vs. Out-of-Bounds-Array-Indizes (`FOAY0001`), Typfehler auf Nicht-Map/Nicht-Array (`XPTY0004`).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 21.1: Vollständige Unterstützung von `xs:error` & `xs:error#1`
1. **Registrierung & Semantik von `xs:error`:**
   - Ergänze `AtomicType.ERROR` / `AtomicItemType` / `SequenceTypeParser` um `xs:error`.
   - Registriere `xs:error#1` in `FunctionRegistry` (und unterstütze `xs:error#1` in `NamedFunctionRef`, `fn:function-lookup`, `XPathFunctionBytecodeCompiler` und `ConstantFolder`!).
   - Implementiere die exakten `cast as xs:error[?]`, `castable as xs:error[?]`, `instance of xs:error[*?+]` und `treat as xs:error[...]` Regeln in `XsCastHelper` und `TypeValidator`.
2. **Verifikation & Commit:**
   - Schreibe Unit-Tests und führe `./gradlew :test-harness:qt3Test -PtestSet=xs-error` aus.
   - **Commit:** `feat(runtime,compiler): implement xs:error union type, constructor, and cast/instanceof semantics`

### Schritt 21.2: Präzises Subtyping für `function(...)`, `map(K, V)` und `array(T)` (`prod-InstanceofExpr`, `prod-ArrayTest`)
1. **Untersuche die 20 Fehler in `-PtestSet=prod-InstanceofExpr` und 13 Fehler in `-PtestSet=prod-ArrayTest`:**
   - Behebe fehlende Parser-Regeln für `array(...)` / `map(...)` / `function(...)` in `XPath31.g4` / `SequenceTypeParser` (z. B. `ArrayTest-012..015`).
   - Implementiere bzw. vervollständige die Subtyping-Regeln in `TypeValidator` / `SequenceType` (ggf. in einer kleinen Helferklasse `FunctionTypeSubtyping.java` < 300 LOC):
     - Rekursive Typprüfung für `map(K, V)` (inkl. `map(*)` und leerer Maps) und `array(T)` (inkl. `array(*)` und leerer Arrays).
     - Korrekte Kovarianz/Kontravarianz bei `function(P1, ...) as R` sowie bei `MapItem` als `function(xs:anyAtomicType) as item()*` und `ArrayItem` als `function(xs:integer) as item()*`!
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=prod-InstanceofExpr`, `-PtestSet=prod-ArrayTest` und `-PtestSet=prod-MapTest` aus.
   - **Commit:** `fix(compiler,runtime): complete function, map, and array SequenceType parsing and subtyping`

### Schritt 21.3: Vollständige Konformität von `prod-Lookup` & `prod-UnaryLookup`
1. **Untersuche die 37 Fehler in `-PtestSet=prod-Lookup` und 20 Fehler in `-PtestSet=prod-UnaryLookup`:**
   - Prüfe `XPath31.g4`, `XPathParser`, `XPathMapArrayBytecodeCompiler`, `MapArrayRuntimeHelper` und `XPathCollectionAndFilterEvaluator`:
     - Stelle sicher, dass `UnaryLookup` (`?NCName`, `?IntegerLiteral`, `?(Expr)`, `?*`) sowohl im Bytecode-Compiler als auch im AST-Evaluator den aktuellen dynamischen Kontext-Item-Fokus (inkl. Fokus innerhalb von Prädikaten `[...]`, `!` und `/`!) nutzt und bei absentem Fokus `XPDY0002` wirft.
     - Stelle sicher, dass Postfix-Lookup auf Sequenzen, Mehrfach-KeySpecifiers `?(1, 2)`, leeren KeySpecifiers `?()`, verketteten Lookups (`$x?a?b?1`) und Fehlerfällen (`XPTY0004`, `FOAY0001`) exakt nach XPath 3.1 Section 3.11.3 arbeitet.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=prod-Lookup` und `-PtestSet=prod-UnaryLookup` aus.
   - **Commit:** `fix(compiler,runtime): complete XPath 3.1 postfix and unary lookup semantics`

### Schritt 21.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 21 xs:error, subtyping, and lookup fixes`

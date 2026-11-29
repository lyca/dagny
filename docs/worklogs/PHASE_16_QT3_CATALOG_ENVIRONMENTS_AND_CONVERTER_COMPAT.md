# Session Context: Phase 16 – QT3 Catalog-Environment-Linker, `xs:numeric` Union-Type & Converter-Kompatibilität

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 16** der Dagny-Architektur-Roadmap: **Auflösung globaler `<environment>`-Definitionen aus dem Wurzel-Katalog `catalog.xml` im `W3cCatalogLoader`, vollständige Implementierung des Built-in-Union-Typs `xs:numeric` sowie Normalisierung von `unfolded:literal(...)`-Konverter-Artefakten an Grammatikgrenzen (`#unfolded:literal(N)`, `ArrowPostfix`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (bzw. mit `-PtestSet=...` für gezielte Test-Sets und `-PupdateExpectedPass=true` zum Aktualisieren der Baseline nach verifizierten 0 Regressionen).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten. Achte darauf, dass [`W3cCatalogLoader.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java) (aktuell 836 LOC) durch Auslagerung der Environment-Auflösung in eine eigene Helferklasse `W3cEnvironmentResolver.java` (< 350 LOC) unter 750 LOC sinkt!
4. **Keine Test-Hacks:** Es dürfen niemals testnamenspezifische Weichen oder hartkodierte Antworten eingebaut werden. Alle Verbesserungen müssen generisch und spezifikationskonform sein.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (16.1, 16.2, 16.3) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

1. **~449 QT3-Tests scheitern mit `err:XPDY0002` (Context item is absent), weil globale `<environment>`-Definitionen aus `catalog.xml` fehlen:**
   - In [`W3cCatalogLoader.java:105-143`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java#L105-L143) liest `parseDocument(...)` nur die `<environment>`-Elemente innerhalb der jeweiligen Test-Set-Datei (z. B. `fn/count/_count.xml`).
   - Hunderte Testfälle (z. B. `Count001..014`, `unabbreviatedSyntax-10..25`, `fn-name-*`, `fn-local-name-*`, `fn-root-*`, `fn-lang-*`) referenzieren jedoch `<environment ref="works-mod"/>`, `<environment ref="works"/>`, `<environment ref="staff"/>`, `<environment ref="auction"/>`, `<environment ref="atomic"/>` oder `<environment ref="works-and-staff"/>`.
   - Diese Standard-Environments sind in der Wurzeldatei `catalog.xml` des Testsuite-Verzeichnisses (`../../test-harness/build/qt3-test-suite/catalog.xml` bzw. `w3c-test-suite/catalog.xml`) definiert!
   - Zudem definieren Environments wie `works-and-staff` benannte Quellen mit `<source role="$works" file="docs/works.xml"/>` und `<source role="$staff" file="docs/staff.xml"/>`, die im konvertierten Stylesheet als globale `<xsl:param name="works"/>` / `<xsl:param name="staff"/>` erwartet werden!
2. **> 110 QT3-Tests scheitern mit `err:XPST0051` / `err:XPST0017` bei `xs:numeric`:**
   - Laut XPath 3.1 / XSD 1.1 ist `xs:numeric` ein standardisierter Built-in-Union-Typ aus `(xs:double, xs:float, xs:decimal)` (inkl. `xs:integer` als Subtyp von `xs:decimal`).
   - Aktuell fehlen bzw. scheitern teilweise:
     - Konstruktorfunktion `xs:numeric($arg)`: Muss `$arg` atomisieren und in der Reihenfolge `xs:double` (oder gemäß XPath 3.1 F&O Section 19.2 Union Cast Rules: `xs:double`, `xs:float`, `xs:decimal`? **Achtung – prüfe die exakte W3C-Spezifikation und die Tests `xs-numeric-001..022` in `../../test-harness/build/qt3-test-suite/xs/numeric`!** In `xs-numeric-007..009` wird `xs:numeric("12") instance of xs:double` geprüft – lies `xs-numeric-001.xsl` bis `xs-numeric-022.xsl` vor der Implementierung!).
     - `cast as xs:numeric` und `castable as xs:numeric` (wirft aktuell noch `XPST0051`).
     - `instance of xs:numeric` und `treat as xs:numeric` sowie Funktionsparameter/Return-Typen `as="xs:numeric"`.
3. **~576 QT3-Tests scheitern an Syntaxfehlern durch `unfolded:literal(...)` des W3C-QT3-zu-XSLT-Konverters:**
   - Der offizielle W3C-Konverter (`Qt3toXSLT3converter.xsl`) hat in `prod-NamedFunctionRef` (546 Tests, z. B. `function-literal-001..546`) Ausdrücke wie `Q{http://www.w3.org/2005/xpath-functions}node-name#unfolded:literal(0)` und in `prod-ArrowPostfix` (30 Tests, z. B. `ArrowPostfix-001`) Ausdrücke wie `unfolded:literal(4.54)ceiling` generiert.
   - Da in der XPath-3.1-Grammatik nach `#` zwingend ein `IntegerLiteral` stehen muss, wirft der XPath-Parser aktuell `[XPST0003] mismatched input 'unfolded' expecting IntegerLiteral`.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 16.1: Globale `catalog.xml`-Environments & Sekundär-Dokument-Parameter in `W3cEnvironmentResolver`
1. **Extrahiere `W3cEnvironmentResolver.java` (< 350 LOC) aus [`W3cCatalogLoader.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java):**
   - Wenn `W3cCatalogLoader.load(File testSetFile)` aufgerufen wird, suche vom `testSetFile.getParentFile()` aufwärts (bis maximal 3 Ebenen) nach einer `catalog.xml` im Suite-Root und cache deren geparste Environments statisch pro `catalog.xml`-Pfad.
   - Löse relative Dateipfade (`file="docs/works-mod.xml"`) in den globalen Environments relativ zum Verzeichnis der `catalog.xml` (Suite-Root) auf!
   - Unterstütze in Environments und `<test-case>`-Elementen auch benannte Quellen `<source role="$varName" file="..."/>` (z. B. `role="$works"`, `role="$staff"` in `works-and-staff`):
     - Reiche diese als Dokument-Parameter (Map von Variablenname ohne `$` auf geladene `Document`/`NodeItem`-Sequenz oder Datei-URI) an `W3cTestCase` und `W3cTestSuiteRunner` weiter, sodass `transformer.setParameter("works", docNodeSequence)` vor der Transformation gesetzt wird!
   - Stelle sicher, dass `W3cCatalogLoader.java` dadurch unter **750 LOC** sinkt.
2. **Verifikation & Commit:**
   - Teste gezielt `-PtestSet=fn-count`, `-PtestSet=prod-AxisStep.unabbr`, `-PtestSet=fn-name`, `-PtestSet=fn-local-name`.
   - Prüfe `./gradlew test` und `./gradlew :test-harness:w3cTest`.
   - **Commit:** `feat(harness): resolve global catalog.xml environments and role-bound source parameters`

### Schritt 16.2: Vollständige Unterstützung des Built-in-Union-Typs `xs:numeric`
1. **Lies zuerst `../../test-harness/build/qt3-test-suite/xs/numeric/xs-numeric-001.xsl` bis `022.xsl`:**
   - Prüfe die exakten Anforderungen der W3C-Tests an `xs:numeric`:
     - Reihenfolge der Member-Typen von `xs:numeric` bei `xs:numeric($arg)` / `cast as xs:numeric` (in XSD / XPath 3.1 F&O: wenn ein bereits numerischer Typ wie `xs:integer`, `xs:short`, `xs:decimal`, `xs:float`, `xs:double` auf `xs:numeric` gecastet wird, behält er laut `xs-numeric-013..017` seinen primitiven numerischen Typ bzw. wird bei `xs:string` / `xs:untypedAtomic` gemäß Member-Reihenfolge `xs:double` (bzw. `xs:decimal` / `xs:float` / `xs:double` – prüfe `xs-numeric-007..010`!) konvertiert!).
     - Prüfe `xs-numeric-018` bis `022` auf erwartete Fehlercodes (`FORG0001`, `XPTY0004`).
2. **Implementierung in `runtime` & `compiler`:**
   - Unterstütze `xs:numeric` in `CastExpr`, `CastableExpr` (`TypeValidator`, `XdmCoercion`, `TransformNodeSetAndTypeHelper`), als Konstruktorfunktion `xs:numeric#1` in `FunctionRegistry` / `XPathFunctionBytecodeCompiler` sowie in `InstanceOfExpr`, `TreatExpr` und Funktionssignaturen (`SequenceType`).
3. **Verifikation & Commit:**
   - Schreibe Unit-Tests und führe `./gradlew :test-harness:qt3Test -PtestSet=xs-numeric` sowie `-PtestSet=prod-CastExpr` und `-PtestSet=prod-CastableExpr` aus.
   - **Commit:** `feat(runtime,compiler): implement full xs:numeric union type casting and constructor semantics`

### Schritt 16.3: Normalisierung von `#unfolded:literal(N)` & Update der W3C/QT3-Baselines
1. **Unterstützung von `#unfolded:literal(N)` im XPath-Parser / Pre-Normalizer:**
   - In [`XPathParser.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java):
     - Wenn ein XPath-Ausdruck das vom W3C-QT3-XSLT-Konverter erzeugte Muster `#unfolded:literal(<digits>)` (z. B. `fn:name#unfolded:literal(0)`) enthält, kann `XPathParser` dies vor dem ANTLR-Lexing (nur außerhalb von String-Literalen, oder direkt als Grammatik-/Pre-Normalizer-Regel `#\s*unfolded:literal\(\s*(\d+)\s*\)` $\rightarrow$ `#$1`) in `#<digits>` überführen!
     - Prüfe außerdem `../../test-harness/build/qt3-test-suite/prod/ArrowPostfix` (`ArrowPostfix-001.xsl` etc.), wie `Qt3toXSLT3converter.xsl` den `=>`-Operator übersetzt hat, und ob der Konverter dort ein bekanntes Muster erzeugt hat.
2. **Gesamt-Testlauf & Baseline-Update:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Verifiziere, dass **0 Regressionen** auftreten und dokumentiere die neue Gesamtzahl in der Commit-Message.
   - **Commit:** `fix(compiler,test): normalize QT3 unfolded:literal function arity syntax and update baselines`

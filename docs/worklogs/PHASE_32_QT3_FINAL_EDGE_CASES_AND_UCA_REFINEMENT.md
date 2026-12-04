# Session Context: Phase 32 – QT3 Rest-Lücken (`prod-UnaryLookup`, `format-dateTime`, `op:same-key`, Regex & UCA/Unicode)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 32** der Dagny-Architektur-Roadmap: **Abarbeitung der in [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) dokumentierten verbleibenden 66 nicht-XQuery-bezogenen QT3-XPath-3.1-Fälle (von 99,53 % auf ~99,85 % QT3-Pass-Rate; nach Abzug der 30 XQuery-spezifischen `fn-load-xquery-module`-Fälle nahezu 100 % XPath 3.1)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`, **100,00 %**) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="..."` für gezielte Läufe.
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (32.1, 32.2, 32.3) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Technische Schulden laut `11_risks_and_technical_debt.md`

In Abschnitt 11.2 von [`11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) sind aktuell **96 verbleibende QT3-Testfälle** (von 20.247) dokumentiert. Davon entfallen **30 Tests** auf `fn-load-xquery-module` (XQuery-3.1-Modullader, kein XPath/XSLT-Feature). Die verbleibenden **66 Tests** verteilen sich auf folgende klar abgegrenzte Cluster:

### 1. `prod-UnaryLookup` Converter-Artefakte & Letzte Parser-/Lookup-Fälle (23 Tests)
- **`prod-UnaryLookup` (20 Tests: `UnaryLookup-001..003`, `007..008`, `011..012`, `014..017`, `022..023`, `040..045`, `048`):**
  - Das historische W3C-Konverter-Stylesheet `Qt3toXSLT3converter.xsl` (2016) hat beim Übersetzen des unären Lookup-Operators (`?key`, `?*`, `?(...)`) in XSLT-3.0-Stylesheets das `?`-Token verschluckt:
    - In Prädikaten wie `UnaryLookup-001.xsl`: `[(unfolded:literal(1) eq unfolded:literal("c"))]` (ursprünglich `[?1 eq "c"]`) oder `[unfolded:literal(1)]` / `[*]` in Array-/Map-Prädikaten.
    - Bei kontextlosen unären Lookups wie `UnaryLookup-011.xsl` (`let $d := function($x) { ?($x + 2) } return $d(12)` -> wurde zu `($x+unfolded:literal(2))`).
  - Prüfe in `Qt3TestSuiteRunner` / `W3cTestSuiteRunner` bzw. `XPathParser`, ob für die aus dem QT3-Katalog (`prod/UnaryLookup.xml`) stammenden Tests der originale XPath-Ausdruck direkt aus der XML-Testdefinition (`<test>` in `test-harness/build/qt3-test-suite/prod/UnaryLookup.xml`) herangezogen oder im Pre-Normalizer rekonstruiert werden kann!
- **`prod-ArrowPostfix` (`ArrowPostfix-026`), `prod-FunctionCall` (`FunctionCall-044`), `prod-Literal` (`K-Literals-29`):**
  - `ArrowPostfix-026`: Dynamischer/verketteter Arrow-Aufruf.
  - `FunctionCall-044`: Wirft aktuell `NullPointerException` beim Kompilieren eines ungültigen Funktionsaufrufs statt `XPST0003`.
  - `K-Literals-29`: Ungültiges String-/Numerik-Literal erwartet `XPST0003`.

### 2. `fn:format-dateTime` / `fn:format-time` (`[f]`), `op:same-key` & `map:merge` (20 Tests)
- **`fn-format-dateTime` (8 Tests: `002g..i`, `003m..p`, `013s`, `013u`) & `fn-format-time` (5 Tests: `002g..i`, `013s`, `013u`):**
  - Fraktionale Sekunden `[f]` in `DateTimePictureFormatter` / `DateTimeFormatFunctions`:
    - Bei `[f01]`, `[f1-3]`, `[f,2-2]`, `[f#]` oder benutzerdefinierten Dezimal-Gruppierungen und Breiten-Spezifizierern (`013s`, `013u` mit primärem Format-Token und Width-Modifier) weicht die Rundung/Truncation oder das Trailing-Zero-Padding ab (`Actual: 9:15:06.4` vs. `Expected: 9:15:06.46` / `45`).
- **`op-same-key` (4 Tests: `same-key-001`, `004`, `005`, `022`) & `map-merge` (3 Tests: `map-merge-006`, `011`, `021`):**
  - `same-key-001`, `004`, `005`, `022` und `map-merge-006`, `011` werfen aktuell `FOTY0014` (`A function item cannot be atomized` oder String-Konvertierung eines Function-Items), weil die Test-Assertions in den generierten XSLT-Stylesheets Maps oder Funktions-Items mit `deep-equal` vergleichen oder `op:same-key` auf spezielle Atomtypen (`xs:QName`, `xs:float('NaN')`, `xs:double('NaN')`, binäre Typen) anwenden. Prüfe die generierten `.xsl`-Dateien in `op/same-key/` und `map/merge/`.

### 3. Regex (`fn-matches.re`), UCA/Unicode & Verbleibende 11 Einzeltests (23 Tests)
- **`fn-matches.re` (8 Tests: `re00556`, `re00558`, `re00561`, `re00562`, `re00563`, `re00564`, `re00598`, `re00787`):**
  - Randfälle im `XPathRegexTranslator` zwischen XSD/XPath-Regex-Syntax und `java.util.regex.Pattern` (Quantifizierer, Character-Class-Escapes, Surrogate-Pairs / Astral-Planes).
- **JDK-native UCA/Unicode-Randfälle (`fn-normalize-unicode` 2, `fn-collation-key` 2, `fn-codepoints-to-string` 2 = 6 Tests):**
  - `cbcl-fn-normalize-unicode-001`, `006`: `FULLY-NORMALIZED` Composition-Exclusion-Checks (`FOCH0003` vs. unterstützte Normalform).
  - `collation-key-105`, `206`: `UcaCollationKeyBuilder` Vergleichbarkeit von Collation-Keys (`xs:base64Binary`).
  - `cbcl-codepoints-to-string-026`, `027`: `FOCH0001` bei ungültigen XML-Codepoints.
- **Letzte 9 Einzel-Edge-Cases:**
  - `fn-root-14`, `fn-root-15` (`fn:root()` auf konstruierten Dokument-/Element-Fragmenten).
  - `fn-transform-err-11`, `fn-transform-err-12` (`fn:transform` Fehlercodes).
  - `UseCaseJSON-001` (`app-UseCaseJSON`), `json-to-xml-043` (`fn-json-to-xml`), `parse-xml-fragment-008` (`fn-parse-xml-fragment`), `fn-random-number-generator-30`, `cbcl-normalizedstring-002b`.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 32.1: `prod-UnaryLookup` (20), `prod-ArrowPostfix` (1), `prod-FunctionCall` (1) & `prod-Literal` (1)
1. **Löse die 20 `prod-UnaryLookup`-Fälle sowie die 3 Parser-Edge-Cases:**
   - Untersuche `test-harness/build/qt3-test-suite/prod/UnaryLookup/` und `prod/UnaryLookup.xml`.
   - Behebe die Konverter-Artefakte für `prod-UnaryLookup` (analog zu `ArrowPostfix` / `unfolded:literal` oder durch Katalog-XPath-Extraktion im QT3-Harness, falls das `.xsl` durch `Qt3toXSLT3converter.xsl` korrumpiert wurde).
   - Behebe `ArrowPostfix-026`, `FunctionCall-044` (kein `NullPointerException`, sondern `XPST0003`) und `K-Literals-29` (`XPST0003`).
2. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="prod-UnaryLookup"`, `-PtestSet="prod-ArrowPostfix"`, `-PtestSet="prod-FunctionCall"` und `-PtestSet="prod-Literal"` aus.
   - **Commit:** `fix(compiler,test-harness): resolve prod-UnaryLookup converter artifacts and remaining XPath parser edge cases`

### Schritt 32.2: `fn:format-dateTime`/`time` (`[f]`), `op:same-key` & `map:merge` (20 Tests)
1. **Behebe die 13 `[f]`-Formatierungsfälle in `DateTimePictureFormatter`:**
   - Korrigiere Breiten-, Rundungs-/Truncations- und Format-Token-Handling für fraktionale Sekunden `[f]` in `format-dateTime-002g..i`, `003m..p`, `013s`, `013u` und `format-time-002g..i`, `013s`, `013u`.
2. **Behebe die 7 Map-Fälle (`op-same-key` 4, `map-merge` 3):**
   - Untersuche und behebe `same-key-001`, `004`, `005`, `022` sowie `map-merge-006`, `011`, `021`.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-format-dateTime"`, `-PtestSet="fn-format-time"`, `-PtestSet="op-same-key"` und `-PtestSet="map-merge"` aus.
   - **Commit:** `fix(runtime): resolve final QT3 format-dateTime fractional seconds, op:same-key, and map:merge edge cases`

### Schritt 32.3: Regex (`fn-matches.re`), UCA/Unicode & letzte 9 Einzeltests + Baseline- & arc42-Update (23 Tests)
1. **Behebe die verbleibenden 23 Einzeltests:**
   - `fn-matches.re` (8 Tests: `re00556..re00787`) in `XPathRegexTranslator`.
   - `fn-normalize-unicode` (2), `fn-collation-key` (2), `fn-codepoints-to-string` (2).
   - `fn-root-14/15`, `fn-transform-err-11/12`, `UseCaseJSON-001`, `json-to-xml-043`, `parse-xml-fragment-008`, `fn-random-number-generator-30`, `cbcl-normalizedstring-002b`.
2. **Baseline- & Dokumentations-Update:**
   - Aktualisiere `expected-pass-qt3.txt` via `./scripts/gradle_compact.py :test-harness:qt3Test -PupdateExpectedPass=true`.
   - Aktualisiere die QT3-Zahlen in [`README.md`](file:///projects/dagny/README.md) und [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md).
   - **Commit:** `fix(runtime,docs): resolve final QT3 regex, unicode, and F&O edge cases and update conformance baseline`

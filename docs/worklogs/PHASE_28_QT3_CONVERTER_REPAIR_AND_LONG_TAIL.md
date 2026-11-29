# Session Context: Phase 28 – QT3 Converter-Artefakt-Normalisierung, Path/Formatting Long-Tail & Finales Audit (> 99 % Gesamt-Konformität)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 28** der Dagny-Architektur-Roadmap: **Normalisierung der durch den W3C `Qt3toXSLT3converter.xsl` (2016) beschädigten `ArrowPostfix`-Ausdrücke sowie Schließen der letzten Path-, Formatting- und JSON-Cluster in QT3, um eine Gesamt-Konformität von > 99 % über alle 31.243 W3C/QT3-Tests zu erreichen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set>"` für gezielte Läufe.
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (28.1, 28.2, 28.3) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nach Phase 26 (W3C XSLT 3.0 -> ~100 %) und Phase 27 (QT3 F&O Cluster) verbleiben in QT3 noch zwei klar umrissene Blöcke:

### A. Reparatur der W3C `Qt3toXSLT3converter.xsl` Artefakte (~35 Tests)
Das historische W3C-Konverter-Stylesheet `Qt3toXSLT3converter.xsl` (von 2016), das die QT3-XPath-Tests in ausführbare XSLT-3.0-Stylesheets übersetzt hat, besitzt einen bekannten Bug beim XPath-3.1-Arrow-Operator (`=>`):
- **`prod-ArrowPostfix` (30 Fehler) sowie `map-get-023`, `map-get-024`, `fn-json-to-xml` Arrow-Fälle:**
  - Der Konverter hat das `=>`-Token beim Unfolding verschluckt und direkt aneinanderstoßende Funktionsaufrufe ohne Operator erzeugt, z. B.:
    - `unfolded:literal(4.54)ceiling` (statt `unfolded:literal(4.54) => ceiling()`)
    - `current-dateTime()adjust-dateTime-to-timezone(dayTimeDuration("-PT5H"))` (statt `current-dateTime() => adjust-dateTime-to-timezone(...)`)
    - `unfolded:literal("abc")upper-case()normalize-unicode()` (statt `... => upper-case() => normalize-unicode()`)
    - `(1, 4, 9, 16, 25)subsequence(2, 3)reverse()`
  - Wie bereits beim `unfolded:literal`-Fix in `XPathParser` kann ein kompakter, lexikalisch sicherer Pre-Normalizer in `XPathParser` (außerhalb von String-Literalen und Kommentaren) das Muster `\)([a-zA-Z_][\w.-]*(?::[a-zA-Z_][\w.-]*)?)\s*\(` in `) => $1(` (sowie `unfolded:literal\(([^)]+)\)([a-zA-Z_][\w.-]*)(?!\s*\()` für fehlende Klammern in negativen Syntax-Tests bzw. `)=>$1(`) rekonstruieren, sofern das vorangehende `)` kein Cast-Typ wie `cast as xs:integer)` ist!

### B. Verbleibende Path-, Formatting-, JSON- & Regex-Cluster (~55 Tests)
- **`prod-NodeTest` (7 Fehler), `prod-NameTest` (7 Fehler) & `prod-PathExpr` (4 Fehler):**
  - Nicht deklarierte Namespace-Präfixe in `NameTest` (z. B. `K-NameTest-4`, `K-NameTest-5`, `K-NameTest-6`) müssen zuverlässig den statischen Fehler `XPST0081` werfen.
  - In `prod-NodeTest` und `prod-PathExpr` müssen `element(*, xs:untyped)`, `document-node(element(...))` und gemischte Homogenitätsprüfungen (`XPTY0018` vs. `XPTY0019`) exakt geprüft werden.
- **`fn-format-dateTime` (8 Fehler), `fn-format-time` (5 Fehler) & `fn-format-date` (3 Fehler):**
  - Verbleibende Picture-String-Randfälle: fraktionale Sekunden (`[f]` mit variabler Breite/Format-Token), Zeitzonen-Formate (`[Z]`, `[z]` mit militärischen/benannten Zeitzonen oder Offsets) und ungültige Picture-Spezifizierer (`FOFD1340`).
- **`fn-parse-json` (5 Fehler), `fn-json-to-xml` (5 Fehler) & `fn-transform` (6 Fehler):**
  - `fn:parse-json` / `fn:json-to-xml`: Option-Validierung (`escape`, `liberal`, `duplicates`, `validate`, `fallback`) mit Fehlercodes `FOJS0005` (ungültige Option) und `FOJS0003` (Duplicate Keys bei `duplicates: 'reject'`).
  - `fn:transform`: Fehlende oder ungültige Optionen (`FOXT0001`, `FOXT0002`, `FOXT0003`) sowie Rückgabe-Map-Struktur.
- **`fn-matches.re` (14 Fehler):**
  - XPath-3.1-Regex-Randfälle in `XPathRegexTranslator` (z. B. ungültige Backreferences, Unicode-Block-Escapes `\p{Is...}`, Character-Class-Subtraktion `[a-z-[m-p]]`).

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 28.1: `ArrowPostfix` Converter-Normalisierung & `prod-NameTest` / `prod-NodeTest` / `prod-PathExpr` (~48 Tests)
1. **Rekonstruktion verschluckter `=>`-Operatoren im XPath-Pre-Normalizer:**
   - Untersuche die generierten Stylesheets in `../../test-harness/build/qt3-test-suite/prod/ArrowPostfix` (sowie `map/get/get-023.xsl`, `get-024.xsl`).
   - Erweitere die Pre-Normalisierung in `XPathParser`, sodass durch `Qt3toXSLT3converter.xsl` direkt an `)` angehängte Arrow-Funktionsaufrufe (`)...()`) außerhalb von String-Literalen sauber in `) => ...()` überführt werden (und absichtlich fehlerhafte Arrow-Tests wie `ArrowPostfix-005..012` weiterhin `XPST0003` werfen).
2. **`prod-NameTest`, `prod-NodeTest` & `prod-PathExpr`:**
   - Stelle sicher, dass nicht gebundene Präfixe in `NameTest` immer `XPST0081` werfen, und behebe die verbleibenden Fälle in `prod-NodeTest` und `prod-PathExpr`.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="prod-ArrowPostfix"`, `-PtestSet="prod-NameTest"`, `-PtestSet="prod-NodeTest"` und `-PtestSet="prod-PathExpr"` aus.
   - **Commit:** `fix(compiler,runtime): normalize Qt3toXSLT3converter ArrowPostfix artifacts and resolve NameTest/NodeTest edge cases`

### Schritt 28.2: `fn-format-dateTime`/`time`/`date`, `fn-parse-json`/`fn-json-to-xml`, `fn-transform` & `fn-matches.re` (~46 Tests)
1. **Date/Time-Formatting (`fn-format-dateTime`, `fn-format-time`, `fn-format-date`):**
   - Analysiere und behebe die verbleibenden 16 Fälle in `DateTimeFormatFunctions` (Picture-Validierung `FOFD1340`, fraktionale Sekunden `[f]`, Zeitzonen `[Z]`/`[z]`).
2. **JSON- & Transform-Funktionen (`fn-parse-json`, `fn-json-to-xml`, `fn-transform`):**
   - Vervollständige die Options-Typ- und Wertevalidierung (`FOJS0005`, `FOJS0003`, `FOXT0001`..`FOXT0003`).
3. **Regex-Translator (`fn-matches.re`):**
   - Behebe die wichtigsten verbleibenden Regex-Konvertierungsfälle in `XPathRegexTranslator`.
4. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test` auf den betroffenen Sets aus.
   - **Commit:** `fix(runtime): resolve remaining QT3 format-dateTime, parse-json, json-to-xml, fn:transform, and regex edge cases`

### Schritt 28.3: Finales Gesamt-Audit, Baseline-Update & Abschluss-Verifikation
1. **Vollständige Verifikation & Baselines:**
   - Aktualisiere beide Baselines mit `./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true` und `./scripts/gradle_compact.py :test-harness:qt3Test -PupdateExpectedPass=true`.
   - Führe `./scripts/gradle_compact.py check` (inkl. aller Unit- und Conformance-Tests) aus.
   - Prüfe, dass keine neuen Klassen > 500 LOC oder bestehenden Klassen > 850 LOC entstanden sind.
2. **Commit:**
   - Dokumentiere die finalen Pass-Raten (W3C XSLT 3.0 und QT3 XPath 3.1) in der Commit-Message.
   - **Commit:** `test(w3c,qt3): update final conformance baselines after completing Phases 26-28`

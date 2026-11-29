# Session Context: Phase 27 – QT3 XPath 3.1 & F&O Final Micro-Clusters

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 27** der Dagny-Architektur-Roadmap: **Schließen der 7 größten echten F&O- und Typ-Mikro-Cluster in der QT3 XPath 3.1 Testsuite (~130 Tests), um die QT3-Pass-Rate von 98,05 % auf ~98,7 % zu heben**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="<set>"` für gezielte QT3-Läufe.
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (27.1, 27.2, 27.3) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nach Abschluss von Phase 25 bestehen **19.924 von 20.321** QT3 XPath 3.1 Tests (**98,05 %**). Unter den verbleibenden 397 Fällen befinden sich 7 hochkonzentrierte, echte F&O-Cluster (~130 Tests), die mit lokal begrenzten Fixes im Runtime-Modul gelöst werden können:

### 1. XML-Parsing & Collection-Fehlercodes (~43 Tests)
- **`fn-parse-xml-fragment` (13 Fehler) & `fn-parse-xml` (9 Fehler):**
  - Unbalancierte/nicht geschlossene XML-Fragmente wie `parse-xml-fragment("<a>Test123")` (`parse-xml-fragment-004`) oder `parse-xml-fragment("<a><b>Test</a>")` werfen aktuell keinen Fehler `FODC0006`, weil beim Erreichen von `END_DOCUMENT` im Woodstox-StAX-Reader für Fragmente geprüft werden muss, ob noch offene Element-Tags auf dem Stack liegen bzw. ob der StAX-Parser offene Tags bis zum EOF strikt validiert!
  - Zudem müssen ungültige XML-Zeichen, DOCTYPE-Deklarationen in `parse-xml-fragment` und ungültige XML-Header strikt mit `FODC0006` abgewiesen werden.
- **`fn-collection` (11 Fehler), `fn-uri-collection` (6 Fehler) & `fn-resolve-uri` (4 Fehler):**
  - Ungültige URI-Syntax in `fn:collection()` / `fn:uri-collection()` muss `FODC0004` (bzw. bei unbekannter Collection-URI `FODC0002`) werfen (`fn-collection-2`, `fn-collection-3`, `fn-collection-4d`).

### 2. Duration-Arithmetik-Overflow & Numerische Kardinalität (~49 Tests)
- **Duration-Arithmetik (`op-subtract-yearMonthDurations` 6, `op-subtract-dayTimeDurations` 6, `op-subtract-dayTimeDuration-from-date` 6, `op-multiply-yearMonthDuration` 5, `op-divide-yearMonthDuration` 5, `op-divide-dayTimeDuration` 5 = 33 Tests):**
  - Division einer Duration durch `0` oder `0.0` muss `FOAR0001` werfen; Multiplikation oder Division mit `NaN` muss `FODT0002` (Overflow/Underflow in Duration) werfen.
  - Subtraktion/Addition extrem großer `yearMonthDuration`- oder `dayTimeDuration`-Werte (bzw. Datum +/- extrem große Duration) muss bei `long`/`int`-Überlauf kontrolliert `FODT0001` (Date/Time-Overflow) bzw. `FODT0002` (Duration-Overflow) werfen statt stillschweigend überzulaufen oder `ArithmeticException` durchzureichen.
- **`fn-abs` (11 Fehler: `fn-abs-more-args-079..086`) & `math-pow` (5 Fehler):**
  - `fn:abs()` und `math:pow()` akzeptieren als Argument `numeric?` (maximal 1 Item!). Wird eine Sequenz mit $> 1$ Items übergeben (z. B. `fn:abs((1, 2))`), muss zwingend `XPTY0004` geworfen werden statt nur das erste Item zu verwenden.

### 3. Map Same-Key-Semantik, `fn:sort`/`fn:index-of` & Umgebungsfunktionen (~55 Tests)
- **Map Same-Key-Semantik (`map-get` 8, `map-contains` 6, `map-merge` 4, `op-same-key` 5 = 23 Tests):**
  - Gemäß XPath 3.1 `op:same-key` müssen numerische Schlüssel (`xs:integer`, `xs:decimal`, `xs:double`, `xs:float`) mathematisch exakt verglichen werden (ohne Präzisionsverlust bei der Konvertierung eines großen `xs:decimal`/`xs:integer` nach `double`!). Zwei Zahlen sind nur dann derselbe Schlüssel, wenn ihr exakter mathematischer Wert (`new BigDecimal(doubleVal)` vs. `decimalVal`, sofern endlich) identisch ist.
  - Zudem müssen `xs:dateTime` / `xs:date` / `xs:time` Schlüssel mit und ohne Zeitzone gemäß `op:same-key` strikt getrennt werden (Werte *mit* expliziter Zeitzone sind niemals `same-key` wie Werte *ohne* Zeitzone!).
- **`fn-index-of` (10 Fehler) & `fn-sort` (6 Fehler):**
  - In `fn:sort()` müssen unvergleichbare atomare Typen in den Sortierschlüsseln (z. B. `xs:string` und `xs:integer` in `fn-sort-error-1`) oder Sequenzen unterschiedlicher Typen zuverlässig `XPTY0004` werfen.
  - In `fn:index-of()` müssen Collation-Validierung (`FOCH0002`), Typ-Promotion (`xs:untypedAtomic` -> `xs:string`) und unvergleichbare Typen (ergeben `false`, keinen Fehler!) exakt der F&O-Spec folgen.
- **`fn-default-language` (6 Fehler), `fn-environment-variable` (6 Fehler) & `fn-random-number-generator` (4 Fehler):**
  - Registriere `fn:default-language#0` in `XPathFunctions` / `BuiltinFunctionRegistry` (liefert die konfigurierte Default-Sprache aus dem DynamicContext, standardmäßig `"en"` als `xs:language`).
  - Prüfe die verbleibenden Randfälle in `fn:environment-variable` / `fn:available-environment-variables` und `fn:random-number-generator`.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 27.1: `fn:parse-xml-fragment`, `fn:parse-xml` & `fn:collection` / `fn:uri-collection` (~43 Tests)
1. **Strikte XML-Fragment- und XML-Validierung (`FODC0006`):**
   - Stelle im Fragment-Parser (`parse-xml-fragment`) sicher, dass nicht geschlossene Elemente am Ende des Fragment-Streams (`depth > 1` vor dem synthetischen Root-End-Tag), DOCTYPE-Deklarationen im Fragment, falsch verschachtelte Tags oder ungültige XML-1.0-Zeichen ausnahmslos `FODC0006` werfen.
   - Prüfe die 9 verbleibenden Fälle in `fn-parse-xml`.
2. **Strikte Collection-URI-Validierung (`FODC0002` / `FODC0004`):**
   - Prüfe `fn-collection`, `fn-uri-collection` und `fn-resolve-uri` auf ungültige URI-Syntax (`FODC0004`) und nicht auflösbare Collection-URIs (`FODC0002`).
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-parse-xml-fragment"`, `-PtestSet="fn-parse-xml"`, `-PtestSet="fn-collection"`, `-PtestSet="fn-uri-collection"` und `-PtestSet="fn-resolve-uri"` aus.
   - **Commit:** `fix(runtime): enforce strict FODC0006 EOF validation in parse-xml-fragment and FODC0002/FODC0004 in collection functions`

### Schritt 27.2: Duration-Arithmetik-Overflows (`FODT0001`/`FODT0002`) & Numerische Kardinalität (`XPTY0004`) (~49 Tests)
1. **Duration-Overflows & Division durch Null / NaN:**
   - Behandle `Math.addExact` / `Math.subtractExact` / `Math.multiplyExact` und `NaN`/`Infinity`-Prüfungen in allen Duration- und Date/Duration-Operationen (`FODT0001`, `FODT0002`, `FOAR0001`).
2. **Kardinalitätsprüfung (`XPTY0004`) für `fn:abs` und `math:pow`:**
   - Wirf `XPTY0004`, wenn das Argument von `fn:abs($arg)` oder die Argumente von `math:pow($x, $y)` mehr als 1 Item enthalten.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test` auf allen `op-subtract-*`, `op-multiply-*`, `op-divide-*`, `fn-abs` und `math-pow` Sets aus.
   - **Commit:** `fix(runtime): enforce FODT0001/FODT0002 overflow checks in duration arithmetic and XPTY0004 cardinality in fn:abs and math:pow`

### Schritt 27.3: Map `op:same-key` Präzision, `fn:sort`/`fn:index-of` & `fn:default-language` (~55 Tests)
1. **Exakte `op:same-key` Implementierung für Maps:**
   - Vergleiche numerische Map-Keys (`xs:integer`/`xs:decimal` vs. `xs:double`/`xs:float`) mathematisch exakt über `BigDecimal.valueOf(double)` bzw. `new BigDecimal(doubleBits)` ohne `double`-Rundungsverlust, inkl. konsistenter `hashCode()`-Berechnung für numerische Äquivalenzklassen.
   - Trenne `xs:dateTime`/`xs:date`/`xs:time` mit und ohne Zeitzone in `op:same-key`.
2. **`fn:sort`, `fn:index-of` & `fn:default-language#0`:**
   - Implementiere `fn:default-language#0`, vervollständige `XPTY0004` bei inkompatiblen Sort-Keys in `fn:sort` sowie die restlichen Fälle in `fn-index-of`, `fn-environment-variable` und `fn-random-number-generator`.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test` auf `map-get`, `map-contains`, `map-merge`, `op-same-key`, `fn-sort`, `fn-index-of`, `fn-default-language`, `fn-environment-variable` und `fn-random-number-generator` aus.
   - **Commit:** `fix(compiler,runtime): implement exact op:same-key numeric/timezone matching, fn:default-language, and fn:sort XPTY0004 checks`

# Session Context: Phase 29 – Finale 100 % W3C XSLT 3.0 & > 99,5 % QT3 XPath 3.1 Konformität

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 29** der Dagny-Architektur-Roadmap: **Schließen der allerletzten 2 W3C-XSLT-3.0-Tests (`json-to-xml-typed-010` und `sf-reverse-001`) zur Erreichung von 100,00 % W3C XSLT 3.0 Konformität (10.922 / 10.922 Tests) sowie Behebung der letzten kompakten QT3-XPath-3.1-Mikro-Cluster (~85 Tests), um die QT3-Konformität von 99,11 % auf > 99,5 % zu heben**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `../../scripts/gradle_compact.py` für Testläufe (`./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="..."` bzw. `:test-harness:qt3Test -PtestSet="..."`).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (29.1, 29.2, 29.3) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nach Abschluss der Phasen 26–28 steht Dagny bei **31.060 / 31.243** bestandenen W3C/QT3-Tests (**99,41 %**):
- **W3C XSLT 3.0:** **10.920 / 10.922** (**99,98 %**) – es fehlen exakt **2 Tests** für die 100,00 %-Marke!
- **QT3 XPath 3.1:** **20.140 / 20.321** (**99,11 %**) – nach Abzug von `fn-load-xquery-module` (30 XQuery-spezifische Modul-Loader-Tests) und `prod-UnaryLookup` (20 vom W3C-Konverter beschädigte Stylesheets) verbleiben noch 131 echte XPath-3.1-Fälle in wenigen kleinen Clustern.

### A. Die letzten 2 W3C XSLT 3.0 Tests (auf dem Weg zu 100,00 %)
1. **`sf-reverse/sf-reverse-001`**:
   - Aktuell: `Actual: <out>1 1.1 1.2 1.2.1 1.2.2 1.3</out>`, `Expected: /out = "1.3 1.2.2 1.2.1 1.2 1.1 1"`.
   - Ursache: Im Streaming-Pfad (oder bei der Auswertung von `reverse(//* / @id)` auf einem gestreamten Dokument) geht der `fn:reverse(...)`-Aufruf verloren bzw. die akkumulierte Sequenz wird in Dokumentreihenfolge statt in umgekehrter Reihenfolge ausgegeben.
2. **`json-to-xml/json-to-xml-typed-010`**:
   - Aktuell: Scheitert statisch mit `[XTSE1650] A non-schema-aware processor does not support xsl:import-schema`, erwartet wird jedoch der dynamische Fehler **`XTDE3245`** (`json-to-xml(..., map{'validate': true()})` auf einem Prozessor oder Stylesheet ohne passendes importiertes JSON-Schema bzw. ungültiger Schema-Validierung).
   - Ursache: Prüfe in `json-to-xml-typed.xsl` (und `StylesheetParser` für `xsl:import-schema`), wann `xsl:import-schema` für das Built-in JSON-Namespace-Schema (`http://www.w3.org/2005/xpath-functions`) zugelassen ist bzw. wann `validate: true()` in `fn:json-to-xml` zur Laufzeit `XTDE3245` / `FOJS0004` wirft.

### B. Die letzten kompakten QT3 XPath 3.1 Mikro-Cluster (~85 Tests)
1. **Strikte Argument-Typ- und Kardinalitätsprüfung (`XPTY0004`) in Built-in-Funktionen (~30 Tests):**
   - Viele Built-in-Funktionen konvertieren ihr Argument aktuell zu tolerant per `.getStringValue()` oder ignorieren zusätzliche Sequenz-Items (`reason="error not detected"`):
     - **Kardinalität $> 1$ (`XPTY0004`) oder falscher Atomtyp (`XPTY0004`, wenn Zahl statt `xs:string?` übergeben wird):**
       `fn-iri-to-uri` (`fn-iri-to-uri1args-5`, `K2-IRIToURIfunc-3`, `4`), `fn-encode-for-uri` (`fn-encode-for-uri1args-6`), `fn-escape-html-uri` (`fn-escape-html-uri1args-5`), `fn-translate` (`fn-translate3args-7`, `K2-TranslateFunc-1`, `2`), `fn-normalize-unicode` (`fn-normalize-unicode1args-7`, `fn-normalize-unicode2args-5`), `fn-string-to-codepoints` (`fn-string-to-codepoints1args-7`), `fn-string-join` (`K-StringJoinFunc-7`), `fn-codepoint-equal` (`fn-codepoint-equal-10`, `11`), `fn-concat` (`K2-ConcatFunc-1..3`: Funktions-Items dürfen nicht an `fn:concat` übergeben werden -> `FOTY0013`!), `fn-lang` (`K-NodeLangFunc-4`), `fn-has-children` (`fn-has-children-011`), `fn-insert-before` (`K-SeqInsertBeforeFunc-4`).
     - **HOF-Kardinalität & Arity-Prüfung (`XPTY0004`):**
       `fn-filter` (`filter-901`, `902`: Callback liefert Nicht-Boolean oder Sequenz $> 1$ -> `XPTY0004`; `fn-filter-015`, `018`: Callback hat falsche Arity -> `XPTY0004`), `fn-for-each-pair` (`fn-for-each-pair-033`, `037`), `fn-function-arity-009`, `fn-function-name-009`, `op-numeric-unary-plus` (`K-NumericUnaryPlus-1`: Unary `+` auf `xs:string` muss `XPTY0004` werfen!).
2. **`fn:format-dateTime` & `fn:format-time` fraktionale Sekunden (`[f]`) & Breiten (~13 Tests):**
   - `format-dateTime-002g`, `002h`, `002i`, `003m`, `003n`, `003p`, `013s`, `013u` sowie `format-time-002g`, `002h`, `002i`, `013s`, `013u`:
   - In `DateTimeFormatFunctions` werden Picture-Modifier und Breitenangaben bei fraktionalen Sekunden `[f]` (z. B. `[f01]`, `[f1-3]`, `[f,2-2]`, optionale Nachkommastellen und Trailing-Zero-Padding/Truncation) noch nicht exakt nach F&O Section 9.8.4.3 formatiert.
3. **`fn:sort` mit Knoten/Funktionen, Map `op:same-key` & `xs:dateTimeStamp` (~25 Tests):**
   - `fn-sort` (`fn-sort2-str-1`, `fn-sort2-str-2`, `fn-sort-spec-1`, `1b`, `2`): Wirft aktuell fälschlich `FOTY0013` (`Cannot atomize function item`), weil das 2. Argument (`$collation as xs:string?`) und das 3. Argument (`$key as function(item()) as xs:anyAtomicType*`) bei 2- oder 3-stelligen Aufrufen verwechselt oder `$collation` als Key-Funktion interpretiert wird!
   - `map-merge` (`map-merge-006`, `011`, `021`, `003-hof`), `op-same-key` (`same-key-001`, `004`, `005`, `022`), `map-get` (`023`, `024`), `map-remove-014`, `map-size-014`, `map-entry-001-hof`, `map-put-003-hof`:
     - Bei `same-key-001/004/005/022` und `map-merge-006/011` wird `FOTY0014` geworfen; prüfe warum dort ein Funktions-Item oder `xs:QName` / `NaN` verglichen wird.
     - Bei `map-get-023/024`, `map-remove-014`, `map-size-014` wird fälschlich `XTDE3365` (Duplicate key) geworfen (in Map-Konstruktoren in XPath 3.1 ist der Fehlercode für doppelte Schlüssel **`XQDY0137`**, während `XTDE3365` nur für `<xsl:map>` gilt!).
   - `xs-dateTimeStamp` (`xs-dateTimeStamp-2`, `xs-dateTimeStamp-3`): Konstruktorfunktion `xs:dateTimeStamp($arg)` in `BuiltinFunctionRegistry` / `XPathFunctions` registrieren (erfordert explizite Zeitzone, sonst `FORG0001`).
   - `op-hexBinary-greater-than`/`less-than` (`hexBinary-gt-14`, `lt-14`) & `op-base64Binary-greater-than`/`less-than` (`base64Binary-gt-14`, `lt-14`): Vergleichsoperatoren auf Sequenzen oder `xs:untypedAtomic`.
4. **Regex, Collation & XPath-Grammatik-Randfälle (~17 Tests):**
   - `fn-matches.re` (`re00556`, `re00558`, `re00561..564`, `re00598`, `re00787`).
   - `fn-substring-before-23/24`, `fn-substring-after-23/24`, `K-SeqDeepEqualFunc-56/57`, `compare-010/011`: Collation-URI-Auflösung (`FOCH0002` wird geworfen, obwohl die relative/bekannte Collation gültig sein sollte).
   - `K-NumericDivide-37`, `K-NumericIntegerDivide-43`, `K-NumericMod-22`, `K-Literals-29`, `FunctionCall-044`: Lexikalische XPath-Grammatik-Checks (`XPST0003`, z. B. Zahl direkt gefolgt von `div`/`idiv`/`mod` ohne Leerzeichen wie `10div 3` -> muss `XPST0003` werfen!).

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 29.1: 100,00 % W3C XSLT 3.0 Konformität (`sf-reverse-001` & `json-to-xml-typed-010`)
1. **Behebe `sf-reverse-001`:**
   - Untersuche die Streaming-Ausführung von `sf-reverse-001` und stelle sicher, dass `fn:reverse()` auf gestreamten/gepufferten Knoten- oder Attributsequenzen die Reihenfolge tatsächlich umkehrt.
2. **Behebe `json-to-xml-typed-010`:**
   - Prüfe `json-to-xml-typed.xsl` und die Behandlung von `xsl:import-schema` für den JSON-Namespace bzw. `validate: true()` in `fn:json-to-xml`, sodass gemäß Test-Erwartung `XTDE3245` ausgelöst wird.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true` aus und verifiziere **10.922 / 10.922 (100,00 %)** in `expected-pass.txt`.
   - **Commit:** `fix(compiler,runtime): resolve final 2 W3C XSLT 3.0 test cases (sf-reverse-001, json-to-xml-typed-010) to reach 100% conformance`

### Schritt 29.2: Strikte F&O-Typ-/Kardinalitätsprüfungen (`XPTY0004`), `fn:sort`, `op:same-key` & `xs:dateTimeStamp` (~55 Tests)
1. **Strikte Argument-Typen (`xs:string?`) und Kardinalitäten (`XPTY0004` / `FOTY0013`) in String-, URI-, Sequenz- und HOF-Funktionen:**
   - Prüfe und härte die Argumentvalidierung in `fn:iri-to-uri`, `fn:encode-for-uri`, `fn:escape-html-uri`, `fn:translate`, `fn:normalize-unicode`, `fn:string-to-codepoints`, `fn:string-join`, `fn:codepoint-equal`, `fn:concat` (`FOTY0013` bei Funktions-Items), `fn:lang`, `fn:has-children`, `fn:insert-before`, `fn:filter`, `fn:for-each-pair`, `fn:function-arity`, `fn:function-name`, `fn:avg`, `fn:sum`, und unärem `+` (`K-NumericUnaryPlus-1`).
2. **`fn:sort` 2-/3-Argument-Signatur, Map `XQDY0137` vs. `XTDE3365`, `op:same-key` & `xs:dateTimeStamp`:**
   - Korrigiere die Signatur-Auflösung von `fn:sort($input, $collation)` vs. `fn:sort($input, $collation, $key)`.
   - Unterscheide `XQDY0137` (XPath Map-Konstruktor `map { ... }`) von `XTDE3365` (`<xsl:map>`) bei doppelten Schlüsseln (`map-get-023/024`, `map-remove-014`, `map-size-014`).
   - Behebe `same-key-001/004/005/022` und `map-merge-006/011/021`, und registriere den Typ-Konstruktor `xs:dateTimeStamp#1`.
3. **Verifikation & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test` auf allen betroffenen Sets aus.
   - **Commit:** `fix(compiler,runtime): enforce strict F&O argument type/cardinality checks, fn:sort signatures, map XQDY0137, and xs:dateTimeStamp`

### Schritt 29.3: `fn:format-dateTime` (`[f]`), Regex, Collation & Lexikalische XPath-Checks + Baseline-Update (~30 Tests)
1. **Fraktionale Sekunden `[f]` in `DateTimeFormatFunctions`:**
   - Behebe die 13 `[f]`-Formatierungsfälle in `fn-format-dateTime` (`002g..i`, `003m..p`, `013s`, `013u`) und `fn-format-time` (`002g..i`, `013s`, `013u`).
2. **Regex, Collation & Lexikalische XPath-3.1-Checks (`XPST0003`):**
   - Behebe die verbleibenden Fälle in `fn-matches.re` (`re00556..re00787`), die Collation-Fälle in `fn-substring-before/after`, `fn-deep-equal`, `fn-compare` sowie die lexikalischen Trenner-Checks (`10div 3` -> `XPST0003` in `K-NumericDivide-37`, `K-NumericIntegerDivide-43`, `K-NumericMod-22`, `K-Literals-29`, `FunctionCall-044`).
3. **Baseline-Update & Commit:**
   - Führe `./scripts/gradle_compact.py :test-harness:qt3Test -PupdateExpectedPass=true` und `./scripts/gradle_compact.py check` aus.
   - **Commit:** `fix(compiler,runtime): resolve final QT3 format-dateTime fractional seconds, regex, and lexical XPST0003 checks`

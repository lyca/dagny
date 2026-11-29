# Session Context: Phase 17 – XPath 3.1 Functions & Operators Komplettierung (`parse-xml-fragment`, `analyze-string`, `parse-ietf-date`, `format-integer`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 17** der Dagny-Architektur-Roadmap: **Spezifikationskonforme Implementierung und Vervollständigung der vier fehlenden XPath-3.1-F&O-Kernfunktionen `fn:parse-xml-fragment#1`, `fn:analyze-string#2/#3`, `fn:parse-ietf-date#1` und `fn:format-integer#2/#3`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten! Bestehende Klassen wie [`BuiltInFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/BuiltInFunctions.java) (1.293 LOC) oder [`FunctionRegistry.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionRegistry.java) (1.104 LOC) dürfen **nicht** weiter anwachsen – implementiere die neuen Funktionen in dedizierten, fokussierten Helferklassen (< 450 LOC) im Package `de.lyca.dagny.runtime.fn`!
4. **Bytecode- & Evaluator-Integration:** Jede in `FunctionRegistry` oder `ContextFunctionRuntimeHelper` registrierte Funktion muss sowohl aus dem kompilierten Bytecode (`XPathFunctionBytecodeCompiler` / `XPathSpecialFunctionBytecodeHelper`) als auch über `fn:function-lookup` und Named Function References (`fn:parse-xml-fragment#1` etc.) aufrufbar sein!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (17.1, 17.2, 17.3, 17.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Die Fehlercluster-Analyse der QT3- und W3C-Testsuiten zeigt vier große Funktionsblöcke, die zusammen **über 340 fehlgeschlagene Tests** verursachen:
1. **`fn:parse-xml-fragment#1` (~166 QT3-Fehler + W3C-Tests):**
   - Wirft aktuell noch `XPST0017` (oder scheitert bei `fn:function-lookup(xs:QName('fn:parse-xml-fragment'), 1)`).
2. **`fn:analyze-string#2` und `fn:analyze-string#3` (~28 QT3-Fehler + W3C-Tests):**
   - Im Gegensatz zur XSLT-Instruktion `<xsl:analyze-string>` ist die XPath-3.1-Funktion `fn:analyze-string($input as xs:string?, $pattern as xs:string[, $flags as xs:string]) as element(fn:analyze-string-result)` noch nicht als XPath-Built-in-Funktion registriert.
3. **`fn:parse-ietf-date#1` (~96 QT3-Fehler):**
   - Fehlt aktuell komplett (`XPST0017: Unknown function: parse-ietf-date#1`).
4. **`fn:format-integer#2` und `fn:format-integer#3` (~55 QT3-Fehler):**
   - Viele QT3-Testfälle in `fn-format-integer` scheitern noch an fortgeschrittenen Picture-String-Features (Radix-Präfixe `2^..36^`, Gruppen-Separatoren, optionale Ziffern `#`, Ordinalzahlen `;o`, traditionelle/kardinale Nummerierung `;t` / `;c`, griechische/römische/alphabetische Sequenzen und Fehlercode `FODF1310`).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 17.1: Implementierung von `fn:parse-xml-fragment#1` & `fn:analyze-string#2/#3`
1. **`fn:parse-xml-fragment($arg as xs:string?) as document-node()?`:**
   - Wenn `$arg` die leere Sequenz `()` ist $\rightarrow$ gib `Sequence.empty()` zurück.
   - Andernfalls: Parse `$arg` als wohlgeformte XML-External-General-Parsed-Entity (ein XML-Fragment kann Textknoten, mehrere Top-Level-Elemente, Kommentare oder PIs ohne gemeinsames Root-Element enthalten, darf aber **keine** `<!DOCTYPE ...>`-Deklaration enthalten!).
   - Baue daraus einen `FlatNodeStore` mit einem `NodeKind.DOCUMENT`-Wurzelknoten (`nodeId = 0`), unter dem die geparsten Fragment-Kinder direkt eingehängt sind.
   - Bei ungültigem XML-Fragment (z. B. `<!DOCTYPE>`, ungültige XML-Version in `<?xml ...?>`, unbalancierte Tags, nicht deklarierte Entities/Präfixe) wirf spezifikationskonform **`FODC0006`**!
   - Registriere `parse-xml-fragment#1` sowohl in `FunctionRegistry` / `ContextFunctionRuntimeHelper` als auch für `fn:function-lookup` und `NamedFunctionRef` (`fn:parse-xml-fragment#1`).
2. **`fn:analyze-string($input as xs:string?, $pattern as xs:string[, $flags as xs:string]) as element(fn:analyze-string-result)`:**
   - Implementiere die Funktion in einer neuen Helferklasse `AnalyzeStringFunction.java` (< 300 LOC) in `de.lyca.dagny.runtime.fn`:
     - Wenn `$input` leer `()` ist, behandle es wie `""`.
     - Validiere `$pattern` und `$flags` mit der bestehenden XPath-Regex-Engine (wirf `FORX0001` bei ungültigen Flags, `FORX0002` bei ungültiger Regex, `FORX0003` wenn die Regex den leeren String `""` matcht!).
     - Konstruiere im `FlatNodeStoreBuilder` das Ergebnis-Element `<analyze-string-result xmlns="http://www.w3.org/2005/xpath-functions">`:
       - Nicht-matchende Teilstrings werden als `<non-match>...</non-match>`-Kindelemente erzeugt.
       - Jeder Match wird als `<match>...</match>`-Element erzeugt, wobei Capturing-Groups (`(...)`, auch verschachtelt!) als `<group nr="1">...</group>`-Elemente an den exakten Start-/End-Offsets innerhalb des `<match>`-Elements geschachtelt werden (nicht-gematchte optionale Gruppen werden weggelassen; leere gematchte Gruppen werden als `<group nr="N"/>` ausgegeben!).
     - Gib das `NodeItem` des `<fn:analyze-string-result>`-Elements zurück.
3. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-parse-xml-fragment`, `-PtestSet=fn-analyze-string` und `-PtestSet=fn-function-lookup` aus.
   - **Commit:** `feat(runtime): implement fn:parse-xml-fragment and fn:analyze-string XPath 3.1 functions`

### Schritt 17.2: Implementierung von `fn:parse-ietf-date#1` (`IetfDateParser.java`)
1. **Neue Helferklasse `IetfDateParser.java` (< 400 LOC) in `de.lyca.dagny.runtime.fn`:**
   - Implementiere `fn:parse-ietf-date($value as xs:string?) as xs:dateTime?` exakt nach **XPath and XQuery Functions and Operators 3.1, Section 9.8.3**:
     - Wenn `$value` leer `()` ist $\rightarrow$ `Sequence.empty()`.
     - Unterstütze alle in der W3C-BNF spezifizierten IETF-/RFC-2822-/RFC-1123-/RFC-850-/ANSI-C-`asctime()`-Datumsformate:
       - Optionaler Wochentag (`Mon`, `Monday`, etc. mit optionalem `,`).
       - Datum in den Varianten `day "-"/space month-name "-" /space year` **und** `month-name [daysep] day [","] year` **und** `asctime`-Format (`Wed Jun 9 04:29:20 1993` bzw. Zeit vor dem Jahr!).
       - 2-stellige Jahreszahlen (`00..99` $\rightarrow$ `1900 + y` oder `2000 + y`? Laut W3C F&O 3.1 Section 9.8.3: Eine 2-stellige Jahreszahl `YY` wird immer als `1900 + YY` interpretiert – prüfe die Tests in `../../test-harness/build/qt3-test-suite/fn/parse-ietf-date`!).
       - Sekunden sind optional (`HH:MM` oder `HH:MM:SS` inkl. optionaler Dezimalbruchteile `.sss` und `24:00:00`-Regeln).
       - Zeitzonen: Numerische Offsets (`+HHMM`, `-HHMM`, `+HH:MM`, `+HH`, `-0000` $\rightarrow$ `+00:00`, wobei Minuten `00..59` und Stunden `<= 14` sein müssen) sowie die benannten Zeitzonen: `UT`, `UTC`, `GMT`, `Z` (`+00:00`), `EST` (`-05:00`), `EDT` (`-04:00`), `CST` (`-06:00`), `CDT` (`-05:00`), `MST` (`-07:00`), `MDT` (`-06:00`), `PST` (`-08:00`), `PDT` (`-07:00`). Fehlt die Zeitzone im `asctime`-Format, gilt implizit `UTC` (`+00:00`)!
       - Ungültige Kalendertage (z. B. `31 Apr`, `29 Feb` in Nicht-Schaltjahren) oder ungültige Syntax werfen **`FORG0010`**.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-parse-ietf-date` aus (Ziel: nahezu 100 % der 96 Tests bestehen!).
   - **Commit:** `feat(runtime): implement fn:parse-ietf-date according to XPath 3.1 F&O 9.8.3`

### Schritt 17.3: Vervollständigung von `fn:format-integer#2/#3` (`IntegerFormatter.java`)
1. **Analyse & Ausbau der Integer-Formatierung (< 450 LOC):**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/fn/format-integer/_format-integer.xml` (z. B. `format-integer-001..075`).
   - Stelle sicher, dass folgende XPath-3.1-Spezifikationsregeln (Section 4.6.1) exakt eingehalten werden:
     - **Primäres Format-Token & Grouping:**
       - Dezimalziffern-Familien (ASCII `0..9` sowie jede andere Unicode-Dezimalziffern-Familie `Nd`), optionale Ziffern `#`, und reguläre / irreguläre Gruppierungs-Separatoren (z. B. `#,##0`, `000,000`, `12,34,567`).
       - Validierung der Picture-String-Syntax: Ungültige Platzierung von `#` (z. B. `#` rechts von einer Pflichtziffer `0`), aufeinanderfolgende Gruppierungszeichen, führende/abschließende Gruppierungszeichen im Token oder ein leerer Picture-String müssen **`FODF1310`** werfen!
     - **Radix-Präfix (`N^...`):**
       - Format-Pictures wie `16^0000`, `2^0000_0000`, `8^0`, `36^a` formatieren die Zahl zur Basis $N \in [2..36]$ (Ungültige Basis $< 2$ oder $> 36$ wirft `FODF1310`).
     - **Format-Modifier nach Semikolon (`;o(...)`, `;c(...)`, `;t`, `;a`):**
       - Ordinal-Suffixe (`;o`, `;o(-er)` $\rightarrow$ `1st`, `2nd`, `3rd`, `4th` für Englisch; bei `W`/`w`/`Ww` mit `;o` $\rightarrow$ `first`, `second`, `third`, `twentieth`, `twenty-first`).
       - Wörter (`W`, `w`, `Ww`), Römische Zahlen (`I`, `i`), Alphabetische Sequenzen (`A`, `a`), Griechisch/Kanjis und klammerlose / geklammerte Modifier-Syntax (ungültige Modifier werfen `FODF1310`).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-format-integer` und `./gradlew :test-harness:w3cTest -PtestSet=format-integer` aus.
   - **Commit:** `fix(runtime): complete fn:format-integer picture string, radix, and modifier support`

### Schritt 17.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 17 XPath 3.1 F&O additions`

# Session Context: Phase 19 – W3C XSLT 3.0 Spec-Abschluss I: Regex-Engine (`regex-classes`), Serialisierung (`output`) & Backwards-Mode

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 19** der Dagny-Architektur-Roadmap: **Gezielte Schließung der Top-Konformitätslücken in der offiziellen W3C-XSLT-3.0-Testsuite in den Bereichen XML-Schema/XPath-Regex (`regex-classes`, `analyze-string`), Serialisierung (`output`, `result-document`), XPath-1.0-Backwards-Compatibility (`backwards`) und `xsl:on-empty` / `xsl:on-non-empty` / `xsl:where-populated`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 800 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (19.1, 19.2, 19.3, 19.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

In der W3C-XSLT-3.0-Testsuite bestehen bereits **10.509 von 10.924** Tests (96,2 %). Von den verbleibenden 413 Fehlern entfallen über **100 Fehler** allein auf diese vier zusammenhängenden Test-Sets:
1. **`regex-classes` (30 Fehler) & `analyze-string` (6 Fehler):**
   - XPath 3.1 / XSD 1.1 Regular Expressions unterscheiden sich in wichtigen Details von `java.util.regex.Pattern`:
     - Character-Class-Subtraktion (`[a-z-[m-p]]`, `[\p{L}-[\p{IsBasicLatin}]]`),
     - XML-NameChar-Klassen `\i` (NameStartChar), `\I` (`[^\i]`), `\c` (NameChar), `\C` (`[^\c]`),
     - Unicode-Block-Namen (`\p{Is...}`) und Unicode-Kategorien,
     - Strikte Validierung ungültiger Escapes und Quantifier (`FORX0002`), leerer Matches in `xsl:analyze-string` (`XTDE1150`) und ungültiger Flags (`FORX0001`),
     - Flag `q` (Literal-Mode: Backslashes und Metazeichen haben keine Sonderbedeutung!) und Flag `x` (Ignorieren von Whitespace außerhalb von Character-Classes `[...]`).
2. **`output` (26 Fehler) & `result-document` (7 Fehler):**
   - Serialisierungs-Spezifikation (XSLT and XQuery Serialization 3.1):
     - HTML-Output-Method-Validierung (`SERE0014` für unzulässige XML-Steuerzeichen in HTML, `SERE0015` für `>` in Processing-Instructions, `html-version="5.0"` vs. `"4.0"` DOCTYPE/Void-Elemente),
     - `cdata-section-elements`, `suppress-indentation`, `undeclare-prefixes="yes"`, `byte-order-mark="yes"`, `item-separator`,
     - Konflikte zwischen `<xsl:output>` und `<xsl:result-document>`-Attributen (`XTDE1460`, `XTDE1490`, `SEPM0016`).
3. **`backwards` (13 Fehler) & `on-empty` / `on-non-empty` / `where-populated` (10+ Fehler):**
   - In `backwards` (`version="1.0"`): XPath 1.0 Backwards-Compatibility-Regeln bei General Comparisons (wenn ein Operand ein Boolean oder eine Zahl ist, wird der andere Operand in `xs:boolean` bzw. `xs:double` konvertiert!), First-Item-Discard-Regel bei Funktionsargumenten (`string(node-set)`, `number(node-set)`), arithmetischen Operatoren und `xsl:value-of` (ohne `separator` wird bei `version="1.0"` nur das erste Item ausgegeben!).
   - In `on-empty` (`on-empty-107`, `107a`, `107b` etc.): Exakte Definition von "vacuous / effectively empty" (leere Strings `""`, Textknoten der Länge 0, leere Sequenzen `()` zählen als leer, während leere Elemente `<e/>`, Kommentare `<!---->`, PIs `<?pi?>` oder leere Maps/Arrays `map{}`, `[]` als **nicht leer** zählen!).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 19.1: XSD / XPath 3.1 Regex-Translator & `xsl:analyze-string` (`regex-classes`, `analyze-string`)
1. **Untersuche die 30 Fehler in `-PtestSet=regex-classes` und 6 Fehler in `-PtestSet=analyze-string`:**
   - Prüfe, wo die bestehende Regex-Übersetzung in `runtime` liegt und lagere die XSD-zu-Java-Regex-Übersetzung bei Bedarf in eine saubere Helferklasse `XPathRegexTranslator.java` (< 450 LOC) aus.
   - Stelle sicher, dass folgende XSD/XPath-Regex-Regeln korrekt nach Java-Regex übersetzt bzw. validiert werden:
     - `\i` / `\I` (XML NameStartChar / Komplement) und `\c` / `\C` (XML NameChar / Komplement) inkl. korrektem Verhalten innerhalb von `[...]` und mit Character-Class-Subtraktion `-[...]`.
     - Unicode-Block-Namen (`\p{IsBasicLatin}`, `\p{IsLatin-1Supplement}` etc. -> Java `\p{In...}`, wobei in XSD ungültige Blocknamen `FORX0002` werfen müssen!).
     - In XSD sind Anker `^` und `$` ohne `m`/`s`-Kontext bzw. Backreferences `\1..\9` genau definiert (keine Java-spezifischen Escapes wie `\A`, `\Z`, `\z`, `\b`, `\B`, `\Q`, `\E`, `\x..`, `\u....`, `\0..` ohne Flag `q` zulassen $\rightarrow$ müssen in XPath `FORX0002` werfen!).
     - Flag `x` entfernt Whitespace (`#x9`, `#xA`, `#xD`, `#x20`) **nur außerhalb** von `[...]`, nicht innerhalb einer Character-Class!
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=regex-classes` und `-PtestSet=analyze-string` sowie `./gradlew :test-harness:qt3Test -PtestSet=fn-matches`, `-PtestSet=fn-replace`, `-PtestSet=fn-tokenize` aus.
   - **Commit:** `fix(runtime): improve XPath 3.1 / XSD regex translator for character classes and escapes`

### Schritt 19.2: Serializer-Konformität (`output` & `result-document`)
1. **Untersuche die 26 Fehler in `-PtestSet=output` und 7 Fehler in `-PtestSet=result-document`:**
   - Prüfe die konkreten Testfälle (z. B. `output-0195a`, `output-0209..0229`, `output-0312..0313` in `../../test-harness/build/w3c-test-suite/tests/decl/output`).
   - Behebe die identifizierten Lücken in `XmlSerializer`, `XmlDoctypeAndIndentHelper`, `XmlCharacterMapHelper`, `XmlAttributeWriter` bzw. `ResultDocumentRuntime`:
     - Korrekte Behandlung von `SERE0014` / `SERE0015` / `SERE0012` / `SEPM0016`,
     - HTML5 vs. HTML 4.01 / XHTML Serialisierung (Void-Elemente, Boolean-Attribute, `<meta>` Content-Type, Escaping in `<script>`/`<style>` und URI-Attributen),
     - `suppress-indentation`, `cdata-section-elements` (inkl. QName-Auflösung mit Default-Namespace), `item-separator`.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=output` und `-PtestSet=result-document` aus.
   - **Commit:** `fix(runtime): improve XSLT 3.0 serialization conformance for output and result-document`

### Schritt 19.3: XPath 1.0 Backwards-Compatibility (`backwards`) & `on-empty` / `on-non-empty` / `where-populated`
1. **Untersuche die 13 Fehler in `-PtestSet=backwards` und 10 Fehler in `-PtestSet=on-empty`:**
   - **`backwards` (`../../test-harness/build/w3c-test-suite/tests/misc/backwards`):**
     - Prüfe, wie `version="1.0"` (auf Stylesheet- oder Instruktions-/Elementebene via `xsl:version="1.0"`) aktuell an den XPath-Compiler/Runtime durchgereicht wird.
     - Stelle sicher, dass im XPath-1.0-Kompatibilitätsmodus:
       - bei General Comparisons (`=`, `!=`, `<`, `<=`, `>`, `>=`), wenn ein Operand ein Boolean ist, der andere via `fn:boolean()` konvertiert wird; und bei `<`, `<=`, `>`, `>=` (oder wenn ein Operand eine Zahl ist) beide Operanden via `fn:number()` in `xs:double` konvertiert werden!
       - bei Funktionsaufrufen mit erwartetem Singleton-String/Number-Argument (und bei Arithmetik) einer Sequenz mit $>1$ Items nur das erste Item (`head()`) verwendet und bei `xs:double`-nach-`xs:string` XPath-1.0-Formatierung angewandt wird.
   - **`on-empty` (`../../test-harness/build/w3c-test-suite/tests/insn/on-empty`):**
     - Prüfe `on-empty-107`, `107a`, `107b` etc. und stelle sicher, dass `CaptureSerializer` / `FlowInstructionCompiler` die W3C-Regeln für `xsl:on-empty`, `xsl:on-non-empty` und `xsl:where-populated` (insb. bei verschachtelten `on-empty`/`where-populated`-Instruktionen, kopierten leeren Text-/Attributknoten und Sequenzen) exakt umsetzt.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=backwards` und `-PtestSet=on-empty` aus.
   - **Commit:** `fix(compiler,runtime): refine XPath 1.0 backwards-compatible mode and xsl:on-empty semantics`

### Schritt 19.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 19 regex, output, and backwards-mode fixes`

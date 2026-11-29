# Session Context: Phase 22 – JSON-Suite (`parse-json`, `json-doc`), Text-I/O (`unparsed-text*`) & `fn:serialize` mit Map-Optionen

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 22** der Dagny-Architektur-Roadmap: **Vervollständigung der XPath-3.1-JSON-Funktionen (`fn:parse-json`, `fn:json-doc`, `fn:xml-to-json`, `fn:json-to-xml`), der Text-I/O-Funktionen (`fn:unparsed-text`, `fn:unparsed-text-lines`, `fn:unparsed-text-available`) sowie der `map(*)`-basierten Optionen-Konfiguration in `fn:serialize#2`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Nur saubere, generische Spezifikationslogik implementieren.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (22.1, 22.2, 22.3, 22.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Die Fehlercluster-Analyse der QT3-Testsuite zeigt in diesem I/O- & JSON-Block **~130 konzentrierte Fehler**:
1. **`fn-json-doc` (31 Fehler) & `fn-parse-json` (22 Fehler) = 53 Fehler:**
   - Viele Tests scheitern an:
     - Options-Map-Validierung (`FOJS0005` für ungültige Optionstypen oder Werte, z. B. ungültiger Wert für `duplicates`, `escape` + `fallback` gleichzeitig gesetzt!).
     - `duplicates`: `'reject'` (wirft **`FOJS0003`** bei doppelten Schlüsseln im JSON-Objekt), `'use-first'`, `'use-last'` (Achtung: bei `parse-json` ist `'use-first'` der Default, `'retain'` ist nur bei `json-to-xml` erlaubt und wirft bei `parse-json` **`FOJS0005`**!).
     - `escape="true"` vs. `escape="false"` und `fallback`-FunctionItem (`function(xs:string) as xs:string`) für nicht-XML-konforme Zeichen (`\u0000`, ungepaarte Surrogates `\uD800`!).
     - `liberal="true"` (Trailing-Commas, Single-Quoted-Strings, Kommentare, unquoted Keys).
     - Relative URI-Auflösung bei `fn:json-doc($href)` gegen die statische/dynamische Base-URI sowie `FOUT1170` / `FOUT1190` / `FOJS0001`.
2. **`fn-unparsed-text` (27 Fehler) & `fn-unparsed-text-lines` (29 Fehler) = 56 Fehler:**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/fn/unparsed-text` und `fn/unparsed-text-lines/`:
     - Relative URI-Auflösung gegen die statische Base-URI (`ctx.baseUri()` / Stylesheet-System-ID), Fragment-Identifier-Verbot (`FOUT1170`), fehlende Ressource (`FOUT1170`).
     - Charset-/BOM-Erkennung (UTF-8 BOM `\uFEFF` muss entfernt werden! UTF-16BE / UTF-16LE BOM-Erkennung; ungültige Byte-Sequenzen oder ungültige XML-1.0-Zeichen wie `0x00`..`0x08` müssen **`FOUT1190`** werfen; unbekanntes Encoding muss **`FOUT1190`** werfen!).
     - Korrektes Zeilenumbruch-Splitting in `fn:unparsed-text-lines`: `\r\n`, `\r` und `\n` sind Zeilenbegrenzer; ein abschließender Zeilenumbruch erzeugt **keinen** zusätzlichen leeren String am Ende!
3. **`fn-serialize` (21 Fehler):**
   - In XPath 3.1 F&O Section 14.6 akzeptiert `fn:serialize($arg, $params)` als zweites Argument entweder ein `<output:serialization-parameters>`-Element **oder** eine **`map(*)`** (z. B. `map { 'method': 'json', 'indent': true(), 'cdata-section-elements': (xs:QName('a')), 'use-character-maps': map { '&': 'AMP' } }`).
   - Prüfe `../../test-harness/build/qt3-test-suite/fn/serialize/_serialize.xml` (`serialize-xml-110`, `132`, `133` etc.) auf fehlende Map-Optionen, Typprüfungen (`XPTY0004` / `SEPM0016` / `SEPM0017`) und adaptive/json/xml-Serialisierung.

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 22.1: `fn:parse-json` & `fn:json-doc` Optionen, Escaping, Fallback & URI-Auflösung
1. **Untersuche die 31 Fehler in `-PtestSet=fn-json-doc` und 22 Fehler in `-PtestSet=fn-parse-json`:**
   - Prüfe die bestehende JSON-Parser-Implementierung in `runtime` (z. B. `JsonFunctions` / `JsonParser`) und stelle sicher:
     - Vollständige Validierung der Optionen-Map (`liberal`, `duplicates`, `escape`, `fallback`, `validate`) mit spezifikationskonformen Fehlercodes (`FOJS0001`, `FOJS0003`, `FOJS0004`, `FOJS0005`, `XPTY0004`).
     - Korrekte Behandlung von `\uXXXX`-Escapes, Surrogate-Pairs, ungepaarten Surrogates (`\uD800` -> `\uFFFD` oder `fallback`-Aufruf oder Escaping bei `escape=true`) und unzulässigen XML-1.0-Steuerzeichen.
     - Korrekte Auflösung relativer URIs in `fn:json-doc($href)` gegen die Base-URI (inkl. `W3cEnvironmentResolver` `<resource>`-Mappings aus `catalog.xml` / Test-Set-XML, falls QT3-Tests `<resource uri="..." file="..."/>` nutzen – prüfe `_json-doc.xml`!).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-parse-json` und `-PtestSet=fn-json-doc` aus.
   - **Commit:** `fix(runtime): complete fn:parse-json and fn:json-doc options, escaping, and URI resolution`

### Schritt 22.2: `fn:unparsed-text`, `fn:unparsed-text-lines` & `fn:unparsed-text-available` (inkl. `<resource>`-Support im Harness)
1. **Untersuche die 27 Fehler in `-PtestSet=fn-unparsed-text` und 29 Fehler in `-PtestSet=fn-unparsed-text-lines`:**
   - **Wichtiger Check im Test-Harness (`W3cEnvironmentResolver`):** Prüfe in `../../test-harness/build/qt3-test-suite/fn/unparsed-text/_unparsed-text.xml`, ob Tests `<resource uri="..." file="..." encoding="..."/>` in `<environment>` verwenden! Falls ja, registriere diese Resource-URI-Mappings im `Controller` / `DocumentRuntime` (analog zu `<collection>`), damit `fn:unparsed-text` und `fn:json-doc` die offiziellen QT3-Test-Ressourcen finden!
   - Implementiere bzw. härte in `runtime` (`UnparsedTextRuntime` / `DocumentRuntime`):
     - Fragment-Identifier-Check (`#` in URI $\rightarrow$ `FOUT1170`),
     - Strikte `CharsetDecoder`-Konfiguration mit `CodingErrorAction.REPORT` (ungültige Bytes $\rightarrow$ `FOUT1190`),
     - BOM-Erkennung und Entfernung (UTF-8, UTF-16BE, UTF-16LE),
     - XML-1.0-Zeichen-Validierung (Zeichen außerhalb `#x9 | #xA | #xD | [#x20-#xD7FF] | [#xE000-#xFFFD] | [#x10000-#x10FFFF]` $\rightarrow$ `FOUT1190`),
     - Exaktes Zeilen-Splitting in `fn:unparsed-text-lines`.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-unparsed-text`, `-PtestSet=fn-unparsed-text-lines` und `-PtestSet=fn-unparsed-text-available` sowie `-PtestSet=fn-json-doc` aus.
   - **Commit:** `fix(runtime,harness): harden fn:unparsed-text* decoding, XML char checks, and catalog resource mappings`

### Schritt 22.3: `fn:serialize#2` mit `map(*)`-Optionen
1. **Untersuche die 21 Fehler in `-PtestSet=fn-serialize`:**
   - Prüfe [`SerializationParameterParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java) (358 LOC) und die Aufrufstelle von `fn:serialize`:
     - Vervollständige das Auslesen von `map(*)`-Serialisierungsparametern (`method`, `version`, `html-version`, `encoding`, `indent`, `omit-xml-declaration`, `standalone`, `doctype-public`, `doctype-system`, `cdata-section-elements`, `suppress-indentation`, `item-separator`, `use-character-maps`, `allow-duplicate-names`, `json-node-output-method`, `normalization-form`, `byte-order-mark`, `undeclare-prefixes`).
     - Stelle sicher, dass ungültige Map-Werte bzw. ungültige Element-Parameter die spezifizierten Fehlercodes (`XPTY0004`, `SEPM0016`, `SEPM0017`, `SENR0001`) werfen.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-serialize` aus.
   - **Commit:** `fix(runtime): complete fn:serialize map-based serialization parameters and error codes`

### Schritt 22.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 22 JSON, unparsed-text, and fn:serialize fixes`

# Session Context: Phase 24 – `fn:format-dateTime`/`format-date`, UCA-Collations & Verbleibende Regex-Klassen (`regex-classes`, `fn-matches.re`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 24** der Dagny-Architektur-Roadmap: **Vervollständigung der Datums-/Zeit-Formatierung (`fn:format-dateTime`, `fn:format-date`, `fn:format-time`), der UCA-Collation-Query-Parameter (`misc-UCACollation`) sowie der letzten 29 `regex-classes`-Tests in W3C XSLT 3.0 und 15 `fn-matches.re`-Tests in QT3**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (24.1, 24.2, 24.3, 24.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Diese drei Bereiche umfassen zusammen **~110 konzentrierte Fehler** (darunter der mit Abstand größte verbleibende Einzel-Block in W3C XSLT 3.0: `regex-classes` mit 29 der letzten 152 W3C-Fehler!):
1. **`regex-classes` (29 W3C-XSLT-3.0-Fehler) & `fn-matches.re` (15 QT3-Fehler) = 44 Fehler:**
   - Nach Phase 19 bestehen bereits 91 / 120 `regex-classes`-Tests und 988 / 1.003 `fn-matches.re`-Tests.
   - Die verbleibenden 29 `regex-classes`-Tests prüfen sehr spezifische Unicode-/XSD-1.1-Regeln in [`XPathRegexTranslator.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexTranslator.java) und [`XPathRegexProperties.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexProperties.java):
     - Exakte Codepoint-Bereiche für `\d`, `\D`, `\w`, `\W`, `\s`, `\S`, `\i`, `\I`, `\c`, `\C` gemäß XML Schema 1.1 Part 2 (Achtung: `\w` in XSD ist `[^\p{P}\p{Z}\p{C}]`, **nicht** Java `\w`! Und `\d` in XSD ist `\p{Nd}`, **nicht** nur `[0-9]`! Und `\s` in XSD ist exakt `[ \t\r\n]`, **ohne** `\f` oder `\u000B`!).
     - Exakte Unicode-Block-Namen (z. B. `\p{IsPrivateUse}`, `\p{IsHighSurrogates}`, `\p{IsBasicLatin}`, Unterschiede zwischen XSD-1.0- und XSD-1.1-/Unicode-Blocknamen) sowie `\P{...}` auf Non-BMP-Zeichen (Surrogate Pairs in Java!).
2. **`fn-format-dateTime` (21 QT3-Fehler), `fn-format-date` (19 QT3-Fehler) & `fn-format-time` = ~45 Fehler:**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/fn/format-date` und `fn/format-dateTime/`:
     - Breiten-Spezifikatoren (`min-width,max-width`, z. B. `[Y0001,2-2]`, `[f001,1-3]`, `[MNn,3-3]`),
     - Timezone-Komponenten `[Z]` / `[z]` (ISO-8601-Offsets, `Z` vs. `+00:00`, `[Z00:00t]`, `[ZN]`, `[ZZ]`),
     - Kalender-Spezifikationen (`AD`, `ISO`, `CE`, `OS` – inkl. Fallback-Marker `[Calendar: AD]` wenn ein nicht unterstützter Kalender angefordert wird!),
     - Fehlercodes `FOFD1340` (ungültige Picture-Syntax) und `FOFD1350` (Komponente nicht verfügbar für den Typ, z. B. `[H]` in `format-date`).
3. **`misc-UCACollation` (25 QT3-Fehler):**
   - In XPath 3.1 F&O Section 5.3.3 unterstützt die UCA-Collation-URI `http://www.w3.org/2013/collation/UCA?...` Query-Parameter wie `lang=...`, `strength=primary|secondary|tertiary|quaternary|identical`, `caseFirst=upper|lower`, `numeric=yes|no`, `alternate=non-ignorable|shifted`, `backwards=yes|no`, `normalization=yes|no`, `fallback=yes|no` (bei `fallback=no` und nicht unterstütztem Parameter muss **`FOCH0002`** geworfen werden!).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 24.1: Schließung der 29 `regex-classes`- & 15 `fn-matches.re`-Lücken
1. **Untersuche alle 29 fehlgeschlagenen Tests in `w3cTest -PtestSet=regex-classes` und die 15 in `qt3Test -PtestSet=fn-matches.re`:**
   - Prüfe die tatsächlichen vs. erwarteten Codepoint-Listen in `regex-classes-001..120`!
   - Korrigiere in [`XPathRegexTranslator.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexTranslator.java) und [`XPathRegexProperties.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexProperties.java):
     - Exakte XSD-Definition von `\i`, `\I`, `\c`, `\C`, `\w`, `\W`, `\d`, `\D`, `\s`, `\S` (inkl. korrekter Behandlung innerhalb negierter Klassen `[^...]` und bei Subtraktionen `[...-[...]]`),
     - Unicode-Kategorien (`\p{L}`, `\p{C}`, `\p{Cn}`, etc.) und XSD-Unicode-Blöcke (`\p{Is...}`) inkl. Non-BMP-Codepoints (`U+10000..U+10FFFF`)!
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=regex-classes` und `./gradlew :test-harness:qt3Test -PtestSet=fn-matches.re` aus.
   - **Commit:** `fix(runtime): align XPathRegexTranslator character classes and Unicode blocks with XSD 1.1`

### Schritt 24.2: Vervollständigung von `fn:format-dateTime`, `fn:format-date` & `fn:format-time`
1. **Untersuche die 21 Fehler in `-PtestSet=fn-format-dateTime` und 19 Fehler in `-PtestSet=fn-format-date`:**
   - Prüfe die bestehende Datumsformatierung in `de.lyca.dagny.runtime.fn` (z. B. `DateTimeFunctions.java` / `DateTimeFormatter` – halte jede neue/geänderte Helferklasse unter 500 LOC):
     - Korrekte Anwendung von `min-width` und `max-width` (insb. bei Jahreszahlen `[Y,2-2]` -> letzte 2 Ziffern, Sekundenbruchteilen `[f001,1-3]`, Monats-/Wochentagsnamen `[MNn,3-3]`).
     - Korrekte Timezone-Formatierung (`[Z]`, `[z]`, `[Z00:00]`, `[Z00:00t]`, `[Z0000]`).
     - Korrekte ISO-Wochennummer `[W]`/`[w]`, Tag im Jahr `[d]`, Tag in der Woche `[F]`, und Fehlercodes `FOFD1340` / `FOFD1350`.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-format-dateTime`, `-PtestSet=fn-format-date`, `-PtestSet=fn-format-time` und `./gradlew :test-harness:w3cTest -PtestSet=format-date` aus.
   - **Commit:** `fix(runtime): complete fn:format-dateTime/date/time width, timezone, and calendar picture formatting`

### Schritt 24.3: UCA-Collation-Parameter & `misc-UCACollation`
1. **Untersuche die 25 Fehler in `qt3Test -PtestSet=misc-UCACollation`:**
   - Prüfe `de.lyca.dagny.runtime.collation` (`CollationContext` / `UcaCollation`):
     - Vollständiges Parsen der UCA-Query-Parameter (`lang`, `strength`, `alternate`, `backwards`, `normalization`, `caseLevel`, `caseFirst`, `numeric`, `reorder`, `maxVariable`, `fallback`).
     - Implementiere `numeric=yes` (natürliche Zahlen-Sortierung für Ziffernfolgen in Strings!), `caseFirst=upper|lower` (über `RuleBasedCollator`-Regeln oder gezielten Comparator), `strength` (`Collator.PRIMARY`, `SECONDARY`, `TERTIARY`, `IDENTICAL`) und `fallback=no` (`FOCH0002` bei unbekannten/nicht unterstützten Parametern!).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=misc-UCACollation` und `-PtestSet=fn-collation-key` aus.
   - **Commit:** `fix(runtime): complete UCA collation query parameters, numeric sorting, and fallback validation`

### Schritt 24.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 24 regex, date formatting, and UCA collation fixes`

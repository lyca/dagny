# Session Context: Phase 104 – JDK-natives `FULLY-NORMALIZED` in `fn:normalize-unicode` & XSLT-3.0-Serialisierung (`UNICODE-FULLY-NORM`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 104** der Dagný-Architektur-Roadmap: **JDK-native Unterstützung der Unicode-Normalisierungsform `FULLY-NORMALIZED` (ohne ICU4J-Abhängigkeit, unter Beibehaltung von `ADR-006`) in `fn:normalize-unicode(...)` (F&O 3.1 §7.4.6) sowie in der XSLT-3.0-Serialisierung (`normalization-form="fully-normalized"` mit `SERE0012`-Prüfung), inklusive QT3-Catalog-Filter für `<additional_normalization_form>`, erschöpfender Verifikationstests, Baseline-Update und Dokumentations-Synchronisation**.

Beachte zwingend die folgenden **Arbeits- und Qualitätsregeln**:
1. **Keine neue externe Abhängigkeit (`ADR-006` wahren):** Kein ICU4J! Die Erkennung von *Composing Characters* basiert rein auf JDK 25 (`java.text.Normalizer` + kompakter unveränderlicher BitSet-/Range-Tabelle).
2. **Exakte W3C-CharMod-Norm-Semantik:** Ein *Composing Character* ist **nicht** nur ein Zeichen mit `Canonical_Combining_Class != 0`, sondern **auch** jedes Starter-Zeichen (`ccc == 0`), das als zweites Zeichen in einer kanonischen Komposition vorkommt (z. B. `U+09BE` *BENGALI VOWEL SIGN AA* und Hangul V/T-Jamo).
3. **Dateigrößen- & Code-Qualitäts-Disziplin:** [`XmlTextEscaper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java) steht bereits bei **835 LOC** (Limit 850 LOC). Lagere die Normalisierungslogik zwingend in eine neue Hilfsklasse `UnicodeNormalizer` aus. 0 `ThreadLocal`s / 0 `synchronized`, Checkstyle 0 Warnungen, `javadoc` `-Xdoclint:all,-missing -Werror`.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` und `./scripts/gradle_compact.py :test-harness:qt3Test` (inkl. aktualisierter `expected-pass-qt3.txt`).
5. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`UNICODE-FULLY-NORM`)

1. **Aktueller Stand in `fn:normalize-unicode`:**
   - [`UriCollectionAndMiscFunctions.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/UriCollectionAndMiscFunctions.java#L432-L456) (`normalizeUnicode`) unterstützt `""`, `"NFC"`, `"NFD"`, `"NFKC"`, `"NFKD"` via `java.text.Normalizer` und wirft für `"FULLY-NORMALIZED"` aktuell `FOCH0003`.
2. **Aktueller Stand in der Serialisierung (`normalization-form="fully-normalized"`):**
   - Alle vier Validierungs-/Verarbeitungsstellen lehnen `"fully-normalized"` aktuell ab bzw. ignorieren es:
     - [`OutputProperties.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/OutputProperties.java#L299-L305) (`SESU0011`)
     - [`SerializationParameterParser.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java#L326-L332) (`SESU0011`)
     - [`ModelBuilder.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java#L613-L618) (`SESU0011`)
     - [`XmlTextEscaper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L822-L834) (`getNormalizerForm(...)` — Datei hat bereits **835 LOC**, Limit 850 LOC!).
3. **Kritische W3C-Spezifikations- und Test-Fakten (Fallstricke!):**
   - **Starter als *Composing Character*:** QT3-Test **`cbcl-fn-normalize-unicode-006`** prüft Codepoint `2494` (`U+09BE`, *BENGALI VOWEL SIGN AA*, `া`): Dieser hat `ccc == 0`, komponiert aber kanonisch mit `U+09C7` zu `U+09CB`. Daher **muss** `fn:normalize-unicode('&#x09BE;', 'FULLY-NORMALIZED')` exakt `' &#x09BE;'` (mit führendem `U+0020`) liefern! Eine naive Prüfung via `Character.getType(cp) == NON_SPACING_MARK` wäre falsch.
   - **Unterschiedliche Semantik zwischen F&O und Serialization:**
     - **`fn:normalize-unicode($s, 'FULLY-NORMALIZED')` (F&O 3.1 §7.4.6):** Normalisiert nach `NFC` und stellt bei führendem *Composing Character* ein Leerzeichen (`U+0020`) voran (ein leerer String bleibt `""`).
     - **XSLT/XQuery Serialization 3.1 (`normalization-form="fully-normalized"`):** Normalisiert nach `NFC` und wirft **`SERE0012`**, wenn ein relevantes Konstrukt (Text-/Elementinhalt, Attributwert, Kommentar, PI-Inhalt, Element-/Attribut-/PI-Name) mit einem *Composing Character* beginnt — genau das testet der W3C-Test `output-0193` (`<doc>&#x0301;hello</doc>`, der bislang über die Alternativ-Assertion `SESU0011` bestand und danach das echte `SERE0012` liefert!).
   - **QT3-Katalog-Fallstrick (`cbcl-fn-normalize-unicode-001a` / `006a`):**
     - `cbcl-fn-normalize-unicode-001` & `006` tragen `<additional_normalization_form value="support FULLY-NORMALIZED" satisfied="true"/>` (bestehen nach dieser Phase neu!).
     - `cbcl-fn-normalize-unicode-001a` & `006a` tragen `<additional_normalization_form value="support FULLY-NORMALIZED" satisfied="false"/>` (Gegentests für Prozessoren *ohne* `FULLY-NORMALIZED`, erwarten `FOCH0003`).
     - [`W3cCatalogLoader.java`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java) wertet `<additional_normalization_form>` bisher nicht aus! Ohne dieses Dependency-Filter würden `001a` und `006a` als Regression fehlschlagen. Deshalb muss `W3cCatalogLoader` `<additional_normalization_form value="support FULLY-NORMALIZED" satisfied="false"/>` überspringen und [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) aktualisiert werden (`001`/`006` hinzu, `001a`/`006a` entfernt).

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 104.1: JDK-native `UnicodeNormalizer`-Hilfsklasse & `fn:normalize-unicode(..., 'FULLY-NORMALIZED')` (`UNICODE-FULLY-NORM`)
1. **Neue Klasse `runtime/src/main/java/de/lyca/dagny/runtime/fn/UnicodeNormalizer.java` (≤ 250 LOC, 0 `synchronized`, 0 `ThreadLocal`):**
   - Verwalte eine unveränderliche statische `BitSet`- oder kompakte Range-Tabelle für `0x0000..0x10FFFF`, die exakt alle Unicode-*Composing Characters* nach W3C CharMod-Norm abdeckt:
     - (a) alle Codepoints mit `Canonical_Combining_Class != 0`, sowie
     - (b) alle kanonischen Kompositions-Zweitzeichen (inkl. `U+09BE`, `U+09D7` sowie Hangul V/T-Jamo `U+1161..U+1175` und `U+11A8..U+11C2`), deterministisch aus JDK 25 `Normalizer`/`UnicodeData` erzeugt bzw. gegen diese verifiziert.
   - Biete folgende öffentliche API:
     - `public static boolean isComposingCharacter(int codePoint)`
     - `public static String normalizeFullyNormalized(String input)`: liefert `""` für `""`, normalisiert via `Normalizer.normalize(input, Normalizer.Form.NFC)` und stellt `" "` voran, falls `isComposingCharacter(nfc.codePointAt(0))`.
     - `public static String serializeFullyNormalized(String input)`: normalisiert via `NFC` und wirft `new DynamicError("SERE0012", ...)`, falls `!nfc.isEmpty() && isComposingCharacter(nfc.codePointAt(0))`.
2. **Integration in `fn:normalize-unicode`:**
   - Erweitere [`UriCollectionAndMiscFunctions.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/UriCollectionAndMiscFunctions.java#L432-L456) um `case "FULLY-NORMALIZED"` und delegiere an `UnicodeNormalizer.normalizeFullyNormalized(str)`.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :runtime:test`
   - Commit: `feat(fn): implement JDK-native FULLY-NORMALIZED in fn:normalize-unicode`

### Schritt 104.2: Serialisierung `normalization-form="fully-normalized"` mit `SERE0012` (`UNICODE-FULLY-NORM`)
1. **Validierung an allen drei Deklarationsstellen öffnen:**
   - Erlaube `"fully-normalized"` (case-insensitive) in [`OutputProperties.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/OutputProperties.java#L299-L305), [`SerializationParameterParser.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java#L326-L332) und [`ModelBuilder.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java#L613-L618).
2. **Anwendung in `XmlTextEscaper` & `XmlSerializer`:**
   - Halte die Änderung in [`XmlTextEscaper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L822-L834) (835 LOC!) minimal und delegiere an `UnicodeNormalizer.serializeFullyNormalized(...)`.
   - Prüfe in [`XmlSerializer.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java) alle relevanten Konstrukte (Textinhalt, Attributwerte, Kommentare, PI-Inhalt, Element-/Attribut-/PI-Namen) bei `normalization-form="fully-normalized"`, sodass exakt bei führendem *Composing Character* am Konstruktanfang **`SERE0012`** geworfen wird (achte bei gestreamten/gestückelten Text-Chunks darauf, nur den Anfang des Konstrukts zu prüfen).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="output-0193"` (verifiziere, dass `SERE0012` statt `SESU0011` geworfen wird)
   - `./scripts/gradle_compact.py :runtime:test :compiler:test`
   - Commit: `feat(serializer): support normalization-form='fully-normalized' with SERE0012 validation`

### Schritt 104.3: QT3-Catalog-Filter, Unit-Tests, Baseline-Update & Doku-Sync (`UNICODE-FULLY-NORM`)
1. **QT3-Catalog-Dependency in `W3cCatalogLoader` auswerten:**
   - Werte in [`W3cCatalogLoader.java`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java) `<additional_normalization_form>` aus: überspringe Testfälle mit `value="support FULLY-NORMALIZED"` und `satisfied="false"`, da Dagný `FULLY-NORMALIZED` nun unterstützt.
2. **Neue Unit-Testklasse `runtime/src/test/java/de/lyca/dagny/runtime/fn/UnicodeNormalizerTest.java` (≤ 300 LOC):**
   - Teste ASCII, leeren String, `U+0301` (Combining Acute Accent, `ccc = 230`), `U+09BE` (Bengali Vowel Sign AA, `ccc = 0` Composition-Second!), Hangul V/T-Jamo (`U+1161`, `U+11A8`), reguläre Starter (keine Space-Voranstellung), NFC-Dekomposition + Rekomposition (`"e\u0301"` → `"\u00E9"`).
   - Verifiziere die *Composing-Character*-Tabelle erschöpfend gegen `java.text.Normalizer` über alle relevanten Unicode-Codepoints (`0x0000..0x10FFFF` für alle kanonischen 2er-Kompositionen).
   - Ergänze Serialisierungstests für `normalization-form="fully-normalized"` (Erfolgsfälle sowie `SERE0012` für Text, Attribut, Kommentar und PI).
3. **QT3-Baseline & Dokumentation aktualisieren:**
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-normalize-unicode"` (prüfe, dass `cbcl-fn-normalize-unicode-001` & `006` bestehen und `001a` & `006a` sauber übersprungen werden).
   - Aktualisiere [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) (`cbcl-fn-normalize-unicode-001` & `006` rein, `001a` & `006a` raus).
   - Synchronisiere [`docs/architecture/09_architecture_decisions.md`](../../docs/architecture/09_architecture_decisions.md) (`ADR-006`), [`docs/architecture_en/09_architecture_decisions.md`](../../docs/architecture_en/09_architecture_decisions.md), [`docs/architecture/11_risks_and_technical_debt.md`](../../docs/architecture/11_risks_and_technical_debt.md), [`docs/architecture_en/11_risks_and_technical_debt.md`](../../docs/architecture_en/11_risks_and_technical_debt.md) und [`README.md`](../../README.md) (inkl. aktualisierter QT3-Restzahl).
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - `./scripts/gradle_compact.py :test-harness:qt3Test`
   - Commit: `test(unicode): add UnicodeNormalizer tests, wire QT3 dependency filter, and update docs`

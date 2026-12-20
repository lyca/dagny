# Session Context: Phase 97 – Runtime-Unit-Tests (`format`, `CopyRuntime`, `fn:serialize`, F&O) & Coverage-Ratchet (`TEST-RT`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 97** der Dagný-Architektur-Roadmap: **Schließung der verbleibenden schnellen Unit-Test-Lücken im `:runtime`-Modul (`de.lyca.dagny.runtime.format` `44,7 %`, `SerializeFunctionSupport` `10,3 %`, `CopyRuntime` `36,0 %`, `NodePathFunctions` `33,7 %`, `UriCollectionAndMiscFunctions` `39,8 %`, `JsonParser` `52,9 %`, `DurationValue` `44,8 %`) sowie Anhebung des in Phase 94 eingeführten JaCoCo-Coverage-Verification-Ratchets**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Direkte, schnelle `:runtime`-Unit-Tests für Fehler- & Randfälle:**
   - Viele Runtime-Klassen (z. B. `NumberFormatter`, `SerializeFunctionSupport`, `CopyRuntime`, `JsonParser`, `DurationValue`, `NodePathFunctions`) werden bislang überwiegend indirekt über die langsame W3C-/QT3-Suite oder gar nicht auf Edge-Cases (Fehlercodes, ungültige Picture-Strings, Escaping, Off-Heap-NodeStore-Kopien, Surrogate-Pairs, Overflow) getestet.
   - Jeder neue Test prüft konkrete W3C-F&O-3.1-/XSLT-3.0-Spezifikationsanforderungen inkl. exakter Fehlercodes (`FOJS0001`, `FOJS0003`, `FODT0001`, `FODT0002`, `SEPM0016`, `SENR0001`, `XTDE0410`, `XTDE0420`, `FODC0002`).
2. **Kein Rückschritt bei Performance oder Architektur-Metriken:**
   - Rein testseitig (außer falls echte Bugs gefunden werden); `ArchitectureMetricsTest` und Checkstyle (`maxWarnings = 0`) müssen grün bleiben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `jacocoAggregatedReport`, `jacocoAggregatedVerification` mit angehobenem Schwellwert (Ziel: aggregiert **≥ 78 % Line**, **≥ 58 % Branch**).
4. **Dateigrößen-Disziplin & Git-Disziplin:** Neue Testklassen ≤ 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`TEST-RT`)

1. **Aggregierte JaCoCo-Coverage der schwächsten `:runtime`-Klassen (nach Phase 93):**
   - [`NumberFormatter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/format/NumberFormatter.java): **42,1 % Line** (`180/311` missed), **26,3 % Branch** (Paket `runtime.format` hat **0** eigene Testdateien!).
   - [`SerializeFunctionSupport.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializeFunctionSupport.java): **10,3 % Line** (`208/232` missed), **8,2 % Branch**.
   - [`RecordingXmlSerializer.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/RecordingXmlSerializer.java): **0,0 %** in `:runtime:test`.
   - [`CopyRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CopyRuntime.java): **36,0 % Line** (`314/491` missed), **24,4 % Branch**.
   - [`NodePathFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodePathFunctions.java): **33,7 % Line** (`279/421` missed), **23,3 % Branch**.
   - [`UriCollectionAndMiscFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/UriCollectionAndMiscFunctions.java): **39,8 % Line** (`209/347` missed), **28,2 % Branch**.
   - [`StringFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/StringFunctions.java): **46,7 % Line** (`169/317` missed), **27,9 % Branch**.
   - [`JsonParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java): **52,9 % Line** (`164/348` missed), **31,5 % Branch**.
   - [`DurationValue.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/DurationValue.java): **44,8 % Line** (`158/286` missed), **43,9 % Branch**.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 97.1: Unit-Tests für `NumberFormatter`, `SerializeFunctionSupport`, `RecordingXmlSerializer` & `CopyRuntime` (`TEST-RT`)
1. **Neue Testklasse `runtime/src/test/java/de/lyca/dagny/runtime/format/NumberFormatterAndFormatRuntimeTest.java` (≤ 400 LOC):**
   - Teste `NumberFormatter` & `FormatRuntime`: dezimale, römische (`i`/`I`), alphabetische (`a`/`A`), Unicode-Ziffern, `w`/`W`/`Ww` (Wörter/Ordinalzahlen), `grouping-separator`/`grouping-size`, `letter-value="traditional|alphabetic"`, `format-integer`, `format-number` (Dezimalformate, Prozent/Promille, Exponenten, `NaN`/`Infinity`, negative Sub-Pictures, ungültige Picture-Strings `FODF1310`).
2. **Neue Testklasse `runtime/src/test/java/de/lyca/dagny/runtime/serializer/SerializeFunctionAndRecordingTest.java` (≤ 400 LOC):**
   - Teste `SerializeFunctionSupport` (`fn:serialize` mit XML-, HTML-, XHTML-, JSON-, Text- und Adaptive-Methode, Options-Map & `output:serialization-parameters`-Element, `cdata-section-elements`, `use-character-maps`, `indent`, `omit-xml-declaration`, `item-separator`, `json-node-output-method`, Fehlerfälle `SEPM0016`/`SENR0001`/`SERE0020`).
   - Teste `RecordingXmlSerializer`: Aufzeichnung & Replay von Elementen, Attributen, Namespaces, Text, Kommentaren, PIs, CDATA und `xsl:try`-Rollback-Verhalten.
3. **Neue Testklasse `runtime/src/test/java/de/lyca/dagny/runtime/transform/CopyRuntimeTest.java` (≤ 400 LOC):**
   - Teste `CopyRuntime` auf sowohl `FlatNodeStore` als auch `MemorySegmentNodeStore`: tiefes `copy-of`, flaches `copy`, `copy-namespaces="no"`, `inherit-namespaces="no"`, Attribute/Namespaces/Kommentare/PIs/Dokumentknoten, synthetische/transiente Knoten, Fehler bei Attribut nach Kindknoten (`XTDE0410`) und Namespace nach Attribut (`XTDE0420`).
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `test(runtime): add unit tests for NumberFormatter, SerializeFunctionSupport, RecordingXmlSerializer, and CopyRuntime`

### Schritt 97.2: Unit-Tests für `NodePathFunctions`, `UriCollectionAndMiscFunctions`, `JsonParser`, `DurationValue` & JaCoCo-Ratchet (`TEST-RT`)
1. **Neue Testklasse `runtime/src/test/java/de/lyca/dagny/runtime/fn/NodeUriAndStringFunctionsTest.java` (≤ 450 LOC):**
   - Teste `NodePathFunctions` (`fn:path`, `fn:root`, `fn:id`, `fn:idref`, `fn:element-with-id`, `fn:generate-id`, `fn:lang`, `fn:has-children`, `fn:innermost`, `fn:outermost`, `fn:base-uri`, `fn:document-uri`), `UriCollectionAndMiscFunctions` (`fn:resolve-uri`, `fn:encode-for-uri`, `fn:iri-to-uri`, `fn:escape-html-uri`, `fn:environment-variable`, `fn:collation-key`, `fn:parse-xml`, `fn:parse-xml-fragment`, `fn:unparsed-text*`) sowie Randfälle in `StringFunctions` (`normalize-unicode`, `translate`, `codepoints-to-string`, `string-to-codepoints`, Surrogate-Pairs).
2. **Erweitere JSON- & Duration-Tests (`JsonParserEdgeCasesTest` / `DurationValueTest`, ≤ 400 LOC):**
   - `JsonParser`: Escape-Sequenzen (`\uXXXX`, hohe/tiefe Surrogate-Pairs, isolierte Surrogate mit `escape=true/false` und `fallback`-Funktion), `duplicates="reject|use-first|use-last|retain"`, `liberal=true/false`, Syntaxfehler (`FOJS0001`, `FOJS0003`, `FOJS0005`), tiefe Verschachtelung.
   - `DurationValue`: Parsing (`P...`, negative Durations, Bruchteile von Sekunden, ungültige Strings `FORG0001`), `xs:yearMonthDuration` / `xs:dayTimeDuration`-Arithmetik (`+`, `-`, `*`, `/`, Division durch 0 `FODT0002`, Overflow `FODT0001`), Normalisierung & Vergleiche.
3. **Anhebung des JaCoCo-Coverage-Gates:**
   - Prüfe das neue Ergebnis von `./scripts/gradle_compact.py jacocoAggregatedReport` und hebe die Schwellwerte in `jacocoAggregatedVerification` auf das erreichte Niveau (abgerundet mit kleinem Puffer, z. B. **≥ 77–78 % Line / ≥ 58 % Branch**) als dauerhaften Ratchet an!
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification`
   - `./scripts/gradle_compact.py check`
   - Commit: `test(runtime): expand F&O, JSON, and Duration unit tests and ratchet aggregated JaCoCo coverage gate`

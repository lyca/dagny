# Session Context: Phase 70 – Stack-sichere JSON-Verarbeitung & direktes `FlatNodeStoreBuilder`-Ziel in `JsonToXmlConverter` (`HIGH-SEC3`, `MEDIUM-PERF2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 70** der Dagny-Architektur-Roadmap: **Absicherung von [`JsonParser`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java#L232-L345), [`JsonToXmlConverter`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonToXmlConverter.java#L106-L119) und [`XmlToJsonConverter`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/XmlToJsonConverter.java#L128-L200) gegen `StackOverflowError`-DoS bei tief verschachteltem JSON/XML sowie Eliminierung des unnötigen XML-String-Serialize-and-Reparse-Roundtrips in [`JsonToXmlConverter`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonToXmlConverter.java#L106-L118)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Kein ungeschützter `StackOverflowError` bei untrusted JSON/XML:**
   - Tief verschachteltes JSON (z. B. `[[[[...10 000...]]]]` oder `{"a":{"a":...}}`) darf in `fn:parse-json()` und `fn:json-to-xml()` **niemals** einen `StackOverflowError` auslösen — entweder über eine **iterative** Parser-Zustandsmaschine (bevorzugt, unterstützt beliebige Tiefe sicher auf dem Heap!) oder über ein explizites, konfigurierbares Nesting-Limit im `XmlSecurityPolicy`-Kontext mit sauberem `DynamicError("FOJS0001", ...)`. Bevorzugt: **iterativ** für `JsonParser`, `JsonToXmlConverter` und `XmlToJsonConverter` (analog Phase 65/67/68), sodass auch legitime tiefe Strukturen sauber funktionieren und `StackOverflowError` architektonisch unmöglich wird!
2. **Kein Woodstox-Re-Parsing in `JsonToXmlConverter`:**
   - `JsonToXmlConverter` erzeugt derzeit erst einen riesigen XML-`String` (`String xml = parser.parse()`), wickelt ihn in `StringReader` und lässt ihn durch `new XmlTreeLoader(...).load(...)` komplett neu parsen! Schreibe stattdessen direkt in einen `FlatNodeStoreBuilder` (Start-Dokument, `fn:map`/`fn:array`/`fn:string`/`fn:number`/`fn:boolean`/`fn:null` mit korrektem `xmlns="http://www.w3.org/2005/xpath-functions"`, `key`- und `escaped`/`escaped-key`-Attributen).
3. **100 % XPath-3.1-JSON-Konformität:** Alle `FOJS0001`–`FOJS0007`-Fehlercodes, `duplicates` (`reject`/`retain`/`use-first`/`use-last`), `liberal`, `escape`, `fallback`, Surrogate-Escaping (`\uD83D\uDE00` vs. lone surrogates) und `indent` müssen bitgenau erhalten bleiben.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. QT3 `fn-parse-json`, `fn-json-to-xml`, `fn-xml-to-json` und W3C `json`) muss nach jedem Teilschritt grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-SEC3`, `MEDIUM-PERF2`)

1. **`HIGH-SEC3` (`StackOverflowError`-DoS in `JsonParser`, `JsonToXmlConverter`, `XmlToJsonConverter`):**
   - [`JsonParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java#L232-L345): `parseValue()` → `parseObject()` / `parseArray()` → `parseValue()` ist rein rekursiv ohne Tiefenschutz. Ein 20-KB-JSON mit 10 000 verschachtelten `[` sprengt den JVM-Stack mit `StackOverflowError` (nicht einmal von `xsl:try` fangbar!).
   - [`JsonToXmlConverter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonToXmlConverter.java#L106-L119) (interner `Parser`) und [`XmlToJsonConverter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/XmlToJsonConverter.java#L128-L210) sind ebenfalls rein rekursiv.
2. **`MEDIUM-PERF2` (Doppelter XML-Roundtrip in `JsonToXmlConverter`):**
   - [`JsonToXmlConverter.java#L106-L115`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonToXmlConverter.java#L106-L115): Serialisiert das gesamte JSON als XML-Text (`StringBuilder`), erzeugt daraus einen `String`, öffnet `StringReader` und parst denselben Text mit Woodstox (`XmlTreeLoader`) erneut zu einem `FlatNodeStore` — doppelte CPU-Zeit, doppelter Speicher, unnötiges XML-Escaping & Unescaping!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 70.1: Iteratives `JsonParser` & iteratives `XmlToJsonConverter` (`HIGH-SEC3`)
1. **Iterativer Stack in [`JsonParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java#L232-L355):**
   - Ersetze die Rekursion `parseValue` ↔ `parseObject`/`parseArray` durch einen expliziten Heap-Stack (`ArrayDeque<ContainerFrame>` für offene Objekte mit `MapItem.Builder` / `seenKeys` und offene Arrays mit `ArrayList<Sequence>` / `PersistentSequenceVector.Builder`).
   - Nutze für `ArrayItem` direkt `ArrayItem.of(...)` / `PersistentSequenceVector` (keine unnötige Extra-Kopie) und für `MapItem` direkt `MapItem.Builder` (bei `use-first` prüfe `builder.containsKey(itemKey)` statt zusätzlich ein separates `Set<String> seenKeys` zu pflegen!).
2. **Iterative Traversierung in [`XmlToJsonConverter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/XmlToJsonConverter.java#L128-L230):**
   - Ersetze die Rekursion `serializeElement` durch eine explizite iterative Schleife mit Heap-Stack (`ArrayDeque<ContainerState>` für offene `<fn:map>`/`<fn:array>`-Elemente inkl. `seenKeys`, `indent`-Ebene und nächstem Kindknoten).
   - Prüfe, dass `JsonSerializationSupport` / Escape-Logik keine Per-Char-Allokationen mehr hat.
3. **Tests & Commit:**
   - Ergänze Deep-Nesting-Tests in `JsonFunctionsTest`:
     - `fn:parse-json()` auf 5 000-fach verschachtelten Arrays `[[[...]]]` und Objekten `{"a":{"a":...}}` → läuft ohne `StackOverflowError` sauber durch.
     - `fn:xml-to-json()` auf 5 000-fach verschachtelten `<fn:array>`/`<fn:map>`-Elementen → läuft ohne `StackOverflowError` durch und liefert valides JSON.
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-parse-json"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-xml-to-json"`
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): make JsonParser and XmlToJsonConverter iterative to prevent StackOverflowError`

### Schritt 70.2: Direktes, iteratives `FlatNodeStoreBuilder`-Streaming in `JsonToXmlConverter` (`HIGH-SEC3`, `MEDIUM-PERF2`)
1. **Eliminiere den XML-String-Roundtrip in [`JsonToXmlConverter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/json/JsonToXmlConverter.java#L106-L118):**
   - Schreibe beim iterativen Parsen direkt in `FlatNodeStoreBuilder` (mit `pool` und `baseUri` aus `Controller`):
     - `builder.startDocument()`
     - Root-Element (`map`, `array`, `string`, `number`, `boolean`, `null`) im Namespace `FN_URI` erhält die Default-Namespace-Deklaration `builder.addNamespaceDeclaration(rootElemId, "", FN_URI)`.
     - Kind-Elemente rufen direkt `builder.startElement("", FN_URI, localName)`, `builder.addAttribute("", "", "key", keyVal)` (sowie ggf. `escaped="true"` / `escaped-key="true"`), `builder.addText(val)` und `builder.endElement()` auf.
     - Bei `duplicates = "use-first"` überspringe Duplikat-Werte (per iterativem Skip ohne Knoten im `FlatNodeStoreBuilder` anzulegen!), bei `"reject"` wirf `FOJS0003`, bei `"retain"` emittiere alle Einträge.
   - Entferne die `XmlTreeLoader` / `StringReader`-Abhängigkeit aus `JsonToXmlConverter` vollständig!
2. **Tests & Commit:**
   - Ergänze Deep-Nesting-Test (5 000-fach verschachteltes JSON → `fn:json-to-xml()` ohne `StackOverflowError`) sowie Roundtrip-Tests (`json-to-xml` → `xml-to-json` inkl. `escape=true()`, `duplicates="use-first"/"retain"/"reject"`, `fallback`, Sonderzeichen `<>&"` und Surrogates).
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-json-to-xml"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): build FlatNodeStore directly and iteratively in JsonToXmlConverter without XML re-parsing`

# Session Context: Phase 66 – Zero-Alloc-Text-/JSON-/HTML-Serialisierung & Codepoint-Character-Map-Index (`HIGH-PERF5`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 66** der Dagny-Architektur-Roadmap: **Eliminierung der Per-Character-`String`-Allokationen in [`XmlTextEscaper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L133-L279), [`JsonSerializationSupport`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/JsonSerializationSupport.java#L197-L242) und [`HtmlSerializationSupport`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/HtmlSerializationSupport.java#L227-L275), Umstellung auf Bulk-Chunk-Writes (`out.append(cs, start, end)`) sowie ein primitiver Codepoint-Index für `use-character-maps`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero-Allocation-Disziplin im Serializer-Hot-Path:** Bei der regulären Serialisierung ohne `character-maps` und ohne `normalization-form` (99,9 % aller XSLT-Transformationen) dürfen für Textknoten, Attributwerte und JSON-Strings **keine** `StringBuilder`-Zwischenpuffer und **keine** Per-Character-`String`-Objekte mehr allokiert werden. Unescapte Textabschnitte werden als ganze Spans (`out.append(text, runStart, i)`) geschrieben.
2. **Zero-Per-Char-Alloc auch mit aktiven Character-Maps:** Character-Maps sind laut XSLT 3.0 §20.1 / Serialization 3.1 immer einzelne Unicode-Codepoints (`int` → `String`). Ein gecachter primitiver Codepoint-Index (`IntObjectHashMap<String>` oder kompakte Tabelle) eliminiert `String.subSequence(i, i + charCount).toString()` / `String.valueOf(c)` vollständig und behebt gleichzeitig den Supplementary-Codepoint-Bug in `HtmlSerializationSupport.writeEscapedUriAttribute`!
3. **100 % Serialization-3.1-Konformität:** XML 1.0 vs. 1.1 Control-Char-Regeln (`SERE0006`), `text`-Encoding-Prüfung (`SERE0008`), HTML4 vs. HTML5 `0x7F-0x9F` (`SERE0014`), NFC-Normalisierung (inkl. Normalisierungs-Reihenfolge vor/nach Character-Maps!), URI-Percent-Encoding und JSON-Escaping müssen bitgenau identisch bleiben.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `output`, `character-map`, `serialize` und QT3 `fn-serialize`) muss grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF5`)

1. **[`XmlTextEscaper.writeWithCharMaps`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L133-L161) (Allokationssturm auf jedem einzelnen Zeichen):**
   - Selbst bei `hasCharMaps == false` und `nForm == null` allokiert jeder Aufruf von `writeText`, `writeEscapedText` und `writeEscapedAttribute`:
     - `new StringBuilder()` (`unmappedBuf`),
     - für **jeden einzelnen Codepoint** `text.subSequence(i, i + charCount).toString()` (1 `CharSequence`-Slice + 1 `String` pro Zeichen!),
     - am Ende `unmappedBuf.toString()`,
     - und in [`flushEscapedTextUnmapped`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L203-L242) / [`flushAttributeUnmapped`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L244-L279) wird jedes normale Zeichen einzeln per `out.append((char) cp)` ausgegeben statt in Spans!
   - Bei 10 MB XML-Ausgabe entstehen so ~10 Millionen temporäre 1-Zeichen-`String`-Objekte (~480 MB GC-Churn).
2. **[`JsonSerializationSupport.escapeJsonString`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/JsonSerializationSupport.java#L197-L239):**
   - Zeile 206 (`String chStr = s.substring(i, i + count);`) wird **unbedingt vor `if (hasMaps)`** ausgeführt — allokiert also auch ohne Character-Maps 1 `String` pro Zeichen jedes JSON-Strings.
   - Zeilen 227–231 nutzen `String.format("\\u%04x", cp)` statt direkter 4-Hex-Ziffern-Ausgabe.
3. **[`HtmlSerializationSupport.writeEscapedUriAttribute`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/HtmlSerializationSupport.java#L227-L275):**
   - Ruft unbedingt `Normalizer.normalize(text.toString(), Normalizer.Form.NFC)` auf (auch bei reinem ASCII, wo `Normalizer.isNormalized` / ASCII-Fast-Path 0 Allokationen braucht).
   - Zeile 237 schlägt Character-Maps mit `String.valueOf(c)` (BMP-`char` statt Codepoint) nach und übersieht dadurch Supplementary-Codepoints (`U+10000+`) in URI-Attributen.
   - Zeile 273 ruft `String.format("%%%02X", b & 0xFF)` pro Non-ASCII-UTF-8-Byte auf.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 66.1: Codepoint-Character-Map-Index & Zero-Alloc Bulk-Escaping in `XmlTextEscaper` (`HIGH-PERF5`)
1. **Primitiver Codepoint-Lookup für Character-Maps:**
   - Nutze (oder mache package-übergreifend nutzbar) eine kompakte `CodepointMap` / `IntObjectHashMap<String>` (z. B. `de.lyca.dagny.runtime.serializer.CharMapTable` mit Fast-Path-BMP-Bitset oder `IntObjectHashMap<String>`), die einmalig aus `Map<String, String> characterMaps` aufgebaut und auf `XmlTextEscaper` (oder gecacht auf `OutputProperties` / `XmlSerializer`) vorgehalten wird — 0 `String`-Allokation pro Zeichen!
2. **Refactor [`XmlTextEscaper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java#L120-L318):**
   - **Fast-Path in `writeWithCharMaps`:** Wenn `!hasCharMaps && nForm == null`, rufe **direkt** `flushTextUnmapped(out, text)` / `flushEscapedTextUnmapped(out, properties, text)` / `flushAttributeUnmapped(out, properties, text)` auf `CharSequence text` auf — **0 `StringBuilder`, 0 `subSequence().toString()`, 0 `toString()`**!
   - **Span-basiertes Bulk-Writing** in `flushEscapedTextUnmapped` und `flushAttributeUnmapped`: Merke `int runStart = 0`; nur wenn ein Zeichen tatsächlich escaped werden muss (`<`, `>`, `&`, `"`, `\r`, `\n`, `\t`, Control-Char, unencodierbar), schreibe zuerst `if (i > runStart) out.append(s, runStart, i);`, dann die Escape-Sequenz und setze `runStart = i + charCount`; am Schleifenende `if (runStart < len) out.append(s, runStart, len);`.
   - **ASCII-Fast-Path für `canEncode` / UTF-8:** Bei UTF-8/UTF-16 können alle gültigen Unicode-Codepoints ohne `CharsetEncoder.canEncode(...)` kodiert werden; prüfe `canEncode` im Fast-Path entsprechend günstig.
   - **Character-Map-Pfad:** Nutze den primitiven `int cp -> String`-Lookup und flushe Spans aus `text` (oder erst bei Bedarf `Normalizer.normalize`, wenn `nForm != null && !Normalizer.isNormalized(...)`).
3. **Tests & Commit:**
   - Ergänze Unit-Tests in `XmlSerializerTest` / `XmlTextEscaperTest`: XML 1.0/1.1 Escaping, HTML4/5 `0x7F-0x9F`, Character-Maps inkl. Supplementary-Codepoints (z. B. Emoji `U+1F600`), Normalisierung (NFC/NFD) mit und ohne Character-Maps, sowie einen Performance-Test (Serialisierung eines 2-MB-Textknotens mit/ohne Character-Maps).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): eliminate per-char String allocations and use span bulk-writes in XmlTextEscaper`

### Schritt 66.2: Zero-Alloc-Escaping in `JsonSerializationSupport` & `HtmlSerializationSupport` (`HIGH-PERF5`)
1. **Refactor [`JsonSerializationSupport.escapeJsonString`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/JsonSerializationSupport.java#L197-L242):**
   - Entferne die unbedingte `s.substring(i, i + count)`-Allokation vollständig.
   - Nutze `CharMapTable` (bei `hasMaps`) + Span-basiertes Bulk-Appending (`sb.append(s, runStart, i)`).
   - Ersetze `String.format("\\u%04x", ...)` durch einen allokationsfreien 4-Nibble-Hex-Helper (`HEX_LOWER`).
2. **Refactor [`HtmlSerializationSupport.writeEscapedUriAttribute`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/HtmlSerializationSupport.java#L227-L275):**
   - ASCII-Fast-Path: Vermeide `Normalizer.normalize(...)`, wenn `text` rein ASCII (oder bereits `Normalizer.isNormalized(text, Normalizer.Form.NFC)`) ist.
   - Iteriere codepoint-basiert (`Character.codePointAt`), sodass Character-Maps auch Supplementary-Codepoints in HTML-URI-Attributen korrekt ersetzen.
   - Ersetze `String.format("%%%02X", ...)` durch direkte Hex-Ausgabe (`HEX_UPPER`), und schreibe unescapte ASCII-Runs per `out.append(normalized, runStart, i)`.
3. **Tests & Commit:**
   - Ergänze Tests für JSON-Escaping (mit/ohne Character-Maps, Control-Chars, Supplementary-Codepoints, ASCII-Encoding) und HTML-URI-Attribute (ASCII-Fast-Path, Umlaute/UTF-8, Supplementary-Codepoints mit Character-Map).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): eliminate per-char allocations and fix supplementary char-maps in JSON and HTML serializers`

# Session Context: Phase 84 – Zero-Alloc XML-Ingestion in `XmlTreeLoader` & Sparse-Namespace-Arrays in `FlatNodeStore` (`PERF-INGEST`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 84** der Dagný-Architektur-Roadmap: **Halbierung der Heap-Allokationen beim XML-Parsen (Ziel: von 578 KiB/op in `XmlIngestionBenchmark` auf ≤ 280 KiB/op – auf Niveau oder unterhalb von Saxon TinyTree / JDK DOM – sowie deutliche Senkung der 168 MiB/op in `LargeDocumentOffHeapBenchmark.ingestHeapOnly`) durch Beseitigung von Per-Element-Allokationen in [`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L260-L505) und Einsparung redundanter Arrays in [`FlatNodeStoreBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L763-L846) / [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L47-L162)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Null Per-Element-Objektallokationen im StAX-Ingest-Loop:**
   - Auf einem regulären Element ohne `trackSourceLocations` und ohne DTD/Entities dürfen im `START_ELEMENT`/`END_ELEMENT`/`CHARACTERS`-Loop von `XmlTreeLoader` **weder `WstxInputLocation`, noch `ElementContext`, noch `prefix + ":" + localName`, noch `textBuffer.toString()`** allokiert werden!
2. **Exakte Beibehaltung aller XML-Semantiken:**
   - `xml:space="preserve|default"`-Vererbung, `WhitespaceFilter` (`xsl:strip-space`/`xsl:preserve-space`), DTD-Element-Only-Whitespace-Stripping, CDATA-Flagging, `entityBaseUris` bei externen Entities und `trackSourceLocations == true` müssen 100 % unverändert funktionieren!
   - `FlatNodeStore.getNsDeclStart(elemId)` / `getNsDeclCount(elemId)` / `iterateNamespaces(...)` müssen auch bei `nsTotalCount == 0` (ohne allokierte `nsDeclStart`/`nsDeclCount`-Arrays) exakt dieselben Rückgabewerte (`-1` bzw. `0`, `xml`-Namespace) liefern.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `NodeStoreMemoryBenchmarkTest`, `NamespaceHeapOverheadTest`, `OffHeapTransformTest`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `XmlIngestionBenchmark`, `TransformationBenchmark` (End-to-End) und `LargeDocumentOffHeapBenchmark.ingestHeapOnly`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC (`FlatNodeStoreBuilder.java` steht bei 847 LOC — auf keinen Fall wachsen lassen, ggf. Hilfslogik straffen!); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-INGEST`)

1. **Messbefunde aus `XmlIngestionBenchmark` & `LargeDocumentOffHeapBenchmark` (`-prof gc`):**
   - `XmlIngestionBenchmark` (500 Books, ~45 KiB XML):
     - `dagnyFlatNodeStore`: **1,70 ms** / **578 KiB/op**
     - `saxonTinyTree`: **2,17 ms** / **289 KiB/op** (**2,0× weniger Allokation!**)
     - `jdkStandardDom`: **1,74 ms** / **256 KiB/op** (**2,25× weniger Allokation!**)
   - `LargeDocumentOffHeapBenchmark.ingestHeapOnly` (> 12 MB XML): **251 ms** / **168,2 MiB/op** (14× der XML-Größe an transientem Heap-Churn!).
   - `TransformationBenchmark.dagnyDirectEndToEndTransform` (1000 Books): **2,67 MiB/op** vs. `saxonTransformerTransform` **1,32 MiB/op** vs. `jdkTransformerTransform` **0,32 MiB/op**.
2. **Root Causes im Code:**
   - **[`XmlTreeLoader.java#L283`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L283):** `Location loc = reader.getLocation();` wird auf **jedem einzelnen `START_ELEMENT`** aufgerufen, selbst wenn `trackSourceLocations == false` und keine externen Entities erlaubt sind! Woodstox erzeugt dabei jedes Mal ein neues `WstxInputLocation`-Objekt.
   - **[`XmlTreeLoader.java#L310-L313`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L310-L313):** Berechnet `rawQName = prefix + ":" + localName` auch wenn `dtdMetadata == null`, und allokiert pro Element `new ElementContext(preserve, strip)` auf ein `ArrayDeque`!
   - **[`XmlTreeLoader.java#L500`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L500):** `builder.addText(textBuffer.toString(), ...)` allokiert für **jeden einzelnen Textknoten** einen Wegwerf-`String`, obwohl `FlatNodeStoreBuilder` / `MemorySegmentNodeStoreBuilder` ohnehin direkt `CharSequence` (oder `char[]`-Slice) in ihren Textpuffer kopieren können!
   - **[`FlatNodeStoreBuilder.java#L771-L789`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L771-L789):**
     - Startet bei `INITIAL_CAPACITY = 256` (bei 4.000 Knoten 5× Verdopplung aller 7 parallelen Arrays) und kopiert in `build()` nochmals **alle 8 Arrays** per `Arrays.copyOf(..., nodeCount)`.
     - Allokiert sogar bei `nsTotalCount == 0` zwei volle `int[nodeCount]`-Arrays (`finalNsDeclStart` mit `Arrays.fill(-1)` und `finalNsDeclCount`) — **8 Byte/Knoten unnötiger Speicher & Churn**!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 84.1: Eliminierung der Per-Element- & Per-Text-Allokationen in `XmlTreeLoader` (`PERF-INGEST`)
1. **[`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L260-L515):**
   - **Primitiver Element-Context-Stack:** Ersetze `ArrayDeque<ElementContext>` + `new ElementContext(preserve, strip)` durch ein kleines primitives `byte[] contextStack = new byte[64]` mit `int depth = 0` (Bit 0 = `preserveSpace`, Bit 1 = `stripChildren`; bei `depth == contextStack.length` verdoppeln) — **0 Objektallokationen pro Element**!
   - **Lazy `reader.getLocation()`:** Rufe `reader.getLocation()` in `START_ELEMENT` und `PROCESSING_INSTRUCTION` nur dann auf, wenn `trackSourceLocations == true` **oder** `dtdMetadata != null` / `securityPolicy.allowsAnyExternalDtd()` (nur externe Entities können eine abweichende `elemSysId` haben — prüfe sorgfältig alle W3C-Entity-Base-URI-Tests!).
   - **Lazy `rawQName`:** Berechne `prefix + ":" + localName` nur, wenn `!preserve && dtdMetadata != null`.
   - **Zero-String `flushText`:** Übergebe `textBuffer` direkt als `CharSequence` (`builder.addText(textBuffer, textLine, textCol, isCdata)`) bzw. ergänze eine `addText(CharSequence, int, int, boolean)`-Überladung auf `NodeStoreBuilder` (`FlatNodeStoreBuilder`, `MemorySegmentNodeStoreBuilder`, `AdaptiveNodeStoreBuilder`), damit `textBuffer.toString()` komplett entfällt!
   - **Schneller Single-Chunk-Text-Pfad:** Prüfe, ob bei `CHARACTERS` (wenn `textBuffer` leer ist und kein CDATA/Strip aktiv) direkt über `char[]` geflusht werden kann, oder ob `StringBuilder` ohne `.toString()` bereits die komplette Text-Allokation eliminiert.
2. **Tests & Commit:**
   - Verifiziere alle Whitespace-, CDATA-, Source-Location-, DTD- und External-Entity-Base-URI-Tests.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): eliminate per-element and per-text allocations in XmlTreeLoader`

### Schritt 84.2: Sparse Namespace-Arrays & Reduzierte Array-Kopien in `FlatNodeStoreBuilder` / `FlatNodeStore` (`PERF-INGEST`)
1. **Optionale `nsDeclStart`/`nsDeclCount`-Arrays bei `nsTotalCount == 0` in [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L47-L162) & [`FlatNodeStoreBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L781-L845):**
   - Wenn `nsTotalCount == 0`: Übergib `null` (oder ein geteiltes `EMPTY_INT_ARRAY = new int[0]`) für `finalNsDeclStart` und `finalNsDeclCount` statt `new int[nodeCount]` × 2!
   - In `FlatNodeStore`: Wenn `nsPrefixCodes.length == 0` (bzw. `nsDeclStart.length == 0`), liefern `nsDeclStart(elemId)` direkt `-1` und `nsDeclCount(elemId)` direkt `0` ohne Array-Zugriff (prüfe `getNsDeclStart()`/`getNsDeclCount()`-Aufrufer per `grep`!).
   - Aktualisiere ggf. `NodeStoreMemoryBenchmark.calculateTopologyMemoryBytes` / `NodeStoreMemoryBenchmarkTest`, falls diese feste Bytes-pro-Knoten erwarten.
2. **Vermeidung unnötiger `Arrays.copyOf`-Trim-Kopien in [`FlatNodeStoreBuilder.build()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L771-L780):**
   - Da der Builder nach `build()` nicht weiterverwendet wird (oder ein `built`-Flag / Übernahme-Semantik gesetzt wird): Wenn `nodeCount == capacity` oder die Auslastung bereits hoch ist (z. B. `nodeCount >= (capacity * 3) / 4`), übernimm die internen Arrays direkt ohne `Arrays.copyOf` (und setze die Builder-Felder auf `null` / `built = true`, damit nach `build()` keine Mutation mehr möglich ist!). Analog für `textBuffer` bei `textLength >= (textBuffer.length * 3) / 4`.
   - Prüfe `FlatNodeStore`-Methoden, die `.length` statt `nodeCount` verwenden (alle müssen `this.nodeCount` bzw. `this.textLength` nutzen — sauber per `grep` verifizieren!).
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*(XmlIngestionBenchmark|LargeDocumentOffHeapBenchmark\.ingestHeapOnly|TransformationBenchmark\.dagnyDirectEndToEndTransform)"`
   - Commit: `perf(runtime): omit empty namespace arrays and redundant build trim copies in FlatNodeStoreBuilder`

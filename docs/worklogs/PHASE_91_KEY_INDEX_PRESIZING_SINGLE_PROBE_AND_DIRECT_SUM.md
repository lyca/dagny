# Session Context: Phase 91 – `XdmKeyIndex`-Presizing, Single-Probe-Insert & Direct-Buffer-`sum` (`PERF-KEY2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 91** der Dagný-Architektur-Roadmap: **Schließen der letzten kleinen Laufzeitlücke (~12 %) in `PatternAndKeyDispatchBenchmark.dagnyKeyLookup` (`3,42 ms` / `1,29 MiB` vs. Saxon-HE `3,02 ms` / `3,35 MiB`) durch Presizing und Single-Probe-Insert in [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L47) / [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java) / [`IntObjectHashMap.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IntObjectHashMap.java#L75) sowie direkten `FlatNodeStore`-Pufferzugriff ohne `CharSequenceSlice`-Allokation in [`MathFunctions.sum`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java) / [`NumericAsciiScanner.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NumericAsciiScanner.java)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % XSLT-3.0-Key- & F&O-3.1-`fn:sum`-Konformität:**
   - Alle Semantiken von `XdmKeyIndex` (Single-Hit-Speicherung, `IntBucket`-Promotion ab ≥ 2 Treffern, `nanEqualsNan=false`, `floatBuckets`-Dual-Indexing bei `xs:float` vs. `xs:decimal`/`xs:integer`, Collations, Composite Keys) bleiben 100 % unverändert korrekt.
   - `MathFunctions.sum` / `avg` bleiben bit-identisch zu IEEE-754 und werfen bei `COMMENT`/`PROCESSING_INSTRUCTION`/`NAMESPACE` weiterhin `FORG0006` sowie bei ungültigen Zahlen `FORG0001`.
2. **Keine `ThreadLocal`s / keine `synchronized`-Blöcke** (`ArchitectureMetricsTest`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, W3C `key`, QT3 `fn-sum` & `fn-avg`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `PatternAndKeyDispatchBenchmark.dagnyKeyLookup`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-KEY2`)

1. **Messbefunde nach Phase 88 (`PatternAndKeyDispatchBenchmark.dagnyKeyLookup`, `-prof gc`):**
   - Dagný: **3,42 ms** (Median **3,33 ms**) / **1.291 KiB/op** (von ursprünglich `10,92 ms / 10.217 KiB` bereits um −69 % Zeit und −87 % Allokation verbessert!).
   - Saxon-HE 12.5: **3,02 ms** / **3.347 KiB/op** — Dagný allokiert bereits **2,6× weniger** als Saxon, liegt aber noch ~310–400 µs (Faktor `0,88×`) hinter Saxon.
2. **Mit JMH `-prof stack:lines=6` nachgewiesene verbleibende Hotspots:**
   ```text
   10.9%  16.4% NumericAsciiScanner.parseSumDoubleChars <- MathFunctions.sumNodeSequence
    5.5%   8.2% XdmKeyIndex.itemHash <- XdmKeyIndex.addIntSingle <- DocumentKeyIndex.indexSingleAtomic
    0.9%   1.4% IntObjectHashMap.get <- XdmKeyIndex.findSingleHit <- XdmKeyIndex.addIntSingle
    0.9%   1.4% IntObjectHashMap.rehash <- IntObjectHashMap.putIfAbsent <- XdmKeyIndex.putBucket
    0.9%   1.4% XdmKeyEquality.itemsEqual <- XdmKeyIndex.lookupSingle <- XdmKeyIndex.findSingleHit
    0.9%   1.4% IntObjectHashMap.putIfAbsent <- XdmKeyIndex.putBucket <- XdmKeyIndex.addIntSingle
   ```
   - **[`DocumentKeyIndex.java#L47`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L47):** Legt `new XdmKeyIndex<>(collation, false, false)` mit Default-Startkapazität **16** an! Beim Indizieren von 5.000 eindeutigen SKUs (`by-sku`) führt `IntObjectHashMap` **9 vollständige Rehashes** (`16 → 32 → ... → 8192`) durch!
   - **[`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java):** `addIntSingle` führt für jeden neuen Schlüssel **zwei separate Hash-Probes** in `primaryBuckets` aus (`primaryBuckets.get(hash)` in `findSingleHit` und danach `primaryBuckets.putIfAbsent(hash, entry)` in `putBucket`), und `itemHash` durchläuft generisches `XdmKeyHashing` statt eines direkten Codepoint-String-Fast-Paths (`StringValue`/`UntypedAtomicValue` → direkt `stringValue().hashCode()`).
   - **[`MathFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java) + [`NumericAsciiScanner.java#L32-L37`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NumericAsciiScanner.java#L32-L37):** `fastNodeTextOrNull` ruft `store.getRawValue(fc)` auf, was bei `FlatNodeStore` pro Aufruf ein `CharSequenceSlice` allokiert (25.000 Wrapper pro `dagnyKeyLookup`-Run), obwohl `FlatNodeStore` direkten Zugriff auf `(textBuffer, textOffset[id], textOffset[id + 1] - textOffset[id])` erlaubt!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 91.1: `XdmKeyIndex`-Presizing, Single-Probe-Insert & Codepoint-String-Hash-Fast-Path (`PERF-KEY2`)
1. **Presizing in [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L40-L87) & [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java):**
   - Ergänze einen Konstruktor `XdmKeyIndex(Collation collation, boolean nanEqualsNan, boolean trackInsertionOrder, int expectedEntries)` (mit `new IntObjectHashMap<>(expectedEntries)`).
   - Schätze in `DocumentKeyIndex.build(...)` eine sinnvolle Startkapazität aus der Dokumentgröße (`int subtreeNodes = docEnd - docRoot + 1; int hint = Math.min(4096, Math.max(32, subtreeNodes >>> 3));`) — verhindert 8–9 unnötige Rehashes bei tausenden Keys ohne Überallokation bei kleinen Dokumenten.
2. **Codepoint-Fast-Path & Single-Probe-Insert in [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java) & [`IntObjectHashMap.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IntObjectHashMap.java):**
   - Speichere `private final boolean isCodepointCollation = (collation == null || collation instanceof CodepointCollation);` einmalig im `XdmKeyIndex`-Konstruktor.
   - In `itemHash(Item key, boolean floatMode)`: Wenn `!floatMode && isCodepointCollation` und `key instanceof StringValue sv` (oder `UntypedAtomicValue uav`), berechne den Hash direkt ohne Umweg über `Collation.getCollationKey` / Typ-Kaskade (exakt konsistent zu `XdmKeyHashing` für String/UntypedAtomic!).
   - Vermeide das doppelte Probing (`get(hash)` + `putIfAbsent(hash, ...)`) in `addIntSingle` / `insertSingle`, indem `IntObjectHashMap` eine kombinierte Probe-Methode (oder direkte Slot-Insertion bei freiem Bucket) bereitstellt.
3. **Tests & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="key"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): presize DocumentKeyIndex hash tables and add codepoint fast path and single-probe insert in XdmKeyIndex`

### Schritt 91.2: Zero-Wrapper `FlatNodeStore`-Direktzugriff in `MathFunctions.sum` / `avg` (`PERF-KEY2`)
1. **[`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) & [`MathFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java) / [`NumericAsciiScanner.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NumericAsciiScanner.java):**
   - Biete auf `FlatNodeStore` eine Zero-Alloc-Lese-Hilfsmethode (oder package-/public-Accessor für `textBuffer()`, `rawTextStart(int id)`, `rawTextLength(int id)`) an, sodass `MathFunctions.sumNodeSequence` (und `avg`) bei `store instanceof FlatNodeStore flat` direkt `NumericAsciiScanner.parseSumDoubleChars(flat.rawTextBuffer(), start, len)` aufruft — **0 `CharSequenceSlice`-Allokationen** für alle 25.000 summierten Knoten!
   - Optional: Prüfe, ob eine schnelle `parseSumDoubleChars`-Schleife für rein positive 1–4-stellige Ganzzahlen (typischer XML-Payload wie `<product>42</product>`) noch weniger Branches benötigt.
2. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-sum"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-avg"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*PatternAndKeyDispatchBenchmark\.(dagny|saxon)KeyLookup"` (Ziel: Dagný < `3,0 ms` — schneller als Saxon-HE!).
   - Commit: `perf(runtime): read FlatNodeStore text buffer directly in MathFunctions.sum and avg without CharSequenceSlice wrappers`

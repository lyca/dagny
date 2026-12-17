# Session Context: Phase 86 – Bytecode-Transform-Allokationsabbau, Complex-Pattern-Dispatch & Off-Heap-Read-Optimierung (`PERF-TRANSFORM`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 86** der Dagný-Architektur-Roadmap: **Gezielte Profilierung und Optimierung der allgemeinen Transformations-Hot-Paths (Bytecode-Template-Dispatch, AVT-/`xsl:value-of`-Auswertung, komplexe Pattern-Matches mit `xsl:next-match` sowie Off-Heap-Text-/Attribut-Reads auf [`MemorySegmentNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) / [`OffHeapCharSequenceSlice`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/OffHeapCharSequenceSlice.java)), um die verbliebene Lücke zu Saxon-HE in `LargeDocumentOffHeapBenchmark`, `PatternAndKeyDispatchBenchmark.dagnyComplexPatternDispatch` und `TransformationBenchmark` zu schließen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Messgetrieben (JMH `-prof gc` + Stack/JFR-Profilierung vor Code-Änderung):**
   - Vor größeren Umbauten müssen die genauen Allokations- und CPU-Hotspots in `TransformationBenchmark.dagnyInMemoryBytecodeTransform`, `LargeDocumentOffHeapBenchmark.transformHeapOnly` / `transformOffHeap` und `PatternAndKeyDispatchBenchmark.dagnyComplexPatternDispatch` konkret gemessen werden (z. B. via JMH `-prof jfr` / `-prof stack` / `-prof gc`), damit gezielt die echten Top-Allokatoren beseitigt werden!
2. **Kein Verlust an XSLT-3.0-Konformität & Zero-`ThreadLocal`/Zero-`synchronized`:**
   - `ArchitectureMetricsTest` (0 `ThreadLocal`, 0 `synchronized`), `strictBytecodeOnly`, `ScopedValue`-Isolation und alle W3C-/QT3-Tests bleiben uneingeschränkt grün.
   - Off-Heap-Optimierungen in `OffHeapCharSequenceSlice` / `MemorySegmentNodeStore` müssen strikt innerhalb der FFM-Bounds- und `Arena`-Lifecycle-Garantien bleiben (`OffHeapTransformTest`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `OffHeapTransformTest`, `NodeStoreMemoryBenchmarkTest`, Checkstyle (`maxWarnings = 0`) sowie JMH-Vorher/Nachher-Vergleich.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-TRANSFORM`)

1. **Messbefunde aus dem JMH-Gesamtlauf (`-prof gc`):**
   - **`LargeDocumentOffHeapBenchmark` (> 12 MB XML, 60k Records, CountingWriter):**
     - `transformHeapOnly`: **138 ms** / **114,4 MiB/op**
     - `transformOffHeap`: **191 ms** / **126,4 MiB/op**
     - `transformSaxonInMemory`: **89 ms** / **75,1 MiB/op** (**Dagný Heap 1,55×, Off-Heap 2,15× langsamer; 1,5–1,7× mehr Allokation!**)
   - **`TransformationBenchmark` (1.000 Books, In-Memory):**
     - `dagnyInMemoryBytecodeTransform`: **2,88 ms** / **1,59 MiB/op** (~1,6 KiB/Buch!)
     - `saxonInMemoryTransform`: **2,64 ms** / **0,99 MiB/op** (~1,0 KiB/Buch)
   - **`PatternAndKeyDispatchBenchmark.dagnyComplexPatternDispatch` (800 Books, Prädikate, 3 Modi, `xsl:next-match`):**
     - Dagný: **9,22 ms** (med 7,24 ms) / **4,49 MiB/op**
     - Saxon-HE 12.5: **5,24 ms** (med 4,54 ms) / **2,78 MiB/op** (**~1,6–1,75× langsamer, 1,6× mehr Allokation**).
   - **`NodeStoreMemoryBenchmark` (500k Knoten, reine NodeStore-Reads):**
     - Text-Extraktion: `FlatNodeStore` **2,54 ms** vs. `MemorySegmentNodeStore` **4,52 ms** (**1,8× langsamer off-heap**).
     - Attribut-Lookup: `FlatNodeStore` **5,65 ms** vs. `MemorySegmentNodeStore` **12,60 ms** (**2,2× langsamer off-heap**).
2. **Konkrete Ansatzpunkte im Code:**
   - **Per-Template / Per-Expression Allokation (`TransformationBenchmark` & `LargeDocumentOffHeapBenchmark`):**
     - Bei 1.000 einfachen `<book>`-Templates (AVT `{@id}` + `<xsl:value-of select="title"/>` + `<xsl:value-of select="author"/>`) allokiert Dagný **1,59 MiB** (~1.600 Bytes pro `<book>`!). Zu prüfen: `NodeSequence`-Allokation für einfache 1-Step-Kind-/Attribut-Ausdrücke (`title`, `author`, `@id`, `metrics/@score`) in `xsl:value-of` und AVTs, `StringValue`-Boxing, `Controller.pushTemplateContext`/`popTemplateContext` und Fokus-Objekte.
   - **Komplexes Pattern-Dispatch (`PatternAndKeyDispatchBenchmark`):**
     - Prüfe, ob `book[@lang='de' and price > 20]`, `book[1]`, `book[last()]` und `xsl:next-match` in `BytecodeCompiler` / `PatternBytecodeCompiler` für jedes getestete Buch unnötige `NodeSequence`-/`DoubleValue`-/`StringValue`-Objekte oder `prevSibling`-Scans für `[1]`/`[last()]` erzeugen (z. B. `book[1]` kann direkt über `store.getPrevSibling(node)` mit gleichem Namen in $O(1)$ geprüft werden, `book[last()]` analog über `getNextSibling(node)`!).
   - **Off-Heap-Reads in [`OffHeapCharSequenceSlice.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/OffHeapCharSequenceSlice.java#L42-L91) & [`MemorySegmentNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java):**
     - `OffHeapCharSequenceSlice.writeTo(Appendable)` (`#L67-L73`) allokiert für `charLength > 64` bei jedem Aufruf `new char[Math.min(charLength, 1024)]`, und für `<= 64` ruft es zeichenweise `out.append(char)` (virtueller Call pro Zeichen!).
     - `MemorySegmentNodeStore.getRawValue(id)` erzeugt pro Zugriff ein neues `OffHeapCharSequenceSlice` mit wiederholtem Bounds-Check (`byteOffset + byteLen > segment.byteSize()`) und ruft für Zeichen `segment.get(ValueLayout.JAVA_CHAR, ...)` statt gebündeltem Bulk-Copy/Direkt-Serialisierung in `XmlSerializer` (`writeEscapedOffHeap(...)` / `XmlSerializer`-Scratch-`char[]`!).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 86.1: Profilierung & Allokationsabbau in Bytecode-AVTs, `xsl:value-of` & Complex Pattern Dispatch (`PERF-TRANSFORM`)
1. **Profilierung der Hot-Paths:**
   - Starte einen kurzen JMH-Lauf mit `-prof jfr` (oder `-prof stack`) auf `TransformationBenchmark.dagnyInMemoryBytecodeTransform`, `LargeDocumentOffHeapBenchmark.transformHeapOnly` und `PatternAndKeyDispatchBenchmark.dagnyComplexPatternDispatch` und identifiziere die Top-3-Allokations- und CPU-Quellen.
2. **Gezielte Bytecode-/Runtime-Fast-Paths:**
   - **Zero-Sequence-Fast-Path für `xsl:value-of` & AVTs:** Wenn ein Ausdruck ein einfacher Attributzugriff (`@attr`) oder ein einzelner direkter Kind-Element-Text (`title`, `author`, `metrics/@score`) ist, direkt über `NodeStore` in den `XmlSerializer` / `StringBuilder` schreiben ohne Zwischen-`NodeSequence`, ohne `StringValue` und ohne `CharSequence.toString()`!
   - **Schnelle Positions- und Attribut-Prädikate im Pattern-Bytecode:**
     - `elem[1]` → $O(1)$-Prüfung, ob kein vorhergehendes Geschwisterelement gleichen Namens existiert (statt Aufbau der gesamten Kind-Sequenz des Elternknotens!).
     - `elem[last()]` → $O(1)$-Prüfung, ob kein nachfolgendes Geschwisterelement gleichen Namens existiert!
     - `elem[@attr = 'literal']` → direkter `CharSequence`-Vergleich gegen `store.getRawValue(attr)` ohne `String`-Materialisierung und ohne `NodeSequence`.
   - **Schlankes `xsl:next-match`:** Prüfe, ob `xsl:next-match`-Ketten unnötige Frame-/Parameter-Kopien pro Aufruf anlegen.
3. **Tests & Commit:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*(TransformationBenchmark\.dagnyInMemory|PatternAndKeyDispatchBenchmark\.dagnyComplexPatternDispatch|LargeDocumentOffHeapBenchmark\.transformHeapOnly)"`
   - Commit: `perf(compiler,runtime): add zero-sequence fast paths for simple value-of/AVT steps and positional match patterns`

### Schritt 86.2: Optimierung von `MemorySegmentNodeStore` & `OffHeapCharSequenceSlice`-Reads (`PERF-TRANSFORM`)
1. **[`OffHeapCharSequenceSlice.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/OffHeapCharSequenceSlice.java) & `XmlSerializer`:**
   - Ergänze eine direkte `copyChars(int srcOffset, char[] dst, int dstOffset, int len)`-Methode (`MemorySegment.copy(segment, ValueLayout.JAVA_CHAR_UNALIGNED, ...)` — bzw. ausgerichtetes `JAVA_CHAR`) auf `OffHeapCharSequenceSlice` (und `NodeStore.copyRawValue(int nodeId, ...)`), sodass `XmlSerializer` Off-Heap-Texte und -Attribute **ohne `new char[1024]`-Allokation** direkt über seinen internen Scratch-Puffer escapen und ausschreiben kann!
   - Beseitige doppelte Bounds-Checks in internen Aufrufen von `MemorySegmentNodeStore.getRawValue(id)` (vertrauenswürdiger package-private Konstruktor für bereits validierte Offsets aus `textOffset`-Segment).
   - Prüfe `MemorySegmentNodeStore.getFirstAttribute` / `getNextAttribute` / `getLocalNameCode` (`NodeStoreMemoryBenchmark.memorySegmentAttributeLookup` 12,6 ms vs. 5,65 ms): Stelle sicher, dass der Attribut-Scan keine unnötigen Polymorphie- oder Segment-Bounds-Re-Checks enthält und `ValueLayout.JAVA_INT` direkt über `segment.getAtIndex(ValueLayout.JAVA_INT, id)` liest.
2. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*(LargeDocumentOffHeapBenchmark\.transform|NodeStoreMemoryBenchmark\.(flat|memorySegment)(TextExtraction|AttributeLookup))"`
   - Commit: `perf(runtime): optimize off-heap MemorySegmentNodeStore attribute reads and zero-alloc bulk text serialization`

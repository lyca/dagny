# Session Context: Phase 85 – Allokationsarmer Streaming-Cursor & Primitive Grouping-Buckets (`PERF-STREAM-GROUP`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 85** der Dagný-Architektur-Roadmap: **Drastische Senkung des kurzlebigen Garbage-Aufkommens in der XSLT-3.0-Streaming-Pipeline ([`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java#L327-L460), [`StreamedNodeItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamedNodeItem.java#L48-L140), [`StreamingTemplateDispatcher.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingTemplateDispatcher.java#L134-L189)) sowie Umstellung von [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L50-L280) von geboxten `List<Integer>` auf primitive `int[]`-Buckets und schlanke Single-Item-Atomisierung**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **O(1) Live-Heap UND niedrige Allokationsrate (`B/op`) beim Streaming:**
   - `StreamingLargeFileMemoryIntegrationTest` (`-Xmx64m` über > 100 MB XML) muss weiterhin mit O(1) Live-Heap bestehen.
   - Auf nicht-gematchten oder einfachen Streaming-Elementen (z. B. `<name>`, `<note>`, `<price>` im `StreamingThroughputBenchmark`) dürfen keine unnötigen `ArrayList<AttributeData>`, `StringBuilder`-Textpuffer oder `Collections.unmodifiableList(...)`-Attributlisten allokiert werden!
   - Alle Streaming-Semantiken (`xsl:accumulator` pre-/post-descent, `ancestor::*`-Zugriffe, `copy-of(.)`, `snapshot(.)`, `xsl:for-each`, `xsl:iterate`, `xsl:apply-templates`) müssen 100 % unverändert korrekt bleiben.
2. **Zero-Boxing in `xsl:for-each-group`:**
   - `GroupRecord` darf keine geboxten `List<Integer>` pro Gruppe mehr verwalten; stattdessen primitive `int[]`-Buckets (wie `IntBucket` aus `runtime.key`), sodass `current-group()` direkt eine kanonische `NodeSequence` ohne `List<Integer> -> int[]`-Unboxing erzeugen kann!
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `StreamingLargeFileMemoryIntegrationTest`, W3C `stream` / `accumulator` / `for-each-group` / `iterate`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `StreamingThroughputBenchmark` und `Xslt30FeatureBenchmark.dagnyGroupingAndIterate`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-STREAM-GROUP`)

1. **Messbefunde aus `StreamingThroughputBenchmark` (100k `<item>` = 400k Elemente, ~15 MB, `-prof gc`):**
   - `dagnyStreamingMode`: **497 ms** (med 442 ms) — schneller als `saxonInMemoryMode` (`618 ms`), **aber `278,2 MiB/op` Allokationsrate** (~2,8 KiB kurzlebiger Garbage pro `<item>`!) gegenüber `158,9 MiB/op` bei Saxon In-Memory und `171,1 MiB/op` bei `dagnyInMemoryMode`!
   - Root Causes in [`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java) & [`StreamedNodeItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamedNodeItem.java#L48-L140):
     - `recordCurrentElement()` baut auf jedem der 400.000 `START_ELEMENT`-Events ein `AncestorElement` inkl. `ArrayList<AttributeData>` + `StringBuilder` auf (auch wenn das Element 0 Attribute hat oder niemand post-descent-Text anfordert!).
     - `StreamedNodeItem.forCurrentEvent` / `forEndElement` allokiert bei jedem Element/Event ein neues `StreamedNodeItem` + `new ArrayList<>(count)` + pro Attribut ein `StreamedNodeItem` + `Collections.unmodifiableList(list)`, selbst wenn die Regel (wie `<xsl:accumulator-rule match="item" select="$value + 1"/>`) weder Attribute noch Kindtext liest!
     - `StreamingTemplateDispatcher.runStreamingForEach` (`#L145-L165`) registriert für jedes der 100.000 `<item>` einen synthetischen Knoten im `TransientNodeRegistry` (`registerSyntheticItem` / `removeSyntheticItem`) und pusht/popt `TransformRuntime.pushIteration(...)`.
2. **Messbefunde aus `Xslt30FeatureBenchmark.dagnyGroupingAndIterate` (2.000 Items / 250 Gruppen + `xsl:iterate`, `-prof gc`):**
   - Dagný: **6,82 ms** (med 6,22 ms) / **2,96 MiB/op**
   - Saxon-HE 12.5: **2,86 ms** (med 2,61 ms) / **1,27 MiB/op** (**2,4× langsamer, 2,3× mehr Allokation**).
   - Root Causes in [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L50-L260) & `GroupingKeyIndex`:
     - `public record GroupRecord(Sequence keySeq, List<Integer> nodes)` boxt jeden einzelnen der 2.000 Knoten zu `Integer` in eine `ArrayList<Integer>` und konvertiert die Liste bei jedem `current-group()` wieder zurück in ein `int[]`!
     - In `doPrepareForEachGroup` (`#L238-L255`) wird pro Item `controller.evalSequenceWithFocus(...)` → `XdmCoercion.atomize(keySeq)` → `keySeq.iterate()` (zusätzliches `SequenceIterator`-Objekt pro Item) aufgerufen; prüfe zudem, ob `xsl:iterate` im selben Benchmark in `IterateRuntime` pro Iteration unnötige Frame-/Parameter-Maps allokiert!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 85.1: Allokationsreduktion in `StaxStreamCursor` & Lazy-Attribute in `StreamedNodeItem` (`PERF-STREAM-GROUP`)
1. **[`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java):**
   - **Zero-Attr & Lazy-Text in `AncestorElement`:**
     - Wenn `reader.getAttributeCount() == 0`, verwende `List.of()` statt `new ArrayList<>()`.
     - Allokiere den Text-`StringBuilder` in `AncestorElement` nur lazy, wenn tatsächlich post-descent-Hooks / Textakkumulation benötigt werden (Flag `trackAncestorText`, gesetzt wenn `postDescentHooks` nicht leer ist bzw. ein Akkumulator `phase="end"` existiert!).
     - Prüfe, ob `AncestorElement`-Instanzen bei Bedarf auf einem wiederverwendbaren Tiefen-Stack (flaches Array nach `depth`) resettet statt bei jedem der 400.000 Elemente neu allokiert werden können (Achtung: niemals mutieren, solange eine Referenz nach außen in `StreamedNodeItem` entweicht!).
2. **[`StreamedNodeItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamedNodeItem.java#L48-L140):**
   - Vermeide `Collections.unmodifiableList(list)` + eager `StreamedNodeItem`-Attribut-Allokation in `forCurrentEvent` / `forEndElement`:
     - Speichere die Attribute bei `START_ELEMENT` nur noch als kompaktes Array oder lese sie lazy aus dem zugehörigen `AncestorElement` erst dann, wenn `attributes()` / `getAttribute(...)` tatsächlich aufgerufen wird!
     - Für `forEndElement`: Übergib die bereits auf dem `AncestorElement` liegenden `AttributeData` lazy (0 Attribut-Allokationen, wenn ein post-descent-Akkumulator keine Attribute liest!).
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:test --tests "*StreamingLargeFileMemoryIntegrationTest*"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="stream"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 3 -w 500ms -i 4 -r 500ms .*StreamingThroughputBenchmark\.dagnyStreamingMode"` (Ziel: deutliche Senkung der `278 MiB/op` Allokationsrate!).
   - Commit: `perf(runtime): make StreamedNodeItem attributes and AncestorElement text accumulation lazy in streaming cursor`

### Schritt 85.2: Primitive `IntBucket`-Gruppen in `GroupingRuntime` & `IterateRuntime`-Audit (`PERF-STREAM-GROUP`)
1. **[`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java) & [`GroupExecutionState.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupExecutionState.java):**
   - Ersetze `List<Integer> nodes` in `GroupRecord` durch ein primitives, wachsendes `int[]`-Bucket (wiederverwendbares `IntBucket` oder kleines package-private `IntNodeList` mit `add(int)`, `size()`, `rawIds()`, `get(int)`).
   - `current-group()` konstruiert direkt `NodeSequence.ofCanonical(store, bucket.rawIds(), bucket.size())` (bzw. `NodeSequence.of(...)` bei nicht-kanonischen/synthetischen Knoten) — **0 `Integer`-Boxing, 0 `List -> int[]`-Kopie**!
   - Fast-Path in `doPrepareForEachGroup` (`#L247-L255`): Bei `keySeq.size() == 1` direkt `keySeq.head()` statt `keySeq.iterate()` verwenden; bei `group-by` auf einem einfachen Single-Item-Atom (`AtomicItem`) direkt ohne `XdmCoercion.atomize`-Wrapper-Allokation!
2. **Audit von `IterateRuntime` (zweiter Teil von `dagnyGroupingAndIterate`):**
   - Inspiziere `IterateRuntime.java` und die zugehörige Bytecode-Ausführung von `xsl:iterate` / `xsl:next-iteration` auf unnötige per-Iteration-`HashMap`-/`Sequence`-Allokationen (z. B. `advanceIterateParams`, Frame-Push/Pop bei primitiven `xs:integer`-Parametern) und eliminiere offensichtliche Allokations-Hotspots (z. B. direkte Slot-Updates statt Map-Rekonstruktion pro Iteration).
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="for-each-group"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="iterate"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*Xslt30FeatureBenchmark\.(dagny|saxon)GroupingAndIterate"`
   - Commit: `perf(runtime): use primitive int buckets in GroupingRuntime and reduce xsl:iterate per-step allocations`

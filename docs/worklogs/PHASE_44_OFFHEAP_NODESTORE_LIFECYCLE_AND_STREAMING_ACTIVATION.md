# Session Context: Phase 44 – `MemorySegmentNodeStore`-Aktivierung für Streams & deterministischer Arena-Lifecycle (`HIGH-P4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 44** der Dagny-Architektur-Roadmap: **Produktivmachung des Off-Heap-[`MemorySegmentNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) für `InputStream`/`Reader`-Quellen (dem Hauptanwendungsfall in Server-Umgebungen) sowie Ablösung unkontrollierter `Arena.ofAuto()`-Allokationen durch deterministisches `AutoCloseable`-Lifecycle-Management zur Vermeidung von Native-Memory-OOMs**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Deterministische Native-Memory-Freigabe:** Off-Heap-`MemorySegment`-Speicher darf unter hohem Durchsatz nicht allein auf den Heap-GC (`Arena.ofAuto()`) angewiesen sein; temporäre Scratch-Arenen müssen sofort nach `build()` freigegeben werden, und Dokument-Arenen müssen deterministisch mit dem Transformationsende (oder per `AutoCloseable`) schließbar sein.
2. **Kein Overhead für kleine Dokumente:** Kleine XML-Dokumente (`< threshold`, Standard 10 MB) bleiben im kompakten Heap-[`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) ohne zusätzliche Off-Heap-Allokation.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-P4`)

1. **`MemorySegmentNodeStore` wird bei `InputStream`/`Reader` faktisch nie aktiviert ([`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L43,L189-L210)):**
   - `loadNodeStore(Reader, ...)` (`#L193`) und `loadNodeStore(InputStream, ...)` (`#L200`) rufen hart `selectBuilder(0L)` auf.
   - Bei `DEFAULT_OFFHEAP_THRESHOLD_BYTES = 10 MB` (`#L43`) greift der Off-Heap-Store daher ausschließlich bei `Path`-Quellen (`Files.size(path)` in `#L208`), niemals bei `StreamSource(InputStream)` / `StreamSource(Reader)` (HTTP-Streams, Kafka-Payloads, `fn:doc()` über `URL`/`URIResolver`).
2. **Native-Memory-OOM-Risiko durch `Arena.ofAuto()` ([`MemorySegmentNodeStoreBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStoreBuilder.java#L34,L458)):**
   - Sowohl `scratchArena = Arena.ofAuto()` (`#L34`) während des Parsens als auch das finale `packed = Arena.ofAuto().allocate(...)` (`#L458`) werden ausschließlich durch den GC freigegeben.
   - Da auf dem Java-Heap nur ein winziges `MemorySegmentNodeStore`-Wrapper-Objekt liegt, erkennt der Heap-GC den Native-Memory-Druck (z. B. 200 × 50 MB = 10 GB Off-Heap) zu spät → Linux OOM-Killer terminiert die JVM. Zudem bleibt die Scratch-Arena selbst nach `build()` unnötig bis zum nächsten GC im nativen Speicher liegen.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 44.1: Deterministisches `Arena`-Lifecycle-Management (`AutoCloseable` & sofortiges Scratch-Release)
1. **Sofortiges Schließen der Scratch-Arena in [`MemorySegmentNodeStoreBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStoreBuilder.java#L34,L458):**
   - Verwende für die interne Bau-Phase eine `Arena.ofConfined()` (`scratchArena`), die am Ende von `build()` (und im Fehlerfall per `try/finally` bzw. `AutoCloseable.close()`) **deterministisch und sofort** geschlossen wird, sobald die Daten in das finale `packed`-Segment kopiert wurden.
2. **Deterministische Eigentümerschaft für [`MemorySegmentNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java):**
   - Implementiere `AutoCloseable` auf `MemorySegmentNodeStore` (mit optionaler expliziter `Arena.ofShared()`, wenn der Store von einem `Controller` besessen wird, bzw. sauberem Fallback auf `Arena.ofAuto()` für vom Aufrufer langlebig gehaltene Standalone-Stores via `XmlTreeLoader` außerhalb eines `Controller`).
   - Registriere alle während einer Transformation über `Controller` / `DocumentRuntime` / `DagnyTransformer` geladenen Off-Heap-Stores am `Controller` (bzw. einem leichten `TransformResourceTracker`) und schließe sie deterministisch im `finally`-Block von `DagnyTransformer.transformInternal()` (mit Schutz für Stores, die als `NodeItem` in einem Raw-Result an den Aufrufer zurückgegeben werden!).
3. **Lifecycle- & Concurrency-Tests:**
   - Schreibe einen Test, der wiederholt große Off-Heap-Stores erstellt, liest und über `close()` freigibt (inkl. Verifikation, dass `scratchArena` unmittelbar nach `build()` geschlossen ist und parallele Lesezugriffe über Virtual Threads auf einer `Arena.ofShared()` sicher funktionieren).
4. **Commit:** `fix(nodestore): close MemorySegmentNodeStoreBuilder scratch arena deterministically and add AutoCloseable lifecycle`

### Schritt 44.2: Automatische Off-Heap-Aktivierung für `InputStream`- und `Reader`-Quellen
1. **Adaptiver Schwellwert-Wechsel (Spill-Over) oder Counting-Input in [`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L189-L215):**
   - Ermögliche es, dass auch `InputStream`- und `Reader`-Quellen ohne bekannte Vorab-Größe automatisch auf `MemorySegmentNodeStore` umschalten, sobald der konfigurierte `offHeapThresholdBytes` (oder ein entsprechendes Knoten-/Char-Budget, z. B. `estimatedBytes > offHeapThresholdBytes`) während des StAX-Parsens überschritten wird:
     - Entweder über einen leichten `AdaptiveNodeStoreBuilder`, der als `FlatNodeStoreBuilder` startet und bei Überschreiten des Schwellwerts einmalig seine bisherigen Arrays in einen `MemorySegmentNodeStoreBuilder` überträgt,
     - oder über konfigurierbare `StreamHint`/Byte-Zählung + einmaligen Spill-Over.
   - Stelle sicher, dass bei `offHeapThresholdBytes == 0` sofort off-heap gebaut wird und bei Dokumenten unterhalb des Schwellwerts `FlatNodeStore` ohne Zusatzkosten entsteht.
2. **Tests & Benchmark-Check:**
   - Teste `loadNodeStore(InputStream, ...)` und `loadNodeStore(Reader, ...)` mit niedrigem konfiguriertem Schwellwert (z. B. `4096` Bytes):
     - Kleines Dokument → `FlatNodeStore`
     - Großes Dokument (> Threshold) → `MemorySegmentNodeStore`, inhalts- und XPath-identisch zu `FlatNodeStore`.
   - `./scripts/gradle_compact.py check`
3. **Commit:** `feat(nodestore,loader): activate MemorySegmentNodeStore automatically for large InputStream and Reader sources`

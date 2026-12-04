# Session Context: Phase 38 – `NamePool`-Entkopplung & `FlatNodeStore`-Immutability (`HIGH-A1`, `MEDIUM-A3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 38** der Dagny-Architektur-Roadmap: **Eliminierung des geteilten, mutierbaren [`NamePool`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L18-L62) über alle Transformationen eines [`DagnyTemplates`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L40-L77)-Objekts sowie vollständige Read-Only-Härtung von [`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L21-L60) für echte Multi-Tenant- und Virtual-Thread-Produktivität**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Loom-/Virtual-Thread-Readiness:** Im Hot-Path von `NamePool` und `FlatNodeStore` dürfen keine `synchronized`-Blöcke um `ConcurrentHashMap.computeIfAbsent` oder auf geteilten Dokumentobjekten verbleiben (kein Carrier-Thread-Pinning, keine globale Lock-Contention).
2. **Kein Cross-Transform Memory-Leak:** Dynamische QNames, URIs und Präfixe aus Eingabedokumenten dürfen nach Ende einer Transformation niemals im langlebigen `DagnyTemplates`-Objekt verbleiben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Schritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten (`FlatNodeStore` liegt bereits im Baseline-Ratchet – neue Helper auslagern!).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-A1`, `MEDIUM-A3`)

1. **`HIGH-A1` (Geteilter mutierbarer `NamePool` in `DagnyTemplates`):**
   - [`ModeDispatchCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java#L506-L513) brennt die dynamischen `int`-Fingerprints des Stylesheet-`NamePool` direkt als Konstanten in `lookupswitch`-Bytecode ein.
   - Deshalb reicht [`DagnyTemplates.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L40-L43,L75-L77) **denselben mutierbaren `NamePool`** an alle `DagnyTransformer` weiter:
     - **Unbounded Leak & Kapazitätstod:** Jedes verarbeitete Dokument registriert seine Namen permanent im `Templates`-`NamePool`. Ab `MAX_URI_CODE = 4095` oder `MAX_LOCAL_NAME_CODE = 1_048_575` ([`NamePool.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L453-L485)) stürzt `Templates` dauerhaft mit `IllegalStateException` ab.
     - **Verschachtelte Synchronisation & ID-Burn:** [`NamePool.allocateUriCode`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L451-L458) / [`allocateLocalNameCode`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L481-L488) rufen `synchronized` (`putUri`, `putLocalName`) **innerhalb** von `ConcurrentHashMap.computeIfAbsent` auf; [`allocate`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L518-L525) inkrementiert `nextDynamicCode` und schreibt `putQNameEntry` *vor* `putIfAbsent`.
     - **Cross-`NamePool`-Bug:** Externe `FlatNodeStore`-Instanzen via [`DagnyTransformer.setInitialSourceNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L105-L108,L225-L235) liefern fremde Fingerprints, sodass `lookupswitch` fehlschlägt; [`TransformExpressionHelper.selectChildByName`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L163) schlägt Strings unnötig dynamisch nach.
2. **`MEDIUM-A3` (Unsichere Lazy-Mutation in `FlatNodeStore`):**
   - [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L44-L59,L194-L205,L323) publiziert `entityBaseUris` und `dtdMetadata` nicht-`final` / ohne `volatile` und synchronisiert virtuelle Namespace-Knoten lazy unter `synchronized (virtualNsLock)`.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 38.1: Zweistufiger `NamePool` (`FrozenNamePool` + Per-Transform-Overlay) & Remapping externer Stores (`HIGH-A1`)
1. **Immutable Snapshot & Lock-freies Child-Overlay (`NamePool` / `FrozenNamePool`):**
   - Führe nach Stylesheet-Kompilierung (in `BytecodeCompiler` / `DagnyTemplates`) `namePool.freeze()` ein: Alle vom Stylesheet benötigten URIs, Präfixe, LocalNames und Fingerprints liegen unveränderlich in finalen Tabellen im Bereich `[0 .. baseBounds)` – synchronisationsfrei lesbar.
   - `DagnyTemplates.newTransformer()` erstellt pro Transformation ein leichtgewichtiges, thread-exklusives Overlay `basePool.createChildPool()` (bzw. ein ungeteiltes `TransformNamePool`-Overlay ohne `synchronized`/`ConcurrentHashMap`-Contention), dessen IDs strikt ab `baseBounds` starten. Nach Transformationsende wird es vollständig vom GC abgeräumt.
   - Bereinige in [`NamePool.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L447-L526) das `synchronized`-in-`computeIfAbsent`-Anti-Pattern sowie verwaiste `nextDynamicCode`-Slots bei konkurrierendem `allocate` (einheitlicher `ReentrantLock` nur für explizit thread-shared `NamePool`-Instanzen, Null-Locking für immutable Snapshots und thread-exklusive Overlays).
2. **Cross-`NamePool`-Kompatibilität bei externen `NodeStore`s:**
   - Implementiere für `DagnyTransformer.setInitialSourceNode` (falls `externalStore.getNamePool()` nicht vom aktiven `basePool` abstammt) ein leichtgewichtiges `FingerprintRemappingTable` (`int[]` Cache von `sourceFingerprint -> stylesheetFingerprint`) oder ein `RemappingNodeStore`-View, sodass `ModeDispatchCompiler` und kompilierte Achsenschritte ohne Neukopie des `FlatNodeStore` korrekte Stylesheet-Fingerprints erhalten.
3. **Stress-Test (Loom / Virtual Threads):**
   - Schreibe einen JUnit-Test, der `10.000` XML-Dokumente mit jeweils unterschiedlichen lokalen Elementnamen (`<doc_0>` .. `<doc_9999>`) und `> 5.000` unterschiedlichen Namespace-URIs nebenläufig über `Executors.newVirtualThreadPerTaskExecutor()` gegen ein **einziges** `DagnyTemplates` transformiert und verifiziert, dass weder `IllegalStateException` (`MAX_URI_CODE`) noch Heap-Wachstum im `Templates`-Objekt auftritt.
4. **Commit:** `refactor(nodestore,jaxp): isolate per-transform NamePool overlays from frozen compiled Templates pool`

### Schritt 38.2: Sichere Read-Only-Publikation & Lock-Eliminierung in `FlatNodeStore` (`MEDIUM-A3`)
1. **Builder-Finalisierung für `entityBaseUris` & `dtdMetadata` ([`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L58-L59,L323)):**
   - Übergebe `entityBaseUris` und `dtdMetadata` direkt über `FlatNodeStore.Builder` in `final`-Felder (oder falls nachträgliche Setzer kurzfristig benötigt werden, `volatile` + unveränderliche Snapshots), damit ein fertig gebauter `FlatNodeStore` sicher über Threads geteilt werden kann.
2. **Virtuelle Namespace-Knoten lock-frei gestalten ([`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L44-L50,L186-L206)):**
   - Lagere die Cache-Logik bei Bedarf in einen kleinen Package-Private-Helper (`VirtualNamespaceCache`) aus, um `FlatNodeStore` unterhalb seiner Baseline-LOC zu halten, und ersetze `synchronized (virtualNsLock)` durch `VarHandle`-CAS (`compareAndSet`) auf dem `elemVirtualNs[elemId]`-Slot bzw. einen deterministischen, allokationsarmen `NamespaceAxis`-Cursor ohne gemeinsamen Lock.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(nodestore): harden FlatNodeStore safe publication and remove virtualNsLock contention`

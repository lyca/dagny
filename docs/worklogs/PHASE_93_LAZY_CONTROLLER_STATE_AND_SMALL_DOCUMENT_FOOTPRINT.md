# Session Context: Phase 93 – Lazy `Controller`-/`ControllerExecutionStacks`-State & Kleindokument-Allokationsabbau (`PERF-SMALLDOC`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 93** der Dagný-Architektur-Roadmap: **Reduktion der fixen Per-Transform-Grundallokationen (40+ eager allokierte Container/Helfer in [`Controller.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L130-L199) und [`ControllerExecutionStacks.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerExecutionStacks.java#L46-L88) sowie Kleindokument-Puffer in `XmlTreeLoader` / `FlatNodeStoreBuilder` / `NamePool`), um den Speicher- und Durchsatz-Footprint bei kleinen und mittleren Request-Dokumenten (insb. `ConcurrentTransformationBenchmark.dagnyDynamicQNamesOverlayPoolConcurrent`, `VirtualThreadFanOutBenchmark` und `TransformationBenchmark`) nochmals deutlich zu senken**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Lazy-Initialisierung ohne Verhaltensänderung:**
   - Ein einfacher Transformationslauf (ohne `xsl:key`, `xsl:accumulator`, `xsl:try`, `xsl:iterate`, `xsl:for-each-group`, `xsl:merge`, `xsl:analyze-string`, `xsl:result-document`, `xsl:source-document streamable="yes"`, `fn:doc`, `fn:collection` oder `cache="yes"`-Funktionen) darf für diese ungenutzten Features **0 `HashMap`s, 0 `IdentityHashMap`s, 0 `ArrayDeque`s und 0 Helferobjekte** allokieren!
   - Alle bestehenden Getter, `reset()`-Methoden, Snapshot-/Rollback-Pfade (`xsl:try`/`xsl:catch`) und Multi-Thread-/`ScopedValue`-Garantien müssen 100 % unverändert korrekt bleiben (`ArchitectureMetricsTest`: 0 `ThreadLocal`, 0 `synchronized`).
2. **Kein Risiko bei großen Dokumenten:**
   - Änderungen an Default-Startkapazitäten in `FlatNodeStoreBuilder` oder Woodstox-Puffern dürfen `LargeDocumentOffHeapBenchmark` und `XmlIngestionBenchmark` nicht verschlechtern (`Δ Alloc ≤ 0 %` auf `jmhQuickCompare` mit `--fail-on-alloc-regression 5` verifizieren!).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `ConcurrentTransformationBenchmark`, `VirtualThreadFanOutBenchmark`, `TransformationBenchmark` und `XmlIngestionBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-SMALLDOC`)

1. **Messbefunde nach Phase 92 (`post92-quick.json`, `-prof gc`):**
   - Dagný schlägt Saxon-HE 12.5 nun in **17 von 18 `jmhQuickCompare`-Szenarien** und allokiert fast überall 1,5×–5,2× **weniger** als Saxon-HE.
   - Einziger klarer Allokations-Ausreißer im gesamten Benchmark-Vergleich ist der **Kleindokument-Request-Durchsatz** (16 dynamische Elemente bzw. 25 Order-Zeilen):
     - `ConcurrentTransformationBenchmark.dagnyDynamicQNamesOverlayPoolConcurrent`: `24.578 ops/s` / **`120,3 KiB/op`** vs. Saxon-HE `21.344 ops/s` / **`45,6 KiB/op`** vs. JDK Xalan `44.252 ops/s` / **`33,9 KiB/op`** (~2,6–3,5× mehr Allokation für ein ~1 KiB großes XML!).
     - `VirtualThreadFanOutBenchmark` (256 × 25-Zeilen-Order): `12,3 MiB / 256 ≈ 48 KiB` pro kleinem Request.
     - `TransformationBenchmark.dagnyDirectEndToEndTransform` (100 Books): `~131 KiB/op` vs. JDK Xalan `~58 KiB/op`.
2. **Root Causes im Code:**
   - **[`Controller.java#L130-L199`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L130-L199):**
     - Allokiert bei **jedem `new Controller()`** eager **17 Container/Helfer**: `AccumulatorStateManager`, `TransientNodeRegistry`, `ResourceConflictTracker`, `TransformResourceTracker`, `documentCache`, `currentKeys`, `currentlyEvaluatingKeys`, `keyIndexCache`, `idIndexCache`, `activeFunctions`, `functionCache`, `suppliedParameters`, `collections`, `resources`, `tryScopeStack`, `attachments` und `FrameManager`.
   - **[`ControllerExecutionStacks.java#L46-L88`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerExecutionStacks.java#L46-L88):**
     - Allokiert bei **jedem `new Controller()`** eager **15 `ArrayDeque`s** (jeweils `new Object[17]`!) und **9 primitive Arrays** (`iterPosStack`, `iterSizeStack`, `iterItemStack`, `focusResetStack`, `precedenceStack`, `minPrecedenceStack`, `ruleRankStack`, `declarationIdStack`, `priorityStack`) — selbst für `mergeStack`, `groupingStack`, `regexGroupStack`, `streamContextStack`, `streamContextBarrierStack`, `streamCopyElementStack`, `resultDocUriStack`, `packageStylesheetStack`, `iterateStack`, `baseUriStack`, `defaultCollationStack`, `backwardsCompatibleStack`, die in den meisten Transformationen komplett leer bleiben!
   - **Kleindokument-Ingest & Overlay-Pool:**
     - Prüfe zusätzlich, wie viel der `120 KiB/op` bei 16 Elementen auf Woodstox (`WstxInputFactory` / `createXMLStreamReader`), `FlatNodeStoreBuilder` (`INITIAL_CAPACITY = 256` → 7 parallele `int[256]`/`byte[256]` + `char[1024]`) und `NamePool.createTransformOverlay()` entfallen (z. B. via JMH `-prof gc` / JFR-Allocation-Profile auf `dagnyDynamicQNamesOverlayPoolConcurrent`).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 93.1: Lazy-Initialisierung ungenutzter Maps, Stacks & Helfer in `Controller` & `ControllerExecutionStacks` (`PERF-SMALLDOC`)
1. **[`Controller.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L130-L205):**
   - Stelle alle selten genutzten Felder auf `null`-initialisierte Lazy-Helper um (`ensureDocumentCache()`, `ensureKeyIndexCache()`, `ensureIdIndexCache()`, `ensureFunctionCache()`, `ensureSuppliedParameters()`, `ensureCollections()`, `ensureResources()`, `ensureTryScopeStack()`, `ensureAttachments()`, `ensureAccumulators()`, `ensureTransientNodes()`, `ensureResourceConflicts()`, `ensureResourceTracker()`).
   - Bei Read-Methoden (`getDocument`, `getCachedFunctionResult`, `hasTrackedResources`, `isInTryBlock`, `getAttachment`, `getSuppliedParameter`, `reset`) jeweils Null-Check als Fast-Path ohne Allokation!
2. **[`ControllerExecutionStacks.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerExecutionStacks.java#L46-L150):**
   - Stelle alle nicht auf jeder Transformation benötigten `ArrayDeque`s (`iterateStack`, `baseUriStack`, `regexGroupStack`, `groupingStack`, `mergeStack`, `defaultCollationStack`, `backwardsCompatibleStack`, `packageStylesheetStack`, `resultDocUriStack`, `serializerStack`, `streamContextStack`, `streamContextBarrierStack`, `streamCopyElementStack`, `xsltCurrentItemStack`, `modeStack`, `ruleStack`) sowie die Precedence-/Priority-Stacks (`precedenceStack`, `minPrecedenceStack`, `ruleRankStack`, `declarationIdStack`, `priorityStack` — erst bei `xsl:next-match`/`xsl:apply-imports` oder erstem Push allokieren!) auf Lazy-Initialisierung um.
   - Verifiziere `snapshot()` / `rollback()` (`xsl:try`/`xsl:catch`) sauber für `null`-Stacks (0 Kopierkosten für ungenutzte Stacks!).
3. **Tests & Commit:**
   - Unit-Tests für `Controller.reset()`, `xsl:try`/`xsl:catch`-Rollback mit teilweise uninitialisierten Stacks und alle Lazy-Accessoren.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): lazily initialize rarely used maps, helpers, and execution stacks in Controller`

### Schritt 93.2: Allokations-Audit & Optimierung des Kleindokument-Ingest-Pfads (`PERF-SMALLDOC`)
1. **Gezielte Allokations-Analyse auf `dagnyDynamicQNamesOverlayPoolConcurrent`:**
   - Profiliere die nach Schritt 93.1 verbleibende Allokation (`B/op`) von `ConcurrentTransformationBenchmark.dagnyDynamicQNamesOverlayPoolConcurrent` (z. B. via JFR `jdk.ObjectAllocationInNewTLAB` / `jdk.ObjectAllocationOutsideTLAB`), um die exakte Aufteilung zwischen `Woodstox`, `FlatNodeStoreBuilder`, `NamePool.createTransformOverlay()` und `XmlSerializer` zu messen.
2. **Gezielte Kleindokument-Optimierungen (nur wo JFR echten Anteil zeigt):**
   - [`FlatNodeStoreBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L16-L146): Prüfe kleinere Startkapazitäten (`INITIAL_CAPACITY = 64`, `INITIAL_TEXT_CAPACITY = 256`, `INITIAL_NS_CAPACITY = 8`, `INITIAL_STACK_CAPACITY = 16`) bzw. lazy `nsElemIds`/`nsPrefixCodes`/`nsUriCodes` (erst bei der 1. Namespace-Deklaration allokieren!).
   - [`NamePool.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L200-L226): Prüfe, ob `createTransformOverlay()` unnötige `AtomicInteger`-Objekte (`nextUriCode`, `nextPrefixCode`, `nextLocalNameCode`, `nextDynamicCode`) allokiert, obwohl ein unshared Overlay rein single-threaded ist und einfache `int`-Zähler nutzen kann!
   - [`WoodstoxFactoryCache.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java): Prüfe Woodstox `P_INPUT_BUFFER_LENGTH` / Buffer-Recycling-Verhalten bei kleinen `StringReader`-Inputs (Achtung: niemals `ThreadLocal`-Leaks oder Virtual-Thread-Regressionen einführen!).
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhQuickCompare` + `python3 -u scripts/jmh_summary.py --show-median --median-ratios --fail-on-alloc-regression 5 ...`
   - Commit: `perf(runtime): reduce small-document allocations in FlatNodeStoreBuilder and NamePool transform overlays`

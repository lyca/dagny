# Session Context: Phase 41 – Zero-Allocation-Hotspots & Java-25-Modernisierung (`MEDIUM-P3`, `sealed` XDM, FFM / Gatherers)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 41** der Dagny-Architektur-Roadmap: **Abbau vermeidbarer Heap-Allokationen in engen Transformationsschleifen (`VariableRefExpr` im Primitive-Fast-Path, `@attr`-Zugriff, `<xsl:comment>`) sowie konsequente Nutzung moderner Java-25-Sprachmittel (`sealed interface` für die gesamte XDM-Hierarchie, Evaluierung von `java.lang.foreign.MemorySegment` für große `FlatNodeStore`s und `Gatherers` (JEP 485) für Streaming-/Grouping-Pipelines)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Messbarkeit:** Jede Hot-Path-Optimierung ist über die JMH-Benchmarks in `:test-harness` (`TransformationBenchmark`, `AxisNavigationBenchmark`, `NodeStoreMemoryBenchmark`) mit Allokations-/Durchsatz-Vergleich abzusichern.
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
3. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
4. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`MEDIUM-P3` & Java-25-Lücken)

1. **`VariableRefExpr` fehlt im Primitive-Fast-Path (`XPathPrimitiveBytecodeCompiler.java`):**
   - [`XPathPrimitiveBytecodeCompiler.canEmitLong`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompiler.java#L98-L113) unterstützt nur `LiteralExpr`, `position()`, `last()` und `count()`, **keine `VariableRefExpr`** (obwohl lokale FLWOR-/Param-Variablen typisiert im JVM-Stack/Slot vorliegen). Dadurch fällt `for $i in 1 to 1000000 return $i + 1` in jeder Iteration auf geboxtes `Sequence`-Boxen zurück.
2. **Allokations-Churn bei `@attr`, `child::name` & `xsl:comment`:**
   - [`TransformExpressionHelper.selectAttribute`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L207) und `selectAttributeByUriAndLocalName` (`#L235`) allokieren bei jedem einzelnen `@attr`-Zugriff `new int[]{attr}` + `new NodeSequence(...)` statt eines leichtgewichtigen `NodeItem` (oder unboxed `int`-Fast-Paths).
   - [`TransformExpressionHelper.selectChildByName`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L163) schlägt bei jedem Schritt dynamisch `s.getNamePool().findFingerprint("", localName)` nach statt vorberechneter Stylesheet-Fingerprints.
   - [`TransformInstructionHelper.comment`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java#L172-L177) allokiert bei jedem `<xsl:comment>` vorsorglich einen kompletten `FlatNodeStore.singleRootNode(...)` + `NodeItem` in einem `try/catch`, selbst wenn direkt in einen Stream-`XmlSerializer` geschrieben wird (und `recordTemplateItem` nicht aktiv ist).
3. **Offene XDM-Basishierarchie & fehlende JDK-25-APIs:**
   - Während `NumericItem` bereits `sealed` ist, bleiben [`Sequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Sequence.java#L13), [`Item`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Item.java#L10) und [`AtomicItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/AtomicItem.java#L12) offene Interfaces – `XdmCoercion` und `TransformComparisonHelper` verwenden lange `instanceof`-Ketten statt erschöpfendem Pattern Matching.
   - `java.lang.foreign.MemorySegment` (`Arena`) und `java.util.stream.Gatherers` (JEP 485) sind bislang nicht genutzt.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 41.1: Hot-Path-Entschlackung für `@attr`, `xsl:comment` & primitive `VariableRefExpr` (`MEDIUM-P3`)
1. **Unboxed `VariableRefExpr` in [`XPathPrimitiveBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompiler.java#L98-L165):**
   - Erweitere `canEmitLong` / `canEmitDouble` um lokale Slot-Variablen (`VariableRefExpr`), deren statischer Typ nachweislich `xs:integer` (mit bekannter Safe-Bound wie `for $i in 1 to N` oder kleinem Bereich) bzw. `xs:double` ist, sodass z. B. `$i + 1` in Schleifen ohne `Sequence`-Boxing im JVM-Register bleibt.
2. **Allokationsabbau in `TransformExpressionHelper` & `TransformInstructionHelper`:**
   - Gib in [`selectAttribute`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L207) und [`selectAttributeByUriAndLocalName`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L235) direkt `NodeItem.of(s, attr)` zurück (spart das `new int[]{attr}` + `NodeSequence`-Wrapper-Objekt pro Zugriff).
   - Nutze in `selectChildByName` / `selectAttribute` den vom `StylesheetConstantPool` / `BaseNamePool` voraufgelösten Fingerprint-Code (`int fp`), wenn das Eingabedokument denselben Basis-`NamePool` teilt.
   - Prüfe in [`TransformInstructionHelper.comment`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java#L172-L177) zuerst `TransformRuntime.isTemplateReturningSequence()`, bevor ein `FlatNodeStore.singleRootNode(...)` konstruiert wird!
3. **Commit:** `perf(codegen,runtime): eliminate allocations in selectAttribute/comment and unbox loop VariableRefExpr`

### Schritt 41.2: `sealed` XDM-Hierarchie, `Gatherers` (JEP 485) & `MemorySegment`-Evaluation (Java 25 LTS)
1. **`Sequence`, `Item` und `AtomicItem` versiegeln ([`Sequence.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Sequence.java#L13), [`Item.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Item.java#L10), [`AtomicItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/AtomicItem.java#L12)):**
   - Deklariere `sealed interface` mit expliziten `permits`-Listen über alle XDM-Typen (inkl. `StreamedNodeItem` falls benötigt, ggf. über Paket-/Interface-Schnitt), und stelle `XdmCoercion.effectiveBooleanValue` sowie `atomize` auf erschöpfendes Java-25-Pattern-Matching um.
2. **JEP 485 (`Gatherers`) für `xsl:for-each-group` (`GroupingRuntime`):**
   - Prüfe den Einsatz eines kompakten `Gatherer`-Bausteins für `group-adjacent` / `group-starting-with` / `group-ending-with` ohne Zwischenpuffer-Duplikation.
3. **Off-Heap-`MemorySegment`-Prototyp / -Backend für große `FlatNodeStore`s:**
   - Implementiere eine `NodeStore`-Variante (oder `MemorySegmentNodeStore` hinter einer gemeinsamen abstrakten SoA-Schnittstelle für Dokumente oberhalb einer konfigurierbaren Größe, z. B. > 10 MB) auf Basis von `java.lang.foreign.Arena` + `MemorySegment`, um bei großen Dokumenten den Java-Heap und GC-Pausen drastisch zu reduzieren, und vergleiche beide Varianten im `NodeStoreMemoryBenchmark`.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check` + Benchmark-Smoke-Tests (`BenchmarkSmokeTest`).
   - Commit: `feat(xdm,nodestore): seal XDM hierarchy and adopt Java 25 Gatherers and MemorySegment NodeStore backing`

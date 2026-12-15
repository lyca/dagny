<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 6. Laufzeitsicht

Dieses Kapitel beschreibt das dynamische Laufzeitverhalten von Dagný anhand der vier zentralen Ausführungsszenarien: Stylesheet-Kompilierung, Zero-Copy XML-Ingestion, Template-Matching & Transformation sowie StAX-basiertes Streaming.

---

## 6.1 Szenario 1: Stylesheet-Kompilierung & Package-Auflösung

Das Laden und Übersetzen eines XSLT-3.0-Stylesheets verläuft mehrphasig von der XML-Vorverarbeitung (`use-when`, Shadow-Attribute) über Package-Linking und statische Semantik-/Streamability-Analysen bis zur JEP-484-Bytecode-Synthese in eine Hidden Class.

```mermaid
sequenceDiagram
    autonumber
    participant App as Aufrufer / DagnyTransformerFactory
    participant Loader as XsltLoader
    participant Reader as ModuleReader
    participant Resolver as PrecedenceResolver & PackageLinker
    participant Analyzer as StaticChecker & StylesheetStaticAnalyzer
    participant Stream as StreamabilityChecker
    participant Compiler as BytecodeCompiler (JEP 484)
    participant JVM as MethodHandles.Lookup (Hidden Class)

    App->>Loader: load(source, baseUri, CompileOptions) [ScopedValue: CURRENT_CAPABILITIES, PackageRegistry.CURRENT]
    Loader->>Reader: readModule(source, parseContext, XmlSecurityPolicy)
    Note over Reader: XmlTreeLoader -> FlatNodeStore\nPräprozessor: use-when, static params/vars, _shadow-Attribute
    Reader-->>Resolver: Modul-Baum + attributeOverrides

    Resolver->>Resolver: xsl:import (Import-Präzedenz) & xsl:include
    Resolver->>Resolver: PackageLinker: xsl:use-package, xsl:accept, xsl:override
    Resolver->>Resolver: ModelBuilder / InstructionBuilder -> Stylesheet AST

    Resolver->>Analyzer: check(stylesheet) [XTSE* Regeln]
    Analyzer->>Analyzer: TextNodeCompiler.stripWhitespace(...)
    Analyzer->>Analyzer: StylesheetStaticAnalyzer -> XPathStaticAnalyzer (3-Pass)
    Note over Analyzer: Pass 1: StaticNameResolver (Slot-Indizes)\nPass 2: StaticTypeInferencer\nPass 3: ConstantFolder

    Analyzer->>Stream: checkStylesheet(stylesheet, streamingFallback)
    Note over Stream: Posture & Sweep je Ausdruck / Mode [XTSE3430]
    Stream-->>Loader: validiertes Stylesheet

    App->>Compiler: compile(stylesheet)
    Compiler->>Compiler: StylesheetMetadataBytecodeCompiler -> Executable
    Compiler->>Compiler: RuleBook.fromStylesheet(...) -> ModeRuleSet + Buckets
    Compiler->>Compiler: ClassFile.of().build(...) + ChunkManager (Method-Splitting)
    Compiler->>JVM: defineHiddenClassWithClassData(bytes, StylesheetConstantPool)
    JVM-->>App: CompiledStylesheet / DagnyTemplates (immutable)
```

### Wichtige Laufzeitinvarianten beim Kompilieren
- **Vorverarbeitung vor Modellbau:** `ModuleReader` wertet `static` Parameter/Variablen in Dokumentordnung sowie `use-when`-Ausdrücke und Shadow-Attribute (`_attr`) bereits auf dem geparsten `FlatNodeStore` des Stylesheets aus, bevor `ModelBuilder` den typisierten [`Stylesheet`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/Stylesheet.java)-Record konstruiert.
- **Package-Sichtbarkeiten & Isolation:** `PackageLinker` löst SemVer-Versionsbereiche (`VersionRanges`) über einen unveränderlichen, pro Factory erzeugten `PackageRegistry`-Snapshot (`ScopedValue: PackageRegistry.CURRENT`) auf und wendet `xsl:accept`/`xsl:override`/`xsl:expose` strikt vor der statischen Prüfung (`XTSE*`) an.
- **Hidden-Class-Konstantenpool:** Alle nicht-primitiven Compile-Time-Artefakte (`Executable`, vorgebundene `SequenceType`s, `SourceLocationResolver`, `Pattern`, `AttributeValueTemplate`, Namespace-Maps) werden im [`StylesheetConstantPool`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) gesammelt und als `ClassData` über `ConstantDescs.BSM_CLASS_DATA_AT` per `ldc` geladen.

---

## 6.2 Szenario 2: Zero-Copy XML-Ingestion (Woodstox → `FlatNodeStore` / `MemorySegmentNodeStore`)

Beim Einlesen eines XML-Eingabedokuments vermeidet Dagný den Aufbau jeglicher DOM-Knotenobjekte. [`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java) streamt StAX-Events direkt über [`AdaptiveNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java) in ein [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) (Heap) oder ab `10 MB` transparent in ein Off-Heap-[`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java):

```mermaid
flowchart LR
    Src["XML InputStream / Reader / Path\n(via SafeHttpLoader bei HTTP/S)"] --> Wstx["WoodstoxFactoryCache\n(WstxInputFactory pro XmlSecurityPolicy,\nDtdMetadata.createDtdResolver(policy))"]
    Wstx --> Stream["XMLStreamReader2\n(StAX-Event-Stream)"]
    Stream --> Loader["XmlTreeLoader\n- xml:space-Stack\n- WhitespaceFilter (xsl:strip-space)\n- DtdMetadata (IDs/IDREFs/Entities)\n- CDATA BitSet & Location"]
    Loader --> Pool["NamePool (Child-Overlay)\nallocate(prefix, uri, local)"]
    Loader --> Builder["AdaptiveNodeStoreBuilder\n- Heap: FlatNodeStoreBuilder (< 10 MB)\n- Off-Heap: MemorySegmentNodeStoreBuilder\n  (FFM Arena >= thresholdBytes)"]
    Pool --> Store["NodeStore\n(FlatNodeStore 25 B/Knoten oder\nMemorySegmentNodeStore Off-Heap,\nZero-Copy Slice)"]
    Builder --> Store
```

### Ablaufdetails der Ingestion
1. **Einmal-Durchlauf (Single-Pass) & Policy-Härtung:** Jedes `START_ELEMENT`, `ATTRIBUTE`, `CHARACTERS`/`CDATA`, `COMMENT` und `PROCESSING_INSTRUCTION` belegt exakt eine fortlaufende `int nodeId`. `WoodstoxFactoryCache` erzwingt die aktive `XmlSecurityPolicy` (`DEFAULT`: max. `10_000` Entities / Tiefe `64`; `STRICT_SECURE`: `1_000` / `16`) sowie `DtdMetadata.createDtdResolver(policy)`.
2. **Inline-Attribute, Subtree-Backpatching & Off-Heap-Promotion:** Attribute eines Elements erhalten unmittelbar die auf das Element folgenden IDs (`parent[attrId] = elemId`, `nodeKind[attrId] = NodeKind.ATTRIBUTE`). Beim `END_ELEMENT` schreibt der Builder das aktuelle Maximum direkt in `subtreeEnd[elemId]`, wodurch $O(1)$-Subtree-Skipping entsteht. Überschreitet der geschätzte Speicherbedarf `dagny.nodestore.offheap.thresholdBytes` (Default `10 MB`), überführt `AdaptiveNodeStoreBuilder` den Zustand verlustfrei in ein Off-Heap-`MemorySegment`, dessen `Arena` am Transformationsende über [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java) deterministisch geschlossen wird.
3. **Whitespace-Stripping während des Ladens:** Das vom `CompiledStylesheet` gelieferte `WhitespaceFilter` (`xsl:strip-space`/`xsl:preserve-space`) sowie `xml:space="preserve"` und DTD-Element-Content werden bereits beim Aufbau angewandt, sodass gestrippte Whitespace-Knoten gar nicht erst im `NodeStore` landen.

---

## 6.3 Szenario 3: Template-Matching & Bytecode-Transformation

Eine Transformation startet entweder über `DagnyTransformer.transform(Source, Result)` oder direkt über `CompiledStylesheet.transform(store, serializer)`:

```mermaid
sequenceDiagram
    autonumber
    participant Caller as DagnyTransformer / App
    participant Scoped as ScopedValue (Controller.CURRENT)
    participant Sheet as GeneratedStylesheet_<N> (Hidden Class)
    participant Dispatch as RuleBook / TemplateDispatch
    participant Frame as FrameManager & Stacks
    participant Ser as XmlSerializer / ResultDocumentHandler

    Caller->>Scoped: ScopedValue.where(Controller.CURRENT, controller).run(...)
    Caller->>Sheet: transform(nodeStore, serializer)
    Sheet->>Sheet: initGlobalVariables_batch_0..K(controller)
    Sheet->>Dispatch: applyTemplates(docNodeId, mode, ...)
    Note over Dispatch: Switch 1: NodeKind (ELEMENT/TEXT/ATTR/...)\nSwitch 2: NamePool 32-Bit Fingerprint\n-> RuleChain (Präzedenz/Priorität) -> XTDE0540 Check
    Dispatch->>Sheet: template_N(controller, nodeStore, nodeId, serializer)
    Sheet->>Frame: pushTemplateFrame() / bindVariable(slotIndex, seq)
    Note over Sheet: Bytecode-Ausführung:\n- XPathPrimitiveBytecodeCompiler (long/double/int)\n- AvtBytecodeCompiler (Literal / Single-Expr / SB)\n- TryScopeManager (bei xsl:try)
    Sheet->>Ser: startElement / attribute / text / resultDocument
    Sheet->>Frame: finally: popScope() / restore Focus & BaseURI
    Sheet-->>Caller: Transformation abgeschlossen
```

### Zentrale Ausführungsmechanismen
- **Zweistufiger Template-Dispatch:** [`TemplateDispatchCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/TemplateDispatchCompiler.java) generiert pro Mode Bytecode-Switches: zuerst auf `NodeKind`, danach für `ELEMENT` und `ATTRIBUTE` auf den 32-Bit-`NamePool`-Fingerprint. Bei Treffer wird nur noch der jeweilige [`RuleChain`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleChain.java) geprüft; bleibt die Regelmenge eindeutig, entfällt sogar der Pattern-Check (`isGuaranteedMatch`).
- **Lazy Frame-Verwaltung & Unboxed `IterateScope`:** Lokale Variablen und Parameter nutzen vorberechnete `int slotIndex`-Offsets in lazy allozierten `Frame.slots[]` statt `HashMap`-Lookups (`QName`-Fallback-Maps werden erst bei Bedarf angelegt); `xsl:iterate` vermeidet pro Iteration Frame-Allokationen über [`IterateRuntime.IterateScope`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java). Tunnel-Parameter werden beim Aufruf über `FrameManager.nextFrameTunnelParams` gezielt weitervererbt.
- **Zero-Alloc Serialisierung & `DOMResult`:** `XmlSerializer` nutzt Span-Bulk-Writes in `XmlTextEscaper`, eine flache [`CharMapTable`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/CharMapTable.java) (128-Bit-ASCII-Maske + Open Addressing) und flache Namespace-Stacks (`XmlNamespaceTracker`, `CaptureNamespaceStack`). Bei `DOMResult` schreibt [`DomResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java) iterativ mit Copy-on-Write-Namespace-Tracking in das Zieldokument.
- **Exception-sicheres Stack-Cleanup:** Jede generierte `template_N`-Methode kapselt Fokus-, `baseUri`-, `defaultCollation`- und `packageStylesheet`-Modifikationen in `try/catch`-Blöcken des JVM-Bytecodes, sodass `ControllerExecutionStacks` auch bei `xsl:try`/`xsl:catch` oder Fehlern konsistent bleibt; am Transformationsende gibt `TransformResourceTracker` alle temporären Off-Heap-`Arena`s und Child-Overlays deterministisch frei.

---

## 6.4 Szenario 4: StAX-basierte Streaming-Ausführung (`streamable="yes"`)

Für große Eingabedokumente (`xsl:source-document streamable="yes"` oder initialer Stream-Modus mit `xsl:mode streamable="yes"`) vermeidet Dagný die vollständige Baum-Materialisierung:

```mermaid
sequenceDiagram
    autonumber
    participant Instr as SourceDocumentInstruction / Entry
    participant Srt as StreamingSourceRuntime
    participant Cursor as StaxStreamCursor & StreamContext
    participant Disp as StreamingTemplateDispatcher
    participant Nav as StreamingPathNavigator (Bridge)
    participant Acc as AccumulatorStateManager
    participant Ser as XmlSerializer

    Instr->>Srt: openStream / openCursor(sourceUri, whitespaceFilter)
    Note over Srt: WoodstoxFactoryCache + XmlSecurityPolicy\n(DEFAULT: 10_000/64, STRICT_SECURE: 1_000/16,\nDtdMetadata.createDtdResolver, SafeHttpLoader)
    Srt-->>Cursor: StaxStreamCursor + StreamContext
    Instr->>Disp: dispatchStream(streamContext, mode, serializer)

    loop Vorwärts-Durchlauf über StAX-Events
        Cursor->>Acc: onStartElement / onText / onEndElement
        Disp->>Disp: isModeStreamable(mode)?
        alt Streamable Mode
            Disp->>Nav: selektiere Zielknoten (StreamedNodeItem)
            Disp->>Ser: schreibe Ergebnis-Events inkrementell
            opt fn:copy-of() / fn:snapshot()
                Cursor->>Cursor: materializeSubtree() nur für aktuelles Subtree
            end
        else Nicht-streamabler Mode / Fallback
            Cursor->>Cursor: materializeSubtree() -> FlatNodeStore
            Disp->>Ser: regulärer Bytecode-Dispatch auf Subtree
        end
    end
```

### Schutz- und Fallback-Verhalten beim Streaming
- **Konstanter Speicherverbrauch:** Da `StaxStreamCursor` nur den aktiven Vorfahren-Pfad (Ancestor-, Namespace- und `xml:space`-Stack) sowie den inkrementellen [`AccumulatorStateManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/AccumulatorStateManager.java)-Zustand hält, bleibt der Heap auch bei Dokumenten **> 100 MB** innerhalb von **`-Xmx64m`** stabil (verifiziert durch [`StreamingLargeFileMemoryIntegrationTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java)).
- **Selektive Teilbaum-Materialisierung:** Nur Konstrukte, die per Spezifikation einen Baum benötigen (`fn:snapshot`, `fn:copy-of`, nicht-streamable Sub-Templates), materialisieren gezielt das aktuelle Element-Subtree in einen temporären `FlatNodeStore`, statt das gesamte Dokument im Speicher zu halten.

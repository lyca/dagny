<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 6. Runtime View

This chapter describes Dagný's dynamic runtime behavior using four core execution scenarios: stylesheet compilation, zero-copy XML ingestion, template matching & transformation, and StAX-based streaming.

---

## 6.1 Scenario 1: Stylesheet Compilation & Package Resolution

Loading and compiling an XSLT 3.0 stylesheet proceeds in multiple phases from XML preprocessing (`use-when`, shadow attributes) through package linking and static semantic/streamability analyses to JEP 484 bytecode synthesis into a Hidden Class.

```mermaid
sequenceDiagram
    autonumber
    participant App as Caller / DagnyTransformerFactory
    participant Loader as XsltLoader
    participant Reader as ModuleReader
    participant Resolver as PrecedenceResolver & PackageLinker
    participant Analyzer as StaticChecker & StylesheetStaticAnalyzer
    participant Stream as StreamabilityChecker
    participant Compiler as BytecodeCompiler (JEP 484)
    participant JVM as MethodHandles.Lookup (Hidden Class)

    App->>Loader: load(source, baseUri, CompileOptions) [ScopedValue: CURRENT_CAPABILITIES, PackageRegistry.CURRENT]
    Loader->>Reader: readModule(source, parseContext, XmlSecurityPolicy)
    Note over Reader: XmlTreeLoader -> FlatNodeStore\nPreprocessor: use-when, static params/vars, _shadow attributes
    Reader-->>Resolver: Module tree + attributeOverrides

    Resolver->>Resolver: xsl:import (import precedence) & xsl:include
    Resolver->>Resolver: PackageLinker: xsl:use-package, xsl:accept, xsl:override
    Resolver->>Resolver: ModelBuilder / InstructionBuilder -> Stylesheet AST

    Resolver->>Analyzer: check(stylesheet) [XTSE* rules]
    Analyzer->>Analyzer: TextNodeCompiler.stripWhitespace(...)
    Analyzer->>Analyzer: StylesheetStaticAnalyzer -> XPathStaticAnalyzer (3-Pass)
    Note over Analyzer: Pass 1: StaticNameResolver (slot indices)\nPass 2: StaticTypeInferencer\nPass 3: ConstantFolder

    Analyzer->>Stream: checkStylesheet(stylesheet, streamingFallback)
    Note over Stream: Posture & Sweep per expression / mode [XTSE3430]
    Stream-->>Loader: validated Stylesheet

    App->>Compiler: compile(stylesheet)
    Compiler->>Compiler: StylesheetMetadataBytecodeCompiler -> Executable
    Compiler->>Compiler: RuleBook.fromStylesheet(...) -> ModeRuleSet + Buckets
    Compiler->>Compiler: ClassFile.of().build(...) + ChunkManager (Method-Splitting)
    Compiler->>JVM: defineHiddenClassWithClassData(bytes, StylesheetConstantPool)
    JVM-->>App: CompiledStylesheet / DagnyTemplates (immutable)
```

### Key Runtime Invariants During Compilation
- **Preprocessing before model construction:** `ModuleReader` evaluates `static` parameters/variables in document order as well as `use-when` expressions and shadow attributes (`_attr`) directly on the parsed `FlatNodeStore` of the stylesheet before `ModelBuilder` constructs the typed [`Stylesheet`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/Stylesheet.java) record.
- **Package visibilities & isolation:** `PackageLinker` resolves SemVer version ranges (`VersionRanges`) via an immutable per-factory `PackageRegistry` snapshot (`ScopedValue: PackageRegistry.CURRENT`) and applies `xsl:accept`/`xsl:override`/`xsl:expose` strictly before static checking (`XTSE*`).
- **Hidden-Class constant pool:** All non-primitive compile-time artifacts (`Executable`, pre-bound `SequenceType`s, `SourceLocationResolver`, `Pattern`, `AttributeValueTemplate`, namespace maps) are collected in [`StylesheetConstantPool`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) and loaded as `ClassData` via `ConstantDescs.BSM_CLASS_DATA_AT` using `ldc`.

---

## 6.2 Scenario 2: Zero-Copy XML Ingestion (Woodstox → `FlatNodeStore` / `MemorySegmentNodeStore`)

When reading an input XML document, Dagný avoids constructing any DOM node objects. [`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java) streams StAX events directly through [`AdaptiveNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java) into a [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) (heap) or, starting at `10 MB`, transparently into an off-heap [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java):

```mermaid
flowchart LR
    Src["XML InputStream / Reader / Path\n(via SafeHttpLoader for HTTP/S)"] --> Wstx["WoodstoxFactoryCache\n(WstxInputFactory per XmlSecurityPolicy,\nDtdMetadata.createDtdResolver(policy))"]
    Wstx --> Stream["XMLStreamReader2\n(StAX Event Stream)"]
    Stream --> Loader["XmlTreeLoader\n- xml:space stack\n- WhitespaceFilter (xsl:strip-space)\n- DtdMetadata (IDs/IDREFs/Entities)\n- CDATA BitSet & Location"]
    Loader --> Pool["NamePool (Child Overlay)\nallocate(prefix, uri, local)"]
    Loader --> Builder["AdaptiveNodeStoreBuilder\n- Heap: FlatNodeStoreBuilder (< 10 MB)\n- Off-Heap: MemorySegmentNodeStoreBuilder\n  (FFM Arena >= thresholdBytes)"]
    Pool --> Store["NodeStore\n(FlatNodeStore 25 B/node or\nMemorySegmentNodeStore Off-Heap,\nZero-Copy Slice)"]
    Builder --> Store
```

### Ingestion Execution Details
1. **Single-Pass & Policy Hardening:** Each `START_ELEMENT`, `ATTRIBUTE`, `CHARACTERS`/`CDATA`, `COMMENT`, and `PROCESSING_INSTRUCTION` occupies exactly one sequential `int nodeId`. `WoodstoxFactoryCache` enforces the active `XmlSecurityPolicy` (`DEFAULT`: max `10_000` entities / depth `64`; `STRICT_SECURE`: `1_000` / `16`) as well as `DtdMetadata.createDtdResolver(policy)`.
2. **Inline Attributes, Subtree Backpatching & Off-Heap Promotion:** An element's attributes receive the IDs immediately following the element (`parent[attrId] = elemId`, `nodeKind[attrId] = NodeKind.ATTRIBUTE`). On `END_ELEMENT`, the builder writes the current maximum directly into `subtreeEnd[elemId]`, enabling $O(1)$ subtree skipping. If the estimated memory footprint exceeds `dagny.nodestore.offheap.thresholdBytes` (default `10 MB`), `AdaptiveNodeStoreBuilder` losslessly migrates the state into an off-heap `MemorySegment` whose `Arena` is deterministically closed at the end of the transformation via [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java).
3. **Whitespace Stripping During Loading:** The `WhitespaceFilter` supplied by `CompiledStylesheet` (`xsl:strip-space`/`xsl:preserve-space`), along with `xml:space="preserve"` and DTD element content, is applied already during construction so stripped whitespace nodes never enter the `NodeStore`.

---

## 6.3 Scenario 3: Template Matching & Bytecode Transformation

A transformation starts either via `DagnyTransformer.transform(Source, Result)` or directly via `CompiledStylesheet.transform(store, serializer)`:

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
    Note over Dispatch: Switch 1: NodeKind (ELEMENT/TEXT/ATTR/...)\nSwitch 2: NamePool 32-bit Fingerprint\n-> RuleChain (Precedence/Priority) -> XTDE0540 Check
    Dispatch->>Sheet: template_N(controller, nodeStore, nodeId, serializer)
    Sheet->>Frame: pushTemplateFrame() / bindVariable(slotIndex, seq)
    Note over Sheet: Bytecode execution:\n- XPathPrimitiveBytecodeCompiler (long/double/int)\n- AvtBytecodeCompiler (Literal / Single-Expr / SB)\n- TryScopeManager (for xsl:try)
    Sheet->>Ser: startElement / attribute / text / resultDocument
    Sheet->>Frame: finally: popScope() / restore Focus & BaseURI
    Sheet-->>Caller: Transformation complete
```

### Key Execution Mechanisms
- **Two-Stage Template Dispatch:** [`TemplateDispatchCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/TemplateDispatchCompiler.java) generates bytecode switches per mode: first on `NodeKind`, then for `ELEMENT` and `ATTRIBUTE` on the 32-bit `NamePool` fingerprint. On a hit, only the corresponding [`RuleChain`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleChain.java) is checked; if the rule set is unambiguous, even the pattern check is elided (`isGuaranteedMatch`).
- **Lazy Frame Management & Unboxed `IterateScope`:** Local variables and parameters use precomputed `int slotIndex` offsets in lazily allocated `Frame.slots[]` instead of `HashMap` lookups (`QName` fallback maps are allocated only on demand); `xsl:iterate` avoids per-iteration frame allocations via [`IterateRuntime.IterateScope`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java). Tunnel parameters are selectively inherited across calls via `FrameManager.nextFrameTunnelParams`.
- **Zero-Alloc Serialization & `DOMResult`:** `XmlSerializer` uses span bulk-writes in `XmlTextEscaper`, a flat [`CharMapTable`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/CharMapTable.java) (128-bit ASCII mask + open addressing), and flat namespace stacks (`XmlNamespaceTracker`, `CaptureNamespaceStack`). For `DOMResult`, [`DomResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java) writes iteratively into the target document using copy-on-write namespace tracking.
- **Exception-Safe Stack Cleanup:** Every generated `template_N` method wraps focus, `baseUri`, `defaultCollation`, and `packageStylesheet` modifications in JVM bytecode `try/catch` blocks so `ControllerExecutionStacks` remains consistent even on `xsl:try`/`xsl:catch` or errors; at transformation end, `TransformResourceTracker` deterministically releases all temporary off-heap `Arena`s and child overlays.

---

## 6.4 Scenario 4: StAX-Based Streaming Execution (`streamable="yes"`)

For large input documents (`xsl:source-document streamable="yes"` or initial stream mode with `xsl:mode streamable="yes"`), Dagný avoids full tree materialization:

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

    loop Forward pass over StAX events
        Cursor->>Acc: onStartElement / onText / onEndElement
        Disp->>Disp: isModeStreamable(mode)?
        alt Streamable Mode
            Disp->>Nav: select target nodes (StreamedNodeItem)
            Disp->>Ser: write result events incrementally
            opt fn:copy-of() / fn:snapshot()
                Cursor->>Cursor: materializeSubtree() for current subtree only
            end
        else Non-streamable Mode / Fallback
            Cursor->>Cursor: materializeSubtree() -> FlatNodeStore
            Disp->>Ser: regular bytecode dispatch on subtree
        end
    end
```

### Protection and Fallback Behavior in Streaming
- **Constant Memory Consumption:** Since `StaxStreamCursor` maintains only the active ancestor path (ancestor, namespace, and `xml:space` stacks) plus the incremental [`AccumulatorStateManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/AccumulatorStateManager.java) state, heap usage remains stable within **`-Xmx64m`** even for documents **> 100 MB** (verified by [`StreamingLargeFileMemoryIntegrationTest`](../../test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java)).
- **Selective Subtree Materialization:** Only constructs that require a tree by specification (`fn:snapshot`, `fn:copy-of`, non-streamable sub-templates) selectively materialize the current element subtree into a temporary `FlatNodeStore`, rather than holding the entire document in memory.

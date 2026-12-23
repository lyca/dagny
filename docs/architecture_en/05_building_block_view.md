<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 5. Building Block View

The building block view describes the static decomposition of Dagný across three levels: from the Gradle subprojects (Level 1) to the domain packages in `:runtime`, `:compiler`, and `:test-harness` (Level 2) down to the core classes and sub-packages of the main modules (Level 3).

---

## 5.1 Level 1: Overall System (Gradle Modules)

```mermaid
flowchart TB
    User["Host Application (JAXP / Direct Pipeline)"]

    subgraph Repo["Dagný Multi-Project Build (Gradle 9.7.1)"]
        BuildLogic["build-logic\n(Java 25 Toolchain & Conventions)"]
        Compiler[":compiler\n(264 Java Classes + XPath31.g4)\nJAXP (XSLT & XPath), XSLT Loader,\nXPath AST, Streamability, JEP 484 Codegen"]
        Runtime[":runtime\n(265 Java Classes)\nFlatNodeStore / MemorySegmentNodeStore,\nNamePool, XDM 3.1, Controller, Security,\nStreaming, Serializer, F&O"]
        Harness[":test-harness\n(43 Main + 15 Test Classes)\nW3C/QT3 Harness, 14 JMH Benchmarks,\nMemory/Perf Gates"]
    end

    Woodstox["woodstox-core 7.1.0\n+ stax2-api 4.2.2"]
    ANTLR["antlr4-runtime 4.13.2"]
    JMH["JMH 1.37 / Saxon-HE 12.5\n(:test-harness only)"]

    User --> Compiler
    User --> Runtime
    Compiler -- "api" --> Runtime
    Compiler -- "implementation" --> ANTLR
    Runtime -- "api" --> Woodstox
    Harness -- "implementation" --> Compiler
    Harness -- "implementation" --> Runtime
    Harness -- "implementation" --> JMH
    BuildLogic -. "configures" .-> Compiler
    BuildLogic -. "configures" .-> Runtime
    BuildLogic -. "configures" .-> Harness
```

### Responsibilities of Level 1 Building Blocks

| Building Block | Gradle Path | Scope | Responsibility |
| :--- | :--- | :--- | :--- |
| **`:runtime`** | [`runtime/`](../../runtime/build.gradle.kts) | 266 main + 74 test files (~67.5 kLOC main) | Stateless and thread-confined runtime structures: SoA `FlatNodeStore` & off-heap `MemorySegmentNodeStore`, `NamePool`, Woodstox ingestion (`XmlTreeLoader`, `WoodstoxFactoryCache`, `XmlSecurityPolicy`, `SafeHttpLoader`), XDM 3.1 type system, `Controller`/`Executable`/`CompiledStylesheet`/`CompilerServices` contracts, streaming cursor, F&O library (`FunctionRegistry.standardShared()`, `UnicodeNormalizer`), serializer. |
| **`:compiler`** | [`compiler/`](../../compiler/build.gradle.kts) | 268 main + 135 test files + `XPath31.g4` (~62.9 kLOC main) | JAXP SPI implementations (`de.lyca.dagny.jaxp`, `de.lyca.dagny.jaxp.xpath` including iterative `DagnyDomBridge`, `StaxSourceLoader`, `SaxResultWriter`, `StaxResultWriter`, `AssociatedStylesheetResolver`), XSLT 3.0 loader & package linker, ANTLR 4 XPath parser (`XPathFastPathParser`, `XPathAstCache`) & 3-pass static analyzer, W3C streamability checker, JEP 484 bytecode compiler (`CodegenPoolCache`), `ServiceLoader` bridge (`CompilerRuntimeBridge`). |
| **`:test-harness`** | [`test-harness/`](../../test-harness/build.gradle.kts) | 43 main + 15 test files (~8.5 kLOC main) | Automated W3C XSLT 3.0 and QT3 test runner (`W3cConformanceTest`), baseline/regression gating (`ExpectedPassManager`), 14 JMH benchmark classes (106 `@Benchmark` methods + `ReusableStringBuilderWriter`), and deterministic memory/allocation tests. |
| **`build-logic`** | [`build-logic/`](../../build-logic/build.gradle.kts) | 4 convention plugins + [`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt) | Unified Java 25 toolchain, UTF-8/`-parameters`/`-Xlint`/`-Werror` compiler flags, `javadoc` gate (`-Xdoclint:all,-missing -Werror`), Checkstyle `14.5.0`, LOC architecture guard (`verifyFileSizeLimits`, 0 legacy violations across 801 files), JaCoCo `0.8.16`, Maven publishing, JAR manifest metadata, JUnit `5.12.0`, and AssertJ `3.27.3` via the central version catalog. |

> **Architectural Rule — Compile/Runtime Decoupling:** `:runtime` has **no** knowledge of `:compiler`, and generated stylesheet bytecode contains **0 `ClassDesc` references** to `de.lyca.dagny.compiler.*`. Where dynamic runtime operations require the compiler (e.g., `xsl:evaluate`, `fn:transform`, streaming path navigation, or rare specialized fallbacks), [`CompilerServices`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompilerServices.java) in `:runtime` defines the `Provider` SPI, which is automatically bound via `ServiceLoader` (`META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`) to [`CompilerRuntimeBridge`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java) (enforced by [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)).

---

## 5.2 Level 2: Module `:runtime` (`de.lyca.dagny.runtime.*`)

```mermaid
flowchart LR
    subgraph DataModel["Data Model & Ingestion"]
        nodestore["nodestore (21)\nFlatNodeStore, MemorySegmentNodeStore,\nAdaptiveNodeStoreBuilder, NamePool,\nFrozenNamePool, DtdMetadata"]
        loader["loader (5)\nXmlTreeLoader, WhitespaceFilter,\nXmlSecurityPolicy, WoodstoxFactoryCache,\nSafeHttpLoader"]
        axis["axis (4)\nAxisNavigator, AxisKind,\nNodeFilter, NodeFilters"]
        xdm["xdm (43)\nSequence, Item, MapItem (HAMT),\nArrayItem (PersistentSequenceVector),\nNumericOperations"]
        type["type (20)\nSequenceType, ItemType,\nOccurrence, NodeTests"]
    end

    subgraph Execution["Execution & Streaming"]
        transform["transform (79)\nCompiledStylesheet, Executable,\nController, CompilerServices, FrameManager,\nTryScopeManager, XdmKeyIndex"]
        streaming["streaming (6)\nStaxStreamCursor, StreamContext,\nStreamMaterializer, StreamingTemplateDispatcher"]
        error["error (7)\nXPathException (sealed),\nStaticError, DynamicError, TypeError,\nStructuredQName, SourceLocationResolver"]
        serializer["serializer (18)\nXmlSerializer, CharMapTable,\nPendingAttributeList, CaptureNamespaceStack,\nOutputProperties, ResultDocumentHandler"]
    end

    subgraph Functions["XSLT / F&O Runtime Services"]
        fn["fn (30) + fn.regex (4)\nFunctionRegistry.standardShared(),\nBuiltInFunctions, NumericAsciiScanner,\nXPathRegexTranslator, XPathRegexCache"]
        collation["collation (12)\nCollationRegistry, UcaCollation,\nUcaCollationKeyBuilder, UcaSubstringMatcher"]
        format["format (2)\nNumberFormatter"]
        json["json (3)\nJsonParser, JsonToXml, XmlToJson"]
        other["accumulator (1), grouping (6), key (4)"]
    end

    loader --> nodestore
    axis --> nodestore
    xdm --> nodestore
    xdm --> type
    transform --> xdm
    transform --> error
    transform --> serializer
    streaming --> nodestore
    streaming --> transform
    fn --> xdm
    fn --> collation
    json --> nodestore
```

### Package Overview `:runtime`

| Package (`de.lyca.dagny.runtime.*`) | Classes | Key Building Blocks & Purpose |
| :--- | :-: | :--- |
| **`nodestore`** | 21 | `NodeStore`, `FlatNodeStore`, `FlatNodeStoreBuilder`, `FlatNodeStoreAttrHelper`, `MemorySegmentNodeStore`, `MemorySegmentNodeStoreBuilder`, `AdaptiveNodeStoreBuilder`, `OffHeapLayout`, `OffHeapCharSequenceSlice`, `OffHeapMetadataHelper`, `NamePool`, `FrozenNamePool`, `FingerprintRemappingTable`, `VirtualNamespaceCache`, `NodeKind`, `CharSequenceSlice`, `DtdMetadata`. Primitive SoA & off-heap FFM tree representation and Two-Tier `NamePool` (including low-allocation transform overlays). |
| **`loader`** | 5 | `XmlTreeLoader` (Woodstox StAX → `AdaptiveNodeStoreBuilder`), `WhitespaceFilter`, `XmlSecurityPolicy`, `WoodstoxFactoryCache`, `SafeHttpLoader`. |
| **`axis`** | 4 | `AxisKind` (all 13 XPath axes), `AxisNavigator` (including canonical `select`), `NodeFilter`, `NodeFilters`. Primitive `nodeId` navigation over `NodeStore`. |
| **`xdm`** | 43 | `Sequence`, `Item`, `XdmNode` (`NodeItem`), `AtomicItem`, sealed `NumericItem` hierarchy (`IntegerValue`, `BigIntegerValue`, `DecimalValue`, `FloatValue`, `DoubleValue`), `MapItem` (sealed 32-way HAMT `MapHamtNode`), `ArrayItem` (`PersistentSequenceVector`), `FunctionItem`, `NodeSequence` (`ofCanonical`), `XdmCoercion`, `XsCastHelper`. |
| **`type`** | 20 | `SequenceType`, `SequenceTypeParser`, `Occurrence`, `ItemType` with `ElementTest`, `AttributeTest`, `DocumentTest`, `MapTest`, `ArrayTest`, `FunctionTest`, `TypedFunctionTest`, etc. |
| **`error`** | 7 | Unified sealed `XPathException` (`StaticError`, `DynamicError`, `TypeError`), `StructuredQName` (`http://www.w3.org/2005/xqt-errors`), `SourceLocation`, lazy multi-module `SourceLocationResolver`. |
| **`transform`** | 79 | `CompiledStylesheet`, `Executable`, `StaticContext`, `DynamicContext`, `CompilerServices` (SPI), `RuleBook`, `TemplateRule`, `Controller` (`CURRENT` `ScopedValue`, lazy containers/stacks), `TransformResourceTracker`, `FrameManager`, pooled `Frame`/`TemplateFrame`, `IterateRuntime` (`IterateScope`), `ControllerExecutionStacks`, `TryScope` / `TryScopeManager`, `TransformFastPathHelper` / `TransformCompareFastPath`, `XdmKeyIndex` / `IntObjectHashMap`, `PathRuntimeHelper`, `NodeDeepEqual`, `NodeSorter`, `PerformSortRuntime`, `MergePreparer` / `MergeExecutionState`. |
| **`streaming`** | 6 | `StreamingSourceRuntime`, `StaxStreamCursor`, `StreamContext`, `StreamMaterializer`, `StreamedNodeItem`, `StreamingTemplateDispatcher`. |
| **`serializer`** | 18 | `XmlSerializer`, `PendingAttributeList`, `OutputProperties`, `SerializationParameterParser`, `XmlNamespaceTracker` (flat stack), `XmlTextEscaper` (span bulk-writes), `CharMapTable`, `HtmlSerializationSupport`, `JsonSerializationSupport`, `AdaptiveSerializationSupport`, `CaptureSerializer`, `CaptureNamespaceStack`, `CaptureReplayBuffer`, `ComplexContentProcessor`, `RecordingXmlSerializer`, `ResultDocumentHandler`, `InMemoryResultDocumentHandler`, `SerializeFunctionSupport`. |
| **`fn` & `fn.regex`** | 30 + 4 | `FunctionRegistry` (including immutable `FunctionRegistry.standardShared()`), `BuiltInFunctions`, `XPathFunction`, `NumericAsciiScanner`, type/domain modules (`StringFunctions`, `MathFunctions`, `DateTimeFunctions`, `MapArrayFunctions`, `NodePathFunctions`, `NodeCopyAndSnapshotFunctions`, `DateTimePictureFormatter`, `IntegerFormatter`, `XsltDecimalFormatter`, `IetfDateParser`, `XPathRegexTranslator`, `XPathRegexCache`). |
| **`collation`** | 12 | `CollationRegistry`, `CollationResolver`, `Collation`, `CodepointCollation`, `HtmlAsciiCaseInsensitiveCollation`, `UcaCollation`, `UcaCollationParams`, `UcaCollationKeyBuilder`, `UcaSubstringMatcher` (KMP), `UcaCollationUnits`, `UcaNumericRunMatcher`, `CollationContext`. |
| **`format` / `grouping` / `json` / `key` / `accumulator`** | 2 / 6 / 3 / 4 / 1 | `NumberFormatter` (`xsl:number`), `GroupingRuntime` / `GroupingKeyIndex` / `GroupingGatherers` / `IntNodeList` (`xsl:for-each-group` & `analyze-string`), iterative `JsonParser` / `JsonToXmlConverter` (directly onto `FlatNodeStoreBuilder`) / `XmlToJsonConverter`, `KeyRuntime` / `DocumentKeyIndex` / `DocumentIdIndex` / `IntBucket` (`xsl:key`, `fn:id`), `AccumulatorRuntime` (iterative, dense `Sequence[]`). |

---

## 5.3 Level 2 & 3: Module `:compiler` (`de.lyca.dagny.*`)

```mermaid
flowchart TB
    subgraph JaxpSpi["JAXP SPI Facades"]
        jaxp["de.lyca.dagny.jaxp (8)\nDagnyTransformerFactory, DagnyTemplates,\nDagnyTransformer, DomResultWriter,\nTransformOptions, DagnyXPathFactory,\nDagnyXPath, DagnyXPathExpression"]
        jaxpXpath["jaxp.xpath (8)\nDagnyXPathCompiler, InputResolver,\nResultConverter, DOM Adapters (Bridge/Node/List)"]
    end

    subgraph XsltFrontend["XSLT Frontend & Analysis"]
        loader["xslt.loader (35)\nXsltLoader, ModuleReader,\nPrecedenceResolver, PackageLinker,\nStaticChecker, StylesheetStaticAnalyzer"]
        model["xslt.model (67)\nStylesheet, XsltInstruction (47 sealed),\nTemplateRule, FunctionDefinition, ModeDeclaration"]
        dispatch["xslt.dispatch (12)\nRuleBook, ModeRuleSet, RuleChain,\nPatternClassifier, PatternMatcher"]
        streamingC["streaming (10)\nStreamabilityChecker, XPathStreamabilityAnalyzer,\nFunctionStreamabilityAnalyzer, StreamingPathNavigator"]
    end

    subgraph XPathFrontend["XPath 3.1 Frontend"]
        antlr["xpath.parser (ANTLR 4)\nXPath31.g4 -> Lexer/Parser/Visitor"]
        xpath["xpath (4)\nXPathParser, XPathFastPathParser,\nXPathAstCache, XPathSyntaxValidator"]
        ast["xpath.ast (39)\nXPathNode (29 sealed records)"]
        analyzer["xpath.analyzer (7)\nXPathStaticAnalyzer: NameResolver,\nTypeInferencer, ConstantFolder"]
    end

    subgraph Codegen["Bytecode Synthesis & Fallback"]
        codegen["codegen (60)\nBytecodeCompiler (JEP 484), CodegenPoolCache,\nXPathExpressionCompiler, XPathFastPathCompiler,\nTransformMethodCompiler, TemplateBody/Dispatch,\nXPathBytecodeCompiler, Pattern/AVT, ChunkManager"]
        eval["xslt.eval (14)\nXPathEvaluator, AstAvtEvaluator,\nXPathFunctionHelper (CompilerRuntimeBridge)"]
    end

    jaxp --> jaxpXpath
    jaxp --> loader
    jaxp --> codegen
    jaxpXpath --> xpath
    jaxpXpath --> analyzer
    jaxpXpath --> codegen
    loader --> model
    loader --> xpath
    loader --> streamingC
    xpath --> antlr
    xpath --> ast
    loader --> analyzer
    analyzer --> ast
    codegen --> model
    codegen --> dispatch
    codegen --> ast
    codegen --> eval
```

### Level 3 Structure of the Code Generator (`de.lyca.dagny.compiler.codegen`, 60 Classes)

| Functional Area | Classes in Package `de.lyca.dagny.compiler.codegen` | Responsibility |
| :--- | :--- | :--- |
| **Orchestration & ClassData** | `BytecodeCompiler`, `XPathExpressionCompiler`, `CompilationContext`, `CodegenPoolCache`, `StylesheetConstantPool`, `AstConstantBytecodeHelper`, `StylesheetMetadataBytecodeCompiler`, `SourceLocationTableCompiler`, `CompilerRuntimeBridge`, `TransformFunctionRuntime`, `MethodDescriptors` | Generates `GeneratedStylesheet_<N>` or `GeneratedXPath_<N>` via `ClassFile.of().build(...)`, caches `ConstantPoolBuilder` entries (`CodegenPoolCache`), loads Hidden Classes via `defineHiddenClassWithClassData`, emits `LineNumberTable`/multi-module location tables (array-backed without `TreeMap`), builds `Executable`, and provides `CompilerServices.Provider` via `ServiceLoader`. |
| **Method Splitting & Batching** | `BytecodeSizeEstimator`, `InstructionChunker`, `ChunkManager`, `PartitionedSwitchEmitter`, `TransformMethodCompiler`, `GlobalVariableDependencySorter`, `GlobalVariableCallGraphHelper` | Limits methods to `MAX_METHOD_BYTE_ESTIMATE = 8_000` bytes (`chunk_N`, including `xsl:break` and switch partitioning), topologically orders global variables, and batches global variables (40), modes (50), and initial templates (50). |
| **Templates, Dispatch & Functions** | `TemplateBodyBytecodeCompiler`, `TemplateDispatchCompiler`, `ModeDispatchCompiler`, `FingerprintSwitchCompiler`, `RuleConflictCheckCompiler`, `PrioritizedRule`, `FunctionBytecodeCompiler`, `AuxBodyBytecodeCompiler`, `AuxExprPatternBytecodeCompiler`, `DynamicContextRegistrar` | Generates `template_N`, `applyTemplates`/`nextMatch`/`applyImports` switches over `RuleBook` buckets, `function_N` (including `cache="yes"`), `inlineFn_N`, and precompiled auxiliary bodies (`compiledXPath_*`/`compiledPattern_*` for `sort`, `key`, `accumulator`, `attribute-set`, `merge`). |
| **XSLT Instructions** | `InstructionBytecodeCompiler`, `FlowInstructionCompiler`, `LiteralAndCopyInstructionCompiler`, `StaticContentSerializer`, `PerformSortCompiler`, `SourceDocumentInstructionCompiler`, `TryAndConditionalBytecodeCompiler`, `ChooseInstructionCompiler`, `TemplateCallBytecodeCompiler`, `InstructionAvtCompiler`, `MapInstructionCompiler`, `WithParamCompiler`, `TextNodeCompiler`, `VariableBytecodeCompiler`, `PrimitiveVarContext` | Compiles all 47 sealed `XsltInstruction` records directly to bytecode (including slot variable binding, primitive unboxing, `Choose` branch chunking, and `TryScopeManager` hooks). |
| **XPath, Pattern & AVT Bytecode** | `XPathBytecodeCompiler`, `XPathFastPathCompiler`, `XPathPrimitiveBytecodeCompiler`, `XPathFlworBytecodeCompiler`, `XPathFunctionBytecodeCompiler`, `XPathSpecialFunctionBytecodeHelper`, `XPathHofBytecodeCompiler`, `XPathMapArrayBytecodeCompiler`, `XPathTypeBytecodeCompiler`, `XPathPathBytecodeCompiler`, `XPathFilterBytecodeCompiler`, `XPathCoreBytecodeHelper`, `XPathAstAnalysis`, `PatternBytecodeCompiler`, `PatternPredicateBytecodeCompiler`, `PatternCompositeBytecodeCompiler`, `AvtBytecodeCompiler` | Translates `XPathNode` ASTs (with zero-sequence fast paths in `XPathFastPathCompiler`, primitive specialization, sub-expression outlining, and 100% compile-time `SequenceType` pre-binding), match patterns (including bucket guarantee checks), and AVTs (literal / single-expr / `StringBuilder`, including `AttributeSetDefinition`) directly into bytecode. |

---

## 5.4 Level 2: Module `:test-harness` (`de.lyca.dagny.*`)

| Package | Classes | Responsibility |
| :--- | :-: | :--- |
| **`de.lyca.dagny.harness.w3c`** | 28 (main) + 7 (test) | `W3cConformanceTest` (`@TestFactory` for W3C **and** QT3), `W3cCatalogLoader`, `W3cEnvironmentResolver`, `W3cTestSuiteRunner`, `ExpectedPassManager`, `ResultAssertion` (14 sealed assertion types), plus harness self-tests (`ExpectedPassManagerTest`, `W3cAssertionsCoverageTest`, etc.). |
| **`de.lyca.dagny.harness.streaming`** | 2 (test) | `StreamingLargeFileMemoryIntegrationTest` + `StreamingLargeFileRunner` (subprocess tests with `-Xmx64m` for >100 MB documents). |
| **`de.lyca.dagny.benchmark`** | 15 (main) + 6 (test) | 14 JMH benchmark classes (106 `@Benchmark` methods: `TransformationBenchmark`, `XmlIngestionBenchmark`, `AxisNavigationBenchmark`, `CompilerLoadingBenchmark`, `NamePoolAndNodeStoreBenchmark`, `NamespaceHeapBenchmark`, `NodeStoreMemoryBenchmark`, `TemplateDispatchBenchmark`, `Xslt30FeatureBenchmark`, `StreamingThroughputBenchmark`, `PatternAndKeyDispatchBenchmark`, `LargeDocumentOffHeapBenchmark`, `ConcurrentTransformationBenchmark`, `VirtualThreadFanOutBenchmark`) + `ReusableStringBuilderWriter`, plus 6 JUnit performance/allocation gate tests. |

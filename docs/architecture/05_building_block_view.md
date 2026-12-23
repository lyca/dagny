<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 5. Bausteinsicht

Die Bausteinsicht beschreibt die statische Zerlegung von Dagný über drei Ebenen: von den Gradle-Subprojekten (Ebene 1) über die fachlichen Pakete in `:runtime`, `:compiler` und `:test-harness` (Ebene 2) bis hin zu den zentralen Klassen und Subpaketen der Kernmodule (Ebene 3).

---

## 5.1 Ebene 1: Gesamtsystem (Gradle-Module)

```mermaid
flowchart TB
    User["Host-Anwendung (JAXP / Direct Pipeline)"]

    subgraph Repo["Dagný Multi-Project Build (Gradle 9.7.1)"]
        BuildLogic["build-logic\n(Java-25-Toolchain & Konventionen)"]
        Compiler[":compiler\n(264 Java-Klassen + XPath31.g4)\nJAXP (XSLT & XPath), XSLT-Loader,\nXPath-AST, Streamability, JEP-484-Codegen"]
        Runtime[":runtime\n(265 Java-Klassen)\nFlatNodeStore / MemorySegmentNodeStore,\nNamePool, XDM 3.1, Controller, Security,\nStreaming, Serializer, F&O"]
        Harness[":test-harness\n(43 Main- + 15 Test-Klassen)\nW3C/QT3-Harness, 14 JMH-Benchmarks,\nMemory-/Perf-Gates"]
    end

    Woodstox["woodstox-core 7.1.0\n+ stax2-api 4.2.2"]
    ANTLR["antlr4-runtime 4.13.2"]
    JMH["JMH 1.37 / Saxon-HE 12.5\n(nur :test-harness)"]

    User --> Compiler
    User --> Runtime
    Compiler -- "api" --> Runtime
    Compiler -- "implementation" --> ANTLR
    Runtime -- "api" --> Woodstox
    Harness -- "implementation" --> Compiler
    Harness -- "implementation" --> Runtime
    Harness -- "implementation" --> JMH
    BuildLogic -. "konfiguriert" .-> Compiler
    BuildLogic -. "konfiguriert" .-> Runtime
    BuildLogic -. "konfiguriert" .-> Harness
```

### Verantwortlichkeiten der Ebene-1-Bausteine

| Baustein | Gradle-Pfad | Umfang | Verantwortlichkeit |
| :--- | :--- | :--- | :--- |
| **`:runtime`** | [`runtime/`](../../runtime/build.gradle.kts) | 266 Main- + 74 Test-Dateien (~67,5 kLOC Main) | Zustandsfreie und Thread-konfinierte Laufzeitstrukturen: SoA-`FlatNodeStore` & Off-Heap-`MemorySegmentNodeStore`, `NamePool`, Woodstox-Ingestion (`XmlTreeLoader`, `WoodstoxFactoryCache`, `XmlSecurityPolicy`, `SafeHttpLoader`), XDM-3.1-Typsystem, `Controller`/`Executable`/`CompiledStylesheet`/`CompilerServices`-Verträge, Streaming-Cursor, F&O-Bibliothek (`FunctionRegistry.standardShared()`, `UnicodeNormalizer`), Serializer. |
| **`:compiler`** | [`compiler/`](../../compiler/build.gradle.kts) | 268 Main- + 135 Test-Dateien + `XPath31.g4` (~62,9 kLOC Main) | JAXP-SPI-Implementierungen (`de.lyca.dagny.jaxp`, `de.lyca.dagny.jaxp.xpath` inkl. iterativem `DagnyDomBridge`, `StaxSourceLoader`, `SaxResultWriter`, `StaxResultWriter`, `AssociatedStylesheetResolver`), XSLT-3.0-Loader & Package-Linker, ANTLR-4-XPath-Parser (`XPathFastPathParser`, `XPathAstCache`) & 3-Pass-Static-Analyzer, W3C-Streamability-Checker, JEP-484-Bytecode-Compiler (`CodegenPoolCache`), `ServiceLoader`-Bridge (`CompilerRuntimeBridge`). |
| **`:test-harness`** | [`test-harness/`](../../test-harness/build.gradle.kts) | 43 Main- + 15 Test-Dateien (~8,5 kLOC Main) | Automatisierter W3C-XSLT-3.0- und QT3-Test-Runner (`W3cConformanceTest`), Baseline-/Regressions-Gating (`ExpectedPassManager`), 14 JMH-Benchmark-Klassen (106 `@Benchmark`-Methoden + `ReusableStringBuilderWriter`) und deterministische Memory-/Allokationstests. |
| **`build-logic`** | [`build-logic/`](../../build-logic/build.gradle.kts) | 4 Convention-Plugins + [`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt) | Einheitliche Java-25-Toolchain, UTF-8/`-parameters`/`-Xlint`/`-Werror`-Compilerflags, `javadoc`-Gate (`-Xdoclint:all,-missing -Werror`), Checkstyle `14.5.0`, LOC-Architektur-Guard (`verifyFileSizeLimits`, 0 Altlasten über 801 Dateien), JaCoCo `0.8.16`, Maven-Publishing, JAR-Manifest-Metadaten, JUnit `5.12.0` und AssertJ `3.27.3` über den zentralen Version Catalog. |

> **Architekturregel Compile/Runtime-Entkopplung:** `:runtime` kennt `:compiler` **nicht**, und generierter Stylesheet-Bytecode enthält **0 `ClassDesc`-Referenzen** auf `de.lyca.dagny.compiler.*`. Wo dynamische Laufzeitoperationen den Compiler benötigen (z. B. `xsl:evaluate`, `fn:transform`, Streaming-Pfadnavigation oder seltene Spezial-Fallbacks), definiert [`CompilerServices`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompilerServices.java) in `:runtime` das `Provider`-SPI, das über `ServiceLoader` (`META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`) automatisch an [`CompilerRuntimeBridge`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java) gebunden wird (geprüft durch [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)).

---

## 5.2 Ebene 2: Modul `:runtime` (`de.lyca.dagny.runtime.*`)

```mermaid
flowchart LR
    subgraph DataModel["Datenmodell & Ingestion"]
        nodestore["nodestore (21)\nFlatNodeStore, MemorySegmentNodeStore,\nAdaptiveNodeStoreBuilder, NamePool,\nFrozenNamePool, DtdMetadata"]
        loader["loader (5)\nXmlTreeLoader, WhitespaceFilter,\nXmlSecurityPolicy, WoodstoxFactoryCache,\nSafeHttpLoader"]
        axis["axis (4)\nAxisNavigator, AxisKind,\nNodeFilter, NodeFilters"]
        xdm["xdm (43)\nSequence, Item, MapItem (HAMT),\nArrayItem (PersistentSequenceVector),\nNumericOperations"]
        type["type (20)\nSequenceType, ItemType,\nOccurrence, NodeTests"]
    end

    subgraph Execution["Ausführung & Streaming"]
        transform["transform (79)\nCompiledStylesheet, Executable,\nController, CompilerServices, FrameManager,\nTryScopeManager, XdmKeyIndex"]
        streaming["streaming (6)\nStaxStreamCursor, StreamContext,\nStreamMaterializer, StreamingTemplateDispatcher"]
        error["error (7)\nXPathException (sealed),\nStaticError, DynamicError, TypeError,\nStructuredQName, SourceLocationResolver"]
        serializer["serializer (18)\nXmlSerializer, CharMapTable,\nPendingAttributeList, CaptureNamespaceStack,\nOutputProperties, ResultDocumentHandler"]
    end

    subgraph Functions["XSLT / F&O Laufzeitdienste"]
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

### Paketübersicht `:runtime`

| Paket (`de.lyca.dagny.runtime.*`) | Klassen | Zentrale Bausteine & Aufgabe |
| :--- | :-: | :--- |
| **`nodestore`** | 21 | `NodeStore`, `FlatNodeStore`, `FlatNodeStoreBuilder`, `FlatNodeStoreAttrHelper`, `MemorySegmentNodeStore`, `MemorySegmentNodeStoreBuilder`, `AdaptiveNodeStoreBuilder`, `OffHeapLayout`, `OffHeapCharSequenceSlice`, `OffHeapMetadataHelper`, `NamePool`, `FrozenNamePool`, `FingerprintRemappingTable`, `VirtualNamespaceCache`, `NodeKind`, `CharSequenceSlice`, `DtdMetadata`. Primitive SoA- & Off-Heap-FFM-Baumrepräsentation und Two-Tier-`NamePool` (inkl. allokationsarmer Transform-Overlays). |
| **`loader`** | 5 | `XmlTreeLoader` (Woodstox StAX → `AdaptiveNodeStoreBuilder`), `WhitespaceFilter`, `XmlSecurityPolicy`, `WoodstoxFactoryCache`, `SafeHttpLoader`. |
| **`axis`** | 4 | `AxisKind` (alle 13 XPath-Achsen), `AxisNavigator` (inkl. kanonischem `select`), `NodeFilter`, `NodeFilters`. Primitive `nodeId`-Navigation über `NodeStore`. |
| **`xdm`** | 43 | `Sequence`, `Item`, `XdmNode` (`NodeItem`), `AtomicItem`, versiegelte `NumericItem`-Hierarchie (`IntegerValue`, `BigIntegerValue`, `DecimalValue`, `FloatValue`, `DoubleValue`), `MapItem` (versiegelter 32-Way HAMT `MapHamtNode`), `ArrayItem` (`PersistentSequenceVector`), `FunctionItem`, `NodeSequence` (`ofCanonical`), `XdmCoercion`, `XsCastHelper`. |
| **`type`** | 20 | `SequenceType`, `SequenceTypeParser`, `Occurrence`, `ItemType` samt `ElementTest`, `AttributeTest`, `DocumentTest`, `MapTest`, `ArrayTest`, `FunctionTest`, `TypedFunctionTest` u. a. |
| **`error`** | 7 | Einheitliches versiegeltes `XPathException` (`StaticError`, `DynamicError`, `TypeError`), `StructuredQName` (`http://www.w3.org/2005/xqt-errors`), `SourceLocation`, lazy Multi-Modul-`SourceLocationResolver`. |
| **`transform`** | 79 | `CompiledStylesheet`, `Executable`, `StaticContext`, `DynamicContext`, `CompilerServices` (SPI), `RuleBook`, `TemplateRule`, `Controller` (`CURRENT` `ScopedValue`, lazy Container/Stacks), `TransformResourceTracker`, `FrameManager`, gepoolte `Frame`/`TemplateFrame`, `IterateRuntime` (`IterateScope`), `ControllerExecutionStacks`, `TryScope` / `TryScopeManager`, `TransformFastPathHelper` / `TransformCompareFastPath`, `XdmKeyIndex` / `IntObjectHashMap`, `PathRuntimeHelper`, `NodeDeepEqual`, `NodeSorter`, `PerformSortRuntime`, `MergePreparer` / `MergeExecutionState`. |
| **`streaming`** | 6 | `StreamingSourceRuntime`, `StaxStreamCursor`, `StreamContext`, `StreamMaterializer`, `StreamedNodeItem`, `StreamingTemplateDispatcher`. |
| **`serializer`** | 18 | `XmlSerializer`, `PendingAttributeList`, `OutputProperties`, `SerializationParameterParser`, `XmlNamespaceTracker` (flacher Stack), `XmlTextEscaper` (Span-Bulk-Writes), `CharMapTable`, `HtmlSerializationSupport`, `JsonSerializationSupport`, `AdaptiveSerializationSupport`, `CaptureSerializer`, `CaptureNamespaceStack`, `CaptureReplayBuffer`, `ComplexContentProcessor`, `RecordingXmlSerializer`, `ResultDocumentHandler`, `InMemoryResultDocumentHandler`, `SerializeFunctionSupport`. |
| **`fn` & `fn.regex`** | 30 + 4 | `FunctionRegistry` (inkl. unveränderlichem `FunctionRegistry.standardShared()`), `BuiltInFunctions`, `XPathFunction`, `NumericAsciiScanner`, Typ-/Domänen-Module (`StringFunctions`, `MathFunctions`, `DateTimeFunctions`, `MapArrayFunctions`, `NodePathFunctions`, `NodeCopyAndSnapshotFunctions`, `DateTimePictureFormatter`, `IntegerFormatter`, `XsltDecimalFormatter`, `IetfDateParser`, `XPathRegexTranslator`, `XPathRegexCache`). |
| **`collation`** | 12 | `CollationRegistry`, `CollationResolver`, `Collation`, `CodepointCollation`, `HtmlAsciiCaseInsensitiveCollation`, `UcaCollation`, `UcaCollationParams`, `UcaCollationKeyBuilder`, `UcaSubstringMatcher` (KMP), `UcaCollationUnits`, `UcaNumericRunMatcher`, `CollationContext`. |
| **`format` / `grouping` / `json` / `key` / `accumulator`** | 2 / 6 / 3 / 4 / 1 | `NumberFormatter` (`xsl:number`), `GroupingRuntime` / `GroupingKeyIndex` / `GroupingGatherers` / `IntNodeList` (`xsl:for-each-group` & `analyze-string`), iteratives `JsonParser` / `JsonToXmlConverter` (direkt auf `FlatNodeStoreBuilder`) / `XmlToJsonConverter`, `KeyRuntime` / `DocumentKeyIndex` / `DocumentIdIndex` / `IntBucket` (`xsl:key`, `fn:id`), `AccumulatorRuntime` (iterativ, dichtes `Sequence[]`). |

---

## 5.3 Ebene 2 & 3: Modul `:compiler` (`de.lyca.dagny.*`)

```mermaid
flowchart TB
    subgraph JaxpSpi["JAXP SPI Fassaden"]
        jaxp["de.lyca.dagny.jaxp (8)\nDagnyTransformerFactory, DagnyTemplates,\nDagnyTransformer, DomResultWriter,\nTransformOptions, DagnyXPathFactory,\nDagnyXPath, DagnyXPathExpression"]
        jaxpXpath["jaxp.xpath (8)\nDagnyXPathCompiler, InputResolver,\nResultConverter, DOM-Adapter (Bridge/Node/List)"]
    end

    subgraph XsltFrontend["XSLT Frontend & Analyse"]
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

    subgraph Codegen["Bytecode-Synthese & Fallback"]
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

### Ebene-3-Struktur des Code-Generators (`de.lyca.dagny.compiler.codegen`, 60 Klassen)

| Funktionsbereich | Klassen im Paket `de.lyca.dagny.compiler.codegen` | Verantwortung |
| :--- | :--- | :--- |
| **Orchestrierung & ClassData** | `BytecodeCompiler`, `XPathExpressionCompiler`, `CompilationContext`, `CodegenPoolCache`, `StylesheetConstantPool`, `AstConstantBytecodeHelper`, `StylesheetMetadataBytecodeCompiler`, `SourceLocationTableCompiler`, `CompilerRuntimeBridge`, `TransformFunctionRuntime`, `MethodDescriptors` | Erzeugt `GeneratedStylesheet_<N>` bzw. `GeneratedXPath_<N>` via `ClassFile.of().build(...)`, cached `ConstantPoolBuilder`-Einträge (`CodegenPoolCache`), lädt Hidden Classes über `defineHiddenClassWithClassData`, emittiert `LineNumberTable`/Multi-Modul-Location-Tabellen (array-basiert ohne `TreeMap`), baut `Executable` und stellt `CompilerServices.Provider` via `ServiceLoader` bereit. |
| **Method-Splitting & Batching** | `BytecodeSizeEstimator`, `InstructionChunker`, `ChunkManager`, `PartitionedSwitchEmitter`, `TransformMethodCompiler`, `GlobalVariableDependencySorter`, `GlobalVariableCallGraphHelper` | Begrenzt Methoden auf `MAX_METHOD_BYTE_ESTIMATE = 8_000` Bytes (`chunk_N`, inkl. `xsl:break` und Switch-Partitionierung), ordnet globale Variablen topologisch und batcht globale Variablen (40), Modi (50) und Initial-Templates (50). |
| **Templates, Dispatch & Funktionen** | `TemplateBodyBytecodeCompiler`, `TemplateDispatchCompiler`, `ModeDispatchCompiler`, `FingerprintSwitchCompiler`, `RuleConflictCheckCompiler`, `PrioritizedRule`, `FunctionBytecodeCompiler`, `AuxBodyBytecodeCompiler`, `AuxExprPatternBytecodeCompiler`, `DynamicContextRegistrar` | Generiert `template_N`, `applyTemplates`/`nextMatch`/`applyImports`-Switches auf `RuleBook`-Buckets, `function_N` (inkl. `cache="yes"`), `inlineFn_N` und vorkompilierte Hilfskörper (`compiledXPath_*`/`compiledPattern_*` für `sort`, `key`, `accumulator`, `attribute-set`, `merge`). |
| **XSLT-Instruktionen** | `InstructionBytecodeCompiler`, `FlowInstructionCompiler`, `LiteralAndCopyInstructionCompiler`, `StaticContentSerializer`, `PerformSortCompiler`, `SourceDocumentInstructionCompiler`, `TryAndConditionalBytecodeCompiler`, `ChooseInstructionCompiler`, `TemplateCallBytecodeCompiler`, `InstructionAvtCompiler`, `MapInstructionCompiler`, `WithParamCompiler`, `TextNodeCompiler`, `VariableBytecodeCompiler`, `PrimitiveVarContext` | Kompiliert alle 47 versiegelten `XsltInstruction`-Records direkt zu Bytecode (inkl. Slot-Variablenbindung, Primitiv-Unboxing, `Choose`-Branch-Chunking und `TryScopeManager`-Hooks). |
| **XPath-, Pattern- & AVT-Bytecode** | `XPathBytecodeCompiler`, `XPathFastPathCompiler`, `XPathPrimitiveBytecodeCompiler`, `XPathFlworBytecodeCompiler`, `XPathFunctionBytecodeCompiler`, `XPathSpecialFunctionBytecodeHelper`, `XPathHofBytecodeCompiler`, `XPathMapArrayBytecodeCompiler`, `XPathTypeBytecodeCompiler`, `XPathPathBytecodeCompiler`, `XPathFilterBytecodeCompiler`, `XPathCoreBytecodeHelper`, `XPathAstAnalysis`, `PatternBytecodeCompiler`, `PatternPredicateBytecodeCompiler`, `PatternCompositeBytecodeCompiler`, `AvtBytecodeCompiler` | Übersetzt `XPathNode`-ASTs (mit Zero-Sequence-Fast-Paths in `XPathFastPathCompiler`, Primitiv-Spezialisierung, Sub-Expression-Outlining und 100 % Compile-Time-`SequenceType`-Pre-Binding), Match-Patterns (inkl. Bucket-Garantieprüfung) und AVTs (Literal / Single-Expr / `StringBuilder`, inkl. `AttributeSetDefinition`) direkt in Bytecode. |

---

## 5.4 Ebene 2: Modul `:test-harness` (`de.lyca.dagny.*`)

| Paket | Klassen | Aufgabe |
| :--- | :-: | :--- |
| **`de.lyca.dagny.harness.w3c`** | 28 (main) + 7 (test) | `W3cConformanceTest` (`@TestFactory` für W3C **und** QT3), `W3cCatalogLoader`, `W3cEnvironmentResolver`, `W3cTestSuiteRunner`, `ExpectedPassManager`, `ResultAssertion` (14 versiegelte Assertion-Typen) sowie zugehörige Harness-Selbsttests (`ExpectedPassManagerTest`, `W3cAssertionsCoverageTest` u. a.). |
| **`de.lyca.dagny.harness.streaming`** | 2 (test) | `StreamingLargeFileMemoryIntegrationTest` + `StreamingLargeFileRunner` (Subprozess-Tests mit `-Xmx64m` für >100-MB-Dokumente). |
| **`de.lyca.dagny.benchmark`** | 15 (main) + 6 (test) | 14 JMH-Benchmark-Klassen (106 `@Benchmark`-Methoden: `TransformationBenchmark`, `XmlIngestionBenchmark`, `AxisNavigationBenchmark`, `CompilerLoadingBenchmark`, `NamePoolAndNodeStoreBenchmark`, `NamespaceHeapBenchmark`, `NodeStoreMemoryBenchmark`, `TemplateDispatchBenchmark`, `Xslt30FeatureBenchmark`, `StreamingThroughputBenchmark`, `PatternAndKeyDispatchBenchmark`, `LargeDocumentOffHeapBenchmark`, `ConcurrentTransformationBenchmark`, `VirtualThreadFanOutBenchmark`) + `ReusableStringBuilderWriter` sowie 6 JUnit-Performance-/Allokations-Gate-Tests. |

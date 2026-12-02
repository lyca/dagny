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
        Compiler[":compiler\n(246 Java-Klassen + XPath31.g4)\nJAXP (XSLT & XPath), XSLT-Loader,\nXPath-AST, Streamability, JEP-484-Codegen"]
        Runtime[":runtime\n(210 Java-Klassen)\nFlatNodeStore, NamePool, XDM 3.1,\nController, Streaming, Serializer, F&O"]
        Harness[":test-harness\n(30 Java-Klassen)\nW3C/QT3-Harness, JMH-Benchmarks,\nMemory-/Perf-Gates"]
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
| **`:runtime`** | [`runtime/`](../../runtime/build.gradle.kts) | 210 Java-Dateien (~50,8 kLOC) | Zustandsfreie und Thread-konfinierte Laufzeitstrukturen: SoA-`FlatNodeStore`, `NamePool`, Woodstox-Ingestion (`XmlTreeLoader`), XDM-3.1-Typsystem, `Controller`/`Executable`/`CompiledStylesheet`-Verträge, Streaming-Cursor, F&O-Bibliothek, Serializer. |
| **`:compiler`** | [`compiler/`](../../compiler/build.gradle.kts) | 246 Java-Dateien + `XPath31.g4` (~52,5 kLOC) | JAXP-SPI-Implementierungen (`de.lyca.dagny.jaxp`, `de.lyca.dagny.jaxp.xpath`), XSLT-3.0-Loader & Package-Linker, ANTLR-4-XPath-Parser & 3-Pass-Static-Analyzer, W3C-Streamability-Checker, JEP-484-Bytecode-Compiler, Bridge-Verdrahtung (`CompilerRuntimeBridge`). |
| **`:test-harness`** | [`test-harness/`](../../test-harness/build.gradle.kts) | 30 Java-Dateien (~5,6 kLOC) | Automatisierter W3C-XSLT-3.0- und QT3-Test-Runner (`W3cConformanceTest`), Baseline-/Regressions-Gating (`ExpectedPassManager`), 8 JMH-Benchmark-Klassen und deterministische Memory-/Allokationstests. |
| **`build-logic`** | [`build-logic/`](../../build-logic/build.gradle.kts) | 3 Convention-Plugins + [`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt) | Einheitliche Java-25-Toolchain, UTF-8/`-parameters`/`-Xlint`/`-Werror`-Compilerflags, Checkstyle `14.5.0`, LOC-Architektur-Guard (`verifyFileSizeLimits`), JaCoCo `0.8.16`, JUnit-5- und AssertJ-Konfiguration für alle Subprojekte. |

> **Architekturregel Compile/Runtime-Entkopplung:** `:runtime` kennt `:compiler` **nicht**. Wo dynamische Laufzeitoperationen den Compiler benötigen (z. B. `xsl:evaluate`, `fn:transform`, AVT-/XPath-/Pattern-Fallback oder Streaming-Pfadnavigation), definiert `Controller` in `:runtime` funktionale Bridge-Interfaces (`XPathEvaluatorBridge`, `PatternMatcherBridge`, `AvtEvaluator`, `StreamingNavigatorBridge`, `OutputPropertiesResolver`, `TransformBridge`), die durch [`CompilerRuntimeBridge`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java) beim Klassenladen von `:compiler` injiziert werden.

---

## 5.2 Ebene 2: Modul `:runtime` (`de.lyca.dagny.runtime.*`)

```mermaid
flowchart LR
    subgraph DataModel["Datenmodell & Ingestion"]
        nodestore["nodestore (8)\nFlatNodeStore, NamePool,\nCharSequenceSlice, DtdMetadata"]
        loader["loader (2)\nXmlTreeLoader, WhitespaceFilter"]
        axis["axis (4)\nAxisNavigator, AxisKind,\nNodeFilter, NodeFilters"]
        xdm["xdm (39)\nSequence, Item, MapItem,\nArrayItem, NumericOperations"]
        type["type (20)\nSequenceType, ItemType,\nOccurrence, NodeTests"]
    end

    subgraph Execution["Ausführung & Streaming"]
        transform["transform (60)\nCompiledStylesheet, Executable,\nController, FrameManager, TryScopeManager"]
        streaming["streaming (5)\nStaxStreamCursor, StreamContext,\nStreamingTemplateDispatcher"]
        error["error (10)\nXsltException, XPathException,\nStructuredQName, SourceLocation"]
        serializer["serializer (13)\nXmlSerializer, OutputProperties,\nResultDocumentHandler, CaptureSerializer"]
    end

    subgraph Functions["XSLT / F&O Laufzeitdienste"]
        fn["fn (27) + fn.regex (3)\nBuiltInFunctions, String/Math/DateTime,\nXPathRegexTranslator"]
        collation["collation (9)\nCollationRegistry, UcaCollation,\nUcaCollationKeyBuilder"]
        format["format (2)\nNumberFormatter"]
        json["json (3)\nJsonParser, JsonToXml, XmlToJson"]
        other["accumulator (1), grouping (3), key (1)"]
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
| **`nodestore`** | 8 | `NodeStore`, `FlatNodeStore`, `FlatNodeStoreBuilder`, `FlatNodeStoreAttrHelper`, `NamePool`, `NodeKind`, `CharSequenceSlice`, `DtdMetadata`. Primitive SoA-Baumrepräsentation und Two-Tier-`NamePool`. |
| **`loader`** | 2 | `XmlTreeLoader` (Woodstox StAX → `FlatNodeStoreBuilder`), `WhitespaceFilter`. |
| **`axis`** | 4 | `AxisKind` (alle 13 XPath-Achsen), `AxisNavigator`, `NodeFilter`, `NodeFilters`. Primitive `nodeId`-Navigation über `NodeStore`. |
| **`xdm`** | 39 | `Sequence`, `Item`, `XdmNode` (`NodeItem`), `AtomicItem`, versiegelte `NumericItem`-Hierarchie (`IntegerValue`, `BigIntegerValue`, `DecimalValue`, `FloatValue`, `DoubleValue`), `MapItem` (32-way HAMT), `ArrayItem`, `FunctionItem`, `NodeSequence`, `XdmCoercion`, `XsCastHelper`. |
| **`type`** | 20 | `SequenceType`, `SequenceTypeParser`, `Occurrence`, `ItemType` samt `ElementTest`, `AttributeTest`, `DocumentTest`, `MapTest`, `ArrayTest`, `FunctionTest`, `TypedFunctionTest` u. a. |
| **`error`** | 10 | `XsltException`, versiegeltes `XPathException` (`StaticError`, `DynamicError`, `TypeError`), `XsltStaticError`, `XsltDynamicError`, `XsltTypeError`, `StructuredQName` (`http://www.w3.org/2005/xqt-errors`), `SourceLocation`. |
| **`transform`** | 60 | `CompiledStylesheet`, `Executable`, `StaticContext`, `DynamicContext`, `RuleBook`, `TemplateRule`, `Controller` (`CURRENT` `ScopedValue`), `FrameManager`, `Frame`, `ControllerExecutionStacks`, `TryScope` / `TryScopeManager`, `TransformRuntime`, `NodeSorter`, `IterateRuntime`, `MergeExecutionState`. |
| **`streaming`** | 5 | `StreamingSourceRuntime`, `StaxStreamCursor`, `StreamContext`, `StreamedNodeItem`, `StreamingTemplateDispatcher`. |
| **`serializer`** | 13 | `XmlSerializer`, `OutputProperties`, `XmlNamespaceTracker`, `XmlTextEscaper`, `HtmlSerializationSupport`, `JsonSerializationSupport`, `AdaptiveSerializationSupport`, `CaptureSerializer`, `ResultDocumentHandler`, `InMemoryResultDocumentHandler`, `SerializeFunctionSupport`. |
| **`fn` & `fn.regex`** | 27 + 3 | `FunctionRegistry`, `BuiltInFunctions`, `XPathFunction`, Typ-/Domänen-Module (`StringFunctions`, `MathFunctions`, `DateTimeFunctions`, `MapArrayFunctions`, `NodePathFunctions`, `DateTimePictureFormatter`, `IntegerFormatter`, `XsltDecimalFormatter`, `IetfDateParser`, `XPathRegexTranslator`). |
| **`collation`** | 9 | `CollationRegistry`, `Collation`, `CodepointCollation`, `HtmlAsciiCaseInsensitiveCollation`, `UcaCollation`, `UcaCollationParams`, `UcaCollationKeyBuilder`, `CollationContext`, `CollationKeyWrapper`. |
| **`format` / `grouping` / `json` / `key` / `accumulator`** | 2 / 3 / 3 / 1 / 1 | `NumberFormatter` (`xsl:number`), `GroupingRuntime` (`xsl:for-each-group` & `analyze-string`), `JsonParser`/`JsonToXmlConverter`/`XmlToJsonConverter`, `KeyRuntime` (`xsl:key`), `AccumulatorRuntime` (`xsl:accumulator`). |

---

## 5.3 Ebene 2 & 3: Modul `:compiler` (`de.lyca.dagny.*`)

```mermaid
flowchart TB
    subgraph JaxpSpi["JAXP SPI Fassaden"]
        jaxp["de.lyca.dagny.jaxp (6)\nDagnyTransformerFactory, DagnyTemplates,\nDagnyTransformer, DagnyXPathFactory,\nDagnyXPath, DagnyXPathExpression"]
        jaxpXpath["jaxp.xpath (8)\nDagnyXPathCompiler, InputResolver,\nResultConverter, DOM-Adapter (Bridge/Node/List)"]
    end

    subgraph XsltFrontend["XSLT Frontend & Analyse"]
        loader["xslt.loader (30)\nXsltLoader, ModuleReader,\nPrecedenceResolver, PackageLinker,\nStaticChecker, StylesheetStaticAnalyzer"]
        model["xslt.model (66)\nStylesheet, XsltInstruction (47 sealed),\nTemplateRule, FunctionDefinition, ModeDeclaration"]
        dispatch["xslt.dispatch (11)\nRuleBook, ModeRuleSet, RuleChain,\nPatternClassifier, PatternMatcher"]
        streamingC["streaming (8)\nStreamabilityChecker, XPathStreamabilityAnalyzer,\nFunctionStreamabilityAnalyzer, StreamingPathNavigator"]
    end

    subgraph XPathFrontend["XPath 3.1 Frontend"]
        antlr["xpath.parser (ANTLR 4)\nXPath31.g4 -> Lexer/Parser/Visitor"]
        xpath["xpath (4)\nXPathParser, XPathAstVisitor,\nXPathConverterNormalizer"]
        ast["xpath.ast (39)\nXPathNode (29 sealed records)"]
        analyzer["xpath.analyzer (6)\nXPathStaticAnalyzer: NameResolver,\nTypeInferencer, ConstantFolder"]
    end

    subgraph Codegen["Bytecode-Synthese & Fallback"]
        codegen["codegen (52)\nBytecodeCompiler (JEP 484), XPathExpressionCompiler,\nTransformMethodCompiler, TemplateBody/Dispatch,\nXPathBytecodeCompiler, Pattern/AVT, ChunkManager"]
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

### Ebene-3-Struktur des Code-Generators (`de.lyca.dagny.compiler.codegen`, 52 Klassen)

| Funktionsbereich | Klassen im Paket `de.lyca.dagny.compiler.codegen` | Verantwortung |
| :--- | :--- | :--- |
| **Orchestrierung & ClassData** | `BytecodeCompiler`, `XPathExpressionCompiler`, `StylesheetConstantPool`, `AstConstantBytecodeHelper`, `StylesheetMetadataBytecodeCompiler`, `CompilerRuntimeBridge`, `MethodDescriptors` | Erzeugt `GeneratedStylesheet_<N>` bzw. `GeneratedXPath_<N>` via `ClassFile.of().build(...)`, lädt Hidden Classes über `defineHiddenClassWithClassData`, baut `Executable` und verdrahtet Runtime-Bridges. |
| **Method-Splitting & Batching** | `BytecodeSizeEstimator`, `InstructionChunker`, `ChunkManager`, `TransformMethodCompiler` | Begrenzt Methoden auf `MAX_METHOD_BYTE_ESTIMATE = 8_000` Bytes (`chunk_N`) und batcht globale Variablen (40), Modi (50) und Initial-Templates (50). |
| **Templates, Dispatch & Funktionen** | `TemplateBodyBytecodeCompiler`, `TemplateDispatchCompiler`, `FunctionBytecodeCompiler`, `AuxBodyBytecodeCompiler`, `DynamicContextRegistrar` | Generiert `template_N`, `applyTemplates`/`nextMatch`/`applyImports`-Switches auf `RuleBook`-Buckets, `function_N` (inkl. `cache="yes"`), `inlineFn_N` und Hilfskörper (`sort`, `key`, `accumulator`, `attribute-set`). |
| **XSLT-Instruktionen** | `InstructionBytecodeCompiler`, `FlowInstructionCompiler`, `PerformSortCompiler`, `SourceDocumentInstructionCompiler`, `TryAndConditionalBytecodeCompiler`, `ChooseInstructionCompiler`, `TemplateCallBytecodeCompiler`, `InstructionAvtCompiler`, `MapInstructionCompiler`, `WithParamCompiler`, `TextNodeCompiler`, `VariableBytecodeCompiler` | Kompiliert alle 47 versiegelten `XsltInstruction`-Records direkt zu Bytecode (inkl. Slot-Variablenbindung und `TryScopeManager`-Hooks). |
| **XPath-, Pattern- & AVT-Bytecode** | `XPathBytecodeCompiler`, `XPathPrimitiveBytecodeCompiler`, `XPathFlworBytecodeCompiler`, `XPathFunctionBytecodeCompiler`, `XPathSpecialFunctionBytecodeHelper`, `XPathHofBytecodeCompiler`, `XPathMapArrayBytecodeCompiler`, `XPathTypeBytecodeCompiler`, `XPathPathBytecodeCompiler`, `XPathFilterBytecodeCompiler`, `XPathCoreBytecodeHelper`, `XPathAstAnalysis`, `PatternBytecodeCompiler`, `PatternPredicateBytecodeCompiler`, `PatternCompositeBytecodeCompiler`, `AvtBytecodeCompiler` | Übersetzt `XPathNode`-ASTs (mit Primitiv-Spezialisierung für `long`/`double`/`boolean`), Match-Patterns (inkl. Bucket-Garantieprüfung) und AVTs (Literal / Single-Expr / `StringBuilder`) in Bytecode; unkompilierbare Teilbäume fallen gezielt auf `Controller.evalSequence` zurück. |

---

## 5.4 Ebene 2: Modul `:test-harness` (`de.lyca.dagny.*`)

| Paket | Klassen | Aufgabe |
| :--- | :-: | :--- |
| **`de.lyca.dagny.harness.w3c`** | 10 (main) + 4 (test) | `W3cConformanceTest` (`@TestFactory` für W3C **und** QT3), `W3cCatalogLoader`, `W3cEnvironmentResolver`, `W3cTestSuiteRunner`, `ExpectedPassManager`, `ResultAssertion` (14 versiegelte Assertion-Typen). |
| **`de.lyca.dagny.harness.streaming`** | 2 (test) | `StreamingLargeFileMemoryIntegrationTest` + `StreamingLargeFileRunner` (Subprozess-Tests mit `-Xmx64m` für >100-MB-Dokumente). |
| **`de.lyca.dagny.benchmark`** | 8 (main) + 6 (test) | 8 JMH-Benchmark-Klassen (`TransformationBenchmark`, `XmlIngestionBenchmark`, `AxisNavigationBenchmark`, `CompilerLoadingBenchmark`, `NamePoolAndNodeStoreBenchmark`, `NamespaceHeapBenchmark`, `NodeStoreMemoryBenchmark`, `TemplateDispatchBenchmark`) sowie 6 JUnit-Performance-/Allokations-Gate-Tests. |

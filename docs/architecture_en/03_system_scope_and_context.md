<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 3. System Scope and Context

## 3.1 Business Context

Dagný operates as an embedded transformation and query engine inside Java 25 applications, build pipelines, or server workloads. At the business/domain level, the system on the one hand processes **XSLT 3.0 stylesheets** (optionally modularized via `xsl:import`, `xsl:include`, and `xsl:package`) and **input data** (XML documents, streams, external parameters, collections, or JSON resources) into formatted output documents (XML, HTML, XHTML, text, JSON, or Adaptive) including secondary outputs (`xsl:result-document`) and diagnostic messages (`xsl:message`); on the other hand, it evaluates **standalone XPath 3.1 expressions** directly via the standard JAXP interface `javax.xml.xpath.*` against DOM trees, XML streams, or zero-copy `FlatNodeStore`/XDM structures.

### Overview of Business Interfaces

| Communication Partner | Input to Dagný | Output / Feedback from Dagný |
| :--- | :--- | :--- |
| **Host Application (via JAXP XSLT SPI)** | `Source` (stylesheet & input document), `TransformerFactory` attributes, dynamic/static parameters | `Templates` (thread-safe compiled), `Transformer`, serialized `Result`, `ErrorListener` callbacks |
| **Host Application (via JAXP XPath SPI)** | XPath 3.1 expression, `NamespaceContext`, `XPathVariableResolver`, `XPathFunctionResolver`, `InputSource` / `Source` / `Node` / `FlatNodeStore` | `DagnyXPathExpression` (thread-safe compiled), `XPathConstants` (`STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`), typed `XPathEvaluationResult<T>`, XDM `Sequence` |
| **Host Application (Direct Pipeline API)** | `Reader`/`InputStream`/`Path` for XML and stylesheet, `NamePool`, `XmlSerializer` | `FlatNodeStore`, `Stylesheet`, `CompiledStylesheet`, direct byte/character stream |
| **Stylesheet Author / Package Ecosystem** | XSLT 3.0 files, external XSLT 3.0 packages (`PackageRegistry`), unparsed text / JSON (`fn:json-doc`, `fn:unparsed-text`) | Static check errors (`XTSE*`, `XPST*`), dynamic errors (`XTDE*`, `XPTY*`, `FO*`), `xsl:message` / `xsl:assert` |
| **Test & Benchmark Harness** | Pinned W3C XSLT 3.0 and QT3 catalogs, JMH workloads | Conformance reports (`TestReport`), regression gates (`ExpectedPassManager`), JMH latency/allocation metrics |

---

## 3.2 Technical Context

The following context diagram illustrates Dagný along with its external dependencies, parser frontends, JDK 25 system interfaces, and callers:

```mermaid
flowchart LR
    App["Java Host Application / Server"]
    Tests["W3C / QT3 Harness & JMH (:test-harness)"]

    subgraph Dagny["Dagný Engine (Java 25 LTS)"]
        direction TB
        JAXP["JAXP SPI & API\n(DagnyTransformerFactory / Templates / Transformer,\nDagnyXPathFactory / XPath / XPathExpression)"]
        Compiler["Compiler (:compiler)\nXsltLoader, XPathParser, StreamabilityChecker, BytecodeCompiler"]
        Runtime["Runtime (:runtime)\nFlatNodeStore / MemorySegmentNodeStore,\nNamePool, Controller, XDM, XmlSerializer,\nXmlSecurityPolicy & SafeHttpLoader"]
        JAXP --> Compiler
        JAXP --> Runtime
        Compiler --> Runtime
    end

    Woodstox["Woodstox StAX 7.1.0\n(stax2-api 4.2.2,\nWoodstoxFactoryCache)"]
    ANTLR["ANTLR 4.13.2\n(XPath31.g4 -> XPath31Parser)"]
    JDK25["JDK 25 Standard Library\nClass-File API (JEP 484), FFM (MemorySegment),\nScopedValue, Gatherers (JEP 485),\nMethodHandles (Hidden Classes),\njava.text.Normalizer / RuleBasedCollator / Locale"]
    FS["Filesystem / HTTP / URIResolver\n(XML, XSL Packages, DTD, JSON, Output;\nSafeHttpLoader & XmlSecurityPolicy)"]

    App -- "JAXP TransformerFactory / XPathFactory SPI\nor Direct Pipeline" --> JAXP
    App -- "Direct API (XmlTreeLoader /\nXsltLoader / BytecodeCompiler)" --> Compiler
    Tests -- "Conformance & Benchmarks" --> Dagny

    Runtime -- "StAX Event Streaming" --> Woodstox
    Compiler -- "XPath 3.1 Lexing & Parsing" --> ANTLR
    Compiler -- "Bytecode Synthesis & Hidden Classes" --> JDK25
    Runtime -- "ScopedValue, Unicode, UCA, Regex" --> JDK25
    Runtime -- "External Documents / Entities / ResultDocuments" --> FS
```

### Detailed Description of External Interfaces

1. **JAXP XSLT SPI (`META-INF/services/javax.xml.transform.TransformerFactory`):**
   - [`compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory) registers [`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java) as a Service Provider.
   - Through `TransformerFactory.newInstance()` / `newTemplates(Source)`, applications obtain a thread-safe [`DagnyTemplates`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java) object, from which a lightweight [`DagnyTransformer`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) is created per transformation.
   - Fully supports all 8 JAXP `Source`/`Result` types: `StreamSource`, `StreamResult` (including proper `OutputProperties` encoding resolution onto `OutputStream`/`File` with deterministic stream cleanup), `SAXSource`, `SAXResult` (via iterative [`SaxResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/SaxResultWriter.java)), `DOMSource` (via iterative [`DagnyDomBridge`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java)), `DOMResult` (via iterative [`DomResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java)), `StAXSource` (via [`StaxSourceLoader`](../../compiler/src/main/java/de/lyca/dagny/jaxp/StaxSourceLoader.java)), and `StAXResult` (via iterative [`StaxResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/StaxResultWriter.java)), as well as `getAssociatedStylesheet(...)` (via `XmlSecurityPolicy`-hardened [`AssociatedStylesheetResolver`](../../compiler/src/main/java/de/lyca/dagny/jaxp/AssociatedStylesheetResolver.java)). `getFeature(...)` returns `true` for all 8 `Source`/`Result` features and reflects `XMLConstants.FEATURE_SECURE_PROCESSING`.
   - Security and XSLT 3.0 attributes (managed lock-free via `AtomicReference<SecurityState>`): `XMLConstants.FEATURE_SECURE_PROCESSING`, `XMLConstants.ACCESS_EXTERNAL_DTD`, `XMLConstants.ACCESS_EXTERNAL_STYLESHEET`, `access-external-resources`, `static-parameters`, `streaming-fallback`, `supports-streaming`, `supports-dynamic-evaluation`, `supports-backwards-compatibility`, `supports-namespace-axis` (default `true`), as well as factory-local package registration via `registerPackage(...)`.

2. **JAXP XPath 3.1 SPI (`META-INF/services/javax.xml.xpath.XPathFactory`):**
   - [`compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory) registers [`DagnyXPathFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java) for the standard DOM object model (`XPathFactory.DEFAULT_OBJECT_MODEL_URI`) as well as the native zero-copy object model `DagnyXPathFactory.DAGNY_OBJECT_MODEL_URI` (`https://lyca.de/dagny/xpath/nodestore`).
   - [`DagnyXPath`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPath.java) compiles XPath 3.1 expressions including `NamespaceContext`, external variables (`XPathVariableResolver`), and extension functions (`XPathFunctionResolver`) via JEP 484 bytecode (`XPathExpressionCompiler`) into immutable, thread-safe [`DagnyXPathExpression`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathExpression.java) instances.
   - Supports `evaluate(...)` (`XPathConstants`), Java 9+ `evaluateExpression(..., Class<T>)` (`String`, `Double`, `Integer`, `Long`, `BigDecimal`, `BigInteger`, `Number`, `Boolean`, `Node`, `NodeList`, `XPathNodes`, `XPathEvaluationResult`, `Sequence`, `Item`, `List`, `Map`), and as inputs accepts `InputSource`, `Source` (`StreamSource`, `DOMSource`, `SAXSource`, `StAXSource`), `Reader`, `InputStream`, `org.w3c.dom.Node`, and directly Dagny `NodeStore`/`NodeItem`/`Item`/`Sequence`.

3. **Direct Low-Latency Pipeline API:**
   - For maximum control without JAXP wrapper overhead, components from `:runtime` and `:compiler` can be wired directly:
     1. **XML Ingestion:** `XmlTreeLoader.load(...)` → [`NodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NodeStore.java) ([`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) on heap or [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) off-heap starting at 10 MB)
     2. **Stylesheet Loading:** `XsltLoader.load(...)` → [`Stylesheet`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/Stylesheet.java)
     3. **Bytecode Compilation:** `BytecodeCompiler.compile(stylesheet)` → [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java)
     4. **Execution:** `compiled.transform(store, new XmlSerializer(out))`

4. **Woodstox StAX (`woodstox-core:7.1.0` & `stax2-api:4.2.2`) & Network/XML Hardening:**
   - Serves as the high-speed XML parser both for full tree loading (`XmlTreeLoader`) and true streaming processing (`StreamingSourceRuntime` / `StaxStreamCursor`).
   - [`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java) caches thread-safe, immutable `WstxInputFactory` instances per `(Mode, XmlSecurityPolicy)` (bounded to 64 custom policies).
   - [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`DEFAULT`: `maxEntityCount=10_000`, `maxEntityDepth=64`; `STRICT_SECURE`: `1_000`/`16`, no external DTDs/stylesheets/resources) together with `DtdMetadata.createDtdResolver(policy)` and [`SafeHttpLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java) (connect/read timeouts, max 5 redirects, per-hop protocol validation — 0 unprotected `URL.openStream()` calls) governs all XML, stylesheet, `fn:doc`/`fn:unparsed-text`/`fn:json-doc`, and `xsl:source-document` loading operations.

5. **ANTLR 4 (`antlr4:4.13.2` / `antlr4-runtime:4.13.2`):**
   - Generates the lexer (`XPath31Lexer`), parser (`XPath31Parser`), and visitor (`XPath31BaseVisitor`) from the 621-line grammar [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4). The build uses `-visitor -no-listener`.

6. **JDK 25 System Services (without ICU4J):**
   - **JEP 484 (`java.lang.classfile`):** Type-safe bytecode generation at runtime.
   - **Foreign Function & Memory API (`java.lang.foreign`):** Off-heap tree storage in [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) via managed `Arena` lifecycles (`TransformResourceTracker` + `Cleaner` fallback).
   - **`MethodHandles.Lookup.defineHiddenClassWithClassData`:** Loading synthesized stylesheet and XPath classes with directly embedded `StylesheetConstantPool` (`ClassData` / `BSM_CLASS_DATA_AT`).
   - **`ScopedValue` & Stream Gatherers (JEP 485):** Safe propagation of `Controller.CURRENT`, `PackageRegistry.CURRENT`, and `FunctionIntrospectionHelper.CURRENT_CAPABILITIES` across call boundaries and Virtual Threads; `GroupingGatherers` for stream-based XSLT grouping.
   - **Unicode, UCA Collation & Localization:** Implemented **entirely on top of the JDK 25 standard library** (`java.text.Normalizer`, `java.text.RuleBasedCollator`, `java.text.CollationElementIterator`, `java.util.Locale` with JDK CLDR data) by [`CollationRegistry`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java), [`UcaCollationKeyBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java), and [`UcaSubstringMatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaSubstringMatcher.java) ($O(N+M)$ KMP), as well as the formatters in package `de.lyca.dagny.runtime.fn` / `format`. An external ICU4J dependency is deliberately omitted (see [ADR-006](09_architecture_decisions.md)).

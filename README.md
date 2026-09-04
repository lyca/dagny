# Dagný

> **Dagný** is a modern, high-performance XSLT 3.0 and XPath 3.1 compiler and runtime engine designed for **Java 25**.
> It synthesizes native JVM bytecode directly via the **Java 25 Class-File API (JEP 484)** and executes transformations over a zero-allocation, primitive Struct-of-Arrays (**SoA**) tree model.

---

## Key Features

- **⚡ Zero-Allocation Struct-of-Arrays (SoA) Tree Topology (`FlatNodeStore`)**
  Contiguous primitive arrays (`int[]`, `byte[]`) store node topology, attributes, name codes, and text offsets without object overhead. Provides cache-friendly linear traversals and $O(1)$ subtree skipping.
- **🚀 Java 25 Class-File API Direct Bytecode Synthesis (JEP 484)**
  Compiles XSLT template rules, control flow, and literal result elements directly into native JVM bytecode (`java.lang.classfile`) with fast unboxed switches and inlined dispatch.
- **🔌 Standard JAXP Drop-In Compatibility**
  Provides full implementations of `javax.xml.transform.TransformerFactory`, `Templates`, and `Transformer` via standard Java SPI (`META-INF/services/javax.xml.transform.TransformerFactory`).
- **🎯 W3C XPath 3.1 Parser & Evaluator**
  Full grammar implementation using ANTLR 4, comprehensive axis evaluation across all 13 XPath axes, and optimized built-in W3C function library (`fn:*`).
- **🌊 Streaming High-Speed XML Serialization**
  Minimal-allocation streaming output directly into `Appendable`, `Writer`, or `OutputStream` with compliant XML character escaping.
- **📊 Comprehensive JMH Benchmarks & W3C Test Suite Harness**
  Integrated microbenchmark suite measuring ingestion, axis navigation, and transformation speeds against standard JDK DOM and Saxon.

---

## Architecture Overview

```mermaid
flowchart TD
    XML[XML Source] -->|Woodstox StAX| Loader[XmlTreeLoader]
    Loader -->|Zero-Copy Ingestion| Store[FlatNodeStore]

    XSLT[XSLT Stylesheet] -->|Namespace-Aware| XsltLoader[XsltLoader]
    XsltLoader --> Model[Stylesheet AST]
    Model --> Compiler[BytecodeCompiler]

    subgraph Java 25 Class-File API
        Compiler -->|JEP 484 Synthesis| Bytecode[CompiledStylesheet Class]
    end

    Store --> Engine[Fast Dispatch / Execution]
    Bytecode --> Engine
    Engine -->|Streaming Output| Serializer[XmlSerializer]
    Serializer --> Out[Result Destination]
```

---

## Project Structure

The project is structured as a multi-module Gradle build targeting Java 25:

| Module | Description |
| :--- | :--- |
| [`:runtime`](file:///home/lars/git/dagny/runtime) | High-performance runtime: `FlatNodeStore`, `NamePool`, `AxisNavigator`, `XDM` sequence model, `XmlSerializer`, and `CompiledStylesheet`. |
| [`:compiler`](file:///home/lars/git/dagny/compiler) | XSLT 3.0 compiler: ANTLR 4 XPath parser, `XsltLoader`, pattern matcher & dispatcher, Java 25 `BytecodeCompiler`, and JAXP provider. |
| [`:test-harness`](file:///home/lars/git/dagny/test-harness) | JMH benchmark suites (`XmlIngestionBenchmark`, `AxisNavigationBenchmark`, `TransformationBenchmark`) and W3C test runner. |

---

## Quickstart

### 1. Using Standard JAXP (Drop-In Replacement)

```java
import javax.xml.transform.*;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

// 1. Instantiate the Dagný TransformerFactory
TransformerFactory factory = TransformerFactory.newInstance(
        "de.lyca.dagny.jaxp.DagnyTransformerFactory",
        DagnyTransformerFactory.class.getClassLoader()
);

// 2. Compile the stylesheet into a reusable Templates object
Templates templates = factory.newTemplates(new StreamSource(new StringReader(xsltCode)));

// 3. Create a thread-safe Transformer and execute
Transformer transformer = templates.newTransformer();
StringWriter output = new StringWriter();
transformer.transform(
        new StreamSource(new StringReader(xmlInput)),
        new StreamResult(output)
);

System.out.println(output.toString());
```

### 2. Using Direct Low-Latency Pipeline

```java
import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;

// Load XML into zero-allocation FlatNodeStore
XmlTreeLoader xmlLoader = new XmlTreeLoader();
FlatNodeStore store = xmlLoader.load(new StringReader(xmlInput));

// Parse stylesheet and compile into native Java bytecode
XsltLoader xsltLoader = new XsltLoader();
Stylesheet stylesheet = xsltLoader.load(new StringReader(xsltCode));

BytecodeCompiler compiler = new BytecodeCompiler();
CompiledStylesheet compiled = compiler.compile(stylesheet);

// Stream output
StringWriter out = new StringWriter();
XmlSerializer serializer = new XmlSerializer(out);
compiled.transform(store, serializer);
```

---

## Build & Test

### Prerequisites

- **Java 25** (e.g., OpenJDK 25, Temurin 25, Oracle JDK 25)
- **Linux, macOS, or Windows**

### Build Commands

```bash
# Run all unit and integration tests across all modules
./gradlew test

# Run a full check and build
./gradlew build check

# Run JMH benchmarks in :test-harness
./gradlew :test-harness:test
```

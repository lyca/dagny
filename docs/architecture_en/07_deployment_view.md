<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 7. Deployment View

## 7.1 Artifact Structure & Deployment Building Blocks

Dagný is delivered as a lightweight Java library usable on the standard classpath as well as with stable JPMS `Automatic-Module-Name` manifest attributes (without `module-info.java`). All JARs are built reproducibly (`isPreserveFileTimestamps = false`, `isReproducibleFileOrder = true`) and bundle `LICENSE`, `NOTICE`, and `Implementation-Title`, `Implementation-Version`, and `Implementation-Vendor` (`de.lyca.dagny`). Exclusively the library modules `:runtime` and `:compiler` apply the Maven publishing convention plugin (`buildlogic.maven-publish-conventions` with `maven-publish`, conditional in-memory PGP `signing`, and accompanying `-sources.jar` and `-javadoc.jar` artifacts); `:test-harness` is **not** published:

| Artifact | Maven Coordinates & JPMS `Automatic-Module-Name` | Transitive Dependencies | Target Environment |
| :--- | :--- | :--- | :--- |
| **`runtime-0.1.0-SNAPSHOT.jar`** (+ `-sources.jar`, `-javadoc.jar`) | `de.lyca.dagny:runtime` (`de.lyca.dagny.runtime`) | `com.fasterxml.woodstox:woodstox-core:7.1.0`, `org.codehaus.woodstox:stax2-api:4.2.2` | Runtime library (can in principle also be used standalone for `FlatNodeStore`/`MemorySegmentNodeStore`/`XmlSerializer`; `:compiler` is required for XSLT transformations). |
| **`compiler-0.1.0-SNAPSHOT.jar`** (+ `-sources.jar`, `-javadoc.jar`) | `de.lyca.dagny:compiler` (`de.lyca.dagny.compiler`) | `:runtime`, `org.antlr:antlr4-runtime:4.13.2` | Full XSLT 3.0 / XPath 3.1 compiler, JEP 484 backend, JAXP SPI providers (`TransformerFactory`, `XPathFactory`), and `CompilerServices` bridge. |
| **`test-harness-0.1.0-SNAPSHOT.jar`** | `de.lyca.dagny:test-harness` | `:compiler`, `:runtime`, `jmh-core:1.37`, `Saxon-HE:12.5` | Exclusively for conformance testing (`w3cTest`, `qt3Test`) and JMH benchmarks; **not** for production deployments. |

### SPI Registrations (`META-INF/services`)
The `:compiler` artifact registers three `ServiceLoader` providers:

| SPI File | Implementation | Purpose |
| :--- | :--- | :--- |
| [`META-INF/services/javax.xml.transform.TransformerFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory) | `de.lyca.dagny.jaxp.DagnyTransformerFactory` | Automatic discovery via `TransformerFactory.newInstance()` (XSLT 3.0). |
| [`META-INF/services/javax.xml.xpath.XPathFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory) | `de.lyca.dagny.jaxp.DagnyXPathFactory` | Automatic discovery via `XPathFactory.newInstance()` for DOM and native `NodeStore` model (XPath 3.1). |
| [`META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`](../../compiler/src/main/resources/META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider) | `de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge` | Decoupled runtime binding of dynamic compiler services (`xsl:evaluate`, `fn:transform`, streaming navigation) without `:compiler` references in `:runtime`. |

---

## 7.2 Runtime Environment & JVM Configuration

| Parameter | Requirement / Recommendation | Background |
| :--- | :--- | :--- |
| **JDK Version** | **Java 25 LTS** (final, without `--enable-preview`) | Required for `java.lang.classfile` (JEP 484), `java.lang.foreign` (FFM), `ScopedValue`, `Gatherers` (JEP 485), and `defineHiddenClassWithClassData`. |
| **GC, Heap & Off-Heap** | G1GC / ZGC / ParallelGC; starting from `-Xmx64m` for streaming; off-heap threshold via `-Ddagny.nodestore.offheap.thresholdBytes` (default: `10485760` = 10 MB) | `FlatNodeStore` minimizes long-lived heap objects; documents exceeding the threshold are automatically offloaded to a native [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) (FFM `Arena`) and deterministically released at transformation end. |
| **Stack Size (`-Xss`)** | Default stack sufficient for normal and very deep documents (including `DOMSource`/`DOMResult`); `-Xss8m` in test runs for deeply recursive stylesheets | All tree traversals across the entire repository — including `NodeDeepEqual`, `AccumulatorRuntime`, `CopyNodeStoreHelper`, `DocumentKeyIndex`, JSON↔XML, `DomResultWriter`, and since Phase 99 also [`DagnyDomBridge`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java) (verified up to 6,000 nested DOM levels) — operate 100% iteratively and stack-safely; `-Xss8m` in `test-harness/build.gradle.kts` solely covers deeply recursive XSLT templates/functions in the W3C/QT3 catalog. |
| **Hidden Class Metaspace & Caches** | Default Metaspace; automatic GC unloading; all static caches strictly bounded | One Hidden Class (`GeneratedStylesheet_<N>`) is created per compiled stylesheet. Since no static caches reference generated classes and all runtime caches have hard upper bounds (`WoodstoxFactoryCache` ≤ 64, `XPathRegexCache` ≤ 512, `CollationRegistry.DYNAMIC_CACHE` ≤ 1024), memory consumption remains stable long term. |

---

## 7.3 State Separation & Threading Model (Project Loom Readiness)

A key deployment requirement for modern JVM engines is seamless scaling across **thousands of concurrent Virtual Threads (Project Loom)**. Dagný enforces a strict separation between **immutable shared artifacts** and **thread-confined execution state**:

```mermaid
flowchart TB
    subgraph Shared["Shared Immutable State (Thread-Safe across Virtual Threads)"]
        Templates["DagnyTemplates (javax.xml.transform.Templates)"]
        CS["CompiledStylesheet (Hidden Class: GeneratedStylesheet_<N>)"]
        Exec["Executable & StaticContext & RuleBook"]
        ConstPool["StylesheetConstantPool (ClassData)"]
        BasePool["Base NamePool (Tier 1 + Tier 2)"]
        Templates --> CS
        CS --> Exec
        CS --> ConstPool
        Templates --> BasePool
    end

    subgraph VT1["Virtual Thread #1 (Transformation A)"]
        T1["DagnyTransformer"]
        C1["Controller + DynamicContext\n(ScopedValue Controller.CURRENT)"]
        F1["FrameManager / Frame.slots[] /\nControllerExecutionStacks"]
        Store1["FlatNodeStore / MemorySegmentNodeStore\n(Input A) + Child-Overlay NamePool"]
        Ser1["XmlSerializer / DomResultWriter (Output A)"]
        T1 --> C1
        C1 --> F1
        C1 --> Store1
        C1 --> Ser1
    end

    subgraph VT2["Virtual Thread #2 (Transformation B)"]
        T2["DagnyTransformer"]
        C2["Controller + DynamicContext\n(ScopedValue Controller.CURRENT)"]
        F2["FrameManager / Frame.slots[] /\nControllerExecutionStacks"]
        Store2["FlatNodeStore / MemorySegmentNodeStore\n(Input B) + Child-Overlay NamePool"]
        Ser2["XmlSerializer / DomResultWriter (Output B)"]
        T2 --> C2
        C2 --> F2
        C2 --> Store2
        C2 --> Ser2
    end

    T1 -. "uses shared immutable" .-> CS
    T2 -. "uses shared immutable" .-> CS
```

### Guarantees for Virtual Threads & Concurrency
1. **0 `ThreadLocal`s & 0 `synchronized` across all production code:** Static architecture gates ([`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)) guarantee **0 `synchronized`** blocks/methods and **0 `ThreadLocal` instances** in `:runtime` and `:compiler`. Dagný thereby avoids both Virtual Thread pinning on carrier threads and `ThreadLocal` memory bloat; localized synchronization uses exclusively lock-free primitives (`AtomicReference`, `ConcurrentHashMap`, lock-free generation rotation in `XPathRegexCache`) or `ReentrantLock`.
2. **`ScopedValue` as Execution Anchor:** Both `DagnyTransformer.transform(...)` and `CompiledStylesheet.transform(...)` bind the active [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) via `ScopedValue.where(Controller.CURRENT, controller)` and isolated package registries via `PackageRegistry.CURRENT`. State is strictly scoped to the duration of the transformation; [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java) deterministically closes temporary off-heap `Arena`s at the end.
3. **Lock-free `NamePool` on the Hot Path:** Every compilation and transformation run obtains an isolated overlay pool via `namePool.createChildPool()`. Read accesses to shared names in the parent pool remain completely synchronization-free; new dynamic QNames are allocated locally and discarded with the document once the transformation completes.
4. **Reusable `Templates` & Factory Isolation:** A once-compiled `DagnyTemplates` instance serves arbitrarily many concurrent `newTransformer()` calls without a mutex; `DagnyTransformerFactory` also maintains its security state lock-free in `AtomicReference<SecurityState>` and propagates immutable `PackageRegistry` snapshots instead of global singletons.

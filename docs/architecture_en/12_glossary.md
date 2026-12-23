<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 12. Glossary

| Term | Definition in the Context of Dagný |
| :--- | :--- |
| **Accumulator (`xsl:accumulator`)** | Stateful, forward-computed rule in XSLT 3.0 that collects values during document traversal (`pre`/`post`) (`fn:accumulator-before`, `fn:accumulator-after`). Implemented in `AccumulatorRuntime` and `AccumulatorStateManager`. |
| **AVT (Attribute Value Template)** | XSLT attribute value containing embedded XPath expressions in curly braces (`class="item-{@id}"`). Compiled by `AvtBytecodeCompiler` in three modes (literal, single-expr, `StringBuilder`). |
| **Basic XSLT 3.0 Processor** | Conformance level of the W3C XSLT 3.0 specification without schema-awareness (`xsl:import-schema`). Dagný fulfills this level plus the optional features *Streaming*, *Higher-Order Functions*, *Dynamic Evaluation*, *Backwards Compatibility*, and *Namespace Axis* (`xsl:supports-namespace-axis`, default `"yes"`). |
| **`CharMapTable`** | Allocation-free lookup table for `xsl:character-map` in the serializer with a 128-bit ASCII bitmask and open-addressing hash table (replaces `Map<Integer, String>`). |
| **`ClassData` (`BSM_CLASS_DATA_AT`)** | JVM mechanism for embedding arbitrary Java objects (here `StylesheetConstantPool`) directly into the constant pool of a Hidden Class via `MethodHandles.Lookup.defineHiddenClassWithClassData`, loaded using `ldc` + `DynamicConstantDesc`. |
| **`CompiledStylesheet`** | Immutable, thread-safe runtime representation of a compiled stylesheet (`GeneratedStylesheet_<N>`) produced by `BytecodeCompiler`. |
| **`CompilerServices`** | Decoupled runtime SPI in `:runtime` (`ServiceLoader` via `META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`) that binds dynamic compiler services (`CompilerRuntimeBridge`) without compile-time dependencies in `:runtime`. |
| **`Controller`** | Thread-confined execution coordinator of a single transformation (`de.lyca.dagny.runtime.transform.Controller`), bound via `ScopedValue<Controller> Controller.CURRENT`. Holds `FrameManager`, `ControllerExecutionStacks`, caches, and `DynamicContext`. |
| **`DomResultWriter`** | Iterative, stack-safe JAXP `DOMResult` adapter with copy-on-write namespace scoping (`de.lyca.dagny.jaxp.DomResultWriter`). |
| **EBV (Effective Boolean Value)** | Truth value of an XDM sequence according to W3C XPath 3.1 rules (`XdmCoercion.effectiveBooleanValue`, throws `FORG0006` for more than one atomic item). |
| **`Executable`** | Immutable record holding a compiled stylesheet's metadata (`StaticContext`, `ExecutableFunction`s, `ExecutableKeyDefinition`s, `AccumulatorDefinition`s, `ModeConfig`, `WhitespaceFilter`). |
| **`fingerprint`** | 32-bit integer encoding of a namespace-qualified name without prefix in `NamePool`: `(uriCode << 20) | (localNameCode & 0xFFFFF)`. Enables $O(1)$ name comparisons and bytecode `switch` dispatch. |
| **`FlatNodeStore`** | Dagný's memory-efficient Struct-of-Arrays (SoA) tree model (`25 B/node` topology arrays + `char[] textBuffer` + `CharSequenceSlice`). |
| **Focus** | Current execution position in XPath/XSLT consisting of *Context Item* (`.`), *Context Position* (`position()`), and *Context Size* (`last()`), managed on `ControllerExecutionStacks.iterationStack`. |
| **HAMT (Hash Array Mapped Trie)** | Persistent, immutable tree data structure with 32-way branching (5 bits per level), used in `MapItem` for XPath 3.1 maps with `op:same-key` semantics. |
| **Hidden Class** | Class defined at runtime via `MethodHandles.Lookup.defineHiddenClassWithClassData` without a symbolic name in the system classloader, allowing it to be unloaded by GC when no longer referenced. |
| **JEP 484 (Class-File API)** | Standard API introduced in Java 25 (`java.lang.classfile`) for reading, transforming, and synthesizing JVM bytecode without third-party libraries like ASM. |
| **`MemorySegmentNodeStore`** | Native off-heap counterpart to `FlatNodeStore` built on the Java 25 Foreign Function & Memory API (`java.lang.foreign.MemorySegment` / `Arena`), automatically activated by `AdaptiveNodeStoreBuilder` above `dagny.nodestore.offheap.thresholdBytes` (default `10 MB`). |
| **Method Splitting (`chunk_N`)** | Splitting oversized compiled template or function bodies by `InstructionChunker` and `ChunkManager` to stay within the JVM 64 KB method limit (`MAX_METHOD_BYTE_ESTIMATE = 8_000`). |
| **`nameCode`** | Unique integer ID of a QName `(prefix, uri, localName)` in `NamePool` (system pool `< 1024`, dynamic pool `>= 1024`). |
| **`NamePool`** | Two-tier symbol table for allocation-free QName management with isolated child overlay pools (`createChildPool()`). |
| **Package (`xsl:package`)** | XSLT 3.0 encapsulation unit with explicit component visibilities (`public`, `private`, `final`, `abstract`), SemVer version ranges (`xsl:use-package`), and `xsl:accept` / `xsl:override`. |
| **`PersistentSequenceVector`** | Persistent 32-way bitmapped vector trie backing `ArrayItem` (`de.lyca.dagny.runtime.xdm.PersistentSequenceVector`) for $O(\log_{32} N)$ updates and appends. |
| **Posture** | Static streamability property of an XPath expression describing the position of yielded nodes relative to the current stream cursor: `Grounded`, `Striding`, `Crawling`, `Climbing`, `Roaming`. |
| **QT3 (Query/XPath 3.1 Test Suite)** | Official W3C function and expression test suite for XPath 3.1 and Functions & Operators 3.1 (executed via `:test-harness:qt3Test` using `qt3-xslt.zip`, 20,173 / 20,247 passing). |
| **`RuleBook` / `ModeRuleSet`** | Compiled dispatch structure that sorts template rules per mode into `NodeKind` buckets and `Int2ObjectMap` fingerprint tables by import precedence and priority. |
| **`SafeHttpLoader`** | Hardened HTTP/HTTPS resource loader in `:runtime` with connect/read timeouts, max 5 redirects, and per-hop protocol checks against `XmlSecurityPolicy` (replaces all raw `URL.openStream()` calls). |
| **`ScopedValue`** | Java 25 mechanism for safe, lexically scoped propagation of immutable context references (`Controller.CURRENT`, `PackageRegistry.CURRENT`) across deep call chains and Virtual Threads (completely replaces `ThreadLocal`). |
| **SoA (Struct-of-Arrays)** | Memory layout where fields of many logical entities (XML nodes) are stored in separate, uniformly typed primitive arrays or off-heap columns rather than one object per node (Array-of-Structs). |
| **`strictBytecodeOnly`** | Opt-in audit mode (`TransformOptions.strictBytecodeOnly()`) that aborts unexpected runtime interpreter fallbacks with `IllegalStateException` (`StrictBytecodeAuditTest`). |
| **Sweep** | Static streamability property of an expression describing its movement over the input stream: `Motionless` (no cursor advance), `Consuming` (single forward pass), `FreeRanging` (not streamable → `XTSE3430`). |
| **`TransformResourceTracker`** | Transformation-local resource manager that deterministically releases temporary off-heap FFM `Arena`s and child overlays at the end of a transformation. |
| **`TryScope` / `TryScopeManager`** | Transactional runtime bracket for `xsl:try`/`xsl:catch` that buffers `CaptureSerializer` output, saves `Controller.StackSnapshot`, and enforces rollback or `XTDE3530` on errors. |
| **Tunnel Parameter** | XSLT parameter (`tunnel="yes"`) implicitly passed through intermediate template invocations (`xsl:apply-templates`, `xsl:call-template`, `xsl:next-match`) without intermediate templates having to declare it. |
| **`VIRTUAL_NS_BIT` (`0x4000_0000`)** | Bit flag on `int nodeId` in `FlatNodeStore`/`MemorySegmentNodeStore` used to unambiguously distinguish lazily materialized virtual XDM namespace nodes from physically stored node IDs. |
| **`WoodstoxFactoryCache`** | Cache bounded to 64 custom policies holding thread-safe, immutable `WstxInputFactory` instances per `(Mode, XmlSecurityPolicy)`. |
| **XDM (XQuery and XPath Data Model)** | Common data and type model (sequences, items, nodes, atomic values, maps, arrays, functions) of XSLT 3.0 and XPath 3.1 (`de.lyca.dagny.runtime.xdm`). |
| **`XdmKeyIndex`** | Unified hash index backed by primitive `IntObjectHashMap` for canonical XDM keys (`fn:distinct-values`, `xsl:for-each-group`, `xsl:key`). |
| **`XmlSecurityPolicy`** | Immutable security record (`DEFAULT` / `STRICT_SECURE`) for consistent enforcement of entity limits, `FEATURE_SECURE_PROCESSING`, and `ACCESS_EXTERNAL_*` across all XML/XSLT/XPath loaders. |

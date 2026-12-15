<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 8. Crosscutting Concepts

This chapter documents the overarching technical concepts that span `:runtime` and `:compiler`.

---

## 8.1 Struct-of-Arrays (SoA) Memory Layout (`FlatNodeStore` & Off-Heap `MemorySegmentNodeStore`)

[`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) and its native off-heap counterpart [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) replace the classic object graph of a DOM with parallel primitive columns indexed in document order (`nodeId` from `0` to `nodeCount - 1`, `NULL_NODE = -1`):

```mermaid
flowchart LR
    subgraph Topology["Topology & Metadata (25 B/Node)"]
        P["int[] parent (4 B)"]
        PS["int[] prevSibling (4 B)"]
        FA["int[] firstAttribute (4 B)"]
        NK["byte[] nodeKind (1 B)"]
        NC["int[] nameCode (4 B)"]
        SE["int[] subtreeEnd (4 B)"]
        TO["int[] textOffset (4 B, N+1)"]
    end

    subgraph TextAndNs["Text, Namespaces & Positions"]
        TB["char[] textBuffer + CharSequenceSlice"]
        CD["BitSet cdataNodes"]
        NS["nsDeclStart[], nsDeclCount[],\nnsPrefixCodes[], nsUriCodes[]"]
        VNS["Lazy Virtual NS:\nVIRTUAL_NS_BIT = 0x4000_0000"]
        LOC["Optional: lineNumbers[], columnNumbers[]"]
    end

    ID["nodeId (int 0..N-1)"] --> Topology
    TO --> TB
```

### Exact Memory and Navigation Mechanics
1. **Topology Arrays (~25 B/node):**
   - `parent[N]`, `prevSibling[N]`, `firstAttribute[N]`, `nameCode[N]`, `subtreeEnd[N]` (each `int`, $5 \times 4 = 20\text{ B}$), `textOffset[N + 1]` (`int`, $4\text{ B}$), and `nodeKind[N]` (`byte`, $1\text{ B}$, constants in `NodeKind`: `DOCUMENT=0`, `ELEMENT=1`, `ATTRIBUTE=2`, `TEXT=3`, `COMMENT=4`, `PROCESSING_INSTRUCTION=5`, `NAMESPACE=6`). Total overhead is exactly $25 \cdot N + 4\text{ bytes}$ (verified by [`NodeStoreMemoryBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java)).
2. **$O(1)$ Subtree Skipping (`getNextSibling`):**
   - `subtreeEnd[nodeId]` holds the highest descendant ID in the subtree (for leaves/attributes, `nodeId` itself).
   - `getNextSibling(nodeId)` computes `cand = subtreeEnd[nodeId] + 1` and merely checks `cand < nodeCount && parent[cand] == parent[nodeId] && nodeKind[cand] != NodeKind.ATTRIBUTE`. An arbitrarily deep subtree is thus skipped in **constant time**.
3. **Inline Attribute Storage:**
   - Attributes of an element lie immediately after `elemId` (`elemId + 1, ...`) with `parent[attrId] = elemId`, `nodeKind[attrId] = NodeKind.ATTRIBUTE`, and `subtreeEnd[attrId] = attrId`.
   - `firstAttribute[elemId]` points to the first attribute (or `-1`); `getNextAttribute(attrId)` simply increments by `1` while `parent` and `NodeKind.ATTRIBUTE` match. `getFirstChild(elemId)` linearly skips this compact attribute band to the first non-attribute.
4. **Zero-Copy Text Storage & Off-Heap FFM Tier:**
   - In heap mode, all text/attribute/comment characters reside contiguously in `char[] textBuffer` and are exposed via [`CharSequenceSlice`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/CharSequenceSlice.java) without copying to a `String`.
   - If a document exceeds `dagny.nodestore.offheap.thresholdBytes` (default `10 MB`) during loading, [`AdaptiveNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java) transparently switches to [`MemorySegmentNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStoreBuilder.java) and packs all topology columns and the text buffer via [`OffHeapLayout`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/OffHeapLayout.java) into a native `java.lang.foreign.MemorySegment` (`OffHeapCharSequenceSlice`, `OffHeapMetadataHelper`). The `Arena` is deterministically released at transformation end via [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java) (with a `Cleaner` safety net for long-lived/shared stores).
5. **Lazy Virtual Namespace Nodes (`VIRTUAL_NS_BIT`) & $O(N)$ Declaration Iteration:**
   - The document stores only **explicit** `xmlns` declarations per node via `nsDeclStart`, `nsDeclCount`, `nsPrefixCodes`, `nsUriCodes` (>85% heap savings compared to `Map<Integer, Map<String, String>>`); `NodeStore.forEachDeclaredNamespace(...)` enables $O(N)$ serialization/copying with zero allocations.
   - Only when accessing the `namespace::` axis does [`VirtualNamespaceCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/VirtualNamespaceCache.java) (using `ReentrantLock` instead of `synchronized`) materialize the in-scope namespaces along `parent[curr]`, add implicit `xml`, filter out undeclarations (`URI_NONE`), and assign virtual IDs of the form `0x4000_0000 | nsIndex` (`VIRTUAL_NS_BIT`).

---

## 8.2 Two-Tier `NamePool` & Bit Layouts

[`NamePool`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java) translates QNames `(prefix, uri, localName)` into compact integer codes:

| Tier / Range | Encoding / Bounds | Purpose |
| :--- | :--- | :--- |
| **Tier 1: System Pool** | `nameCode < 1024` (`DYNAMIC_BASE = 1024`) | Predefined constants for HTML5 (`1..28`), standard attributes (`50..57`), XSLT (`100..120`), XSD types (`200..211`), standard URIs (`0..8`), and prefixes (`0..5`). |
| **Tier 2: Dynamic Pool** | `nameCode >= 1024` | Runtime-registered QNames via `AtomicInteger` + `ConcurrentHashMap` + growing `volatile QNameEntry[]` arrays for $O(1)$ array lookup by index. |
| **Child Overlay (`createChildPool()`)** | `parent*Bound` limits | Snapshot of current parent bounds (`parentUriBound`, `parentPrefixBound`, `parentLocalNameBound`, `parentDynamicBound`). Known codes `< bound` are read lock-free from the parent; new names stay isolated in the child pool. |

### Bit Masking of `fingerprint` and `packKey`
- **32-Bit `fingerprint`** (`QNameEntry.fingerprint()` / `NamePool.findFingerprint`):
  ```text
  Bit 31                   20 19                              0
  +--------------------------+---------------------------------+
  |   uriCode (12 Bit)       |     localNameCode (20 Bit)      |
  +--------------------------+---------------------------------+
  Formula: (uriCode << 20) | (localNameCode & 0xFFFFF)
  Bounds:  MAX_URI_CODE = 0xFFF (4,095), MAX_LOCAL_NAME_CODE = 0xFFFFF (1,048,575)
  ```
  The fingerprint abstracts away the prefix and enables direct `int` comparisons as well as switch dispatch on name equality according to XML namespace semantics.
- **64-Bit `packKey`** (key for `qNameToCode`):
  `(((long) prefixCode) << 42) | (((long) uriCode) << 24) | (localNameCode & 0xFFFFFFL)` — additionally distinguishes the prefix for lossless serialization.

---

## 8.3 XDM 3.1 Type System & Data Structures

Package `de.lyca.dagny.runtime.xdm` models the **XQuery/XPath Data Model (XDM 3.1)** and works closely with `de.lyca.dagny.runtime.type`:

```mermaid
classDiagram
    class Sequence {
        <<interface>>
        +size() int
        +head() Item
        +itemAt(int) Item
        +iterate() SequenceIterator
    }
    class Item {
        <<interface>>
    }
    class XdmNode {
        <<interface>>
    }
    class NodeItem
    class StreamedNodeItem
    class AtomicItem
    class NumericItem {
        <<sealed>>
    }
    class IntegerItem {
        <<sealed>>
    }
    class FunctionItem {
        <<interface>>
        +invoke(args, callContext) Sequence
        +arity() int
    }
    class MapItem
    class ArrayItem

    Sequence <|-- Item
    Sequence <|-- EmptySequence
    Sequence <|-- ArraySequence
    Sequence <|-- RangeSequence
    Sequence <|-- CompositeSequence
    Sequence <|-- NodeSequence
    Item <|-- XdmNode
    Item <|-- AtomicItem
    Item <|-- FunctionItem
    XdmNode <|.. NodeItem
    XdmNode <|.. StreamedNodeItem
    AtomicItem <|-- NumericItem
    NumericItem <|-- IntegerItem
    NumericItem <|-- DecimalValue
    NumericItem <|-- FloatValue
    NumericItem <|-- DoubleValue
    IntegerItem <|-- IntegerValue
    IntegerItem <|-- BigIntegerValue
    FunctionItem <|.. MapItem
    FunctionItem <|.. ArrayItem
```

- **Persistent Collections & Primitive Key Indices:**
  - [`MapItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java) implements `FunctionItem` (arity 1) via a sealed persistent **32-way Hash Array Mapped Trie (HAMT)** (`sealed interface MapHamtNode`: `EmptyNode`, `LeafNode`, `BitmapNode` with 5-bit partitioning, `CollisionNode`) including allocation-free numeric hashing and non-materializing `equals`/`hashCode`. Key comparisons use `ItemKey` with exact `op:same-key` semantics (including NaN, ±0.0, cross-numeric-type equality, and timezone distinction).
  - [`ArrayItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java) implements `FunctionItem` (arity 1) with 1-based indexing (`FOAY0001` bounds checking) backed by a persistent **32-way bitmapped vector trie** ([`PersistentSequenceVector`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/PersistentSequenceVector.java)), so `array:append`, `array:put`, and `array:subarray` run in $O(\log_{32} N)$ instead of $O(N)$.
  - Unified key and node indices use [`XdmKeyIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java) on primitive `IntObjectHashMap` (`fn:distinct-values`, `xsl:for-each-group`, `xsl:key`) as well as lazy iterative [`DocumentKeyIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java) / [`DocumentIdIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java) with primitive `IntBucket`s and canonical `NodeSequence.ofCanonical(...)`.
- **SequenceType Matching & Function Coercion:**
  - [`SequenceType`](../../runtime/src/main/java/de/lyca/dagny/runtime/type/SequenceType.java) pairs `ItemType` (`AnyItemType`, `AtomicItemType`, `ElementTest`, `AttributeTest`, `DocumentTest`, `MapTest`, `ArrayTest`, `FunctionTest`, `TypedFunctionTest`, …) with `Occurrence` (`EMPTY`, `EXACTLY_ONE`, `ZERO_OR_ONE`, `ZERO_OR_MORE`, `ONE_OR_MORE`); all static `SequenceType` and `SingleType` checks are 100% pre-bound at compile time in `XPathTypeBytecodeCompiler`.
  - `TypedFunctionTest.isSubtypeOf(...)` checks **contravariant parameter types** and **covariant return type** per XPath 3.1 §2.5.6; [`XdmCoercion`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java) and [`XsCastHelper`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java) encapsulate EBV (`FORG0006`), atomization (`FOTY0013` for functions), and schema casts (`XPST0080`/`XPST0051`/`FORG0001`).

---

## 8.4 W3C Error Handling & Transactional `xsl:try` / `xsl:catch`

- **Unified Sealed Error Hierarchy:** [`XPathException`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java) (extends `RuntimeException`) is the sole, strictly `sealed` W3C error root and subdivides cleanly into the three `final` subclasses [`StaticError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/StaticError.java) (`XTSE*`/`XPST*`), [`DynamicError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/DynamicError.java) (`XTDE*`/`XPDY*`/`FO*`), and [`TypeError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/TypeError.java) (`XPTY*`/`XTTE*`/`FOTY*`). Every exception carries a [`StructuredQName`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/StructuredQName.java) (automatic mapping of 8-character codes into `http://www.w3.org/2005/xqt-errors`), a lazily resolved `SourceLocation` (via multi-module [`SourceLocationResolver`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/SourceLocationResolver.java) + `LineNumberTable`/`StackWalker`), an optional `Sequence errorObject`, and the `catchable` flag. [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) automatically enforces that no `XPTY*`/`XTTE*`/`XPST*`/`XTSE*` codes are thrown as `DynamicError`.
- **Transactional `xsl:try`/`xsl:catch` Semantics:** [`TryScopeManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java) and [`TryScope`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScope.java) guarantee atomic output and stack consistency:
  1. **Entry (`enterTryScope`):** When `rollback-output="yes"`, a `CaptureSerializer` buffer is interposed; additionally `Controller.captureStackSnapshot()` saves the exact depths of all `ControllerExecutionStacks` and the current `contentMutationCount` of the target serializer.
  2. **Commit (`commitTryScope`):** Flushes buffered output into the outer serializer and propagates opened `xsl:result-document` URIs to enclosing `TryScope`s.
  3. **Rollback (`rollbackTryScope`):** If `rollback-output="no"` is set yet content has already been written (`contentMutationCount > snapshot`), **`XTDE3530`** is raised per specification. Otherwise `restoreStackSnapshot(...)` resets all execution stacks, discards opened result documents via `ResultDocumentHandler.discardResultDocument(href)`, and binds `$err:code`, `$err:description`, `$err:value`, `$err:line-number`, `$err:column-number`, and `$err:module` for the `xsl:catch` block.

---

## 8.5 Static Streamability Analysis (Posture & Sweep)

Before bytecode generation, package `de.lyca.dagny.compiler.streaming` evaluates every expression in a streamable context using `StreamabilityType(StreamingPosture posture, StreamingSweep sweep)`:

```mermaid
flowchart LR
    Expr["XPath Expression / XSLT Instruction"] --> Checker["StreamabilityChecker"]
    Checker --> XPathAnalyzer["XPathStreamabilityAnalyzer\n(W3C §19.8.8)"]
    Checker --> FnAnalyzer["FunctionStreamabilityAnalyzer\n(absorbing, inspection, filter,\nshallow/deep-descent, ascent)"]
    XPathAnalyzer --> Posture["StreamingPosture (sealed)\nGrounded | Striding | Crawling\n| Climbing | Roaming"]
    XPathAnalyzer --> Sweep["StreamingSweep (sealed)\nMotionless | Consuming | FreeRanging"]
    Posture --> Decision{"Allowed in\nstreamable='yes'?"}
    Sweep --> Decision
    Decision -- "Roaming or FreeRanging" --> Error["XTSE3430 (Static Error)\nor streamingFallback"]
    Decision -- "conformant" --> Codegen["Bytecode / StreamingPathNavigator"]
```

- **Postures (node position relative to the stream):**
  - `Grounded`: Atomic values, maps/arrays, strings, or explicitly materialized copies (`fn:copy-of`, `fn:snapshot`) — freely reusable.
  - `Striding`: Disjoint sibling nodes in document order (`child::item`) — forward-streamable.
  - `Crawling`: Potentially overlapping subtrees (`descendant::item`) — allowed only under motionless or controlled aggregation rules (`count()`, `exists()`).
  - `Climbing`: Ancestor/attribute accesses (`ancestor::*`, `@id`) — motionless only, without accessing children of following siblings.
  - `Roaming`: Non-streamable combination (e.g., multiple positions/reverse axes on consumed nodes) → together with `FreeRanging`, triggers **`XTSE3430`**.
- **Sweeps (movement behavior in the input stream):**
  - `Motionless`: Consumes no further events from the forward cursor (e.g., `@attr`, `name()`, `ancestor::*/@id`).
  - `Consuming`: Advances strictly once forward through the stream (e.g., `child::*`, `xsl:apply-templates`, `xsl:value-of select="."`).
  - `FreeRanging`: Would require multiple passes or backward navigation over stream contents → disallowed in streaming (`XTSE3430`).

---

## 8.6 XML Security & Network Hardening (`XmlSecurityPolicy` & `SafeHttpLoader`)

All external and internal XML, stylesheet, text, JSON, and streaming loading operations pass through a unified, immutable security policy:

- **[`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java):** Encapsulates `accessExternalDtd`, `accessExternalStylesheet`, `accessExternalResources`, `maxEntityCount`, `maxEntityDepth`, and `maxAttributeSize`. Two predefined profiles — `DEFAULT` (`10_000` entities / depth `64`) and `STRICT_SECURE` (`1_000` / `16`, external DTDs/stylesheets/resources blocked, activated by `XMLConstants.FEATURE_SECURE_PROCESSING = true`) — consistently govern `XmlTreeLoader`, `StreamingSourceRuntime`, `SourceDocumentLoader`, `UnparsedTextRuntime`, `SerializationParameterParser`, `DagnyXPathInputResolver`, `ModuleReader`, `ModuleIncludeHelper`, and `TransformFunctionRuntime`.
- **[`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java):** Caches immutable, thread-safe `WstxInputFactory` instances per `(Mode, XmlSecurityPolicy)` (hard-capped at 64 custom policies) and configures `DtdMetadata.createDtdResolver(policy)` against XXE and Billion Laughs attacks.
- **[`SafeHttpLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java):** Replaces all raw `URL.openStream()` calls (0 direct calls in production code) with controlled HTTP/HTTPS loading enforcing explicit connect/read timeouts, a maximum of 5 redirects, and per-hop protocol validation against the active `XmlSecurityPolicy`.

---

## 8.7 Zero-Allocation Hot Paths, Iterative Traversals & Bounded Caches

- **Zero-Alloc Serialization:** [`XmlTextEscaper`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java), `JsonSerializationSupport`, and `HtmlSerializationSupport` write unchanged character spans in bulk rather than character-by-character, and replace `Map<Integer, String>` lookups for `xsl:character-map` with [`CharMapTable`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/CharMapTable.java) (128-bit ASCII bitmask + open addressing). `XmlNamespaceTracker` and `CaptureNamespaceStack` use flat primitive/array stacks; `DomResultWriter` uses copy-on-write for namespace scoping.
- **Linear Algorithms & Zero-Sort Paths:** UCA substring search runs in $O(N+M)$ via KMP ([`UcaSubstringMatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaSubstringMatcher.java), `UcaCollationUnits`, `UcaNumericRunMatcher`) and a lock-free `ByteList` in `UcaCollationKeyBuilder`; monotonic axes in `PathRuntimeHelper` and `AxisNavigator.select` skip sorting and deduplication.
- **Iterative, Stack-Safe Tree Traversals:** `NodeDeepEqual`, `AccumulatorRuntime` (with dense `Sequence[]`), `CopyNodeStoreHelper`, `RuntimeCopyAndAttributeHelper`, `NodeCopyAndSnapshotFunctions`, `DocumentKeyIndex`, `DocumentIdIndex`, `JsonParser`, `JsonToXmlConverter` (directly onto `FlatNodeStoreBuilder` without XML re-parsing), `XmlToJsonConverter`, and `DomResultWriter` operate completely iteratively without call-stack growth proportional to tree depth.
- **Bounded Static Caches:** All global caches have hard upper bounds and are free of `synchronized`: `WoodstoxFactoryCache` (≤ 64), [`XPathRegexCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexCache.java) (≤ 512 with lock-free generation rotation, shared across `fn:matches`/`replace`/`tokenize`/`analyze-string` and `xsl:analyze-string`), and `CollationRegistry.DYNAMIC_CACHE` (≤ 1024).

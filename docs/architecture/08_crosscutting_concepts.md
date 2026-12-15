<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 8. Querschnittliche Konzepte

Dieses Kapitel dokumentiert die übergreifenden technischen Konzepte, die `:runtime` und `:compiler` durchziehen.

---

## 8.1 Struct-of-Arrays-(SoA)-Speicherlayout (`FlatNodeStore` & Off-Heap `MemorySegmentNodeStore`)

[`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) und sein natives Off-Heap-Pendant [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) ersetzen den klassischen Objektgraphen eines DOM durch parallele, in Dokumentordnung indizierte Primitiv-Spalten (`nodeId` von `0` bis `nodeCount - 1`, `NULL_NODE = -1`):

```mermaid
flowchart LR
    subgraph Topology["Topologie & Metadaten (25 B/Knoten)"]
        P["int[] parent (4 B)"]
        PS["int[] prevSibling (4 B)"]
        FA["int[] firstAttribute (4 B)"]
        NK["byte[] nodeKind (1 B)"]
        NC["int[] nameCode (4 B)"]
        SE["int[] subtreeEnd (4 B)"]
        TO["int[] textOffset (4 B, N+1)"]
    end

    subgraph TextAndNs["Text, Namespaces & Positionen"]
        TB["char[] textBuffer + CharSequenceSlice"]
        CD["BitSet cdataNodes"]
        NS["nsDeclStart[], nsDeclCount[],\nnsPrefixCodes[], nsUriCodes[]"]
        VNS["Lazy Virtual NS:\nVIRTUAL_NS_BIT = 0x4000_0000"]
        LOC["Optional: lineNumbers[], columnNumbers[]"]
    end

    ID["nodeId (int 0..N-1)"] --> Topology
    TO --> TB
```

### Exakte Speicher- und Navigationsmechanik
1. **Topologie-Arrays (~25 B/Knoten):**
   - `parent[N]`, `prevSibling[N]`, `firstAttribute[N]`, `nameCode[N]`, `subtreeEnd[N]` (je `int`, $5 \times 4 = 20\text{ B}$), `textOffset[N + 1]` (`int`, $4\text{ B}$) sowie `nodeKind[N]` (`byte`, $1\text{ B}$, Konstanten in `NodeKind`: `DOCUMENT=0`, `ELEMENT=1`, `ATTRIBUTE=2`, `TEXT=3`, `COMMENT=4`, `PROCESSING_INSTRUCTION=5`, `NAMESPACE=6`). Gesamtaufwand exakt $25 \cdot N + 4\text{ Bytes}$ (verifiziert durch [`NodeStoreMemoryBenchmark`](../../test-harness/src/main/java/de/lyca/dagny/benchmark/NodeStoreMemoryBenchmark.java)).
2. **$O(1)$-Subtree-Skipping (`getNextSibling`):**
   - `subtreeEnd[nodeId]` enthält die höchste Nachkommen-ID im Teilbaum (bei Blättern/Attributen `nodeId` selbst).
   - `getNextSibling(nodeId)` berechnet `cand = subtreeEnd[nodeId] + 1` und prüft lediglich `cand < nodeCount && parent[cand] == parent[nodeId] && nodeKind[cand] != NodeKind.ATTRIBUTE`. Ein beliebig tiefer Teilbaum wird so in **konstanter Zeit** übersprungen.
3. **Inline-Attributspeicherung:**
   - Attribute eines Elements liegen unmittelbar hinter `elemId` (`elemId + 1, ...`) mit `parent[attrId] = elemId`, `nodeKind[attrId] = NodeKind.ATTRIBUTE` und `subtreeEnd[attrId] = attrId`.
   - `firstAttribute[elemId]` zeigt auf das erste Attribut (oder `-1`); `getNextAttribute(attrId)` inkrementiert schlicht um `1`, solange `parent` und `NodeKind.ATTRIBUTE` übereinstimmen. `getFirstChild(elemId)` überspringt dieses kompakte Attributband linear bis zum ersten Nicht-Attribut.
4. **Zero-Copy-Textspeicherung & Off-Heap FFM-Tier:**
   - Im Heap-Modus stehen alle Text-/Attribut-/Kommentar-Zeichen lückenlos in `char[] textBuffer` und werden über [`CharSequenceSlice`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/CharSequenceSlice.java) ohne `String`-Kopie exponiert.
   - Überschreitet ein Dokument beim Laden `dagny.nodestore.offheap.thresholdBytes` (Default `10 MB`), schaltet [`AdaptiveNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/AdaptiveNodeStoreBuilder.java) transparent auf [`MemorySegmentNodeStoreBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStoreBuilder.java) um und packt alle Topologie-Spalten und den Textpuffer über [`OffHeapLayout`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/OffHeapLayout.java) in ein natives `java.lang.foreign.MemorySegment` (`OffHeapCharSequenceSlice`, `OffHeapMetadataHelper`). Die `Arena` wird am Ende der Transformation deterministisch über [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java) (mit `Cleaner`-Sicherheitsnetz für langlebige/geteilte Stores) freigegeben.
5. **Lazy Virtual Namespace Nodes (`VIRTUAL_NS_BIT`) & $O(N)$-Deklarations-Iteration:**
   - Im Dokument werden ausschließlich **explizite** `xmlns`-Deklarationen pro Knoten über `nsDeclStart`, `nsDeclCount`, `nsPrefixCodes`, `nsUriCodes` gespeichert (>85 % Heap-Ersparnis gegenüber `Map<Integer, Map<String, String>>`); `NodeStore.forEachDeclaredNamespace(...)` ermöglicht $O(N)$-Serialisierung/Kopieren ohne Allokation.
   - Erst beim Zugriff auf die `namespace::`-Achse materialisiert [`VirtualNamespaceCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/VirtualNamespaceCache.java) (über `ReentrantLock` statt `synchronized`) die in-scope-Namespaces entlang `parent[curr]`, ergänzt implizites `xml`, filtert Undeclarationen (`URI_NONE`) heraus und vergibt virtuelle IDs der Form `0x4000_0000 | nsIndex` (`VIRTUAL_NS_BIT`).

---

## 8.2 Two-Tier `NamePool` & Bitlayouts

[`NamePool`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java) übersetzt QNames `(prefix, uri, localName)` in kompakte Integer-Codes:

| Ebene / Bereich | Kodierung / Grenzen | Zweck |
| :--- | :--- | :--- |
| **Tier 1: System-Pool** | `nameCode < 1024` (`DYNAMIC_BASE = 1024`) | Vordefinierte Konstanten für HTML5 (`1..28`), Standard-Attribute (`50..57`), XSLT (`100..120`), XSD-Typen (`200..211`), Standard-URIs (`0..8`) und Präfixe (`0..5`). |
| **Tier 2: Dynamic Pool** | `nameCode >= 1024` | Laufzeit-registrierte QNames via `AtomicInteger` + `ConcurrentHashMap` + wachsende `volatile QNameEntry[]`-Arrays für $O(1)$-Array-Lookup per Index. |
| **Child-Overlay (`createChildPool()`)** | `parent*Bound`-Schranken | Snapshot der aktuellen Eltern-Grenzen (`parentUriBound`, `parentPrefixBound`, `parentLocalNameBound`, `parentDynamicBound`). Bekannte Codes `< bound` werden lock-frei vom Parent gelesen; neue Namen bleiben isoliert im Child-Pool. |

### Bit-Maskierung von `fingerprint` und `packKey`
- **32-Bit `fingerprint`** (`QNameEntry.fingerprint()` / `NamePool.findFingerprint`):
  ```text
  Bit 31                   20 19                              0
  +--------------------------+---------------------------------+
  |   uriCode (12 Bit)       |     localNameCode (20 Bit)      |
  +--------------------------+---------------------------------+
  Formel: (uriCode << 20) | (localNameCode & 0xFFFFF)
  Grenzen: MAX_URI_CODE = 0xFFF (4.095), MAX_LOCAL_NAME_CODE = 0xFFFFF (1.048.575)
  ```
  Der Fingerprint abstrahiert vom Präfix und ermöglicht direkte `int`-Vergleiche sowie Switch-Dispatch bei Namensgleichheit nach XML-Namespace-Semantik.
- **64-Bit `packKey`** (Schlüssel für `qNameToCode`):
  `(((long) prefixCode) << 42) | (((long) uriCode) << 24) | (localNameCode & 0xFFFFFFL)` — unterscheidet zusätzlich das Präfix bei verlustfreier Serialisierung.

---

## 8.3 XDM-3.1-Typsystem & Datenstrukturen

Das Paket `de.lyca.dagny.runtime.xdm` bildet das **XQuery/XPath Data Model (XDM 3.1)** ab und arbeitet eng mit `de.lyca.dagny.runtime.type` zusammen:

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

- **Persistente Collections & Primitive Schlüsselindizes:**
  - [`MapItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java) implementiert `FunctionItem` (Arity 1) über einen versiegelten persistenten **32-Way Hash Array Mapped Trie (HAMT)** (`sealed interface MapHamtNode`: `EmptyNode`, `LeafNode`, `BitmapNode` mit 5-Bit-Partitionierung, `CollisionNode`) inkl. allokationsfreiem numerischem Hashing und nicht-materialisierendem `equals`/`hashCode`. Schlüsselvergleiche nutzen `ItemKey` mit exakter `op:same-key`-Semantik (inkl. NaN, ±0.0, numerischer Typübergreifung und Zeitzonen-Unterscheidung).
  - [`ArrayItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java) implementiert `FunctionItem` (Arity 1) mit 1-basierter Indizierung (`FOAY0001`-Grenzenprüfung) auf Basis eines persistenten **32-Way Bitmapped Vector Trie** ([`PersistentSequenceVector`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/PersistentSequenceVector.java)), sodass `array:append`, `array:put` und `array:subarray` in $O(\log_{32} N)$ statt $O(N)$ arbeiten.
  - Einheitliche Schlüssel- und Knotenindizes nutzen [`XdmKeyIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java) auf primitiver `IntObjectHashMap` (`fn:distinct-values`, `xsl:for-each-group`, `xsl:key`) sowie lazy iterative [`DocumentKeyIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java) / [`DocumentIdIndex`](../../runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java) mit primitiven `IntBucket`s und kanonischer `NodeSequence.ofCanonical(...)`.
- **Sequence-Type-Matching & Function-Coercion:**
  - [`SequenceType`](../../runtime/src/main/java/de/lyca/dagny/runtime/type/SequenceType.java) paart `ItemType` (`AnyItemType`, `AtomicItemType`, `ElementTest`, `AttributeTest`, `DocumentTest`, `MapTest`, `ArrayTest`, `FunctionTest`, `TypedFunctionTest`, …) mit `Occurrence` (`EMPTY`, `EXACTLY_ONE`, `ZERO_OR_ONE`, `ZERO_OR_MORE`, `ONE_OR_MORE`); alle statischen `SequenceType`- und `SingleType`-Checks werden in `XPathTypeBytecodeCompiler` zu 100 % zur Compile-Zeit vorgebunden.
  - `TypedFunctionTest.isSubtypeOf(...)` prüft **kontravariante Parametertypen** und **kovarianten Rückgabetyp** gemäß XPath 3.1 §2.5.6; [`XdmCoercion`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java) und [`XsCastHelper`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java) kapseln EBV (`FORG0006`), Atomisierung (`FOTY0013` für Funktionen) und Schema-Casts (`XPST0080`/`XPST0051`/`FORG0001`).

---

## 8.4 W3C-Fehlerbehandlung & Transaktionales `xsl:try` / `xsl:catch`

- **Einheitliche versiegelte Fehlerhierarchie:** [`XPathException`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java) (erweitert `RuntimeException`) ist die alleinige, strikt `sealed` W3C-Fehlerwurzel und unterteilt exakt in die drei `final`-Subklassen [`StaticError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/StaticError.java) (`XTSE*`/`XPST*`), [`DynamicError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/DynamicError.java) (`XTDE*`/`XPDY*`/`FO*`) und [`TypeError`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/TypeError.java) (`XPTY*`/`XTTE*`/`FOTY*`). Jede Exception trägt einen [`StructuredQName`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/StructuredQName.java) (automatische Zuordnung 8-stelliger Codes in `http://www.w3.org/2005/xqt-errors`), eine lazy aufgelöste `SourceLocation` (via Multi-Modul-[`SourceLocationResolver`](../../runtime/src/main/java/de/lyca/dagny/runtime/error/SourceLocationResolver.java) + `LineNumberTable`/`StackWalker`), ein optionales `Sequence errorObject` sowie das Flag `catchable`. [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) erzwingt automatisiert, dass keine `XPTY*`/`XTTE*`/`XPST*`/`XTSE*`-Codes als `DynamicError` geworfen werden.
- **Transaktionale `xsl:try`/`xsl:catch`-Semantik:** [`TryScopeManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java) und [`TryScope`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScope.java) garantieren atomare Output- und Stack-Konsistenz:
  1. **Eintritt (`enterTryScope`):** Bei `rollback-output="yes"` wird ein `CaptureSerializer`-Puffer vorgeschaltet; zusätzlich sichert `Controller.captureStackSnapshot()` die exakten Tiefen aller `ControllerExecutionStacks` und den aktuellen `contentMutationCount` des Ziel-Serializers.
  2. **Commit (`commitTryScope`):** Überträgt gepufferte Ausgaben in den äußeren Serializer und propagiert geöffnete `xsl:result-document`-URIs an umschließende `TryScope`s.
  3. **Rollback (`rollbackTryScope`):** Wenn `rollback-output="no"` gesetzt ist, aber bereits Inhalt geschrieben wurde (`contentMutationCount > snapshot`), wird spezifikationsgemäß **`XTDE3530`** ausgelöst. Andernfalls setzt `restoreStackSnapshot(...)` alle Ausführungsstacks zurück, verwirft geöffnete Result-Documents über `ResultDocumentHandler.discardResultDocument(href)` und bindet `$err:code`, `$err:description`, `$err:value`, `$err:line-number`, `$err:column-number` und `$err:module` für den `xsl:catch`-Block.

---

## 8.5 Statische Streamability-Analyse (Posture & Sweep)

Das Paket `de.lyca.dagny.compiler.streaming` bewertet vor der Bytecode-Generierung jeden Ausdruck in einem streamfähigen Kontext mittels `StreamabilityType(StreamingPosture posture, StreamingSweep sweep)`:

```mermaid
flowchart LR
    Expr["XPath-Ausdruck / XSLT-Instruktion"] --> Checker["StreamabilityChecker"]
    Checker --> XPathAnalyzer["XPathStreamabilityAnalyzer\n(W3C §19.8.8)"]
    Checker --> FnAnalyzer["FunctionStreamabilityAnalyzer\n(absorbing, inspection, filter,\nshallow/deep-descent, ascent)"]
    XPathAnalyzer --> Posture["StreamingPosture (sealed)\nGrounded | Striding | Crawling\n| Climbing | Roaming"]
    XPathAnalyzer --> Sweep["StreamingSweep (sealed)\nMotionless | Consuming | FreeRanging"]
    Posture --> Decision{"Erlaubt in\nstreamable='yes'?"}
    Sweep --> Decision
    Decision -- "Roaming oder FreeRanging" --> Error["XTSE3430 (Static Error)\noder streamingFallback"]
    Decision -- "konform" --> Codegen["Bytecode / StreamingPathNavigator"]
```

- **Postures (Knotenlage relativ zum Stream):**
  - `Grounded`: Atomare Werte, Maps/Arrays, Strings oder explizit materialisierte Kopien (`fn:copy-of`, `fn:snapshot`) — beliebig wiederverwendbar.
  - `Striding`: Disjunkte Geschwister-Knoten in Dokumentordnung (`child::item`) — vorwärts streambar.
  - `Crawling`: Potenziell überlappende Teilbäume (`descendant::item`) — nur unter Motionless- oder kontrollierten Aggregationsregeln (`count()`, `exists()`) zulässig.
  - `Climbing`: Vorfahren-/Attribut-Zugriffe (`ancestor::*`, `@id`) — nur Motionless ohne Zugriff auf Kinder nachfolgender Geschwister.
  - `Roaming`: Nicht-streamfähige Kombination (z. B. mehrfache Positionen/Rückwärtsachsen auf konsumierten Knoten) → führt zusammen mit `FreeRanging` zu **`XTSE3430`**.
- **Sweeps (Bewegungsverhalten im Eingabestream):**
  - `Motionless`: Verbraucht keine weiteren Events des Vorwärts-Cursors (z. B. `@attr`, `name()`, `ancestor::*/@id`).
  - `Consuming`: Schreitet genau einmal vorwärts durch den Stream (z. B. `child::*`, `xsl:apply-templates`, `xsl:value-of select="."`).
  - `FreeRanging`: Würde mehrfache Durchläufe oder Rückwärtsnavigation über Stream-Inhalte verlangen → im Streaming unzulässig (`XTSE3430`).

---

## 8.6 XML-Sicherheit & Netzwerk-Härtung (`XmlSecurityPolicy` & `SafeHttpLoader`)

Sämtliche externen und internen XML-, Stylesheet-, Text-, JSON- und Streaming-Ladevorgänge laufen durch eine einheitliche, unveränderliche Sicherheits-Policy:

- **[`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java):** Kapselt `accessExternalDtd`, `accessExternalStylesheet`, `accessExternalResources`, `maxEntityCount`, `maxEntityDepth` und `maxAttributeSize`. Zwei vordefinierte Profile — `DEFAULT` (`10_000` Entities / Tiefe `64`) und `STRICT_SECURE` (`1_000` / `16`, externe DTDs/Stylesheets/Ressourcen gesperrt, aktiviert durch `XMLConstants.FEATURE_SECURE_PROCESSING = true`) — steuern konsistent `XmlTreeLoader`, `StreamingSourceRuntime`, `SourceDocumentLoader`, `UnparsedTextRuntime`, `SerializationParameterParser`, `DagnyXPathInputResolver`, `ModuleReader`, `ModuleIncludeHelper` und `TransformFunctionRuntime`.
- **[`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java):** Cacht unveränderliche, thread-sichere `WstxInputFactory`-Instanzen je `(Mode, XmlSecurityPolicy)` (hart begrenzt auf 64 Custom-Policies) und konfiguriert `DtdMetadata.createDtdResolver(policy)` gegen XXE- und Billion-Laughs-Angriffe.
- **[`SafeHttpLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java):** Ersetzt sämtliche rohen `URL.openStream()`-Aufrufe (0 direkte Aufrufe im Produktionscode) durch kontrolliertes HTTP/HTTPS-Laden mit expliziten Connect-/Read-Timeouts, maximal 5 Redirects und Per-Hop-Protokollprüfung gegen die aktive `XmlSecurityPolicy`.

---

## 8.7 Zero-Allocation-Hot-Paths, Iterative Traversierungen & Begrenzte Caches

- **Zero-Alloc Serialisierung:** [`XmlTextEscaper`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlTextEscaper.java), `JsonSerializationSupport` und `HtmlSerializationSupport` schreiben unveränderte Zeichenspannen im Block statt zeichenweise und ersetzen `Map<Integer, String>`-Lookups bei `xsl:character-map` durch [`CharMapTable`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/CharMapTable.java) (128-Bit-ASCII-Bitmaske + offene Adressierung). `XmlNamespaceTracker` und `CaptureNamespaceStack` nutzen flache Primitiv-/Array-Stacks; `DomResultWriter` nutzt Copy-on-Write für Namespace-Scoping.
- **Lineare Algorithmen & Zero-Sort-Pfade:** UCA-Substring-Suche läuft in $O(N+M)$ über KMP ([`UcaSubstringMatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaSubstringMatcher.java), `UcaCollationUnits`, `UcaNumericRunMatcher`) und lock-freier `ByteList` in `UcaCollationKeyBuilder`; monotone Achsen in `PathRuntimeHelper` und `AxisNavigator.select` überspringen Sortierung und Deduplizierung.
- **Iterative, stack-sichere Baumtraversierungen:** `NodeDeepEqual`, `AccumulatorRuntime` (mit dichtem `Sequence[]`), `CopyNodeStoreHelper`, `RuntimeCopyAndAttributeHelper`, `NodeCopyAndSnapshotFunctions`, `DocumentKeyIndex`, `DocumentIdIndex`, `JsonParser`, `JsonToXmlConverter` (direkt auf `FlatNodeStoreBuilder` ohne XML-Re-Parsing), `XmlToJsonConverter` und `DomResultWriter` arbeiten vollständig iterativ ohne Call-Stack-Wachstum proportional zur Baumtiefe.
- **Begrenzte statische Caches:** Alle globalen Caches besitzen feste Obergrenzen und sind frei von `synchronized`: `WoodstoxFactoryCache` (≤ 64), [`XPathRegexCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/regex/XPathRegexCache.java) (≤ 512 mit lock-freier Generationsrotation, gemeinsam genutzt von `fn:matches`/`replace`/`tokenize`/`analyze-string` und `xsl:analyze-string`) sowie `CollationRegistry.DYNAMIC_CACHE` (≤ 1024).

<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 4. Lösungsstrategie

Die Architektur von Dagný löst das Spannungsfeld zwischen vollständiger W3C-XSLT-3.0-/XPath-3.1-Ausdrucksstärke und maximaler JVM-Effizienz über sechs zentrale Architekturprinzipien.

---

## 4.1 Zusammenfassung der Kernentscheidungen

| Qualitätsziel | Architekturstrategie | Konkrete Umsetzung |
| :--- | :--- | :--- |
| **Speichereffizienz** | **Struct-of-Arrays (SoA) Tree Model** | [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) legt Knoten als Integer-IDs in parallelen Primitiv-Arrays statt als Java-Objektgraph ab; Text liegt in einem zusammenhängenden `char[] textBuffer` mit Zero-Copy-`CharSequenceSlice`. |
| **Zero-Allocation Name-Handling** | **Two-Tier `NamePool` mit Child-Overlay** | [`NamePool`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java) kombiniert vordefinierte System-IDs (`< 1024`), dynamische Dokument-IDs (`>= 1024`), 32-Bit-Fingerprints und isolierte Child-Pools ohne Lock-Contention. |
| **Maximaler Durchsatz** | **Native JEP-484-Bytecode-Synthese & Spezialisierung** | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) übersetzt Templates, Dispatch-Tabellen, Patterns, AVTs, Slot-Variablen und primitive XPath-Ausdrücke (`long`/`double`/`boolean`) direkt in JVM-Bytecode mit Method-Splitting gegen das 64-KB-Limit. |
| **Speicher-Konstanz bei Riesen-XML** | **Statische Streamability-Analyse + StAX-Cursor** | [`StreamabilityChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java) prüft vorab Posture & Sweep; zur Laufzeit traversiert [`StaxStreamCursor`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java) das Dokument im Einmal-Durchlauf ohne vollständige Materialisierung. |
| **Thread-Safety & Loom-Readiness** | **Strikte Zustandstrennung & `ScopedValue`** | Unveränderliches `CompiledStylesheet`/`Executable` getrennt vom pro Transformation erzeugten `Controller`, gebunden über `ScopedValue<Controller>` bei **0 `ThreadLocal`s**. |
| **W3C-Konformität** | **Mehrstufige statische Analyse + Fail-Fast-Typing** | `StaticChecker`, `XPathStaticAnalyzer` (3-Pass: Name/Slot, Type-Inference, Constant-Folding) und ein versiegeltes XDM-3.1-Typsystem mit exakten W3C-Fehler-QNames. |

---

## 4.2 Vertiefung der Schlüsselstrategien

### 1. Struct-of-Arrays `FlatNodeStore` mit $O(1)$-Subtree-Skipping
Ein herkömmliches DOM erzeugt pro XML-Knoten ein schweres Java-Objekt (Objekt-Header, Referenzen auf Parent/Child/Sibling/Attribute/Namespace/String). Dagný adressiert jeden Knoten über einen primitiven `int nodeId` in parallelen Arrays:
- **Topologie in Dokumentordnung:** `parent[]`, `prevSibling[]`, `firstAttribute[]`, `nodeKind[]`, `nameCode[]`, `subtreeEnd[]` belegen zusammen nur **25 Bytes pro Knoten** (verifiziert durch `NodeStoreMemoryBenchmarkTest`).
- **$O(1)$-Subtree-Skipping:** `subtreeEnd[nodeId]` speichert die höchste Nachkommen-ID im Teilbaum. `getNextSibling(nodeId)` springt direkt auf `subtreeEnd[nodeId] + 1` und überspringt beliebig tiefe Teilbäume in konstanter Zeit ohne Rekursion oder Pointer-Chasing.
- **Zero-Copy-Text:** Alle Textinhalte eines Dokuments stehen in einem einzigen `char[] textBuffer`, indiziert über `textOffset[id] .. textOffset[id + 1]`. [`CharSequenceSlice`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/CharSequenceSlice.java) stellt Knotenwerte ohne `String`-Allokation bereit.

### 2. Two-Tier `NamePool` & Fingerprint-Dispatch
- **System-Tier (`< 1024`):** Häufige HTML5-, SVG-, XSLT- und XSD-Namen sowie Standard-URIs (`URI_XML`, `URI_XSLT`, `URI_XML_SCHEMA`, …) besitzen feste Compile-Time-Konstanten.
- **32-Bit-Fingerprint:** `(uriCode << 20) | (localNameCode & 0xFFFFF)` kodiert Namespace-URI (12 Bit) und lokalen Namen (20 Bit) in einem einzigen `int`, sodass Namensvergleiche und Template-Dispatch-Lookups auf einem primitiven `int`-Vergleich bzw. einer primitiven Open-Addressing-Map (`Int2ObjectMap`) beruhen.
- **Child-Overlay (`createChildPool()`):** Kompilierung und Einzeldokument-Ingestion arbeiten auf leichten Child-Pools mit unveränderlichen Eltern-Schranken (`parent*Bound`), wodurch lesende Zugriffe auf bekannte Namen lock-frei bleiben und parallele Transformationen keine globalen Maps kontaminieren.

### 3. JEP-484-Bytecode-Synthese mit Method-Splitting & Primitiv-Spezialisierung
Der [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) erzeugt mittels `ClassFile.of()` pro Stylesheet genau eine **Hidden Class** (`GeneratedStylesheet_<N>`), die mit ihrem [`StylesheetConstantPool`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) über `ClassData` (`ConstantDescs.BSM_CLASS_DATA_AT`) verdrahtet wird:
- **Dispatch-Spezialisierung:** [`TemplateDispatchCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/TemplateDispatchCompiler.java) generiert aus [`RuleBook`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleBook.java) zweistufige `tableswitch`/`lookupswitch`-Verteiler (erst `NodeKind`, dann `NamePool`-Fingerprint), bevor nur noch im seltenen Konflikt-/Prädikat-Fall gezielte `RuleChain`-Prüfungen greifen.
- **Slot-basierte Variablen & Primitiv-Unboxing:** [`XPathStaticAnalyzer`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/XPathStaticAnalyzer.java) löst lexikalische Variablen in `int slotIndex` auf; [`XPathPrimitiveBytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompiler.java) kompiliert Arithmetik, Zähler (`position()`, `last()`, `count()`) und Vergleiche direkt auf JVM-`long`, `double` und `int` (Boolean), ohne `IntegerValue`/`DoubleValue`/`BooleanValue` auf dem Heap zu allozieren.
- **Method-Splitting:** Überschreitet eine Template- oder Funktionseinheit `BytecodeSizeEstimator.MAX_METHOD_BYTE_ESTIMATE` (`8_000`), zerlegt [`InstructionChunker`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java) / [`ChunkManager`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/ChunkManager.java) den Instruktionsbaum in private `chunk_N`-Methoden; Initialisierung und Mode-Validierung werden zusätzlich in 40er-/50er-Batches aufgeteilt.

### 4. Statische W3C-Streamability-Analyse (Posture & Sweep)
Vor der Codegenerierung bewertet [`StreamabilityChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java) gemeinsam mit [`XPathStreamabilityAnalyzer`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/XPathStreamabilityAnalyzer.java) und [`FunctionStreamabilityAnalyzer`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/FunctionStreamabilityAnalyzer.java) jeden Ausdruck und jedes Konstrukt nach dem W3C-XSLT-3.0-Regelwerk (§19) in zwei Dimensionen:
- **Posture:** `Grounded`, `Striding`, `Crawling`, `Climbing`, `Roaming`
- **Sweep:** `Motionless`, `Consuming`, `FreeRanging`

Nicht-streamfähige Muster in `streamable="yes"`-Modi oder `xsl:source-document` werden bereits zur Compile-Zeit mit `XTSE3430` abgewiesen (oder bei aktiviertem `streaming-fallback` kontrolliert auf Baum-Materialisierung umgeleitet).

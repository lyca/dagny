<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 12. Glossar

| Begriff | Definition im Kontext von Dagný |
| :--- | :--- |
| **Accumulator (`xsl:accumulator`)** | Zustandsbehaftete, vorwärts berechnete Regel in XSLT 3.0, die während einer Dokument-Traversierung (`pre`/`post`) Werte sammelt (`fn:accumulator-before`, `fn:accumulator-after`). Implementiert in `AccumulatorRuntime` und `AccumulatorStateManager`. |
| **AVT (Attribute Value Template)** | XSLT-Attributwert mit eingebetteten XPath-Ausdrücken in geschweiften Klammern (`class="item-{@id}"`). Kompiliert durch `AvtBytecodeCompiler` in drei Modi (Literal, Single-Expr, `StringBuilder`). |
| **Basic XSLT 3.0 Processor** | Konformitätsstufe der W3C-XSLT-3.0-Spezifikation ohne Schema-Awareness (`xsl:import-schema`). Dagný erfüllt diese Stufe plus die optionalen Features *Streaming*, *Higher-Order Functions*, *Dynamic Evaluation*, *Backwards Compatibility* und *Namespace Axis* (`xsl:supports-namespace-axis`, Default `"yes"`). |
| **`CharMapTable`** | Allokationsfreie Lookup-Tabelle für `xsl:character-map` im Serializer mit 128-Bit-ASCII-Bitmaske und Open-Addressing-Hashtabelle (ersetzt `Map<Integer, String>`). |
| **`ClassData` (`BSM_CLASS_DATA_AT`)** | JVM-Mechanismus zum Einbetten beliebiger Java-Objekte (hier `StylesheetConstantPool`) direkt in den Konstantenpool einer Hidden Class über `MethodHandles.Lookup.defineHiddenClassWithClassData`, geladen per `ldc` + `DynamicConstantDesc`. |
| **`CompiledStylesheet`** | Unveränderliche, thread-sichere Laufzeit-Repräsentation eines kompilierten Stylesheets (`GeneratedStylesheet_<N>`), die von `BytecodeCompiler` erzeugt wird. |
| **`CompilerServices`** | Entkoppeltes Laufzeit-SPI in `:runtime` (`ServiceLoader` über `META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`), das dynamische Compiler-Dienste (`CompilerRuntimeBridge`) ohne Compile-Abhängigkeit in `:runtime` bindet. |
| **`Controller`** | Thread-konfinierter Ausführungs-Koordinator einer einzelnen Transformation (`de.lyca.dagny.runtime.transform.Controller`), gebunden über `ScopedValue<Controller> Controller.CURRENT`. Hält `FrameManager`, `ControllerExecutionStacks`, Caches und `DynamicContext`. |
| **`DomResultWriter`** | Iterativer, stack-sicherer JAXP-`DOMResult`-Adapter mit Copy-on-Write-Namespace-Scoping (`de.lyca.dagny.jaxp.DomResultWriter`). |
| **EBV (Effective Boolean Value)** | Wahrheitswert einer XDM-Sequenz nach W3C-XPath-3.1-Regeln (`XdmCoercion.effectiveBooleanValue`, wirft `FORG0006` bei mehr als einem atomaren Item). |
| **`Executable`** | Unveränderlicher Record mit den kompilierten Metadaten eines Stylesheets (`StaticContext`, `ExecutableFunction`s, `ExecutableKeyDefinition`s, `AccumulatorDefinition`s, `ModeConfig`, `WhitespaceFilter`). |
| **`fingerprint`** | 32-Bit-Integer-Kodierung eines Namespace-qualifizierten Namens ohne Präfix im `NamePool`: `(uriCode << 20) | (localNameCode & 0xFFFFF)`. Ermöglicht $O(1)$-Namensvergleiche und Bytecode-`switch`-Dispatch. |
| **`FlatNodeStore`** | Das speichereffiziente Struct-of-Arrays-(SoA)-Baummodell von Dagný (`25 B/Knoten` Topologie-Arrays + `char[] textBuffer` + `CharSequenceSlice`). |
| **Focus** | Aktuelle Ausführungsposition in XPath/XSLT bestehend aus *Context Item* (`.`), *Context Position* (`position()`) und *Context Size* (`last()`), verwaltet auf `ControllerExecutionStacks.iterationStack`. |
| **HAMT (Hash Array Mapped Trie)** | Persistente, unveränderliche Baum-Datenstruktur mit 32-Way-Verzweigung (5 Bit pro Ebene), eingesetzt in `MapItem` für XPath-3.1-Maps mit `op:same-key`-Semantik. |
| **Hidden Class** | Durch `MethodHandles.Lookup.defineHiddenClassWithClassData` zur Laufzeit definierte Klasse ohne symbolischen Namen im System-ClassLoader, die bei Nichtgebrauch durch den GC entladen werden kann. |
| **JEP 484 (Class-File API)** | Standard-API ab Java 25 (`java.lang.classfile`) zum Lesen, Transformieren und Synthetisieren von JVM-Bytecode ohne Drittanbieter-Bibliotheken wie ASM. |
| **`MemorySegmentNodeStore`** | Natives Off-Heap-Pendant zum `FlatNodeStore` auf Basis der Java 25 Foreign Function & Memory API (`java.lang.foreign.MemorySegment` / `Arena`), automatisch aktiviert durch `AdaptiveNodeStoreBuilder` ab `dagny.nodestore.offheap.thresholdBytes` (Default `10 MB`). |
| **Method-Splitting (`chunk_N`)** | Zerlegung übergroßer kompilierter Template- oder Funktionskörper durch `InstructionChunker` und `ChunkManager`, um das JVM-64-KB-Methodenlimit (`MAX_METHOD_BYTE_ESTIMATE = 8_000`) einzuhalten. |
| **`nameCode`** | Eindeutige Integer-ID eines QNames `(prefix, uri, localName)` im `NamePool` (System-Pool `< 1024`, Dynamic-Pool `>= 1024`). |
| **`NamePool`** | Two-Tier-Symboltabelle zur allokationsfreien QName-Verwaltung mit isolierten Child-Overlay-Pools (`createChildPool()`). |
| **Package (`xsl:package`)** | XSLT-3.0-Kapselungseinheit mit expliziten Komponentensichtbarkeiten (`public`, `private`, `final`, `abstract`), SemVer-Versionsbereichen (`xsl:use-package`) sowie `xsl:accept` / `xsl:override`. |
| **`PersistentSequenceVector`** | Persistenter 32-Way Bitmapped Vector Trie hinter `ArrayItem` (`de.lyca.dagny.runtime.xdm.PersistentSequenceVector`) für $O(\log_{32} N)$-Updates und -Appends. |
| **Posture** | Statische Streamability-Eigenschaft eines XPath-Ausdrucks, die die Position gelieferter Knoten relativ zum aktuellen Stream-Cursor beschreibt: `Grounded`, `Striding`, `Crawling`, `Climbing`, `Roaming`. |
| **QT3 (Query/XPath 3.1 Test Suite)** | Offizielle W3C-Funktions- und Ausdruckstestsuite für XPath 3.1 und Functions & Operators 3.1 (ausgeführt über `:test-harness:qt3Test` anhand `qt3-xslt.zip`, 20.173 / 20.247 bestanden). |
| **`RuleBook` / `ModeRuleSet`** | Kompilierte Dispatch-Struktur, die Template-Regeln pro Mode in `NodeKind`-Buckets und `Int2ObjectMap`-Fingerprint-Tabellen nach Import-Präzedenz und Priorität sortiert. |
| **`SafeHttpLoader`** | Gehärteter HTTP-/HTTPS-Ressourcenlader in `:runtime` mit Connect-/Read-Timeouts, max. 5 Redirects und Per-Hop-Protokollprüfung gegen `XmlSecurityPolicy` (ersetzt alle rohen `URL.openStream()`-Aufrufe). |
| **`ScopedValue`** | Java-25-Mechanismus zur sicheren, lexikalisch begrenzten Weitergabe unveränderlicher Kontextreferenzen (`Controller.CURRENT`, `PackageRegistry.CURRENT`) über tiefe Aufrufketten und Virtual Threads hinweg (ersetzt `ThreadLocal` vollständig). |
| **SoA (Struct-of-Arrays)** | Speicherlayout, bei dem Felder vieler logischer Entitäten (XML-Knoten) nicht als Objekt pro Knoten (Array-of-Structs), sondern in separaten, typgleichen Primitiv-Arrays bzw. Off-Heap-Spalten gehalten werden. |
| **`strictBytecodeOnly`** | Opt-in-Audit-Modus (`TransformOptions.strictBytecodeOnly()`), der unerwartete Runtime-Interpreter-Fallbacks mit `IllegalStateException` abbricht (`StrictBytecodeAuditTest`). |
| **Sweep** | Statische Streamability-Eigenschaft eines Ausdrucks, die dessen Bewegung auf dem Eingabestream beschreibt: `Motionless` (kein Cursor-Fortschritt), `Consuming` (einmaliger Vorwärtskonsum), `FreeRanging` (nicht streambar → `XTSE3430`). |
| **`TransformResourceTracker`** | Transformationslokaler Ressourcenverwalter, der temporäre Off-Heap-FFM-`Arena`s und Child-Overlays am Ende einer Transformation deterministisch freigibt. |
| **`TryScope` / `TryScopeManager`** | Transaktionale Laufzeit-Klammer für `xsl:try`/`xsl:catch`, die `CaptureSerializer`-Ausgaben puffert, `Controller.StackSnapshot` sichert und bei Fehlern Rollback oder `XTDE3530` durchsetzt. |
| **Tunnel-Parameter** | XSLT-Parameter (`tunnel="yes"`), die implizit über dazwischenliegende Template-Aufrufe (`xsl:apply-templates`, `xsl:call-template`, `xsl:next-match`) durchgereicht werden, ohne dass Zwischentemplates sie deklarieren müssen. |
| **`VIRTUAL_NS_BIT` (`0x4000_0000`)** | Bit-Flag auf `int nodeId` im `FlatNodeStore`/`MemorySegmentNodeStore`, um bei Bedarf aufgelöste virtuelle XDM-Namespace-Knoten eindeutig von physisch gespeicherten Knoten-IDs zu unterscheiden. |
| **`WoodstoxFactoryCache`** | Auf 64 Custom-Policies begrenzter Cache thread-sicherer, unveränderlicher `WstxInputFactory`-Instanzen je `(Mode, XmlSecurityPolicy)`. |
| **XDM (XQuery and XPath Data Model)** | Gemeinsames Daten- und Typsystem (Sequenzen, Items, Knoten, atomare Werte, Maps, Arrays, Funktionen) von XSLT 3.0 und XPath 3.1 (`de.lyca.dagny.runtime.xdm`). |
| **`XdmKeyIndex`** | Einheitlicher, auf primitiver `IntObjectHashMap` basierender Hash-Index für kanonische XDM-Schlüssel (`fn:distinct-values`, `xsl:for-each-group`, `xsl:key`). |
| **`XmlSecurityPolicy`** | Unveränderlicher Security-Record (`DEFAULT` / `STRICT_SECURE`) zur einheitlichen Durchsetzung von Entity-Limits, `FEATURE_SECURE_PROCESSING` und `ACCESS_EXTERNAL_*` über alle XML-/XSLT-/XPath-Loader hinweg. |

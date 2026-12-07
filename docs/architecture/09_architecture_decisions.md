<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 9. Architekturentscheidungen (ADRs)

Dieses Kapitel dokumentiert die acht tragenden Architekturentscheidungen von Dagný im strukturierten ADR-Format (*Context – Decision – Consequences*).

---

## ADR-001: Java 25 Class-File API (JEP 484) & Hidden Classes statt ASM / ByteBuddy

- **Status:** Akzeptiert und umgesetzt ([`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java)).
- **Kontext:** Dagný synthetisiert für jedes XSLT-Stylesheet ausführbaren JVM-Bytecode (Templates, Mode-Dispatch-Switches, XPath-Ausdrücke, Patterns, AVTs). Externe Bytecode-Bibliotheken wie ASM oder ByteBuddy müssen bei jedem neuen JDK-Release (hier Java 25, Class-File-Version 69) aktualisiert werden, bringen transitive Dependencies mit und können bei Class-Loader-Konflikten in Host-Applikationen stören.
- **Entscheidung:** Einsatz der standardisierten **Java 25 Class-File API (`java.lang.classfile`, JEP 484)** zur Bytecode-Erzeugung sowie **`MethodHandles.Lookup.defineHiddenClassWithClassData`** zur Instanziierung von `GeneratedStylesheet_<N>` als entladbare **Nestmate Hidden Class** mit eingebettetem [`StylesheetConstantPool`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) (`ConstantDescs.BSM_CLASS_DATA_AT`).
- **Konsequenzen:**
  - **(+)** Null externe Bytecode-Dependencies; garantierte Zukunftssicherheit mit dem JDK-Class-File-Format.
  - **(+)** Saubere Entladbarkeit kurzlebiger Stylesheets durch den Garbage Collector ohne `URLClassLoader`-Leaks und ohne statische Konstanten-Maps.
  - **(-)** Strikte Bindung an **Java 25 LTS** als Mindestlaufzeitversion; keine Unterstützung älterer LTS-Versionen (Java 17/21).

---

## ADR-002: Struct-of-Arrays (`FlatNodeStore`) statt objektbasiertem DOM

- **Status:** Akzeptiert und umgesetzt ([`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java)).
- **Kontext:** Klassische DOM-Repräsentationen (`org.w3c.dom.Node`) allozieren pro XML-Element, Attribut, Textknoten und Namespace ein separates Java-Objekt mit Objekt-Header (12–16 B), Zeigerfeldern und individuellen `String`-Instanzen. Bei großen XML-Dokumenten dominieren GC-Scans und Cache-Misses die Transformationszeit.
- **Entscheidung:** Abbildung des gesamten XML-Dokuments als **Struct-of-Arrays (SoA)** über fortlaufende `int nodeId`-Indizes in parallelen Primitiv-Arrays (`parent[]`, `prevSibling[]`, `firstAttribute[]`, `nodeKind[]`, `nameCode[]`, `subtreeEnd[]`, `textOffset[]`), einem gemeinsamen `char[] textBuffer` mit Zero-Copy-[`CharSequenceSlice`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/CharSequenceSlice.java) sowie lazy virtualisierten Namespace-Knoten (`VIRTUAL_NS_BIT = 0x4000_0000`).
- **Konsequenzen:**
  - **(+)** Nur **25 Bytes/Knoten** Topologie-Footprint (`NodeStoreMemoryBenchmarkTest`), >85 % Heap-Ersparnis bei Namespaces (`NamespaceHeapOverheadTest`) und $O(1)$-Subtree-Skipping über `subtreeEnd[id] + 1`.
  - **(+)** Hohe CPU-Cache-Lokalität bei sequentiellen Achs-Scans (`AxisNavigator`).
  - **(-)** Baum ist nach Konstruktion unveränderlich (`FlatNodeStoreBuilder`); für Zwischenergebnis-Fragmente existiert ein separates temporäres Handling (`TransientNodeRegistry` / `CopyRuntime`).

---

## ADR-003: Two-Tier `NamePool` mit Child-Overlay gegen Lock-Contention

- **Status:** Akzeptiert und umgesetzt ([`NamePool`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java)).
- **Kontext:** XSLT-Stylesheets und XML-Dokumente vergleichen in Patterns, Achs-Schritten und Dispatch-Tabellen millionenfach QNames. `String.equals` auf `(uri, localName)` ist zu teuer, während ein einziger globaler, synchronisierter `NamePool` unter parallelen Virtual-Thread-Transformationen zu Lock-Contention und unbegrenztem Speicherwachstum führt.
- **Entscheidung:** Aufbau eines **Two-Tier `NamePool`**: Tier 1 (`< 1024`) vergibt feste Compile-Time-Konstanten für Standard-Vokabulare (HTML5, XSLT, XSD, Standard-Attribute); Tier 2 (`>= 1024`) speichert dynamische QNames über `AtomicInteger` + `volatile QNameEntry[]` mit 32-Bit-`fingerprint` `(uriCode << 20) | (localNameCode & 0xFFFFF)`. Zusätzlich erzeugt `createChildPool()` dokument-/kompilierungslokale **Child-Overlays**, die bekannte Eltern-Einträge unterhalb `parent*Bound` lock-frei lesen und neue Namen lokal halten.
- **Konsequenzen:**
  - **(+)** Allokationsfreie QName-/Fingerprint-Vergleiche als reine `int`-Operationen im Steady-State (`NamePoolAndNodeStoreBenchmarkTest`: 0 B Allokation).
  - **(+)** Keine Lock-Contention oder Heap-Leaks bei kurzlebigen XML-Dokumenten mit dynamischen Tag-Namen.
  - **(-)** Harte Bit-Grenzen pro Pool: max. 4.095 Namespace-URIs (`12 Bit`) und 1.048.575 lokale Namen (`20 Bit`).

---

## ADR-004: ANTLR 4 als Parser-Frontend für XPath 3.1 und XSLT-Patterns

- **Status:** Akzeptiert und umgesetzt ([`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4), [`XPathParser`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java)).
- **Kontext:** XPath 3.1 besitzt eine komplexe, kontextsensitive Grammatik (Maps, Arrays, Inline-Funktionen, Lookup `?`, Arrow `=>`, Simple Map `!`, reservierte Funktionsnamen vs. QNames). Ein handgeschriebener Recursive-Descent-Parser ist bei 100 % Spezifikationsabdeckung schwer wartbar.
- **Entscheidung:** Nutzung von **ANTLR 4.13.2** mit einer vereinheitlichten Lexer/Parser-Grammatik (`XPath31.g4`, 618 Zeilen, `-visitor -no-listener`, inkl. nativer Regeln für Arrow `=>`, Unary Lookup `?` und Schlüsselwort-Disambiguierung), ergänzt um vorgeschaltete Token-/Delimiters-Checks (`XPathSyntaxValidator`), die einen versiegelten `XPathNode`-AST (29 Records) mit exakten `XPST0003`-Positionen erzeugen.
- **Konsequenzen:**
  - **(+)** Hohe Grammatik-Transparenz und schnelle Anpassbarkeit bei XPath-3.1-/QT3-Edge-Cases.
  - **(+)** Saubere Trennung zwischen Parsing (`XPathParser`), 3-Pass-Analyse (`XPathStaticAnalyzer`) und Bytecode-Synthese (`XPathBytecodeCompiler`).
  - **(-)** Laufzeitabhängigkeit zu `org.antlr:antlr4-runtime:4.13.2` in `:compiler` und moderater Parse-Overhead bei rein dynamischem `xsl:evaluate`.

---

## ADR-005: Woodstox StAX als High-Speed XML-Parser

- **Status:** Akzeptiert und umgesetzt ([`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java), [`StreamingSourceRuntime`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java)).
- **Kontext:** Der im JDK enthaltene `com.sun.xml.internal` StAX-Parser ist deutlich langsamer als Woodstox, hat eingeschränkte StAX2-Erweiterungen und bietet weniger präzise Kontrolle über DTD-Metadaten, Entity-Limits und Name-Interning.
- **Entscheidung:** Einsatz von **Woodstox (`woodstox-core:7.1.0` + `stax2-api:4.2.2`)** sowohl für Single-Pass-Baum-Ingestion in `FlatNodeStore` als auch für die vorwärtsgerichtete Streaming-Pipeline (`StaxStreamCursor`).
- **Konsequenzen:**
  - **(+)** ≥ 1,5x schnelleres Stylesheet-/XML-Loading bei ≥ 50 % weniger Heap-Allokation gegenüber klassischer DOM-Ingestion (`CompilerLoadingPerformanceTest`).
  - **(+)** Integrierter DoS-/Billion-Laughs-Schutz im Streaming (`P_MAX_ENTITY_COUNT = 100_000`, `P_MAX_ENTITY_DEPTH = 500`) und präzises DTD-Tracking (`DtdMetadata`).
  - **(-)** Einzige externe Runtime-Abhängigkeit im Modul `:runtime`.

---

## ADR-006: JDK-25-native Unicode-Normalisierung, UCA-Collation und Lokalisierung (Verzicht auf ICU4J)

- **Status:** Akzeptiert und umgesetzt (`de.lyca.dagny.runtime.collation.*`, `de.lyca.dagny.runtime.fn.*`, `de.lyca.dagny.runtime.format.*`).
- **Kontext:** XSLT 3.0 und F&O 3.1 verlangen Unicode-Normalisierung (`NFC`/`NFD`/`NFKC`/`NFKD` in `fn:normalize-unicode` und bei der Serialisierung), den Unicode Collation Algorithm (`http://www.w3.org/2013/collation/UCA`) sowie sprachabhängige Datums-, Zahlen- und `xsl:number`-Formatierung. Eine Einbindung von **ICU4J** würde jedoch ein ~14 MB schweres Drittanbieter-JAR als Runtime-Abhängigkeit nach sich ziehen.
- **Entscheidung:** Bewusster Verzicht auf ICU4J zugunsten einer **rein JDK-25-basierten Implementierung**:
  - `java.text.Normalizer` für Unicode-Normalisierungsformen (`XmlTextEscaper`, `StringFunctions`),
  - `java.text.RuleBasedCollator`, `CollationElementIterator` und `java.util.Locale` (JDK CLDR) als Grundlage für [`UcaCollation`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollation.java) und [`UcaCollationKeyBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java),
  - Eigene spezialisierte Formatter für W3C-Spezifikationsregeln (`DateTimePictureFormatter`, `IntegerFormatter`, `XsltDecimalFormatter`, `NumberFormatter`).
- **Konsequenzen:**
  - **(+)** Schlankes `:runtime`-Artefakt ohne schwergewichtige ICU4J-Abhängigkeit.
  - **(+)** Vollständige Abdeckung aller W3C-XSLT-3.0-Tests und nahezu aller QT3-Collation-/Format-Tests.
  - **(-)** Bei wenigen exotischen Unicode-Versionierungs- oder UCA-Sonderfällen der QT3-Suite (aktuell je 2 Restfälle in `fn-normalize-unicode` und `fn-collation-key`) weicht das JDK-Verhalten geringfügig vom Referenz-UCA-Stand ab.

---

## ADR-007: Zustandslose `CompiledStylesheet`-Instanzen & `ScopedValue<Controller>` für Loom-Skalierbarkeit

- **Status:** Akzeptiert und umgesetzt ([`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java), [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java)).
- **Kontext:** Frühere Entwicklungsstände (dokumentiert in `arc-reviews`) nutzten globale statische Caches und `ThreadLocal`s, was zu Memory-Leaks (verhinderte Hidden-Class-Entladung), Cross-Thread-Kontamination und Inkompatibilität mit tausenden kurzlebigen Virtual Threads (Project Loom) führte.
- **Entscheidung:** Striktes Herauslösen sämtlichen veränderlichen Zustands aus [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java) und [`Executable`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java) sowie vollständige Eliminierung aller `ThreadLocal`s (aktuell **0 `ThreadLocal`s** in `:runtime` und `:compiler`). Stattdessen wird pro Transformation ein eigener `Controller` (mit `FrameManager`, `ControllerExecutionStacks`, Caches und `DynamicContext`) über **`ScopedValue.where(Controller.CURRENT, controller)`** gebunden.
- **Konsequenzen:**
  - **(+)** Uneingeschränkte, lock-freie Wiederverwendbarkeit von `DagnyTemplates` und `CompiledStylesheet` über tausende parallele Virtual Threads.
  - **(+)** Garantiertes automatisches Scope-Cleanup am Ende von `transform(...)` — keine hängenden Thread-Zustände.
  - **(-)** Code außerhalb eines `Controller.CURRENT`-Scopes muss explizit über `Controller.run(...)` oder `CompiledStylesheet.transform(...)` gebunden werden.

---

## ADR-008: Fokus auf XSLT 3.0 Basic / Streaming / HOF Conformance (Non-Schema-Aware Processor)

- **Status:** Akzeptiert und umgesetzt ([`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java), [`StaticChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StaticChecker.java)).
- **Kontext:** Die W3C-XSLT-3.0-Spezifikation unterscheidet zwischen einem *Basic XSLT 3.0 Processor* (plus optionale Feature-Sets wie Streaming, Higher-Order Functions, Dynamic Evaluation) und einem *Schema-Aware XSLT 3.0 Processor* (vollständiges PSVI-Baummodell, `xsl:import-schema`, Laufzeit-XSD-1.1-Validierung). Eine vollständige XSD-1.1-Engine würde die Komplexität von Typsystem, `FlatNodeStore` und Bytecode-Synthese vervielfachen.
- **Entscheidung:** Dagný positioniert sich explizit als **Non-Schema-Aware XSLT 3.0 Processor** mit voller Unterstützung der Feature-Gruppen **Streaming**, **Higher-Order Functions**, **Dynamic Evaluation (`xsl:evaluate`)** und **Backwards Compatibility**. Schema-Aware-Direktiven (`xsl:import-schema`, `validation`, `type`-Attribute) werden spezifikationskonform mit **`XTSE1650` / `XTSE1660`** zurückgewiesen.
- **Konsequenzen:**
  - **(+)** Schlankes SoA-Datenmodell (`FlatNodeStore` benötigt keine per-Knoten-XSD-Typannotationen) und Erreichen von **100,0 % Konformität** auf dem gesamten Non-Schema-Aware-Teil der W3C-XSLT-3.0-Suite (10.915 / 10.915 Tests).
  - **(-)** Stylesheets, die XSD-Schemavalidierung oder benutzerdefinierte XSD-Typen (`schema-element(...)`, `schema-attribute(...)`) erfordern, liegen außerhalb des System-Scopes.

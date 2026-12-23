<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 1. Einführung und Ziele

## 1.1 Aufgabenstellung

**Dagný** (`de.lyca.dagny`) ist eine hochkonforme, auf **Java 25 LTS** aufsetzende **XSLT-3.0- und XPath-3.1-Compiler- und Laufzeit-Engine**. Ziel des Systems ist es, moderne XML-, HTML-, Text- und JSON-Transformationen in der JVM ohne die klassischen Bottlenecks objektbasierter DOM-Bäume oder rein interpretativer Auswertung auszuführen.

Im Gegensatz zur im JDK integrierten veralteten Xalan-Engine (nur XSLT 1.0) und zu interpretativen Prozessoren kombiniert Dagný:
1. ein vollständiges **XSLT-3.0-/XPath-3.1-Frontend** (Packages, Streaming, Higher-Order Functions, Maps/Arrays, JSON, `xsl:try`/`xsl:catch`, `xsl:iterate`, `xsl:merge`, Accumulators),
2. eine **direkte JVM-Bytecode-Synthese** über die Java-25-Class-File-API (JEP 484) in Form entladbarer **Hidden Classes**,
3. ein **Struct-of-Arrays-(SoA)-Baummodell** (`FlatNodeStore` auf dem Heap sowie automatisches Off-Heap-Tier [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) via Java-25-FFM) mit primitiven Arrays und bitgepackten QName-Referenzen (`NamePool`),
4. **Standard-JAXP-Kompatibilität** (`javax.xml.transform.TransformerFactory` & `javax.xml.xpath.XPathFactory` inkl. `FEATURE_SECURE_PROCESSING` und `DOMSource`/`DOMResult`) neben einer latenzarmen Direct Pipeline API.

---

## 1.2 Funktionsumfang (W3C XSLT 3.0 & XPath 3.1)

Dagný implementiert den Funktionsumfang eines **XSLT 3.0 Basic Processors** inklusive der optionalen Feature-Gruppen **Streaming**, **Higher-Order Functions**, **Dynamic Evaluation**, **Backwards Compatibility** und **Namespace Axis** (`xsl:supports-namespace-axis` standardmäßig `"yes"`, konfigurierbar über `DagnyTransformerFactory`-Attribute, `TransformOptions` und `FunctionIntrospectionHelper.CURRENT_CAPABILITIES`):

| Themenbereich | Abgedeckte Sprachkonstrukte & APIs | Zentrale Implementierung |
| :--- | :--- | :--- |
| **Modulare Stylesheets & Packages** | `xsl:import`, `xsl:include`, `xsl:package`, `xsl:use-package` (SemVer-Bereiche), `xsl:accept`, `xsl:override`, `xsl:expose`, Shadow-Attribute (`_attr`), `use-when`, statische Parameter | [`PrecedenceResolver`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PrecedenceResolver.java), [`PackageLinker`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java), [`ModuleReader`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleReader.java) |
| **Streaming (`streamable="yes"`)** | Statische Posture-/Sweep-Analyse (`XTSE3430`), `xsl:mode streamable="yes"`, `xsl:source-document streamable="yes"`, `xsl:fork`, `xsl:merge`, `xsl:accumulator`, `fn:stream-available`, `fn:snapshot`, `fn:copy-of` | [`StreamabilityChecker`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java), [`StaxStreamCursor`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java), [`StreamingTemplateDispatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingTemplateDispatcher.java) |
| **XPath 3.1 & Higher-Order Functions** | Inline-Funktionen (`function(...) { ... }`), Named Function Refs (`fn#arity`), Partial Application (`?`), Arrow-Operator (`=>`), Simple Map (`!`), FLWOR (`for`, `let`, `some`, `every`), alle 13 XPath-Achsen inkl. konfigurierbarer `namespace::`-Achse (`xsl:supports-namespace-axis="yes"`, `XPST0010` bei Deaktivierung) | [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4), [`XPathHofBytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathHofBytecodeCompiler.java) |
| **Maps, Arrays & JSON** | `map{...}`, `array{...}`, `map:*` / `array:*` F&O-Funktionen, Lookup (`?key`), `fn:parse-json`, `fn:json-doc`, `fn:json-to-xml`, `fn:xml-to-json`, `xsl:map`, `xsl:map-entry` | [`MapItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java) (32-Way HAMT), [`ArrayItem`](../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java) (`PersistentSequenceVector`), [`JsonParser`](../../runtime/src/main/java/de/lyca/dagny/runtime/json/JsonParser.java) (iterativ) |
| **Kontrollfluss & Fehlerbehandlung** | `xsl:try`/`xsl:catch` (`rollback-output`, `$err:code`/`description`/`value`), `xsl:iterate`/`xsl:next-iteration`/`xsl:break`/`xsl:on-completion`, `xsl:for-each-group`, `xsl:analyze-string`, `xsl:assert`, `xsl:on-empty`/`on-non-empty` | [`TryScopeManager`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java), [`FlowInstructionCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java) |
| **Dynamische Auswertung & Transformation** | `xsl:evaluate` (mit dynamischer Kontext-/Variablenbindung), `fn:transform`, `fn:load-xquery-module` (abgelehnt/F&O-konform wo nicht unterstützt), dynamische `xsl:result-document`-Pipelines | [`AuxBodyBytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/AuxBodyBytecodeCompiler.java), [`ResultDocumentHandler`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/ResultDocumentHandler.java) |
| **Serialisierung & Formatierung** | Output-Methoden `xml`, `html`, `xhtml`, `text`, `json`, `adaptive`, `xsl:character-map`, `fn:serialize`, `fn:format-number`, `fn:format-dateTime`, `fn:format-integer`, `xsl:number`, UCA-Collation | [`XmlSerializer`](../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java), [`CollationRegistry`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java) |

---

## 1.3 Qualitätsziele (Top 5)

Die Architekturentscheidungen von Dagný leiten sich direkt aus fünf priorisierten Qualitätszielen ab:

| Priorität | Qualitätsziel | Beschreibung & Architekturhebel | Messbarer Nachweis |
| :-: | :--- | :--- | :--- |
| **1** | **W3C-Spezifikationskonformität** | Exakte Umsetzung der Semantik von XSLT 3.0, XPath 3.1 und XPath/XQuery Functions & Operators 3.1 inkl. statischer/dynamischer Fehlercodes (`XTSE*`, `XTDE*`, `XPST*`, `XPTY*`, `FO*`). | **100,0 %** W3C XSLT 3.0 (**10.915 / 10.915**); **99,6 %** QT3 XPath 3.1 (**20.173 / 20.247**); automatisiertes Regressions-Gate via `ExpectedPassManager`. |
| **2** | **Speichereffizienz & Zero-Allocation** | Minimierung des JVM-Heap-Drucks und Vermeidung von GC-Pausen durch primitive SoA-Arrays (`FlatNodeStore`), Off-Heap-FFM-Speicherung großer Dokumente (`MemorySegmentNodeStore`), Zero-Copy-Slices (`CharSequenceSlice` / `OffHeapCharSequenceSlice`), Zero-Alloc-Serializer (`CharMapTable` + Span-Bulk-Writes) und iterative, stack-sichere Baumtraversierungen. | **25 B/Knoten** Topologie-Footprint (`NodeStoreMemoryBenchmarkTest`); **0 B** Allokation im Steady-State-Dispatch & NamePool-Lookup (`TemplateDispatchBenchmarkTest`, `NamePoolAndNodeStoreBenchmarkTest`); **>100 MB** XML-Streaming bei **`-Xmx64m`**; Off-Heap-Umschaltung ab 10 MB. |
| **3** | **Durchsatz durch native Bytecode-Synthese** | Ausschaltung interpretativer Overheads mittels JEP-484-Bytecode-Generierung für Templates, Dispatch-Switches, Patterns, AVTs, XPath-Ausdrücke, Compile-Time-`SequenceType`-Pre-Binding und Slot-Variablen inkl. Primitiv-Unboxing sowie $O(N+M)$-KMP-UCA-Matching. | **>= 1,5x** Loader-Speedup & **>= 50 %** weniger Heap vs. DOM (`CompilerLoadingPerformanceTest`); $O(1)$-Template-Dispatch unabhängig von Regelanzahl; `StrictBytecodeAuditTest` (`strictBytecodeOnly()`); 14 JMH-Benchmark-Klassen (106 Methoden) vs. JDK Xalan und Saxon-HE 12.5. |
| **4** | **Thread-Safety & Project-Loom-Kompatibilität** | Uneingeschränkte Wiederverwendbarkeit kompilierter Stylesheets über beliebige Plattform- und Virtual-Threads hinweg ohne Monitor-Pinning, Lock-Contention oder ThreadLocal-Leaks. | **0 `ThreadLocal`s** und **0 `synchronized`** im Produktionscode (erzwungen durch `ArchitectureMetricsTest`); unveränderliches `CompiledStylesheet`/`Executable`; isolierte `PackageRegistry`-Snapshots; `ScopedValue<Controller>` & begrenzte lock-freie Caches. |
| **5** | **Standard-Interoperabilität & Security-by-Design** | Nahtlose Einbettung in bestehende Java-XML-Stacks via JAXP SPI (XSLT & XPath) mit gehärtetem XXE-/SSRF-/Billion-Laughs-Schutz sowie allokationsarmer Direct Pipeline API. | `META-INF/services/javax.xml.transform.TransformerFactory` & `javax.xml.xpath.XPathFactory`; `StreamSource`/`StreamResult`/`SAXSource`/`DOMSource`/`DOMResult`; `XmlSecurityPolicy`, `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, `SafeHttpLoader` (`JaxpSecurityHardeningTest`). |

---

## 1.4 Stakeholder

| Rolle / Gruppe | Erwartungen & Anliegen an die Architektur | Relevante Artefakte / Abschnitte |
| :--- | :--- | :--- |
| **JVM-Anwendungsentwickler (Integratoren)** | Standardkonformer JAXP-Drop-in-Ersatz für Xalan (`TransformerFactory`), vorhersagbare Fehlercodes, sichere Nebenläufigkeit mit Virtual Threads. | [Kapitel 3](03_system_scope_and_context.md), [Kapitel 7](07_deployment_view.md) |
| **High-Throughput- / Pipeline-Betreiber** | Geringer Speicherverbrauch bei großen XML-Dokumenten (`streamable="yes"`), minimale Latenz bei wiederholten Transformationen desselben Stylesheets. | [Kapitel 4](04_solution_strategy.md), [Kapitel 6](06_runtime_view.md), [Kapitel 10](10_quality_requirements.md) |
| **Compiler- & Engine-Maintainer** | Saubere Trennung zwischen Compile-Time (`:compiler`) und Run-Time (`:runtime`), klare Baustein-Grenzen ohne Legacy-Ballast, testbare Bytecode-Generierung. | [Kapitel 5](05_building_block_view.md), [Kapitel 8](08_crosscutting_concepts.md), [Kapitel 9](09_architecture_decisions.md) |
| **QA & Konformitäts-Verantwortliche** | Nachvollziehbare Konformitätsmetriken gegen W3C/QT3, geschützte Baselines gegen Regressionen, objektive Performance-Schwellwerte. | [Kapitel 2](02_architecture_constraints.md), [Kapitel 10](10_quality_requirements.md), [Kapitel 11](11_risks_and_technical_debt.md) |

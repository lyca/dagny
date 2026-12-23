<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 3. Kontextabgrenzung

## 3.1 Fachlicher Kontext

Dagný agiert als eingebettete Transformations- und Abfrage-Engine innerhalb von Java-25-Anwendungen, Build-Pipelines oder Server-Workloads. Auf fachlicher Ebene verarbeitet das System einerseits **XSLT-3.0-Stylesheets** (optional modularisiert über `xsl:import`, `xsl:include` und `xsl:package`) sowie **Eingabedaten** (XML-Dokumente, Streams, externe Parameter, Collections oder JSON-Ressourcen) zu formatierten Ausgabedokumenten (XML, HTML, XHTML, Text, JSON oder Adaptive) inklusive sekundärer Ausgaben (`xsl:result-document`) und Diagnosemeldungen (`xsl:message`); andererseits wertet es **eigenständige XPath-3.1-Ausdrücke** direkt über das Standard-JAXP-Interface `javax.xml.xpath.*` gegen DOM-Bäume, XML-Streams oder Zero-Copy-`FlatNodeStore`-/XDM-Strukturen aus.

### Fachliche Schnittstellen im Überblick

| Kommunikationspartner | Eingabe an Dagný | Ausgabe / Rückmeldung von Dagný |
| :--- | :--- | :--- |
| **Host-Applikation (via JAXP XSLT SPI)** | `Source` (Stylesheet & Eingabedokument), `TransformerFactory`-Attribute, dynamische/statische Parameter | `Templates` (thread-safe kompiliert), `Transformer`, serialisiertes `Result`, `ErrorListener`-Callbacks |
| **Host-Applikation (via JAXP XPath SPI)** | XPath-3.1-Ausdruck, `NamespaceContext`, `XPathVariableResolver`, `XPathFunctionResolver`, `InputSource` / `Source` / `Node` / `FlatNodeStore` | `DagnyXPathExpression` (thread-safe kompiliert), `XPathConstants` (`STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`), typisiertes `XPathEvaluationResult<T>`, XDM `Sequence` |
| **Host-Applikation (Direct Pipeline API)** | `Reader`/`InputStream`/`Path` für XML und Stylesheet, `NamePool`, `XmlSerializer` | `FlatNodeStore`, `Stylesheet`, `CompiledStylesheet`, direkter Byte-/Zeichenstrom |
| **Stylesheet-Autor / Paket-Ökosystem** | XSLT-3.0-Dateien, externe XSLT-3.0-Packages (`PackageRegistry`), unparsed Text / JSON (`fn:json-doc`, `fn:unparsed-text`) | Statische Prüffehler (`XTSE*`, `XPST*`), dynamische Fehler (`XTDE*`, `XPTY*`, `FO*`), `xsl:message` / `xsl:assert` |
| **Test- & Benchmark-Harness** | Gepinnte W3C-XSLT-3.0- und QT3-Kataloge, JMH-Workloads | Konformitätsberichte (`TestReport`), Regressions-Gates (`ExpectedPassManager`), JMH-Latenz-/Allokationsmetriken |

---

## 3.2 Technischer Kontext

Das folgende Kontextdiagramm zeigt Dagný mit seinen externen Abhängigkeiten, Parser-Frontends, JDK-25-Systemschnittstellen und Aufrufern:

```mermaid
flowchart LR
    App["Java-Host-Anwendung / Server"]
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
    JDK25["JDK 25 Standardbibliothek\nClass-File API (JEP 484), FFM (MemorySegment),\nScopedValue, Gatherers (JEP 485),\nMethodHandles (Hidden Classes),\njava.text.Normalizer / RuleBasedCollator / Locale"]
    FS["Dateisystem / HTTP / URIResolver\n(XML, XSL-Packages, DTD, JSON, Output;\nSafeHttpLoader & XmlSecurityPolicy)"]

    App -- "JAXP TransformerFactory / XPathFactory SPI\noder Direct Pipeline" --> JAXP
    App -- "Direct API (XmlTreeLoader /\nXsltLoader / BytecodeCompiler)" --> Compiler
    Tests -- "Konformität & Benchmarks" --> Dagny

    Runtime -- "StAX Event-Streaming" --> Woodstox
    Compiler -- "XPath 3.1 Lexing & Parsing" --> ANTLR
    Compiler -- "Bytecode-Synthese & Hidden Classes" --> JDK25
    Runtime -- "ScopedValue, Unicode, UCA, Regex" --> JDK25
    Runtime -- "Externe Dokumente / Entities / ResultDocuments" --> FS
```

### Detailbeschreibung der externen Schnittstellen

1. **JAXP XSLT SPI (`META-INF/services/javax.xml.transform.TransformerFactory`):**
   - [`compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory) registriert [`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java) als Service Provider.
   - Über `TransformerFactory.newInstance()` bzw. `newTemplates(Source)` erhalten Anwendungen ein thread-sicheres [`DagnyTemplates`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java)-Objekt, aus dem pro Transformation ein leichter [`DagnyTransformer`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) erzeugt wird.
   - Unterstützt sämtliche 8 JAXP-`Source`/`Result`-Typen vollständig: `StreamSource`, `StreamResult` (inkl. korrekter `OutputProperties`-Encoding-Auflösung auf `OutputStream`/`File` mit deterministischem Stream-Cleanup), `SAXSource`, `SAXResult` (via iterativem [`SaxResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/SaxResultWriter.java)), `DOMSource` (via iterativem [`DagnyDomBridge`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java)), `DOMResult` (via iterativem [`DomResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java)), `StAXSource` (via [`StaxSourceLoader`](../../compiler/src/main/java/de/lyca/dagny/jaxp/StaxSourceLoader.java)) und `StAXResult` (via iterativem [`StaxResultWriter`](../../compiler/src/main/java/de/lyca/dagny/jaxp/StaxResultWriter.java)) sowie `getAssociatedStylesheet(...)` (via `XmlSecurityPolicy`-gehärtetem [`AssociatedStylesheetResolver`](../../compiler/src/main/java/de/lyca/dagny/jaxp/AssociatedStylesheetResolver.java)). `getFeature(...)` liefert für alle 8 `Source`/`Result`-Features `true` und reflektiert `XMLConstants.FEATURE_SECURE_PROCESSING`.
   - Sicherheits- und XSLT-3.0-Attribute (lock-frei über `AtomicReference<SecurityState>` verwaltet): `XMLConstants.FEATURE_SECURE_PROCESSING`, `XMLConstants.ACCESS_EXTERNAL_DTD`, `XMLConstants.ACCESS_EXTERNAL_STYLESHEET`, `access-external-resources`, `static-parameters`, `streaming-fallback`, `supports-streaming`, `supports-dynamic-evaluation`, `supports-backwards-compatibility`, `supports-namespace-axis` (Default `true`) sowie factory-lokale Package-Registrierung via `registerPackage(...)`.

2. **JAXP XPath 3.1 SPI (`META-INF/services/javax.xml.xpath.XPathFactory`):**
   - [`compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory) registriert [`DagnyXPathFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java) für das Standard-DOM-Objektmodell (`XPathFactory.DEFAULT_OBJECT_MODEL_URI`) sowie das native Zero-Copy-Objektmodell `DagnyXPathFactory.DAGNY_OBJECT_MODEL_URI` (`https://lyca.de/dagny/xpath/nodestore`).
   - [`DagnyXPath`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPath.java) kompiliert XPath-3.1-Ausdrücke inklusive `NamespaceContext`, externen Variablen (`XPathVariableResolver`) und Erweiterungsfunktionen (`XPathFunctionResolver`) über JEP-484-Bytecode (`XPathExpressionCompiler`) in unveränderliche, thread-sichere [`DagnyXPathExpression`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathExpression.java)-Instanzen.
   - Unterstützt `evaluate(...)` (`XPathConstants`), Java-9+-`evaluateExpression(..., Class<T>)` (`String`, `Double`, `Integer`, `Long`, `BigDecimal`, `BigInteger`, `Number`, `Boolean`, `Node`, `NodeList`, `XPathNodes`, `XPathEvaluationResult`, `Sequence`, `Item`, `List`, `Map`) sowie als Eingaben `InputSource`, `Source` (`StreamSource`, `DOMSource`, `SAXSource`, `StAXSource`), `Reader`, `InputStream`, `org.w3c.dom.Node` und direkt Dagny `NodeStore`/`NodeItem`/`Item`/`Sequence`.

3. **Direct Low-Latency Pipeline API:**
   - Für maximale Kontrolle ohne JAXP-Wrapper-Overhead lassen sich die Komponenten von `:runtime` und `:compiler` direkt verketten:
     1. **XML-Ingestion:** `XmlTreeLoader.load(...)` → [`NodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NodeStore.java) ([`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) auf dem Heap oder [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) Off-Heap ab 10 MB)
     2. **Stylesheet-Laden:** `XsltLoader.load(...)` → [`Stylesheet`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/Stylesheet.java)
     3. **Bytecode-Kompilierung:** `BytecodeCompiler.compile(stylesheet)` → [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java)
     4. **Ausführung:** `compiled.transform(store, new XmlSerializer(out))`

4. **Woodstox StAX (`woodstox-core:7.1.0` & `stax2-api:4.2.2`) & Netzwerk-/XML-Härtung:**
   - Dient sowohl beim vollständigen Laden (`XmlTreeLoader`) als auch bei der echten Streaming-Verarbeitung (`StreamingSourceRuntime` / `StaxStreamCursor`) als Hochgeschwindigkeits-XML-Parser.
   - [`WoodstoxFactoryCache`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java) hält thread-sichere, unveränderliche `WstxInputFactory`-Instanzen pro `(Mode, XmlSecurityPolicy)` vor (begrenzt auf 64 Custom-Policies).
   - [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`DEFAULT`: `maxEntityCount=10_000`, `maxEntityDepth=64`; `STRICT_SECURE`: `1_000`/`16`, keine externen DTDs/Stylesheets/Ressourcen) steuert zusammen mit `DtdMetadata.createDtdResolver(policy)` und [`SafeHttpLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/SafeHttpLoader.java) (Connect-/Read-Timeouts, max. 5 Redirects, Per-Hop-Protokollprüfung — 0 ungeschützte `URL.openStream()`-Aufrufe) sämtliche XML-, Stylesheet-, `fn:doc`-/`fn:unparsed-text`-/`fn:json-doc`- und `xsl:source-document`-Ladevorgänge.

5. **ANTLR 4 (`antlr4:4.13.2` / `antlr4-runtime:4.13.2`):**
   - Generiert aus der 621 Zeilen umfassenden Grammatik [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4) den Lexer (`XPath31Lexer`), Parser (`XPath31Parser`) und Visitor (`XPath31BaseVisitor`). Der Build nutzt `-visitor -no-listener`.

6. **JDK-25-Systemdienste (ohne ICU4J):**
   - **JEP 484 (`java.lang.classfile`):** Typsichere Bytecode-Generierung zur Laufzeit.
   - **Foreign Function & Memory API (`java.lang.foreign`):** Off-Heap-Baum-Speicherung im [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) über verwaltete `Arena`-Lebenszyklen (`TransformResourceTracker` + `Cleaner`-Fallback).
   - **`MethodHandles.Lookup.defineHiddenClassWithClassData`:** Laden der synthetisierten Stylesheet- und XPath-Klassen mit direkt eingebettetem `StylesheetConstantPool` (`ClassData` / `BSM_CLASS_DATA_AT`).
   - **`ScopedValue` & Stream Gatherers (JEP 485):** Sichere Weitergabe von `Controller.CURRENT`, `PackageRegistry.CURRENT` und `FunctionIntrospectionHelper.CURRENT_CAPABILITIES` über Aufrufgrenzen und Virtual Threads hinweg; `GroupingGatherers` für Stream-basierte XSLT-Gruppierung.
   - **Unicode, UCA-Collation & Lokalisierung:** Implementiert **vollständig auf Basis der JDK-25-Standardbibliothek** (`java.text.Normalizer`, `java.text.RuleBasedCollator`, `java.text.CollationElementIterator`, `java.util.Locale` mit JDK-CLDR-Daten) durch [`CollationRegistry`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java), [`UcaCollationKeyBuilder`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java) und [`UcaSubstringMatcher`](../../runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaSubstringMatcher.java) ($O(N+M)$-KMP) sowie die Formatierer im Paket `de.lyca.dagny.runtime.fn` / `format`. Auf eine externe ICU4J-Abhängigkeit wird bewusst verzichtet (siehe [ADR-006](09_architecture_decisions.md)).

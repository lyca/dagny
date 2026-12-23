# Session Context: Phase 103 – Vollständige JAXP-Adapter (`SAXResult`, `StAXSource`, `StAXResult`, `getAssociatedStylesheet`) (`TD-02`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 103** der Dagný-Architektur-Roadmap: **vollständige Schließung der letzten offenen technischen Schuld `TD-02` durch Implementierung der fehlenden JAXP-Adapter `StAXSource`, `SAXResult`, `StAXResult` sowie `TransformerFactory.getAssociatedStylesheet(...)` inklusive Security-Härtung (`XmlSecurityPolicy`), 100 % iterativer Baumtraversierung, Deep-Nesting-Tests und Dokumentations-Synchronisation**.

Beachte zwingend die folgenden **Arbeits- und Qualitätsregeln**:
1. **100 % iterative Baumtraversierung (kein `StackOverflowError`):** Sowohl `SaxResultWriter` als auch `StaxResultWriter` müssen mit explizitem `ArrayDeque<Frame>`-Stack (analog zu [`DomResultWriter.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java#L81-L108)) implementiert werden und ≥ 5.000 geschachtelte Elemente sicher verarbeiten.
2. **Security-by-Design (`XmlSecurityPolicy`):** `getAssociatedStylesheet(...)` und alle StAX-/SAX-Ladepfade müssen `XmlSecurityPolicy` (`FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_STYLESHEET`, `ACCESS_EXTERNAL_DTD`, Entity-Expansion-Limits) und `URIResolver` strikt durchsetzen — kein XXE- oder SSRF-Bypass.
3. **Dateigrößen-Limit & Modularisierung:** [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) steht bereits bei **835 LOC** (Limit 850 LOC). Lagere alle neuen Adapter zwingend in eigene, schlanke Klassen im Paket `de.lyca.dagny.jaxp` aus (`StaxSourceLoader`, `SaxResultWriter`, `StaxResultWriter`, `AssociatedStylesheetResolver`).
4. **Loom-Safety & Qualitäts-Gate:** 0 `ThreadLocal`s / 0 `synchronized`, Checkstyle 0 Warnungen, `javadoc` `-Xdoclint:all,-missing -Werror`, `jacocoAggregatedVerification` ≥ 80 % Line / ≥ 60 % Branch, `./scripts/gradle_compact.py check` (0 Regressionen).
5. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`TD-02`)

1. **Einzige offene technische Schuld im Repository (`TD-02`):**
   - In [`docs/architecture/11_risks_and_technical_debt.md`](../../docs/architecture/11_risks_and_technical_debt.md#L28) (und im englischen Pendant [`docs/architecture_en/11_risks_and_technical_debt.md`](../../docs/architecture_en/11_risks_and_technical_debt.md#L28)) ist `TD-02` die letzte verbleibende optionale Low-Priority-Schuld.
2. **Aktuelle JAXP-Abdeckung in Code:**
   - [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L311-L316): `getFeature(...)` liefert `true` für `StreamSource`, `StreamResult`, `SAXSource`, `DOMSource`, `DOMResult` — für `SAXResult.FEATURE`, `StAXSource.FEATURE` und `StAXResult.FEATURE` aktuell `false`.
   - [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L246-L267): `toInputSource(...)` unterstützt kein `StAXSource` (und bei `SAXSource` mit benutzerdefiniertem `XMLReader` ohne `InputSource`-Stream ist ebenfalls auf korrekte Handhabung zu achten).
   - [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L279-L282): `getAssociatedStylesheet(...)` wirft `UnsupportedOperationException`.
   - [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L337-L370), Zeilen [`549–580`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L549-L580) & [`593–650`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L593-L650): kennen nur `StreamSource`, `SAXSource`, `DOMSource` sowie `StreamResult` und `DOMResult` (über `CaptureSerializer` → [`DomResultWriter.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java)).
   - [`DagnyXPathInputResolver.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathInputResolver.java#L131-L165): unterstützt `DOMSource`, `SAXSource`, `StreamSource`, noch kein `StAXSource`.
   - [`XmlTreeLoader.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L216-L250): bietet bereits `load(XMLStreamReader, WhitespaceFilter, String, String, String)` (gibt `FlatNodeStore` zurück), aber noch kein öffentliches `loadNodeStore(XMLStreamReader, WhitespaceFilter, String)` mit automatischer `AdaptiveNodeStoreBuilder`-Auswahl (`selectStreamBuilder()`).
3. **Eigentum von Streaming-Ressourcen:**
   - Übergebene `XMLStreamWriter` / `XMLEventWriter` gehören dem Aufrufer: `StaxResultWriter` darf abschließend `flush()` aufrufen, aber **nicht** `close()`.

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 103.1: `StAXSource`-Unterstützung in `XmlTreeLoader`, `DagnyTransformer`, `DagnyTransformerFactory` & `DagnyXPathInputResolver` (`TD-02`)
1. **`XmlTreeLoader`-Erweiterung:**
   - Ergänze in [`XmlTreeLoader.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L220-L250) die öffentliche Methode `public NodeStore loadNodeStore(XMLStreamReader reader, WhitespaceFilter filter, String systemId) throws XMLStreamException`, die intern `loadWithBuilder(reader, filter, systemId, systemId, systemId, selectStreamBuilder())` nutzt.
2. **Neue Hilfsklasse `compiler/src/main/java/de/lyca/dagny/jaxp/StaxSourceLoader.java` (≤ 250 LOC):**
   - Unterstützt sowohl `StAXSource.getXMLStreamReader()` (direkte Einspeisung in `XmlTreeLoader`) als auch `StAXSource.getXMLEventReader()` (iterativ direkt in `NodeStoreBuilder`, ohne Zwischen-`String`).
   - Behandle beide möglichen Cursor-Anfangszustände sauber: `START_DOCUMENT` sowie einen bereits auf `START_ELEMENT` positionierten `XMLStreamReader` / `XMLEventReader`.
   - Liefere für `DagnyTransformerFactory.newTemplates(StAXSource)` eine saubere Konvertierung in ein Stylesheet-`InputSource` bzw. direkte Übergabe an `XsltLoader`.
3. **Anbindung in den drei Einstiegspunkten:**
   - [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L593-L650): `loadSourceToStore(...)` für `StAXSource` delegieren (und etwaige `AutoCloseable`-Off-Heap-Stores via `controller.trackResource(...)` registrieren).
   - [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L246-L267): `StAXSource` in `toInputSource(...)` unterstützen.
   - [`DagnyXPathInputResolver.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathInputResolver.java#L131-L165): `StAXSource` in `resolveSource(...)` unterstützen.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :runtime:test :compiler:test`
   - Commit: `feat(jaxp): add StAXSource support for XSLT stylesheets, transformation inputs, and XPath`

### Schritt 103.2: Iterativer `SaxResultWriter` & `StaxResultWriter` für `SAXResult` und `StAXResult` (`TD-02`)
1. **Neue Klasse `compiler/src/main/java/de/lyca/dagny/jaxp/SaxResultWriter.java` (≤ 300 LOC):**
   - Traversiert das aus `CaptureSerializer.constructComplexContentDocument()` gewonnene `NodeStore`-Dokument **100 % iterativ** (`ArrayDeque<Frame>`, analog zu [`DomResultWriter.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java#L81-L108)).
   - Feuert präzise SAX2-Events an `SAXResult.getHandler()`: `startDocument`, `startPrefixMapping`, `startElement` (mit `AttributesImpl`), `characters`, `processingInstruction`, `endElement`, `endPrefixMapping`, `endDocument`.
   - Feuert optional `comment(...)` (und ggf. CDATA-Grenzen) an `SAXResult.getLexicalHandler()` bzw. an `ContentHandler`, falls dieser `LexicalHandler` implementiert.
   - Saubere Scope-Verwaltung für Namespace-Bindings (Prefix-Mapping in Öffnungsreihenfolge starten und in umgekehrter Reihenfolge beenden).
2. **Neue Klasse `compiler/src/main/java/de/lyca/dagny/jaxp/StaxResultWriter.java` (≤ 300 LOC):**
   - Unterstützt sowohl `StAXResult.getXMLStreamWriter()` als auch `StAXResult.getXMLEventWriter()` (über `XMLEventFactory`) vollständig iterativ (`ArrayDeque<Frame>`).
   - Schreibt Namespace-Deklarationen (`writeNamespace` / `writeDefaultNamespace`), Attribute, Text, Kommentare, Processing Instructions und ruft abschließend `flush()` auf (ohne den Writer des Aufrufers zu schließen).
3. **Integration in `DagnyTransformer` & `DagnyTransformerFactory`:**
   - Verallgemeinere das bisherige `DOMResult`-Capture-Dispatch in [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L337-L370) und [`549–580`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L549-L580) schlank auf ein allgemeines Structured-Result-Dispatch (`DOMResult` | `SAXResult` | `StAXResult`), wobei [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) sicher ≤ 850 LOC bleibt.
   - Setze in [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L311-L316) `SAXResult.FEATURE`, `StAXSource.FEATURE` und `StAXResult.FEATURE` auf `true`.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :compiler:test`
   - Commit: `feat(jaxp): add iterative SAXResult and StAXResult adapters`

### Schritt 103.3: `DagnyTransformerFactory.getAssociatedStylesheet(...)` nach W3C-PI-Spezifikation (`TD-02`)
1. **Neue Klasse `compiler/src/main/java/de/lyca/dagny/jaxp/AssociatedStylesheetResolver.java` (≤ 300 LOC):**
   - Parst ausschließlich den XML-Prolog der Eingabe-`Source` (`StreamSource`, `SAXSource`, `DOMSource`, `StAXSource`) bis zum ersten `START_ELEMENT` über Woodstox mit aktiver `XmlSecurityPolicy`.
   - Extrahiert alle `<?xml-stylesheet ...?>`-PIs und parst deren Pseudo-Attribute (`href`, `type`, `title`, `media`, `charset`, `alternate` inkl. vordefinierter Entity-Referenzen `&amp;`, `&lt;`, `&quot;`, `&apos;` und numerischer Referenzen `&#...;`).
   - Filtert nach `media`, `title` und `charset` gemäß W3C *Associating Style Sheets with XML documents 1.0* und JAXP-Javadoc (`getAssociatedStylesheet`).
   - Löst `href` relativ zu `source.getSystemId()` auf — unter zwingender Prüfung gegen `XmlSecurityPolicy` (`ACCESS_EXTERNAL_STYLESHEET`, `FEATURE_SECURE_PROCESSING`) und Einbindung eines gesetzten `URIResolver`.
   - Gibt `null` zurück, wenn keine passende PI existiert; bei genau einem Treffer die aufgelöste `Source`; bei mehreren Treffern eine synthetische Wrapper-`StreamSource` mit `<xsl:import href="..."/>`.
2. **Anbindung in `DagnyTransformerFactory`:**
   - Ersetze die `UnsupportedOperationException` in [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L279-L282) durch den Aufruf von `AssociatedStylesheetResolver`.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :compiler:test`
   - Commit: `feat(jaxp): implement TransformerFactory.getAssociatedStylesheet with XmlSecurityPolicy hardening`

### Schritt 103.4: Umfassende Unit-, Deep-Nesting-, Security-Tests & Doku-Sync (`TD-02` schließen)
1. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/jaxp/JaxpSaxStaxAndAssociatedStylesheetTest.java` (≤ 450 LOC):**
   - `StAXSource` (`XMLStreamReader` & `XMLEventReader`, inkl. Position auf `START_DOCUMENT` und `START_ELEMENT`) für Stylesheet, Input-XML und `DagnyXPath`.
   - `SAXResult` (mit `ContentHandler` + `LexicalHandler`, Namespaces, Attributen, Kommentaren, PIs) und `StAXResult` (`XMLStreamWriter` & `XMLEventWriter`, inkl. Verify dass Aufrufer-Writer nicht geschlossen wird).
   - Deep-Nesting-Test mit **≥ 5.000 geschachtelten Elementen** durch `StAXSource` → `SAXResult` und `StAXSource` → `StAXResult` ohne `StackOverflowError`.
   - `getAssociatedStylesheet(...)`: einzelne PI, mehrere PIs (`<xsl:import>`-Wrapper), `media`/`title`/`charset`-Filter, relative URI-Auflösung, `URIResolver`, fehlende PI (`null`), ungültige Pseudo-Attribute sowie Blockierung über `FEATURE_SECURE_PROCESSING` / `ACCESS_EXTERNAL_STYLESHEET`.
   - `getFeature(...)`-Assertions für alle 8 `Source`/`Result`-Features (`StreamSource`, `StreamResult`, `SAXSource`, `SAXResult`, `DOMSource`, `DOMResult`, `StAXSource`, `StAXResult`).
2. **Dokumentation aktualisieren:**
   - Markiere `TD-02` in [`docs/architecture/11_risks_and_technical_debt.md`](../../docs/architecture/11_risks_and_technical_debt.md#L28) und [`docs/architecture_en/11_risks_and_technical_debt.md`](../../docs/architecture_en/11_risks_and_technical_debt.md#L28) als in Phase 103 geschlossen.
   - Aktualisiere [`README.md`](../../README.md), [`docs/architecture/03_system_scope_and_context.md`](../../docs/architecture/03_system_scope_and_context.md) und [`docs/architecture_en/03_system_scope_and_context.md`](../../docs/architecture_en/03_system_scope_and_context.md).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification check` (0 Regressionen, 0 Checkstyle-/Javadoc-/LOC-Verstöße)
   - Commit: `test(jaxp): verify SAX/StAX adapters, getAssociatedStylesheet, and close TD-02 in docs`

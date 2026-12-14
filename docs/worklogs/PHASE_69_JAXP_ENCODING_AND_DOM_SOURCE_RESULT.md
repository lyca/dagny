# Session Context: Phase 69 – JAXP `OutputProperties`-Encoding, `StreamResult(File)`-Fix & `DOMSource`/`DOMResult`-Support (`HIGH-JAXP1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 69** der Dagny-Architektur-Roadmap: **Behebung des hartkodierten UTF-8-Encoding-Bugs und des `StreamResult(File)`-URI-/File-Descriptor-Leaks in [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L282-L299) (`#L559-L572`) sowie vollständige Unterstützung für `DOMSource` und `DOMResult` in [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L513-L572) und [`DagnyTransformerFactory`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L220-L315) (inkl. `getFeature(DOMSource.FEATURE)` / `getFeature(DOMResult.FEATURE)`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Korrekter JAXP-Output-Contract:**
   - Bei `StreamResult(OutputStream)` und `StreamResult(File)` / `StreamResult(systemId)` muss das tatsächlich wirksame Encoding aus `effectiveProps.encoding()` (z. B. `<xsl:output encoding="ISO-8859-1"/>` oder `transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-16")`) verwendet werden — niemals blind `StandardCharsets.UTF_8`!
   - Bei selbst geöffnetem `Writer` für `StreamResult(systemId)` (z. B. `file:/...`) muss der URI sauber nach `Path` aufgelöst (`URI.create(sysId)` bei `file:`-Schema) **und** der `Writer` in einem `finally`-Block geschlossen werden (während vom Aufrufer bereitgestellte `Writer`/`OutputStream`s nur geflusht, nicht geschlossen werden!).
2. **Vollständige `DOMSource`/`DOMResult`-Integration:**
   - Nutze und erweitere [`DagnyDomBridge`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java) (ohne Duplizierung), um `DOMSource` sowohl als Stylesheet-Quelle (`DagnyTransformerFactory.newTemplates(DOMSource)`) als auch als Eingabedokument (`DagnyTransformer.transform(DOMSource, Result)`) zu verarbeiten, und `DOMResult` als Transformationsziel (via `CaptureSerializer` / direkter `DomResultSerializer`, der W3C-DOM-Knoten in `DOMResult.getNode()` bzw. ein neues `Document` schreibt).
   - [`DagnyTransformerFactory.getFeature`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L298-L311) gibt für `DOMSource.FEATURE` und `DOMResult.FEATURE` wahrheitsgemäß `true` zurück.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-JAXP1`)

1. **Encoding-Mismatch & `StreamResult(File)`-Crash/FD-Leak in [`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L282-L299) (`#L559-L572`):**
   - `getResultWriter(xmlResult)` wird in Zeile 282 **vor** `resolveOutputProperties(...)` (Zeile 286) aufgerufen und erzwingt in `#L565` & `#L568` `StandardCharsets.UTF_8`.
   - Ergebnis bei `<xsl:output encoding="ISO-8859-1"/>` + `new StreamResult(byteArrayOutputStream)`: Prolog behauptet `encoding="ISO-8859-1"`, aber die Bytes im Stream sind UTF-8!
   - `new StreamResult(file)` setzt im JDK `systemId = file.toURI().toASCIIString()` (`"file:/..."`). Zeile 568 ruft `new File("file:/...")` auf → `FileNotFoundException`! Zudem wird der geöffnete `FileWriter` in `finishTransformOutput` (`#L496`) nur `flush()`ed und **nie** `close()`d (FD-Leak).
2. **Kein `DOMSource`/`DOMResult`-Support in `DagnyTransformer` & `DagnyTransformerFactory`:**
   - [`DagnyTransformer.java#L556`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L556), [`#L571`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L571) und [`DagnyTransformerFactory.java#L259`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L259) werfen `UnsupportedOperationException` für `DOMSource` und `DOMResult`.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 69.1: Korrektes `OutputProperties`-Encoding & `StreamResult(File)`-Handling in `DagnyTransformer` (`HIGH-JAXP1`)
1. **Fix in [`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L282-L300) (`#L486-L572`):**
   - Ermittle `effectiveProps` **zuerst**, löse daraus `Charset charset = resolveCharset(effectiveProps.encoding())` (Fallback `StandardCharsets.UTF_8` bei `null`/leer; ungültiges Encoding → `DynamicError("SESU0007", ...)` bzw. `TransformerException`).
   - Übergib `charset` an `openResultWriter(xmlResult, charset)` (Rückgabe z. B. `record OpenedWriter(Writer writer, boolean ownsResource)`):
     - `StreamResult.getWriter()` → `ownsResource = false` (nicht schließen, nur flushen).
     - `StreamResult.getOutputStream()` → `new OutputStreamWriter(os, charset)`, `ownsResource = false` (nur flushen, Stream gehört Aufrufer).
     - `StreamResult.getSystemId()` → löse `file:`-URI sauber via `Path.of(URI.create(sysId))` (bzw. `Path.of(sysId)` für reine Pfade) auf, öffne `Files.newBufferedWriter(path, charset)` mit `ownsResource = true` und schließe in `finally`!
     - Beachte auch `byte-order-mark="yes"` / UTF-16-Handling: Verifiziere, dass `XmlSerializer` + `OutputStreamWriter(charset)` keine doppelten BOMs erzeugt.
2. **Tests & Commit:**
   - Unit-Tests in `JaxpEncodingAndResultTest`:
     - `<xsl:output encoding="ISO-8859-1"/>` mit Umlauten (`äöü`) in `StreamResult(ByteArrayOutputStream)` → exakte ISO-8859-1-Bytes (z. B. `0xE4`, `0xF6`, `0xFC`) und gültiges XML.
     - `transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-16BE")` in `StreamResult(ByteArrayOutputStream)` → exakte UTF-16BE-Bytes.
     - `new StreamResult(tempFile.toFile())` → schreibt Datei erfolgreich, Datei ist nach `transform()` geschlossen und enthält das erwartete Ergebnis.
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(jaxp): honor OutputProperties encoding and fix file URI handling/closing for StreamResult`

### Schritt 69.2: `DOMSource` & `DOMResult` Support in `DagnyTransformer` & `DagnyTransformerFactory` (`HIGH-JAXP1`)
1. **`DOMSource`-Support:**
   - In [`DagnyTransformer.loadSourceToStore`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L513-L557): Wenn `source instanceof DOMSource domSource`, konvertiere `domSource.getNode()` via `DagnyDomBridge.fromDomNode(domSource.getNode(), overlay)` (respektiere `WhitespaceFilter` und `domSource.getSystemId()` als Document-/Base-URI).
   - In [`DagnyTransformerFactory.newTemplates`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L190-L260): Wenn `source instanceof DOMSource domSource`, lade den DOM-Baum direkt über `DagnyDomBridge` / serialisierte `InputSource` (oder direkt als `FlatNodeStore` in `XsltLoader`), inkl. `domSource.getSystemId()`.
2. **`DOMResult`-Support:**
   - Erstelle einen kompakten Helper `DomResultWriter` (in `de.lyca.dagny.jaxp`, `<= 200 LOC`), der das transformierte `NodeStore`-Ergebnis (aus `CaptureSerializer`, oder direkt als `XmlSerializer`-Adapter) in das Ziel-`DOMResult` überträgt:
     - Wenn `domResult.getNode() == null`: erzeuge ein neues namespace-bewusstes `org.w3c.dom.Document` via `DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument()` und setze es per `domResult.setNode(doc)`.
     - Wenn `domResult.getNode()` bereits ein `Document`, `DocumentFragment` oder `Element` ist: hänge die erzeugten Kinder (inkl. `domResult.getNextSibling()` falls gesetzt, gem. JAXP-Spec) korrekt mit `createElementNS` / `setAttributeNS` / `createTextNode` / `createComment` / `createProcessingInstruction` ein.
   - Aktualisiere [`DagnyTransformerFactory.getFeature`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L298-L311): `DOMSource.FEATURE` und `DOMResult.FEATURE` → `true`.
3. **Tests & Commit:**
   - Unit-Tests in `JaxpDomSourceResultTest`:
     - `DOMSource` (sowohl als Eingabe-XML als auch als Stylesheet-`DOMSource`) → `StreamResult` und `DOMResult` (mit `node == null`, bestehendem `Document`, bestehendem `Element` und `DocumentFragment`, inkl. Namespaces, Attributen, Kommentaren, PIs).
     - `factory.getFeature(DOMSource.FEATURE) == true` und `factory.getFeature(DOMResult.FEATURE) == true`.
   - `./scripts/gradle_compact.py check`
   - Commit: `feat(jaxp): support DOMSource and DOMResult in DagnyTransformerFactory and DagnyTransformer`

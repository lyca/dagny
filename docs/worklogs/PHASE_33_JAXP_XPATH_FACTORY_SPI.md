# Session Context: Phase 33 – JAXP `XPathFactory` SPI & Standalone XPath 3.1 API

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 33** der Dagny-Architektur-Roadmap: **Implementierung einer vollständigen JAXP `javax.xml.xpath.XPathFactory`-Fassade (`DagnyXPathFactory`, `DagnyXPath`, `DagnyXPathExpression`) inkl. ServiceLoader-SPI-Registrierung sowie einer modernen, typisierten Standalone-XPath-3.1-API für Java-25-Anwendungen, um die in [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) dokumentierte Lücke „XPath-Only-SPI (`XPathFactory`)" vollständig zu schließen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen grün bleiben.
2. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
3. **Thread-Safety & Immutability:** Kompilierte XPath-Ausdrücke müssen ebenso wie `DagnyTemplates` thread-safe und allokationsarm auf dem `FlatNodeStore` ausführbar sein.
4. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (33.1, 33.2) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Technische Schuld laut `11_risks_and_technical_debt.md`

In Abschnitt 11.2 von [`11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) ist festgehalten:
> **XPath-Only-SPI (`XPathFactory`):** `:compiler` registriert ausschließlich `javax.xml.transform.TransformerFactory`, nicht `javax.xml.xpath.XPathFactory`. Für reine Java-XPath-3.1-Nutzung ohne XSLT existiert derzeit keine JAXP-`XPathFactory`-Fassade.

Obwohl Dagny über einen vollständigen XPath-3.1-Parser, -Bytecode-Compiler und -Evaluator verfügt (> 99,5 % QT3-Konformität inkl. Maps, Arrays, Higher-Order Functions, JSON), können Java-Anwendungen XPath 3.1 derzeit nicht direkt über das Standard-JAXP-Interface `javax.xml.xpath.*` nutzen.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 33.1: Implementierung von `DagnyXPathFactory`, `DagnyXPath` & `DagnyXPathExpression`
1. **Neues Paket `de.lyca.dagny.jaxp.xpath` (oder Erweiterung von `de.lyca.dagny.jaxp`) im Modul `:compiler`:**
   - **`DagnyXPathFactory` (`extends javax.xml.xpath.XPathFactory`):**
     - Unterstützt das Standard-Objektmodell `XPathFactory.DEFAULT_OBJECT_MODEL_URI` (`http://java.sun.com/jaxp/xpath/dom`) sowie ein natives Dagny-Objektmodell `https://lyca.de/dagny/xpath/nodestore` (`FlatNodeStore` / `Sequence`).
     - Verwaltet `XPathVariableResolver`, `XPathFunctionResolver` und Feature-Flags (`XMLConstants.FEATURE_SECURE_PROCESSING`).
   - **`DagnyXPath` (`implements javax.xml.xpath.XPath`):**
     - Unterstützt `setNamespaceContext(NamespaceContext)`, `setXPathVariableResolver(...)`, `setXPathFunctionResolver(...)`.
     - Kompiliert XPath-3.1-Ausdrücke über `XPathParser` (inkl. statischer Variablen-/Namespace-Auflösung) in wiederverwendbare `DagnyXPathExpression`-Instanzen.
   - **`DagnyXPathExpression` (`implements javax.xml.xpath.XPathExpression`):**
     - Unterstützt sowohl das klassische JAXP `evaluate(Object item, QName returnType)` (`XPathConstants.STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`) als auch das moderne Java `evaluateExpression(Object item, Class<T> type)` (`String.class`, `Double.class`, `Integer.class`, `Long.class`, `Boolean.class`, `XPathEvaluationResult.class`, `Sequence.class`, `Item.class`).
     - Akzeptiert als Kontext-Input wahlweise:
       - `org.xml.sax.InputSource`, `javax.xml.transform.Source` (`StreamSource`, `DOMSource`), `java.io.Reader`, `java.io.InputStream` (wird direkt via `XmlTreeLoader` in den `FlatNodeStore` geladen),
       - `org.w3c.dom.Node` (Konvertierung in `FlatNodeStore` bzw. DOM-Adapter für Rückgabe von `XPathConstants.NODE`/`NODESET`),
       - oder direkt einen Dagny `NodeStore` / `NodeItem` / `Item` / `Sequence` für Zero-Copy-Performance!
2. **ServiceLoader-SPI-Registrierung:**
   - Lege `compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory` mit dem Eintrag `de.lyca.dagny.jaxp.DagnyXPathFactory` an.
3. **Commit:** `feat(jaxp): implement JAXP XPathFactory, XPath, and XPathExpression SPI for XPath 3.1`

### Schritt 33.2: Umfassende Unit-Tests & Dokumentations-Update (`README.md` & `arc42`)
1. **Unit-Tests (`DagnyXPathFactoryTest`):**
   - Teste ServiceLoader-Discovery (`XPathFactory.newInstance()`), `NamespaceContext`-Bindungen, `XPathVariableResolver`, `XPathFunctionResolver`, alle `XPathConstants`-Rückgabetypen (`STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`), Java-Typen via `evaluateExpression(..., Class<T>)` sowie moderne XPath-3.1-Features (Maps `map{'a': 1}?a`, Arrays `[10, 20, 30](2)`, Higher-Order Functions `for-each(1 to 3, function($x) { $x * $x })`, Arrow-Operator `"hello" => upper-case()`, `parse-json`).
   - Teste nebenläufige Auswertung derselben `DagnyXPathExpression` bzw. Thread-Sicherheit auf einem geteilten `FlatNodeStore`.
2. **Dokumentations-Update:**
   - Ergänze ein prägnantes Quickstart-Beispiel für Standalone-XPath-3.1 (`XPathFactory`) in [`README.md`](file:///projects/dagny/README.md).
   - Aktualisiere [`docs/architecture/03_system_scope_and_context.md`](file:///projects/dagny/docs/architecture/03_system_scope_and_context.md), [`05_building_block_view.md`](file:///projects/dagny/docs/architecture/05_building_block_view.md) und entferne den Punkt „XPath-Only-SPI (`XPathFactory`)" aus [`11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md).
3. **Commit:** `test(jaxp): add DagnyXPathFactory unit tests and document XPath 3.1 SPI in README and arc42`

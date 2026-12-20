# Session Context: Phase 96 – Unit-Test-Ausbau für XSLT-3.0-Packages, JAXP-XPath-SPI & Compiler-Randbereiche (`TEST-COMP`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 96** der Dagný-Architektur-Roadmap: **Schließung der verbleibenden kritischen Unit-Test-Lücken im `:compiler`-Modul — insbesondere für das öffentliche JAXP-XPath-3.1-SPI ([`de.lyca.dagny.jaxp.xpath`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath), `60,3 %` Line und **0 % Abdeckung durch W3C/QT3**!), die XSLT-3.0-Package-Validierung ([`PackageOverrideValidator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageOverrideValidator.java) `18,6 %`, [`PackageLinker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java) `38,5 %`) sowie [`GlobalVariableDependencySorter.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/GlobalVariableDependencySorter.java) (`32,0 %`) und [`StaticContentSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StaticContentSerializer.java) (`3,6 %`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Fokus auf echte Risiko- und Fehlerpfade:**
   - **JAXP XPath 3.1 SPI** ist eine öffentliche Endanwender-API (`javax.xml.xpath.*`), die von weder W3C XSLT noch QT3 getestet wird! Alle `XPathConstants` (`STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`), DOM-Adapter-Methoden (`DagnyDomDocument`, `DagnyDomElement`, `DagnyDomNode`, `DagnyDomNodeList`), `DagnyDomBridge`, `InputSource`-/DOM-/`NodeItem`-Eingaben, `NamespaceContext`, `XPathVariableResolver`, `XPathFunctionResolver`, `XPathEvaluationResult` (Java 9+ API) und Fehlerfälle (`XPathExpressionException`, `XPathFactoryConfigurationException`, `FEATURE_SECURE_PROCESSING`) müssen direkt abgesichert sein.
   - **XSLT-3.0-Packages:** Alle Sichtbarkeits- und Override-Konflikte (`XTSE3000`–`XTSE3075`: `final`-Override-Verbot, unimplementierte `abstract`-Komponenten, Signatur-Mismatches bei `xsl:override`, `xsl:accept`, `xsl:expose`, `xsl:original`, Version-Range-Matching, zyklische `xsl:use-package`-Abhängigkeiten).
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `jacocoAggregatedReport`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 500 LOC pro neuer Testklasse).
3. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`TEST-COMP`)

1. **Aggregierte JaCoCo-Coverage der betroffenen `:compiler`-Bereiche:**
   - [`de.lyca.dagny.jaxp.xpath`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath): **60,3 % Line** (`657 / 1.090`, `433` missed), **53,3 % Branch** — 8 Hauptklassen, **0** Testdateien im Paket `jaxp.xpath` (nur indirekt durch `jaxp/DagnyXPathFactoryTest` & `DagnyXPathDomAdapterTest` gestreift).
   - [`PackageOverrideValidator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageOverrideValidator.java): **18,6 % Line** (`271/333` missed), **15,0 % Branch** (`323/380` missed).
   - [`PackageLinker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java): **38,5 % Line** (`240/390` missed), **23,2 % Branch**.
   - [`GlobalVariableDependencySorter.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/GlobalVariableDependencySorter.java): **32,0 % Line** (`388/571` missed), **36,0 % Branch**.
   - [`StaticContentSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StaticContentSerializer.java): **3,6 % Line** (`134/139` missed), **1,1 % Branch**.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 96.1: Unit-Tests für `PackageOverrideValidator`, `PackageLinker`, `GlobalVariableDependencySorter` & `StaticContentSerializer` (`TEST-COMP`)
1. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/compiler/xslt/loader/PackageValidationAndLinkingTest.java` (≤ 450 LOC):**
   - Teste `xsl:package` + `xsl:use-package` mit `xsl:accept`, `xsl:override`, `xsl:expose`, `xsl:original`:
     - Überschreiben von `public`-/`abstract`-Templates, Funktionen, Attribut-Sets, Variablen und Parametern.
     - Fehlerfälle: Überschreiben von `final`-/`private`-Komponenten (`XTSE3060`/`XTSE3058`), fehlende Implementierung von `abstract`-Komponenten (`XTSE3080`), inkompatible Funktions-/Template-Signaturen bei `xsl:override` (`XTSE3070`), `xsl:expose`-Konflikte (`XTSE3010`/`XTSE3020`), `xsl:accept`-Wildcard-Regeln (`*`, `prefix:*`, `*:local`), mehrstufige Package-Ketten (A → B → C), Diamant-Abhängigkeiten, Zyklen (`XTSE3005`), Package-Versionsauflösung (`1.*`, `1.0-2.0`, `*`).
2. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/compiler/codegen/GlobalVariableDependencyAndStaticContentTest.java` (≤ 400 LOC):**
   - Teste `GlobalVariableDependencySorter`: komplexe Vorwärtsreferenzen über Templates, Funktionen, `xsl:key`, `xsl:attribute-set`, `xsl:variable`/`xsl:param`-Ketten, indirekte Zyklen (`XTDE0640`), Shadowing durch lokale Variablen (kein falscher Zyklus!) und statische `static="yes"`-Variablen.
   - Teste `StaticContentSerializer` (statische XML-/HTML-/Text-Fragment-Serialisierung, Escaping, Attribute, Namespaces, Kommentare, PIs — und prüfe dabei zugleich, ob Teile von `StaticContentSerializer` toter Code sind, der ggf. entfernt werden kann!).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `test(compiler): add unit tests for package override validation, linking, global variable dependency sorting, and static content serialization`

### Schritt 96.2: Umfassende Unit-Tests für das JAXP-XPath-3.1-SPI (`de.lyca.dagny.jaxp.xpath`) (`TEST-COMP`)
1. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/jaxp/xpath/DagnyXPathSpiCoverageTest.java` (≤ 450 LOC):**
   - Teste alle Klassen in `de.lyca.dagny.jaxp.xpath`:
     - `DagnyXPathInputResolver`: `InputSource` (Reader, InputStream, SystemId), `org.w3c.dom.Document`/`Element`/`Attr`/`Text`/`DocumentFragment`, `NodeItem`, `null` (Kontext-freies XPath wie `1 + 2`), ungültige Typen.
     - `DagnyXPathResultConverter`: alle `XPathConstants` (`STRING`, `NUMBER`, `BOOLEAN`, `NODE`, `NODESET`) + Java-9+ `evaluateExpression(..., Class<T>)` (`Boolean`, `Double`, `Integer`, `Long`, `String`, `Node`, `XPathNodes`, `XPathEvaluationResult`), leere Sequenzen, gemischte Sequenzen, `NaN`/`Infinity`, Konvertierungsfehler.
     - `DagnyDomBridge` & `DagnyDomDocument`/`Element`/`Node`/`NodeList`: Traversierung (`getParentNode`, `getChildNodes`, `getFirstChild`, `getLastChild`, `getPreviousSibling`, `getNextSibling`, `getAttributes`, `getAttribute`, `getAttributeNS`, `hasAttribute`, `getElementsByTagName`, `getElementsByTagNameNS`, `getNamespaceURI`, `getPrefix`, `getLocalName`, `getTextContent`, `isSameNode`, `compareDocumentPosition`, Read-Only-`DOMException` auf Mutationsmethoden).
     - `DagnyXPathCompiler`: Custom `NamespaceContext`, `XPathVariableResolver`, `XPathFunctionResolver`, Default-Namespace, `FEATURE_SECURE_PROCESSING`, Syntax-/Typfehler (`XPathExpressionException`).
2. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport` (Ziel: `de.lyca.dagny.jaxp.xpath` von `60,3 %` auf **≥ 85 % Line**, `:compiler` gesamt **≥ 79 % Line**).
   - `./scripts/gradle_compact.py check`
   - Commit: `test(jaxp): add comprehensive unit test coverage for JAXP XPath 3.1 SPI and DOM bridge`

# Session Context: Phase 56 – JAXP `FEATURE_SECURE_PROCESSING`, XXE-/Billion-Laughs-Härtung & `getFeature` (`HIGH-SEC1`, `MEDIUM-J1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 56** der Dagny-Architektur-Roadmap: **Absicherung von [`XmlTreeLoader`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L131-L141) und [`DtdMetadata`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/DtdMetadata.java#L178-L200) gegen Local-File-XXE (`file:///etc/passwd`) und Billion-Laughs-Entity-Expansion-Angriffe sowie vollständige, JAXP-konforme Implementierung von [`DagnyTransformerFactory.setFeature`/`getFeature`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L199-L206) und `XMLConstants.ACCESS_EXTERNAL_DTD` / `ACCESS_EXTERNAL_STYLESHEET`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Defense in Depth ohne W3C-Test-Regression:** `XMLConstants.FEATURE_SECURE_PROCESSING` (inkl. `ACCESS_EXTERNAL_DTD` / `ACCESS_EXTERNAL_STYLESHEET`) muss reale, durchsetzbare Schutzgrenzen konfigurieren — bei aktivem Secure Processing dürfen **weder** `http://` noch lokale `file://`-Entities aufgelöst werden, und Entity-Expansion-Bomben („Billion Laughs“) müssen über Woodstox-Limits stets (auch im Standardmodus mit vernünftigen Grenzen) abgeblockt werden.
2. **Korrekter JAXP-Contract:** `DagnyTransformerFactory.getFeature(...)` muss für unterstützte Standard-JAXP-Features (`StreamSource.FEATURE`, `StreamResult.FEATURE`, `SAXSource.FEATURE`, `XMLConstants.FEATURE_SECURE_PROCESSING`) wahrheitsgemäß `true`/`false` zurückgeben statt pauschal `false`, und `setFeature` darf kein leerer No-Op mehr sein.
3. **Thread-Safe & Immutable Propagation:** Sicherheitseinstellungen der Factory werden als unveränderliche `SecurityPolicy` in `CompileOptions` und `TransformOptions` bis zu `XmlTreeLoader`, `XsltLoader`, `SourceDocumentLoader` und `UnparsedTextRuntime` durchgereicht — keine globalen statischen Flags!
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. aller W3C-DTD-/Entity-Tests wie `unparsed-entity-uri`, `id`, `doc`) muss grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-SEC1`, `MEDIUM-J1`)

1. **`HIGH-SEC1` (Local-File-XXE & fehlende Entity-Expansion-Limits):**
   - [`XmlTreeLoader.createDefaultFactory()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L131-L141) setzt pauschal `IS_SUPPORTING_EXTERNAL_ENTITIES = Boolean.TRUE`, `SUPPORT_DTD = Boolean.TRUE` und `P_MAX_ATTRIBUTE_SIZE = Integer.MAX_VALUE` ohne Woodstox-Entity-Expansion-Limits (`P_MAX_ENTITY_COUNT`, `P_MAX_ENTITY_DEPTH`).
   - [`DtdMetadata.createSafeDtdResolver()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/DtdMetadata.java#L178-L200) blockiert nur Nicht-`file`-Schemata (`http://`, `https://`), lässt aber beliebige lokale `file:///etc/passwd`-Entities über `return null;` durch Woodstox' nativen Dateisystem-Resolver laden!
2. **`MEDIUM-J1` (`DagnyTransformerFactory.setFeature`/`getFeature` sind Stubs):**
   - [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L199-L206):
     ```java
     @Override
     public void setFeature(String name, boolean value) throws TransformerConfigurationException {
         // Feature configuration
     }
     @Override
     public boolean getFeature(String name) {
         return false;
     }
     ```
   - Standard-JAXP-Anwendungen (z. B. Spring, Apache Camel, Jakarta XML), die `factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)` oder `factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")` setzen, wähnen sich in Sicherheit, obwohl die Einstellung stillschweigend ignoriert wird!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 56.1: `XmlSecurityPolicy`, Entity-Expansion-Limits & XXE-Resolver-Härtung (`HIGH-SEC1`)
1. **Unveränderliches `XmlSecurityPolicy`-Record in `de.lyca.dagny.runtime.loader` einführen:**
   - Felder z. B.:
     - `boolean secureProcessing`
     - `Set<String> allowedExternalDtdProtocols` (z. B. leer `""` bei `secureProcessing == true`, `"file"` im lokalen Kompatibilitätsmodus, oder `"all"`)
     - `Set<String> allowedExternalStylesheetProtocols`
     - `int maxEntityCount` (Standard z. B. `10_000`, bei `secureProcessing` z. B. `1_000`)
     - `int maxEntityDepth` (Standard z. B. `64`, bei `secureProcessing` z. B. `16`)
     - `int maxAttributeSize` (vernünftiges Limit bei `secureProcessing`, z. B. `10 MB`)
   - Vordefinierte Konstanten: `XmlSecurityPolicy.DEFAULT` (mit aktivem Billion-Laughs-Schutz & Blockade von Netzwerk-Entities; kompatibel mit W3C-DTD-Tests) und `XmlSecurityPolicy.STRICT_SECURE` (blockiert **alle** externen Entities inkl. `file://` sowie Netzwerk-Zugriffe).
2. **Härtung von [`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L131-L141) & [`DtdMetadata.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/DtdMetadata.java#L178-L200):**
   - Setze auf `WstxInputFactory` stets `WstxInputProperties.P_MAX_ENTITY_COUNT` und `WstxInputProperties.P_MAX_ENTITY_DEPTH` aus der aktiven `XmlSecurityPolicy`.
   - Ersetze `DtdMetadata.createSafeDtdResolver()` durch `DtdMetadata.createDtdResolver(XmlSecurityPolicy policy)`:
     - Wenn `allowedExternalDtdProtocols` leer ist (`""` / `STRICT_SECURE`), blockiere **jede** externe Entity/DTD (auch `file://` und relative Pfade!) deterministisch (entweder `IS_SUPPORTING_EXTERNAL_ENTITIES = false` + strikter Resolver, der `XMLStreamException` wirft oder leeren Stream gemäß JAXP-Policy liefert).
     - Prüfe Protokoll-Whitelists (z. B. `"file"`, `"http"`, `"all"`) exakt gemäß `XMLConstants.ACCESS_EXTERNAL_DTD`-Spezifikation.
3. **Commit:** `fix(runtime): add XmlSecurityPolicy with entity expansion limits and strict external DTD/XXE blocking`

### Schritt 56.2: Vollständige JAXP `setFeature`/`getFeature` & `ACCESS_EXTERNAL_*` in `DagnyTransformerFactory` (`MEDIUM-J1`)
1. **Implementierung in [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L199-L252):**
   - `getFeature(String name)`:
     - `StreamSource.FEATURE`, `StreamResult.FEATURE`, `SAXSource.FEATURE` → `true`
     - `XMLConstants.FEATURE_SECURE_PROCESSING` → aktueller Status (`boolean secureProcessing`)
     - andere / `null` → `false` (oder `NullPointerException` bei `null` gemäß JAXP-Javadoc prüfen).
   - `setFeature(String name, boolean value)`:
     - `XMLConstants.FEATURE_SECURE_PROCESSING` → schaltet `XmlSecurityPolicy` auf `STRICT_SECURE` (bzw. zurück auf `DEFAULT`), inkl. automatischer Einschränkung von `ACCESS_EXTERNAL_DTD = ""` und `ACCESS_EXTERNAL_STYLESHEET = ""` (sofern nicht explizit überschrieben).
     - Unbekannte Features → `TransformerConfigurationException` (statt stillem Ignorieren, gemäß JAXP-Spec!).
   - `setAttribute`/`getAttribute`:
     - Unterstütze `XMLConstants.ACCESS_EXTERNAL_DTD` und `XMLConstants.ACCESS_EXTERNAL_STYLESHEET`.
2. **Propagation durch `CompileOptions` → `XsltLoader` & `TransformOptions` → `DagnyTransformer` / `SourceDocumentLoader`:**
   - Reiche die aktive `XmlSecurityPolicy` an alle `XmlTreeLoader`-Instanzen (Stylesheet-Laden, Eingabedokument, `fn:doc()` / `fn:document()`, `fn:parse-xml()`, `xsl:source-document`) sowie bei `xsl:import`/`xsl:include` (`ACCESS_EXTERNAL_STYLESHEET`) weiter.
   - Stelle sicher, dass `fn:transform()` die `XmlSecurityPolicy` des aufrufenden `Controller`s erbt (kein Sandbox-Escape über `fn:transform()`!).
3. **Security- & JAXP-Tests:**
   - Teste `FEATURE_SECURE_PROCESSING = true`:
     - Local-File-XXE (`<!ENTITY xxe SYSTEM "file:///...">` auf eine echte temporäre Datei) darf den Dateiinhalt **nicht** preisgeben!
     - SSRF-XXE (`http://127.0.0.1:...`) wird blockiert.
     - Billion-Laughs-Payload (exponentielle Entity-Expansion) bricht schnell und sicher ab (kein OOM / CPU-Hänger), sowohl im Default- als auch im Secure-Modus!
     - `ACCESS_EXTERNAL_STYLESHEET = ""` blockiert externe `xsl:import`/`xsl:include`.
   - Teste `getFeature(StreamSource.FEATURE)`, `getFeature(StreamResult.FEATURE)`, `getFeature(SAXSource.FEATURE)`, `getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)` sowie `setFeature("unknown", true)` → `TransformerConfigurationException`.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `feat(jaxp,compiler): implement JAXP FEATURE_SECURE_PROCESSING, getFeature, and ACCESS_EXTERNAL_* enforcement`

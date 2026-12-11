# Session Context: Phase 58 – Runtime-I/O-Security (`XmlSecurityPolicy`), HTTP-Timeouts & Parser-Limit-Konsistenz (`HIGH-SEC2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 58** der Dagny-Architektur-Roadmap: **Schließung der verbleibenden SSRF-/Local-File-Read-Lücken in Runtime-I/O-Funktionen (`fn:doc`, `fn:document`, `xsl:source-document`, `fn:unparsed-text*`, `fn:stream-available`, `SerializationParameterParser`, `DagnyXPathInputResolver`, `ModuleReader`) bei aktivem `FEATURE_SECURE_PROCESSING`, Vereinheitlichung sicherer HTTP-Timeouts für alle `URL.openStream()`-Aufrufe sowie konsequente Durchsetzung von `XmlSecurityPolicy`-Limits in [`ParseXmlFragmentFunction`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ParseXmlFragmentFunction.java#L38-L46) und [`StreamingSourceRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L37-L51)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Lückenloses Secure-Processing-Boundary:** Wenn `XmlSecurityPolicy.STRICT_SECURE` (`FEATURE_SECURE_PROCESSING = true`) aktiv ist, dürfen nicht nur externe DTDs und `xsl:import`/`xsl:include` geblockt werden, sondern **auch** beliebige lokale Dateizugriffe (`file:///etc/passwd`) und Netzwerk-SSRF (`http://169.254.169.254/...`) über `fn:doc`, `fn:document`, `fn:unparsed-text`, `fn:unparsed-text-lines`, `fn:unparsed-text-available`, `xsl:source-document`, `fn:stream-available` und `SerializationParameterParser`! Explizit in-memory über `Controller.registerResource(...)` gemappte Ressourcen bleiben zulässig.
2. **Keine unbegrenzten HTTP-Streams:** Kein Produktionscode darf mehr nacktes `url.openStream()` ohne Connect-/Read-Timeouts und Redirect-Begrenzung aufrufen.
3. **Keine W3C-/QT3-Regressionen:** Im `XmlSecurityPolicy.DEFAULT`-Modus bleiben bestehende lokale `file://`- und Test-Ressourcenzugriffe kompatibel, damit `./scripts/gradle_compact.py check` vollständig grün bleibt.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-SEC2`)

1. **Runtime-I/O umgeht `XmlSecurityPolicy` im `STRICT_SECURE`-Modus:**
   - [`SourceDocumentLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/SourceDocumentLoader.java#L95-L104) & [`#L229-L257`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/SourceDocumentLoader.java#L229-L257): `xsl:source-document` und `fn:doc()` prüfen `policy` erst beim XML-Parsen (für DTDs), öffnen zuvor aber uneingeschränkt beliebige `file://`- und `http(s)://`-URIs.
   - [`UnparsedTextRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/UnparsedTextRuntime.java#L203-L213): `fn:unparsed-text*` liest beliebige Dateien (`Files.readAllBytes`) und HTTP-URLs (`loadHttpBytes`), ohne `ctrl.xmlSecurityPolicy()` zu prüfen.
   - [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L118-L132) & [`#L228`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L228): `fn:stream-available` und `openStream` öffnen ebenfalls ungeprüft `file://` und `http(s)://`.
   - [`SerializationParameterParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java#L82-L96) und [`DagnyXPathInputResolver.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathInputResolver.java#L184-L192): laden externe URIs ohne Protokoll-Whitelist-Check.
2. **Fehlende HTTP-Connect-/Read-Timeouts:**
   - Nackte `toURL().openStream()`-Aufrufe existieren in [`SourceDocumentLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/SourceDocumentLoader.java#L101) (`#L101`, `#L256`), [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L129) (`#L129`, `#L228`), [`SerializationParameterParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java#L87), [`ModuleReader.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleReader.java#L110) (`#L110`, `#L122`), [`ModuleIncludeHelper.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleIncludeHelper.java#L121) (`#L121`, `#L145`) und [`DagnyXPathInputResolver.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathInputResolver.java#L186). Nur [`UnparsedTextRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/UnparsedTextRuntime.java#L221-L260) setzt Timeouts und prüft Redirect-Schemata.
3. **Inkonsistente Parser-Limits:**
   - [`ParseXmlFragmentFunction.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ParseXmlFragmentFunction.java#L38-L46) nutzt eine statische `FRAGMENT_FACTORY`, die `policy.maxAttributeSize()` aus dem aktiven `Controller` ignoriert.
   - [`StreamingSourceRuntime.createInputFactory()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L37-L51) überschreibt die `XmlSecurityPolicy.DEFAULT`-Limits (10 000 / 64) ohne Not auf 100 000 / 500.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 58.1: `XmlSecurityPolicy`-Erweiterung & zentraler sicherer HTTP-/Resource-Helper (`HIGH-SEC2`)
1. **Erweitere [`XmlSecurityPolicy.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java):**
   - Füge `Set<String> allowedExternalResourceProtocols` (inkl. `allowsExternalResource(String scheme)`, `accessExternalResources()`, `withAllowedExternalResources(String protocols)`) hinzu:
     - `DEFAULT`: `ALLOW_ALL_PROTOCOLS` (kompatibel mit W3C/QT3-Suite und regulärem JAXP-Betrieb).
     - `STRICT_SECURE`: `Set.of()` (blockiert alle externen `file://`- und `http(s)://`-Ressourcenleser bei `FEATURE_SECURE_PROCESSING = true`).
   - Ergänze einen Abwärtskompatibilitäts-freien (direkt aktualisierten) kanonischen Konstruktor und ggf. ein Factory-Attribut (z. B. `"access-external-resources"` in `DagnyTransformerFactory`, falls über JAXP überschreibbar).
2. **Zentraler HTTP-Resource-Helper `SafeHttpLoader` (in `de.lyca.dagny.runtime.loader`):**
   - Extrahiere die gehärtete HTTP-Logik (Connect-Timeout, Read-Timeout, max. 5 Redirects, Protokoll-Check auf jedem Redirect-Hop gegen `XmlSecurityPolicy` bzw. `http`/`https`-Whitelist) in eine kleine Utility-Klasse (`<= 150 LOC`).
   - Stelle `openStream(URI uri, ...)` und `readAllBytes(URI uri, ...)` bereit, und entferne die duplizierte `loadHttpBytes`-Logik aus [`UnparsedTextRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/UnparsedTextRuntime.java#L221-L260).
3. **Commit:** `feat(runtime): add external resource policy and timeout-hardened HTTP loader`

### Schritt 58.2: Durchgängige Durchsetzung in Runtime-I/O, XPath/XSLT-Loadern & Parser-Limits (`HIGH-SEC2`)
1. **Policy-Enforcement + `SafeHttpLoader` an allen I/O-Einstiegspunkten:**
   - [`SourceDocumentLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/SourceDocumentLoader.java): Prüfe `policy.allowsExternalResource(scheme)` vor jedem nicht-gemappten Dateisystem-/Netzwerkzugriff (wirft `DynamicError("FODC0002", ...)`). Ersetze `toURL().openStream()` durch `SafeHttpLoader`.
   - [`UnparsedTextRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/UnparsedTextRuntime.java): Prüfe `policy.allowsExternalResource(scheme)` vor `loadBytes` (wirft `DynamicError("FOUT1170", ...)`, sodass `fn:unparsed-text-available()` sauber `false` liefert). Delegiere HTTP an `SafeHttpLoader`.
   - [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java): Prüfe `policy.allowsExternalResource(scheme)` in `isStreamAvailable` und `openStream`, nutze `SafeHttpLoader`, und vereinheitliche `createInputFactory()` direkt auf `createInputFactory(XmlSecurityPolicy.DEFAULT)` (entferne die abweichenden 100k/500-Konstanten).
   - [`SerializationParameterParser.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/SerializationParameterParser.java), [`DagnyXPathInputResolver.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathInputResolver.java), [`ModuleReader.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleReader.java) und [`ModuleIncludeHelper.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModuleIncludeHelper.java): Ersetze alle verbleibenden nackten `toURL().openStream()`-Aufrufe durch `SafeHttpLoader` und erzwinge `policy.allowsExternalResource` (bzw. `allowsExternalStylesheet` bei Stylesheet-Modulen).
   - [`ParseXmlFragmentFunction.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ParseXmlFragmentFunction.java): Übernimm `policy.maxAttributeSize()` aus dem aktiven `Controller` (über zwei gecachte Factories für `DEFAULT`/`STRICT_SECURE` bzw. Policy-Cache aus Phase 59 vorbereitend).
2. **Security-Tests & Verifikation:**
   - Erweitere [`JaxpSecurityHardeningTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/jaxp/JaxpSecurityHardeningTest.java):
     - Mit `FEATURE_SECURE_PROCESSING = true`: `fn:unparsed-text('file:///...')` wirft `FOUT1170`, `fn:unparsed-text-available('file:///...')` liefert `false`, `fn:doc('file:///...')` und `xsl:source-document` werfen `FODC0002`, `fn:stream-available('file:///...')` liefert `false`, `fn:doc('http://127.0.0.1:...')` wird ohne Socket-Verbindung geblockt.
     - Über `Controller.registerResource(...)` explizit freigegebene In-Memory-/Test-Ressourcen bleiben zugänglich.
     - `fn:parse-xml-fragment()` respektiert `maxAttributeSize` im `STRICT_SECURE`-Modus.
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime,compiler): enforce XmlSecurityPolicy and HTTP timeouts across all resource loaders`

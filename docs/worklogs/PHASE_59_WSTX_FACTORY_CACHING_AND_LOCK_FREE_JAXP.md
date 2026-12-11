# Session Context: Phase 59 – `WstxInputFactory`-Policy-Caching & Lock-freies `DagnyTransformerFactory` (`HIGH-PERF1`, `MEDIUM-CONC1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 59** der Dagny-Architektur-Roadmap: **Wiederverwendung konfigurierter, thread-sicherer Woodstox-`WstxInputFactory`-Instanzen pro `XmlSecurityPolicy` in [`XmlTreeLoader`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L86-L91) und [`StreamingSourceRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L56-L75), Beseitigung der 4 neuen `synchronized`-Blöcke in [`DagnyTransformerFactory`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L48) sowie Absicherung der Zero-`synchronized`-Invariante in [`ArchitectureMetricsTest`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero-`synchronized` im Produktionscode (Loom / Virtual Threads):** Keine `synchronized`-Methoden oder -Blöcke in `compiler/src/main/java` und `runtime/src/main/java`. Verwende lock-freie unveränderliche Snapshots (`AtomicReference<SecurityState>`) oder `ReentrantLock`.
2. **Thread-Safe & Bounded Factory-Caching:** Konfigurierte `WstxInputFactory`-Instanzen dürfen nach dem Erstellen niemals mutiert werden. Der Cache für benutzerdefinierte `XmlSecurityPolicy`-Instanzen muss nach oben begrenzt sein (kein unbegrenztes Memory-Leak bei dynamisch generierten Policies).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF1`, `MEDIUM-CONC1`)

1. **`HIGH-PERF1` (`WstxInputFactory`-Neuerzeugung pro XML-Dokument):**
   - [`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L89) ruft im Konstruktor jedes Mal `createFactory(this.securityPolicy)` (`new WstxInputFactory()`) auf.
   - Da jeder Aufruf von `fn:doc()`, `fn:parse-xml()`, `xsl:source-document`, `DagnyTransformer.transform()`, `ModuleReader.loadSource()` und `DagnyXPathInputResolver` ein frisches `new XmlTreeLoader(...)` erzeugt, wird für **jedes einzelne XML-Dokument** eine komplette Woodstox-Factory (inkl. `ReaderConfig` und `SymbolTable`) allokiert und weggeworfen.
   - Dasselbe gilt für [`StreamingSourceRuntime.createInputFactory(XmlSecurityPolicy)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L56-L75) bei jedem `fn:stream-available` und `openStream`.
2. **`MEDIUM-CONC1` (Regression: 4 neue `synchronized`-Blöcke in `DagnyTransformerFactory`):**
   - [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L48) (`#L119`, `#L253`, `#L289`, `#L297`) synchronisiert 4 zusammengehörige Security-Felder über `synchronized (securityLock)` — ein Rückfall hinter Phase 51.
   - [`ArchitectureMetricsTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) hat bisher keinen statischen Guard gegen `synchronized`, sodass die Regression unbemerkt durchging.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 59.1: Policy-gecachte `WstxInputFactory`-Registry für `XmlTreeLoader`, `StreamingSourceRuntime` & `ParseXmlFragmentFunction` (`HIGH-PERF1`)
1. **Zentraler Factory-Cache (z. B. `WoodstoxFactoryCache` in `de.lyca.dagny.runtime.loader`):**
   - Unterscheide drei Modi (z. B. `enum Mode { TREE, STREAMING, FRAGMENT }`):
     - Fast-Path-Konstanten für `XmlSecurityPolicy.DEFAULT` und `XmlSecurityPolicy.STRICT_SECURE` (Zero-Lookup, direkter Referenzvergleich `policy == XmlSecurityPolicy.DEFAULT`).
     - Für abweichende Custom-Policies: ein kleiner, begrenzter `ConcurrentHashMap<CacheKey, XMLInputFactory2>` (z. B. max. 64 Einträge; bei Erreichen der Grenze kontrolliertes Evict/Clear oder uncached Fallback, damit kein Memory-Leak möglich ist).
   - Stelle sicher, dass jede zurückgegebene `XMLInputFactory2` vollständig konfiguriert und im Betrieb strikt read-only ist (`createXMLStreamReader(...)` ist in Woodstox thread-safe).
2. **Umstellung der Aufrufer:**
   - [`XmlTreeLoader.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java#L89): `this.inputFactory = WoodstoxFactoryCache.forTree(this.securityPolicy);`
   - [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L56-L75): Delegiere `createInputFactory(policy)` an `WoodstoxFactoryCache.forStreaming(policy)`.
   - [`ParseXmlFragmentFunction.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ParseXmlFragmentFunction.java#L38-L46): Nutze `WoodstoxFactoryCache.forFragment(policy)`.
3. **Tests & Commit:**
   - Unit-Test in `XmlSecurityPolicyTest`: Verifiziere Referenzgleichheit bei identischer Policy, Isolation bei unterschiedlichen Policies sowie Nebenläufigkeit (z. B. 16 Virtual Threads parsen parallel Dokumente mit gemischten Policies über denselben Cache ohne Fehler).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): cache thread-safe Woodstox XMLInputFactory2 instances per XmlSecurityPolicy`

### Schritt 59.2: Lock-freies `SecurityState` in `DagnyTransformerFactory` & `synchronized`-Architektur-Guard (`MEDIUM-CONC1`)
1. **Lock-freies State-Update in [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L48-L138):**
   - Ersetze `securityLock`, `secureProcessing`, `explicitAccessExternalDtd`, `explicitAccessExternalStylesheet` und `securityPolicy` durch ein einziges unveränderliches privates Record:
     ```java
     private record SecurityState(
             boolean secureProcessing,
             String explicitAccessExternalDtd,
             String explicitAccessExternalStylesheet,
             XmlSecurityPolicy policy
     ) { ... }
     ```
     gehalten in `private final AtomicReference<SecurityState> securityState = new AtomicReference<>(SecurityState.DEFAULT);`.
   - Alle Mutationen (`setFeature`, `setAttribute`, `setSecurityPolicy`) nutzen atomares `securityState.updateAndGet(...)` — 100 % lock-frei, konsistente Snapshots ohne Monitor-Pinning.
2. **Dauerhafter Guard in [`ArchitectureMetricsTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java):**
   - Ergänze einen Test `testNoSynchronizedInProductionCode()`, der `compiler/src/main/java` und `runtime/src/main/java` (ohne Kommentare/String-Literale) auf das Schlüsselwort `synchronized` prüft und bei jedem Treffer den Build fehlschlagen lässt.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(jaxp,test): replace synchronized in DagnyTransformerFactory with AtomicReference and guard in ArchitectureMetricsTest`

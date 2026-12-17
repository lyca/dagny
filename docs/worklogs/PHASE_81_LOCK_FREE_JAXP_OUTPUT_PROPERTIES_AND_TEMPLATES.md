# Session Context: Phase 81 – Lock-freie JAXP-`OutputProperties` & Schlanker `DagnyTransformer`-Hot-Path (`PERF-JAXP`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 81** der Dagný-Architektur-Roadmap: **Eliminierung der versteckten `synchronized`-Monitor-Contention durch `java.util.Properties.clone()` (`Hashtable`) in [`DagnyTemplates.newTransformer()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L117-L136) und [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L118-L325) sowie Verschlankung des JAXP-Transformations-Hot-Paths für maximale Virtual-Thread-Skalierung**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **0 Monitor-Contention auf geteilten `Templates` unter 256+ Virtual Threads:**
   - `java.util.Properties` erbt von `java.util.Hashtable` — `clone()`, `getProperty()`, `stringPropertyNames()` und `entrySet()` sind intern `synchronized`!
   - Auf einer geteilten `DagnyTemplates`-Instanz darf `newTransformer()` + `transform(...)` **keinen einzigen `synchronized`-Aufruf** auf einem geteilten `Properties`-Objekt ausführen!
   - Die unveränderlichen Standard-`OutputProperties` (aus dem kompilierten `Stylesheet` + `SecurityPolicy`) müssen einmalig in `DagnyTemplates` vorberechnet und validiert werden; ein mutierbares `Properties`-Objekt darf erst **lazy** allokiert werden, wenn ein Aufrufer tatsächlich `setOutputProperty(...)`, `setOutputProperties(...)` oder `getOutputProperties()` verwendet.
2. **100 % JAXP-Spezifikationskonformität:**
   - `Templates.getOutputProperties()` muss weiterhin eine unabhängige `Properties`-Kopie liefern.
   - `Transformer.setOutputProperty(...)`, `setOutputProperties(...)`, `getOutputProperty(...)`, `reset()`, `setParameter(...)` und `clearParameters()` müssen sich 100 % unverändert verhalten (inkl. `IllegalArgumentException` bei ungültigen JAXP-Keys/Werten und `OutputProperties.validate()`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, alle JAXP-Tests (`DagnyTransformer*Test`, `OffHeapTransformTest`, `JaxpDomSourceResultTest`, `ArchitectureMetricsTest`), Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `VirtualThreadFanOutBenchmark` und `TransformationBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** `DagnyTransformer.java` liegt aktuell bei 800 LOC (unter 850 LOC halten — nicht wachsen lassen, ggf. weiter straffen!); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-JAXP`)

1. **Messbefunde aus `VirtualThreadFanOutBenchmark` (256 parallele Virtual Threads, `-prof gc`):**
   - `dagnyVirtualThreads` (Direct): **43,3 ms** *(last)* / `24,5 MiB/op` (2,1× schneller als Saxon-HE `89,1 ms`!).
   - `dagnyJaxpVirtualThreads` (JAXP): **84,5 ms** *(last)* / `25,1 MiB/op` — **fast 2× langsamer als der Direct-Pfad**, obwohl praktisch dieselbe Menge Speicher allokiert wird!
   - Auch in `TransformationBenchmark` (1000 Books, Single-Thread): `dagnyJaxpEndToEndTransform` (`5,99 ms`) verliert ca. `550 µs` gegenüber `dagnyDirectEndToEndTransform` (`5,44 ms`).
2. **Root Causes im Code:**
   - [`DagnyTemplates.java#L131`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L131): Ruft bei jedem `newTransformer()` `(Properties) outputProperties.clone()` auf der **geteilten** `Properties`-Instanz (`Hashtable`, `synchronized`) auf — alle 256 Virtual Threads serialisieren an diesem Lock!
   - [`DagnyTransformer.java#L118`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L118): Klont dieselben `Properties` sofort ein **zweites Mal** (`defaultOutputProperties = (Properties) this.outputProperties.clone()`).
   - [`DagnyTransformer.java#L288-L296`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L288-L296): Berechnet bei **jeder** Transformation `stylesheet.effectiveOutputProperties(null, securityPolicy)`, `resolveOutputProperties(baseProps, outputProperties)` und `effectiveProps.validate()` erneut, obwohl keine einzige Output-Property überschrieben wurde!
   - [`DagnyTransformer.java#L352-L359`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L352-L359): Allokiert pro `transform()` `new HashMap<>()` für `convertedParams` und fragt 8 verschiedene String-Keys (`xsl:initial-template-params`, `initial-template`, `initial-mode`, ...) per `HashMap.get` ab, selbst wenn `parameters.isEmpty()`.
   - [`DagnyTemplates.java#L123-L129`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L123-L129): Baut pro `newTransformer()` ein identisches unveränderliches `TransformOptions`-Objekt über den Builder neu, statt es einmalig in `DagnyTemplates` zu cachen.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 81.1: Unveränderliche gecachte `OutputProperties` & `TransformOptions` in `DagnyTemplates` (`PERF-JAXP`)
1. **[`DagnyTemplates.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java):**
   - Speichere die default `outputProperties` intern als unveränderliche `Map<String, String>` (z. B. `Map.copyOf(...)` — komplett lock-frei, kein `Hashtable`!) und erzeuge `new Properties()` nur bei explizitem Aufruf von `getOutputProperties()`.
   - Berechne und validiere im Konstruktor einmalig:
     - `private final TransformOptions defaultOptions;`
     - `private final de.lyca.dagny.runtime.serializer.OutputProperties cachedBaseOutputProperties;` (inkl. vorvalidiertem Flag, wenn `securityPolicy` unverändert bleibt).
   - Übergib in `newTransformer()` die gecachten unveränderlichen Objekte direkt an `DagnyTransformer` — **0 `Properties.clone()`, 0 `synchronized`, 0 `TransformOptions.builder()`**!
2. **[`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java):**
   - Halte `outputProperties` als `null` (lazy), solange keine Output-Property vom Benutzer mutiert wird (`outputPropertiesModified == false`).
   - Im Fast-Path (`!outputPropertiesModified && currentOptions.securityPolicy() == defaultOptions.securityPolicy()`): verwende `cachedBaseOutputProperties` direkt ohne `stylesheet.effectiveOutputProperties(...)`, ohne `resolveOutputProperties(...)` und ohne erneutes `validate()`!
   - Initialisiere `Properties` lazy in `setOutputProperty` / `setOutputProperties` / `getOutputProperty` / `getOutputProperties`.
3. **Tests & Commit:**
   - Unit-Tests für `DagnyTemplates.getOutputProperties()`-Isolation, `Transformer.setOutputProperty(...)` + `reset()`-Wiederherstellung und 256-Virtual-Thread-Parallellauf ohne Datenkorruption.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(jaxp): cache immutable OutputProperties and TransformOptions in DagnyTemplates to eliminate Properties lock contention`

### Schritt 81.2: Schlanker `DagnyTransformer.executeTransform`-Hot-Path & Virtual-Thread-Verifikation (`PERF-JAXP`)
1. **[`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L352-L420):**
   - Guard für `parameters.isEmpty()`: Überspringe `new HashMap<>()`, die 8 `parameters.get(...)`-Lookups für Initial-Template/-Mode/-Function/-Params und `setSuppliedParameters` komplett, wenn keine Parameter gesetzt sind (Standardfall!).
   - Vermeide `controller.reset()` unmittelbar nach `new Controller(executable)` im ersten `transform()`-Lauf einer frischen `DagnyTransformer`-Instanz (`boolean firstTransform = true`).
   - Prüfe `loadSourceToStore(...)` (`#L581`): Bei kleinem/unbekanntem `Reader`/`InputStream` vermeide unnötigen `TransformResourceTracker`-Overhead, wenn das geladene `NodeStore` kein `AutoCloseable` (also ein on-heap `FlatNodeStore`) ist (`if (loaded instanceof AutoCloseable) controller.trackResource(loaded)`).
2. **Virtual-Thread- & JMH-Verifikation:**
   - Verifiziere mit `-Djdk.tracePinnedThreads=full` in einem gezielten Test (oder JMH-Aufruf), dass `dagnyJaxpVirtualThreads` **0 Carrier-Thread-Pinnings** auslöst.
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*(VirtualThreadFanOutBenchmark|TransformationBenchmark)\..*"` (Ziel: `dagnyJaxpVirtualThreads` nähert sich `dagnyVirtualThreads` auf < 15 % an!).
   - Commit: `perf(jaxp): streamline DagnyTransformer empty-parameter and resource-tracking hot paths`

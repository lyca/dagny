# Session Context: Phase 43 – `DagnyTransformer`-Overlay-Isolation, Factory-Concurrency & `CollationRegistry`-Bounds (`HIGH-A2`, `MEDIUM-A4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 43** der Dagny-Architektur-Roadmap: **Schließen des verbleibenden `NamePool`-Overlay-Leaks bei sequenzieller Wiederverwendung eines [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L144-L217), vollständige Thread-Safety und Lock-Entfernung in [`DagnyTransformerFactory`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L44-L230) sowie Begrenzung des unbeschränkten statischen UCA-Caches in [`CollationRegistry`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java#L17-L81)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Loom-/Virtual-Thread-Readiness:** Keine `synchronized`-Blöcke mehr in `DagnyTransformerFactory` (insbesondere um `staticParameters`) und kein geteilter mutierbarer `XsltLoader`-Zustand zwischen parallelen `newTemplates()`-Aufrufen.
2. **Kein Cross-Transform Memory-Leak bei Transformer-Reuse:** Eine JAXP-`Transformer`-Instanz darf beliebig oft sequenziell wiederverwendet werden, ohne dass dynamische QNames/URIs aus früheren Dokumenten im Overlay akkumulieren.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-A2`, `MEDIUM-A4`)

1. **`HIGH-A2` (`NamePool`-Overlay-Leak bei Wiederverwendung eines `DagnyTransformer`):**
   - [`DagnyTemplates.newTransformer()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L80) erzeugt einmalig ein `overlay = namePool.createTransformOverlay()` und übergibt es an [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L144).
   - [`DagnyTransformer.transformInternal()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L213-L217) ruft zwar `controller.reset()` auf, erneuert aber weder `this.namePool` noch `this.xmlLoader` (`#L150`).
   - Laut JAXP-Spezifikation darf eine `Transformer`-Instanz sequenziell wiederverwendet werden (`t.transform(doc1, r1); t.transform(doc2, r2); ...`). Dabei wächst das `unshared`-Overlay über alle Aufrufe unbegrenzt bis `MAX_URI_CODE` (4.095) bzw. `MAX_LOCAL_NAME_CODE` (1.048.575) — das in Phase 38 behobene `Templates`-Leak existiert damit auf Ebene wiederverwendeter `Transformer` weiter.
2. **`MEDIUM-A4` (`DagnyTransformerFactory` Concurrency & unbegrenzter `CollationRegistry.CACHE`):**
   - [`DagnyTransformerFactory`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L74,L110,L175-L178,L204,L226) schützt `staticParameters` mit `synchronized (staticParameters)` (letzter `synchronized`-Hotspot im Compiler), mutiert aber gleichzeitig das geteilte Instanzfeld `this.xsltLoader` (`#L177`) ungeschützt bei konkurrierenden `newTemplates()`-Aufrufen.
   - [`CollationRegistry.CACHE`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java#L17,L77-L81) ist eine unbegrenzte statische `ConcurrentHashMap`. Dynamisch konstruierte UCA-Collation-URIs mit variierenden Query-Parametern verursachen ein dauerhaftes Heap-Leak (DoS-Vektor).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 43.1: Frisches `NamePool`-Overlay pro `transform()`-Lauf (`HIGH-A2`)
1. **Overlay-Erneuerung in [`DagnyTemplates`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L80) & [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L144-L217):**
   - Übergib den unveränderlichen `FrozenNamePool` (bzw. `baseNamePool`) an `DagnyTransformer` statt eines langlebigen Overlays.
   - Erzeuge in `DagnyTransformer.transformInternal()` (nach `controller.reset()`) pro Ausführung ein frisches `NamePool overlay = baseNamePool.createTransformOverlay()`, binde `controller` sowie einen frischen `XmlTreeLoader(overlay)` daran und gib das Overlay im `finally`-Block (bzw. beim nächsten `reset()`) wieder für den GC frei.
   - Prüfe, dass `setInitialSourceNode` und `fn:doc()`/`fn:document()` während der Transformation denselben aktuellen Overlay-Pool nutzen und Cross-Pool-Remapping (`FingerprintRemappingTable`) bei erneutem `transform()` sauber zurückgesetzt wird.
2. **Regressions- & Reuse-Stress-Test:**
   - Schreibe einen JUnit-Test, der auf einer **einzigen** `DagnyTransformer`-Instanz sequenziell `6.000` Dokumente mit jeweils eigener Namespace-URI (`urn:reuse:0` .. `urn:reuse:5999`) und eigenen Elementnamen transformiert und verifiziert, dass kein `MAX_URI_CODE`-Überlauf auftritt und alle Ergebnisse korrekt sind.
3. **Commit:** `fix(jaxp): recreate per-transform NamePool overlay on DagnyTransformer reuse`

### Schritt 43.2: Lock-freie `DagnyTransformerFactory` & begrenzter `CollationRegistry`-Cache (`MEDIUM-A4`)
1. **Thread-Safety & Lock-Eliminierung in [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java):**
   - Ersetze `synchronized (staticParameters)` durch eine `ConcurrentHashMap<String, Sequence>` (mit unveränderlichem Snapshot `Map.copyOf(staticParameters)` pro Kompilierung).
   - Entferne das mutierbare Instanzfeld `this.xsltLoader` (`#L177`) bzw. erzeuge einen zustandslosen/aufruflokalen `XsltLoader` pro `newTemplates()`-Aufruf, sodass mehrere Virtual Threads parallel auf derselben `DagnyTransformerFactory` Stylesheets kompilieren können.
   - Ergänze einen parallelen Virtual-Thread-Test für konkurrierende `factory.newTemplates(...)`-Aufrufe mit unterschiedlichen Stylesheets und `URIResolver`-Konfigurationen.
2. **Bounded Cache in [`CollationRegistry.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java#L17-L81):**
   - Ersetze die unbegrenzte `CACHE`-`ConcurrentHashMap` für dynamisch geparste UCA-Collation-URIs durch einen fest begrenzten Cache (z. B. `MAX_DYNAMIC_CACHE_ENTRIES = 1024`, feste Statik-Standardcollations bleiben unbegrenzt im separaten unveränderlichen `Map.of(...)`).
   - Ergänze einen Unit-Test, der `5.000` unterschiedliche UCA-URIs anfragt und prüft, dass die Cache-Größe das Limit nicht überschreitet.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(jaxp,runtime): make DagnyTransformerFactory thread-safe and bound CollationRegistry cache`

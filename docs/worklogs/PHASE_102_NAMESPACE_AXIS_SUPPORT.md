# Session Context: Phase 102 – Vollständige Aktivierung & Konfigurierbarkeit der XPath-`namespace::`-Achse (`NAMESPACE-AXIS`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 102** der Dagný-Architektur-Roadmap: **vollständige Aktivierung und Konfigurierbarkeit der optionalen XSLT-3.0-`namespace::`-Achse (`xsl:supports-namespace-axis` standardmäßig `"yes"`, konfigurierbar über `ProcessorCapabilities`, `Controller`, `TransformOptions` und `DagnyTransformerFactory`) inklusive `XPST0010`-Durchsetzung bei expliziter Deaktivierung, Edge-Case-Tests (Heap, Off-Heap FFM & Streaming) und Dokumentations-Synchronisation**.

Beachte zwingend die folgenden **Arbeits- und Qualitätsregeln**:
1. **Keine Backwards-Compatibility-Shims:** Gemäß `AGENTS.md` sind interne Legacy-Brücken oder überladene Alt-Konstruktoren unerwünscht. Erweitere `ProcessorCapabilities` direkt auf 4 Parameter und stelle alle Aufrufer sauber um.
2. **Loom-Safety & Performance (0 Regressionen):** Keine `ThreadLocal`s und keine `synchronized`-Blöcke in `:runtime` und `:compiler` (erzwungen durch `ArchitectureMetricsTest`). Der lazy-allokierte `VirtualNamespaceCache` muss im Nichtnutzungsfall weiter 0 Bytes pro `NodeStore` kosten.
3. **Dateigrößen- & Code-Qualitäts-Disziplin:** Keine Datei > 850 LOC (`verifyFileSizeLimits`), Checkstyle 0 Warnungen, `javadoc` mit `-Xdoclint:all,-missing -Werror`, `jacocoAggregatedVerification` ≥ 80 % Line / ≥ 60 % Branch.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. voller W3C-XSLT-3.0-Suite).
5. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`NAMESPACE-AXIS`)

1. **Kerninfrastruktur bereits vollständig vorhanden:**
   - `Axis.NAMESPACE` ist bereits in Parser ([`XPathParser.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L566-L619)), statischer Namensauflösung ([`StaticNameResolver.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java#L323)), Pattern-Matching & Bytecode-Codegen ([`PatternMatcher.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/PatternMatcher.java#L560), [`PatternClassifier.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/PatternClassifier.java#L158), [`PatternBytecodeCompiler.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java#L140)), Auswertung ([`XPathStepEvaluator.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStepEvaluator.java#L204)), Streaming-Analyse ([`XPathStreamabilityAnalyzer.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/XPathStreamabilityAnalyzer.java#L652), [`FunctionStreamabilityAnalyzer.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/FunctionStreamabilityAnalyzer.java#L302)) sowie im lock-freien, lazy-allokierten [`VirtualNamespaceCache.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/VirtualNamespaceCache.java) für `FlatNodeStore` und `MemorySegmentNodeStore` implementiert.
2. **W3C-Test-Status:**
   - Alle **74** W3C-XSLT-3.0-Testfälle mit `<feature value="namespace_axis"/>` (0 Fälle mit `satisfied="false"`) laufen bereits durch und bestehen (`10.915 / 10.915`), da [`W3cCatalogLoader.java`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java) `namespace_axis` nicht ausschließt.
3. **Einzige offene Lücke (Deklaration & Konfigurierbarkeit):**
   - [`FunctionIntrospectionHelper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionIntrospectionHelper.java#L29-L35) (`ProcessorCapabilities`) kennt bislang nur `streamingEnabled`, `dynamicEvaluationEnabled` und `backwardsCompatibilityEnabled`; Zeile 162 ([`FunctionIntrospectionHelper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionIntrospectionHelper.java#L162)) liefert für `xsl:supports-namespace-axis` hardcodiert `"no"`.
   - Ebenso fehlt die konfigurierbare Durchreichung in [`Controller.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L476-L484), [`TransformOptions.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/TransformOptions.java#L18-L35), [`DagnyTemplates.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L40-L80), [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L326-L330) und [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L218-L222) (`"supports-namespace-axis"`-Attribut, analog zu Zeilen 357–387).
4. **Bestehender Unit-Test & LOC-Achtung:**
   - [`TransformNodeSetAndIntrospectionTest.java`](../../runtime/src/test/java/de/lyca/dagny/runtime/transform/TransformNodeSetAndIntrospectionTest.java#L156-L169) konstruiert `ProcessorCapabilities(false, false, false)` und prüft `xsl:supports-namespace-axis` auf `"no"`.
   - [`Controller.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) liegt aktuell bei **841 LOC** (Limit 850 LOC) — Erweiterungen dort müssen kompakt bleiben (bevorzugt die 4 Capability-Booleans als ein einzelnes `ProcessorCapabilities`-Feld halten statt ein weiteres Einzel-Boolean hinzuzufügen).

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 102.1: `ProcessorCapabilities`, `Controller`, `TransformOptions` & `DagnyTransformerFactory` um `namespaceAxisEnabled` erweitern (`NAMESPACE-AXIS`)
1. **`ProcessorCapabilities` & `FunctionIntrospectionHelper`:**
   - Erweitere `ProcessorCapabilities` in [`FunctionIntrospectionHelper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionIntrospectionHelper.java#L29-L35) um `boolean namespaceAxisEnabled` (`DEFAULT = new ProcessorCapabilities(true, true, true, true)`).
   - Ändere Zeile 162 ([`FunctionIntrospectionHelper.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionIntrospectionHelper.java#L162)) auf:
     `case "supports-namespace-axis" -> StringValue.of(caps.namespaceAxisEnabled() ? "yes" : "no");`
   - Stelle alle bestehenden Aufrufer von `new ProcessorCapabilities(...)` direkt auf 4 Argumente um (ohne 3-Arg-Shim).
2. **Durchreichung über `Controller`, `TransformOptions`, `DagnyTemplates`, `DagnyTransformer` & `DagnyTransformerFactory`:**
   - [`Controller.java`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java): bündele oder ergänze `namespaceAxisEnabled` kompakt (≤ 850 LOC strikt wahren — z. B. über ein `ProcessorCapabilities`-Feld mit den bestehenden Getter-/Setter-Methoden).
   - [`TransformOptions.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/TransformOptions.java): ergänze `boolean namespaceAxisEnabled` (Default `true`) im Record und im `Builder`.
   - [`DagnyTemplates.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java), [`DagnyTransformer.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) und [`DagnyTransformerFactory.java`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java): ergänze `"supports-namespace-axis"` in `setAttribute`/`getAttribute` (Default `true`) und reiche die Capability beim Laden/Kompilieren (`CURRENT_CAPABILITIES`) sowie in den `Controller` durch.
3. **Statische Prüfung bei explizit deaktivierter Achse (`namespaceAxisEnabled == false`):**
   - Prüfe in [`StaticNameResolver.java`](../../compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java#L323) / XPath-Parser bzw. XSLT-Loader `CURRENT_CAPABILITIES`: wenn `namespaceAxisEnabled == false` gesetzt ist, wirft die Verwendung der `namespace::`-Achse spezifikationskonform `XPST0010` (analog zur Abschaltbarkeit von `dynamic_evaluation` / `streaming`).
4. **Optional im W3C-Harness:**
   - Bilde in [`W3cCatalogLoader.java`](../../test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cCatalogLoader.java#L134-L148) optional `<feature value="namespace_axis" satisfied="false"/>` auf `namespaceAxisEnabled = false` ab.
5. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :runtime:test :compiler:test`
   - Commit: `feat(xpath): enable xsl:supports-namespace-axis by default and make capability configurable`

### Schritt 102.2: Edge-Case-Audit & Unit-Tests für `namespace::`-Achse (Heap, Off-Heap FFM & Streaming) (`NAMESPACE-AXIS`)
1. **Bestehenden Test aktualisieren:**
   - Passe [`TransformNodeSetAndIntrospectionTest.java`](../../runtime/src/test/java/de/lyca/dagny/runtime/transform/TransformNodeSetAndIntrospectionTest.java#L156-L169) auf den 4-Arg-`ProcessorCapabilities`-Konstruktor an und prüfe sowohl Default (`"yes"`) als auch explizites `false` (`"no"`).
2. **Neue Testklasse `compiler/src/test/java/de/lyca/dagny/compiler/xpath/NamespaceAxisSupportTest.java` (≤ 300 LOC):**
   - Teste `system-property('xsl:supports-namespace-axis')` in `use-when` (Compile-Time) und zur Laufzeit (`"yes"` default, `"no"` bei `supports-namespace-axis = false`).
   - Teste zentrale `namespace::`-Semantik: `namespace::*`, `namespace::xml`, `namespace::prefix`, `parent::` von Namespace-Knoten, Dokumentreihenfolge, `generate-id()`-Stabilität, Off-Heap-`MemorySegmentNodeStore`-Parität sowie Streaming-Regeln (`xsl:mode streamable="yes"` mit `namespace::*`).
   - Teste, dass bei `factory.setAttribute("supports-namespace-axis", false)` ein Stylesheet mit `namespace::` spezifikationskonform `XPST0010` auslöst.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="axes"`
   - `./scripts/gradle_compact.py check` (0 Regressionen)
   - Commit: `test(xpath): add namespace-axis capability, off-heap, streaming, and XPST0010 tests`

### Schritt 102.3: Dokumentation synchronisieren (`NAMESPACE-AXIS`)
1. **Aktualisiere [`README.md`](../../README.md) sowie `DE`- und `EN`-arc42-Dokumentation:**
   - [`docs/architecture/01_introduction_and_goals.md`](../../docs/architecture/01_introduction_and_goals.md) & [`docs/architecture_en/01_introduction_and_goals.md`](../../docs/architecture_en/01_introduction_and_goals.md)
   - [`docs/architecture/11_risks_and_technical_debt.md`](../../docs/architecture/11_risks_and_technical_debt.md) & [`docs/architecture_en/11_risks_and_technical_debt.md`](../../docs/architecture_en/11_risks_and_technical_debt.md) (falls dort `supports-namespace-axis` erwähnt ist)
   - Dokumentiere die vollständige Unterstützung und Konfigurierbarkeit von `xsl:supports-namespace-axis` (Default `"yes"`).
2. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `docs(xslt): document xsl:supports-namespace-axis support`

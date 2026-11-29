# Session Context: Phase 20 – W3C XSLT 3.0 Spec-Abschluss II: Functions, Packages/Visibility, Accumulators, Merge & Streamability

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 20** der Dagny-Architektur-Roadmap: **Abschluss der W3C-XSLT-3.0-Konformitäts-Roadmap (Ziel: > 98,5 % Pass-Rate in der W3C-XSLT-3.0-Testsuite) durch Behebung der verbleibenden Cluster in `function`, `include`/`import`/`override`/`attribute-set`, `context-item`/`global-context-item`, `accumulator`, `merge` und `streamable` (`su-absorbing`, `si-map`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (20.1, 20.2, 20.3, 20.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nach Phase 19 konzentrieren sich die verbleibenden W3C-XSLT-3.0-Fehler auf drei architektonische Cluster:
1. **`function` (15 Fehler), `include` (7 Fehler), `import` (5 Fehler), `override` (4 Fehler), `expose` (2 Fehler) & `attribute-set` (4 Fehler):**
   - In `function` (`function-0115`, `0117`, `0118`, `1022..1030`, `1701`, `1901`, `2104`):
     - `cache="yes"` / Memoization und Identity von neu konstruierten Knoten (`new-each-time="no|yes|maybe"`),
     - Sichtbarkeit (`visibility="public|final|private|abstract"`), Initial-Function-Aufrufe und Import-Precedence bei `<xsl:function>`-Überladungen.
   - In `include` (`include-0101..0103`), `import` und `namespace-alias` (6 Fehler):
     - Relative URI-Auflösung (`xml:base` / Base-URI von eingebundenen Fragmenten/Entities) und Konfliktauflösung bei mehrfacher Einbindung oder `xsl:namespace-alias` über Import-Stufen hinweg.
   - In `attribute-set` (`attribute-set-1508`, `1509`, `1808`):
     - Sichtbarkeit und Package-Binding von `use-attribute-sets` (inkl. `xsl:original`) über Package- und Import-Grenzen.
2. **`context-item` (9 Fehler), `global-context-item` (5 Fehler), `use-when` (6 Fehler) & `static` (5 Fehler):**
   - `<xsl:context-item as="..." use="required|optional|absent"/>` und `<xsl:global-context-item as="..." use="..."/>`:
     - Statische Prüfungen (`XTSE0020` für ungültige ItemTypes, `XTSE3089` wenn `as` bei `use="absent"` angegeben wird) und dynamische Typprüfung des globalen/initialen Context-Items (`XTTE0590`, `XTDE3086`).
   - Statische Ausdrücke (`static="yes"`, `use-when`, Shadow-Attribute `_attr="{...}"`) und deren Sichtbarkeit in Packages.
3. **`accumulator` (9 Fehler), `merge` (8 Fehler), `si-map` (10 Fehler) & `su-absorbing` (6 Fehler):**
   - In `accumulator` (`accumulator-038`, `046`, `046s`):
     - Sichtbarkeit des initialen Templates (`XTDE0040`), `accumulator-before`/`after` bei gestreamten Dokumenten und Fehlerbehandlung in Accumulator-Regeln.
   - In `merge` (`merge-067`, `079`, `094`):
     - `xsl:merge-key` Collation-, Sortierreihenfolgen-Validierung (`XTDE2220`) und Kontext-Fokus in `xsl:merge-action`.
   - In `si-map` (10 Fehler) & `su-absorbing` (6 Fehler):
     - Streamability-Analyse (`StreamabilityChecker` / `XPathStreamabilityAnalyzer`) für Map-Konstruktoren (`map { ... }` und `xsl:map` / `xsl:map-entry`) sowie Absorbing/Inspection-Usage bei `xsl:value-of`, `xsl:number`, `string()`, `data()` und Funktionsargumenten (`XTSE3430`).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 20.1: Functions, Includes/Imports, Attribute-Sets & Namespace-Alias (`function`, `include`, `import`, `attribute-set`, `namespace-alias`)
1. **Untersuche und behebe die Fehler in `-PtestSet=function`, `-PtestSet=include`, `-PtestSet=import`, `-PtestSet=attribute-set`, `-PtestSet=namespace-alias`:**
   - Lies die konkreten fehlgeschlagenen Tests in `../../test-harness/build/w3c-test-suite/tests/decl/function`, `include/`, `import/`, `attribute-set/` und `namespace-alias/`.
   - Behebe:
     - URI-/Base-URI-Auflösung in `ModuleReader` (insb. `xml:base` auf `<xsl:stylesheet>` oder `<xsl:include>`/`<xsl:import>` in `include-0101..0107`).
     - Sichtbarkeits- und `use-attribute-sets`-Auflösung in `PackageLinker` / `PrecedenceResolver` (`attribute-set-1508`, `1509`, `1808`).
     - `<xsl:function>`-Semantik für `cache="yes"` / `new-each-time` / Coercion / Override / Visibility in `function-0115..2104`.
     - `xsl:namespace-alias` auf Literal Result Elements, `xsl:element` / `xsl:attribute` und kopierten Namespace-Knoten.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=function`, `-PtestSet=include`, `-PtestSet=import`, `-PtestSet=attribute-set`, `-PtestSet=namespace-alias` aus.
   - **Commit:** `fix(compiler,runtime): resolve function, include/import xml:base, attribute-set, and namespace-alias edge cases`

### Schritt 20.2: `context-item`, `global-context-item`, `static` & `use-when`
1. **Untersuche und behebe die Fehler in `-PtestSet=context-item`, `-PtestSet=global-context-item`, `-PtestSet=static`, `-PtestSet=use-when`:**
   - Prüfe `../../test-harness/build/w3c-test-suite/tests/decl/context-item` und `global-context-item/`.
   - Stelle sicher, dass `DeclarationStaticChecker`, `TemplateAndFunctionStaticChecker` und `Controller`:
     - ItemTypes in `<xsl:context-item as="..."/>` und `<xsl:global-context-item as="..."/>` exakt als **ItemType** (ohne Occurrence-Indicator `*`, `+`, `?`! Ein Occurrence-Indicator in `<xsl:context-item as="node()*"/>` muss **`XTSE0020`** werfen!) parsen und validieren.
     - Bei `use="absent"` zusammen mit `as="..."` **`XTSE3089`** nur dann werfen, wenn `use="absent"` und `as` auf demselben `<xsl:context-item>` stehen (prüfe `context-item-010`!).
     - Zur Laufzeit das globale Context-Item und das Template-Context-Item gegen die Deklaration prüfen (`XTTE0590`, `XTDE3086`).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=context-item`, `-PtestSet=global-context-item`, `-PtestSet=static`, `-PtestSet=use-when` aus.
   - **Commit:** `fix(compiler,runtime): enforce W3C xsl:context-item and xsl:global-context-item validation and runtime checks`

### Schritt 20.3: Streamability (`si-map`, `su-absorbing`), `accumulator` & `merge`
1. **Untersuche und behebe die Fehler in `-PtestSet=si-map`, `-PtestSet=su-absorbing`, `-PtestSet=accumulator`, `-PtestSet=merge`:**
   - **`si-map` (10 Fehler) & `su-absorbing` (6 Fehler):**
     - Prüfe in `StreamabilityChecker.java` und `XPathStreamabilityAnalyzer.java` die Sweep- und Posture-Berechnung für `<xsl:map>`, `<xsl:map-entry>`, `MapConstructorExpr` (`map { ... }`) sowie die Usage (`ABSORPTION`, `INSPECTION`, `TRANSMISSION`, `NAVIGATION`) von Operanden in `su-absorbing-*`.
   - **`accumulator` (9 Fehler) & `merge` (8 Fehler):**
     - Prüfe `accumulator-038`, `046`, `046s` sowie `merge-067`, `079`, `094` und behebe die fehlenden Sichtbarkeits-, Streaming- oder Sortier-Prüfungen.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=si-map`, `-PtestSet=su-absorbing`, `-PtestSet=accumulator`, `-PtestSet=merge` aus.
   - **Commit:** `fix(compiler,runtime): refine streamability analysis for maps/absorption and accumulator/merge execution`

### Schritt 20.4: Abschluss-Verifikation & Finales Baseline-Update (Phasen 16–20)
1. **Gesamt-Testlauf & Metrik-Check:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Prüfe per `wc -l`, dass keine neue Klasse > 500 LOC und keine geänderte Klasse > 850 LOC entstanden ist.
   - Dokumentiere die finalen W3C-XSLT-3.0- und QT3-XPath-3.1-Baseline-Zahlen in der Commit-Message.
2. **Commit:** `test(w3c,qt3): update final conformance baselines after completing Phases 16-20`

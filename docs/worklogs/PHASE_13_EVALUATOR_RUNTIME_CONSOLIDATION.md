# Session Context: Phase 13 – Konsolidierung von `compiler.xslt.eval` & Eliminierung der Evaluator-Duplizierung

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 13** der Dagny-Architektur-Roadmap: **Konsolidierung des AST-Evaluators (`compiler.xslt.eval`) durch konsequente Delegation an die kanonischen Runtime-Helfer (`runtime.transform.*Helper`) und Reduktion von `XPathFunctionEvaluator.java` (1.333 LOC) sowie `XPathEvaluator.java` (981 LOC) auf < 650 LOC**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze zum Ausführen von Tests den `gradle-test-runner` Skill (`python3 /projects/dagny/.agents/skills/gradle-test-runner/scripts/run_tests.py unit` bzw. `w3c` / `qt3`).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten. `XPathFunctionEvaluator.java` (aktuell 1.333 LOC) und `XPathEvaluator.java` (aktuell 981 LOC) müssen nach Abschluss dieser Phase beide **unter 650 LOC** liegen.
4. **Single Source of Truth:** Wenn eine Semantik bereits in `de.lyca.dagny.runtime.transform` (`ContextFunctionRuntimeHelper`, `FunctionLookupRuntimeHelper`, `HofRuntimeHelper`, `MapArrayRuntimeHelper`, `TransformExpressionHelper`) existiert, darf sie in `de.lyca.dagny.compiler.xslt.eval` **nicht** dupliziert implementiert sein, sondern muss über Adapter/Delegation die Runtime-Implementierung nutzen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (13.1, 13.2, 13.3) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nachdem `XPathBytecodeCompiler` in Phase 8 auf nahezu 100 % XPath-3.1-Abdeckung ausgebaut wurde, wird der AST-Evaluator in `de.lyca.dagny.compiler.xslt.eval` nur noch für:
1. `<xsl:evaluate>` (dynamische XPath-Auswertung zur Laufzeit),
2. statische Compile-Time-Ausdrücke (`use-when`, Shadow-Attribute `StaticExpressionEvaluator`),
3. Streaming-Pfade (`XPathStreamedPathEvaluator`) und komplexe Pattern-Fallbacks
benötigt.

Trotzdem umfasst `de.lyca.dagny.compiler.xslt.eval` noch **4.469 LOC**, weil insbesondere:
- [`XPathFunctionEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java) (**1.333 LOC**) HOF-Closures, Partial Function Application (`?`), `DynamicFunctionCallExpr`, `key()`, `system-property()`, `function-available()`, `element-available()`, `type-available()`, `accumulator-before/after()`, `current-group()`, `current-merge-group()`, `regex-group()`, `unparsed-entity-uri()`, `format-number()`, `snapshot()`, `copy-of()` noch einmal komplett eigenständig implementiert, obwohl `HofRuntimeHelper`, `ContextFunctionRuntimeHelper` und `FunctionLookupRuntimeHelper` genau diese Logik für den Bytecode-Pfad bereits bereitstellen.
- [`XPathEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java) (**981 LOC**) neben `DynamicContext` (~330 LOC) auch Map-/Array-Konstruktoren, Lookup (`?`), SimpleMap (`!`), Arrow (`=>`), Filter-Evaluation und Pfad-Traversierung im selben File bündelt.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 13.1: HOF-, Partial-Application- & Dynamic-Call-Deduplizierung in `XPathFunctionEvaluator`
1. **Delegation an `HofRuntimeHelper` & Auslagerung:**
   - In [`XPathFunctionEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java#L130-L194) ist `evalDynamicFunctionCall(...)` nahezu identisch zu `HofRuntimeHelper.invokeDynamic(...)` / `HofRuntimeHelper.partialApplyDynamic(...)`.
   - Vereinheitliche die Dynamic-Function-Call- und Partial-Application-Auswertung:
     - Nutze `HofRuntimeHelper` für `evalDynamicFunctionCall` (inkl. `?`-Placeholders, wobei der `DynamicContext` als `DynamicCallContext` durchgereicht wird).
     - Lagere die verbleibende AST-spezifische HOF-Auswertung (`evalInlineFunction`, `evalPartialStaticFunction`, `evalNamedFunctionRef`) in eine fokussierte Package-Private-Klasse `XPathHofEvaluator.java` (< 280 LOC) in `de.lyca.dagny.compiler.xslt.eval` aus.
2. **Verifikation & Commit:**
   - Prüfe alle Unit-Tests, W3C-Tests und QT3-Tests (`run_tests.py unit`, `w3c`, `qt3`).
   - **Commit:** `refactor(compiler): consolidate HOF and partial application evaluation with HofRuntimeHelper`

### Schritt 13.2: Kontext- & XSLT-Spezialfunktionen in `XPathFunctionEvaluator` konsolidieren (< 600 LOC)
1. **Delegation der XSLT-/XPath-Spezialfunktionen in `XPathFunctionEvaluator.java`:**
   - Prüfe den großen `switch (name)`-Block in [`XPathFunctionEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java#L341-L1150) (Zeilen 341–1150):
     - Viele Zweige (`document`, `current-output-uri`, `key`, `system-property`, `function-available`, `element-available`, `type-available`, `unparsed-entity-uri`, `unparsed-entity-public-id`, `regex-group`, `accumulator-before`, `accumulator-after`, `current-merge-group`, `current-merge-key`, `stream-available`, `snapshot`, `copy-of`) rufen teilweise schon `ContextFunctionRuntimeHelper` auf oder duplizieren noch dessen Validierungs- und Auswertungslogik.
     - Delegiere die XSLT-spezifischen Spezialfunktionen (`key`, `accumulator-*`, `current-merge-*`, `unparsed-entity-*`, `element-available`, `type-available`, `function-available`, `system-property`, `regex-group`, `current-output-uri`) sauber an `ContextFunctionRuntimeHelper` bzw. bündele den XSLT-Spezialfunktions-Switch in `XPathContextFunctionEvaluator.java` (aktuell 368 LOC, Ziel < 500 LOC) oder `XPathXsltFunctionEvaluator.java` (< 450 LOC).
   - **Ziel:** `XPathFunctionEvaluator.java` sinkt von 1.333 LOC auf **< 600 LOC**, und keine neue Datei überschreitet 500 LOC.
2. **Verifikation & Commit:**
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(compiler): deduplicate XPathFunctionEvaluator via ContextFunctionRuntimeHelper`

### Schritt 13.3: Verschlankung von `XPathEvaluator.java` (< 600 LOC)
1. **Entlastung von `XPathEvaluator.java` (aktuell 981 LOC):**
   - `XPathEvaluator.java` enthält in Zeilen 42–368 das `record DynamicContext` (~326 LOC) und in Zeilen 450–981 die Auswertungsmethoden für Maps, Arrays, Lookups (`evaluateLookup`), Filter (`evalFilter`), Pfade (`evalPath`, `evalSimpleMap`) und `QuantifiedExpr`.
   - Delegiere `evalArrayConstructor`, `evalMapConstructor` und `evaluateLookup` soweit möglich an `MapArrayRuntimeHelper` bzw. lagere die AST-Traversierung für Maps/Arrays/Lookups/Filter in eine schlanke Package-Private-Klasse `XPathCollectionAndFilterEvaluator.java` (< 350 LOC) aus.
   - **Ziel:** `XPathEvaluator.java` sinkt von 981 LOC auf **< 600 LOC**.
2. **Verifikation & Commit:**
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `refactor(compiler): extract collection and filter evaluation from XPathEvaluator`

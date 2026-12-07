# Session Context: Phase 46 – Production-Test-Hygiene & sauberes `TransformOptions`-API (`HIGH-H1`, `MEDIUM-H2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 46** der Dagny-Architektur-Roadmap: **Vollständige Entfernung von Test-Only-Artefakten aus `:runtime` und `:compiler`, Ablösung des durch 5 Compiler-Klassen geschleiften `"streaming-fallback"`-Bypass-Flags sowie Konsolidierung der losen Test-Harness-Setter und Spezial-Strings in [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java) in ein sauberes, unveränderliches Konfigurations-API**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Strikte Trennung Production vs. Test-Harness:** Im Produktionscode (`:runtime`, `:compiler`) dürfen keine W3C-/QT3-Testkatalog-URIs, keine `tc.id()`-getriebenen Check-Bypasses und keine `(primarily for testing)`-Überladungen verbleiben.
2. **Kein Legacy-Ballast:** Alte interne Test-Setter und Magic-Strings direkt durch das neue, saubere Konfigurationsmodell ersetzen (laut `AGENTS.md` ist keine interne Backwards-Compatibility erwünscht).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C & QT3) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-H1`, `MEDIUM-H2`)

1. **Eindeutiger Test-Only-Code in Production (`HIGH-H1`):**
   - [`CollationRegistry.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java#L23,L30,L45): Hardcodierte QT3-Testkatalog-URI `QT_FOTS_CASEBLIND_URI = "http://www.w3.org/2010/09/qt-fots-catalog/collation/caseblind"` im `static`-Block und in `isRecognized()`. Keine W3C-Standard-Collation!
   - [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L271-L300): Zwei als `(primarily for testing)` dokumentierte `openCursor(Reader/InputStream)`-Überladungen samt sinnfreiem Einzeiler `private static InputStream readerSafe(InputStream in) { return in; }` (`#L298-L300`).
2. **Test-getriebene Bypass-Flags & Spezial-Hooks (`MEDIUM-H2`):**
   - `"streaming-fallback"`: In [`W3cTestSuiteRunner.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cTestSuiteRunner.java#L107,L118) über `tc.id().startsWith("streaming-fallback")` aktiviert und durch [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L44,L114,L212-L213,L229-L230), [`PrecedenceResolver.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PrecedenceResolver.java#L46,L219,L509), [`PackageLinker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java#L133,L620), [`StreamabilityChecker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java#L64-L86) und [`FunctionStreamabilityAnalyzer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/FunctionStreamabilityAnalyzer.java#L65-L66) durchgereicht. Statt XSLT 3.0 §19.10 Fallback-Ausführung zu modellieren, schaltet das Flag die Streamability-Prüfung schlicht mit `if (streamingFallback) return;` stumm.
   - [`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L415): Interner Magic-String-Sentinel `"__dagny_init_globals_only__"` als `initialTemplate`-Name.
   - [`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L583-L585): Saxon-spezifische Output-Property-Aliases `{http://saxon.sf.net/}escape-uri-attributes` und `{http://saxon.sf.net/}include-content-type`.
   - Lose Mutator-Setter auf `DagnyTransformer` (`setAssertionsEnabled`, `setStreamingEnabled`, `setDynamicEvaluationEnabled`, `setBackwardsCompatibilityEnabled`, `setDefaultLanguage`, `setRawDeliveryFormat`, `setInitialDocumentUri`) sowie [`TransformRuntime.getRecordedMessages()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L375), die primär für das W3C-Harness-Setup existieren.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 46.1: Test-Only-Artefakte aus `:runtime` entfernen (`HIGH-H1`)
1. **Erweiterbarer `CollationResolver` statt hardcodierter `QT_FOTS_CASEBLIND_URI` ([`CollationRegistry.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationRegistry.java#L23-L45)):**
   - Entferne `QT_FOTS_CASEBLIND_URI` vollständig aus `CollationRegistry`.
   - Führe eine saubere, pro `Controller`/Prozessor injizierbare `CollationResolver`-Schnittstelle (funktionales Interface `URI -> Comparator<String>` / `Collation`) ein, die vor/nach den W3C-Standardcollations abgefragt wird.
   - Registriere die QT3-FOTS-Caseblind-Collation ausschließlich im `:test-harness` (QT3- und W3C-Runner) über diesen Resolver.
2. **Bereinigung von [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L271-L300):**
   - Entferne die Test-Only-Überladungen `openCursor(Reader, ...)` / `openCursor(InputStream, ...)` sowie das tote `readerSafe(InputStream)` aus Production und verlagere ggf. benötigte Cursor-Test-Helfer direkt in die zugehörigen Unit-Testklassen.
3. **Commit:** `refactor(runtime,test-harness): remove QT3 test collation URI and test-only streaming helpers from production`

### Schritt 46.2: `streaming-fallback`-Bereinigung & unveränderliche `TransformOptions` (`MEDIUM-H2`)
1. **Sauberes XSLT-3.0-Fallback-Modell statt Check-Bypass:**
   - Bündele Compiler-Konfigurationen in einem unveränderlichen `CompileOptions`-Record (z. B. `staticParameters`, `uriResolver`, `streamingFallbackPolicy`), sodass kein rohes `boolean streamingFallback` durch 5 Signatur-Ketten (`PrecedenceResolver`, `PackageLinker`, `StreamabilityChecker`, `FunctionStreamabilityAnalyzer`) gereicht werden muss.
   - Stelle im `StreamabilityChecker` klar, dass bei aktivierter Fallback-Policy (XSLT 3.0 §19.10) nicht blind jede statische Prüfung ignoriert wird, sondern nicht-streambare Konstrukte explizit auf Non-Streaming-Ausführung zurückgestuft werden (während echte Syntax-/Strukturfehler weiterhin gemeldet werden).
   - Entferne die fragilen `tc.id().startsWith("streaming-fallback")`-Heuristiken zugunsten der offiziellen W3C-Catalog-Dependency (`feature="streaming-fallback"`), sofern im Testkatalog deklariert.
2. **Konsolidierung von [`DagnyTransformer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java):**
   - Ersetze den Magic-String `"__dagny_init_globals_only__"` (`#L415`) durch ein explizites Enum/sealed `InitialModeOrInvocation` (z. B. `enum ExecutionEntry { MATCH, NAMED_TEMPLATE, INITIAL_FUNCTION, INIT_GLOBALS_ONLY }`).
   - Entferne bzw. verlagere die Saxon-Namespace-Output-Property-Aliases (`#L583-L585`) aus `DagnyTransformer` (falls für W3C-Tests benötigt, im `:test-harness` beim Übersetzen von Serialization-Params abbilden).
   - Bündele die Prozessor-Optionen (`assertionsEnabled`, `streamingEnabled`, `dynamicEvaluationEnabled`, `backwardsCompatibilityEnabled`, `defaultLanguage`, `rawDeliveryFormat`, `initialDocumentUri`, `collationResolver`, optionaler `MessageListener`) in einem unveränderlichen `TransformOptions`-Record mit Builder, und leite `TransformRuntime.getRecordedMessages()` über einen konfigurierbaren `MessageListener` (den das Harness registriert) statt eines impliziten globalen Message-Rekorders.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(compiler,jaxp): introduce immutable CompileOptions/TransformOptions and remove magic sentinels and test hooks`

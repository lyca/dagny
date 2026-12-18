# Session Context: Phase 87 – Unveränderliches Singleton `FunctionRegistry.standardShared()` & Loader-Nachprofilierung (`PERF-COMPILE2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 87** der Dagný-Architektur-Roadmap: **Eliminierung der ~800+ wiederholten `FunctionRegistry.standard()`-Neukonstruktionen (inkl. ~1.600 `ConcurrentHashMap`-Allokationen und ~300.000 `put`-Operationen pro 100-Template-Stylesheet!) in [`StylesheetInstructionAnalyzer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StylesheetInstructionAnalyzer.java#L573-L577), [`TemplateAndFunctionStaticChecker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/TemplateAndFunctionStaticChecker.java#L263-L295) und allen weiteren Read-Only-Analyzern über ein unveränderliches Singleton `FunctionRegistry.standardShared()` sowie anschließende Nachprofilierung des verbleibenden `XsltLoader`-Overheads**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Unveränderlichkeit & Multi-Tenant-Sicherheit:**
   - `FunctionRegistry.standardShared()` muss vollständig unveränderlich sein (`Map.copyOf(...)` für `functions` und `returnTypes` — kein `ConcurrentHashMap`-Resize, kein mutierbarer Zustand, 100 % sicher unter beliebiger Parallelität und Virtual Threads).
   - Bestehende Aufrufer, die explizit eigene Funktionen registrieren (z. B. `FunctionRegistryTest`), behalten `new FunctionRegistry()` bzw. `FunctionRegistry.standard()` als mutierbare Instanz (die aber ebenfalls günstig über Kopie aus `STANDARD_SHARED` oder direkte Registrierung aufgebaut werden kann).
   - Ein `register(...)`-Aufruf auf `standardShared()` muss deterministisch `UnsupportedOperationException` werfen.
2. **Kein verbleibender Per-Expression-`FunctionRegistry`-Bau im Compiler:**
   - Alle Read-Only-Analyzer und Compiler-Klassen ([`StylesheetInstructionAnalyzer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StylesheetInstructionAnalyzer.java#L575), [`TemplateAndFunctionStaticChecker`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/TemplateAndFunctionStaticChecker.java#L268-L289), [`XPathStaticAnalyzer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/XPathStaticAnalyzer.java#L25-L29), [`StaticNameResolver`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java#L91-L104), [`StaticTypeInferencer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticTypeInferencer.java#L72-L84), [`DagnyXPathCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathCompiler.java#L127) sowie die statischen Felder in `XPathEvaluator`, `XPathFunctionBytecodeCompiler`, `BuiltInFunctions`, `FunctionLookupRuntimeHelper`, `TransformExpressionHelper`) müssen auf `FunctionRegistry.standardShared()` umgestellt werden!
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `FunctionRegistryTest`, `ArchitectureMetricsTest`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `CompilerLoadingBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-COMPILE2`)

1. **Messbefunde nach Phase 80 (`CompilerLoadingBenchmark`, `-prof gc`):**
   - `modernXsltLoader`: sank bei 100 Templates von `225 ms` auf `92,2 ms`, aber die Allokationsrate fiel nur von `26,6 MiB/op` auf **`22,4 MiB/op`** (bzw. **`66,2 MiB/op`** bei 300 Templates!).
   - `dagnyFullCompile` / `dagnyJaxpNewTemplates` (`100` Templates): `115–203 ms` / **`27,6 MiB/op`** vs. `saxonCompile` `65 ms` / **`5,7 MiB/op`**.
2. **Mit JMH `-prof stack:lines=8` nachgewiesene Hauptursache:**
   - Top-Stack-Frames in `CompilerLoadingBenchmark.modernXsltLoader`:
     ```text
     ConcurrentHashMap.transfer / put / putVal
       <- FunctionRegistry.register
       <- FunctionRegistry.registerStandardFunctions
       <- FunctionRegistry.standard
       <- StylesheetInstructionAnalyzer.analyzeExpr (analyzeAvt / analyzeInstruction / analyzeTemplate)
     ```
   - [`FunctionRegistry.java#L50-L54`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionRegistry.java#L50-L54) erzeugt bei jedem Aufruf ein neues `FunctionRegistry` inkl. zweier leerer `ConcurrentHashMap`s und füllt ~200+ Standardfunktionen neu ein.
   - [`StylesheetInstructionAnalyzer.java#L575`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StylesheetInstructionAnalyzer.java#L575) ruft dies pro XPath-Ausdruck und pro AVT-Expression auf; [`TemplateAndFunctionStaticChecker.java#L268-L289`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/TemplateAndFunctionStaticChecker.java#L268-L289) nochmals 2× pro Template/Key/Accumulator!
3. **Sekundäre Hotspots aus dem selben Stack-Profil:**
   - `LoaderUtils.getAttribute`, `StructuredQName.of`, `LiteralAndTvtParser.getLiteralResultNamespaces` und `FlatNodeStore.getInScopeNamespaces` (wird in `XsltLoader` mehrfach pro Kind-Element aufgerufen statt im `ParseContext` vererbt/gecached!).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 87.1: Unveränderliches `FunctionRegistry.standardShared()` & Umstellung aller Read-Only-Aufrufer (`PERF-COMPILE2`)
1. **[`FunctionRegistry.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/FunctionRegistry.java#L45-L68):**
   - Ergänze einen privaten Konstruktor `FunctionRegistry(Map<FunctionKey, XPathFunction> functions, Map<FunctionKey, SequenceType> returnTypes)` sowie einen einmalig initialisierten unveränderlichen Holder `STANDARD_SHARED` (mit `Map.copyOf(...)` — kompakte, unveränderliche Open-Addressing-Map statt `ConcurrentHashMap`!).
   - Biete `public static FunctionRegistry standardShared()` an, der `STANDARD_SHARED` in $O(1)$ und mit **0 B Allokation** zurückgibt.
   - Optimiere `FunctionRegistry.standard()` für Aufrufer, die eine mutierbare Kopie brauchen (`new FunctionRegistry(new ConcurrentHashMap<>(STANDARD_SHARED.functions), new ConcurrentHashMap<>(STANDARD_SHARED.returnTypes))` — immer noch ohne 200+ Lambda-/Key-Neuallokationen!).
2. **Umstellung aller Read-Only-Aufrufer:**
   - Ersetze `FunctionRegistry.standard()` durch `FunctionRegistry.standardShared()` in:
     - [`StylesheetInstructionAnalyzer.java#L575`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StylesheetInstructionAnalyzer.java#L575)
     - [`TemplateAndFunctionStaticChecker.java#L268-L289`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/TemplateAndFunctionStaticChecker.java#L268-L289)
     - [`XPathStaticAnalyzer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/XPathStaticAnalyzer.java#L25-L29), [`StaticNameResolver.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java#L91-L104), [`StaticTypeInferencer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticTypeInferencer.java#L72-L84), [`DagnyXPathCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyXPathCompiler.java#L127)
     - Statische Konstanten in `XPathEvaluator`, `XPathFunctionBytecodeCompiler`, `BuiltInFunctions`, `FunctionLookupRuntimeHelper`, `TransformExpressionHelper`.
3. **Tests & Commit:**
   - Unit-Test in `FunctionRegistryTest`: `standardShared()` liefert dieselbe Instanz, wirft bei `register(...)` `UnsupportedOperationException`, und `standard()` liefert weiterhin eine isolierte, mutierbare Instanz.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime,compiler): introduce immutable FunctionRegistry.standardShared() for read-only analyzers and runtime lookups`

### Schritt 87.2: Nachprofilierung & Beseitigung der verbleibenden `XsltLoader`-/`Namespace`-Hotspots (`PERF-COMPILE2`)
1. **Messung & Stack-Profilierung nach Schritt 87.1:**
   - Führe `CompilerLoadingBenchmark` mit `-prof gc` und `-prof stack:lines=8` (für `modernXsltLoader` & `dagnyFullCompile`, `templateCount=100`) aus, um die nun sichtbar werdenden nächstgrößten Hotspots zu verifizieren.
2. **Gezielte Nachoptimierung der verbleibenden Top-Hotspots im Loader:**
   - Prüfe insb. wiederholte `store.getInScopeNamespaces(elemId)`-Aufrufe in `InstructionBuilder`, `LiteralAndTvtParser`, `OutputInstructionBuilder`, `ControlFlowInstructionBuilder`, `ModelBuilder`: Wenn ein Element `store.getNsDeclCount(elemId) == 0` hat, sind seine In-Scope-Namespaces **identisch** zu `context.namespaces()` — direkte Weiterverwendung statt bei jedem Kind-Element eine neue `HashMap` über Parent-Walk aufzubauen!
   - Prüfe `XPathStaticAnalyzer` / `StaticTypeScope`: vermeide unnötige `new XPathStaticAnalyzer(...)` + `new StaticTypeScope()`-Allokationen pro trivialem Ausdruck, wo ein wiederverwendeter Analyzer pro `AnalysisState` genügt.
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms -e .*\.legacy.* .*CompilerLoadingBenchmark\..*"`
   - Commit: `perf(compiler): reuse inherited in-scope namespace maps during stylesheet loading`

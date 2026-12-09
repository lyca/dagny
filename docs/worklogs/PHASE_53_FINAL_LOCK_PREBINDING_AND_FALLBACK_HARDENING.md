# Session Context: Phase 53 – Letzter `synchronized`-Monitor, letztes `SequenceType`-Pre-Binding & Bytecode-Fallback-Härtung (`MEDIUM-A6`, `MEDIUM-C2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 53** der Dagny-Architektur-Roadmap: **Eliminierung der letzten `synchronized`-Methoden im gesamten Produktionscode ([`InMemoryResultDocumentHandler`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/InMemoryResultDocumentHandler.java#L22-L44)), Beseitigung des letzten namespace-blinden Runtime-`SequenceTypeParser.parse`-Aufrufs ([`XPathTypeBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L204) / [`TypeValidator`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TypeValidator.java#L53-L58)) sowie Härtung des stillen AST-Interpreter-Fallbacks in [`ControllerEvaluationHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L67-L71)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero `synchronized` in Production:** Nach Abschluss dieser Phase darf es in `compiler/src/main/java` und `runtime/src/main/java` **keinen einzigen** `synchronized`-Block oder -Modifier mehr geben (100 % Loom-/Virtual-Thread-konform).
2. **100 % Compile-Time `SequenceType`-Binding:** Keine kompilierte Bytecode-Instruktion darf zur Laufzeit `SequenceType`-Strings ohne `NamespaceResolver` parsen.
3. **Keine stillen Interpreter-Fallbacks im regulären Bytecode-Pfad:** Ein explizites Diagnose-/Strict-Flag muss in Tests verifizieren können, dass regulär kompilierte Stylesheets den Tree-Walking-Interpreter (`compiler/xslt/eval/`) nicht unbemerkt als Fallback nutzen (legitime Nutzung nur für statische Ausdrücke/`use-when` und `xsl:evaluate`).
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-A6`, `MEDIUM-C2`)

1. **Letzter `synchronized`-Monitor & letztes namespace-blindes `SequenceType`-Parsing (`MEDIUM-A6`):**
   - [`InMemoryResultDocumentHandler.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/InMemoryResultDocumentHandler.java#L22-L44) enthält die letzten 4 `synchronized`-Methoden im gesamten Produktionscode (`openResultDocument`, `closeResultDocument`, `discardResultDocument`, `getResults`).
   - [`XPathTypeBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L204) emittiert noch einen `invokestatic`-Aufruf auf [`TypeValidator.parseSequenceType(String)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TypeValidator.java#L53-L58), der zur Laufzeit `SequenceTypeParser.parse(asTypeStr.trim())` **ohne** `NamespaceResolver` ausführt (benutzerdefinierte Schema-/Element-Präfixe schlagen fehl).
2. **Stiller AST-Interpreter-Fallback in [`ControllerEvaluationHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L67-L71) (`MEDIUM-C2`):**
   - Der Tree-Walking-Interpreter in `compiler/xslt/eval/` (`14` Dateien, `3.640 LOC`) wird legitim für statische Compile-Time-Ausdrücke (`xsl:use-when`, Shadow-Attributes) und dynamisches `xsl:evaluate` benötigt.
   - In [`ControllerEvaluationHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L67-L71) (sowie in `KeyDefinition.java#L82-L83` und `AccumulatorDefinition.java#L72-L73,L99-L100,L205-L206,L255-L256`) dient `XPathEvaluator` jedoch weiterhin als stiller Runtime-Fallback, falls ein Ausdruck/Pattern versehentlich keinen `CompiledXPathRef`/`CompiledPatternRef`-Index erhalten hat — Bugs im Bytecode-Compiler bleiben dadurch unbemerkt und verschlechtern die Performance stillschweigend.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 53.1: `InMemoryResultDocumentHandler` lock-frei/ReentrantLock & `XPathTypeBytecodeCompiler` Pre-Binding (`MEDIUM-A6`)
1. **Entfernung von `synchronized` in [`InMemoryResultDocumentHandler.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/InMemoryResultDocumentHandler.java#L22-L44):**
   - Ersetze `synchronized` durch `ReentrantLock` (oder `ConcurrentHashMap<String, StringWriter>` + `ConcurrentHashMap.newKeySet()`), und verifiziere per `grep -rn "\bsynchronized\b" compiler/src/main/java runtime/src/main/java`, dass **0 Treffer** im Code verbleiben.
2. **Compile-Time-Pre-Binding in [`XPathTypeBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L204):**
   - Parse den `SequenceType` zur Compile-Zeit mit dem aktiven `NamespaceResolver` / `xpathDefaultNamespace` (wie in den anderen Zweigen von `XPathTypeBytecodeCompiler`) und registriere das vorgebundene `SequenceType`-Objekt im `StylesheetConstantPool` statt `TypeValidator.parseSequenceType(String)` zur Laufzeit aufzurufen.
   - Entferne [`TypeValidator.parseSequenceType(String)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TypeValidator.java#L53-L58) ersatzlos, sobald kein Aufrufer mehr existiert.
   - Ergänze einen Test mit einem benutzerdefinierten Präfix (z. B. `xmlns:my="urn:test"` + `instance of element(my:item)` / `treat as my:item` / `castable as`), der das Pre-Binding absichert.
3. **Commit:** `refactor(runtime,compiler): remove last synchronized monitor and pre-bind remaining SequenceType in XPathTypeBytecodeCompiler`

### Schritt 53.2: Strict-Bytecode-Audit für den AST-Interpreter-Fallback (`MEDIUM-C2`)
1. **Audit & Schließung unkompilierter Pfade:**
   - Füge am `Controller` (oder als opt-in `TransformOptions.strictBytecodeOnly()`-Flag, standardmäßig `false` bzw. in dedizierten Compiler-Audit-Tests `true`) eine Prüfung ein, die bei einem unerwarteten Fallback auf `xpathEvaluatorBridge` in [`ControllerEvaluationHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ControllerEvaluationHelper.java#L67-L71) sowie in `KeyDefinition` / `AccumulatorDefinition` eine aussagekräftige `IllegalStateException("Unexpected AST interpreter fallback for ...")` wirft (explizites `xsl:evaluate` und statisches `evalStatic` bleiben davon ausgenommen).
   - Aktiviere diesen Strict-Bytecode-Audit in einem dedizierten JUnit-Suite-Test über typische XSLT-3.0-Konstrukte (Templates, Funktionen, `xsl:key`, `xsl:accumulator`, `xsl:for-each-group`, `xsl:sort`, `xsl:merge`, `xsl:iterate`, AVTs, HOF-Closures, Patterns) und schließe jeden ggf. noch aufgedeckten unkompilierten Pfad direkt im Bytecode-Compiler.
2. **Architektur-Doku aktualisieren:**
   - Aktualisiere [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md), sodass der aktuelle Stand nach Phasen 43–53 (leere LOC-Baseline, 0 `synchronized`, isolierte `PackageRegistry`, $O(N)$ `group-by`, kanonische XDM-Ordnung, `sealed`/`final` Exceptions) korrekt dokumentiert ist.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `test(compiler,runtime): add strict bytecode-only fallback guard and update technical debt documentation`

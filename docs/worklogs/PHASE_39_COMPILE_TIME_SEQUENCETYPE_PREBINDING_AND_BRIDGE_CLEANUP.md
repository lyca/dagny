# Session Context: Phase 39 – Compile-Time `SequenceType`-Pre-Binding & Legacy-Bridge-Abbau (`HIGH-P1`, `MEDIUM-A2`, `LOW-A4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 39** der Dagny-Architektur-Roadmap: **Eliminierung jeglichen Laufzeit-Re-Parsings von `SequenceType`- und `cast as`-Strings über `BSM_CLASS_DATA_AT` ([`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java#L23-L55)), Rückbau redundanter statischer `SEQUENCE_TYPE_CACHE`-Maps sowie Ablösung der 7 statischen `volatile`-Brücken in [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L46-L61) und der toten No-Op-Fassade in [`TransformRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L127-L150)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Keine Rückwärtskompatibilität für interne Altlasten (`AGENTS.md`):** Tote No-Op-Methoden und veraltete String-Parsing-Brücken werden direkt entfernt, nicht gepflegt.
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Schritt grün bleiben.
3. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
4. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-P1`, `MEDIUM-A2`, `LOW-A4`)

1. **`HIGH-P1` (Laufzeit-Re-Parsing von `SequenceType` & `cast as`-Strings inkl. Namespace-Verlust):**
   - Während [`XPathTypeBytecodeCompiler.emitLoadSequenceType`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L131-L135) bei vorhandenem `StylesheetConstantPool` bereits `pool.registerObject(sequenceType)` nutzt, serialisieren zahlreiche andere Codegen-Pfade ein bereits geparstes `SequenceType` per `.toString()` in einen `String`-Konstanten-Load und parsen es zur Laufzeit erneut:
     - [`InstructionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L763,L794) (`setNextIterateParam*`),
     - [`FlowInstructionCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L284,L307,L314) (`bindIterateParam*`),
     - [`TransformMethodCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java#L124) -> [`TransformDispatchSupport.validateGlobalContextItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformDispatchSupport.java#L342) (völlig ungecacht!),
     - [`RuntimeTemplateHelper.enterTemplate`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeTemplateHelper.java#L69-L71).
   - Schlimmer: `SequenceTypeParser.parse(String)` arbeitet ohne `namespaceResolver` (`null`), wodurch präfixbehaftete Elementtests (`element(ns:foo)`) Namespace-Kontext verlieren oder in den zwei doppelten, unbegrenzten `static final ConcurrentHashMap<String, SequenceType> SEQUENCE_TYPE_CACHE` ([`TypeValidator.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TypeValidator.java#L48), [`RuntimeTemplateHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeTemplateHelper.java#L34)) kollidieren.
   - Zudem emittiert [`XPathTypeBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L107,L126) für `cast as` / `castable as` nur den rohen String `expr.singleType().targetType()`, was zur Laufzeit String-Präfix-Stripping in `XsCastHelper` auslöst.
2. **`MEDIUM-A2` (Statische `volatile`-Brücken in `Controller`):**
   - [`CompilerRuntimeBridge.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java#L27-L96) überschreibt 7 statische `volatile`-Felder auf [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L46-L61), statt diese Services sauber instanzgebunden über [`Executable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java) zu injizieren.
3. **`LOW-A4` (Tote No-Op-Methoden in `TransformRuntime`):**
   - [`TransformRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L127-L150,L349) enthält ~15 leere Legacy-Methoden (`registerStylesheet`, `clearAllStylesheetRegistrations`, `registerStylesheetModes`, `emitDocument` u. a.).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 39.1: Compile-Time-Pre-Binding für alle `SequenceType`s & `cast as`-Zieltypen (`HIGH-P1`)
1. **Vollständige `StylesheetConstantPool`-Bindung für `SequenceType`:**
   - Stelle `InstructionBytecodeCompiler`, `FlowInstructionCompiler`, `TransformMethodCompiler` und `RuntimeTemplateHelper.enterTemplate` von `String asTypeStr` auf direkt im `StylesheetConstantPool` registrierte `SequenceType`-Objekte (inkl. aufgelöstem Namespace-Kontext) um.
   - Prüfe per `grep -rn "SequenceTypeParser.parse" runtime/`, dass im Hot-Path von Bytecode-Transformationsausführungen kein String-Re-Parsing mehr stattfindet; entferne die doppelten statischen `SEQUENCE_TYPE_CACHE`-Maps in `TypeValidator` und `RuntimeTemplateHelper` (behalte nur noch dynamische Fälle wie `xsl:evaluate` / `TypeValidator.parseSequenceType`, falls von Tests direkt aufgerufen).
2. **Pre-Binding für `cast as` / `castable as` ([`XPathTypeBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L100-L129)):**
   - Löse bekannte eingebaute `AtomicType`s bereits zur Compile-Zeit auf und emittiere direkte `TypeValidator.castToAtomicType(Controller, Sequence, AtomicType, boolean)`-Aufrufe über `StylesheetConstantPool` / `enum`-Konstanten ohne Laufzeit-Präfix-Stripping (`stripXsPrefix`).
3. **Commit:** `refactor(codegen,runtime): pre-bind SequenceType and cast AtomicType via class data instead of runtime string parsing`

### Schritt 39.2: Ablösung der statischen `Controller`-Brücken & Entfernung toter `TransformRuntime`-Fassaden (`MEDIUM-A2`, `LOW-A4`)
1. **Tote No-Ops in [`TransformRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L127-L150,L349) & [`W3cTestSuiteRunner.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/W3cTestSuiteRunner.java#L72) löschen:**
   - Entferne alle ~15 leeren Stub-Methoden (`registerStylesheet`, `unregisterStylesheet`, `clearAllStylesheetRegistrations`, `registerStylesheetFunctions`, `registerStylesheetKeys`, `registerStylesheetAccumulators`, `registerStylesheetAttributeSets`, `registerWhitespaceFilter`, `registerStylesheetModes`, `initStylesheetModes`, `registerElementContext`, `registerAttributeContext`, `registerDocumentInstruction`, `registerStylesheetInitializer`, `initStylesheet`, `emitDocument`).
2. **Instanzgebundene `RuntimeServices` am `Executable` / `Controller` (`MEDIUM-A2`):**
   - Bündele die in [`Controller.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L46-L61) definierten Bridge-Interfaces (`XPathEvaluatorBridge`, `PatternMatcherBridge`, `AvtEvaluator`, `OutputPropertiesResolver`, `StreamingNavigatorBridge`, `TransformBridge`) in einem unveränderlichen Record `CompilerServices` auf `Executable` / `DagnyTemplates` (bzw. `DagnyXPathExpression`), und reduziere die statische Initialisierung auf eine einzige ServiceLoader-/Factory-Registrierung bzw. reine `Executable`-Konstruktion ohne veränderliche globale `volatile`-Setter.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(runtime,compiler): remove dead TransformRuntime no-ops and move compiler bridges off static Controller fields`

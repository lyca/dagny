# Dagny – Arbeitsauftrag Phase 2: State-Isolation, Thread-Safety & Loom-Readiness

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 2 der Architektur-Roadmap):**
Vollständige Eliminierung aller `ThreadLocal`-Leaks, Cross-Transform-Cache-Pollution (`FUNCTION_CACHE`), `ScopedValue`/`ThreadLocal`-Divergenzen (`UNMANAGED_CONTROLLER`, `DEFAULT_COLLATION`), unvollständiger Stack-Rollbacks bei `xsl:try`/`xsl:catch` sowie mutierbarer Zustände in der Compiler-Pipeline. Am Ende dieser Phase sind sowohl `Executable` (Laufzeit-Ausführung auf Virtual Threads) als auch `DagnyCompiler` (parallele Kompilierung) uneingeschränkt thread-safe.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) darf zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - **Verbot von statischen `ThreadLocal`-Caches:** Weder im `compiler` noch in der `runtime` dürfen `ThreadLocal`-Felder für Transformations- oder Kompilierungszustand genutzt werden.
   - Unveränderlicher Stylesheet-Zustand gehört in `Executable`; dynamischer Laufzeitzustand gehört ausschließlich in den `Controller` (gebunden über `ScopedValue<Controller> Controller.CURRENT`).
3. **Methodengröße & JVM-Limits**:
   - Keine Methode darf sich dem 64-KB-Bytecode-Limit nähern; Hilfsklassen fokussiert halten (< 500 LOC pro Klasse).
4. **Verifikation & Atomare Commits**:
   - Jeder Zwischenschritt muss einzeln durch Unit-Tests und W3C-Tests verifiziert und mit dem angegebenen **Conventional Commit** abgeschlossen werden.
   - **WICHTIG:** Die Arbeitsauftrags- und Kontext-Dateien (`SESSION_CONTEXT*.md`, `PHASE_*.md`) dürfen **niemals** mit-committet werden (vor jedem Commit `git status` prüfen und nur die geänderten Produktiv-/Testdateien via `git add <file>` stagen!).

---

## 3. Test-Befehle

```bash
# 1. Alle Unit- und Äquivalenz-Tests (Compiler + Runtime)
./gradlew test

# 2. Einzelnes W3C-Test-Set oder einzelnen Testfall ausführen
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=<testSet> -Ddagny.w3c.caseFilter=<caseName>

# 3. Komplette W3C-Suite (am Phasen-Ende zur Regressionsprüfung)
./gradlew :test-harness:w3cTest
```

---

## 4. Aufgaben-Schritte

### Schritt 2.1: Verlagerung des `<xsl:function cache="yes">`-Caches in den `Controller`

#### Problem & Ursache
In `compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java` (Zeilen 37–46) und `../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java` (Zeilen 91–108, 168–170) wird der Memoisierungs-Cache für `<xsl:function cache="yes">` bzw. `new-each-time="no"` in einem `public static final ThreadLocal<Map<List<Object>, Sequence>> FUNCTION_CACHE` gehalten:
1. **Cross-Transform Data Corruption:** `clearFunctionCache()` wird nur am Ende von `AstInstructionEvaluator.evaluateStylesheet` aufgerufen, **nicht** aber bei der regulären Bytecode-Ausführung über `DagnyTransformer`! Auf wiederverwendeten Carrier-Threads (oder Thread-Pools) bleiben Ergebnisse früherer Transformationen im `ThreadLocal` hängen.
2. **Kollisionen verschiedener Funktionen:** Der Cache-Key in `FunctionDefinition.evaluate` (Zeilen 91–105) besteht ausschließlich aus den Funktionsargumenten (`List<Object>`), **ohne** den Funktionsnamen (`StructuredQName`) oder die `FunctionDefinition`-Instanz! Zwei verschiedene gecachte Funktionen mit denselben Argumenten (z. B. `f:one(1)` und `f:two(1)`) überschreiben sich gegenseitig die Ergebnisse.
3. **Memory-Leak:** Über `NodeIdentityKey(NodeItem)` bleiben ganze `FlatNodeStore`-Dokumentbäume im `ThreadLocal` gepinnt.

#### Aufgaben
1. **Instanzgebundenen Funktions-Cache im `Controller` (`runtime/src/main/java/de/lyca/dagny/runtime/Controller.java`) anlegen**:
   - Füge im `Controller` eine instanzgebundene `Map<Object, Sequence> functionCache = new HashMap<>()` mit Zugriffsmethoden `getCachedFunctionResult(Object key)` und `putCachedFunctionResult(Object key, Sequence result)` hinzu.
   - Da für jede Transformation ein frischer `Controller` erzeugt wird, entfällt jedes manuelle `clearFunctionCache()` und jeder Memory-Leak nach Transformationsende automatisch.
2. **Cache-Key um Funktions-Identität erweitern (`../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java`)**:
   - Nimm `this` (oder `this.name()` + `this.arity()`) als erstes Element in den Cache-Key auf (z. B. über ein kompaktes `record FunctionCacheKey(StructuredQName name, int arity, List<Object> argKeys)`).
   - Lies und schreibe den Cache über `Controller.CURRENT.isBound() ? Controller.CURRENT.get() : null` (bzw. den übergebenen `Controller`), statt über `AstInstructionEvaluator.FUNCTION_CACHE`.
3. **`AstInstructionEvaluator.FUNCTION_CACHE` und `clearFunctionCache()` entfernen**:
   - Lösche das `ThreadLocal` `FUNCTION_CACHE` und `clearFunctionCache()` restlos aus `AstInstructionEvaluator.java`.
4. **Unit-Test für Funktions-Cache-Isolation schreiben**:
   - Teste zwei verschiedene `<xsl:function cache="yes">`-Funktionen mit identischen Argumenten im selben Stylesheet sowie zwei aufeinanderfolgende Transformationen auf demselben Thread.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=function
```

#### Commit
```text
refactor(runtime): move memoized function cache from static ThreadLocal into Controller
```

---

### Schritt 2.2: Eliminierung von `CollationContext.DEFAULT_COLLATION` und `TransformRuntime.UNMANAGED_CONTROLLER`

#### Problem & Ursache
1. **`CollationContext.DEFAULT_COLLATION` (`runtime/src/main/java/de/lyca/dagny/runtime/CollationContext.java:6-29`)**:
   - Hält einen `ThreadLocal<Deque<String>>`-Stack für `default-collation`.
   - Noch schlimmer: In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java` (Zeilen 90–93) emittiert der Bytecode am Start von `transform()` zwar `TransformRuntime.pushDefaultCollation(uri)`, ruft aber am Ende von `transform()` **niemals** `popDefaultCollation()` auf! Dadurch wächst die `ThreadLocal`-Deque auf dem Thread bei jeder Transformation unbegrenzt an und verunreinigt nachfolgende Transformationen ohne eigene `default-collation`.
2. **`TransformRuntime.UNMANAGED_CONTROLLER` (`runtime/src/main/java/de/lyca/dagny/runtime/TransformRuntime.java:115-120, 188-192`)**:
   - Wenn Code außerhalb von `ScopedValue.where(Controller.CURRENT, ctrl)` läuft, legt `TransformRuntime.currentController()` stillschweigend einen Fallback-`Controller` in einem statischen `ThreadLocal` an, der jedoch für direkten Code, der `Controller.CURRENT.get()` abfragt, unsichtbar ist.

#### Aufgaben
1. **Default-Collation-Stack in den `Controller` verlagern**:
   - Verschiebe den `Deque<String> defaultCollationStack` aus `CollationContext` als Instanzfeld in den `Controller` (`pushDefaultCollation`, `popDefaultCollation`, `currentDefaultCollation`).
   - Leite `CollationContext.pushDefaultCollation` / `popDefaultCollation` / `currentDefaultCollation` (falls als Fassade noch benötigt) direkt an den aktuellen `Controller` weiter und entferne das `ThreadLocal` aus `CollationContext`.
2. **`popDefaultCollation` in `TransformMethodCompiler` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java:90-93`) symmetrisch aufrufen**:
   - Stelle sicher, dass jedes `pushDefaultCollation` am Methodenende (bzw. bei der Initialisierung des `Controller`) sauber bereinigt wird.
3. **`TransformRuntime.UNMANAGED_CONTROLLER` ablösen**:
   - Prüfe alle Einstiegspunkte (insb. Unit-Tests oder Helper-Aufrufe) und binde bei Bedarf `ScopedValue.where(Controller.CURRENT, controller)` sauber am Einstiegspunkt. Entferne das `ThreadLocal<Controller> UNMANAGED_CONTROLLER` aus `TransformRuntime`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=collation
```

#### Commit
```text
refactor(runtime): eliminate unmanaged controller and collation ThreadLocals in favor of ScopedValue
```

---

### Schritt 2.3: Transaktionales Stack-Unwinding in `TryScope` und `try/finally`-Guards im Template-Bytecode

#### Problem & Ursache
1. **Unvollständiges Stack-Unwinding bei `xsl:try`/`xsl:catch`**:
   - `TryScope` (`../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScope.java`) und `TryScopeManager` (`TryScopeManager.java:39-55, 92-141`) sichern beim Betreten eines `<xsl:try>`-Blocks nur 3 von 12 `Controller`-Stacks (`principalNodeDepth`, `contextStackDepth`, `variableMark`).
   - Folgende **9 Stacks im `Controller`** werden bei einer Exception innerhalb eines `<xsl:try>` (z. B. geworfen tief in einem aufgerufenen Template, einer Merge-Gruppe oder `xsl:for-each-group`) **nicht** zurückgerollt:
     1. `templateFrameStack` (`pushTemplateFrame` / `popTemplateFrame`)
     2. `backwardsCompatibleStack` (`pushBackwardsCompatible` / `popBackwardsCompatible`)
     3. `packageStylesheetStack` (`pushPackageStylesheet` / `popPackageStylesheet`)
     4. `modeStack` (`pushMode` / `popMode`)
     5. `tunnelStack` (`pushTunnelParams` / `popTunnelParams`)
     6. `pendingParamsStack` (`pushPendingParams` / `popPendingParams`)
     7. `regexGroupStack` (`pushRegexGroups` / `popRegexGroups`)
     8. `currentGroupStack` (`pushCurrentGroup` / `popCurrentGroup`)
     9. `mergeGroupStack` (`pushMergeGroup` / `popMergeGroup`)
2. **Fehlender `try/finally`-Guard im generierten Template-Bytecode (`BytecodeCompiler.java:388-439`)**:
   - Jede generierte `template_N`-Methode ruft im Prolog `pushTemplateFrame`, `pushBackwardsCompatible` und `pushPackageStylesheet` auf, führt die entsprechenden `pop*`-Aufrufe im Epilog aber **ohne `try/finally`-Exception-Handler** aus. Wirft das Template eine Exception, die weiter oben von `<xsl:catch>` gefangen wird, bleiben die Frames des abgebrochenen Templates auf dem `Controller`-Stack liegen!
3. **Symptom-Workaround in `TransformExpressionHelper.java` (`messageDepth() > 0`)**:
   - An ~24 Stellen in `TransformExpressionHelper.java` werden `XsltErrorException`s bei `ctrl.messageDepth() > 0` einfach verschluckt (`if (ctrl == null || ctrl.messageDepth() == 0) throw e;`), weil ein Fehler innerhalb von `<xsl:message>` sonst `messageDepth` nicht dekrementiert hätte.

#### Aufgaben
1. **Alle Stack-Tiefen im `Controller` und `TryScope` sichern und zurückrollen**:
   - Ergänze im `Controller` für alle 9 oben genannten Deques/Stacks `depth()`- und `restoreDepth(int targetDepth)`-Methoden (bzw. ein gebündeltes `Controller.StackSnapshot captureStackSnapshot()` und `ctrl.restoreStackSnapshot(StackSnapshot)`).
   - Speichere diesen `StackSnapshot` (inkl. `messageDepth` und `defaultCollationStack`-Tiefe) in `TryScope` und stelle ihn in `TryScopeManager.rollbackAndCatch(...)` sowie `cleanupTryCatch(...)` bei einem Fehler vollständig wieder her.
2. **Template-Prolog/-Epilog in `BytecodeCompiler.compileTemplateMethod` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java:388-439`) absichern**:
   - Stelle sicher, dass sowohl beim normalen Rücksprung als auch bei einer Exception der Zustand sauber aufgeräumt wird (durch `TryScope`-Snapshot-Rollback und/oder `cb.trying(...)` für `xsl:message`-Depth in `InstructionBytecodeCompiler`).
3. **`messageDepth() > 0`-Workaround in `TransformExpressionHelper.java` prüfen und bereinigen**:
   - Sorge in `InstructionBytecodeCompiler.compileMessage` dafür, dass `enterMessage()` / `exitMessage()` gegen Exceptions abgesichert sind, und entferne ungerechtfertigtes Exception-Swallowing in `TransformExpressionHelper`, wo W3C-Tests echte dynamische Fehler (`XTDE*`/`XPTY*`/`FOAR*`) auch innerhalb von `<xsl:message>` erwarten.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=try
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=message
```

#### Commit
```text
fix(runtime,codegen): ensure transactional stack unwinding in xsl:try and generated template methods
```

---

### Schritt 2.4: Thread-Safety der Compiler-Pipeline (`StreamabilityChecker`, `BytecodeCompiler`, `InstructionBuilder`)

#### Problem & Ursache
Auch die Kompilierungspipeline selbst enthält noch mutierbaren globalen/ThreadLocal-Zustand und In-Place-Mutationen:
1. **`StreamabilityChecker` (`compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java:21-26`)**:
   - Nutzt 6 `private static final ThreadLocal<...>`-Felder (`STREAMABLE_ACCUMULATORS`, `ACCUMULATOR_INITIAL_VALUES`, `TEMPLATE_STREAMABILITY`, `IN_FOR_EACH_GROUP`, `DECLARED_STREAMABLE`, `TEMPLATE_BODIES`).
2. **`BytecodeCompiler.currentMergeIndexMap` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java:65`)**:
   - Nutzt ein `static final ThreadLocal<Map<MergeInstruction, Integer>>`, obwohl `BytecodeCompiler` bereits pro Kompilierung ein eigenes `CompilationContext ctx`-Objekt besitzt!
3. **`InstructionBuilder.iterateParamStack` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/InstructionBuilder.java:17`)**:
   - Nutzt eine `private static final Deque<Set<String>> iterateParamStack = new ArrayDeque<>()` (nicht einmal `ThreadLocal`!), was bei paralleler Stylesheet-Kompilierung sofort zu einer `ConcurrentModificationException` bzw. Datenkorruption führt.
4. **In-Place-Mutation des `Stylesheet`-ASTs in `BytecodeCompiler.compile` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java:86, 141`)**:
   - `TextNodeCompiler.stripWhitespace(stylesheet)` mutiert `stylesheet.templates()` (`ArrayList.set(...)`) direkt in-place während der Code-Generierung.

#### Aufgaben
1. **`StreamabilityChecker` (`StreamabilityChecker.java`) auf Instanz-/Kontext-Felder umstellen**:
   - Da `StreamabilityChecker` für jeden Check-Durchlauf ein Kontext-Objekt nutzen kann (oder als kurzlebige Instanz pro Stylesheet-Prüfung aufgerufen wird), ersetze die 6 statischen `ThreadLocal`-Felder durch normale private Instanzfelder einer pro Check instanziierten `StreamabilityAnalysisSession` (oder Instanzmethoden auf `StreamabilityChecker` mit `new StreamabilityChecker(...).check(...)`).
2. **`BytecodeCompiler.currentMergeIndexMap` (`BytecodeCompiler.java:65`) in `CompilationContext` verschieben**:
   - Verschiebe `mergeIndexMap` als normales Feld in `CompilationContext` (`../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilationContext.java`) und greife in `FlowInstructionCompiler` über `ctx.mergeIndexMap()` darauf zu.
3. **`InstructionBuilder.iterateParamStack` (`InstructionBuilder.java:17`) in `ParserContext` verschieben**:
   - Verschiebe `iterateParamStack` als Instanzfeld in den `ParserContext`, der ohnehin an alle Methoden von `InstructionBuilder` übergeben wird.
4. **`TextNodeCompiler.stripWhitespace` einmalig im Loader ausführen oder defensiv kopieren**:
   - Führe das Whitespace-Stripping der Template-Bodies beim Abschluss des Ladens im `StylesheetParser` aus (bevor das `Stylesheet`-Model als unveränderlicher AST weitergegeben wird) oder erzeuge in `TextNodeCompiler` eine neue Liste ohne In-Place-Mutation des Eingabe-Models.
5. **Parallel-Kompilierungs-Test ergänzen**:
   - Schreibe einen Test in `compiler/src/test/java/...`, der 8 verschiedene Stylesheets gleichzeitig über `Executors.newVirtualThreadPerTaskExecutor()` kompiliert und ausführt.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
refactor(compiler): remove compiler ThreadLocals and in-place stylesheet mutation for concurrent compilation
```

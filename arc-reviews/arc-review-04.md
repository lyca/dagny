# Principal Compiler- & JVM-Architektur-Audit: Dagný (XSLT 3.0 / XPath 3.1 auf Java 25 LTS)

---

## 1. Architektur-Urteil (Executive Summary)

### 1.1 Echter AOT-/Bytecode-Compiler vs. „Fake-Compiler“ (Hybrid-Realität)
Die Codebase ist **kein durchgängiger XSLT-3.0-/XPath-3.1-Bytecode-Compiler**, sondern ein **asymmetrischer Hybrid aus einem partiellen Bytecode-Skelett-Generator und zwei großen Tree-Walking-AST-Interpretern**:

1. **Was tatsächlich in JVM-Bytecode (`java.lang.classfile`, JEP 484) übersetzt wird:**
    - Pro Stylesheet wird über [`BytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L91-L97) eine versteckte Klasse (`GeneratedStylesheet_N`) mittels `MethodHandles.Lookup.defineHiddenClassWithClassData(..., NESTMATE)` erzeugt. Konstanten und AST-Referenzen werden über `ConstantDescs.BSM_CLASS_DATA_AT` (`ldc` Dynamic Constants) aus einem [`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) geladen ([`BytecodeCompiler.emitClassDataLoad`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L970-L980)).
    - Das Template- und Mode-Routing in [`TemplateDispatchCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TemplateDispatchCompiler.java#L173-L197) und [`ModeDispatchCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java#L397-L485) generiert echte `tableswitch`- (über `NodeKind`) und `lookupswitch`-Instruktionen (über 32-Bit-`NamePool`-Fingerprints) inkl. Batch-Splitting.
    - Das Kontrollfluss-Gerüst von XSLT-Instruktionen (`xsl:if`, `xsl:choose`, `xsl:for-each`, `xsl:iterate`, `xsl:try`/`xsl:catch`) wird in [`InstructionBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java) und [`FlowInstructionCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java) als Bytecode-Schleifen und Sprünge emittiert, flankiert von Method-Splitting gegen das 64-KB-Limit ([`InstructionChunker`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java), [`ChunkManager`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ChunkManager.java)).

2. **Wo die Architektur zur Laufzeit in einen Tree-Walking-Interpreter und Monolithen kollabiert:**
    - **XPath-Codegen ist nur eine Fassade (~5 % Abdeckung):** [`XPathBytecodeCompiler.canCompileDirectly`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java#L58-L96) übersetzt ausschließlich Literale, Slot-aufgelöste Variablen, `.`, `()`, `true()`/`false()`, einstufige relative `child::`-/`attribute::`-Schritte ohne Prädikate sowie 8 binäre Operatoren (`+`, `-`, `*`, `div`, `=`, `!=`, `eq`, `ne`). **Jeder andere XPath-Ausdruck** (alle Prädikate `a[b]`, mehrstufige Pfade `a/b/c`, absolute Pfade `/a`, andere Achsen, alle Funktionsaufrufe, `for`/`let`/`some`/`every`, `if`, Maps, Arrays, Lookup `?`, `!`, `=>`, `to`, `||`, `cast as`, `instance of`) fällt über [`XPathBytecodeCompiler.emitFallback`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java#L302-L323) auf `Controller.evalSequence` $\rightarrow$ [`CompilerRuntimeBridge`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java#L48-L65) $\rightarrow$ [`XPathEvaluator.eval`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L168-L410) (Tree-Walking-Interpreter) zurück.
    - **Selbst der XPath-Fast-Path wird in 80 % der XSLT-Instruktionen gar nicht erst aufgerufen:** [`XPathBytecodeCompiler.emitXPathEvaluation`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java#L38) wird im gesamten Compiler nur an **drei Stellen** aufgerufen: [`VariableInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L147), [`SequenceInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L490) und [`ValueOfInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L765) (sowie `emitTest` in `xsl:if`/`xsl:when`). Alle übrigen Instruktionen (`xsl:apply-templates`, `xsl:for-each`, `xsl:for-each-group`, `xsl:iterate`, `xsl:with-param`, `xsl:param`, `xsl:copy-of`, `xsl:sort`, `xsl:map-entry`, `xsl:next-iteration`) rufen direkt [`BytecodeCompiler.emitXPathNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L951-L959) auf und übergeben das `XPathNode`-AST-Objekt zur Interpretation an die Runtime.
    - **Zweiter Tree-Walking-Interpreter für XSLT-Instruktionen ([`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java)):** Für `xsl:variable`-Rümpfe in Funktionen, `xsl:evaluate` und Fallback-Pfade existiert mit [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L275-L922) (1.481 Zeilen) ein zweiter, komplett redundanter XSLT-AST-Interpreter, der obendrein bei [`LiteralResultElement`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L754) und [`DocumentInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L554) über [`parseFragmentToNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L1277-L1324) Bäume in einen `StringWriter` serialisiert und **zur Laufzeit per XML-Parser (`DocumentRuntime.loadXmlFragment`) neu parst**.
    - **Statische Analyse-Pipeline (`XPathStaticAnalyzer`) ist im Hauptpfad wirkungslos (Dead-End):** Obwohl mit [`XPathStaticAnalyzer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/XPathStaticAnalyzer.java), [`StaticNameResolver`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java), [`StaticTypeInferencer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticTypeInferencer.java) und [`ConstantFolder`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/ConstantFolder.java) eine saubere 3-Pass-Analyse existiert, wird sie für Instruktions-ASTs nie ausgeführt. Wo sie in [`StaticChecker.validatePatternVariables`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StaticChecker.java#L804-L828) für Patterns aufgerufen wird, **wird der zurückgegebene, aufgelöste AST verworfen**! Infolgedessen ist `VariableRefExpr.slot()` zur Codegen-Zeit fast immer `-1`, sodass [`BytecodeCompiler.preScanAstVariableSlots`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1068-L1154) die Slot-Bindung ad-hoc nachbauen muss, während FLWOR-Variablen (`for`/`let`/`some`/`every`) und Funktionsparameter über `HashMap<String, Sequence>` nachgeschlagen werden.

### 1.2 Thread-Safety & Virtual Threads (Project Loom)
**Nicht produktionsreif für hochparallele Virtual-Thread-Umgebungen.** Zwar wurde [`Controller.CURRENT`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L47) auf Java 25 `ScopedValue<Controller>` vorbereitet, dieses Design wird jedoch durch **9 `ThreadLocal`-Felder**, geleakte Fallback-Controller ([`TransformRuntime.UNMANAGED_CONTROLLER`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L115)), einen niemals geleerten `ThreadLocal`-Funktionscache ([`AstInstructionEvaluator.FUNCTION_CACHE`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L37-L38)), in-place mutierte [`Stylesheet`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L86)-Modelle und fehlende `try/finally`-Blöcke im generierten Template-Bytecode untergraben.

### 1.3 Gesamturteil
| Dimension | Bewertung | Fazit |
| :--- | :--- | :--- |
| **NodeStore & NamePool** | **Gut (Solides Fundament)** | [`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) (SoA über `int[]`/`byte[]`/`char[]`, $O(1)$ `subtreeEnd`-Skipping) und Two-Tier [`NamePool`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java) sind sauber entworfen, werden aber von der XPath-Evaluation durch String-Lookups und `NodeItem`-Boxing unterlaufen. |
| **AOT-Bytecode-Compiler** | **Mangelhaft (Hybrid-Fassade)** | Gutes Dispatch-Bytecode-Routing (`tableswitch`/`lookupswitch`), aber XPath 3.1 wird zu >90 % im AST-Interpreter evaluiert; ~2.700 Zeilen Runtime-God-Classes ([`TransformRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java), [`TransformInstructionHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java)). |
| **Zustandsmanagement & Loom** | **Kritisch (Memory Leaks & Races)** | `ThreadLocal`-Leaks, Cross-Transform-Cache-Pollution, ungeschützter Stack-State bei `xsl:try`/`xsl:catch`. |
| **W3C-Spezifikationstreue** | **Durchwachsen (Workaround-lastig)** | Viele W3C-Tests bestehen, aber zentrale Randfälle wurden durch Heuristiken erkauft (z. B. `xs:integer`-Cast via `(long) Double.parseDouble`, verschluckte Exceptions in `xsl:message`, gebrochene Transitivität bei `MapItem.sameKey`, fehlerhafte Default-Prioritäten bei Union-/Predicate-Patterns). |

---

## 2. Kritische Befunde (Severity: High / Medium / Low)

### 2.1 Gruppe A: Architektur & Zustandsmanagement (State / Concurrency / Loom)

#### [HIGH-A1] `ThreadLocal`-Memory-Leak und Cross-Transformation Cache-Pollution in `AstInstructionEvaluator` und `TransformRuntime`
- **Belegstellen:**
    - [`AstInstructionEvaluator.java:37-38`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L37-L38) & [`FunctionDefinition.java:92-108, 168-170`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L92-L108)
    - [`TransformRuntime.java:115-120, 188-192`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L115-L120)
    - [`CollationContext.java:6-29`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationContext.java#L6-L29) & [`TransformMethodCompiler.java:90-93`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java#L90-L93)
- **Befund:**
    1. [`AstInstructionEvaluator.FUNCTION_CACHE`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L37-L38) ist als `static final ThreadLocal<Map<FunctionCacheKey, Sequence>>` deklariert. [`FunctionCacheKey`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L40) besteht lediglich aus `(String name, int arity, List<List<Item>> args)` – ohne Referenz auf das `Executable` oder die `FunctionDefinition`-Instanz. In [`FunctionDefinition.invoke`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L104) wird dieser Cache gelesen und befüllt, aber beim direkten Aufruf von [`CompiledStylesheet.transform`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java) **niemals am Ende der Transformation geleert** (nur [`TransformRuntime.initTransform`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L194) ruft `clearFunctionCache` beim Start auf). Auf Thread-Pools hält der letzte Lauf sämtliche memoisierten XDM-Sequenzen (inkl. `NodeItem` $\rightarrow$ kompletter `FlatNodeStore`) im Speicher fest. Schlimmer noch: Bei geschachtelten Transformationen (`fn:transform()`) auf demselben Thread kollidieren `xsl:function cache="yes"` mit gleichem Namen und Arität zwischen verschiedenen Stylesheets!
    2. [`TransformRuntime.UNMANAGED_CONTROLLER`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L115) (`ThreadLocal<Controller>`) wird in [`TransformRuntime.initTransform`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L189-L191) gesetzt, sobald `Controller.CURRENT` nicht via `ScopedValue` gebunden ist (z. B. bei direktem Aufruf von `compiledStylesheet.transform(...)`), und am Ende von `transform()` **nicht entfernt**. Damit leakt der gesamte [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) inkl. `documentCache`, `accumulatorCache` und `transientNodes`.
    3. [`CollationContext.DEFAULT_COLLATION`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationContext.java#L6) ist ein statisches `ThreadLocal<String>`. In [`TransformMethodCompiler.emitTransform`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java#L90-L93) emittiert der Compiler am Methodenbeginn `TransformRuntime.pushDefaultCollation(ctrl, defaultCollation)`, erzeugt aber **keinen zugehörigen `popDefaultCollation`-Aufruf** am Methodenende!

#### [HIGH-A2] Korruption des `Controller`-Stacks bei `xsl:try`/`xsl:catch` durch fehlendes `try/finally` im generierten Bytecode
- **Belegstellen:**
    - [`BytecodeCompiler.java:387-439`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L387-L439)
    - [`TryScopeManager.java:39-55, 92-141`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java#L39-L55)
- **Befund:**
  In den generierten `template_i`-Methoden ([`BytecodeCompiler.java:388-436`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L388-L436)) werden vor dem Template-Body folgende Stack-Operationen emittiert:
    - `TransformRuntime.enterTemplate(...)` (`templateFrameStack.push`)
    - `TransformRuntime.pushBackwardsCompatible(...)` (`backwardsCompatibleStack.push`)
    - `TransformRuntime.pushDefaultCollation(...)` (`defaultCollationStack.push` + `CollationContext.setDefaultCollation`)
    - `TransformRuntime.pushTemplatePackage(...)` (`packageStylesheetStack.push`)
    - `TransformRuntime.pushBaseUri(...)` (`baseUriStack.push`)
    - `TransformRuntime.enterTemporaryOutputState(...)` + `ctrl.pushCaptureSerializer(...)`
      Die zugehörigen `pop*`/`exit*`-Aufrufe am Ende von `template_i` ([`BytecodeCompiler.java:418-436`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L418-L436)) stehen **nicht in einem Bytecode-Exception-Handler (`try/finally`)**!
      Wirft nun ein inneres Template einen dynamischen Fehler, der von einem äußeren `<xsl:try>` abgefangen wird, springt die JVM direkt in den Handler von [`TryCatchInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L600-L645) und ruft [`TryScopeManager.rollbackTryScope`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java#L92-L141) auf.
      `TryScopeManager` sichert und restauriert jedoch **weder** `templateFrameStack`, `backwardsCompatibleStack`, `packageStylesheetStack`, `modeStack`, `tunnelStack`, `pendingParamsStack`, `regexGroupStack`, `currentGroupStack`, `mergeGroupStack` **noch** das `ThreadLocal` in [`CollationContext`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationContext.java#L19)!
- **Auswirkung:** Nach einem gefangenen Fehler in einem Template mit `version="1.0"`, anderem Package, Tunnel-Parametern, aktivem Modus oder `xsl:next-match`-Frame bleibt der `Controller` für den Rest der Transformation in einem korrupten Zustand (`current()` liefert den falschen Knoten, `xsl:next-match` operiert auf Leichen im `templateFrameStack`, XPath-1.0-Kompatibilitätsmodus bleibt aktiv).

#### [MEDIUM-A3] Statische `ThreadLocal`-Felder im Compiler und In-Place-Mutation von `Stylesheet` verhindern parallele Kompilierung
- **Belegstellen:**
    - [`StreamabilityChecker.java:21-26`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java#L21-L26)
    - [`BytecodeCompiler.java:65, 86, 141`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L65)
    - [`InstructionBuilder.java:17`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/InstructionBuilder.java#L17) & [`DagnyTransformerFactory.java:30-32, 52, 57`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L30-L32)
- **Befund:**
    - [`StreamabilityChecker`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java#L21-L26) nutzt 6 statische `ThreadLocal`-Felder (`STREAMING_FALLBACK`, `HAS_SOURCE_DOCUMENT`, `CURRENT_STYLESHEET`, `STREAMED_VAR_NAME`, `INSIDE_FOR_EACH_GROUP`, `FOR_EACH_GROUP_POPULATION`) zur Kommunikation zwischen Parser (`OutputInstructionBuilder`) und Checker statt eines Compiler-Kontext-Objekts.
    - [`BytecodeCompiler.compile`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L86) und [`buildExecutable`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L141) rufen [`TextNodeCompiler.stripWhitespace(stylesheet)`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TextNodeCompiler.java) auf und mutieren das übergebene `Stylesheet`-Modell in-place.
    - [`InstructionBuilder`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/InstructionBuilder.java#L17) besitzt einen mutierbaren Instanz-Stack `iterateParamStack`, wird aber in [`XsltLoader`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L50) als Singleton pro Factory wiederverwendet. Zudem mutiert [`DagnyTransformerFactory.registerPackage`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L52) das globale statische Singleton `PackageRegistry.getDefault()`.

---

### 2.2 Gruppe B: Code-Generierung, Speichermodell & Performance (Codegen / NodeStore / XDM)

#### [HIGH-B1] „Fake-Compiler“-Syndrom bei XPath 3.1 und redundanter XSLT-AST-Interpreter mit XML-Re-Parsing zur Laufzeit
- **Belegstellen:**
    - [`XPathBytecodeCompiler.java:58-126, 302-323`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java#L58-L126)
    - [`InstructionBytecodeCompiler.java:147, 490, 765`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L147) vs. [`BytecodeCompiler.java:951-959`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L951-L959)
    - [`AstInstructionEvaluator.java:554, 754, 1005-1039, 1277-1324`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L1277-L1324)
    - [`FunctionDefinition.java:131-158`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L131-L158)
- **Befund:**
    1. **Minimale XPath-Codegen:** Sobald ein XPath-Ausdruck ein Prädikat (`item[@id = $x]`), mehr als einen Pfadschritt (`a/b`), einen Funktionsaufruf (`count(...)`, `position()`) oder einen FLWOR-/If-Ausdruck enthält, generiert [`XPathBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java#L302-L323) lediglich einen `ldc`-ClassData-Load des `XPathNode`-ASTs und ruft `Controller.evalSequence` $\rightarrow$ [`XPathEvaluator.eval`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L168) auf.
    2. **Unnötiger `StringWriter` + `CaptureSerializer` bei jedem `xsl:function`-Aufruf:** In [`FunctionDefinition.invoke`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/FunctionDefinition.java#L131-L158) wird für **jeden einzelnen Aufruf** einer Stylesheet-Funktion ein `new java.io.StringWriter()`, ein `new CaptureSerializer(...)`, ein `new TemplateFrame(...)` sowie 6 Stack-Push/Pop-Operationen ausgeführt, selbst wenn die Funktion lediglich `<xsl:sequence select="$a + $b"/>` berechnet. Zudem werden Funktionsparameter über `HashMap<String, Sequence>` (`setVariable(param.name(), val)`, `setParam(param.name(), val)`) statt als typisierte Methodenargumente in lokale JVM-Variablen übergeben.
    3. **XML-Serialisierung und Re-Parsing im AST-Interpreter:** In [`AstInstructionEvaluator.parseFragmentToNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L1277-L1324) (aufgerufen für Literal Result Elements, `xsl:document` und `shallow-copy` im Interpreter-Pfad) wird der konstruierte Teilbaum in einen `String` serialisiert, mit künstlichen `xmlns`-Deklarationen per String-Konkatenation angereichert und anschließend über [`DocumentRuntime.loadXmlFragment`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/DocumentRuntime.java) durch den XML-Parser gejagt, um einen `FlatNodeStore` zu erzeugen – obwohl [`FlatNodeStoreBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java) und [`TreeBuilderSerializer`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/TreeBuilderSerializer.java) direkt im Speicher ohne Serialisierung bauen könnten.

#### [HIGH-B2] `NamePool`-Fingerprints werden bei XPath-Navigation ignoriert (String-Allokationen & String-Vergleiche pro Knoten)
- **Belegstellen:**
    - [`TransformExpressionHelper.java:175-178, 195-198, 220-226, 249-255`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L175-L198)
    - [`XPathStepEvaluator.java:179-209`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStepEvaluator.java#L179-L209)
    - [`NodeFilters.java:59-68`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/NodeFilters.java#L59-L68)
- **Befund:**
  Obwohl [`NamePool`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L151-L156) 32-Bit-Fingerprints `(uriCode << 20) | localNameCode` sowie `localNameCode` und `uriCode` bereitstellt und [`ModeDispatchCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java#L406) diese vorbildlich für `lookupswitch` nutzt, ignoriert die gesamte XPath-Achsennavigation (`XPathStepEvaluator` und `TransformExpressionHelper`) den `NamePool` komplett!
  Für jeden besuchten Knoten auf einer Achse (`child::foo`, `descendant::ns:bar`, `@id`) wird [`NodeStore.getLocalName(id)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L626-L634) und [`NodeStore.getUri(id)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L646-L652) aufgerufen und via `String.equals(...)` verglichen, statt zur Compile-/Startzeit den `fingerprint` (ein `int`) zu bestimmen und in einer einzigen CPU-Instruktion `store.getFingerprint(curr) == targetFingerprint` zu prüfen.

#### [MEDIUM-B3] Massives `NodeItem`-Boxing, `DynamicContext`-Churn und `SyntheticId`-Indirektion in engen Schleifen
- **Belegstellen:**
    - [`XPathStepEvaluator.java:63-79, 94-158`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStepEvaluator.java#L63-L79)
    - [`XPathOperatorEvaluator.java:501-520`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L501-L520)
    - [`FlowInstructionCompiler.java:104-142`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L104-L142) & [`TransientNodeRegistry.java:18-42`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransientNodeRegistry.java#L18-L42)
- **Befund:**
    1. **Prädikat-Schleifen:** In [`XPathStepEvaluator.evalStep`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStepEvaluator.java#L63-L71) wird für **jeden Kandidatenknoten** und **jedes Prädikat** ein neues 19-Felder-[`DynamicContext`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L49-L70)-Record auf dem Heap allokiert.
    2. **Set-Operatoren (`|`, `intersect`, `except`):** [`XPathOperatorEvaluator.toNodeList`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L501-L508) entpackt eine primitive [`NodeSequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java) (`int[] nodeIds`) über `ns.itemAt(i)` in `new NodeItem(...)`-Wrapper-Objekte in einer `ArrayList<XdmNode>`, führt in `INTERSECT`/`EXCEPT` ([`L173-L199`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L173-L199)) einen quadratischen $O(N \cdot M)$-Vergleich durch und kopiert die `NodeItem`s in [`toDocumentOrderedNodeSequence`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L403-L410) wieder zurück in ein `int[]`-Array! Da `NodeSequence` bereits dokumentgeordnet und dedupliziert ist, lassen sich `|`, `intersect` und `except` auf demselben `NodeStore` in $O(N + M)$ als primitiver Merge-Scan auf `int[]` ohne eine einzige Objektallokation berechnen.
    3. **Synthetische Knoten-IDs (`>= 1_000_000_000`) als Workaround für fehlende polymorphe Kontext-Items im Bytecode:** Da alle kompilierten Template- und Helper-Signaturen `(Controller, NodeStore, int contextNode, XmlSerializer)` fest verdrahten, muss jede Schleife über nicht-primäre Items (`xsl:for-each`, `xsl:apply-templates`) in [`FlowInstructionCompiler.java:108`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L108) und [`TransformInstructionHelper.java:118`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java#L118) für jedes Item `ctrl.registerSyntheticItem(item)` aufrufen. Dies erzeugt pro Iteration Autoboxing (`Integer.valueOf(id)`) und `HashMap.put`/`remove`-Churn in [`TransientNodeRegistry.items`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransientNodeRegistry.java#L19).

#### [MEDIUM-B4] Regex-basiertes Dependency-Sorting globaler Variablen und fehlerhaftes AST-Fallback-Re-Parsing
- **Belegstellen:**
    - [`BytecodeCompiler.java:983-1011, 1180-1231`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1180-L1231)
    - [`FlowInstructionCompiler.java:308-309`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L308-L309)
- **Befund:**
    - [`BytecodeCompiler.sortGlobalVariables`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1186-L1197) bestimmt Abhängigkeiten zwischen globalen Variablen mittels `Pattern.compile("\\$([a-zA-Z_][a-zA-Z0-9_.-]*)")` auf dem rohen `v.select()`-String! Variablenreferenzen im Instruktions-Body (`<xsl:variable name="a"><xsl:sequence select="$b"/></xsl:variable>`), QName-Präfixe (`$pkg:var`) oder EQNames (`$Q{uri}var`) werden komplett übersehen, während `"$foo"` innerhalb von String-Literalen fälschlich als Abhängigkeit erkannt wird.
    - [`BytecodeCompiler.resolveAst`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L983-L996) parst bei fehlendem AST den XPath-String mit `defaultElementNamespace = null` und den Root-Stylesheet-Namespaces (`stylesheet.namespaces()`) statt den am Instruktionsknoten gültigen In-Scope-Namespaces und `xpath-default-namespace`. Dasselbe passiert in [`FlowInstructionCompiler.java:308-309`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L308-L309) für `group-starting-with`/`group-ending-with`.

---

### 2.3 Gruppe C: W3C XSLT 3.0 & XPath 3.1 Konformität (Spec-Compliance)

#### [HIGH-C1] Katastrophaler `xs:integer`-Cast über `(long) Double.parseDouble(str)` und verschluckte Cast-Fehler in `NodeSequence`
- **Belegstelle:** [`NodeSequence.java:246-296`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L246-L296)
- **Befund:**
  In [`NodeSequence.castStringToTargetType`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L261-L263) wird beim Atomisieren und Typ-Coercing von Knoten auf `xs:integer` (und alle abgeleiteten Integer-Typen) folgender Code ausgeführt:
  ```java
  case "integer", ... -> IntegerValue.of((long) Double.parseDouble(str));
  ```
  Und im `catch (Exception e)`-Block ([`NodeSequence.java:289-295`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L289-L295)):
  ```java
  return UntypedAtomic.of(raw);
  ```
- **Auswirkung (4-facher W3C-Spec-Verstoß):**
    1. **Präzisionsverlust ab $2^{53}$:** Jede `xs:integer`-Zahl mit mehr als 53 Bit Signifikand (z. B. `9007199254740993`) verliert durch `Double.parseDouble` stillschweigend ihre unteren Bits (`9007199254740992`).
    2. **64-Bit-Clamping statt `BigIntegerValue`:** Werte außerhalb von `Long.MIN_VALUE..Long.MAX_VALUE` werden durch `(long) double` stillschweigend auf `Long.MAX_VALUE` geklemmt, statt [`NumericOperations.toIntegerItem(new BigInteger(str))`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java#L53-L58) zu nutzen.
    3. **Illegale Lexik akzeptiert:** `"3.14"` oder `"1e5"` in einem Knoten wird ohne `FORG0001` zu `3` bzw. `100000` konvertiert.
    4. **Verschluckte Fehler:** Schlägt der Cast fehl (z. B. `"abc"`), gibt die Methode `UntypedAtomic.of(raw)` zurück, statt `FORG0001` zu werfen.

#### [HIGH-C2] Verletzung der XPath 3.1 `op:same-key`-Äquivalenzrelation (Transitivitätsbruch & Hash-Kollisionen) in `MapItem`
- **Belegstelle:** [`MapItem.java:298-420`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L298-L420)
- **Befund:**
    1. In [`MapItem.ItemKey.sameKey`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L312-L318) werden zwei exakte Zahlen (`IntegerItem`/`DecimalValue`) exakt via `BigDecimal`/`BigInteger` verglichen, aber sobald **ein** Operand `DoubleValue` oder `FloatValue` ist, werden beide mittels `NumericOperations.toPrecisionDouble` auf `double` gerundet und mit `d1 == d2` verglichen!
       Damit gilt für $k_1 = \text{xs:decimal}(2^{53})$, $k_2 = \text{xs:double}(2^{53})$, $k_3 = \text{xs:integer}(2^{53} + 1)$:
       `sameKey(k1, k2) == true` und `sameKey(k2, k3) == true`, aber `sameKey(k1, k3) == false`!
       Laut W3C XPath 3.1 F&O §17.1.1 (`op:same-key`) müssen endliche `xs:double`/`xs:float`-Werte exakt (ohne Rundung, d. h. `new BigDecimal(doubleVal)`) in den Dezimalraum eingebettet und dort exakt verglichen werden.
    2. In [`MapItem.ItemKey.computeHash`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L415-L418) wird für alle endlichen numerischen Keys `Double.hashCode(NumericOperations.toPrecisionDouble(a))` berechnet. Damit kollidieren einerseits große `BigInteger`/`BigDecimal` mit identischer `double`-Näherung im HAMT (`CollisionNode`), und andererseits verletzt es den `equals`/`hashCode`-Kontrakt, sobald `sameKey` spezifikationskonform exakt vergleicht.

#### [HIGH-C3] Fehlerhafte Typ-Promotion `xs:float` vs. `xs:decimal`/`xs:integer` bei Vergleichen
- **Belegstelle:** [`TransformExpressionHelper.java:795-800`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L795-L800)
- **Befund:**
  ```java
  if (l instanceof DoubleValue || r instanceof DoubleValue || l instanceof FloatValue || r instanceof FloatValue) {
      return testDouble(op, ((AtomicItem) l).asDouble(), ((AtomicItem) r).asDouble());
  }
  ```
  Wenn ein `FloatValue(0.1f)` mit einem `DecimalValue(0.1)` verglichen wird (`xs:float('0.1') eq 0.1`), schreibt W3C XPath 3.1 Appendix B.2 (Type Promotion) vor, dass `xs:decimal` zu **`xs:float`** promoviert wird (`0.1f == 0.1f` $\rightarrow$ `true`). Stattdessen konvertiert [`TransformExpressionHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L797) beide zu `double`: `(double) 0.1f` ist `0.10000000149011612`, während `BigDecimal("0.1").doubleValue()` `0.1` ist. Der Vergleich liefert fälschlich **`false`**!

#### [HIGH-C4] Stillschweigendes Verschlucken sämtlicher `XsltException`s innerhalb von `<xsl:message>`
- **Belegstelle:** [`TransformExpressionHelper.java:160, 180, 200, 229, 258, 277, 290, 299, 308, 317, 486, 495, 504, 513`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L160)
- **Befund:**
  In 14 Methoden von [`TransformExpressionHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java) steht folgender Workaround:
  ```java
  } catch (XsltException e) {
      if (controller != null && controller.messageDepth() > 0) return Sequence.empty();
      throw e;
  }
  ```
- **Auswirkung:** Jeder dynamische oder Typ-Fehler (`FOAR0001` Division durch Null, `XPTY0004`, `XPDY0002`), der während der Auswertung eines `<xsl:message>`-Inhalts auftritt, wird komplett verschluckt und durch `()` ersetzt – selbst wenn er innerhalb von `<xsl:message><xsl:try>...</xsl:try></xsl:message>` gefangen werden sollte oder laut W3C XSLT 3.0 die Transformation abbrechen muss.

#### [MEDIUM-C5] Fehlerhafte Default-Prioritäten für Union-Patterns (`|`) und Predicate-Patterns (`.[...]`)
- **Belegstellen:**
    - [`PriorityCalculator.java:17-34`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L17-L34)
    - [`RuleBook.java:51-86`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleBook.java#L51-L86)
- **Befund:**
    1. **Union-Patterns (`BinaryOp.UNION`):** Laut W3C XSLT 3.0 §6.4 wird ein Template mit `match="P | Q"` ohne explizites `@priority`-Attribut so behandelt, als gäbe es separate Template-Regeln für `P` und `Q`, jeweils mit ihrer eigenen Default-Priorität. [`PriorityCalculator.java:30-31`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L30-L31) berechnet stattdessen `Math.max(calculateDefaultPriority(left), calculateDefaultPriority(right))` für das gesamte Pattern, sofern es nicht vorab im Loader gesplittet wurde (z. B. bei programmatischer `RuleBook`-Erzeugung oder geklammerten Union-Patterns `(a | *)`).
    2. **Context-Item mit Prädikat (`.[P]`):** In [`PriorityCalculator.java:21-23`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L21-L23) liefert `if (isContextItemExpr(expr)) yield 1.0;`. Laut W3C XSLT 3.0 §6.4 hat ein `PredicatePattern` `.[P]` jedoch die Default-Priorität **`0.25`** (und **nicht** `1.0`). Der Wert `1.0` ist ein harter Spec-Verstoß.

#### [MEDIUM-C6] Fehlende Kardinalitäts- und Typprüfung bei Array-Invocation `$arr($i)`, Range `to` und String-Concat `||`
- **Belegstellen:**
    - [`ArrayItem.java:128-139`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L128-L139)
    - [`XPathOperatorEvaluator.java:142-158`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L142-L158)
- **Befund:**
    - [`ArrayItem.invoke`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L136-L138) prüft weder `arg.size() > 1` (`XPTY0004`) noch ob das Argument ein `xs:integer` ist, sondern führt `(int) Math.round(Double.parseDouble(h.stringValue()))` aus. Ein Aufruf `$arr(1.4)` oder `$arr("1.4")` rundet auf Index `1` statt `XPTY0004` zu werfen!
    - [`XPathOperatorEvaluator.evalBinary`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L148-L158) (`case TO`) führt für Nicht-Integer ebenfalls `Math.round(Double.parseDouble(left.head().stringValue()))` aus und ignoriert `left.size() > 1` (`(1, 2) to 5` wirft kein `XPTY0004`).
    - [`XPathOperatorEvaluator.evalBinary`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L142-L147) (`case CONCAT`, `||`) nimmt blind `left.head().stringValue()` statt zu atomisieren und bei `size() > 1` `XPTY0004` zu werfen.

#### [LOW-C7] Unaufgelöste Namespace-Präfixe in `XPathStepEvaluator` matchen beliebige Namespaces
- **Belegstelle:** [`XPathStepEvaluator.java:189-192`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathStepEvaluator.java#L189-L192)
- **Befund:**
  Wenn in einem `NameTest` `nt.uri() == null` und `nt.prefix()` gesetzt ist, prüft der Fallback-Filter `(Objects.equals(nt.prefix(), s.getPrefix(id)) || (s.getUri(id) != null && !s.getUri(id).isEmpty()))`. Damit matcht ein nicht sauber aufgelöstes Präfix `foo:item` **jedes** Element `bar:item` in einem völlig fremden Namespace!

---

## 3. Java-25-Modernisierungsplan (Konkrete Vorher/Nachher-Skizzen)

### 3.1 Konsequente Nutzung von `ScopedValue` statt hybrider `ThreadLocal`-Leaks (`Controller`, `CollationContext`, `FUNCTION_CACHE`)
Obwohl [`Controller.CURRENT`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L47) bereits `ScopedValue<Controller>` nutzt, werden `CollationContext`, `UNMANAGED_CONTROLLER` und `FUNCTION_CACHE` weiterhin in statischen `ThreadLocal`-Feldern gehalten.

**Vorher ([`CollationContext.java:5-29`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationContext.java#L5-L29) & [`AstInstructionEvaluator.java:37-46`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L37-L46)):**
```java
// CollationContext.java
public final class CollationContext {
    private static final ThreadLocal<String> DEFAULT_COLLATION = new ThreadLocal<>();
    // ...
}

// AstInstructionEvaluator.java
private static final ThreadLocal<Map<FunctionCacheKey, Sequence>> FUNCTION_CACHE =
        ThreadLocal.withInitial(HashMap::new);
```

**Nachher (Vollständige Kapselung im `ScopedValue<Controller>` ohne jedes `ThreadLocal`):**
```java
// In Controller.java:
private final Map<FunctionCacheKey, Sequence> functionCache = new HashMap<>();

public Map<FunctionCacheKey, Sequence> functionCache() {
    return functionCache;
}

// In CompiledStylesheet / TransformMethodCompiler:
// Jeder Einstiegspunkt erzwingt ScopedValue-Bindung, falls noch nicht aktiv:
public static void runWithController(Controller ctrl, Runnable body) {
    if (Controller.CURRENT.isBound() && Controller.CURRENT.get() == ctrl) {
        body.run();
    } else {
        ScopedValue.where(Controller.CURRENT, ctrl).run(body);
    }
}
```
Damit entfallen `TransformRuntime.UNMANAGED_CONTROLLER`, `CollationContext.DEFAULT_COLLATION` und `AstInstructionEvaluator.FUNCTION_CACHE` vollständig; Virtual Threads (Project Loom) behalten keinerlei Thread-Locals auf Carrier-Threads zurück.

---

### 3.2 Exhaustive Pattern Matching & Record Patterns statt `instanceof`-Kaskaden in `NumericOperations` und `TransformExpressionHelper`
In [`NumericOperations.java:114-223`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java#L114-L223) und [`TransformExpressionHelper.java:700-825`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L700-L825) dominieren tiefe `if (a instanceof ...)`-Ketten. Durch Versiegelung von [`AtomicItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/AtomicItem.java) als `sealed interface` mit Record-Implementierungen kann der Compiler erschöpfendes Pattern Matching über Tupel nutzen.

**Vorher ([`TransformExpressionHelper.java:795-800`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L795-L800)):**
```java
if (lIsNum && rIsNum) {
    if (l instanceof DoubleValue || r instanceof DoubleValue || l instanceof FloatValue || r instanceof FloatValue) {
        return testDouble(op, ((AtomicItem) l).asDouble(), ((AtomicItem) r).asDouble()); // BUG bei Float vs Decimal!
    }
    return testInt(op, NumericOperations.compare((AtomicItem) l, (AtomicItem) r), 0);
}
```

**Nachher (Java 25 Record Deconstruction & korrekte W3C-Typ-Promotion):**
```java
public sealed interface NumericItem extends AtomicItem
        permits IntegerValue, BigIntegerValue, DecimalValue, FloatValue, DoubleValue {}

private static boolean compareNumericPair(NumericItem l, NumericItem r, CompareOp op) {
    return switch (l) {
        case DoubleValue(double d1) -> testDouble(op, d1, NumericOperations.toPrecisionDouble(r));
        case NumericItem _ when r instanceof DoubleValue(double d2) ->
            testDouble(op, NumericOperations.toPrecisionDouble(l), d2);
        case FloatValue(float f1) -> testFloat(op, f1, NumericOperations.toPrecisionFloat(r));
        case NumericItem _ when r instanceof FloatValue(float f2) ->
            testFloat(op, NumericOperations.toPrecisionFloat(l), f2);
        case IntegerValue(long x) when r instanceof IntegerValue(long y) ->
            testInt(op, Long.compare(x, y), 0);
        case IntegerItem i1 when r instanceof IntegerItem i2 ->
            testInt(op, i1.asBigInteger().compareTo(i2.asBigInteger()), 0);
        default -> testInt(op, l.asBigDecimal().compareTo(r.asBigDecimal()), 0);
    };
}
```

---

### 3.3 `java.lang.classfile` (JEP 484): Echte Bytecode-Generierung für `try/finally`-Frames und direkt kompilierte `xsl:function`-Aufrufe
Statt in `template_i` ([`BytecodeCompiler.java:387-439`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L387-L439)) die Frame-Push/Pop-Aufrufe linear ohne Exception-Schutz zu emittieren, sollte `CodeBuilder.trying(...)` der JDK 25 Class-File API genutzt werden.

**Vorher ([`BytecodeCompiler.java:388-436`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L388-L436)):**
```java
// Push-Operationen ohne Exception-Schutz:
cb.aload(1); // ctrl
// ...
cb.invokestatic(CD_TRANSFORM_RUNTIME, "enterTemplate", ...);
instCompiler.emitInstructions(bodyInstructions);
// Wird bei Exception (z.B. gefangen durch äußeres xsl:try) NIE erreicht!
cb.aload(1);
cb.invokestatic(CD_TRANSFORM_RUNTIME, "exitTemplate", ...);
```

**Nachher (Transaktionaler Frame-Guard im `Controller` + `CodeBuilder` Exception-Table):**
```java
// 1. Kompaktes Frame-Token im Controller statt 6 einzelner JNI/Methodenaufrufe:
// int stateCookie = ctrl.enterTemplateScope(matchIndex, currentRule, bc, collation, pkg, baseUri);
cb.aload(1);
// ... Parameter laden ...
cb. invokevirtual(CD_CONTROLLER, "enterTemplateScope", MTD_ENTER_TEMPLATE_SCOPE);
int cookieSlot = cb.allocateLocal(TypeKind.INT);
cb.istore(cookieSlot);

cb.trying(
    tryBlock -> {
        instCompiler.emitInstructions(bodyInstructions);
        tryBlock.aload(1);
        tryBlock.iload(cookieSlot);
        tryBlock.invokevirtual(CD_CONTROLLER, "exitTemplateScope", MTD_EXIT_TEMPLATE_SCOPE);
    },
    catchBuilder -> catchBuilder.catchingAll(catchBlock -> {
        int exSlot = catchBlock.allocateLocal(TypeKind.REFERENCE);
        catchBlock.astore(exSlot);
        catchBlock.aload(1);
        catchBlock.iload(cookieSlot);
        catchBlock.invokevirtual(CD_CONTROLLER, "exitTemplateScope", MTD_EXIT_TEMPLATE_SCOPE);
        catchBlock.aload(exSlot);
        catchBlock.athrow();
    })
);
```

---

### 3.4 Primitive `int[]`-Mengenoperationen und `NamePool`-Fingerprint-Matching statt `NodeItem`-Boxing
**Vorher ([`XPathStepEvaluator.java:186-188`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/runtime/xslt/eval/XPathStepEvaluator.java#L186-L188) & [`NodeFilters.java:64-68`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/NodeFilters.java#L64-L68)):**
```java
public static NodeFilter byUriAndLocalName(String uri, String localName) {
    return (store, nodeId) -> localName.equals(store.getLocalName(nodeId))
            && Objects.equals(uri, store.getUri(nodeId));
}
```

**Nachher ($O(1)$ Integer-Fingerprint-Vergleich über `NamePool`):**
```java
public static NodeFilter byElementFingerprint(NamePool pool, String uri, String localName) {
    final int targetFp = pool.getFingerprint(uri != null ? uri : "", localName);
    return (store, nodeId) -> store.getNodeKind(nodeId) == NodeKind.ELEMENT
            && store.getFingerprint(nodeId) == targetFp;
}
```

---

## 4. Priorisierte Refactoring-Roadmap

Um die architektonischen Schwachstellen systematisch zu beheben, **ohne die bestehende W3C-Testsuite-Pass-Rate zu gefährden**, muss das Refactoring in exakt dieser 5-Phasen-Reihenfolge durchgeführt werden (nach jedem Schritt Absicherung über den Gradle-Test-Runner):

### Phase 1: W3C-Typ- & Vergleichs-Hotfixes (Zero Architectural Risk, unmittelbarer Spec-Gewinn)
1. **[`NodeSequence.castStringToTargetType`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L246-L296) reparieren ([HIGH-C1]):**
    - `(long) Double.parseDouble(str)` durch exaktes Parsing via [`XdmCoercion.castAs(UntypedAtomic.of(raw), targetAtomicType)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java) bzw. `BigInteger` $\rightarrow$ [`NumericOperations.toIntegerItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java#L53) ersetzen.
    - Verschluckte Cast-Exceptions (`return UntypedAtomic.of(raw)`) durch sauberes Werfen von `FORG0001` ersetzen.
2. **`xs:float` vs. `xs:decimal`/`xs:integer` Promotion in [`TransformExpressionHelper.java:795-800`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L795-L800) korrigieren ([HIGH-C3]):**
    - `DoubleValue` und `FloatValue` getrennt behandeln (`toPrecisionFloat` wenn kein `DoubleValue` beteiligt ist).
3. **[`MapItem.ItemKey.sameKey`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L298-L420) & `computeHash` reparieren ([HIGH-C2]):**
    - Endliche `double`/`float`-Werte via `new BigDecimal(d)` (exakte IEEE-754-Dezimalrepräsentation) mit `DecimalValue`/`IntegerItem` vergleichen und `stripTrailingZeros().hashCode()` als kanonischen Hash für alle exakten/endlichen Zahlen verwenden.
4. **Kardinalitäts- und Integer-Checks in [`ArrayItem.invoke`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L128-L139) und [`XPathOperatorEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L142-L158) (`to`, `||`) nachziehen ([MEDIUM-C6])** sowie Default-Priorität `0.25` für `.[P]` in [`PriorityCalculator.java:22`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L22) korrigieren ([MEDIUM-C5]).

### Phase 2: Eliminierung aller `ThreadLocal`-Leaks & Transaktionales Stack-Unwinding (Loom-Readiness)
1. **Alle Transformations-Caches und Kollationen in [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) verlagern ([HIGH-A1]):**
    - `AstInstructionEvaluator.FUNCTION_CACHE` in eine Instanz-Map im `Controller` überführen und den Schlüssel um die `FunctionDefinition`-Identität (oder `CompiledStylesheet` + `fnIndex`) erweitern.
    - `CollationContext.DEFAULT_COLLATION` entfernen; `CollationContext.getDefaultCollation()` liest ausschließlich aus `Controller.current().defaultCollation()`.
    - `TransformRuntime.UNMANAGED_CONTROLLER` entfernen; `CompiledStylesheet.transform(...)` bindet `ScopedValue.where(Controller.CURRENT, ctrl)` automatisch, falls noch nicht gebunden.
2. **Transaktionales Stack-Unwinding für Templates und `xsl:try` ([HIGH-A2]):**
    - In [`TryScope`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScope.java) und [`TryScopeManager`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java#L92-L141) auch die Stack-Tiefen von `templateFrameStack`, `backwardsCompatibleStack`, `packageStylesheetStack`, `modeStack`, `tunnelStack`, `pendingParamsStack`, `regexGroupStack`, `currentGroupStack` und `mergeGroupStack` snapshotten und bei Rollback zurücksetzen.
    - In [`BytecodeCompiler.java:388-436`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L388-L436) den Template-Prolog/-Epilog in einen `CodeBuilder.trying(...)`-Block fassen.
    - Den pauschalen `if (controller.messageDepth() > 0) return Sequence.empty();`-Workaround in [`TransformExpressionHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L160) entfernen ([HIGH-C4]).
3. **Compiler Thread-Safe machen ([MEDIUM-A3]):**
    - Die 6 `ThreadLocal`s in [`StreamabilityChecker`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java#L21-L26) und den `iterateParamStack` in [`InstructionBuilder`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/InstructionBuilder.java#L17) in das pro Ladevorgang erzeugte [`ParseContext`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ParseContext.java)-Objekt verschieben.
    - [`TextNodeCompiler.stripWhitespace`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L86) einmalig am Ende des `PrecedenceResolver` ausführen statt das `Stylesheet` in `BytecodeCompiler.compile` in-place zu mutieren.

### Phase 3: Aktivierung der statischen Analyse-Pipeline (`XPathStaticAnalyzer`) & `NamePool`-Fingerprints
1. **[`XPathStaticAnalyzer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/XPathStaticAnalyzer.java) im Loader/Compiler fest verdrahten:**
    - Alle geparsten `XPathNode`-ASTs (in Instruktionen, Patterns, Funktionen und globalen Variablen) durch `StaticNameResolver` $\rightarrow$ `StaticTypeInferencer` $\rightarrow$ `ConstantFolder` schicken und **in den Instruktions-Records persistieren**.
    - Dadurch sind alle QNames vorab aufgelöst (kein `resolveAst`-Fallback mit falschen Namespaces mehr, [MEDIUM-B4]) und alle Variablen inkl. FLWOR-Bindings besitzen feste `slot`-Indizes.
    - [`BytecodeCompiler.sortGlobalVariables`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1180-L1231) von Regex-String-Matching auf einen echten AST-Walk über `VariableRefExpr` (inkl. `v.body()`) umstellen.
2. **`NamePool`-Fingerprints in `XPathStepEvaluator` & `TransformExpressionHelper` nutzen ([HIGH-B2]):**
    - `NameTest` und `WildcardTest` vergleichen `store.getFingerprint(nodeId)`, `store.getLocalNameCode(nodeId)` und `store.getUriCode(nodeId)` als `int` statt String-Objekte aus dem `NamePool` zu laden.
    - Set-Operatoren (`|`, `intersect`, `except`) in [`XPathOperatorEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathOperatorEvaluator.java#L159-L201) direkt auf `NodeSequence.nodeIds()` (`int[]`) ohne `NodeItem`-Allokation implementieren ([MEDIUM-B3]).

### Phase 4: Ausbau des `XPathBytecodeCompiler` & Direkter Sequenz-Rückgabepfad für `xsl:function`
1. **Universelle Anbindung von [`XPathBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathBytecodeCompiler.java) ([HIGH-B1]):**
    - Alle `compiler.emitXPathNode(...)`-Aufrufe in [`InstructionBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java) und [`FlowInstructionCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java) durch `XPathBytecodeCompiler.emitXPathEvaluation(...)` ersetzen.
    - `XPathBytecodeCompiler` schrittweise um mehrstufige `PathExpr` (Verkettung über `AxisNavigator`), `IfExpr`, `ForExpr`/`LetExpr` (über JVM-Local-Slots), Prädikate sowie direkte Aufrufe von [`BuiltInFunctions`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/BuiltInFunctions.java) und kompilierten `function_i`-Methoden erweitern.
2. **Direkte `Sequence`-Signatur für kompilierte `<xsl:function>`:**
    - Kompilierte Funktionen mit der Signatur `Sequence function_i(Controller ctrl, Sequence arg0, Sequence arg1, ...)` generieren. Besteht der Rumpf aus `<xsl:sequence select="..."/>` (dem häufigsten Fall in XSLT 3.0), gibt die Methode die `Sequence` direkt zurück – ohne `StringWriter`, ohne `CaptureSerializer` und ohne `HashMap`-Parameterbindung.

### Phase 5: Rückbau von `AstInstructionEvaluator` und Fragment-Re-Parsing
1. In [`AstInstructionEvaluator.parseFragmentToNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L1277-L1324) den `StringWriter`-zu-XML-Parser-Umweg sofort durch [`TreeBuilderSerializer`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/TreeBuilderSerializer.java) ersetzen.
2. Sobald alle Funktionsrümpfe und Variablenrümpfe über den `BytecodeCompiler` laufen, den 1.481 Zeilen großen [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java) vollständig entfernen (`xsl:evaluate` benötigt lediglich den XPath-Evaluator, keinen XSLT-Instruktions-Interpreter).
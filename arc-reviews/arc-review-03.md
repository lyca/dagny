# Architektur- & W3C-Konformitäts-Audit: Project Dagny (XSLT 3.0 / XPath 3.1 auf Java 25 LTS)

---

## 1. Architektur-Urteil (Executive Summary)

| Prüfbereich | Status / Reifegrad | Architektonisches Urteil |
| :--- | :--- | :--- |
| **Compiler-Architektur** | **Hybrid (XSLT-Bytecode + XPath-AST-Interpreter)** | **Kein vollständiger AOT-/Bytecode-Compiler.** XSLT-Strukturinstruktionen und Template-/Mode-Dispatcher werden via `java.lang.classfile` in JVM-Bytecode übersetzt. XPath-3.1-Ausdrücke werden zwar zur Compile-Zeit geparst und über `Lookup.defineHiddenClassWithClassData` als `XPathNode`-AST-Instanzen in den Constant Pool (`ConstantDescs.BSM_CLASS_DATA_AT`) eingebettet, zur Laufzeit aber zu **100 % von einem Tree-Walking-Interpreter** ([`XPathEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java)) ausgewertet. Zudem fallen komplexe XSLT-Instruktionen (`xsl:map`, nicht-triviale `xsl:with-param`-Bodies, `xsl:evaluate`) auf Lambda-Registrierungen und den AST-Interpreter ([`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java)) zurück. |
| **Zustandsmanagement & Loom-Readiness** | **Nicht produktionsreif (Memory Leaks & Race Conditions)** | Die Einführung von [`Controller.CURRENT`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L47) (`ScopedValue<Controller>`) und [`Executable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java) ist auf halbem Weg steckengeblieben. Jede Stylesheet-Kompilierung schreibt ihren gesamten AST und Laufzeit-Lambdas in **14 statische `ConcurrentHashMap`s** in [`TransformRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L77-L92), [`KeyRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L35), [`AccumulatorRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/accumulator/AccumulatorRuntime.java#L24) und [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L36-L39) – teilweise adressiert über kollisionsanfällige 32-Bit-`System.identityHashCode`-Schlüssel. Dies hebelt das Entladen von `HiddenClass`-Instanzen aus und führt im Serverbetrieb zu permanenten Memory-Leaks. Zudem existieren weiterhin globale `volatile`-Felder und 7 `ThreadLocal`-Instanzen. |
| **Speichermodell & Zero-Allocation** | **Gut im NodeStore, mangelhaft in XDM/Loops** | [`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) setzt ein solides Struct-of-Arrays-(SoA)-Layout auf Basis primitiver `int[]`-Arrays um. Dieser Vorteil wird jedoch in Schleifen und XPath-Auswertungen zunichtegemacht: Jede XPath-Evaluation klont den gesamten Variablen-Frame rekursiv in eine neue `HashMap<String, Sequence>` ([`Frame.allVariables()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L254-L262)), und Nicht-Knoten-Sequenzen in `xsl:for-each` / `xsl:iterate` werden über synthetische Knoten-IDs (`>= 1_000_000_000`) in eine geboxte `HashMap<Integer, Item>` ([`TransientNodeRegistry`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransientNodeRegistry.java#L19)) gezwungen. |
| **W3C-Spezifikationstreue** | **Hohe Breite, aber strukturelle Spec-Brüche** | Während viele Features (Maps inkl. `op:same-key` und `XQDY0137`, Arrays, `xsl:iterate`, Template-Prioritäten) vorhanden sind, wurden an kritischen Stellen Abkürzungen genommen: Value- und General-Comparisons teilen sich dieselbe fehlerhafte Logik, `XPathEvaluator` verschluckt Kardinalitätsfehler (`XPTY0004`), Typfehler (`FORG0001`) und Array-Bounds-Fehler (`FOAY0001`), und die Basis-Exception [`XsltException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L10) erbt zweckentfremdet von `IllegalArgumentException`. |

---

## 2. Kritische Befunde (Severity: High / Medium / Low)

```mermaid
flowchart TD
    subgraph CompileTime["Compile-Time (:compiler)"]
        BC["BytecodeCompiler / InstructionBytecodeCompiler"]
        SCP["StylesheetConstantPool (HiddenClass ClassData)"]
        BC -->|"ldc BSM_CLASS_DATA_AT"| SCP
    end

    subgraph GlobalLeaks["Statische globale Maps (Memory Leaks & Kollisionen)"]
        TR_MAPS["TransformRuntime: 11 statische ConcurrentHashMaps<br/>(keyed by className & System.identityHashCode)"]
        AST_MAPS["AstInstructionEvaluator: EVALUATE_INSTRUCTIONS / MAP_INSTRUCTIONS<br/>(keyed by System.identityHashCode)"]
    end

    subgraph Runtime["Runtime (:runtime & :compiler.eval)"]
        GEN["GeneratedStylesheet_N (HiddenClass Bytecode)"]
        TR["TransformRuntime (1.959 LOC God-Class)"]
        CRB["CompilerRuntimeBridge"]
        XPE["XPathEvaluator (1.959 LOC Tree-Walking Interpreter)"]
        AIE["AstInstructionEvaluator (1.863 LOC AST Interpreter)"]
    end

    BC -->|"registriert AST & Lambdas (nie entfernt!)"| TR_MAPS
    BC -->|"registriert AST (nie entfernt!)"| AST_MAPS
    GEN -->|"invokestatic"| TR
    TR <-->|"liest aus"| TR_MAPS
    TR -->|"delegiert via"| CRB
    CRB -->|"interpretiert XPathNode AST"| XPE
    CRB -->|"interpretiert xsl:map / xsl:with-param"| AIE
```

---

### A. Kategorie: Architektur & State Management

#### [HIGH-ARCH-1] „Fake-Compiler“ bei XPath 3.1 und hybride Interpreter-Fallbacks für XSLT-Instruktionen
- **Belegstellen:**
    - [`BytecodeCompiler.java#L1603-L1671`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1603-L1671) (`emitPatternNode`, `emitXPathNode`)
    - [`BytecodeCompiler.java#L1555-L1566`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1555-L1566) (`emitLoadConstant` via `ConstantDescs.BSM_CLASS_DATA_AT`)
    - [`InstructionBytecodeCompiler.java#L56-L62`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L56-L62), [`#L105-L111`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L105-L111), [`#L519-L536`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L519-L536), [`#L1015-L1023`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L1015-L1023)
    - [`CompilerRuntimeBridge.java#L43-L65`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java#L43-L65)
- **Analyse:**
    1. **Null Bytecode-Generierung für XPath 3.1:** Abgesehen von konstant gefalteten `LiteralExpr`-Knoten ([`BytecodeCompiler.java#L1568-L1593`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1568-L1593)) wird kein einziger XPath-3.1-Ausdruck in JVM-Bytecode übersetzt. In [`emitXPathNode`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1634-L1671) existiert ein `switch` über alle 29 `XPathNode`-Subtypen, bei dem **jeder einzelne Zweig exakt denselben Befehl ausführt**:
       ```java
       emitLoadConstant(cob, pool.registerXPath(node), cdXPathNode);
       ```
       Zur Laufzeit lädt der generierte Bytecode die `XPathNode`-AST-Referenz per `ldc` (ClassData) und ruft `TransformRuntime.selectNodes`, `TransformRuntime.test`, `TransformRuntime.valueOf` oder `Controller.bindVariable` auf, welche über [`CompilerRuntimeBridge`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java#L43-L65) direkt in den Tree-Walking-Interpreter [`XPathEvaluator.eval()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L316) verzweigen.
    2. **Interpreter-Fallbacks für XSLT-Instruktionen:** `xsl:map` und `xsl:map-entry` ([`InstructionBytecodeCompiler.java#L519-L536`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L519-L536)) sowie komplexe `xsl:with-param`-Sequenzkonstruktoren ([`InstructionBytecodeCompiler.java#L56-L62`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L56-L62)) generieren keinen Bytecode für ihren Rumpf, sondern registrieren zur Compile-Zeit ein Lambda (`(store, ctxNode) -> AstInstructionEvaluator.evaluateMapInstruction(...)`), das zur Laufzeit den XSLT-AST interpretiert.
    3. **Re-Parsing von AVTs zur Laufzeit:** Während AVTs auf Literal Result Elements (`LiteralResultElement`) zur Compile-Zeit vorab in `Avt`-Objekte geparst und im [`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L620) abgelegt werden, emittiert [`InstructionBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java) für `xsl:element` ([`#L670-L680`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L670-L680)), `xsl:attribute` ([`#L734-L744`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L734-L744)), `xsl:namespace` ([`#L823-L828`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L823-L828)), `xsl:processing-instruction` ([`#L859`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L859)), `xsl:number` ([`#L1324-L1339`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L1324-L1339)) und `xsl:result-document` ([`#L1401-L1419`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L1401-L1419)) rohe `String`-Literale und ruft `TransformRuntime.evaluateAvt(..., String)` auf, was ein teures Re-Parsing bzw. String-Caching ([`TransformInstructionHelper.AVT_CACHE`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java#L868)) zur Laufzeit erzwingt.
- **Auswirkung:** Die JVM (C2-JIT) sieht an sämtlichen XPath-Hotspots nur megamorphe AST-Dispatches in `XPathEvaluator.doEval()`, anstatt typisierte Schleifen und direkte Methodenaufrufe inlinen und vektorisieren zu können.

---

#### [HIGH-ARCH-2] Permanentes Memory-Leak & Aufhebung des Hidden-Class-Unloading durch 14 statische Registries sowie 32-Bit-Hash-Kollisionen
- **Belegstellen:**
    - [`BytecodeCompiler.java#L78-L116`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L78-L116)
    - [`TransformRuntime.java#L77-L92`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L77-L92), [`#L294-L310`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L294-L310)
    - [`AstInstructionEvaluator.java#L36-L40`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L36-L40), [`#L66-L86`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L66-L86)
    - [`KeyRuntime.java#L35`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L35), [`AccumulatorRuntime.java#L24`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/accumulator/AccumulatorRuntime.java#L24)
    - [`DagnyTemplates.java#L60-L96`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L60-L96)
- **Analyse:**
    1. Zwar erzeugt [`BytecodeCompiler.compile()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L108-L109) eine `HiddenClass` via `lookup.defineHiddenClassWithClassData(bytecode, pool.buildClassData(), true)` und [`DagnyTemplates`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L60-L96) erstellt ein [`Executable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java)-Record. Doch `Executable` ist weitgehend eine **Fassade**: Unmittelbar vor der Bytecode-Erzeugung registriert `BytecodeCompiler.compile()` ([`#L79-L104`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L79-L104)) das komplette `Stylesheet`-Modell, Funktionen, Keys, Accumulatoren, Attribute-Sets, Decimal-Formats und `DynamicElementContext`-Instanzen unter dem generierten Klassennamen (`"de.lyca.dagny.runtime.transform.GeneratedStylesheet_" + CLASS_COUNTER.incrementAndGet()`) in statischen `ConcurrentHashMap`s in `TransformRuntime`, `KeyRuntime`, `AccumulatorRuntime` und `AstInstructionEvaluator`.
    2. `TransformRuntime.unregisterStylesheet(className)` wird in [`BytecodeCompiler.java#L114`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L114) **ausschließlich im `catch`-Block bei einem Compile-Fehler** aufgerufen! Erfolgreich kompilierte Stylesheets verbleiben für die gesamte Lebensdauer der JVM im statischen Speicher.
    3. **32-Bit-Identity-Hash-Kollisionen:** Für `WITH_PARAM_PRODUCERS`, `MAP_PRODUCERS`, `DYNAMIC_EVALUATORS` und `MERGE_PREPARERS` ([`TransformRuntime.java#L86-L90`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L86-L90)) sowie `EVALUATE_INSTRUCTIONS` und `MAP_INSTRUCTIONS` ([`AstInstructionEvaluator.java#L36-L39`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L36-L39)) wird `System.identityHashCode(inst)` als globaler `Integer`-Key verwendet ([`InstructionBytecodeCompiler.java#L60`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L60), [`#L521`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L521), [`#L1017`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L1017)). Nach dem Geburtstagsparadoxon tritt bei 32-Bit-Identity-Hashes bereits nach wenigen tausend kompilierten Instruktionen mit hoher Wahrscheinlichkeit eine Hash-Kollision auf, wodurch ein Stylesheet zur Laufzeit stillschweigend den `xsl:with-param`- oder `xsl:map`-Body eines völlig fremden Stylesheets ausführt! Zudem werden diese Map-Einträge selbst in `unregisterStylesheet()` niemals entfernt ([`TransformRuntime.java#L294-L310`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L294-L310)).
- **Auswirkung:** Unbegrenztes Heap-Wachstum (`OutOfMemoryError` bei dynamischer Stylesheet-Kompilierung) sowie nicht-deterministische Datenkorruption durch `identityHashCode`-Kollisionen.

---

#### [HIGH-ARCH-3] Verbliebene `ThreadLocal`s, globale `volatile`-Felder und `UNMANAGED_CONTROLLER`-State-Smearing (Virtual-Thread-Gefahr)
- **Belegstellen:**
    - [`TransformRuntime.java#L96`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L96), [`#L158-L200`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L158-L200)
    - [`DagnyTransformer.java#L102-L132`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L102-L132)
    - [`XPathEvaluator.java#L37`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L37), [`#L207`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L207), [`#L352-L360`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L352-L360)
    - [`XPathFunctionEvaluator.java#L67-L74`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java#L67-L74)
    - [`CollationContext.java#L4`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationContext.java#L4)
    - [`AstInstructionEvaluator.java#L42`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L42)
    - [`StreamabilityChecker.java#L21-L24`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java#L21-L24), [`PackageLinker.java#L36`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java#L36)
- **Analyse:**
    1. **Globale `volatile`-Felder in `TransformRuntime`:** In [`TransformRuntime.java#L158-L159`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L158-L159) existieren `private static volatile CompiledStylesheet activeStylesheetFallback;` und `private static volatile NodeStore currentStylesheetStore;`, die in [`registerStylesheetInstance()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L207) und [`setCurrentStylesheetStore()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L261) global überschrieben werden. Parallele Transformationen überschreiben sich diese Referenzen gegenseitig (Data Race).
    2. **`UNMANAGED_CONTROLLER` (`ThreadLocal`) und State-Copying:** Weil diverse Tests und Hilfsmethoden in `TransformRuntime` außerhalb eines `ScopedValue.where(Controller.CURRENT, controller)`-Blocks aufgerufen werden, hält [`TransformRuntime.java#L96`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L96) ein `ThreadLocal<Controller> UNMANAGED_CONTROLLER = ThreadLocal.withInitial(Controller::new)`. Noch problematischer: [`DagnyTransformer.transform()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L102-L132) kopiert vor Beginn der Transformation über `TransformRuntime.inheritAmbientState(controller)` den Zustand aus dem `ThreadLocal`-Controller in den neuen `Controller` und schreibt ihn am Ende über `TransformRuntime.exportAmbientState(controller)` wieder zurück in das `ThreadLocal`, **ohne `UNMANAGED_CONTROLLER.remove()` aufzurufen**! Auf gepoolten Plattform-Threads oder wiederverwendeten Threads leaken dadurch `NodeStore`, `activeStylesheet`, `secondaryDocuments`, `principalResultUri` und `currentOutputUri` von einer Transformation in die nächste.
    3. **Reentrancy-Bug durch `INSIDE_FUNCTION_ITEM` (`ThreadLocal<Boolean>`):** [`XPathFunctionEvaluator.java#L67-L74`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java#L67-L74) setzt vor dem Aufruf einer Inline-Function (`function($x) { ... }`) das Flag `XPathEvaluator.INSIDE_FUNCTION_ITEM.set(true)`. Ruft der Rumpf dieser Inline-Function jedoch eine reguläre Stylesheet-Funktion (`<xsl:function>`) auf, bleibt `INSIDE_FUNCTION_ITEM.get()` während der Ausführung der `<xsl:function>` auf `true`! Dadurch blockiert [`XPathEvaluator.java#L207`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L207) und [`#L519`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L519) fälschlicherweise den Zugriff auf globale Variablen und Parameter innerhalb der aufgerufenen `<xsl:function>`.
    4. **Heißer `ThreadLocal`-Churn in `CollationContext`:** Bei **jedem einzelnen** Aufruf von [`XPathEvaluator.eval()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L352-L360) wird `CollationContext.getDefaultCollation()` gelesen, `CollationContext.setDefaultCollation(...)` in ein `ThreadLocal` geschrieben und im `finally`-Block wieder zurückgesetzt – obwohl die Default-Collation bereits im `DynamicContext` steht!

---

#### [MEDIUM-ARCH-4] Erschöpfung und Array-Cloning im globalen `NamePool.DEFAULT_INSTANCE`
- **Belegstellen:**
    - [`NamePool.java#L83-L93`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L83-L93), [`#L121`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L121), [`#L190-L214`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L190-L214), [`#L343-L382`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L343-L382)
    - [`FlatNodeStoreBuilder.java#L41`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStoreBuilder.java#L41), [`DagnyTemplates.java#L37`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTemplates.java#L37)
- **Analyse:**
    1. Obwohl `NamePool` als Two-Tier-Architektur (`new NamePool(basePool)` via [`createChildPool()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L168)) entworfen wurde, nutzen `DagnyTemplates`, `BytecodeCompiler` und `FlatNodeStoreBuilder` standardmäßig das globale Singleton `NamePool.DEFAULT_INSTANCE` direkt, statt pro `Executable` einen eingefrorenen Base-Pool und pro Transformation einen Child-Pool anzulegen.
    2. Da `NamePool` ein 32-Bit-Bitpacking (`[4-bit prefix : 12-bit URI : 16-bit localName]`) bzw. für erweiterte LocalNames maximal `MAX_URI_CODE = 4095` und `MAX_LOCAL_NAME_CODE = 1_048_575` unterstützt und Einträge niemals entfernt werden, wirft eine langlebige Server-Instanz bei dynamischen XML-Dokumenten nach 4.095 unterschiedlichen Namespace-URIs dauerhaft `IllegalStateException: NamePool capacity exceeded for URI` ([`NamePool.java#L344`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L344)).
    3. In [`putLocalName()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L195) und [`putQNameEntry()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L207) wird bei **jeder einzelnen** Neu-Registrierung eines Namens das gesamte Array geklont (`arr = ( index < arr.length ) ? arr.clone() : Arrays.copyOf(...)`), was beim Parsen großer Dokumente mit vielen eindeutigen Elementnamen quadratischen Allokationsaufwand erzeugt ($O(N^2)$ Array-Kopien).

---

### B. Kategorie: Codegen & Performance (Zero-Allocation & JVM-Limits)

#### [HIGH-PERF-1] `Frame.allVariables()` allokiert bei jeder einzelnen XPath-Evaluation eine komplette `HashMap` aller Variablen
- **Belegstellen:**
    - [`XPathEvaluator.java#L337-L343`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L337-L343)
    - [`Controller.java#L859-L862`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L859-L862)
    - [`Frame.java#L254-L262`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L254-L262)
    - [`XPathEvaluator.java#L217-L249`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L217-L249) (`DynamicContext.withVariable`)
- **Analyse:**
    1. Jedes Mal, wenn aus dem generierten Bytecode ein XPath-Ausdruck ausgewertet wird (z. B. in `TransformRuntime.valueOf`, `selectNodes`, `test`), wird ein `DynamicContext` mit `vars = null` übergeben. In [`XPathEvaluator.eval()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L337-L343) führt dies sofort zu:
       ```java
       if (ctx.vars() == null && ctx.controller() != null && !ctx.isDynamicEvaluation()) {
           Map<String, Sequence> currentVars = INSIDE_FUNCTION_ITEM.get()
                   ? ctx.controller().localVariablesOnly()
                   : ctx.controller().currentVariables();
       ```
       [`Frame.allVariables()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L254-L262) traversiert daraufhin rekursiv die gesamte `Frame`-Elternkette bis zum globalen Root-Frame, erzeugt auf jeder Ebene eine `new HashMap<>()` und kopiert sämtliche globalen und lokalen Variablen hinein – selbst wenn der XPath-Ausdruck bloß `@id` oder `. + 1` lautet und überhaupt keine Variable referenziert!
    2. Zusätzlich klont [`DynamicContext.withVariable()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L217-L249) bei jeder Bindung in `for`-, `let`- oder `some`/`every`-Ausdrücken sowohl `new HashMap<>(this.vars)` (und trägt denselben Wert unter bis zu **5 verschiedenen String-Schlüsseln** ein: `name`, `$name`, `localName`, `eqName`, `clarkName`!) als auch `this.slots.clone()`.
- **Auswirkung:** Extremer GC-Druck (Allocation Rate im GB/s-Bereich bei großen Dokumenten) und O(V)-Overhead pro XPath-Auswertung statt O(1)-Array-Slot-Zugriff.

---

#### [HIGH-PERF-2] Synthetisches Node-ID-Boxing (`TransientNodeRegistry`) und `List<NodeItem>`-Churn in engen Schleifen
- **Belegstellen:**
    - [`BytecodeCompiler.java#L525-L607`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L525-L607) (`emitForEach`)
    - [`TransformRuntime.java#L830-L895`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L830-L895) (`selectNodes`)
    - [`TransientNodeRegistry.java#L19-L63`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransientNodeRegistry.java#L19-L63)
    - [`XPathEvaluator.java#L438-L459`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L438-L459), [`#L845-L884`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L845-L884), [`#L1122-L1198`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1122-L1198)
- **Analyse:**
    1. Weil alle generierten Methoden und Schleifenkörper im Bytecode starr auf die Signatur `(Controller, NodeStore, int contextNode, XmlSerializer)` festgelegt sind, kann der generierte Code keine atomaren Werte (`xs:integer`, `xs:string`), Maps, Arrays oder Knoten aus sekundären Dokumenten (`doc()`) direkt als Kontext-Item halten.
    2. Als Workaround konvertiert [`TransformRuntime.selectNodes()`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L857-L893) jedes Nicht-Knoten-Item (und jeden Knoten eines anderen `NodeStore`) über `controller.registerSyntheticItem(item)` in eine synthetische `int`-ID `>= 1_000_000_000` und speichert das `Item` in [`TransientNodeRegistry`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransientNodeRegistry.java#L19) (`new HashMap<Integer, Item>()`).
    3. Bei `<xsl:for-each select="1 to 1000000">` materialisiert `selectNodes()` vor dem ersten Schleifendurchlauf ein `int[1_000_000]`-Array, allokiert 1.000.000 `IntegerValue`-Rekords, autoboxt 1.000.000 `java.lang.Integer`-Schlüssel und trägt sie in die `HashMap<Integer, Item>` ein – obwohl [`RangeSequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/RangeSequence.java) eigentlich lazy über `long start, end` iterieren könnte!
    4. Auch innerhalb von [`XPathEvaluator.evalStep()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L845-L884) wird die Zero-Allocation-Disziplin des `FlatNodeStore` durchbrochen: `AxisNavigator.select()` liefert zwar eine primitive `NodeSequence`, aber Zeile [`#L853-L859`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L853-L859) kopiert die `int`-IDs erst mit Boxing in eine `List<Integer> candidateList`, verpackt sie dann in `List<NodeItem> currentCandidates`, und [`sortAndDeduplicateNodeItems()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1135-L1159) entpackt sie per Stream (`nodes.stream().mapToInt(NodeItem::nodeId).distinct().toArray()`), sortiert das `int[]` und verpackt alle IDs sofort wieder in neue `NodeItem`-Instanzen, bevor [`toDocumentOrderedNodeSequence()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1194) sie *nochmals* per Stream in ein `int[]` entpackt!

---

#### [MEDIUM-PERF-3] Unvollständiger Schutz gegen das 64-KB-JVM-Methodenlimit in `InstructionChunker` und `BytecodeSizeEstimator`
- **Belegstellen:**
    - [`InstructionChunker.java#L10-L32`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java#L10-L32)
    - [`BytecodeSizeEstimator.java#L14-L120`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeSizeEstimator.java#L14-L120)
    - [`InstructionBytecodeCompiler.java#L209-L214`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L209-L214), [`#L609-L660`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L609-L660)
- **Analyse:**
    1. `InstructionChunker.partition()` teilt nur flache `List<XsltInstruction>` mit `instructions.size() > 1` auf. Besteht ein Template jedoch aus einem einzigen großen Wurzel-Element `<root>...</root>` (`instructions.size() == 1`) oder einem riesigen `<xsl:choose>` mit 500 `<xsl:when>`-Zweigen (`ChooseInstruction` ist eine einzelne Instruktion!), greift die Bedingung `instructions.size() > 1` in [`InstructionBytecodeCompiler.java#L211`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L211) nicht. Bei `ChooseInstruction` werden alle `WhenClause`-Zweige monolithisch in dieselbe Methode emittiert ([`BytecodeCompiler.java#L622-L645`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L622-L645)), was bei großen generierten Stylesheets (z. B. DocBook, Schematron) weiterhin das 64-KB-Methodenlimit der JVM sprengt.
    2. Zudem traversiert [`BytecodeSizeEstimator.estimate(List<XsltInstruction>)`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeSizeEstimator.java#L14-L120) bei jedem rekursiven Aufruf von `emitInstructions()` den gesamten darunterliegenden AST-Teilbaum erneut, was bei tief verschachtelten Literal-Result-Elementen zu einer quadratischen Compile-Zeit $O(D \cdot N)$ führt.

---

#### [MEDIUM-PERF-4] Generierter Bytecode ignoriert den lokalen `Controller`-Parameter (`aload_1`) und erzwingt tausende `ScopedValue.get()`-Lookups
- **Belegstellen:**
    - [`InstructionBytecodeCompiler.java#L220-L590`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L220-L590)
    - [`TransformRuntime.java#L161-L168`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L161-L168) (`ctrl()`)
- **Analyse:**
  Obwohl jede generierte Template- und Chunk-Methode den [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) bereits als ersten Parameter (`slot 1`, `aload_1`) in den lokalen Registern hält, übergeben fast alle von `InstructionBytecodeCompiler` emittierten `invokestatic`-Aufrufe an `TransformRuntime` (`valueOf`, `selectNodes`, `test`, `pushVariableScope`, `bindLocalVariable`, `evaluateAvt`, `formatNumber`, `performSort` etc.) den `Controller` **nicht** als Argument. Stattdessen ruft jede dieser Methoden in `TransformRuntime` intern `ctrl()` -> `Controller.current()` -> `ScopedValue.get()` (bzw. `UNMANAGED_CONTROLLER.get()`) auf.

---

#### [LOW-PERF-5] Naive Regex-Abhängigkeitsanalyse auf ungeparsten XPath-Strings für globale Variablen
- **Belegstelle:** [`BytecodeCompiler.java#L1734-L1786`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1734-L1786) (`sortGlobalVariables`)
- **Analyse:**
  Um globale Variablen topologisch zu sortieren, wendet `sortGlobalVariables` den regulären Ausdruck `\$([a-zA-Z_][a-zA-Z0-9_.-]*)` auf den rohen String `v.selectExpr()` an ([`#L1736`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1736)). Dies erkennt weder Variablen mit Namespace-Präfix (`$pkg:var`) oder EQNames (`$Q{uri}var`), noch ignoriert es `$foo` innerhalb von XPath-String-Literalen (`"'$foo'"`) oder XPath-Kommentaren (`(: $foo :)`), obwohl der vollständig aufgelöste `XPathNode`-AST bereits in `v.parsedSelect()` vorliegt!

---

### C. Kategorie: W3C XSLT 3.0 & XPath 3.1 Spec-Compliance

#### [HIGH-SPEC-1] Fundamentale Vermischung von Value Comparisons (`eq`, `lt`) und General Comparisons (`=`, `<`) sowie verschluckte `FORG0001`- und `XPTY0004`-Fehler
- **Belegstellen:**
    - [`XPathEvaluator.java#L1378-L1389`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1378-L1389) (`compare`)
    - [`XPathEvaluator.java#L1540-L1652`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1540-L1652) (`compareItems`)
    - [`XPathEvaluator.java#L1336-L1348`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1336-L1348) (`compareRangeFast`)
- **Analyse:**
    1. **Fehlerhafte `xs:untypedAtomic`-Koerzion bei Value Comparisons (XPath 3.1 §3.7.1 vs. §3.7.2):**
       In `compare()` ([`#L1388`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1388)) delegiert der Evaluator für Value Comparisons (`isValueComp == true`) an exakt dieselbe Methode `compareItems(l, r, numOp, strOp, ctx)` wie für General Comparisons (`isValueComp == false`), ohne das Flag `isValueComp` weiterzureichen!
        - Laut XPath 3.1 §3.7.1 Punkt 3 muss bei einer **Value Comparison** (`eq`, `ne`, `lt`, `le`, `gt`, `ge`) ein `xs:untypedAtomic`-Operand **immer in `xs:string`** umgewandelt werden. Ein Ausdruck wie `xs:untypedAtomic("42") eq 42` muss anschließend `XPTY0004` werfen (`xs:string` vs. `xs:integer`).
        - In [`XPathEvaluator.java#L1623-L1636`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1623-L1636) wird `UntypedAtomic` jedoch auch für Value Comparisons nach `double` konvertiert (`Double.parseDouble`), sodass `xs:untypedAtomic("42") eq 42` fälschlicherweise `true` liefert!
    2. **Stillschweigendes Verschlucken von `FORG0001` bei ungültigem Cast von `xs:untypedAtomic`:**
       Schlägt bei einem General Comparison (z. B. `xs:untypedAtomic("abc") = 42` oder `xs:untypedAtomic("kein-datum") = xs:date("2025-01-01")`) die Konvertierung in den Zieltyp des anderen Operanden fehl, schreibt XPath 3.1 §3.7.2 zwingend den dynamischen Fehler **`FORG0001`** vor. In [`XPathEvaluator.java#L1343-L1345`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1343-L1345), [`#L1581-L1583`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1581-L1583), [`#L1591-L1593`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1591-L1593), [`#L1626-L1628`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1626-L1628) und [`#L1633-L1635`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1633-L1635) wird die `NumberFormatException` bzw. `Exception` jedoch abgefangen und stillschweigend `return false;` zurückgegeben!
    3. **Fehlende `XPTY0004`-Prüfung für inkompatible Typen in Zeile [`#L1638-L1651`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1638-L1651):**
       Die Typprüfung in [`#L1638-L1647`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1638-L1647) prüft nur eine hartcodierte Teilmenge (`Numeric` gegen `String`/`AnyURI`/`Boolean` sowie `Boolean` gegen `String`/`AnyURI`). Ein Vergleich wie `xs:date("2025-01-01") = "2025-01-01"` oder `xs:date("2025-01-01") = 123` oder `xs:date("2025-01-01") = xs:dateTime("2025-01-01T00:00:00")` fällt ungeprüft durch bis Zeile [`#L1651`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1651) (`strOp.test(l.stringValue(), r.stringValue(), collation)`) und führt einen lexikalischen String-Vergleich durch, statt `XPTY0004` zu werfen!

---

#### [HIGH-SPEC-2] Fehlende Kardinalitätsprüfung (`XPTY0004`) bei Arithmetik und unären Operatoren sowie verschluckter `FOAY0001` bei Array-Lookups
- **Belegstellen:**
    - [`XPathEvaluator.java#L538-L544`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L538-L544) (`evalUnary`)
    - [`XPathEvaluator.java#L1669-L1676`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1669-L1676) (`arithmetic`)
    - [`XPathEvaluator.java#L1860-L1876`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1860-L1876) (`evaluateLookup`)
    - [`XPathEvaluator.java#L868-L874`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L868-L874), [`#L889-L895`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L889-L895) (`evalStep` / `testPredicates`)
- **Analyse:**
    1. **Arithmetik mit Sequenzen der Länge > 1:** In `arithmetic()` ([`#L1674-L1675`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1674-L1675)) und `evalUnary()` ([`#L543`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L543)) wird ohne Prüfung auf `atomLeft.size() > 1` oder `isBackwardsCompatible(ctx)` einfach `.head()` entnommen. Dadurch liefert `(1, 2) + 3` im XPath-3.1-Modus `4` statt des vorgeschriebenen Typfehlers **`XPTY0004`**.
    2. **Verschluckter `FOAY0001` beim Postfix-Array-Lookup (`$arr?0`, `$arr?99`):** Gemäß XPath 3.1 §3.11.3.2 muss ein Array-Lookup mit einem Index $< 1$ oder $> \text{array:size}(\$arr)$ den dynamischen Fehler **`FOAY0001`** werfen. In [`XPathEvaluator.java#L1864-L1875`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1864-L1875) steht jedoch:
       ```java
       if (k instanceof IntegerValue iv) {
           long idx = iv.asLong();
           if (idx >= 1 && idx <= arrayItem.arrayLength()) {
               Sequence val = arrayItem.get((int) idx); ...
       ```
       Indizes außerhalb des gültigen Bereichs (wie `[1, 2]?0` oder `[1, 2]?5`) sowie `BigIntegerValue`-Instanzen werden stillschweigend ignoriert und liefern `()` statt `FOAY0001`!
    3. **Fehlerhafte Rundung bei numerischen Positions-Prädikaten (`$nodes[1.4]`):** In [`XPathEvaluator.java#L870`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L870) und [`#L891`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L891) wird ein numerisches Prädikat mit `long pos = Math.round(ai.asDouble()); if (pos == i + 1)` ausgewertet. Laut XPath 3.1 §3.3.2 ist ein numerisches Prädikat `[E]` jedoch äquivalent zu `[E eq position()]`. Bei `$nodes[1.4]` rundet `Math.round(1.4)` auf `1` und wählt fälschlicherweise den ersten Knoten aus, obwohl `1.4 eq 1` `false` ist!

---

#### [MEDIUM-SPEC-3] Unsaubere Exception-Hierarchie (`XsltException extends IllegalArgumentException`) und unstrukturierte Fehlercodes
- **Belegstellen:**
    - [`XsltException.java#L10`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L10)
    - [`XPathException.java#L10`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java#L10)
    - [`XsltDynamicError.java#L6`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltDynamicError.java#L6), [`XsltStaticError.java#L6`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltStaticError.java#L6), [`XsltTypeError.java#L6`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltTypeError.java#L6)
- **Analyse:**
    1. [`XsltException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L10) erbt direkt von `java.lang.IllegalArgumentException` statt von `RuntimeException`! Dadurch fangen generische `catch (IllegalArgumentException e)`-Blöcke (oder umgekehrt `<xsl:try>`-Handler, die nach Exceptions filtern) versehentlich JDK-interne `IllegalArgumentException`s (etwa aus `DateTimeFormatter`, `BigDecimal` oder `URI.create`) als vermeintliche XSLT-Fehler ab oder maskieren W3C-Fehler.
    2. Es existieren **zwei konkurrierende Fehlerhierarchien** nebeneinander:
        - Die neue, strukturierte Hierarchie unter [`XPathException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java) (`StaticError`, `DynamicError`, `TypeError`, `SerializationError`) mit `StructuredQName errorCode` und `SourceLocation`.
        - Die alte String-basierte Hierarchie direkt unter [`XsltException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java) (`XsltStaticError`, `XsltDynamicError`, `XsltTypeError`, `XdmException`), die in über 90 % der Laufzeitstellen (u. a. in `XPathEvaluator`, `TransformRuntime`, `NumericOperations`) geworfen wird und weder `StructuredQName` noch `SourceLocation` erzwingt.

---

#### [MEDIUM-SPEC-4] Lücken bei Template-Prioritäten (`PriorityCalculator`) für XSLT-3.0-/XPath-3.1-Patterns
- **Belegstellen:**
    - [`PriorityCalculator.java#L24-L113`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L24-L113)
    - [`ModeDispatchCompiler.java#L75-L215`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java#L75-L215)
- **Analyse:**
  Während die Bucket-Aufteilung nach `NodeKind` und Name-Fingerprint in [`RuleBook`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleBook.java) und [`ModeDispatchCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java) sauber nach `(importPrecedence DESC, priority DESC, declarationIndex DESC)` sortiert, basiert [`PriorityCalculator.calculateSingleDefaultPriority()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L54-L112) ausschließlich auf oberflächlichen String-Heuristiken (`trimmed.startsWith(...)`, `contains("/")`) statt auf dem geparsten Pattern-AST (`XPathNode`):
    - **Fehlerhafte Priorität für `document-node(element(foo))`:** Zeile [`#L82-L84`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L82-L84) gibt für **jedes** `document-node(...)`-Pattern pauschal `-0.5` zurück. Gemäß XSLT 3.0 §6.4 muss `document-node(element(E))` jedoch die Default-Priorität der eingebetteten `ElementTest`-Regel (`0.0` bzw. `-0.25`) erhalten!
    - **Fehlende XSLT-3.0-ItemType-Prioritäten:** Für XSLT-3.0-Patterns wie `map(*)`, `array(*)`, `function(*)`, `~xs:integer` (Type-Patterns) oder geklammerte Patterns mit Prädikaten `(a | b)[1]` existieren in `PriorityCalculator` keine AST-Regeln, sodass sie pauschal auf `0.5` (Zeile [`#L111`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L111)) zurückfallen.

---

## 3. Java-25-Modernisierungsplan

### 3.1 Erschöpfendes Pattern Matching (`sealed interface` + `switch`) statt `instanceof`-Kaskaden

Obwohl [`XsltInstruction`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/XsltInstruction.java) bereits ein `sealed interface` ist, nutzen [`InstructionBytecodeCompiler.emitInstructions()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L219-L1930) (eine 1.700 Zeilen lange `if-else instanceof`-Kette!), [`BytecodeSizeEstimator.estimateInstruction()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeSizeEstimator.java#L29-L120) und [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L165-L292) weiterhin fehleranfällige `if-else instanceof`-Kaskaden. Ebenso sind [`Item`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Item.java) und [`Sequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Sequence.java) im XDM-Modell noch **nicht** als `sealed interface` deklariert.

#### Vorher ([`BytecodeSizeEstimator.java#L29-L65`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeSizeEstimator.java#L29-L65) & [`Item.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/Item.java)):
```java
// Item.java – offen, verhindert erschöpfendes Pattern Matching
public interface Item extends Sequence { ... }

// BytecodeSizeEstimator.java – manuelle instanceof-Kaskade ohne Compiler-Exhaustiveness
private static int estimateInstruction(XsltInstruction inst) {
    if (inst instanceof TextInstruction) {
        return 15;
    } else if (inst instanceof ValueOfInstruction) {
        return 45;
    } else if (inst instanceof LiteralResultElement lre) {
        int attrCost = lre.attributes().size() * 25;
        int nsCost = lre.namespaces().size() * 20;
        return 40 + attrCost + nsCost + estimate(lre.content());
    } else if (inst instanceof IfInstruction ifInst) {
        return 35 + estimate(ifInst.content());
    }
    // ... 35 weitere else-if Zweige ...
    return 50;
}
```

#### Nachher (Java 25 Idiomatisch mit `sealed interface` & Record Deconstruction Patterns):
```java
// Item.java – versiegelte XDM-Hierarchie für C2-Typprofilierung & Exhaustiveness
public sealed interface Item extends Sequence
        permits AtomicItem, XdmNode, FunctionItem, ObjectValue { ... }

// BytecodeSizeEstimator.java – erschöpfendes Record-Pattern-Switch ohne Default-Zweig
private static int estimateInstruction(XsltInstruction inst) {
    return switch (inst) {
        case TextInstruction _ -> 15;
        case ValueOfInstruction _ -> 45;
        case LiteralResultElement(_, _, var attrs, var ns, var content, _, _, _, _) ->
                40 + attrs.size() * 25 + ns.size() * 20 + estimate(content);
        case IfInstruction(_, var content) ->
                35 + estimate(content);
        case ChooseInstruction(var whens, var otherwise) ->
                30 + whens.stream().mapToInt(w -> 30 + estimate(w.content())).sum()
                   + estimate(otherwise);
        // Compiler erzwingt Vollständigkeit über alle 44 XsltInstruction-Permits
    };
}
```

---

### 3.2 Ersatz der 14 statischen Maps durch `ClassData` (`MethodHandles.Lookup.defineHiddenClassWithClassData`) & `Executable`

Anstatt AST-Knoten und Lambdas in globalen `ConcurrentHashMap`s unter `className` oder `System.identityHashCode` abzulegen, müssen sämtliche pro Instruktion benötigten Metadaten in [`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) eingetragen und per `ConstantDescs.BSM_CLASS_DATA_AT` direkt als typisierte Konstanten (`ldc`) auf den Operanden-Stack geladen werden.

#### Vorher ([`InstructionBytecodeCompiler.java#L519-L527`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L519-L527)):
```java
} else if (inst instanceof MapInstruction mapInst) {
    // RED FLAG: 32-Bit identityHashCode als globaler Map-Key + permanentes Memory-Leak!
    int mapId = System.identityHashCode(mapInst);
    TransformRuntime.registerMapProducer(mapId,
        (store, ctxNode) -> AstInstructionEvaluator.evaluateMapInstruction(mapInst, store, ctxNode));
    AstInstructionEvaluator.registerMapInstruction(mapId, mapInst);
    cob.aload(2);
    cob.iload(3);
    cob.loadConstant(mapId);
    cob.aload(4);
    cob.invokestatic(cdTransformRuntime, "evaluateMap",
        MethodTypeDesc.of(CD_void, cdNodeStore, CD_int, CD_int, cdXmlSerializer));
}
```

#### Nachher (Java 25 Class-File API + Zero-Leak Direct Bytecode Emission):
```java
case MapInstruction(var content) -> {
    // Direktes Kompilieren des xsl:map-Rumpfes in Bytecode mit eigenem MapBuilder-Serializer!
    int mapSerializerSlot = nextLocalSlot++;
    cob.aload(1); // Controller
    cob.invokestatic(cdTransformRuntime, "beginMapConstruction",
        MethodTypeDesc.of(cdXmlSerializer, cdController));
    cob.astore(mapSerializerSlot);

    // Rekursive Bytecode-Generierung für den Rumpf (xsl:map-entry, xsl:for-each, xsl:if ...)
    emitInstructions(cob, content, mapSerializerSlot);

    cob.aload(1); // Controller
    cob.aload(mapSerializerSlot);
    cob.aload(4); // Eltern-XmlSerializer
    cob.invokestatic(cdTransformRuntime, "finishMapConstruction",
        MethodTypeDesc.of(CD_void, cdController, cdXmlSerializer, cdXmlSerializer));
}
```

---

### 3.3 Echte XPath-Bytecode-Senke & Entfernung des redundanten 29-Branch-Switches

#### Vorher ([`BytecodeCompiler.java#L1634-L1671`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L1634-L1671)):
```java
private void emitXPathNode(CodeBuilder cob, XPathNode node) {
    switch (node) {
        case LiteralExpr lit -> emitLoadConstant(cob, pool.registerXPath(lit), cdXPathNode);
        case VariableRefExpr v -> emitLoadConstant(cob, pool.registerXPath(v), cdXPathNode);
        // ... 27 weitere identische Zweige ...
        case LookupExpr lk -> emitLoadConstant(cob, pool.registerXPath(lk), cdXPathNode);
    }
}
```

#### Nachher (Direkte Bytecode-Emission für Hot-Path-Ausdrücke + ClassData-Fallback):
```java
private void emitXPathEvaluation(CodeBuilder cob, XPathNode node) {
    switch (node) {
        case LiteralExpr(var val, var type, _, _) -> {
            switch (type) {
                case INTEGER -> {
                    cob.loadConstant(((Number) val).longValue());
                    cob.invokestatic(cdIntegerValue, "of", MethodTypeDesc.of(cdIntegerValue, CD_long));
                }
                case STRING -> {
                    cob.loadConstant((String) val);
                    cob.invokestatic(cdStringValue, "of", MethodTypeDesc.of(cdStringValue, CD_String));
                }
                default -> emitInterpretedFallback(cob, node);
            }
        }
        case VariableRefExpr(_, int slot, _, _) when slot >= 0 -> {
            cob.aload(1); // Controller
            cob.loadConstant(slot);
            cob.invokevirtual(cdController, "getLocalVariable", MethodTypeDesc.of(cdSequence, CD_int));
        }
        case ContextItemExpr _ -> {
            cob.aload(1); // Controller
            cob.aload(2); // NodeStore
            cob.iload(3); // contextNode
            cob.invokestatic(cdTransformRuntime, "contextItem",
                MethodTypeDesc.of(cdSequence, cdController, cdNodeStore, CD_int));
        }
        default -> emitInterpretedFallback(cob, node);
    }
}
```

---

### 3.4 Einsatz von Stream Gatherers (JEP 485) & FFM (`java.lang.foreign`)

1. **Stream Gatherers (`java.util.stream.Gatherers`, JEP 485 final in Java 24/25):**
   In [`ForEachGroupHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/ForEachGroupHelper.java) (`group-adjacent`, `group-starting-with`, `group-ending-with`) sowie bei `fn:distinct-values` und `xsl:merge` werden aktuell zustandsbehaftete Imperativ-Schleifen mit temporären `ArrayList`-Kopien verwendet. Für Streaming-Pipelines (`StreamContext`) lassen sich zustandsbehaftete Fenster- und Nachbarschaftsgruppierungen (`group-adjacent`) idiomatisch als eigener `Gatherer<Item, GroupAccumulator, Group>` formulieren.
2. **Foreign Function & Memory API (`java.lang.foreign`, JEP 454):**
   [`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) hält aktuell 9 separate `int[]`-Arrays plus `char[] textBuffer` auf dem JVM-Heap. Für sehr große Quelldokumente (> 100 MB) oder vorberechnete, gecachte Stylesheet-/Katalog-Dokumente erlaubt ein `MemorySegment` (allokiert über `Arena.ofShared()` oder per `FileChannel.map` direkt aus einer vorkompilierten Binärdatei) ein echtes Zero-Copy-Speicherlayout außerhalb des GC-verwalteten Heaps:
    - Ein Knoten belegt exakt 32 Byte (`8 x int` mit `ValueLayout.JAVA_INT`) in einem kontiguierlichen `MemorySegment`.
    - Alle 8 Knoten-Felder (`parent`, `prevSibling`, `firstAttribute`, `nameCode`, `textOffset`, `subtreeEnd`, `nsDecl`, `nodeKind`) liegen dadurch garantiert in **derselben 64-Byte-CPU-Cache-Line**, während bei 9 separaten Java-`int[]`-Arrays jeder Knoten-Zugriff potenziell 9 verschiedene Cache-Lines adressiert!

---

## 4. Priorisierte Refactoring-Roadmap

Um die bestehenden W3C-Tests (über 14.000 Testfälle in `:test-harness`) zu keinem Zeitpunkt zu gefährden, müssen die Umbauten in **5 strikt voneinander entkoppelten Phasen** erfolgen, wobei nach jedem Schritt `./gradlew :test-harness:w3cTest` als Regressions-Gate läuft:

### Phase 1: Beseitigung der Memory-Leaks, Hash-Kollisionen und `ThreadLocal`-Races (Stabilität & Loom-Sicherheit)
1. **Abschaffung aller `System.identityHashCode`-Maps:**
    - Verschiebe `WITH_PARAM_PRODUCERS`, `MAP_PRODUCERS`, `DYNAMIC_EVALUATORS`, `MERGE_PREPARERS`, `EVALUATE_INSTRUCTIONS` und `MAP_INSTRUCTIONS` aus den statischen Maps in [`TransformRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L86-L90) und [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L36-L39) direkt in [`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) (Laden per `BSM_CLASS_DATA_AT`) bzw. in [`Executable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java).
2. **Vollständige Verdrahtung von [`Executable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java) statt statischer `className`-Maps:**
    - Entferne die 11 statischen `ConcurrentHashMap<String, ...>`-Felder in `TransformRuntime`, `KeyRuntime` und `AccumulatorRuntime`. Der [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) bezieht sämtliche Metadaten (Keys, Accumulatoren, Attribute-Sets, Whitespace-Regeln, Decimal-Formats) ausschließlich über `controller.getExecutable()`. Damit können `HiddenClass`-Instanzen sauber vom Garbage Collector entladen werden.
3. **Eliminierung von `UNMANAGED_CONTROLLER`, globalen `volatile`-Feldern und `INSIDE_FUNCTION_ITEM`:**
    - Entferne `activeStylesheetFallback` und `currentStylesheetStore` ([`TransformRuntime.java#L158-L159`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L158-L159)) sowie `inheritAmbientState`/`exportAmbientState` ([`DagnyTransformer.java#L102-L132`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L102-L132)).
    - Ersetze `XPathEvaluator.INSIDE_FUNCTION_ITEM` (`ThreadLocal<Boolean>`) und `CollationContext.DEFAULT_COLLATION` (`ThreadLocal<String>`) durch explizite Felder auf [`DynamicContext`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L150-L175) (wobei ein Aufruf einer `<xsl:function>` den `DynamicContext` mit `insideFunctionItem = false` neu aufsetzt).
4. **Two-Tier `NamePool` aktivieren & Array-Cloning im `NamePool` beheben:**
    - Ersetze `arr.clone()` in [`NamePool.java#L195,L207`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L195) durch direktes Setzen des Array-Index unter `synchronized` (mit `VarHandle.releaseFence()` für lock-freie Reads) und erzeuge pro `Executable` einen Child-`NamePool` (`NamePool.DEFAULT_INSTANCE.createChildPool()`).

### Phase 2: Vereinheitlichung der Fehlerhierarchie & W3C-Spec-Fixes (Konformität)
1. **Saubere Exception-Hierarchie:**
    - Ändere [`XsltException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L10) von `extends IllegalArgumentException` auf `extends RuntimeException`.
    - Konsolidiere `XsltStaticError`, `XsltDynamicError`, `XsltTypeError` mit `StaticError`, `DynamicError`, `TypeError` unter der `sealed class XPathException` mit verpflichtendem `StructuredQName`.
2. **Trennung von Value Comparison und General Comparison in [`XPathEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1378-L1652):**
    - Übergebe `isValueComp` an `compareItems()`.
    - Wandle `UntypedAtomic` bei `isValueComp == true` immer in `StringValue` um.
    - Wirf bei fehlgeschlagener Typ-Konvertierung von `UntypedAtomic` in General Comparisons konsequent `FORG0001` statt `return false`.
    - Wirf bei nicht vergleichbaren Atomtypen (z. B. `xs:date` vs. `xs:string` oder `xs:integer`) konsequent `XPTY0004` statt auf `strOp.test(l.stringValue(), r.stringValue())` durchzufallen.
3. **Kardinalitäts-, Array-Bounds- und Prädikat-Fixes:**
    - Prüfe in [`arithmetic()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1671-L1675) und [`evalUnary()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L541-L543) bei `!isBackwardsCompatible(ctx)` auf `atomLeft.size() > 1 || atomRight.size() > 1` und wirf `XPTY0004`.
    - Entferne die stille Bounds-Unterdrückung in [`evaluateLookup()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1864-L1875), damit `ArrayItem.get()` für Indizes $< 1$ oder $> \text{size}$ sowie für `BigIntegerValue` regulär `FOAY0001` wirft.
    - Korrigiere numerische Positionsprädikate in [`evalStep()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L870) und [`testPredicates()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L891) von `Math.round(ai.asDouble()) == pos` auf exakte numerische Gleichheit (`ai.asDouble() == (double) pos` bzw. `NumericOperations.compare`).
4. **AST-basierter `PriorityCalculator`:**
    - Stelle [`PriorityCalculator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java) von String-Heuristiken auf ein Pattern-Matching-Switch über den geparsten `XPathNode`-Pattern-AST um.

### Phase 3: Zero-Allocation in Variablen-Frames, Pfadauswertung und Schleifen (Performance)
1. **Entfernung von `Frame.allVariables()` aus dem Hot-Path:**
    - Entferne den Aufruf `controller.currentVariables()` in [`XPathEvaluator.eval()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L337-L343). `DynamicContext` liest lokale Variablen direkt über den zur Compile-Zeit durch [`StaticNameResolver`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analyzer/StaticNameResolver.java#L105-L112) zugewiesenen `int slotIndex` aus `Frame.getLocal(int slot)` ($O(1)$ Array-Zugriff ohne jede Map-Allokation).
2. **Item-basierte Iteration statt `TransientNodeRegistry`-Boxing:**
    - Überlade die Schleifen-Emission in [`BytecodeCompiler.emitForEach()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L525-L607): Wenn der statische Typ des `select`-Ausdrucks (`StaticTypeInferencer`) keine reinen Knoten desselben Dokuments garantiert (z. B. `RangeSequence` bei `1 to N` oder atomare Sequenzen), iteriere über einen `SequenceIterator` und binde das aktuelle `Item` direkt im `Controller` (`controller.setContextItem(item)`), ohne 1.000.000 synthetische IDs in `TransientNodeRegistry` zu schreiben.
3. **Primitive `int[]`-Pipelines in `XPathEvaluator.evalStep()`:**
    - Halte Knotenmengen desselben `NodeStore` während der gesamten Pfad-Evaluation in einer primitiven `NodeSequence` (`int[] nodeIds`), statt sie zwischen jedem Pfadschritt in `List<Integer>` und `List<NodeItem>` zu boxen.

### Phase 4: Rekursives Method-Chunking & AVT-Vorübersetzung
1. **Vollständige Vorübersetzung aller AVTs:**
    - Registriere auch die AVTs von `xsl:attribute`, `xsl:element`, `xsl:namespace`, `xsl:processing-instruction`, `xsl:number`, `xsl:message`, `xsl:analyze-string` und `xsl:result-document` zur Compile-Zeit als `Avt`-Objekte im [`StylesheetConstantPool`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java) und entferne `TransformInstructionHelper.AVT_CACHE`.
2. **Tiefe AST-Partitionierung gegen das 64-KB-Limit:**
    - Erweitere [`InstructionChunker`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java) so, dass auch einzelne große `ChooseInstruction`-Knoten (Aufteilung der `WhenClause`-Liste in Sub-Methoden) und tief verschachtelte `LiteralResultElement`-Bäume mit vorberechneten AST-Knotengrößen (Bottom-Up-Annotation in $O(N)$ statt $O(D \cdot N)$) aufgeteilt werden.

### Phase 5: Echte XPath-3.1-Bytecode-Generierung & direkte `xsl:map`-Kompilierung
1. **Kompilierung von `xsl:map`, `xsl:map-entry` und `xsl:with-param` in Bytecode:**
    - Kompiliere die Sequenzkonstruktoren von `xsl:map`, `xsl:map-entry` und nicht-trivialen `xsl:with-param`-Elementen in eigene private Hilfsmethoden der generierten Stylesheet-Klasse, sodass [`AstInstructionEvaluator`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java) im kompilierenden Pfad vollständig entfällt.
2. **Schrittweise Bytecode-Senke (`XPathBytecodeCompiler`) für häufige XPath-Konstrukte:**
    - Übersetze Literale (`LiteralExpr`), lokale/globale Variablenzugriffe (`VariableRefExpr`), Kontext-Zugriffe (`.`, `position()`, `last()`), einfache Achsenschritte (`child::x`, `@attr`), numerische Arithmetik (`+`, `-`, `*`, `div`) und boolesche Vergleiche (`=`, `eq`, `<`, `>`) direkt mit der Java 25 Class-File API (`java.lang.classfile`) in JVM-Bytecode, während komplexe Ausdrücke (wie dynamische HOF-Aufrufe) weiterhin als `XPathNode` über `BSM_CLASS_DATA_AT` ausgewertet werden.
# Dagný – Technisches Architektur- & Konformitäts-Review

> Stand: Commit `c18959e` (199 Commits) · ~65 kLOC Java (50,5 kLOC `main`) · Java 25 Toolchain
> W3C-Baseline (letzter Volllauf in `TEST-de.lyca.dagny.harness.w3c.W3cConformanceTest.xml`): **9.385 / 10.924 = 85,9 %**

---

## 1. Executive Summary

Dagný ist ein **funktional erstaunlich weit entwickelter Basic-XSLT-3.0-Prozessor (nicht schema-aware)** mit XPath 3.1, Higher-Order-Funktionen, Maps/Arrays, `xsl:evaluate`, `xsl:merge`, `xsl:iterate`, Akkumulatoren und statischer Streamability-Analyse. Rund 86 % des gefilterten W3C-Testkatalogs laufen durch. Die Low-Level-Bausteine sind gut: Der SoA-[`FlatNodeStore`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) mit `subtreeEnd`, der allokationsfreie [`AxisNavigator`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/AxisNavigator.java) (`IntConsumer`) und das Modell „`Item` ist eine `Sequence`“ zeigen solide Engine-Kompetenz.

Die **Architektur ist aber deutlich weniger reif als der Funktionsumfang**. Hinter der „Bytecode-Compiler“-Fassade steckt im Kern ein **Tree-Walking-Interpreter**: Der generierte Bytecode übergibt XPath-Ausdrücke und Patterns als **String-Konstanten** an statische Helper, die zur Laufzeit parsen, in einem **JVM-globalen Cache nur nach dem Ausdrucksstring** ablegen und in [`XPathEvaluator`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java) mit `Map<String, Sequence>`-Variablen interpretieren. Der Laufzeitzustand liegt in **85 `ThreadLocal`s und mehreren globalen `static`-Maps**, die bei jedem `initTransform()` teils **JVM-weit geleert** werden. Das verletzt den JAXP-Vertrag (thread-sichere `Templates`), verursacht Speicherlecks und ist der größte Hemmschuh für Performance und alle Loom-/Concurrency-Pläne. Dazu kommen fünf God-Classes (> 3,5 kLOC) und mehrere XPath-3.1-Semantikfehler in Arithmetik und Maps.

---

## 2. Architektur- und Komponentenanalyse

### 2.1 Modulgrenzen

| Modul | Rolle | Bewertung |
|---|---|---|
| `:runtime` | Node-Store, XDM, Typen, `fn:*`, Serializer, JSON, Regex | ✅ Saubere Abhängigkeitsrichtung (nur Woodstox), gute Kohäsion |
| `:compiler` | ANTLR-Parser, AST, XSLT-Loader, Codegen, **Runtime-Helper**, **Interpreter**, JAXP | ⚠️ Enthält Laufzeitcode (`BytecodeRuntimeHelper`, `XPathEvaluator`, `PatternMatcher`), der zur Ausführung gebraucht wird → `:runtime` ist kein eigenständiges Runtime-Artefakt |
| `:test-harness` | W3C-Runner, JMH | ✅ Gute Trennung |

**Kernproblem:** Generierte Klassen rufen per `invokestatic` in `compiler.codegen.BytecodeRuntimeHelper` (281 `invokestatic`-Emissionen in [`BytecodeCompiler`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java)). Damit hängt jede kompilierte Transformation am kompletten Compiler inkl. ANTLR.

### 2.2 Pipeline

```mermaid
flowchart LR
    A["XSLT (JDK DOM)"] --> B["XsltLoader 8.188 LOC<br/>Parsing + Validierung + Präzedenz + Statik"]
    B --> C["Stylesheet-Modell<br/>(records, sealed XsltInstruction)"]
    C --> D["BytecodeCompiler 4.122 LOC"]
    D -->|"ldc XPath-STRING"| E["BytecodeRuntimeHelper 8.296 LOC<br/>statisch + ThreadLocal"]
    E -->|"parse + cache by string"| F["XPathParser / ANTLR"]
    E --> G["XPathEvaluator 3.631 LOC<br/>Tree-Walking-Interpreter"]
    C -.->|"Zweitpfad"| H["XsltTransformer (Interpreter)"]
```

| Stufe | Befund |
|---|---|
| Lexing/Parsing | ✅ ANTLR 4 [`XPath31.g4`](file:///home/lars/git/dagny/compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4), Visitor ohne Listener. Stylesheets über JDK-DOM ([`XsltLoader.java#L678`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L678)) statt über den eigenen Woodstox/FlatNodeStore-Pfad → zwei Baummodelle |
| AST | ✅ Records ([`xpath/ast`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast)). ❌ [`XPathNode`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast/XPathNode.java#L6) ist **nicht `sealed`**, keine Quellpositionen, Namen als `prefix`/`localName`-Strings statt aufgelöster QNames/Slots |
| Statische Analyse | ⚠️ Es gibt keine eigene Phase. `XPST0008`/`XPST0017` werden im Loader erkannt ([`XsltLoader.java#L7301-L7425`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L7301-L7425)), teils per `e.getMessage().contains("XPST0008")` ([`#L6954`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L6954)). Es fehlen statische Typinferenz, Constant Folding als eigener Pass (eigene Arithmetik-Kopie in [`XsltLoader.java#L4091`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L4091)) und Variablen-Slot-Allokation |
| Codegen | ⚠️ Die Steuerstruktur von XSLT (Templates, `for-each`, LREs, Text) wird wirklich in Bytecode übersetzt. **XPath wird nicht kompiliert**: z. B. `bindVariable(store, ctx, name, "<xpath-string>")` ([`BytecodeCompiler.java#L2437-L2453`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L2437-L2453)) |
| Ausführung | ❌ Zwei Engines: kompilierter Pfad (JAXP) und [`XsltTransformer`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/exec/XsltTransformer.java) (Interpreter, von Unit-Tests genutzt). [`BytecodeTransformerBridge`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeTransformerBridge.java) ist toter Code mit statischer Leak-Map |

### 2.3 Globaler Zustand (kritisch)

[`BytecodeRuntimeHelper.java#L53-L87`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeRuntimeHelper.java#L53-L87):

```java
private static final Map<String, XPathNode> COMPILED_XPATHS = new ConcurrentHashMap<>();
private static XPathNode getCompiledXPath(String expr) {
    return COMPILED_XPATHS.computeIfAbsent(expr, e -> {
        Stylesheet sheet = CURRENT_STYLESHEET.get();          // Namespace-Kontext des ERSTEN Aufrufers
        return XPathParser.parse(e, null, sheet.namespaces());
    });
}
private static final Map<NodeStore, Map<String, AccumulatorValues>> ACCUMULATOR_CACHE = new ConcurrentHashMap<>();
```

| Defekt | Folge |
|---|---|
| Der Cache-Key ist nur der Ausdrucksstring | Zwei Stylesheets mit `a:foo`, aber unterschiedlicher Bindung von `a` → **falsches AST** (statischer Kontext wird ignoriert) |
| `initTransform()` ruft `SYNTHETIC_ITEMS.clear()` und `ACCUMULATOR_CACHE.clear()` auf **globalen** Maps auf ([`#L1672-L1703`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeRuntimeHelper.java#L1672-L1703)) | Eine parallel laufende Transformation **löscht Zustand einer anderen** → nicht-deterministische Fehler |
| Synthetische Knoten-IDs `>= 1_000_000_000` als Handle in eine globale `Map<Integer, Item>` (20 Prüfstellen) | Überladen von `int nodeId`, Boxing, Race Conditions, Lecks |
| `STYLESHEET_FUNCTIONS/KEYS/…` sind nach Klassennamen registriert, die Klassen liegen in einem langlebigen `ByteArrayClassLoader` | Stylesheet-AST und Klassen sind nicht entladbar |
| `ThreadLocal`-Stacks (`MODE_STACK`, `PRIORITY_STACK<Double>`, `TUNNEL_STACK` …) | Boxing, kein Virtual-Thread-tauglicher Kontext, kein Reentrancy-Schutz bei Callbacks/Extension-Funktionen |

### 2.4 Node- und Tree-Modell

**Stärken** ([`FlatNodeStore.java#L17-L37`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L17-L37)):
- Echte SoA: `parent`, `firstChild`, `nextSibling`, `prevSibling`, `firstAttribute`, `nextAttribute`, `nameCode`, `valueOffset/Length`, `subtreeEnd` als `int[]` plus `nodeKind` als `byte[]` und ein gemeinsamer `char[] textBuffer`.
- Preorder-Nummerierung ⇒ `descendant`/`following` als lineare Scans mit O(1)-Subtree-Skip ([`AxisNavigator.java`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/AxisNavigator.java)); Dokumentreihenfolge = `int`-Vergleich plus monotone `documentId`.
- [`NodeSequence`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java) arbeitet `int[]`-basiert.

**Schwächen:**
- **~41 B/Knoten** (10 × `int` + 1 × `byte`) zzgl. Text. `firstChild` (= `id+1`, falls `parent[id+1]==id`), `nextSibling` (= `subtreeEnd[id]+1`, falls gleicher Parent) und `valueLength` lassen sich ableiten → ~25 B/Knoten wären möglich.
- `Map<Integer, Map<String,String>> elementNamespaces` ([`#L33`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L33)) boxt und bricht mit dem SoA-Prinzip.
- `MemorySegment memorySegment` ([`#L30`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L30)) wird durchgereicht, aber **nirgends benutzt** (toter FFM-Ansatz).
- Der Interpreter nutzt den schnellen Pfad nur teilweise: `evalStep` arbeitet auf `List<NodeItem>` ([`XPathEvaluator.java#L631`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L631)). Der Namespace-Achsen-Schritt **baut pro Namespace-Knoten einen eigenen `FlatNodeStore`** ([`#L644-L650`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L644-L650)). Daraus stammt das Feld `parentItem` in [`NodeItem`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeItem.java#L10). Weil es Teil des Record-`equals` ist, hängt die Knotengleichheit vom Navigationspfad ab.
- [`NamePool`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java): Rückwärtsauflösung über `ConcurrentHashMap<Integer,String>` (Boxing im Hot Path `getLocalName`). Der Fingerprint ist `(uri << 16) | (local & 0xFFFF)` ([`#L140`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L140), [`#L385`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L385)) und kollidiert **ohne Fehler** ab 65.536 Local Names. Der globale `DEFAULT_INSTANCE` wächst unbegrenzt.

### 2.5 Kopplung & Kohäsion

| Klasse | LOC | Verantwortlichkeiten |
|---|---|---|
| `BytecodeRuntimeHelper` | 8.296 | Variablen, Templates, Keys, Akkumulatoren, Merge, Number, Copy, Patterns, Registry, Dokument-Cache |
| `XsltLoader` | 8.188 | DOM-Parsing, use-when, Import-Präzedenz, Packages, Validierung (XTSE*), AST-Bau, Teile der Statik; ~25 `ThreadLocal`-Stacks als Parser-Zustand ([`#L138-L214`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L138-L214)) |
| `BuiltInFunctions` | 4.170 | Gesamte F&O-Bibliothek |
| `BytecodeCompiler` | 4.122 | Codegen aller Instruktionen in einer `instanceof`-Kaskade ([`emitInstructions` #L2401](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L2401)) |
| `XPathEvaluator` | 3.631 | Komplette XPath-Semantik |

---

## 3. Konformitäts-Deep-Dive

### 3.1 Conformance Target

| Feature (XSLT 3.0 §27) | Status |
|---|---|
| Basic XSLT Processor | ✅ angestrebt, ~86 % |
| Schema-Awareness | ❌ (korrekt `XTSE1660` für `type`/`validation`). **Abweichung:** `xsl:import-schema` wird still ignoriert ([`XsltLoader.java#L1265-L1266`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/XsltLoader.java#L1265-L1266)); §27 verlangt **`XTSE1650`**, der Code kommt im Repo nicht vor |
| Streaming | ⚠️ Nur statisch ([`StreamabilityChecker`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java), Posture/Sweep). [`StaxStreamCursor`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java) ist von keinem Compiler-Code referenziert; ausgeführt wird immer über den Vollbaum. Das ist für einen Nicht-Streaming-Prozessor zulässig, aber das README sollte keine Streaming-Konformität suggerieren |
| Dynamic Evaluation | ✅ `xsl:evaluate` |
| Higher-Order Functions | ✅ (Inline, `fn#n`, dynamische Aufrufe, Placeholder `?`) |
| Serialization | ⚠️ `output` 180/225, `character-map` 14/29 |
| Packages | ⚠️ `package` 42/69. `use-package`/`override`/`expose`/`accept` werden geparst, aber im selben Loader-Monolithen |

### 3.2 W3C-Fehlerverteilung (Top-Lücken)

| Test-Set | Fail / Total | Ursache (Hypothese aus dem Code) |
|---|---|---|
| `error` | 201 / 412 | Fehlende statische Phase ⇒ Fehler werden spät, falsch klassifiziert oder gar nicht erkannt |
| `namespace`, `copy`, `si-copy` | 51/223, 50/130, 21/38 | Namespace-Fixup über String-Maps, Namespace-Knoten-Hack |
| `match`, `mode` | 46/183, 28/166 | String-Pattern-Fastpaths ([`matchesPattern` #L4560ff.](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeRuntimeHelper.java#L4560)) |
| `seqtor`, `sequence`, `context-item` | 37/72, 20/88, 18/31 | Text-/Node-Sequence-Normalisierung, Fokus-Handling |
| `si-attribute`, `si-element`, `si-lre`, `si-fork` | 30/45, 17/72, 17/69, 19/53 | Streamability-Regeln für Konstruktoren |
| `math` | 27 / 157 | Numerik (siehe 3.4) |

> [!NOTE]
> Der Katalog ist gefiltert (schema_aware, XSD 1.1, XSLT10/20-only) und wird über `refs/heads/master.zip` bezogen ([`test-harness/build.gradle.kts#L44-L45`](file:///home/lars/git/dagny/test-harness/build.gradle.kts#L44-L45)), ist also **nicht auf einen Commit gepinnt**. Prozentwerte sind deshalb nur eingeschränkt reproduzierbar.

### 3.3 Maps & Arrays

[`MapItem`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java):
- **O(n) pro `put`**, sogar doppelt kopiert (`new LinkedHashMap` in `put` **und** im Konstruktor, [`#L20`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L20), [`#L44`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L44)). `MapItem.of(Map)` und `map:put` in `fold-left`/`xsl:iterate` werden dadurch **quadratisch**.
- `op:same-key` ([`ItemKey.equals` #L172](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L172)) hat drei Fehler:
    - Numerik wird per `double` verglichen ⇒ `9007199254740993` und `9007199254740992` gelten als derselbe Key.
    - Datum/Zeit wird über den `stringValue` verglichen ⇒ `…T00:00:00Z` und `…T01:00:00+01:00` sind fälschlich **verschiedene** Keys.
    - Function Items als Keys werden nicht abgewiesen.
- Map-Konstruktor ([`XPathEvaluator.java#L495-L505`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L495-L505)):
    - Doppelte Keys überschreiben still; vorgeschrieben ist **`XQDY0137`** (kommt im Repo nicht vor).
    - Mehrelementige Keys werden per `head()` abgeschnitten statt `XPTY0004` auszulösen.

### 3.4 Typsystem & Numerik

- [`IntegerValue`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/IntegerValue.java#L23) speichert nur `long`; `BigInteger` gibt es im XDM nicht.
- `arithmetic()` ([`XPathEvaluator.java#L1270-L1430`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathEvaluator.java#L1270)) hat mehrere Probleme:
    - Es rechnet **zuerst in `double`** und re-parst danach für Integer/Decimal **bei jeder Operation** `new BigDecimal(l.stringValue())`. Das kostet im Hot Path massiv Allokationen.
    - `xs:float + xs:float` liefert `DoubleValue` (Verstoß gegen die Type-Promotion-Regeln in XPath 3.1 Appendix B.1).
    - `idiv` geht über `(long) double` ⇒ Präzisionsverlust ab 2⁵³.
    - Integer-Überlauf wird zu `DecimalValue`, der Ergebnistyp ist also falsch: `xs:integer` wird zu `xs:decimal`, `instance of xs:integer` liefert `false`.
    - `catch (Exception ignored)` verschluckt Fehler.
- [`ItemType.isSubtypeOf`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/type/ItemType.java) ist eine `instanceof`-Kaskade, die die abgeleiteten Typen (`xs:long`, `xs:short`, …) nicht über eine Hierarchie-Tabelle abbildet.

### 3.5 Fehlerbehandlung

[`XsltException`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L6) **`extends IllegalArgumentException`**. Dynamische XSLT-Fehler sind also semantisch „ungültige Argumente“, und jedes `catch (IllegalArgumentException)` in der JDK oder in Woodstox fängt sie mit. Weitere Punkte:
- Fehlercodes sind Strings (207 verschiedene Literale), keine `QName`s im `err`-Namespace. Damit lassen sich `xsl:catch errors="Q{…}*"` und benutzerdefinierte Fehler-QNames aus `fn:error` nur über String-Konventionen abbilden.
- **Keine Quellpositionen** (Modul-URI, Zeile, Spalte), weder in Fehlern noch im AST.
- 111 breite `catch (Exception|Throwable|RuntimeException)`-Blöcke.
- Die Trennung statisch/dynamisch/Typ ist mit drei Subklassen angelegt (gut), wird aber bei der Fehlerkonvertierung per Message-Matching unterlaufen.

---

## 4. Java-Codequalität & JVM-Modernisierung

### 4.1 Positiv

| Feature | Beleg |
|---|---|
| Class-File API (JEP 484) | [`BytecodeCompiler.java#L232`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L232) `ClassFile.of().build(…)` |
| Records | 164 Record-/Sealed-Deklarationen: AST, Stylesheet-Modell, Typen |
| Sealed | [`XsltInstruction`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/XsltInstruction.java#L6), [`NodeTest`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast/NodeTest.java#L6), `StreamingPosture`, `StreamingSweep` |
| Enum-Switch | `AxisNavigator`, Arithmetik-Operatoren |
| Boxing-Vermeidung | `IntegerValue`-Cache, `int[]`-NodeSequences, `IntConsumer`-Achsen |

### 4.2 Defizite

| Metrik | Wert | Bewertung |
|---|---|---|
| `instanceof X x`-Pattern | **953** | Statt exhaustiver `switch`-Ausdrücke über sealed Typen |
| Type-Pattern-`case X x ->` | 43 | — |
| Record-Deconstruction-Pattern (`case Foo(var a, var b)`) | **0** | Ein Kern-Feature seit Java 21 bleibt ungenutzt |
| `switch` auf String-Literale | 228 | Dispatch über Funktions- und Elementnamen statt aufgelöster Codes |
| `ThreadLocal` | 85 | Siehe 2.3 |
| `ScopedValue` (final seit Java 25, JEP 506) | 0 | Der natürliche Ersatz für die `ThreadLocal`-Kontext-Stacks |
| Virtual Threads / Structured Concurrency | 0 | Ohne Entfernung des globalen Zustands auch nicht sicher einsetzbar |
| Hidden Classes / `classData` / Condy | 0 | Der klassische `ClassLoader.defineClass` verhindert Class-Unloading |
| FFM | ungenutztes Feld | Entfernen oder sinnvoll einsetzen |
| Vector API | 0 | Ist in Java 25 noch Incubator, also vertretbar |
| Build-Härtung | nur `-parameters` | Kein `-Xlint`, kein `-Werror`, kein ErrorProne/NullAway, kein JaCoCo, kein `module-info.java` |
| Voll qualifizierte Namen inline | verbreitet | z. B. `de.lyca.dagny.compiler.xpath.ast.FilterExpr` in `doEval` |

Obwohl `XsltInstruction` sealed ist, nutzt `emitInstructions` eine `if (inst instanceof …)`-Kette. Der Compiler kann so **keine Exhaustiveness prüfen**: Neue Instruktionen fallen still durch.

---

## 5. Konkrete Handlungsempfehlungen

### 🔴 HIGH

#### H1 – Globalen und ThreadLocal-Zustand durch ein explizites Ausführungsobjekt ersetzen
*Begründung:* JAXP verlangt thread-sichere `Templates`. Die aktuellen `clear()`-Aufrufe auf globalen Maps sind echte Races, Lecks verhindern den Serverbetrieb, und `ThreadLocal`-Kaskaden kosten Leistung. Virtual Threads werden damit überhaupt erst möglich.

```java
/** Immutable, pro Stylesheet – thread-safe, teilbar. */
public record Executable(
        StaticContext staticContext,
        List<FunctionDefinition> functions,
        Map<StructuredQName, KeyDefinition> keys,
        Map<StructuredQName, AccumulatorDefinition> accumulators,
        RuleBook rules) {}

/** Mutable, pro Transformation – NIE geteilt. */
public final class Controller {
    final Executable exec;
    final Deque<Frame> frames = new ArrayDeque<>();   // Variablen als Slots, nicht Map<String,…>
    final IdentityHashMap<NodeStore, AccumulatorValues> accumulatorCache = new IdentityHashMap<>();
    final TransientNodeRegistry transientNodes = new TransientNodeRegistry(); // statt id >= 1_000_000_000
    String currentMode; TemplateRule currentRule; // statt MODE_/PRIORITY_/RULE_RANK_STACK
}
```

Generierte Methoden bekommen `Controller` als ersten Parameter, also `void tpl_17(Controller c, NodeStore s, int node, XmlSerializer out)`. Wo dynamischer Scope wirklich nötig ist (Extension-Callbacks), `ScopedValue<Controller>` statt `ThreadLocal` verwenden. Begleitend einen **Concurrency-Regressionstest** schreiben: ein `Templates`, 64 Virtual Threads, unterschiedliche Eingaben, deterministische Ausgaben vergleichen.

#### H2 – XPath zur Compile-Zeit binden, nie als String übergeben; Hidden Classes nutzen
*Begründung:* Das behebt den Namespace-Cache-Fehler, spart das Parsen und Hashen zur Laufzeit und macht Klassen entladbar.

```java
// Compile-Zeit: alle ASTs/Patterns eines Stylesheets in ein Array legen
List<Object> constants = …;               // XPathNode, CompiledPattern, SequenceType, …
byte[] bytes = ClassFile.of().build(cd, clb -> …);

// Hidden Class mit classData -> GC-fähig, kein eigener ClassLoader
Lookup lookup = MethodHandles.lookup()
        .defineHiddenClassWithClassData(bytes, constants, true, Lookup.ClassOption.NESTMATE);

// Im Bytecode: Konstante i laden (Condy, einmal aufgelöst, danach JIT-konstant)
DynamicConstantDesc<Object> c = DynamicConstantDesc.ofNamed(
        ConstantDescs.BSM_CLASS_DATA_AT, "_", ConstantDescs.CD_Object, i);
cob.ldc(c);
```

Mittelfristig sollten häufige XPath-Formen (Pfade mit Name-Tests, Vergleiche, Literale, `count()`, Prädikate `[n]`) direkt als Bytecode emittiert werden. Seltene Formen bleiben beim Interpreter, aber auf **vorgebundenem** AST.

#### H3 – Numerik spezifikationskonform und allokationsarm machen
*Begründung:* XPath 3.1 §3.5 und Appendix B.1 sowie F&O §4.2: `xs:integer` hat beliebige Präzision, `float ⊕ float → float`, `idiv` ist exakt.

```java
static AtomicItem add(AtomicItem a, AtomicItem b) {
    return switch (a) {
        case IntegerValue(long x) when b instanceof IntegerValue(long y) -> {
            long r = x + y;
            yield ((x ^ r) & (y ^ r)) < 0
                    ? BigIntegerValue.of(BigInteger.valueOf(x).add(BigInteger.valueOf(y)))  // Overflow → BigInteger
                    : IntegerValue.of(r);
        }
        case FloatValue(float x) when b instanceof FloatValue(float y) -> FloatValue.of(x + y);
        case DecimalValue d -> DecimalValue.of(d.value().add(b.asBigDecimal()));   // kein stringValue()-Reparse
        default -> promoteAndAdd(a, b);
    };
}
```

`IntegerValue` sollte dafür ein Record mit dem Fast Path `long` sein und `BigIntegerValue` als zweite Implementierung einer `sealed interface IntegerItem` dienen. Die duplizierte Constant-Folding-Arithmetik in `XsltLoader#L4091` entfernt man zugunsten derselben Routine.

#### H4 – Map-Semantik und Persistenz korrigieren
- Map-Konstruktor: `XQDY0137` für doppelte Keys, `XPTY0004` für `count(key) ≠ 1`, Function Items als Keys abweisen.
- `op:same-key`:
    - Numerik exakt über `BigDecimal` bzw. `BigInteger`, `NaN` gleich `NaN`.
    - Datum/Zeit: gleicher Zeitzonen-*Status* **und** gleicher Zeitpunkt (über die normalisierte Instant-Darstellung, nicht über `stringValue`).
- Persistente Struktur einführen: HAMT/CHAMP (z. B. eigene ~300-LOC-Implementierung oder Bifurcan/Capsule) für O(log₃₂ n) `put`. Dazu ein **transienter Builder** für Konstruktoren und `map:merge`.

#### H5 – Fehlermodell härten
```java
public sealed abstract class XPathException extends RuntimeException
        permits StaticError, DynamicError, TypeError {
    private final StructuredQName code;      // err:XTDE0540, oder benutzerdefiniert aus fn:error
    private final SourceLocation location;   // moduleUri, line, column
    private final Sequence errorObject;      // für $err:value
}
```
Außerdem: `XTSE1650` für `xsl:import-schema` ergänzen, Message-Matching (`contains("XPST0008")`) entfernen und Quellpositionen über DOM-`UserData` bzw. StAX-`Location` an AST-Records hängen.

### 🟠 MEDIUM

| # | Maßnahme | Begründung / Ansatz |
|---|---|---|
| M1 | **God-Classes zerlegen und eine einzige Engine behalten** | `XsltLoader` aufteilen in `ModuleReader` (DOM → Rohdeklarationen), `PrecedenceResolver`, `PackageLinker`, `StaticChecker` (alle XTSE), `ModelBuilder`. Den Parser-Zustand als lokales `ParseContext`-Record weiterreichen statt ~25 `ThreadLocal`s. `BytecodeRuntimeHelper` nach Domänen aufteilen (`KeyRuntime`, `AccumulatorRuntime`, `NumberRuntime`, `CopyRuntime` …) und nach **`:runtime`** verschieben. Den `XsltTransformer`-Interpreter höchstens als Testorakel behalten; `BytecodeTransformerBridge` löschen |
| M2 | **Echte statische Analyse für XPath** | `sealed interface XPathNode permits …`; Pass 1: Namensauflösung (`StructuredQName`, Funktions-Binding, Variable → Slot); Pass 2: Typinferenz (`SequenceType staticType()`), frühe `XPTY0004`; Pass 3: Folding und Normalisierung. Dann `switch (node) { case BinaryExpr(var op, var l, var r) -> …; }` **exhaustiv** in Evaluator und Codegen |
| M3 | **Template-Dispatch indizieren** | [`TemplateDispatcher.dispatch`](file:///home/lars/git/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/TemplateDispatcher.java#L92) scannt linear alle Regeln, allokiert eine Liste und **sortiert pro Knoten**. Stattdessen pro Mode eine `RuleBook` mit Buckets `nodeKind × fingerprint` (`Int2ObjectMap` bzw. `int[]`-Tabelle), vorsortiert nach (Präzedenz, Priorität, Rang). Patterns vorkompilieren statt String-Fastpaths (`pattern.equals("/")`) |
| M4 | **NamePool und Node-Store straffen** | Reverse Lookups als `String[]`/`QNameEntry[]` (array-backed, Copy-on-Grow mit volatile Publish). Fingerprint auf 20/12 Bit oder `long` umstellen, mindestens aber **Overflow-Guard** einbauen. Pool pro `Configuration`/`TransformerFactory` statt global. `elementNamespaces` als `int[] nsDeclStart/nsDeclCount` plus Namespace-Tabelle. Namespace-Knoten als virtuelle IDs im selben Store statt eines Stores pro Knoten; `parentItem` aus `NodeItem` entfernen. Totes `memorySegment` entfernen |
| M5 | **W3C-Harness als Regressionsgate** | Commit-SHA pinnen; `expected-pass.txt` versionieren und `check` scheitern lassen, wenn ein vorher grüner Test rot wird. Zusätzlich die **QT3-Testsuite** (XPath 3.1 / F&O) einbinden; viele Numerik- und Map-Fehler aus 3.3/3.4 würden dort sofort sichtbar |
| M6 | **Stylesheet-Parsing über den eigenen Stack** | Den JDK-DOM in `XsltLoader` durch Woodstox → `FlatNodeStore` ersetzen. Das vereinheitlicht die Namespace-Behandlung und liefert Quellpositionen gratis |

### 🟢 LOW

| # | Maßnahme | Hinweis |
|---|---|---|
| L1 | Build-Härtung | `-Xlint:all -Werror`, ErrorProne + NullAway, JaCoCo-Coverage-Gate, `module-info.java` (`exports de.lyca.dagny.jaxp; provides javax.xml.transform.TransformerFactory with …`) |
| L2 | Node-Store-Kompaktierung | `firstChild`/`nextSibling`/`valueLength` ableiten ⇒ ~40 % weniger Speicher pro Knoten, bessere Cache-Lokalität. Vorher und nachher per JMH (`AxisNavigationBenchmark`) messen |
| L3 | Loom gezielt einsetzen (erst nach H1) | Asynchrones Schreiben von `xsl:result-document`, paralleles Laden von `fn:collection()`/`doc()` und `xsl:fork` mit `StructuredTaskScope` (in Java 25 noch Preview, also hinter einem Feature-Flag) |
| L4 | Vector API / FFM nur nach Messung | Kandidaten: Escaping-Scan im [`XmlSerializer`](file:///home/lars/git/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java) (Suche nach `<&>"` in `char[]`) und Whitespace-Erkennung im Builder. FFM lohnt sich nur bei Off-Heap-Bäumen > Heap, also als optionaler `NodeStore` mit `MemorySegment`-Backend |
| L5 | Streaming-Positionierung klären | Entweder offiziell „nicht-streamend“ deklarieren (README anpassen) oder `StaxStreamCursor` für `xsl:source-document streamable="yes"` mit Burst-Mode (`copy-of`/`snapshot`) an den Codegen anbinden |

---

### Empfohlene Reihenfolge

```mermaid
flowchart LR
    H5["H5 Fehlermodell"] --> M2["M2 Statische Analyse"]
    H1["H1 Controller / kein globaler State"] --> H2["H2 Vorgebundene ASTs + Hidden Classes"]
    H2 --> M3["M3 Indizierter Dispatch"]
    H3["H3 Numerik"] --> M5["M5 QT3 + Regressionsgate"]
    H4["H4 Maps"] --> M5
    M2 --> M1["M1 God-Classes zerlegen"]
    H1 --> L3["L3 Loom"]
```

M5 (Regressionsgate) früh einzuziehen sichert alle folgenden Refactorings gegen W3C-Rückschritte ab.

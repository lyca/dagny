# Session Context: Phase 12 – Vollständige Pattern-Bytecode-Compilation (`Union`, `Intersect`/`Except`, `Key`/`Id`) & Fingerprint-Matching

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 12** der Dagny-Architektur-Roadmap: **Vollständige Pattern-Bytecode-Compilation für zusammengesetzte Patterns (`|`, `intersect`, `except`), Top-Level-`FilterExpr`-Patterns (`(a|b)[1]`, `.[pred]`), `key()`/`id()`-Patterns sowie NamePool-Fingerprint-Fast-Paths**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze zum Ausführen von Tests den `gradle-test-runner` Skill (`python3 /projects/dagny/.agents/skills/gradle-test-runner/scripts/run_tests.py unit` bzw. `w3c` / `qt3`).
3. **Dateigrößen-Disziplin:** `PatternBytecodeCompiler.java` hat aktuell **476 LOC** und darf die **500-LOC-Grenze nicht überschreiten**! Lagere die neue Logik für zusammengesetzte Patterns (`Union`, `Intersect`, `Except`, `Key`/`Id`, Top-Level-`FilterExpr`) in eine neue, dedizierte Compiler-Helferklasse `PatternCompositeBytecodeCompiler.java` (< 400 LOC) im Package `de.lyca.dagny.compiler.codegen` aus.
4. **Java 25 Idiomatik:** Nutze die JDK 25 Class-File API (`java.lang.classfile.CodeBuilder`, `Label`), Pattern Matching (`switch` über `XPathNode`) und vermeide jegliche Objekt-Allokation im generierten Pattern-Matching-Pfad.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (12.1, 12.2, 12.3) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

1. **Zusammengesetzte Patterns (`|`, `intersect`, `except`) fallen noch auf `PatternMatcher` zurück:**
   - In [`PatternBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java#L167-L237) akzeptiert `tryEmitDirectPatternMatch(...)` bisher nur einzelne `WildcardExpr`, `StepExpr` oder `PathExpr`.
   - Sobald ein Template-Pattern ein `BinaryExpr` mit `BinaryOp.UNION` (`match="a | b"` oder ein Unterzweig mit Prädikaten/Pfaden), `BinaryOp.INTERSECT` (`match="* intersect $nodes"`) oder `BinaryOp.EXCEPT` (`match="* except (header | footer)"`) ist – oder ein geklammertes Pattern mit Top-Level-Prädikat (`FilterExpr`, z. B. `match="(para | note)[1]"` oder `match=".[@id]"`) –, gibt `tryEmitDirectPatternMatch` `false` zurück und fällt auf den langsamen AST-Interpreter `PatternRuntimeHelper.matchesPattern(store, contextNode, patternAst)` zurück.
2. **Funktionen als Pattern-Wurzel (`key('k', val)`, `id('x')`, `element-with-id('x')`, `doc(...)`) und Variablen-Patterns (`$var/item`):**
   - XSLT 3.0 erlaubt Patterns wie `match="key('emp', '123')"`, `match="id('sec1')/para"`, `match="$ allowedNodes"` oder `match="$root/section"`.
   - Auch diese fallen aktuell noch auf den AST-Interpreter `PatternMatcher` zurück, obwohl die zugehörigen XPath-Ausdrücke längst direkt durch `XPathBytecodeCompiler` in Bytecode übersetzt werden können!
3. **Wiederholte `String`-Vergleiche in `PatternRuntimeHelper.matchesName(...)`:**
   - In [`PatternBytecodeCompiler.java:381-388`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java#L381-L388) übergibt `emitStepNodeTestCheck` bei jedem Eltern-/Vorfahren-Schritt (`a/b/c`) die Strings `uri` und `localName` an `PatternRuntimeHelper.matchesName(store, node, uri, local, kind)`.
   - Wenn `store.namePool()` genutzt wird oder `PatternRuntimeHelper` bei leerer URI (`""`) zuerst `getNodeKind(node) == kind` und den lokalen Namen prüft, lässt sich der NameTest noch deutlich beschleunigen.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 12.1: `PatternCompositeBytecodeCompiler` für `UNION` (`|`), `INTERSECT`, `EXCEPT` & `ContextItemExpr` (`.`)
1. **Neue Helferklasse `PatternCompositeBytecodeCompiler.java` (< 400 LOC) in `de.lyca.dagny.compiler.codegen`:**
   - Unterstütze in `tryEmitCompositePatternMatch(...)` (aufgerufen aus `PatternBytecodeCompiler.tryEmitDirectPatternMatch`):
     - **`BinaryExpr(UNION, left, right)`**:
       - Wenn `left` und `right` direkt als Pattern kompilierbar sind:
       - Emittiere Short-Circuit-OR im Bytecode:
         - Erzeuge `Label tryRight = cob.newLabel()` und `Label matched = cob.newLabel()`.
         - Prüfe `left` mit Fail-Jump auf `tryRight`; wenn erfolgreich -> `cob.goto_(matched)`.
         - `cob.labelBinding(tryRight)`: Prüfe `right` mit Fail-Jump auf `nextRuleLabel`.
         - `cob.labelBinding(matched)`: Weiter zum Template-Body!
     - **`BinaryExpr(INTERSECT, left, right)`**:
       - Short-Circuit-AND: Beide Seiten müssen matchen (Fail-Jump beider Seiten direkt auf `nextRuleLabel`!).
     - **`BinaryExpr(EXCEPT, left, right)`**:
       - `left` muss matchen (Fail-Jump auf `nextRuleLabel`), und `right` darf **nicht** matchen (erzeuge `Label rightFailed = cob.newLabel()`, prüfe `right` mit Fail-Jump auf `rightFailed`; wenn `right` jedoch matcht -> `cob.goto_(nextRuleLabel)`; danach `cob.labelBinding(rightFailed)`).
     - **`ContextItemExpr` (`.`) & `FilterExpr` auf `.` (`match=".[predicate]"`):**
       - In XSLT 3.0 matcht `.` jedes Item (bzw. jeden Knoten im Node-Dispatcher nach `guardStoreAndNode`), und `.[pred1][pred2]` prüft die Prädikate über `PatternPredicateBytecodeCompiler` direkt auf dem `contextNode` (Slot 3)!
2. **Verifikation & Commit:**
   - Schreibe Unit-Tests für `a | b`, `a/b | c/d`, `* except (a | b)`, `* intersect *[ @flag ]`, `.[@active = 'true']`.
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `feat(compiler): compile union, intersect, except, and dot patterns to bytecode`

### Schritt 12.2: `key()`-, `id()`- und Variablen-verwurzelte Patterns (`$var`, `$var/a/b`, `key(...)//item`)
1. **Erweiterung von `PatternCompositeBytecodeCompiler` um Rooted-Expression-Patterns:**
   - In XSLT 3.0 kann ein Pattern eine `FunctionCallExpr` (`id(...)`, `element-with-id(...)`, `key(...)`, `doc(...)`), eine `VariableRefExpr` (`$nodes`) oder ein `PathExpr` mit `initialExpr != null` (z. B. `key('k', 'v')/item`, `$roots//section`) sein.
   - Implementiere in `PatternRuntimeHelper`:
     - `public static boolean sequenceContainsNode(Sequence seq, NodeStore targetStore, int targetNode)`: Prüft, ob `seq` ein `NodeItem` mit `ni.store() == targetStore && ni.nodeId() == targetNode` enthält (ohne Listen-Kopien durch direkte Iteration über `seq`).
   - Kompilierung in `PatternCompositeBytecodeCompiler`:
     - **Fall A: Reine Root-Expression (`VariableRefExpr`, `FunctionCallExpr` wie `key(...)` / `id(...)`):**
       - Sofern `XPathBytecodeCompiler.canEmitDirect(rootExpr)` (oder mit `constantPool != null` kompilierbar und ohne `current()`):
       - Emittiere `XPathBytecodeCompiler.emitXPathEvaluation(cob, rootExpr, constantPool, 1, 2, 3)` und rufe `PatternRuntimeHelper.sequenceContainsNode(seq, store, contextNode)` auf (`ifeq(nextRuleLabel)`).
     - **Fall B: `PathExpr` mit `initialExpr != null` (z. B. `$var/a/b` oder `key('k', 'v')//item`):**
       - Prüfe zuerst rückwärts die `steps` (`a/b` bzw. `//item`) exakt wie in `PatternBytecodeCompiler.emitPrefixChain` bis zum Wurzel-Vorfahrenknoten `ancNodeSlot` und prüfe am Ende der Kette (`stepIdx < 0`), ob `initialExpr` diesen `ancNodeSlot` enthält (`sequenceContainsNode(eval(initialExpr), store, ancNodeSlot)`).
2. **Verifikation & Commit:**
   - Schreibe Unit-Tests für `match="key('k', 'v')"`, `match="id('x')/child"`, `match="$globalNodes/item"`.
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `feat(compiler): compile key, id, and variable-rooted XSLT 3.0 patterns to bytecode`

### Schritt 12.3: Fast-Path in `PatternRuntimeHelper.matchesName` & `matchAncestorStep`
1. **Optimierung der NodeTest-Prüfungen in `PatternRuntimeHelper.java`:**
   - In `PatternRuntimeHelper.matchesName(NodeStore store, int node, String uri, String localName, byte requiredKind)`:
     - Prüfe **zuerst** den schnellen `byte`-Vergleich `if (requiredKind != -1 && store.getNodeKind(node) != requiredKind) return false;`!
     - Prüfe danach `localName.equals(store.getLocalName(node))` (da LocalNames viel selektiver sind als Namespace-URIs) und erst zuletzt die Namespace-URI.
     - Ebenso in `matchAncestorStep`: In der `while ((anc = store.getParent(anc)) >= 0)`-Schleife zuerst `store.getNodeKind(anc) == NodeKind.ELEMENT`, dann `localName.equals(store.getLocalName(anc))`, dann `uri`.
2. **Verifikation & Commit:**
   - Führe alle Unit-, W3C- und QT3-Tests aus.
   - **Commit:** `perf(runtime): optimize PatternRuntimeHelper node kind and name check ordering`

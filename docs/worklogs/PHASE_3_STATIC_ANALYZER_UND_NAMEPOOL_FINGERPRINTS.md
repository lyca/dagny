# Dagny – Arbeitsauftrag Phase 3: Statische XPath-Vorab-Bindung & NamePool-Fingerprints

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 3 der Architektur-Roadmap):**
1. Ablösung fragiler Regex-Heuristiken (`sortGlobalVariables`) und unvollständiger Namespace-Auflösungen durch eine durchgängige Compile-Zeit-Analyse aller XPath-ASTs (`XPathStaticAnalyzer`: `StaticNameResolver`, `StaticTypeInferencer`, `ConstantFolder`).
2. Umstellung der Achsen- und Step-Filterung (`NodeFilters`, `XPathStepEvaluator`, `TransformExpressionHelper`) von teuren `String.equals`-Vergleichen auf $O(1)$-Integer-Fingerprints des `NamePool` sowie Zero-Allocation-Mengenoperationen (`|`, `intersect`, `except`) direkt auf primitiven `int[] nodeIds`.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) darf zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine neuen `ThreadLocal`-Felder oder statischen mutierbaren Maps.
   - Aufgelöste XPath-ASTs (`XPathNode`) müssen unveränderlich (`record`) und frei von mutierbarem Laufzeitzustand sein.
3. **Zero-Allocation-Disziplin im `FlatNodeStore`**:
   - Vermeide in engen Achsen- und Mengen-Schleifen (`child::`, `descendant::`, `|`, `intersect`, `except`) die Allokation temporärer `NodeItem`-Wrapper oder `String`-Objekte. Nutze konsequent primitive `int`-Node-IDs und `NamePool`-Codes.
4. **Methodengröße & JVM-Limits**:
   - Halte Methoden und Hilfsklassen fokussiert (< 500 LOC pro Klasse).
5. **Verifikation & Atomare Commits**:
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

### Schritt 3.1: AST-basierte Topologische Sortierung globaler Variablen & In-Scope-Namespace-Fix

#### Problem & Ursache
1. **Regex-Heuristik in `BytecodeCompiler.sortGlobalVariables` (`compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java:1180-1231`)**:
   - Die Abhängigkeiten zwischen globalen `<xsl:variable>`/`<xsl:param>`-Deklarationen werden aktuell bestimmt, indem der rohe `select()`-String per Regex `Pattern.compile("\\$([a-zA-Z_][a-zA-Z0-9_.:\\-]*)")` durchsucht wird!
   - Das versagt komplett bei:
     - globalen Variablen ohne `@select`, deren Abhängigkeit im Sequenzkonstruktor `v.body()` steckt (Zeile 1192 prüft nur `if (expr != null)`!),
     - Variablenreferenzen in String-Literalen (`select="'$foo'"` erzeugt falsche Abhängigkeit/Zyklen),
     - EQNames (`$Q{http://example.com}var`) oder unterschiedlichen Präfixen für denselben Namespace-URI.
2. **Verlust lokaler XML-Namespaces in `BytecodeCompiler.resolveAstNamespaces` (`BytecodeCompiler.java:983-1011`) und `FlowInstructionCompiler.java:308-309`**:
   - `resolveAstNamespaces` nutzt ausschließlich `ctx.stylesheet.namespaces()` (die am Wurzelelement `<xsl:stylesheet>` deklarierten Präfixe). Lokal an einem `<xsl:template xmlns:p="...">` oder einer Instruktion deklarierte `inScopeNamespaces` gehen bei dieser späten Auflösung verloren.
   - Zudem übergibt `FlowInstructionCompiler.java:308` den ungeparsten `selectExpr` mit `Map.of()` an `CompilerRuntimeBridge`, statt den vorab mit `inScopeNamespaces` geparsten `selectAst` zu verwenden.

#### Aufgaben
1. **AST-basierte Abhängigkeitsextraktion für globale Variablen (`BytecodeCompiler.java`)**:
   - Schreibe einen rekursiven AST-Visitor (über `XPathNode` und `List<XsltInstruction>` für `v.body()`), der alle freien `VarRef`-Knoten sammelt (unter Berücksichtigung von lokalen Bindings in `ForExpr`, `LetExpr`, `QuantifiedExpr`, `InlineFunctionExpr` sowie lokalen `<xsl:variable>` in `v.body()`).
   - Vergleiche Variablennamen kanonisch über `StructuredQName` (bzw. aufgelöste `{uri}local`-Namen unter Nutzung von `v.inScopeNamespaces()`), statt über den rohen Präfix-String.
   - Entferne `VAR_REF_PATTERN` vollständig aus `BytecodeCompiler`.
2. **In-Scope-Namespaces bei der AST-Auflösung erhalten**:
   - Verwende bei der Namespace-Auflösung eines `XPathNode` immer die an der jeweiligen Instruktion / Variable / Template gespeicherten `inScopeNamespaces` (kombiniert mit `stylesheet.namespaces()` und `xpathDefaultNamespace`).
   - Nutze in `FlowInstructionCompiler` (`compilePerformSort`, Zeile 308) den bereits mit korrekten Namespaces geparsten `sortSpec.selectAst()` statt `sortSpec.select()`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=variable
```

#### Commit
```text
fix(codegen): replace regex global variable dependency sorting with AST walk and preserve in-scope namespaces
```

---

### Schritt 3.2: Persistente Verdrahtung von `XPathStaticAnalyzer` über alle Stylesheet-Instruktionen

#### Problem & Ursache
Die statischen Analyse-Pässe `XPathStaticAnalyzer`, `StaticNameResolver`, `StaticTypeInferencer` und `ConstantFolder` in `runtime/src/main/java/de/lyca/dagny/runtime/xpath/ast/` sind bereits vollständig implementiert.
Allerdings ruft `StaticChecker.checkXPathNode` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/StaticChecker.java:800-831`) bisher nur die beiden Prüfmethoden `StaticNameResolver.validateQNames(...)` und `StaticNameResolver.checkContextItemUsage(...)` auf, **wirft aber das transformierte AST-Ergebnis von `XPathStaticAnalyzer.analyze(...)` weg** bzw. speichert den transformierten `XPathNode` nicht in den Instruktions-Records zurück!
Dadurch sind zur Codegen- und Laufzeit `StepExpr.resolvedName()`, `VarRef.resolvedName()`, `FunctionCall.resolvedName()` und `XPathNode.staticType()` fast überall `null`.

#### Aufgaben
1. **Statische AST-Transformation im Loader/Checker verankern**:
   - Erweitere `StylesheetParser` / `StaticChecker` um einen Analyse-Pass, der für jedes geparste `XPathNode` in Templates, Instruktionen, globalen Variablen, Funktionen, Keys, SortSpecs und Accumulators einen `StaticContext` aus den jeweiligen `inScopeNamespaces`, `xpathDefaultNamespace` und sichtbaren Variablen aufbaut und `XPathStaticAnalyzer.analyze(ast, staticContext)` aufruft.
   - Achte bei `StepExpr` auf die XPath-Spezifikation: `xpath-default-namespace` gilt für unpräfigierte Element- und Typ-Namen (`Axis.CHILD`, `Axis.DESCENDANT`, etc.), **niemals** jedoch für die `Axis.ATTRIBUTE`- oder `Axis.NAMESPACE`-Achse! Stelle sicher, dass `StaticNameResolver` für `Axis.ATTRIBUTE` bei unpräfigiertem Namen `NamespaceUri.EMPTY` setzt.
2. **Aufgelöste `StructuredQName`s in `XPathStepEvaluator` und `XPathFunctionEvaluator` bevorzugt nutzen**:
   - Wenn `step.resolvedName() != null`, nutze diesen direkt ohne erneutes String-Splitting (`idx = nameTest.indexOf(':')`) und ohne Laufzeit-Lookup in `context.namespaces()`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=axes
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=namespace
```

#### Commit
```text
refactor(compiler): wire XPathStaticAnalyzer across stylesheet instructions and persist resolved ASTs
```

---

### Schritt 3.3: `NamePool`-Fingerprint-Vergleiche in `NodeFilters`, `XPathStepEvaluator` und `TransformExpressionHelper`

#### Problem & Ursache
1. **Teure String-Vergleiche pro besuchtem Knoten**:
   - Obwohl `FlatNodeStore` und `NamePool` (`runtime/src/main/java/de/lyca/dagny/runtime/store/NamePool.java`) bereits 20-Bit-Fingerprints (`getFingerprint`), `getLocalNameCode(fp)` und `getUriCode(fp)` unterstützen, rufen `NodeFilters.elementByLocalName` (`NodeFilters.java:59-68`), `XPathStepEvaluator.matchesStep` (`XPathStepEvaluator.java:178-243`) und `TransformExpressionHelper.selectChildrenByQName` (`TransformExpressionHelper.java:165-261`) noch bei jedem Knoten `store.localName(id).equals(...)` und `store.namespaceUri(id).equals(...)` auf.
2. **Fehlerhafter Präfix-Fallback in `XPathStepEvaluator.matchesStep` (`XPathStepEvaluator.java:189-192`)**:
   - Wenn `targetUri == null` (Präfix nicht im `XPathContext` gefunden), fällt `matchesStep` auf `prefix.equals(store.prefix(nodeId))` zurück! In XPath werden Namen **ausschließlich** über `(namespaceURI, localName)` verglichen; Präfix-Gleichheit im Quelldokument darf niemals matchen.

#### Aufgaben
1. **Fingerprint-Prädikate in `NodeFilters` (`runtime/src/main/java/de/lyca/dagny/runtime/store/NodeFilters.java`) einführen**:
   - Nutze und erweitere die bestehenden `elementByFingerprint(int expectedFp)`- bzw. `byLocalNameCode(int nodeKind, int expectedLocalCode)`- und `byUriCode(int nodeKind, int expectedUriCode)`-Filter.
   - Wenn ein gesuchter Name im `NamePool` des aktuellen `NodeStore` noch gar nicht registriert ist (Fingerprint/Code $< 0$, via neuem Read-Only-Lookup `NamePool.findFingerprint(uri, localName)` / `findLocalNameCode(localName)` / `findUriCode(uri)` ohne Allokation neuer Pool-Einträge!), kann die Achsen-Traversierung für diesen `FlatNodeStore` sofort `EmptySequence.INSTANCE` liefern, ohne auch nur einen einzigen Knoten zu besuchen!
2. **`NamePool` (`runtime/src/main/java/de/lyca/dagny/runtime/store/NamePool.java`) um Read-Only-Lookups ergänzen**:
   - Ergänze `public int findUriCode(String uri)`, `public int findLocalNameCode(String localName)` und `public int findFingerprint(String uri, String localName)`, die `-1` zurückgeben, wenn der Name im Dokument nicht existiert (ohne `allocateFingerprint` / `synchronized`-Schreibzugriff!).
3. **`XPathStepEvaluator` und `TransformExpressionHelper` auf Fingerprint-Lookups umstellen**:
   - Lösche den fehlerhaften `prefix.equals(store.prefix(nodeId))`-Fallback in `XPathStepEvaluator.java:189-192`.
   - Nutze in `TransformExpressionHelper.selectChildrenByLocalName`, `selectChildrenByQName`, `selectDescendantsByLocalName`, `selectDescendantsByQName`, `selectAttributeByLocalName` und `selectAttributeByQName` für `FlatNodeStore`-Instanzen direkt den `findFingerprint` / `findLocalNameCode`-Fast-Path mit `store.nameId(child)`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=axes
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=match
```

#### Commit
```text
perf(xpath): use NamePool integer fingerprints for axis step filtering instead of String comparisons
```

---

### Schritt 3.4: Zero-Allocation Merge-Algorithmen für `|`, `intersect` und `except` auf `NodeSequence`

#### Problem & Ursache
In `runtime/src/main/java/de/lyca/dagny/runtime/xpath/XPathOperatorEvaluator.java` (Zeilen 159–201, `extractNodes` in Zeilen 501–520) materialisieren die Mengenoperatoren `|` (`union`), `intersect` und `except` beide `NodeSequence`-Operanden in `List<NodeItem>`, rufen `new HashSet<>(rightNodes)` auf und sortieren das Ergebnis über `result.sort(XPathOperatorEvaluator::compareDocumentOrder)`.
Bei zwei `NodeSequence`-Instanzen desselben `FlatNodeStore` sind die Knoten-IDs in `int[] nodeIds` jedoch oft bereits in aufsteigender Dokumentreihenfolge (`nodeId` im Pre-Order-`FlatNodeStore` ist streng monoton steigend!). Das Boxen jedes `int` in ein `NodeItem`, Hashen und anschließende Objekt-Sortieren erzeugt massiven Objekt-Churn.

#### Aufgaben
1. **Primitive Mengenoperationen auf `NodeSequence` (`../../runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java`) implementieren**:
   - Ergänze auf `NodeSequence` ein Flag oder eine schnelle Prüfung `isSortedAndDeduplicated()` sowie eine Methode `toCanonicalNodeSequence()`, die `int[] nodeIds` bei Bedarf primitiv sortiert (`Arrays.sort`) und dedupliziert.
   - Implementiere `NodeSequence.union(NodeSequence other)`, `NodeSequence.intersect(NodeSequence other)` und `NodeSequence.except(NodeSequence other)` für denselben `NodeStore`:
     - Wenn `this.store() == other.store()`, führe nach kanonischer Sortierung der `int[]`-Arrays einen linearen $O(N + M)$ Merge-Scan direkt auf `int[]` durch und gib eine neue `NodeSequence` zurück – **ohne ein einziges `NodeItem`-Objekt, `HashSet` oder `ArrayList` zu allokieren!**
2. **Fast-Path in `XPathOperatorEvaluator` (`runtime/src/main/java/de/lyca/dagny/runtime/xpath/XPathOperatorEvaluator.java:159-201`) aktivieren**:
   - Prüfe in `UNION`, `INTERSECT` und `EXCEPT`: Wenn `leftVal instanceof NodeSequence nsLeft && rightVal instanceof NodeSequence nsRight && nsLeft.store() == nsRight.store()`, delegiere direkt an `nsLeft.union(nsRight)` / `nsLeft.intersect(nsRight)` / `nsLeft.except(nsRight)`.
   - Behalte den allgemeinen Pfad nur für Multi-Document-Sequenzen oder heterogene `Sequence`-Implementierungen bei (inkl. Prüfung auf Nicht-Knoten → `XPTY0004`).

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=axes
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=expr
```

#### Commit
```text
perf(xdm): implement primitive int[] merge algorithms for union, intersect, and except on NodeSequence
```

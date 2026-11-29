# Dagny – Arbeitsauftrag Phase 6: Bytecode-Kompilierung für Template-Patterns (`PatternBytecodeCompiler`) & Restbefunde

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 6 der Architektur-Roadmap):**
1. Bereinigung der drei Micro-Findings aus dem Phasen-1–5-Review (`PriorityCalculator`-Restwerte, strukturelles Event-Buffering in `TryScopeManager` und Fragment-Allokationsreduktion in `CaptureSerializer`).
2. **Bytecode-Kompilierung für Template-Match-Patterns (`PatternBytecodeCompiler`):**
   Aktuell gruppiert `ModeDispatchCompiler` Template-Regeln zwar bereits nach `NodeKind` und `NamePool`-Fingerprint (`lookupswitch`), ruft aber innerhalb jedes Fingerprint-Buckets in `emitRuleChain` noch für **jedes** Template `TransformRuntime.matchesPattern(store, contextNode, patternAst)` → `PatternMatcher.matches` (AST-Interpreter!) auf – selbst wenn das Pattern nur ein simples `match="book"` oder `match="chapter/title"` ist.
   In dieser Phase wird der Pattern-Match für die häufigsten XSLT-Patterns direkt in flachen JVM-Bytecode übersetzt.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) und QT3-Baseline (`expected-pass-qt3.txt`) dürfen zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Methodengröße & JVM-Limits (64-KB-Schutz)**:
   - Jede neue Compiler-Hilfsklasse muss unter **500 LOC** bleiben.
   - Achte in `ModeDispatchCompiler` und `PatternBytecodeCompiler` weiterhin strikt auf die Batch-Grenzen (`FINGERPRINT_BATCH_SIZE`, `RULE_CHAIN_BATCH_SIZE`), damit auch Stylesheets mit hunderten Templates weit unter dem 64-KB-Bytecode-Limit bleiben.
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

### Schritt 6.1: Bereinigung der drei Micro-Findings (`PriorityCalculator`, `TryScopeManager`, `CaptureSerializer`)

#### Problem & Ursache
1. **`PriorityCalculator` (`compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java:16-25`)**:
   - Prüfe die Default-Priorität von `ContextItemExpr` (`.` ohne Prädikat vs. `.[P]` mit Prädikat) gegen W3C XSLT 3.0 §6.4 und die bestehenden W3C-Tests im `match`- und `priority`-Testset; dokumentiere oder verfeinere die Unterscheidung zwischen atomaren/Node-Prädikat-Patterns, sodass keine unklaren Magic-Numbers stehen bleiben.
2. **`TryScopeManager` (`runtime/src/main/java/de/lyca/dagny/runtime/transform/TryScopeManager.java:19-37, 65-76`)**:
   - Wenn `origSerializer` kein `CaptureSerializer`, sondern ein regulärer `XmlSerializer` ist, puffert `enterTryScope` bei `rollback-output="yes"` bisher in einen `StringWriter` und schreibt diesen bei `commitTryScope` per `origSerializer.characters(bufferedText, true)` raus. Wenn innerhalb von `<xsl:try>` Attribute (`<xsl:attribute>`) oder Namespaces für ein bereits vor `<xsl:try>` geöffnetes Element erzeugt werden, geht durch den reinen Text-Flush die strukturelle Attribut-/Event-Semantik verloren.
   - Nutzt man stattdessen auch hier einen `CaptureSerializer` (bzw. leitet bei `commitTryScope` die aufgezeichneten Items/Events via `emitComplexContent` an `origSerializer` weiter), bleiben Attribute, Namespaces und Knotenstrukturen transaktional erhalten.
3. **`CaptureSerializer` (`runtime/src/main/java/de/lyca/dagny/runtime/serializer/CaptureSerializer.java:270-274, 405-409, 448-452, 462-466`)**:
   - Auf Top-Level (`elementDepth == 0 && !hasDocumentRoot`) erzeugt jeder einzelne Aufruf von `characters()`, `attribute()`, `comment()`, `processingInstruction()` und `createSyntheticTextNode()` einen kompletten eigenen `FlatNodeStoreBuilder` + `FlatNodeStore` (inkl. Arrays für nur 1 Knoten!).
   - Ein pro `CaptureSerializer`-Instanz lazy angelegter, gemeinsam genutzter `FlatNodeStoreBuilder` (bzw. direkter `StringValue`/leichtgewichtiger Fragment-Knoten vor der finalen Baum-Konstruktion) vermeidet hunderte Mini-Array-Allokationen bei Sequenzkonstruktoren.

#### Aufgaben
1. **Strukturelles Buffering in `TryScopeManager` prüfen und vereinheitlichen**:
   - Stelle sicher, dass innerhalb von `<xsl:try rollback-output="yes">` konstruierte Attribute, Namespaces und Elemente bei `commitTryScope` strukturell sauber an `origSerializer` übergeben werden (unter Wahrung von `XTDE3530` bei `rollback-output="no"`).
2. **Allokations-Optimierung für Top-Level-Textfragmente in `CaptureSerializer`**:
   - Reduziere unnötige `FlatNodeStore`-Einzelallokationen bei der Zwischenspeicherung von Textfragmenten in `processComplexContentItems` (Schritt 3/4 und Schritt 6/7 erzeugen aktuell im Zwischenschritt `step4Items` bereits synthetische Text-`FlatNodeStore`s, nur um deren String in Schritt 7 gleich wieder auszulesen und erneut einen `FlatNodeStore` zu bauen!). Merge Strings in Schritt 3–7 direkt als `String` / `CharSequence` und erzeuge erst am Ende von Schritt 7 für tatsächliche Textknoten den `NodeItem`.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=try
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=select
```

#### Commit
```text
perf(runtime): avoid redundant single-node FlatNodeStore allocations in CaptureSerializer and refine TryScope buffering
```

---

### Schritt 6.2: Zero-Call Fast-Path für bewiesene Fingerprint-Matches in `ModeDispatchCompiler`

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/ModeDispatchCompiler.java` (`emitFingerprintSwitchDirect` Zeilen 390–421, `emitFingerprintSwitchBatched` Zeilen 456–499 und `emitRuleChain` Zeilen 651–692) wurde der Kontextknoten `contextNode` bereits:
1. durch die Kind-Methode (`applyTemplates_element` bzw. `applyTemplates_attribute`) auf `NodeKind.ELEMENT` bzw. `NodeKind.ATTRIBUTE` geprüft, und
2. durch den `lookupswitch (fp)` exakt auf seinen `NamePool`-Fingerprint `(uri, localName)` gematcht!

Trotzdem emittiert `emitRuleChain` (Zeile 668–673) für eine Regel wie `<xsl:template match="book">` oder `<xsl:template match="ns:item">` oder `<xsl:template match="@id">` noch immer:
```java
cob.aload(2); // store
cob.iload(3); // contextNode
emitPatternNode(cob, constantPool, ...);
cob.invokestatic(cdHelper, "matchesPattern", ...);
cob.ifeq(nextRule);
```
Das lädt den AST aus dem Constant-Pool und ruft `PatternMatcher.matches` auf, nur um dort zum zweiten Mal `NodeKind` und `(uri, localName)` zu prüfen!

#### Aufgaben
1. **Statisches Prädikat `PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(XPathNode patternAst, byte expectedKind)` erstellen**:
   - Lege die neue Klasse `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java` (< 500 LOC) an.
   - Implementiere `isGuaranteedByFingerprintBucket(XPathNode patternAst, byte expectedKind)`:
     - Gibt `true` zurück, wenn `patternAst` ein einzelner `StepExpr` (oder ein relativer 1-Schritt-`PathExpr` ohne `initialExpr` und mit `!isAbsolute()`) ist,
     - dessen `predicates()` leer sind,
     - dessen Achse zu `expectedKind` passt (`Axis.CHILD`/`Axis.SELF` für `NodeKind.ELEMENT`, `Axis.ATTRIBUTE` für `NodeKind.ATTRIBUTE`),
     - und dessen `NodeTest` ein `NameTest` (oder `KindTest` mit Namen und **ohne** Schema-`typeName`/`isSchema`) ist.
2. **Zero-Call-Dispatch in `ModeDispatchCompiler` aktivieren**:
   - Übergib an `emitSpecificAndWildcards` / `emitRuleChain` / `emitRuleChainReturnStatus` die Information, ob die Regelkette aus einem Fingerprint-Bucket (`inFingerprintBucket = true`, `bucketKind = NodeKind.ELEMENT` / `ATTRIBUTE`) stammt.
   - Wenn `inFingerprintBucket && PatternBytecodeCompiler.isGuaranteedByFingerprintBucket(resolvedPattern, bucketKind)` gilt **und** keine Konfliktprüfung (`!(hasFailMode && entry.hasConflict())`) nachfolgende Regeln prüfen muss, **entfällt der `matchesPattern`-Aufruf komplett**: Emittiere direkt `pushMode` → `invokevirtual template_N` → `popMode` → `return`!
   - Analoge Optimierung für `NodeKind.TEXT` (`match="text()"`), `NodeKind.COMMENT` (`match="comment()"`), `NodeKind.DOCUMENT` (`match="/"` oder `match="document-node()"` ohne Element-Test) und unbedingte Element-Wildcards (`match="*"` in `applyTemplates_element`): Auch hier ist der Match durch die Kind-Methode bereits zu 100 % garantiert!

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=match
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=conflict
```

#### Commit
```text
perf(codegen): skip redundant runtime pattern matching when node kind and fingerprint switch guarantee a match
```

---

### Schritt 6.3: Direkte Bytecode-Kompilierung für mehrstufige Eltern-/Vorfahren-Patterns (`a/b`, `/a/b`, `a//b`)

#### Problem & Ursache
Die zweithäufigste Pattern-Klasse in XSLT nach `match="b"` sind strukturelle Pfad-Patterns wie `match="a/b"`, `match="/a/b"`, `match="a/b/c"` oder `match="section//para"`.
Wenn der Kontextknoten `b` bereits im Fingerprint-Bucket für `b` gelandet ist, muss zur Laufzeit nur noch rückwärts über `store.getParent(nodeId)` geprüft werden, ob der Elternknoten (bzw. ein Vorfahre bei `//`) den Fingerprint von `a` (bzw. `NodeKind.DOCUMENT` bei führendem `/`) besitzt. Aktuell wird dafür jedes Mal der rekursive `PatternMatcher` angeworfen.

#### Aufgaben
1. **`PatternBytecodeCompiler.tryEmitDirectPatternMatch` implementieren (`../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java`)**:
   - Unterstütze `PathExpr` ohne `initialExpr`, deren Schritte aus `CHILD`- oder `DESCENDANT`/`DESCENDANT_OR_SELF`-Achsen (`a/b`, `/a/b`, `a//b`) mit `NameTest`, `WildcardTest` (`*`, `ns:*`, `*:local`) oder einfachen `KindTest`s (`element()`, `text()`, `comment()`, `processing-instruction()`, `document-node()`) ohne komplexe Positionsprädikate bestehen.
   - Emittiere für den letzten Schritt (falls nicht bereits durch den Fingerprint-Bucket bewiesen) die Kind-/Fingerprint-Prüfung auf `contextNode` (Slot 3) und navigiere anschließend für jeden vorangehenden Schritt über `store.getParent(curNode)` (bzw. eine kompakte Schleife/Runtime-Hilfsmethode `PatternRuntimeHelper.matchAncestorStep(store, nodeId, ...)` für `//`) nach oben.
   - Bei führendem `/` (`path.isAbsolute()`) prüfe abschließend, dass `store.getParent(curNode)` ein `NodeKind.DOCUMENT`-Knoten ist (`store.getNodeKind(docNode) == NodeKind.DOCUMENT`).
2. **Einbindung in `ModeDispatchCompiler.emitRuleChain` und `emitRuleChainReturnStatus`**:
   - Rufe `PatternBytecodeCompiler.emitPatternCheck(cob, resolvedPattern, inFingerprintBucket, bucketKind, nextRuleLabel, ...)` auf; fällt `tryEmitDirectPatternMatch` für exotische Patterns (`intersect`, `except`, `id()`, `key()`, `$var`) mit `false` zurück, wird wie bisher `matchesPattern` aufgerufen.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=match
```

#### Commit
```text
feat(codegen): compile multi-step parent and ancestor match patterns directly to bytecode
```

---

### Schritt 6.4: Direkte Bytecode-Kompilierung für Prädikat-Patterns (`match="item[@type = 'a']"`, `match="p[1]"`)

#### Problem & Ursache
Patterns mit einfachen Booleschen Prädikaten (wie `match="item[@id]"` oder `match="row[@status = 'active']"`) oder Positionsprädikaten (`match="para[1]"`, `match="item[last()]"`) fallen aktuell noch in `PatternMatcher` zurück, obwohl `XPathBytecodeCompiler.emitTest` Boolesche Ausdrücke auf einem gegebenen `(store, contextNode)` bereits direkt in Bytecode übersetzen kann!

#### Aufgaben
1. **Boolesche Step-Prädikate in `PatternBytecodeCompiler` kompilieren**:
   - Wenn ein Schritt in einem Pattern Prädikate besitzt, die:
     - statisch als nicht-numerisch (z. B. `[@attr]`, `[@a = 'x']`, `[child]`, `[not(...)]`, `Boolean` staticType) erkennbar sind und keine `position()`/`last()`-Aufrufe benötigen (`!XPathAstAnalysis.needsIterationPush(pred, true)`),
     - emittiere den Prädikat-Check direkt mit `XPathBytecodeCompiler.emitTest(cob, pred, constantPool, 1, 2, candidateNodeSlot)` und verzweige bei `0` (`ifeq`) direkt zu `nextRuleLabel`!
2. **Positionsprädikate `[1]` (erstes gleichnamiges Geschwisterelement) optimieren**:
   - Füge in `PatternRuntimeHelper` (`../../runtime/src/main/java/de/lyca/dagny/runtime/transform/PatternRuntimeHelper.java`) schnelle `FlatNodeStore`-Hilfsmethoden für den extrem häufigen Fall `[1]` und `[last()]` auf `Axis.CHILD` ein, die rückwärts bzw. vorwärts über die Geschwisterknoten prüfen, ohne eine komplette Sequenz aller Geschwister zu materialisieren.
3. **Vollständiger Regressionslauf**:
   - Verifiziere alle Unit-Tests sowie die komplette W3C- und QT3-Suite.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
feat(codegen): compile boolean and positional pattern predicates to bytecode
```

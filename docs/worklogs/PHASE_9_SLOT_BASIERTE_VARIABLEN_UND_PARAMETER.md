# Dagny – Arbeitsauftrag Phase 9: Statische Slot-Indizierung für Template-, Funktions- und Instruktions-Variablen

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 9 der Architektur-Roadmap):**
Ablösung der stringbasierten `HashMap`-Variablen-Lookups (`Frame.namedVariables`, `TransformFunctionHelper.lookupNamedVariable`) durch **statische $O(1)$-Integer-Slot-Indizierung (`Frame.getSlot(int)` / `Frame.setSlot(int, Sequence)`)** für alle lokalen `<xsl:variable>`-, `<xsl:param>`-, `<xsl:iterate>`- und `<xsl:function>`-Parameter.

**Warum das ein massiver Performance-Hebel ist:**
- Aktuell hat `Frame` (`runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java:15`) zwar bereits ein schnelles `Sequence[] slots`-Array, und `XPathBytecodeCompiler` (`Zeile 264: if (vr.slotIndex() >= 0)`) emittiert dafür einen einzigen direkten Array-Zugriff `ctrl.getLocalVariable(slot)`.
- Allerdings vergibt `StaticNameResolver` bisher **nur** für XPath-interne `for`/`let`-Variablen einen `slotIndex >= 0`!
- Alle XSLT-Variablen (`<xsl:variable>`, `<xsl:param>` in Templates und `<xsl:function>`) haben `slotIndex == -1` und fallen in `XPathBytecodeCompiler.emitNamedVariableLookup` (Zeilen 383–407) auf `TransformFunctionHelper.lookupNamedVariable` zurück, das bei jedem einzelnen Variablenzugriff bis zu 4 `HashMap`-Lookups mit String-Manipulation (`eqName`, `varName`, `clark`, `"*:" + localName`) über die `Frame`-Hierarchie durchführt!

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) und QT3-Baseline (`expected-pass-qt3.txt`) dürfen zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Abwärtskompatibilität für dynamische Lookups (`xsl:evaluate`, Tunnel-Parameter, globale Variablen)**:
   - Globale Variablen (`ctrl.globalFrame()`), Tunnel-Parameter (`tunnel="yes"`) und dynamische `<xsl:evaluate>`-Kontexte müssen weiterhin über ihre QNames gefunden werden können. Lokale Template-/Funktions-Parameter und lokale `<xsl:variable>`-Deklarationen erhalten feste lokale Slot-Indizes (`0..N-1`) innerhalb ihres `Frame`s.
4. **Methodengröße & JVM-Limits**:
   - Halte alle geänderten und neuen Klassen fokussiert (< 500 LOC für neue Klassen).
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

### Schritt 9.1: Slot-Index-Feld in `ParamInstruction` und `VariableInstruction` & statische Slot-Zuweisung

#### Problem & Ursache
`ParamInstruction` und `VariableInstruction` (`../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/model`) besitzen aktuell kein `slotIndex`-Feld. Wenn `StaticChecker` die XPath-Ausdrücke eines Templates oder einer `<xsl:function>` analysiert, werden XSLT-Variablen ohne festen `Frame`-Slot registriert, sodass `VariableRefExpr.slotIndex()` für sie `-1` bleibt (bzw. nicht mit den Laufzeit-Bindungen in `InstructionBytecodeCompiler` und `FunctionBytecodeCompiler` korrespondiert).

#### Aufgaben
1. **`slotIndex` in `ParamInstruction` und `VariableInstruction` ergänzen**:
   - Erweitere `ParamInstruction` und `VariableInstruction` um `int slotIndex` (Standardwert `-1` über kompakte Überladungskonstruktoren, damit bestehende Aufrufer kompatibel bleiben) sowie `withSlotIndex(int slotIndex)`.
2. **Einheitliche Slot-Vergabe pro Template / `<xsl:function>` / Aux-Body im Compiler-Pass**:
   - Vergib für jede `<xsl:function>` und jedes `<xsl:template>` (sowie globale Variablen-Bodies und Aux-Bodies) aufsteigende lokale Slot-Indizes `0, 1, 2, ...` im `StaticVariableScope`:
     - Für `<xsl:function>`: Parameter `0 .. k-1` erhalten die Slots `0 .. k-1`; lokale `<xsl:variable>` im Funktionsrumpf erhalten die nachfolgenden Slots `k, k+1, ...`; XPath-`for`/`let`-Variablen innerhalb der Ausdrücke allokieren ihre Slots im selben `StaticVariableScope` ab dem aktuellen Zählerstand (sodass es niemals zu Slot-Kollisionen zwischen einer äußeren `<xsl:variable>` und einem inneren `let $x := ...` kommt!).
     - Für `<xsl:template>`: Nicht-Tunnel-`<xsl:param>` und lokale `<xsl:variable>` erhalten disjunkte Slots `0, 1, 2, ...` im Template-Scope (Tunnel-Parameter und globale Variablen behalten `slotIndex = -1`, damit sie weiterhin über die Tunnel-/Global-Lookup-Kette aufgelöst werden).
   - Stelle sicher, dass bei `pushScope()` / `popScope()` innerhalb eines Templates (z. B. in `xsl:for-each`, `xsl:iterate`) entweder derselbe Frame-Slot-Bereich konfliktfrei weitergenutzt oder `Frame.getSlot(int)` über die `parent`-Frame-Kette des gleichen Templates aufgelöst wird:
     - **Wichtiger Hinweis zu `Frame.getSlot(int)` (`runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java:70-75`):**
       Aktuell prüft `Frame.getSlot(int slot)` **nur** `this.slots[slot]` und delegiert bei `null` **nicht** an `parent`! Wenn jedoch innerhalb eines Templates ein `xsl:for-each` oder `xsl:try` `ctrl.pushScope()` aufruft (was einen Kind-`Frame` anlegt!), würde `ctrl.getLocalVariable(slot)` im Kind-`Frame` `null` lesen, wenn die Variable im Eltern-`Frame` des Templates gebunden wurde!
     - Passe deshalb `Frame.getSlot(int slot)` so an, dass es bei `slots[slot] == null` entlang der `parent`-Kette innerhalb desselben Template-/Funktions-Aufrufs sucht (oder teile das `Sequence[] slots`-Array zwischen Kind-Scopes desselben Template-/Funktions-Frames und sichere überschriebene Slots beim Scope-Wechsel).

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=variable
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=function
```

#### Commit
```text
refactor(compiler,runtime): assign static frame slot indices to local XSLT variables and parameters
```

---

### Schritt 9.2: Slot-basierte Parameter- und Variablen-Bindung in `FunctionBytecodeCompiler`

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/FunctionBytecodeCompiler.java` (`emitParameterBindings`, Zeilen 212–234) ruft jeder Funktionsaufruf pro Parameter `TransformFunctionHelper.bindFunctionParam(ctrl, args, i, param.name(), ...)` auf, was den Parameterwert per String-Name in die `HashMap` `Frame.namedVariables` einträgt.

#### Aufgaben
1. **Direkte Slot-Bindung in `FunctionBytecodeCompiler.emitParameterBindings`**:
   - Übergib den zugewiesenen `param.slotIndex()` (d. h. `0 .. params.size() - 1`) an `bindFunctionParam` (bzw. setze bei Parametern ohne `asType` direkt `ctrl.bindVariable(slotIndex, args[i])`!).
   - Speichere in `bindFunctionParam` den validierten/koerzierten `Sequence`-Wert direkt im Slot `frame.setSlot(slotIndex, val)` (und falls die Funktion `<xsl:evaluate>` enthält, zusätzlich als Fallback im Namen).
2. **Schneller Slot-Read im Funktionsrumpf**:
   - Da die Parameterreferenzen `$p` im Funktionsrumpf durch Schritt 9.1 nun `vr.slotIndex() == i` besitzen, emittiert `XPathBytecodeCompiler` automatisch:
     ```java
     cob.aload(controllerSlot);
     cob.loadConstant(vr.slotIndex());
     cob.invokevirtual(CD_CONTROLLER, "getLocalVariable", ...);
     ```
     Ohne jeden String- oder HashMap-Lookup!

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=function
```

#### Commit
```text
perf(codegen): bind and access xsl:function parameters via O(1) integer frame slots
```

---

### Schritt 9.3: Slot-basierte Bindung für lokale `<xsl:variable>` und `<xsl:param>` in `InstructionBytecodeCompiler`

#### Problem & Ursache
In `../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java` (Zeilen 132–201) bindet `emitVariableBinding` / `bindCapturedVariable` / `bindVariableLiteral` jede lokale `<xsl:variable>` ausschließlich über ihren String-Namen (`var.name()`).

#### Aufgaben
1. **Slot-Schreibzugriff bei lokalen `<xsl:variable>` und `<xsl:param>` emittieren**:
   - Wenn `var.slotIndex() >= 0`, binde den berechneten `Sequence`-Wert in `emitVariableBinding`, `bindVariableLiteral` und `bindCapturedVariable` zusätzlich (bzw. primär) auf den Slot `var.slotIndex()` im aktuellen `Frame` (`ctrl.bindVariable(slotIndex, val)`).
   - Gleiches gilt für `<xsl:iterate>`-Parameter (`IterateInstruction` / `NextIterationInstruction` in `FlowInstructionCompiler.java`).
2. **Verifikation von Variable-Shadowing und Rekursion**:
   - Stelle sicher, dass bei rekursiven `<xsl:call-template>`- und `<xsl:apply-templates>`-Aufrufen jeder Template-Aufruf seinen eigenen `Frame` mit eigenem `Sequence[] slots`-Array erhält (sodass rekursive Aufrufe die Slots des Aufrufers niemals überschreiben) und dass lokales Variable-Shadowing (`<xsl:variable name="x" .../>` gefolgt von `<xsl:variable name="x" .../>` im selben Template) zwei verschiedene Slot-Indizes erhält.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=variable
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=iterate
./gradlew :test-harness:w3cTest
```

#### Commit
```text
perf(codegen): bind local template and iterate variables to integer frame slots
```

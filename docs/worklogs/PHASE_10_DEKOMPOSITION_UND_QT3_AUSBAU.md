# Dagny – Arbeitsauftrag Phase 10: Modulare Dekomposition der Großklassen (< 800 LOC) & QT3-Testsuite-Ausbau

## 1. Projekt-Überblick & Zielsetzung
**Dagny** ist ein hochperformanter XSLT 3.0 / XPath 3.1 Compiler für Java 25, der Stylesheets direkt via JDK Class-File API (`java.lang.classfile`) in JVM-Bytecode übersetzt und auf einem Zero-Object-Overhead `FlatNodeStore` operiert.

**Ziel dieser Phase (Phase 10 der Architektur-Roadmap):**
1. **Architektonische Dekomposition der verbliebenen Monolith-Klassen (> 1.400 LOC):**
   Während die neuen Bytecode-Compiler aus Phase 4–8 bereits sauber geschnitten sind (< 500 LOC), existieren in Loader, Codegen und Runtime noch sechs historisch gewachsene Großklassen zwischen 1.400 und 1.660 LOC:
   - `InstructionBytecodeCompiler.java` (1.627 LOC),
   - `PackageLinker.java` (1.662 LOC) & `StaticChecker.java` (1.502 LOC),
   - `StreamabilityChecker.java` (1.576 LOC),
   - `TransformRuntime.java` (1.559 LOC) & `Controller.java` (1.524 LOC),
   - `XmlSerializer.java` (1.590 LOC).
   Diese werden in klar abgegrenzte, kohäsive Domänenklassen zerlegt.
2. **Gezielter Ausbau der W3C QT3 (XPath 3.1) & XSLT 3.0 Konformitäts-Baselines** nach Abschluss aller Compiler-Modernisierungen.

**Grundsatz:** Zero-Regression! Die bestehende W3C-Baseline (`expected-pass.txt`) und QT3-Baseline (`expected-pass-qt3.txt`) dürfen zu keinem Zeitpunkt brechen.

---

## 2. Verbindliche Architektur-Leitplanken (Guardrails)

1. **Striktes Modul-Design (`compiler` vs. `runtime`)**:
   - Das Modul `runtime` darf **niemals** Klassen aus `compiler` importieren.
   - Keine Copy-Paste-Logik-Duplizierung zwischen `compiler` und `runtime`.
2. **Thread-Safety & Instanz-Isolation (Loom-Readiness)**:
   - Keine `ThreadLocal`-Felder oder statischen mutierbaren Maps.
3. **Klassen- & Methodengröße**:
   - Jede neu extrahierte Fachklasse muss strikt unter **500 LOC** liegen; die bestehenden Hauptklassen (`InstructionBytecodeCompiler`, `TransformRuntime`, `Controller`, `StreamabilityChecker`, `PackageLinker`) werden auf unter **800–900 LOC** reduziert.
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

# 3. QT3 XPath 3.1 Test-Suite ausführen
./gradlew :test-harness:qt3Test

# 4. Komplette W3C-Suite (am Phasen-Ende zur Regressionsprüfung)
./gradlew :test-harness:w3cTest
```

---

## 4. Aufgaben-Schritte

### Schritt 10.1: Dekomposition von `InstructionBytecodeCompiler.java` (1.627 LOC → < 800 LOC)

#### Problem & Ursache
`../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java` (1.627 LOC) vereint in einer einzigen riesigen `emitInstructions`-Schleife und dutzenden statischen Hilfsmethoden die Code-Generierung für:
- Variablen- und Parameter-Bindungen (`xsl:variable`, `xsl:param`),
- Template-Aufrufe und Dispatch (`xsl:apply-templates`, `xsl:call-template`, `xsl:next-match`, `xsl:apply-imports`),
- Kopier- und Konstruktions-Instruktionen (`xsl:copy`, `xsl:copy-of`, `xsl:document`, `xsl:value-of`, `xsl:sequence`, `LiteralResultElement`),
- Fehlerbehandlung und Kontrollfluss (`xsl:try`/`xsl:catch`, `xsl:if`, `xsl:choose`, `xsl:where-populated`, `xsl:on-empty`, `xsl:on-non-empty`, `xsl:fork`, `xsl:evaluate`, `xsl:map`, `xsl:map-entry`).

#### Aufgaben
1. **Extrahiere `TemplateCallBytecodeCompiler.java` (< 450 LOC)** im Package `de.lyca.dagny.compiler.codegen`:
   - Verschiebe die Bytecode-Emittierung für `ApplyTemplatesInstruction`, `CallTemplateInstruction`, `NextMatchInstruction` und `ApplyImportsInstruction` (inkl. Sort-Key-Array-Aufbau und Mode-Auflösung) in `TemplateCallBytecodeCompiler`.
2. **Extrahiere `VariableBytecodeCompiler.java` (< 400 LOC)** im Package `de.lyca.dagny.compiler.codegen`:
   - Verschiebe die Bytecode-Emittierung für lokale `VariableInstruction` und `ParamInstruction` (`emitVariableBinding`, Tunnel-Parameter, statische Text-Optimierung) in `VariableBytecodeCompiler`.
3. **Extrahiere `TryAndConditionalBytecodeCompiler.java` (< 450 LOC)** im Package `de.lyca.dagny.compiler.codegen`:
   - Verschiebe `TryInstruction`, `IfInstruction`, `ChooseInstruction`, `WherePopulatedInstruction`, `OnEmptyInstruction` und `OnNonEmptyInstruction` in `TryAndConditionalBytecodeCompiler`.
4. **`InstructionBytecodeCompiler.emitInstructions` auf kompaktes `switch (inst)`-Pattern-Matching umstellen**:
   - Ersetze die 1.000-zeilige `if (inst instanceof ...) else if (...)`-Kette in `emitInstructions` durch ein übersichtliches Java-25-`switch (inst)` mit Delegation an die spezialisierten Compiler-Klassen.

#### Verifikation
```bash
./gradlew :compiler:test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=call-template
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=try
```

#### Commit
```text
refactor(codegen): decompose InstructionBytecodeCompiler into focused instruction compiler classes
```

---

### Schritt 10.2: Dekomposition von `StreamabilityChecker.java` (1.576 LOC) und `PackageLinker.java` (1.662 LOC)

#### Problem & Ursache
1. `../../compiler/src/main/java/de/lyca/dagny/compiler/streaming/StreamabilityChecker.java` (1.576 LOC) enthält sowohl die XPath-Expression-Posture/Sweep-Analyse (nach W3C XSLT 3.0 §19.8.8) als auch die XSLT-Instruktions-Streamability-Regeln (§19.8.4) und Accumulator-/Mode-/Attribute-Set-Prüfungen in einer einzigen Datei.
2. `../../compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageLinker.java` (1.662 LOC) bündelt Package-Auflösung, `xsl:accept`-Filterung, `xsl:override`-Validierung und Komponenten-Sichtbarkeitsprüfung.

#### Aufgaben
1. **`StreamabilityChecker` aufteilen (`de.lyca.dagny.compiler.streaming`)**:
   - Extrahiere die XPath-AST-Posture/Sweep-Berechnung (`analyzeXPath`, `analyzeStep`, `analyzeFunctionCall`, `analyzeBinaryExpr`, etc.) in `XPathStreamabilityAnalyzer.java` (< 600 LOC).
   - Behalte die Stylesheet-, Mode-, Template- und XSLT-Instruktions-Prüfung in `StreamabilityChecker.java` (< 900 LOC).
2. **`PackageLinker` aufteilen (`de.lyca.dagny.compiler.xslt.loader`)**:
   - Extrahiere die `<xsl:override>`- und `<xsl:accept>`-Komponenten-Signatur- und Sichtbarkeitsvalidierung (`XTSE3050`–`XTSE3085`) in `PackageOverrideValidator.java` (< 500 LOC).

#### Verifikation
```bash
./gradlew :compiler:test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=streamable
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=package
```

#### Commit
```text
refactor(compiler): extract XPathStreamabilityAnalyzer and PackageOverrideValidator from large compiler classes
```

---

### Schritt 10.3: Dekomposition von `Controller.java` (1.524 LOC), `TransformRuntime.java` (1.559 LOC) und `XmlSerializer.java` (1.590 LOC)

#### Problem & Ursache
1. `../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java` (1.524 LOC) verwaltet neben dem Transformations-Fokus und den Frames auch noch Accumulator-Zustände, Key-Indizes, Merge-Gruppen, Regex-Gruppen, Result-Documents und statische Bridge-Referenzen.
2. `../../runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java` (1.590 LOC) enthält neben der XML-Serialisierung auch die komplette HTML-, XHTML-, Text- und JSON-Serialisierungslogik sowie Character-Map-Expansion und Indentation.

#### Aufgaben
1. **Fokus- und Kontext-Stacks in `Controller` kapseln (`../../runtime/src/main/java/de/lyca/dagny/runtime/transform`)**:
   - Bündele die Gruppen-, Regex- und Merge-Kontext-Stacks (`currentGroup`, `currentGroupingKey`, `regexGroups`, `mergeGroup`) oder den `AccumulatorStateManager` in einer dedizierten Hilfsklasse, an die `Controller` delegiert, sodass `Controller.java` deutlich unter 1.000 LOC sinkt.
2. **`XmlSerializer` modularisieren (`../../runtime/src/main/java/de/lyca/dagny/runtime/serializer`)**:
   - Extrahiere die HTML/XHTML-spezifischen Regeln (Void-Elements, Boolean-Attributes, URI-Attribute-Escaping, Meta-Content-Type-Injection) in `HtmlSerializationSupport.java` (< 400 LOC) sowie die JSON/Adaptive-Ausgabe-Formatierung in `JsonSerializationSupport.java`, sodass `XmlSerializer.java` schlank und übersichtlich bleibt.

#### Verifikation
```bash
./gradlew :runtime:test
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=output
./gradlew :test-harness:w3cTest -Ddagny.w3c.testSet=serialize
```

#### Commit
```text
refactor(runtime): modularize Controller state management and XmlSerializer HTML/JSON support
```

---

### Schritt 10.4: Vollständiger W3C- & QT3-Testsuite-Lauf und Baseline-Aktualisierung

#### Problem & Ursache
Durch die Verbesserungen aus den Phasen 6 bis 10 (Pattern-Bytecode, AVT-Bytecode, vollständige XPath-3.1-Codegen, Slot-Variablen und Serializer-Bereinigung) können zusätzliche Tests in der W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und der W3C-QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) bestehen.

#### Aufgaben
1. **Vollständige Ausführung von `./gradlew test`, `./gradlew :test-harness:qt3Test` und `./gradlew :test-harness:w3cTest`**.
2. **Baseline-Update**:
   - Nimm alle neu bestandenen Tests (Progressions) in `../../test-harness/src/test/resources/expected-pass.txt` und `test-harness/src/test/resources/expected-pass-qt3.txt` auf.
   - Stelle sicher, dass **0 Regressionen** vorliegen.

#### Verifikation
```bash
./gradlew test
./gradlew :test-harness:qt3Test
./gradlew :test-harness:w3cTest
```

#### Commit
```text
test(w3c,qt3): update expected-pass baselines after phases 6-10 compiler modernization
```

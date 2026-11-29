# Session Context: Phase 15 – Test-Harness-Hygiene (`hs_err_pid`), Bytecode-Safety & W3C/QT3 Conformance Push

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 15** der Dagny-Architektur-Roadmap: **Beseitigung der `hs_err_pid*.log`-Artefakte aus `StreamingLargeFileMemoryIntegrationTest`, Härtung des Bytecode-Compilers gegen tiefe AST-Ausdrücke / Methodengrößen-Limits sowie gezielter W3C-XSLT-3.0- & QT3-XPath-3.1-Conformance-Push**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze zum Ausführen von Tests den `gradle-test-runner` Skill (`python3 /projects/dagny/.agents/skills/gradle-test-runner/scripts/run_tests.py unit` bzw. `w3c` / `qt3`).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 800 LOC anwachsen.
4. **Keine Test-Hacks:** W3C-/QT3-Tests dürfen **niemals** durch testnamenspezifische Weichen, Hardcodings oder das Unterdrücken von Pflichtfehlern grün gemacht werden. Jede Konformitätsverbesserung muss auf sauberer Spezifikationsumsetzung basieren.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (15.1, 15.2, 15.3) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

1. **Ursache der 6 untracked `test-harness/hs_err_pid*.log`-Dateien:**
   - Die Analyse der `hs_err_pid*.log`-Dateien zeigt:
     `Command Line: -Xmx64m -XX:+CrashOnOutOfMemoryError de.lyca.dagny.harness.streaming.StreamingLargeFileRunner ... fulltree`
   - In [`StreamingLargeFileMemoryIntegrationTest.java:41-69`](file:///projects/dagny/test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java#L41-L69) startet Schritt 4 (die Negativ-Kontrolle `"fulltree"`, die absichtlich beweist, dass eine >100 MB XML-Datei ohne Streaming mit `-Xmx64m` in einen `OutOfMemoryError` läuft!) die Child-JVM mit `-XX:+CrashOnOutOfMemoryError` und mit dem Working Directory `../../test-harness`.
   - Durch `-XX:+CrashOnOutOfMemoryError` schließt die Child-JVM bei der erwarteten `OutOfMemoryError`-Negativprobe nicht sauber über eine Java-Exception ab, sondern erzwingt jedes Mal einen nativen JVM-Abort (`VMError::report_and_die`) inkl. `hs_err_pid<PID>.log` (und potenziell Core-Dumps) direkt im Projektverzeichnis `../../test-harness`!
2. **Schutz vor JVM-Methodengrößen-Limits (64 KB Bytecode) bei sehr großen XPath-Ausdrücken & Templates:**
   - Während `InstructionBytecodeCompiler` bereits `shouldSplitSequence(...)` für lange XSLT-Instruktionsblöcke besitzt, können durch die nun nahezu 100 %ige XPath-3.1-Bytecode-Compilation (Phase 8 & 11) extrem große XPath-Literale/Sequenz-Konstruktoren (z. B. `(1, 2, ..., 2000)` oder riesige `MapConstructorExpr` / `ArrayConstructorExpr` in QT3) innerhalb einer einzelnen Methode das 64-KB-Bytecode-Limit oder Operandenstack-Limits sprengen.
3. **W3C XSLT 3.0 & QT3 XPath 3.1 Conformance-Push:**
   - Aktuelle Baseline: **10.489** W3C XSLT 3.0 Tests (`expected-pass.txt`) und **16.492** QT3 XPath 3.1 Tests (`expected-pass-qt3.txt`).
   - Durch die architektonischen Verbesserungen aus Phase 11–14 und gezielte Analyse der Top-Failure-Cluster lassen sich weitere echte W3C-/QT3-Tests gewinnen und in den Baselines verankern.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 15.1: Beseitigung der `hs_err_pid*.log`-Erzeugung in `StreamingLargeFileMemoryIntegrationTest`
1. **Sauberes OOM-Handling in `StreamingLargeFileMemoryIntegrationTest.java` & `../../.gitignore`:**
   - In [`StreamingLargeFileMemoryIntegrationTest.java`](file:///projects/dagny/test-harness/src/test/java/de/lyca/dagny/harness/streaming/StreamingLargeFileMemoryIntegrationTest.java):
     - Setze im `ProcessBuilder` (`runChildJvm`) das Working Directory explizit auf `tempDir.toFile()` (`.directory(tempDir.toFile())`), damit ein Kindprozess niemals Dateien ins Git-Working-Directory `../../test-harness` schreibt.
     - Für den `"fulltree"`-Negativtest (Zeile 64) ist `-XX:+ExitOnOutOfMemoryError` (oder das normale Werfen von `OutOfMemoryError` mit Exit-Code != 0) anstelle von `-XX:+CrashOnOutOfMemoryError` zu verwenden (oder `-XX:ErrorFile=...` in `tempDir`), damit die JVM beim **erwarteten** OOM-Negativtest keinen nativen Crash-Dump + systemd-coredump erzeugt!
   - Lösche alle vorhandenen `test-harness/hs_err_pid*.log`-Dateien aus dem Dateisystem und ergänze `hs_err_pid*.log` sicherheitshalber in `../../.gitignore`.
2. **Verifikation & Commit:**
   - Führe `StreamingLargeFileMemoryIntegrationTest` aus und verifiziere mit `git status`, dass keine `hs_err_pid*.log`-Datei mehr im Repository entsteht.
   - **Commit:** `test(harness): prevent hs_err_pid crash logs in StreamingLargeFileMemoryIntegrationTest`

### Schritt 15.2: Bytecode-Chunking für große `SequenceConstructorExpr`, `MapConstructorExpr` & `ArrayConstructorExpr`
1. **Method-Size- & Array-Chunking-Schutz im XPath-Bytecode-Compiler:**
   - Prüfe `XPathFlworBytecodeCompiler.emitSequenceConstructor(...)` und `XPathMapArrayBytecodeCompiler` (`emitMapConstructor`, `emitArrayConstructor`):
     - Wenn ein `SequenceConstructorExpr`, `MapConstructorExpr` oder `ArrayConstructorExpr` extrem viele Elemente hat (z. B. `> 250` Items/Entries), wächst der generierte Bytecode in einer einzelnen Methode stark an.
     - Begrenze die direkte Inline-Bytecode-Emission in `canEmitDirect` / `isSupported...` auf eine sichere Schranke (z. B. `<= 250` Elemente) oder teile größere Konstruktoren in Chunks auf, sodass bei extrem großen AST-Knoten (> 250 Elemente) kein `ClassFormatError` / 64-KB-Methodenüberlauf im Bytecode-Generator entstehen kann.
2. **Verifikation & Commit:**
   - Schreibe einen Unit-Test mit einem sehr großen Sequenz-/Array-/Map-Konstruktor (z. B. 500 Elemente), der sicherstellt, dass die Kompilierung und Ausführung fehlerfrei funktioniert.
   - Prüfe `unit`, `w3c` und `qt3`.
   - **Commit:** `fix(compiler): guard XPath bytecode emission against oversized sequence and collection constructors`

### Schritt 15.3: W3C XSLT 3.0 & QT3 Conformance Push & Baseline-Update
1. **Fehlercluster-Analyse & Spec-Fixes:**
   - Führe die W3C-XSLT-3.0-Testsuite (`run_tests.py w3c`) und QT3-Testsuite (`run_tests.py qt3`) aus.
   - Identifiziere 2–3 hochwirksame, sauber abgegrenzte W3C-/QT3-Fehlercluster (z. B. fehlende Edge-Cases bei Arithmetik/Vergleichen, Typ-Coercion, String-/Regex-/URI-/Math-Built-ins oder statischen Fehlercodes) und behebe diese spezifikationskonform.
   - Aktualisiere `../../test-harness/src/test/resources/expected-pass.txt` und `test-harness/src/test/resources/expected-pass-qt3.txt` mit allen neu bestandenen Tests (`--update-baseline`, sofern 0 Regressionen vorliegen!).
2. **Verifikation & Commit:**
   - Stelle sicher, dass `run_tests.py unit`, `run_tests.py w3c` und `run_tests.py qt3` mit **0 Regressionen** durchlaufen.
   - **Commit:** `feat(conformance): improve W3C XSLT 3.0 and QT3 XPath 3.1 test conformance and update baselines`

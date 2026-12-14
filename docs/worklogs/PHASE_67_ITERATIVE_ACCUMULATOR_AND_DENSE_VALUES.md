# Session Context: Phase 67 – Iterative Akkumulator-Traversierung & dichte `Sequence[]`-Arrays in `AccumulatorValues` (`HIGH-PERF6`, `MEDIUM-STAB1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 67** der Dagny-Architektur-Roadmap: **Umstellung von [`AccumulatorRuntime.traverseAccumulator`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/accumulator/AccumulatorRuntime.java#L211-L248) von rekursiver auf iterative Pre-/Post-Order-Traversierung (Immunität gegen `StackOverflowError` bei tiefen XML-Bäumen) sowie Ersetzen der geboxten `Map<Integer, Sequence>`-Tabellen in [`AccumulatorValues`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/AccumulatorValues.java#L17-L20) durch dichte, primitive `Sequence[]`-Arrays**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Stack-Sicherheit auf tiefen Dokumenten:** Ein XML-Dokument mit Tiefe 10 000 darf bei `accumulator-before()` / `accumulator-after()` keinen `StackOverflowError` auslösen.
2. **Zero-Boxing-Speichermodell:** `FlatNodeStore` und `MemorySegmentNodeStore` vergeben dichte Knoten-IDs in `[0, nodeCount - 1]`. Das Speichern von Akkumulatorwerten pro Knoten darf weder `Integer`-Boxen noch `HashMap.Node`-Objekte erzeugen — direkte `Sequence[nodeCount]`-Arrays sind ~5× speichersparender und $O(1)$ ohne Hash-Lookup.
3. **Exakte XSLT-3.0-§19.1-Semantik:**
   - Pre-descent (`phase="start"`) wird vor dem Abstieg in die Kinder ausgewertet und unter `before` gespeichert; Post-descent (`phase="end"`) nach dem Abschluss aller Kinder unter `after`.
   - Attribut- und Namespace-Knoten werden nicht besucht; Fehler- und Temporary-Output-State-Handling (`enterTemporaryOutputState` / `exitTemporaryOutputState`, `currentlyEvaluatingPostDescentAccumulator` für `XTDE3400` / `XTDE0640`) bleiben 100 % unverändert!
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `accumulator` und `copy-of`/`snapshot` mit Akkumulatoren) muss grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF6`, `MEDIUM-STAB1`)

1. **[`AccumulatorRuntime.traverseAccumulator`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/accumulator/AccumulatorRuntime.java#L211-L248):**
   - Rekursiver Abstieg über `traverseAccumulator(controller, store, child, ...)` (`#L230`) sprengt bei tief verschachtelten XML-Bäumen den JVM-Thread-Stack (`StackOverflowError`).
   - Ruft zweimal pro Knoten das statische `TransformRuntime.enterTemporaryOutputState()` / `exitTemporaryOutputState()` auf (jedes Mal `ScopedValue`-Lookup auf `Controller.CURRENT`), obwohl `controller` bereits als Parameter vorhanden ist.
   - Berechnet `System.identityHashCode(def) + "#" + def.qnameKey()` (`#L236`) mit `String`-Konkatenation auf **jedem einzelnen Knoten** statt einmalig vor der Traversierung!
2. **[`AccumulatorValues.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/AccumulatorValues.java#L17-L20):**
   - `public record AccumulatorValues(Map<Integer, Sequence> before, Map<Integer, Sequence> after)` legt zwei `HashMap<Integer, Sequence>` an und boxt für jeden Knoten im Dokument zwei `Integer`-Einträge + zwei `HashMap.Node`-Instanzen ($2N$ Einträge pro Akkumulator pro Dokument!).

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 67.1: Dichte `Sequence[]`-Arrays in `AccumulatorValues` & iterative Traversierung in `AccumulatorRuntime` (`HIGH-PERF6`, `MEDIUM-STAB1`)
1. **Refactor [`AccumulatorValues.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/AccumulatorValues.java):**
   - Ersetze `Map<Integer, Sequence> before` / `after` durch dichte `Sequence[] before` / `Sequence[] after` (dimensioniert auf `store.nodeCount()` — oder mit sauberer API `getBefore(int nodeId)`, `setBefore(int nodeId, Sequence val)`, `getAfter(int nodeId)`, `setAfter(int nodeId, Sequence val)`, `size()`, ggf. dynamischem Wachstum falls ein Aufrufer ohne `nodeCount` instanziiert).
   - Aktualisiere alle Aufrufer (`AccumulatorRuntime`, `NodeCopyAndSnapshotFunctions.propagateAccumulators`, `CopyRuntime` etc.) direkt ohne Legacy-Shims.
   - Achte auf virtuellen Namespace-Knoten / synthetische IDs (`nodeId < 0 || nodeId >= before.length` → `null`, kein `ArrayIndexOutOfBoundsException`!).
2. **Iterative Traversierung in [`AccumulatorRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/accumulator/AccumulatorRuntime.java#L211-L248):**
   - Ersetze die Rekursion durch eine explizite iterative Pre-/Post-Order-Schleife mit primitivem `int[] nodeStack` + `int[] nextChildStack` (wachsend bei Bedarf, Startgröße 64):
     1. Bei Eintritt in `node`: `evaluateStartTag` → `values.setBefore(node, current)`, ersten Kindknoten (`store.getFirstChild(node)`) prüfen.
     2. Falls Kinder vorhanden: push `(node, firstChild)` bzw. iteriere Geschwister über `getNextSibling`; wenn kein weiteres Kind übrig ist, pop `node` und führe `evaluateEndTag` → `values.setAfter(node, current)` aus.
   - Berechne `String postDescentKey = System.identityHashCode(def) + "#" + def.qnameKey();` **einmalig** vor der Schleife (0 String-Allokationen pro Knoten!).
   - Nutze `controller.enterTemporaryOutputState()` / `controller.exitTemporaryOutputState()` direkt statt `TransformRuntime.*` (mit Null-Check-Fallback falls `controller == null`).
3. **Tests & Verifikation:**
   - Ergänze Tests in `AccumulatorTest` / `AccumulatorRuntimeTest`:
     - Tiefer Baum (Tiefe 10 000 verschachtelte Elemente) mit `phase="start"` und `phase="end"` Akkumulator-Regeln: läuft ohne `StackOverflowError` durch und liefert exakte `accumulator-before()` / `accumulator-after()`-Werte auf Tiefe 10 000 sowie am Root.
     - Verify `accumulator-before`/`accumulator-after` nach `fn:copy-of()` und `fn:snapshot()` weiterhin exakt funktionieren.
     - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="accumulator"`
     - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): make accumulator traversal iterative and back AccumulatorValues with dense Sequence arrays`

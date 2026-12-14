# Session Context: Phase 68 – $O(N)$ Iterative Subtree-Kopien ohne `getInScopeNamespaces`-Bloat (`HIGH-PERF7`, `MEDIUM-STAB2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 68** der Dagny-Architektur-Roadmap: **Eliminierung des $O(N \cdot D)$-`getInScopeNamespaces`-Walks, des $O(N \cdot K)$-Namespace-Tabellen-Bloats, der `Map<Integer, Integer>`-Allokationen und der ungeschützten Rekursion (`StackOverflowError`) in [`RuntimeCopyAndAttributeHelper.serializeNodeSubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeCopyAndAttributeHelper.java#L351-L435), [`CopyNodeStoreHelper.copyNodeToBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CopyNodeStoreHelper.java#L38-L206) und [`NodeCopyAndSnapshotFunctions`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L94-L430)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Strikte $O(N)$-Zeit- und Speicherkomplexität für `xsl:copy-of`, `fn:copy-of()` und `fn:snapshot()`:**
   - `getInScopeNamespaces(rootId)` darf **höchstens einmalig** am Subtree-Root aufgerufen werden!
   - Für alle Nachkommen-Elemente dürfen nur deren **lokal deklarierte** Namespaces aus dem `NodeStore` kopiert/emittiert werden (über eine neue zero-alloc `NodeStore`-Methode `forEachDeclaredNamespace(int elemId, BiConsumer<String, String>)` bzw. `hasDeclaredNamespaces(int elemId)` — $O(1)$ und 0 `HashMap`-Allokationen für Elemente ohne eigene `xmlns`-Deklarationen!).
2. **Iterative Traversierung statt JVM-Stack-Rekursion:** Weder `xsl:copy-of` noch `fn:copy-of()` noch `fn:snapshot()` dürfen bei einem 10 000 Ebenen tiefen XML-Dokument einen `StackOverflowError` werfen.
3. **Exakte XSLT-3.0-Namespace-Semantik (`copy-namespaces="yes"` vs. `"no"`, `inherit-namespaces`):**
   - Bei `copy-namespaces="yes"`: Der kopierte Subtree-Root erbt alle in-scope Namespaces; Nachkommen fügen nur ihre lokal deklarierten Bindings hinzu (inkl. Re-Bindings und Undeclarations `xmlns=""` / XML 1.1 `xmlns:p=""`!).
   - Bei `copy-namespaces="no"`: Nur die für Elementnamen, Attributnamen (und ggf. QName-Verwendungen) tatsächlich benötigten Namespaces des jeweiligen Elements werden emittiert — exakt wie bisher.
   - Achte auf `undeclareMissingNamespaces` am Root bei `!inheritFromParent` in `RuntimeCopyAndAttributeHelper`.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `copy-of`, `copy`, `snapshot`, `namespace`, `accumulator`) muss nach jedem Teilschritt grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF7`, `MEDIUM-STAB2`)

1. **$O(N \cdot D)$ `getInScopeNamespaces` + $O(N \cdot K)$ Namespace-Bloat auf jedem kopierten Element:**
   - [`FlatNodeStore.getInScopeNamespaces`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L583-L610) traversiert bei jedem Aufruf die gesamte Vorfahrenkette `while (curr != NULL_NODE)` und allokiert eine neue `HashMap<String, String>`.
   - [`RuntimeCopyAndAttributeHelper.serializeNodeSubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeCopyAndAttributeHelper.java#L375) ruft `store.getInScopeNamespaces(nodeId)` auf **jedem einzelnen Kindelement** auf und emittiert alle geerbten Namespaces jedes Mal erneut an den `XmlSerializer`.
   - [`CopyNodeStoreHelper.copyNodeToBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CopyNodeStoreHelper.java#L142-L148) und [`NodeCopyAndSnapshotFunctions.copySubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L245-L250) (sowie `copyElementSubtree`) rufen ebenfalls `src.getInScopeNamespaces(...)` auf jedem Kindelement auf und blähen dadurch die `nsDecl*`-Arrays des kopierten `FlatNodeStore` mit $N \times K$ komplett redundanten Namespace-Deklarationen auf!
2. **Ungeschützte Baum-Rekursion (`StackOverflowError`):**
   - [`RuntimeCopyAndAttributeHelper.serializeNodeSubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeCopyAndAttributeHelper.java#L413), [`CopyNodeStoreHelper.copyNodeToBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CopyNodeStoreHelper.java#L174) und [`NodeCopyAndSnapshotFunctions.copySubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L259) (`#L259`, `#L370`, `#L387`, `#L425`) rekurrieren ungeschützt über die XML-Baumtiefe.
3. **Unnötige `HashMap<Integer, Integer> nodeMap`-Allokation:**
   - [`NodeCopyAndSnapshotFunctions.deepCopyNode`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L100) und [`snapshotNode`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L193) legen immer `new HashMap<Integer, Integer>()` für `propagateAccumulators` an — selbst wenn im aktuellen `Controller` gar keine Akkumulatoren für `src` existieren!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 68.1: `NodeStore.forEachDeclaredNamespace` & iterative $O(N)$-Serialisierung in `RuntimeCopyAndAttributeHelper` (`HIGH-PERF7`)
1. **Direkter Zugriff auf lokal deklarierte Namespaces in [`NodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NodeStore.java#L141-L158):**
   - Ergänze auf `NodeStore`:
     - `default boolean hasDeclaredNamespaces(int elemId) { return false; }`
     - `default void forEachDeclaredNamespace(int elemId, BiConsumer<String, String> consumer) {}`
   - Implementiere beide Methoden direkt und allokationsfrei in [`FlatNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java#L561-L610) (über `nsDeclStart[elemId]` / `nsDeclCount[elemId]`) und [`MemorySegmentNodeStore`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) (über die Off-Heap-NS-Arrays).
   - Prüfe, ob `forEachDeclaredNamespace` für beide Stores exakt dieselbe Reihenfolge und Null-zu-`""`-Normalisierung wie `getInScopeNamespaces` liefert.
2. **Iterative $O(N)$-Umstellung von [`RuntimeCopyAndAttributeHelper.serializeNodeSubtree`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/RuntimeCopyAndAttributeHelper.java#L351-L435):**
   - Ersetze die Rekursion durch eine iterative Traversierung mit explizitem `int[]`-Stack (Element-ID + nächster Kindknoten bzw. End-Element-Marker).
   - Bei `copyNamespaces == true`:
     - Nur am kopierten **Root-Element** (`topLevel == true`) wird `store.getInScopeNamespaces(nodeId)` abgefragt und emittiert (inkl. `undeclareMissingNamespaces` bei `!inheritFromParent`).
     - Für alle **Nachkommen-Elemente** wird **nur** `store.forEachDeclaredNamespace(nodeId, ...)` aufgerufen (mit `if (!"xml".equals(p)) serializer.namespace(p, u)`).
   - Bei `copyNamespaces == false`: Vermeide `getInScopeNamespaces` wann immer `elemUri` bereits nicht-leer ist (nur für den seltenen Fall `elemUri == "" && prefix != ""` genügt `store.lookupNamespaceUri(nodeId, prefix)`).
3. **Commit:** `perf(runtime): make xsl:copy-of subtree serialization iterative and O(N) via declared namespaces`

### Schritt 68.2: Iterative $O(N)$-Kopien & lazy `nodeMap` in `CopyNodeStoreHelper` & `NodeCopyAndSnapshotFunctions` (`HIGH-PERF7`, `MEDIUM-STAB2`)
1. **Iterative $O(N)$-Umstellung von [`CopyNodeStoreHelper.copyNodeToBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/CopyNodeStoreHelper.java#L38-L206):**
   - Ersetze die Rekursion durch eine iterative Traversierung (`int[]`-Stack).
   - Verwende für Nachkommen-Elemente `src.forEachDeclaredNamespace(nodeId, (p, u) -> dst.addNamespaceDeclaration(elemId, p, u))` statt `getInScopeNamespaces(nodeId)` (bei `copyNamespaces == true`; beim Root-Element einer `createRootlessElementStore`-Kopie bleibt einmalig `getInScopeNamespaces(elemNodeId)` erhalten!).
   - Nutze `FlatNodeStoreBuilder.addNamespaceDeclaration(elemId, pCode, uCode)` direkt über `NamePool`-Codes, wenn `src.getNamePool() == dst.getNamePool()`.
2. **Iterative $O(N)$-Umstellung & lazy `nodeMap` in [`NodeCopyAndSnapshotFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodeCopyAndSnapshotFunctions.java#L94-L430):**
   - Ersetze `copyChildren` / `copyElementSubtree` / `copySubtree` durch eine gemeinsame iterative Routine (bzw. delegiere an `CopyNodeStoreHelper`, um Duplizierung abzubauen!).
   - Allokiere `nodeMap` in `deepCopyNode` und `snapshotNode` **nur dann**, wenn `ctrl != null && ctrl.hasAccumulatorValues(src)` (sonst `nodeMap = null` → 0 `HashMap<Integer, Integer>`-Allokationen und 0 `Integer`-Boxing bei Standard-Kopien ohne Akkumulatoren!).
3. **Tests & Verifikation:**
   - Ergänze Tests in `CopyOfTest` / `SnapshotTest` (oder neuem `DeepCopyIterativeTest`):
     - Tiefer Baum (Tiefe 10 000 verschachtelte Elemente mit Namespaces auf Root & Zwischenebenen, inkl. Re-Binding und `xmlns=""`-Undeclaration): `xsl:copy-of`, `fn:copy-of()` und `fn:snapshot()` laufen ohne `StackOverflowError` durch, erhalten alle in-scope Namespaces exakt korrekt, und die kopierten `FlatNodeStore`s enthalten **keine** $O(N \cdot K)$ redundanten Namespace-Deklarationen.
     - `copy-namespaces="no"` mit Default-Namespace und Prefix-Namespace bleibt exakt spezifikationskonform.
     - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="copy-of"`
     - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="snapshot"`
     - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): make NodeStore subtree copy and fn:snapshot iterative, O(N), and lazy-mapped`

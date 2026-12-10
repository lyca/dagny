# Session Context: Phase 55 – Lazy $O(1)$ Dokument-Index für `xsl:key` & `fn:id` (`HIGH-P7`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 55** der Dagny-Architektur-Roadmap: **Ablösung des vollständigen, rekursiven $O(N)$-Dokumentbaum-Scans bei jedem `fn:key()`- und `fn:id()`-Aufruf in [`KeyRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java) durch einen lazy aufgebauten, iterativen $O(1)$-Dokument-Hash-Index pro `(Controller, NodeStore, keyName)` auf Basis von `XdmKeyIndex` aus Phase 54**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Echte $O(1)$-Key-Lookups (Muenchian Grouping & Joins):** Jeder `(NodeStore, keyName)`-Index darf pro Dokument und Transformation **höchstens einmal** aufgebaut werden; alle nachfolgenden `fn:key()`-Aufrufe bedienen sich in $O(1)$ aus dem Index (bei 3-Argument-`key($name, $val, $top)` über den Dokument-Index plus Subtree-Range-Filter `subtreeStart <= nodeId <= subtreeEnd` in $O(\log K)$ / direkt via `NodeStore.getSubtreeEnd(topNode)`!).
2. **Kein `StackOverflowError` & kein $O(M)$-`List.contains`:** Der Index-Aufbau nutzt eine rein iterative Dokument-Order-Schleife (keine Rekursion über `collectKeyMatches`/`collectIdMatches`), garantiert Knoten in strikter Dokumentreihenfolge und ohne Duplikate (primitiver `int[]` / `IntList` pro Bucket statt `ArrayList<Integer>` + `.contains()`).
3. **Keine globalen Leaks & korrekte Isolation:** Indizes leben streng am `Controller` (pro Transformation, über `IdentityHashMap<NodeStore, ...>`) und werden bei `Controller.reset()` vollständig freigegeben — niemals am langlebigen `NodeStore` oder `Templates` cachen!
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befund (`HIGH-P7`)

- In [`KeyRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L259-L359) existiert **überhaupt kein Index**:
  - Jeder einzelne `key('k', $val)`-Aufruf ruft [`collectKeyMatches`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L301-L316) auf, das **rekursiv** alle Knoten, Attribute und ggf. Namespaces des gesamten Dokuments abläuft und für jeden Knoten `def.matches(...)` + `def.evaluateUse(...)` neu auswertet.
  - Zeilen `#L340,L349` prüfen Duplikate via `if (!matchedNodes.contains(node))` auf einer `ArrayList<Integer>` ($O(M)$ pro Treffer!).
  - Auch [`lookupId`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L365-L410) durchläuft bei jedem Aufruf rekursiv das gesamte Dokument.
- **Weitere Bereinigungen in [`KeyRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java):**
  - `#L101-L122`: 3 tote No-Op-Methoden (`registerStylesheetKeys`, `unregisterStylesheet`, `clearAll`) entfernen.
  - `#L193`: `new DynamicError("XPTY0004", ...)` auf `TypeError` korrigieren.
  - `#L292`: `DoeStringValue` in `toKeyItem` berücksichtigen (konsistent zu `XdmKeyIndex`).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 55.1: Lazy, iterativer `KeyIndex` pro `(Controller, NodeStore, keyName)` (`HIGH-P7`, Teil 1)
1. **Neue Package-Private-Klasse `DocumentKeyIndex` (<= 300 LOC) in `de.lyca.dagny.runtime.key`:**
   - Nutzt den kanonischen `XdmKeyIndex<IntBucket>` aus Phase 54 (`nanEqualsNan = false` gemäß XSLT 3.0 §16.3.2: `NaN` matcht in `fn:key()` niemals!).
   - Unterstützt sowohl einfache (`composite="no"`) als auch zusammengesetzte (`composite="yes"`) Schlüssel, mehrere `xsl:key`-Deklarationen mit demselben Namen (inkl. gemischter/unterschiedlicher Collations, falls vorhanden, bzw. sauberem Index pro `(resolvedKeyName, collation)`), sowie XSLT-1.0-`backwards-compatible`-Modus (`NumericOperations.isBackwardsCompatible()`).
   - **Iterativer Dokument-Order-Aufbau:** Traversiert den Baum iterativ (da `FlatNodeStore` / `MemorySegmentNodeStore` Knoten in Dokumentreihenfolge `0 .. nodeCount - 1` bzw. über expliziten Pre-Order-Stack speichern — kein Rekursionsstack!) inkl. Attributen und (nur wenn `mayMatchNamespace(matchingDefs)` wahr ist) virtuellen Namespace-Knoten.
   - Speichert Treffer pro Schlüssel-Bucket in einem primitiven wachsenden `int[]` (da der Dokument-Scan streng monoton in Dokumentreihenfolge läuft, reicht ein $O(1)$-Check `lastNodeId != nodeId` zur Deduplizierung — kein `List.contains()`!).
   - **Subtree-Filterung für 3-Argument-`key($name, $val, $top)`:** Nutzt denselben Dokument-Index (aufgebaut ab Document-Root) und filtert die Treffer-`int[]` in $O(K)$ (bzw. per binärer Suche $O(\log K)$!) auf den Teilbaum des `$top`-Knotens (`nodeId == topNode || (nodeId >= topNode && nodeId <= store.getSubtreeEnd(topNode))`, inkl. Attribut-/Namespace-Parent-Prüfung falls nötig).
   - Bei mehreren Suchschlüsseln (`key('k', ($a, $b))`) oder mehreren `xsl:key`-Definitionen mit gleichem Namen: Merge der sortierten `int[]`-Ergebnisse in Dokumentreihenfolge ohne Duplikate.
2. **Lifecycle & Zirkelabhängigkeit (`XTDE0640`):**
   - Speichere den Cache am [`Controller`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) (z. B. `IdentityHashMap<NodeStore, Map<String, DocumentKeyIndex>>`, geleert in `Controller.reset()`).
   - Bewahre den bestehenden `XTDE0640`-Zyklusschutz (`startEvaluatingKey` / `finishEvaluatingKey`), sodass zyklische Key-Definitionen weiterhin sofort `XTDE0640` werfen und niemals einen halbfertigen Index cachen!
   - Achte bei dynamischen Paket-Wechseln (`currentPackageStylesheet()`) auf den paket-qualifizierten Cache-Schlüssel `(activePkg, resolvedKeyName, bcMode)`.
3. **Bereinigung & Tests:**
   - Entferne `registerStylesheetKeys`, `unregisterStylesheet`, `clearAll` (`#L101-L122`), korrigiere `#L193` auf `TypeError` und decke `DoeStringValue` ab.
   - Schreibe einen Skalierungstest: `10.000` Elemente im Dokument × `10.000` `key()`-Lookups (Join / Muenchian Grouping) → muss in < 1 Sekunde abschließen (vorher: Minuten!).
   - Schreibe einen Tiefen-Test (verschachtelte Elemente Tiefe `3.000` ohne `StackOverflowError`), einen 3-Argument-`key($name, $val, $top)`-Subtree-Test, einen `composite="yes"`-Test, einen `NaN`-Nicht-Match-Test und einen `XTDE0640`-Zyklus-Test.
4. **Commit:** `perf(runtime): build lazy iterative hash index per document for xsl:key lookups`

### Schritt 55.2: Lazy, iterativer ID-/IDREF-Index für `fn:id`, `fn:idref` & `fn:element-with-id` (`HIGH-P7`, Teil 2)
1. **Iterativer Lazy-ID-Index in `DocumentIdIndex` (<= 200 LOC):**
   - Baue pro `(Controller, NodeStore)` beim ersten Aufruf von `fn:id()`, `fn:idref()` oder `fn:element-with-id()` einmalig iterativ eine `Map<String, int[]>` (ID → Element-IDs in Dokumentreihenfolge; IDREF → Attribut-/Element-IDs) auf, statt das gesamte Dokument bei jedem Aufruf rekursiv neu zu scannen ([`KeyRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/KeyRuntime.java#L365-L450)).
   - Berücksichtige 2-Argument-`$top`-Filterung über Subtree-Bounds analog zu `DocumentKeyIndex`.
2. **Verifikation & Commit:**
   - Schreibe einen Skalierungstest für `10.000` `fn:id()`-Lookups auf einem Dokument mit `10.000` `xml:id`-Elementen.
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="key"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="id"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): add lazy iterative ID/IDREF document index for fn:id and fn:idref`

# Session Context: Phase 61 – `DocumentKeyIndex`/`. `-Namespace-Matching, `xml:id`-Konformität & `NodeSequence.ofCanonical` (`MEDIUM-SPEC1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 61** der Dagny-Architektur-Roadmap: **Behebung der subtilen Edge-Cases aus Phase 55 in [`DocumentKeyIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L210-L243), [`DocumentIdIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java#L70-L101) und [`IntBucket`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/IntBucket.java#L64-L88) sowie Einführung von [`NodeSequence.ofCanonical`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L49-L51) für garantiert dokumentgeordnete Key-/ID-Treffer**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Spezifikationstreue vor Heuristik:**
   - XSLT 3.0 §5.5.2 (Selection Patterns): Das Pattern `.` (und `.[...]`, `(... | .)`) matcht **alle** Knotentypen inklusive Namespace-Knoten; `xsl:key` darf Namespace-Knoten in diesem Fall nicht über eine zu enge String-Heuristik (`m.contains("namespace")`) überspringen.
   - F&O 3.1 §14.7.1 (`fn:id` / `fn:element-with-id`): Ohne DTD- oder Schema-Typinformation haben ausschließlich `xml:id`-Attribute (Namespace `http://www.w3.org/XML/1998/namespace`, lokaler Name `id`) die `is-id`-Eigenschaft — nicht beliebige unqualifizierte `id="..."`-Attribute! Prüfe bestehende Unit-/W3C-/QT3-Tests sorgfältig auf implizite Erwartungen.
2. **Zero-Re-Sort für kanonische Index-Ergebnisse:** `IntBucket` garantiert streng aufsteigende, deduplizierte Document Order. Nachgelagerte XPath-Schritte (`key('k', $v)/foo`) dürfen solche Ergebnisse nicht unnötig als `canonical == false` erneut sortieren/deduplizieren.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `key`, `id`, `idref`, `element-with-id` und QT3 `fn-id*`) muss grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-SPEC1`)

1. **Kanonische `NodeSequence`-Markierung geht bei `key()`/`id()` verloren:**
   - [`NodeSequence.of(NodeStore, int[], int)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L49-L51) setzt `canonical = (count <= 1)`.
   - [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L211), [`IntBucket.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/IntBucket.java#L64) (`#L64`, `#L67`, `#L85`, `#L88`) und [`DocumentIdIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java#L70) liefern aber bereits streng monoton sortierte und deduplizierte `int[]`-Arrays. Durch `canonical == false` für `count > 1` lösen nachfolgende XPath-Ausdrücke unnötige Sortier-/Deduplizierungsläufe aus.
   - Beachte dabei auch das Ownership-Detail: `bucket.rawIds()` gibt das interne wachsende Array eines `IntBucket` zurück — da `DocumentKeyIndex` vor dem Publizieren vollständig aufgebaut wird und `NodeSequence` sein `nodeIds`-Array nie mutiert, ist das Read-Only-Sharing sicher, sollte aber im Javadoc von `NodeSequence.ofCanonical` explizit dokumentiert werden.
2. **`DocumentKeyIndex.mayMatchNamespace()` verpasst `.`-Selection-Patterns:**
   - [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L235-L243) prüft ausschließlich `m.contains("namespace")`.
   - Ein `<xsl:key name="k" match="." use="name()"/>` oder `match=".[self::namespace-node() or true()]"` bzw. `match=".[local-name() = 'x']"` enthält nicht zwingend den Substring `"namespace"`, matcht laut XSLT 3.0 §5.5.2 aber auch Namespace-Knoten.
3. **`DocumentIdIndex` indiziert ohne DTD jedes unqualifizierte `id`-Attribut:**
   - [`DocumentIdIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java#L96-L101):
     ```java
     boolean isId = hasDtd
             ? (dtd.isIdAttribute(nodeId)
                     || (idLocalCode >= 0
                             && store.getLocalNameCode(nodeId) == idLocalCode
                             && store.getUriCode(nodeId) == xmlUriCode))
             : (store.getLocalNameCode(nodeId) == idLocalCode);
     ```
   - Im `hasDtd == false`-Zweig fehlt die Prüfung `&& store.getUriCode(nodeId) == xmlUriCode` (und sogar die Prüfung `idLocalCode >= 0`, die nur durch Zeile 86 abgefangen wird). Damit findet `fn:id('foo')` fälschlicherweise `<div id="foo"/>` oder `<div ns:id="foo"/>` auch ohne DTD!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 61.1: `NodeSequence.ofCanonical(...)` & `.`-Pattern-Namespace-Indizierung (`MEDIUM-SPEC1`)
1. **Kanonische Factory in [`NodeSequence.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NodeSequence.java#L49-L55):**
   - Ergänze `public static NodeSequence ofCanonical(NodeStore nodeStore, int[] nodeIds, int count)` mit `canonical = true` (klar dokumentierter Vertrag: `nodeIds[0..count-1]` muss streng aufsteigend in Document Order, dedupliziert und unveränderlich sein).
   - Stelle [`DocumentKeyIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L211), [`IntBucket`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/IntBucket.java#L64-L88) und [`DocumentIdIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java#L70) auf `NodeSequence.ofCanonical(...)` um.
2. **Korrekte Namespace-Erkennung in [`DocumentKeyIndex.mayMatchNamespace`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L235-L243):**
   - Erkenne neben `"namespace"` auch XSLT-3.0-Selection-Patterns mit führendem/alleinstehendem `.` (z. B. `.`, `.[...]`, `( . | ... )`) oder einem `KeyDefinition`-Flag aus dem Pattern-Compiler (`mayMatchNamespaceNode` am Compile-Time-Pattern-AST, sauberer als String-Heuristik!).
   - Prüfe, ob `KeyDefinition` (in `de.lyca.dagny.runtime.transform.KeyDefinition`) sauber um ein boolean-Flag oder eine exakte AST-Analyse beim Kompilieren erweitert werden kann — bevorzugt gegenüber Regex/String-Heuristiken!
3. **Tests & Commit:**
   - Unit-Tests in `KeyRuntimeIndexTest` & `KeyTest`:
     - `key()` mit Multi-Hit liefert `NodeSequence.isCanonical() == true`.
     - `<xsl:key name="ns" match="." use="local-name()"/>` findet auch Namespace-Knoten im Dokument (sowohl im 2-Arg- als auch im 3-Arg-`$top`-Lookup).
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): mark key/id NodeSequence results canonical and index namespace nodes for dot patterns`

### Schritt 61.2: Spezifikationskonforme `xml:id`-Prüfung in `DocumentIdIndex` (`MEDIUM-SPEC1`)
1. **Prüfung & Bereinigung in [`DocumentIdIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentIdIndex.java#L82-L120):**
   - Ändere die `isId`-Prüfung auf F&O-3.1-konforme Semantik:
     - Mit DTD: `dtd.isIdAttribute(nodeId)` ODER `xml:id` (`localName == "id" && uri == NamePool.NS_XML`).
     - Ohne DTD: **nur** `xml:id` (`idLocalCode >= 0 && xmlUriCode >= 0 && store.getLocalNameCode(nodeId) == idLocalCode && store.getUriCode(nodeId) == xmlUriCode`).
   - Führe die volle W3C- und QT3-Suite aus (`./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="id"` sowie `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-id"` und `./scripts/gradle_compact.py check`):
     - Prüfe, ob dabei bestehende Unit-Tests (z. B. handgeschriebene Tests ohne DTD, die fälschlich `<a id="x"/>` erwarteten) oder W3C-/QT3-Tests betroffen sind.
     - Passe fehlerhafte interne Unit-Tests auf `xml:id` bzw. DTD-`<!ATTLIST ... id ID #IMPLIED>` an; dokumentiere evtl. neue W3C-/QT3-Progressionen (keine Regressionen zulassen!).
2. **Tests & Commit:**
   - Ergänze einen expliziten Konformitätstest in `KeyRuntimeIndexTest`: Dokument ohne DTD mit `<root><a id="x"/><b xml:id="y"/><c xmlns:p="urn:t" p:id="z"/></root>` → `fn:id('x')` leer, `fn:id('z')` leer, `fn:id('y')` liefert `<b>`.
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): restrict DTD-less fn:id matching in DocumentIdIndex strictly to xml:id`

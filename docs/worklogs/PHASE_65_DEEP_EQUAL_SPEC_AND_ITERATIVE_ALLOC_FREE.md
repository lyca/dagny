# Session Context: Phase 65 – Spezifikationskonformes, iteratives & allokationsarmes `fn:deep-equal` (`MEDIUM-SPEC4`, `MEDIUM-PERF1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 65** der Dagny-Architektur-Roadmap: **Behebung des fehlenden Präfix-Vergleichs für Namespace-Knoten (F&O 3.1 §15.3.1), Eliminierung der per-Element `HashMap`-Allokationen und String-Konkatenationen sowie Umstellung von rekursiver auf iterative Baumtraversierung in [`HigherOrderFunctions.nodeDeepEqual`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L369-L449)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Exakte F&O-3.1-§15.3.1-Konformität:**
   - Namespace-Knoten sind genau dann `deep-equal`, wenn sowohl ihre **Knotennamen (Präfixe)** (inkl. Default-Namespace `""` vs. benanntem Präfix) als auch ihre **String-Werte (URIs)** unter der gewählten Collation übereinstimmen!
   - Dokument-, Element-, Attribut-, Text-, Kommentar- und PI-Semantik (inkl. Ignorieren von Kommentaren/PIs als Kinder von Dokument/Element, Nicht-Verschmelzen getrennter Textknoten, Ignorieren von Leer-Textknoten falls vorhanden, Reihenfolgeunabhängigkeit von Attributen) bleibt 100 % spezifikationskonform.
2. **Zero-Allocation im häufigen Fall & Stack-Sicherheit:**
   - Elemente ohne Attribute (oder mit 1 Attribut) dürfen **0 `HashMap`s** und **0 `"{" + uri + "}" + local`-Strings** allokieren.
   - Auch tief verschachtelte XML-Dokumente (z. B. Tiefe 15 000) dürfen beim `fn:deep-equal`-Vergleich keinen `StackOverflowError` auslösen.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. QT3 `fn-deep-equal`) muss grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-SPEC4`, `MEDIUM-PERF1`)

1. **`MEDIUM-SPEC4` (Fehlender Präfix-Vergleich bei Namespace-Knoten in `fn:deep-equal`):**
   - [`HigherOrderFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L430-L432):
     ```java
     default -> {
         return collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
     }
     ```
   - `NodeKind.NAMESPACE` fällt in `default` und vergleicht nur den Namespace-URI (`getRawValue`), **nicht** den Präfix (`getLocalName` / `getNameCode`). Dadurch liefern `deep-equal(ns-a, ns-b)` für `xmlns:a="urn:x"` und `xmlns:b="urn:x"` fälschlicherweise `true` statt `false`!
2. **`MEDIUM-PERF1` (2× `HashMap` + String-Konkatenation pro Element & ungeschützte Rekursion):**
   - [`HigherOrderFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L384-L400) legt für **jedes** Elementpaar (auch bei 0 oder 1 Attribut!) zwei `HashMap<String, String>` an und baut pro Attribut einen `String`-Key `"{" + uri + "}" + local`.
   - [`HigherOrderFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L406) ruft `nodeDeepEqual(...)` rekursiv für jedes Kindelement auf — bei tiefen Dokumenten (> 5 000–10 000 Ebenen) droht `StackOverflowError`.
   - Außerdem: Bei `s1.getNamePool() == s2.getNamePool()` (häufigster Fall innerhalb derselben Transformation) genügt ein einziger `int`-Vergleich der NamePool-Fingerprints (`getFingerprint(code1) == getFingerprint(code2)` bzw. `getLocalNameCode` + `getUriCode`), komplett ohne `String`-Lookup!

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 65.1: Iteratives, allokationsarmes `NodeDeepEqual` mit Namespace-Präfix-Prüfung (`MEDIUM-SPEC4`, `MEDIUM-PERF1`)
1. **Extrahiere kompakten Helper `NodeDeepEqual` (package-private in `de.lyca.dagny.runtime.fn`, `<= 220 LOC`) und delegiere aus [`HigherOrderFunctions.nodeDeepEqual`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L369-L449):**
   - **Expliziter `case NodeKind.NAMESPACE`:**
     - Vergleiche Präfix (`localName` des Namespace-Knotens, z. B. `""` für Default-Namespace vs. `"a"` vs. `"b"`) exakt auf Gleichheit (`Objects.equals(prefix1, prefix2)`) **und** URI (`rawValue`) über `collation.equals(uri1, uri2)` (prüfe, wie virtuelle Namespace-Knoten in `FlatNodeStore`/`MemorySegmentNodeStore` `getLocalName`/`getRawValue` liefern!).
   - **Fast-Path für QName- & Attribut-Vergleich:**
     - Hilfsmethode `sameExpandedName(NodeStore s1, int n1, NodeStore s2, int n2)`: Wenn `s1.getNamePool() == s2.getNamePool()`, vergleiche direkt `s1.getLocalNameCode(n1) == s2.getLocalNameCode(n2) && s1.getUriCode(n1) == s2.getUriCode(n2)` (0 String-Lookups!); sonst Vergleich von `localName` und `uri`.
     - Attribut-Vergleich ohne `HashMap` im häufigen Fall:
       - 0 Attribute auf beiden Seiten (`a1 == -1 && a2 == -1`) → sofort `true`, 0 Allokationen.
       - 1 Attribut auf beiden Seiten → direkter `sameExpandedName` + `collation.equals`, 0 Allokationen.
       - Kleine Attributzahl (z. B. $\le 8$, deckt 99 % aller XML-Elemente ab): Zähle Attribute (`count1 == count2`) und suche direkt per linearem Scan über die Attribut-IDs (`sameExpandedName`) — 0 `HashMap`s, 0 `String`-Keys!
       - Erst bei $> 8$ Attributen: `HashMap` (bei gleichem `NamePool` sogar `IntObjectHashMap` bzw. Long-Key `(uriCode << 32) | localCode`, sonst QName-Record).
   - **Iterative Traversierung:**
     - Nutze einen primitiven `int[]`-Paar-Stack (`int[] stack = new int[32]`, wachsend bei Bedarf, speichert `(c1, c2)`-Paare der verbleibenden Geschwisterknoten) statt Java-Call-Stack-Rekursion → 100 % immun gegen `StackOverflowError` bei beliebig tiefen Bäumen.
2. **Tests & Verifikation:**
   - Ergänze Tests (z. B. `DeepEqualTest`):
     - Namespace-Knoten: `xmlns:a="urn:x"` vs. `xmlns:a="urn:x"` → `true`; `xmlns:a="urn:x"` vs. `xmlns:b="urn:x"` → `false`; `xmlns="urn:x"` vs. `xmlns:a="urn:x"` → `false`; `xmlns:a="urn:x"` vs. `xmlns:a="urn:y"` → `false`.
     - Attribut-Edge-Cases: 0, 1, 5, 20 Attribute in unterschiedlicher Reihenfolge, gleiche lokale Namen in unterschiedlichen Namespaces, verschiedene `NamePool`s, case-insensitive Collation.
     - Tiefer Baum (Tiefe 10 000 verschachtelte Elemente): `fn:deep-equal` läuft ohne `StackOverflowError` durch und erkennt Unterschiede auf Tiefe 10 000.
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-deep-equal"`
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): fix namespace prefix comparison and make fn:deep-equal iterative and allocation-free`

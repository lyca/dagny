# Session Context: Phase 71 – Zero-Sort-Fast-Paths in `PathRuntimeHelper` & kanonisches `AxisNavigator.select` (`MEDIUM-PERF3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 71** der Dagny-Architektur-Roadmap: **Eliminierung unnötiger `Arrays.sort` + Deduplizierungs-Läufe im XPath-Pfad-Hot-Path ([`PathRuntimeHelper.evalUnpredicatedStep`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PathRuntimeHelper.java#L156-L192) und `StepState`) sowie kanonische `NodeSequence.ofCanonical`-Rückgabe in [`AxisNavigator.select`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/AxisNavigator.java#L175-L179)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Mathematisch beweisbare Dokumentordnungs-Fast-Paths (keine riskanten Abkürzungen!):**
   - **Single-Context-Node (`contextCount == 1`):**
     - **Vorwärts-Achsen** (`CHILD`, `ATTRIBUTE`, `DESCENDANT`, `DESCENDANT_OR_SELF`, `FOLLOWING_SIBLING`, `FOLLOWING`, `SELF`, `PARENT`): `AxisNavigator.iterate` liefert die Treffer garantiert **streng aufsteigend** und **duplikatfrei** → direkt `NodeSequence.ofCanonical(store, trimmedOrExact, size)` — **0 Sortierung, 0 Deduplizierung**!
     - **Rückwärts-Achsen** (`PRECEDING_SIBLING`, `PRECEDING`, `ANCESTOR`, `ANCESTOR_OR_SELF`): `AxisNavigator.iterate` liefert die Treffer garantiert **streng absteigend** und **duplikatfrei** → einfaches $O(N)$ In-Place-`reverse(ids, size)` + `NodeSequence.ofCanonical(...)` statt $O(N \log N)$ `Arrays.sort` + Dedup!
     - **`NAMESPACE`-Achse:** Virtuelle Namespace-IDs werden in Dokumentreihenfolge von `iterateNamespaces` geliefert (prüfe gegen `FlatNodeStore.iterateNamespaces` / `MemorySegmentNodeStore.iterateNamespaces`; falls bereits eindeutig & geordnet → `ofCanonical`, sonst `sortAndDeduplicate`).
   - **Multi-Context-Node (`contextCount > 1` auf kanonischer Eingabe `ns.isCanonical()`):**
     - Für `CHILD` und `ATTRIBUTE` auf paarweise nicht-verschachtelten Elementen (z. B. wenn alle Kontextknoten Geschwister sind oder `cIds[c]` garantiert disjunkte Kinder/Attribute haben): Achtung — `CHILD` ist **nur** dann automatisch sortiert, wenn kein Kontextknoten Vorfahre eines anderen Kontextknotens ist (z. B. `//a/b` kann überlappen, wenn `<a><a><b/></a><b/></a>` vorkommt!).
     - Für **`ATTRIBUTE`** ist das Resultat bei kanonischer Eingabe **immer** streng aufsteigend und duplikatfrei (da Attribute eines Elements unmittelbar hinter dem Element-ID-Block liegen und kein Attribut zwei Elemente hat!) — aber nur, solange kein Element-ID-Block über einen Kind-Block hinausgeht: prüfe exakt das `FlatNodeStore`-ID-Layout (Attribute stehen unmittelbar nach dem zugehörigen Element `elemId + 1 .. elemId + attrCount`, also vor allen Kind-Elementen! Da die Elemente streng aufsteigend sind, sind auch deren Attribut-Blöcke streng aufsteigend und paarweise disjunkt!).
     - Für **alle allgemeinen Multi-Context-Fälle**: Ein einfacher Single-Pass-Monotonie-Check beim Einfügen in `IntBuf` (`boolean strictlyAscending = true;` → bei jedem `add(id)`: `if (size > 0 && id <= data[size - 1]) strictlyAscending = false;`, wobei virtuelle Namespace-IDs `strictlyAscending = false` setzen) erkennt **kostenlos in $O(1)$ pro Element**, ob das Ergebnis bereits streng sortiert und duplikatfrei ist! Wenn `strictlyAscending == true` → direkt `NodeSequence.ofCanonical(...)` ohne `Arrays.sort` und ohne zweiten Dedup-Pass!
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. aller XPath-Pfad-, Achsen-, Union- und Prädikat-Tests in W3C und QT3) muss grün bleiben.
3. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-PERF3`)

1. **[`PathRuntimeHelper.evalUnpredicatedStep`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PathRuntimeHelper.java#L166-L177):**
   - Ruft am Ende jedes einzelnen XPath-Pfadschritts (z. B. `a/b/c`, `@*`, `.//item`, `ancestor::*`) bedingungslos `NodeSequence.sortAndDeduplicate(store, buf.data, buf.size)` auf — selbst wenn `contextCount == 1` und das Ergebnis von `AxisNavigator.iterate` bereits streng aufsteigend sortiert und eindeutig ist!
   - `NodeSequence.sortAndDeduplicate` führt jedes Mal `hasVirtualNamespace(...)` + `Arrays.sort(ids, 0, length)` + linearen Deduplizier-Pass aus.
   - Derselbe Overhead tritt auch in `StepState.finish()` (bei prädikatierten Schritten `a/b[@x]`) auf — prüfe dort ebenfalls den Monotonie-Track in `IntBuf`!
2. **[`AxisNavigator.select`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/AxisNavigator.java#L175-L179):**
   - Gibt `NodeSequence.of(store, buffer.toArray(), buffer.size())` zurück, was für `size > 1` `canonical = false` setzt, obwohl alle Vorwärts-Achsen strikt kanonisch sortiert sind (und Rückwärts-Achsen in Reverse-Document-Order geliefert werden — prüfe alle Aufrufer von `AxisNavigator.select`, ob sie Reverse-Order oder Document-Order erwarten!).

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 71.1: Kostenloser Monotonie-Track, Reverse-Fast-Path & `NodeSequence.ofCanonical` in `PathRuntimeHelper` & `AxisNavigator` (`MEDIUM-PERF3`)
1. **Erweitere `IntBuf` in [`PathRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PathRuntimeHelper.java) (und ggf. `StepState`):**
   - Tracke im `IntBuf` mit minimalem Overhead zwei Flags:
     - `boolean strictlyAscending = true;`
     - `boolean hasVirtualNs = false;`
   - In `add(int id)`:
     ```java
     if (NodeStore.isVirtualNamespace(id)) {
         hasVirtualNs = true;
         strictlyAscending = false;
     } else if (size > 0 && id <= data[size - 1]) {
         strictlyAscending = false;
     }
     ```
   - Beim Abschließen (`toNodeSequence(NodeStore store)`):
     - `size == 0` → `Sequence.empty()`
     - `size == 1` → `NodeSequence.ofCanonical(store, data.length == 1 ? data : new int[]{data[0]}, 1)`
     - `strictlyAscending` (`!hasVirtualNs`) → **0 Sortierung, 0 Dedup**: direkt `NodeSequence.ofCanonical(store, data, size)` (bzw. getrimmtes Array falls `data.length` stark überdimensioniert ist)!
     - Für `contextCount == 1` bei Rückwärts-Achsen (`PRECEDING_SIBLING`, `PRECEDING`, `ANCESTOR`, `ANCESTOR_OR_SELF`) ohne virtuelle NS: direkt In-Place-Reverse (`for (int l = 0, r = size - 1; l < r; l++, r--)`) + `NodeSequence.ofCanonical(store, data, size)`!
     - In allen anderen Fällen (z. B. überlappende Vorfahren bei `//a/b` mit Verschachtelung, oder virtuelle Namespace-IDs): reguläres `NodeSequence.sortAndDeduplicate(store, data, size)`.
   - Prüfe `StepState` (prädikatierte Schritte) analog: Auch `a/b[@x = '1']` profitiert direkt vom Monotonie-Track in `IntBuf`!
2. **Prüfe & optimiere [`AxisNavigator.select`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/axis/AxisNavigator.java#L175-L179):**
   - Verifiziere alle Aufrufer von `AxisNavigator.select(...)` per `grep` (insb. ob Rückwärts-Achsen dort absichtlich in Reverse-Order erwartet werden, z. B. für positionelle Prädikate wie `preceding-sibling::*[1]`!).
   - Markiere Vorwärts-Achsen (`CHILD`, `DESCENDANT`, `DESCENDANT_OR_SELF`, `PARENT`, `ATTRIBUTE`, `FOLLOWING_SIBLING`, `FOLLOWING`, `SELF`) in `AxisNavigator.select` über `NodeSequence.ofCanonical(...)` (ohne Reverse-Achsen-Semantik zu brechen!).
3. **Tests & Verifikation:**
   - Ergänze Unit-Tests in `PathRuntimeHelperTest` / `AxisNavigatorTest`:
     - Single-Context-Node Vorwärts-Achse (`CHILD`, `DESCENDANT`, `ATTRIBUTE`) liefert `NodeSequence.isCanonical() == true` mit korrekten IDs.
     - Single-Context-Node Rückwärts-Achse (`ANCESTOR`, `PRECEDING_SIBLING`, `PRECEDING`) liefert dokumentgeordnete, kanonische `NodeSequence`.
     - Verschachtelte Überlappung (`<a><a><b id="1"/></a><b id="2"/></a>` mit `//a/b` und `//a/descendant::b`): korrekte Deduplizierung & strikte Dokumentordnung (`strictlyAscending == false` → Fallback auf `sortAndDeduplicate`).
     - Virtuelle Namespace-Knoten (`namespace::*` auf mehreren Elementen): korrekte Dokumentordnung & Deduplizierung.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): skip sorting and deduplication for monotonic axis results in PathRuntimeHelper and AxisNavigator`

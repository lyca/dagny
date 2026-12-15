# Session Context: Phase 72 – Lineares UCA-Substring-Matching ($O(N^3) \to O(N + M)$) & Lock-freies `ByteList` in `UcaCollationKeyBuilder` (`HIGH-PERF8`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 72** der Dagny-Architektur-Roadmap: **Eliminierung der $O(N^3)$-Brute-Force-Substring-Komplexität in [`UcaCollation`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollation.java#L39-L155) (`contains`, `substringBefore`, `substringAfter`, `indexOf`, `startsWith`, `endsWith`) sowie Ersetzen der JDK-`synchronized` `ByteArrayOutputStream`-Puffer in [`UcaCollationKeyBuilder`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L57) (`#L57`, `#L98`) durch einen ungesynchronisierten primitiven `ByteList`-Puffer**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Exakte W3C F&O 3.1 §5.3.6 / UCA-Konformität:**
   - Alle UCA-Parameter (`strength=1..5`, `alternate=shifted|blanked|non-ignorable`, `maxVariable`, `backwards=yes`, `caseLevel=yes`, `caseFirst`, `numeric=yes`, `normalization=yes`, `reorder`) müssen für `compare`, `contains`, `startsWith`, `endsWith`, `substring-before`, `substring-after` und `indexOf` 100 % spezifikationskonform bleiben!
   - Achte präzise auf **ignorierbare Zeichen** (z. B. diakritische Zeichen bei `strength=primary` oder Satzzeichen/Leerzeichen bei `alternate=shifted` / `blanked`) sowie **Multi-Char-Kontraktionen/Expansionen** (z. B. `"ß"` ↔ `"ss"`, `"ch"` im Tschechischen, kombinierende Akzente `e` + `\u0301` ↔ `é`) und **Numeric-Runs** (`numeric=yes`):
     - `substring-before` liefert den Präfix vor dem **ersten** minimalen Match (`start` minimal), `substring-after` den Suffix nach dem **ersten** minimalen Match (`end` minimal für das erste `start`), `starts-with` prüft Match ab Offset `0`, `ends-with` prüft Match bis Offset `source.length()`!
     - Ein Such-Substring mit ausschließlich ignorierbaren Zeichen (leerer Sort-Key) verhält sich gemäß F&O 3.1 / W3C-Tests (wie `""` bzw. `compare(candidate, substring) == 0`).
2. **Kein $O(N^3)$-DoS mehr:** `fn:contains($s, $needle, $ucaUri)` auf einem 2 000-Zeichen-String muss in wenigen Millisekunden statt 30+ Sekunden durchlaufen.
3. **Keine versteckten JDK-Monitore:** Ersetze `ByteArrayOutputStream` in `UcaCollationKeyBuilder` durch ein unsynchronisiertes `ByteList` (analog zum bereits vorhandenen `IntList`), sodass auch unter hoher Virtual-Thread-Parallelität kein `synchronized`-Overhead in `buildKey` entsteht.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. QT3 `fn-contains`, `fn-starts-with`, `fn-ends-with`, `fn-substring-before`, `fn-substring-after` und W3C `collation`/`uca`) muss grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF8`)

1. **$O(N^3)$ CPU- & Allokations-Explosion in [`UcaCollation.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollation.java#L39-L155):**
   - `contains` (`#L44-L57`), `substringBefore` (`#L98-L111`), `substringAfter` (`#L119-L132`) und `indexOf` (`#L141-L154`) iterieren über **alle $O(N^2)$ Teilstrings** `(start, end)` von `source`, allokieren für jeden Teilstring `source.substring(start, end)` und rufen `compare(candidate, substring)` auf — was jedes Mal **sowohl** `keyBuilder.buildKey(candidate)` ($O(N)$) **als auch** `keyBuilder.buildKey(substring)` ($O(M)$) komplett neu berechnet!
   - Gesamtkomplexität: **$O(N^3)$** Zeit und Speicher! Bei einem 1 000-Zeichen-String werden ~500 000 Teilstrings allokiert und ~1 000 000 UCA-Collation-Keys erzeugt (Algorithmic-Complexity-DoS).
   - `startsWith` (`#L61-L75`) und `endsWith` (`#L78-L92`) laufen aus demselben Grund in **$O(N^2)$**.
2. **`synchronized`-Overhead durch `ByteArrayOutputStream` in [`UcaCollationKeyBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L57):**
   - `l1` (`#L57`) und `out` (`#L98`) nutzen `java.io.ByteArrayOutputStream`, dessen `write(int)`-, `write(byte[], int, int)`- und `toByteArray()`-Methoden im JDK alle `synchronized` sind.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 72.1: Unsynchronisiertes `ByteList` in `UcaCollationKeyBuilder` & Collation-Unit-Zerlegung (`HIGH-PERF8`)
1. **Ersetze `ByteArrayOutputStream` in [`UcaCollationKeyBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L53-L147):**
   - Führe eine kompakte interne `ByteList` (analog `IntList`) mit `write(int)`, `writeBytes(byte[], int, int)`, `size()` und `toByteArray()` ein — 0 `synchronized`-Aufrufe, 0 unnötige Kopien.
2. **Einmalige Collation-Unit-Extraktion für Substring-Matching:**
   - Implementiere in `UcaCollationKeyBuilder` (oder einem package-private Helper `UcaSubstringMatcher`, `<= 250 LOC`) eine Methode zur Zerlegung eines Strings in seine elementaren, nicht-zerlegbaren **Collation-Units** `(int startOffset, int endOffset, byte[] unitKey)` (bzw. bei `backwards=yes` / `numeric=yes` mit exakter Verifikation über den einmalig vorberechneten `targetKey = keyBuilder.buildKey(substring)`):
     - **Primär-Strategie (exakt & linear $O(N + M)$):**
       - Berechne `byte[] targetKey = keyBuilder.buildKey(substring)` **einmalig**!
       - Zerlege `source` und `substring` in einem **einzigen linearen Durchlauf** ($O(N + M)$) in ihre nicht-ignorierbaren Primär-Einheiten (mit jeweiligen Start-/End-Char-Offsets in `source`, inkl. Handhabung von ignorierbaren Zeichen, kombinierenden Markierungen, Kontraktionen und Numeric-Runs).
       - Suche die Primär-Gewichtssequenz von `substring` in der Primär-Gewichtssequenz von `source` (linear / KMP in $O(N + M)$); verifiziere bei Primär-Treffer (insb. für `strength >= 2`, `backwards=yes`, `caseLevel`/`caseFirst`) den exakten Substring-Kandidaten gegen den **bereits vorberechneten** `targetKey` (ohne `targetKey` neu zu berechnen!).
       - Für `startsWith`: Prüfe nur die Spanne am Anfang (`start == 0`), die die gleiche Anzahl nicht-ignorierbarer Primär-Einheiten wie `substring` umfasst (plus evtl. führende/nachlaufende ignorierbare Zeichen) — $O(M)$ statt $O(N^2)$!
       - Für `endsWith`: Analog vom String-Ende rückwärts — $O(M)$ statt $O(N^2)$!
     - Beachte `normalization=yes`: Wenn `Normalizer.normalize(source, NFD)` Längen/Offsets verschiebt, mappe Offsets sauber auf die Original-String-Indizes (oder tracke per-Grapheme-Cluster-Offsets vor der Normalisierung), damit `substringBefore`/`substringAfter`/`indexOf` exakt die Original-Substrings von `source` zurückgeben!
3. **Commit:** `perf(runtime): replace synchronized ByteArrayOutputStream with ByteList in UcaCollationKeyBuilder`

### Schritt 72.2: Umstellung von `UcaCollation` auf lineares Substring-Matching (`HIGH-PERF8`)
1. **Refactor [`UcaCollation.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollation.java#L39-L155):**
   - Delegiere `contains`, `startsWith`, `endsWith`, `substringBefore`, `substringAfter` und `indexOf` an `UcaSubstringMatcher` (einheitlicher Kern `findMatch(source, substring)` liefert `(matchStart, matchEnd)` oder `null`).
2. **Tests & Verifikation:**
   - Ergänze umfassende Korrektheits- und Performance-Tests in `UcaCollationTest`:
     - Alle UCA-Optionen: `strength=primary/secondary/tertiary/quaternary/identical`, `alternate=shifted/blanked`, `backwards=yes`, `numeric=yes`, `caseFirst=upper/lower`, `normalization=yes` (z. B. NFD vs. NFC `e\u0301` vs. `é`), Kontraktionen/Expansionen, ignorierbare Zeichen am Anfang/Ende/in der Mitte.
     - **Performance-/DoS-Regressionstest:** `contains`, `startsWith`, `endsWith`, `substringBefore`, `substringAfter`, `indexOf` auf einem 4 000-Zeichen-String ohne Treffer und mit Treffer am Ende unter UCA-Collation → muss in **< 100 ms** abschließen (bisher > 30 Sekunden!).
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-contains"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-substring-before"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-substring-after"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): eliminate O(N^3) UcaCollation substring matching via linear collation-unit search`

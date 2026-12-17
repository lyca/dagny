# Session Context: Phase 82 – Schwartzian UCA-Sort-Keys & Lazy Level-Puffer in `UcaCollationKeyBuilder` (`PERF-UCA`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 82** der Dagný-Architektur-Roadmap: **Eliminierung der $O(N \log N)$-Neuberechnung von UCA-Collation-Keys in [`NodeSorter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java#L183-L208) (sowie `GroupingRuntime` / `HigherOrderFunctions` / `ArrayHofFunctions`) durch einmalige $O(N)$-Schwartzian-Vorberechnung sowie Lazy-Allokation ungenutzter Collation-Level-Puffer in [`UcaCollationKeyBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L83-L176)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Exakte XSLT-3.0- & XPath-3.1-Sortiersemantik:**
   - Alle Datentypen (`xs:string`, `xs:untypedAtomic`, `xs:anyURI`, gemischte numerische Typen, `NaN`, `empty-least`/`empty-greatest`, `XTDE1030` bei unvergleichbaren Typen, stabile Sortierung bei Gleichstand) müssen 100 % unverändert bleiben!
   - Der vorab berechnete `byte[]`-Collation-Key darf **nur** für stringartige Sort-Keys (`StringValue`, `UntypedAtomicValue`, `AnyUriValue` bzw. `data-type="text"`) verwendet werden, wenn eine nicht-Codepoint-Collation aktiv ist (bei `CodepointCollation` ist direkter `String.compareTo` ohnehin $O(1)$-alloc und schneller als ein `byte[]`!).
   - Achte auf gemischte Schlüsseltypen (z. B. ein Item liefert `xs:string`, ein anderes `xs:integer` → `XTDE1030` muss weiterhin geworfen werden!).
2. **Speicher- und Allokationsdisziplin in `UcaCollationKeyBuilder`:**
   - Bei `strength=primary` (1) oder `strength=secondary` (2) ohne `caseLevel` dürfen `cases`, `l3` und `l4` gar nicht erst allokiert oder befüllt werden!
   - Keine `ThreadLocal`s und keine `synchronized`-Blöcke (`ArchitectureMetricsTest`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, QT3 `fn-sort` / `array-sort`, W3C `sort` / `collation` / `uca`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `Xslt30FeatureBenchmark.dagnyDeepCopyAndUcaSort`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-UCA`)

1. **Messbefunde aus `Xslt30FeatureBenchmark.dagnyDeepCopyAndUcaSort` (200 Elemente, UCA `lang=de;strength=secondary`, `-prof gc`):**
   - Dagný: **9,21 ms** / **4,79 MiB/op**
   - Saxon-HE 12.5: **4,35 ms** / **1,66 MiB/op** (**Dagný ist 2,1× langsamer und allokiert 2,9× mehr Speicher**).
2. **Root Causes im Code:**
   - **[`NodeSorter.java#L186-L208`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java#L186-L208):**
     - `keys[i][k]` speichert den rohen `AtomicItem`-Wert statt des vorberechneten Collation-Keys.
     - Im `Arrays.sort`-Comparator wird auf **jedem einzelnen Vergleich** `XdmOrderComparator.compareOrder(v1, v2, collators[k], "XTDE1030")` → `UcaCollation.compare(s1, s2)` → `keyBuilder.buildKey(s1)` + `keyBuilder.buildKey(s2)` aufgerufen!
     - Bei 200 Elementen sind das ca. `200 × log₂(200) × 2 ≈ 3.000` Aufrufe von `buildKey(...)` statt `200` (**~15× redundante Key-Berechnung** und Allokation!).
     - Dasselbe Muster existiert in [`GroupingRuntime.java#L370`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L370), [`HigherOrderFunctions.java#L154`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L154) und [`ArrayHofFunctions.java#L142`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ArrayHofFunctions.java#L142).
   - **[`UcaCollationKeyBuilder.java#L87-L91`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L87-L91):**
     - Allokiert bei **jedem** `buildKey(raw)`-Aufruf 6 interne Puffer-Objekte (`ByteList l1`, `IntList l2`, `IntList cases`, `IntList l3`, `IntList l4`, `ByteList out`) + `text.substring(i, end)` + `forwardCollator.getCollationElementIterator(...)`, selbst wenn `params.strength == 2` und `params.caseLevel == false` (wobei `cases`, `l3` und `l4` komplett ungenutzt weggeworfen werden!).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 82.1: Schwartzian-Collation-Key-Vorberechnung in `NodeSorter`, `GroupingRuntime` & HOF-Sort (`PERF-UCA`)
1. **[`NodeSorter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java#L140-L215):**
   - Prüfe pro Sort-Key-Spalte `k`, ob `collators[k] != null && !(collators[k] instanceof CodepointCollation)`.
   - Wenn ja: Berechne einmalig in der `O(N)`-Schlüssel-Aufbauschleife für stringartige `AtomicItem`-Werte (`StringValue`, `UntypedAtomicValue`, `AnyUriValue`) den `byte[]`-Key via `collators[k].getCollationKey(v.stringValue())` in einem optionalen `byte[][][] collationKeys`-Array (nur allokiert, wenn mindestens eine Spalte nicht-Codepoint ist!).
   - Im `Arrays.sort`-Comparator: Wenn für Spalte `k` sowohl `collationKeys[i1][k] != null` als auch `collationKeys[i2][k] != null`, vergleiche direkt per `Arrays.compareUnsigned(k1, k2)` (**0 Allokation, ~5 ns statt µs!**); bei gemischten Typen (z. B. `null` auf einer Seite) regulärer Fallback auf `XdmOrderComparator.compareOrder(...)` (erhält `XTDE1030` exakt).
   - Optional: Vermeide `Integer[] indices`-Boxing bei kleinen/mittleren `n` oder prüfe primitive Index-Sortierung (ohne Stabilität zu verlieren).
2. **Übertragung auf [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L340-L385), [`HigherOrderFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L140-L200) & [`ArrayHofFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/ArrayHofFunctions.java#L130-L175):**
   - Wende dieselbe einmalige `byte[]`-Vorberechnung für UCA-/Nicht-Codepoint-Collations beim Sortieren von Gruppen (`xsl:for-each-group` + `xsl:sort`), `fn:sort` und `array:sort` an.
3. **Tests & Commit:**
   - Unit-Tests für gemischte Typen (`XTDE1030`), leere Sequenzen, `descending`, Multi-Key-Sortierung (UCA + Codepoint) und Stabilität bei identischen UCA-Keys (`strength=primary`/`secondary`).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): precompute O(N) collation sort keys in NodeSorter, GroupingRuntime, and HOF sort`

### Schritt 82.2: Lazy Level-Puffer & Schlankeres `buildKey` in `UcaCollationKeyBuilder` (`PERF-UCA`)
1. **[`UcaCollationKeyBuilder.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/UcaCollationKeyBuilder.java#L83-L250):**
   - Allokiere `l2` nur wenn `params.strength >= 2`, `cases` nur wenn `params.caseLevel || params.strength >= 3`, `l3` nur wenn `params.strength >= 3`, `l4` nur wenn `params.strength >= 4`.
   - Bei `params.strength == 1 && !params.caseLevel`: Gib direkt `l1.toByteArray()` zurück ohne eine zweite `ByteList out`-Kopie!
   - Wenn der gesamte Eingabe-String aus einem einzigen Collator-Run besteht (`i == 0 && end == len`), übergib `text` direkt an `processCollatorRun` statt `text.substring(0, len)`.
   - Prüfe `params.normalization`: Vermeide `Normalizer.normalize(raw, Form.NFD)` komplett, wenn `Normalizer.isNormalized(raw, Form.NFD)` bzw. reiner ASCII-String vorliegt (ein schneller ASCII-Scan `c < 0x80` spart bei reinen ASCII-Strings die komplette NFD-Allokation!).
2. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-sort"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*Xslt30FeatureBenchmark\.(dagny|saxon)DeepCopyAndUcaSort"`
   - Commit: `perf(runtime): lazily allocate UCA collation level buffers and add ASCII normalization fast path`

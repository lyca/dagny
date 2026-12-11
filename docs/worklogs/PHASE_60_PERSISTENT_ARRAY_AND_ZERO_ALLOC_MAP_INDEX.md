# Session Context: Phase 60 – Persistentes `ArrayItem`, Zero-Alloc-Hashing in `MapItem` & primitives `IntObjectHashMap` in `XdmKeyIndex` (`HIGH-PERF2`, `LOW-PERF1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 60** der Dagny-Architektur-Roadmap: **Eliminierung der doppelten $O(N)$-Kopie und $O(N^2)$-Schleifen-Degradation in [`ArrayItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L27-L104) über eine persistente 32-way Vector-Trie-Struktur, Beseitigung des `BigDecimal`-Allokationssturms und `Box<Boolean>`-Autoboxings in [`MapItem`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L90) sowie Ersetzen von `HashMap<Integer, Object>` in [`XdmKeyIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java#L50-L53) durch ein primitives Open-Addressing `IntObjectHashMap`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Exakte W3C-XPath-3.1-Semantik:**
   - `ArrayItem`: Persistenz/Immutabilität bleibt 100 % erhalten; 1-basierte Indizierung und `FOAY0001`/`XPTY0004`-Fehlercodes unverändert.
   - `MapItem`: Exakte `op:same-key`-Semantik (XPath 3.1 §17.1.1 — z. B. `xs:integer(1)`, `xs:decimal(1.0)`, `xs:double(1.0e0)` und `xs:float(1.0e0)` müssen **identische** Hash-Codes liefern; `xs:double(0.1)` vs. `xs:decimal(0.1)` sind **ungleich**; `NaN` = `NaN`; `-0.0` = `+0.0`; `+INF` = `+INF`; `-INF` = `-INF`) muss mathematisch exakt bewahrt werden!
   - `XdmKeyIndex`: Dual-Bucket-Float-Rundungsgrenzen, `nanEqualsNan` und Insertion-Order bleiben exakt erhalten.
2. **Kein Over-Engineering, saubere Modularität:** Halte jede neue Datenstruktur kompakt und gut lesbar (`<= 500 LOC`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. aller QT3-/W3C-Map- und Array-Tests) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF2`, `LOW-PERF1`)

1. **`HIGH-PERF2a` (`ArrayItem` kopiert doppelt $O(N)$ pro Mutation → $O(N^2)$ in Schleifen):**
   - [`ArrayItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L27-L29) kopiert im Konstruktor immer `Collections.unmodifiableList(new ArrayList<>(members))`.
   - `put`, `append`, `insertBefore` und `remove` ([`#L66-L97`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java#L66-L97)) legen zuerst `new ArrayList<>(members)` an und rufen dann `new ArrayItem(newMembers)` auf — also **zwei volle Array-Kopien** pro einzelner Operation!
   - Ein `xsl:iterate` oder `fn:fold-left` mit `array:append($acc, $x)` über 50 000 Elemente kopiert ~2,5 Milliarden Referenzen.
2. **`HIGH-PERF2b` (`MapItem`: `BigDecimal`-Allokationen pro numerischem Lookup + `Box<Boolean>` + `equals`-Materialisierung):**
   - [`MapItem.ItemKey.computeHash`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L448-L455) ruft für **jeden** `NumericItem`-Key (inkl. `xs:integer(1)`!) `toCanonicalBigDecimal(n)` → `BigDecimal.valueOf(long).stripTrailingZeros().hashCode()` auf. Bei `DoubleValue(1e100)` allokiert `new BigDecimal(double)` zudem ein riesiges `BigDecimal` bei jedem einzelnen `map:get`!
   - [`MapItem.put`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L90) & [`remove`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L104) allokieren jedes Mal `new Box<>(false)` inkl. `Boolean`-Autoboxing.
   - [`MapItem.equals`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L198-L208) und `hashCode` materialisieren über `getEntries()` eine komplette `LinkedHashMap`.
3. **`LOW-PERF1` (`Integer`-Autoboxing in `XdmKeyIndex`):**
   - [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java#L50-L53) nutzt `Map<Integer, Object> primaryBuckets = new HashMap<>()`, was bei jedem Lookup/Insert in `fn:distinct-values`, `xsl:for-each-group` und `xsl:key` ein `Integer`-Objekt und `HashMap.Node` allokiert.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 60.1: Persistenter 32-way Vector Trie (`PersistentSequenceVector`) für `ArrayItem` (`HIGH-PERF2a`)
1. **Persistente Vektor-Struktur in `de.lyca.dagny.runtime.xdm` (z. B. `PersistentSequenceVector`, `<= 350 LOC`):**
   - Implementiere einen persistenten 32-way Bitmapped Vector Trie mit Tail-Array (analog Clojure `PersistentVector`):
     - `get(int index)`: $O(\log_{32} N)$ (max. 2–3 Array-Hops bei Millionen Elementen, Fast-Path für Tail).
     - `append(Sequence elem)`: amortisiert **$O(1)$** (kopiert nur das bis zu 32 Elemente große Tail-Array bzw. einen Pfad der Tiefe $\le 5$).
     - `set(int index, Sequence elem)` (`array:put`): **$O(\log_{32} N)$** (kopiert nur den Pfad zum Blatt, max. 32 Elemente pro Ebene).
     - `popLast()` / `subvector` / `insertAt` / `removeAt`: effizient ohne Doppelkopie (für `insertBefore`/`remove` im Inneren genügt sauberer Transient-Builder oder direktes Slice-Rebuild ohne redundante zweite Kopie).
     - `asList()`: leichtgewichtige `AbstractList<Sequence>`-View (RandomAccess) ohne Kopie!
2. **Umstellung von [`ArrayItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/ArrayItem.java):**
   - Ersetze `private final List<Sequence> members` durch `PersistentSequenceVector`.
   - Eliminiere die doppelte Kopie vollständig (`ArrayItem.of(Sequence...)`, `ofItems`, `append`, `put`, `insertBefore`, `remove`, `subarray`).
3. **Tests & Commit:**
   - Ergänze in `ArrayItemTest` einen Performance-/Skalierungstest (`array:append` und `array:put` in einer Schleife über 50 000 Elemente muss in < 200 ms laufen) sowie Persistenz-Tests (alte Versionen bleiben nach `append`/`put`/`remove` unverändert).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): back ArrayItem with persistent 32-way vector trie to eliminate O(N^2) append/put`

### Schritt 60.2: Zero-Alloc Numeric-Key-Hashing & `Box`-Entfernung in `MapItem` (`HIGH-PERF2b`)
1. **Kanonischer Fast-Path-Numeric-Hash in [`MapItem.ItemKey`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L422-L455):**
   - Ziel: Für `xs:integer` (im `long`-Bereich), exakte ganzzahlige `xs:double`/`xs:float` (mit `|d| <= 2^53` und `Math.rint(d) == d`) und kleine `xs:decimal` ohne Nachkommastellen muss **derselbe** kanonische `long`-Hash (z. B. `Long.hashCode(v)`) **ohne jede `BigDecimal`-Allokation** berechnet werden!
   - Für nicht-ganzzahlige `double`/`float` und `decimal` mit exakter IEEE-754-Darstellbarkeit gilt der kritische Kontrakt: `new BigDecimal(d)` entspricht exakt einem `DecimalValue` mit demselben exakten Wert (z. B. `xs:double(0.5)` == `xs:decimal(0.5)` == `xs:float(0.5)`, aber `xs:double(0.1)` != `xs:decimal(0.1)`).
     - Prüfe präzise: Wann hat ein `double d` eine exakte endliche Dezimaldarstellung, die gleich einem `BigDecimal` ist? Immer — aber ein `Double.hashCode(d)` für alle Werte mit `new BigDecimal(d)` kollidiert nicht mit `DecimalValue.hashCode()`, wenn `DecimalValue` nur dann in den `double`-Fast-Path fällt, wenn `(double)` exakt verlustfrei ist (`new BigDecimal(d).compareTo(bd) == 0`) — **oder** noch sauberer:
       - **Ganzzahl-Fast-Path (99 % aller Numeric-Keys):** Jeder numerische Wert mit exaktem `long`-Wert im Bereich `[Long.MIN_VALUE, Long.MAX_VALUE]` (prüfe bei `DoubleValue`/`FloatValue`: `d >= -9007199254740992.0 && d <= 9007199254740992.0 && Math.rint(d) == d`, bei `DecimalValue`: `bd.scale() <= 0` oder `bd.stripTrailingZeros().scale() <= 0` mit Prüfung auf `long`-Range, bei `BigIntegerValue`: `bi.bitLength() <= 63`) nutzt direkt `mixInt64(longVal)` — **0 Allokationen** für alle `IntegerValue` und ganzzahligen `DoubleValue`/`FloatValue`!
       - **Bruchzahl-Fast-Path:** Für `DoubleValue`/`FloatValue` mit exakt binär darstellbarem Bruch (oder `DecimalValue` mit kleinem Scale): prüfe, ob `d == 0.0` (bereits im Ganzzahl-Fast-Path `0L`), und falle nur für echte nicht-ganzzahlige Werte auf `toCanonicalBigDecimal(n)` zurück (und vergleiche in `numericSameKey` für `DoubleValue`/`FloatValue` gegeneinander direkt über IEEE-754 `(double) a == (double) b`, statt `BigDecimal` zu konstruieren!).
2. **Entferne `Box<Boolean>`-Allokationen & `MapItem.equals`-Materialisierung:**
   - Ersetze `Box<Boolean>` in `MapItem` durch ein primitives `boolean[] flag = new boolean[1]` (oder dedizierten `private static final class ChangeFlag { boolean changed; }`) ohne `Boolean`-Autoboxing.
   - Optimiere `MapItem.equals(Object)`: Prüfe zuerst `this.size == other.size` und traversiere bei kleiner/mittlerer Größe oder ohne existierendes `cachedEntries` direkt gegen `other.root.get(...)`, statt erst zwei `LinkedHashMap`s zu allokieren.
3. **Tests & Commit:**
   - Ergänze umfassende Kontrakt-Tests in `MapItemTest`: `hashCode`-Konsistenz und `sameKey`-Gleichheit über alle Kombinationen aus `IntegerValue`, `BigIntegerValue`, `DecimalValue`, `DoubleValue`, `FloatValue` (`-0.0`/`+0.0`/`0`/`0.0`, `42`/`42.0`/`42.0e0`/`42.0f`, `0.5`/`0.5f`/`0.5d`, `0.1`/`0.1f`/`0.1d`, `2^53`, `2^53+1`, `Long.MAX_VALUE`, `±INF`, `NaN`).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): add zero-alloc numeric hashing and remove Boolean boxing in MapItem`

### Schritt 60.3: Primitives `IntObjectHashMap` für `XdmKeyIndex` (`LOW-PERF1`)
1. **Kompakte Open-Addressing-Hash-Map `IntObjectHashMap` (package-private in `de.lyca.dagny.runtime.transform`, `<= 150 LOC`):**
   - Parallele Arrays `int[] keys`, `Object[] values` (Power-of-Two-Kapazität, `null`-Wert bedeutet leerer Slot, da `XdmKeyIndex` niemals `null`-Buckets speichert!), Load-Factor 0.7, lineare Sondierung mit Fibonacci-/Murmur-Finalizer.
   - Operationen: `get(int key)`, `put(int key, Object value)`, `size()`.
2. **Umstellung in [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java#L50-L53):**
   - Ersetze `Map<Integer, Object> primaryBuckets` und `floatBuckets` durch `IntObjectHashMap` — 0 `Integer`-Boxing und 0 `HashMap.Node`-Allokationen pro Bucket.
3. **Tests & Commit:**
   - Unit-Tests für `IntObjectHashMap` (inkl. Key `0`, `Integer.MIN_VALUE`, `Integer.MAX_VALUE`, Kollisionen und Rehashing über > 10 000 Einträge) + bestehende `XdmKeyIndexTest` / `DistinctValuesTest`.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): replace HashMap<Integer, Object> with primitive IntObjectHashMap in XdmKeyIndex`

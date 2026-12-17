# Session Context: Phase 83 – Schnelles `xsl:key`-Indexing mit NodeKind-/Fingerprint-Pre-Filter & Single-Hit-Buckets (`PERF-KEY`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 83** der Dagný-Architektur-Roadmap: **Beschleunigung des `xsl:key`-Indexbaus und Reduktion der Allokationen in [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L89-L150), [`KeyDefinition.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/KeyDefinition.java#L57-L101) und [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java#L27-L200) (Ziel: Schließen der 2,2–3,0×-Lücke gegenüber Saxon-HE in `PatternAndKeyDispatchBenchmark.dagnyKeyLookup`)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % XSLT-3.0-§16.3-Key-Semantik:**
   - Lazy-Konstruktion (unbenutzte `xsl:key`-Deklarationen wie `unused-by-vendor` dürfen weiterhin **niemals** indiziert werden!).
   - Alle Key-Features (`composite="yes"`, Backwards-Compatibility `bc=true`, `NaN`-Semantik `nanEqualsNan=false`, Collations, mehrere `xsl:key`-Deklarationen mit demselben Namen, `key($name, $val, $top)`-Subtree-Filterung, Sequenzkonstruktor-Body, virtuelle Namespace-Knoten und Dokumentreihenfolge) müssen 100 % unverändert korrekt bleiben!
2. **Pre-Resolution statt Per-Node-Map-Lookups:**
   - `compiledPatternIndex(this)` und `compiledXPathIndex(this, 0)` dürfen beim Dokument-Scan **nicht** auf jedem einzelnen der 26.500 Knoten erneut über eine `Map` aufgelöst werden — Auflösung einmalig vor der `populate(...)`-Schleife!
   - Statische NodeKind- und Element-Fingerprint-Pre-Filter (abgeleitet aus dem `matchAst`, z. B. `match="product"` → nur `NodeKind.ELEMENT` mit passendem Fingerprint!) überspringen Text-, Attribut-, Kommentar- und fremde Elementknoten in wenigen CPU-Takten ohne Methoden-Dispatch.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `key`-Testset), Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `PatternAndKeyDispatchBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-KEY`)

1. **Messbefunde aus `PatternAndKeyDispatchBenchmark.dagnyKeyLookup` (5.000 Produkte, 500 Lookups, 2 aktive + 1 unbenutzter Key, `-prof gc`):**
   - Dagný: **10,92 ms** (med 11,72 ms) / **10,22 MiB/op**
   - Saxon-HE 12.5: **4,87 ms** (med 3,62 ms) / **3,37 MiB/op** (**Dagný ist ~2,2–3,0× langsamer und allokiert 3,0× mehr Speicher**).
2. **Root Causes im Code:**
   - **[`DocumentKeyIndex.java#L97-L117`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L97-L117) + [`KeyDefinition.java#L57-L95`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/KeyDefinition.java#L57-L95):**
     - `populate()` durchläuft für jeden aktiven Key (`by-sku`, `by-cat`) **alle ~26.500 Knoten** (inkl. 15.000 Attribut- und 5.000 Textknoten) und ruft für jeden Knoten `def.matches(store, nodeId, ctrl)` auf.
     - Darin wird **pro Knoten** `resolveCompiledStylesheet(effCtrl)` + `compiled.compiledPatternIndex(this)` (Map-Lookup) + `invokeCompiledPattern(...)` ausgeführt — insgesamt > 53.000 Map-Lookups + Dispatch-Aufrufe!
     - Für jeden Treffer (10.000×) ruft `def.evaluateUse(...)` erneut `compiled.compiledXPathIndex(this, 0)` + `invokeCompiledXPath(...)` auf, erzeugt eine `NodeSequence` für `@sku`/`@cat` und atomisiert über `XdmCoercion.atomize(useSeq)` (weitere Wrapper-Allokationen).
   - **[`DocumentKeyIndex.java#L142-L143`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L142-L143) + `IntBucket`:**
     - Für jeden der 5.000 eindeutigen SKUs allokiert `findOrComputeSingle(keyItem, _ -> new IntBucket())` ein `IntBucket`-Objekt + ein `int[4]`-Array (plus `XdmKeyIndex.Entry`), obwohl 100 % der `by-sku`-Einträge genau **einen einzigen** Knoten enthalten!
   - **Lookup-Allokation:** Auch bei 1:1-Treffern allokiert `singleBucketResult` eine `NodeSequence` um das `int[]`, und `XdmKeyIndex` hält sowohl `entries` als auch `values` als `ArrayList`s, obwohl `DocumentKeyIndex` niemals über `values()` iteriert!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 83.1: Pre-Resolved Key-Match/Use-Handles & NodeKind-/Fingerprint-Pre-Filter (`PERF-KEY`)
1. **Erweitere [`KeyDefinition.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/KeyDefinition.java) (Runtime-Interface) & [`compiler/.../KeyDefinition.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/KeyDefinition.java):**
   - Ergänze optionale statische Pre-Filter-Metadaten (z. B. `byte targetNodeKindMask()` bzw. `byte exactNodeKind()` und `String exactElementUri()` / `String exactElementLocalName()`, abgeleitet über `PatternClassifier` aus `matchAst` — bei komplexen/Union-Patterns konservativ `NodeKind.ANY`).
   - Ergänze direkte Index-Auflösung (`resolveCompiledPatternIndex(CompiledStylesheet)` und `resolveCompiledUseXPathIndex(CompiledStylesheet)` bzw. `resolveCompiledUseBodyIndex(...)`), sodass [`DocumentKeyIndex.populate(...)`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L89-L150) diese Indizes **einmalig vor der Schleife** in lokale `int[]`-Arrays zieht!
2. **Schneller Scan in [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L89-L150):**
   - Im Ein-Definitionen-Häufigkeitsfall (z. B. `match="product"` mit bekanntem `targetKind == NodeKind.ELEMENT` und im `store.getNamePool()` aufgelöstem `targetFingerprint`):
     - Wenn `targetFingerprint == -1` (Element kommt im Dokument gar nicht vor): sofort leerer Index in $O(1)$!
     - In der `for (int nodeId = docRoot; nodeId <= docEnd; nodeId++)`-Schleife: Prüfe zuerst `store.getNodeKind(nodeId) != targetKind` bzw. `store.getFingerprint(nodeId) != targetFingerprint` — bei Mismatch sofort `continue` ohne einen einzigen virtuellen Methodenaufruf!
     - Wenn `match` ein einfacher unprädikatierter Element-NameTest ist (`isSimpleElementNameMatch()`), entfällt der `invokeCompiledPattern`-Aufruf vollständig!
   - Optionaler Fast-Path für einfaches `use="@attr"` (`simpleUseAttributeLocalName()` / `Uri()`): Liest den Attributwert direkt über `store.getFirstAttribute` / `getNextAttribute` + `StringValue.of(store.getRawValue(attr).toString())` bzw. `UntypedAtomicValue` ohne `NodeSequence`-Allokation und ohne `XdmCoercion.atomize(...)`!
3. **Tests & Commit:**
   - Unit-Tests für `DocumentKeyIndex` (einfacher Element-Match, komplexer Prädikat-Match, Attribut-Match, Namespace-Match, `use="@attr"`, fehlender Elementname im Dokument, mehrere gleichnamige `xsl:key`s).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime,compiler): pre-resolve xsl:key dispatch indices and filter by node kind and fingerprint`

### Schritt 83.2: Single-Hit-Inline-Speicherung ohne `IntBucket`-Overhead & Kompakter `XdmKeyIndex` (`PERF-KEY`)
1. **Inline-Single-Hit in [`DocumentKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/key/DocumentKeyIndex.java#L35-L215):**
   - Ersetze `XdmKeyIndex<IntBucket>` durch `XdmKeyIndex<Object>` (oder spezialisierte Single-Hit-Repräsentation):
     - Erster Treffer für einen Schlüssel speichert den Knoten direkt (z. B. `Integer.valueOf(nodeId)` — bei kleinen/mittleren Indizes oder noch besser direktes `int`-Feld im `XdmKeyIndex.Entry` oder `IntBucket` erst ab dem **2.** Treffer für denselben Schlüssel!).
     - Bei 1:1-Schlüsseln wie `by-sku` (5.000 eindeutige SKUs) entfallen **5.000 `IntBucket`-Objekte + 5.000 `int[4]`-Arrays** komplett!
   - Prüfe in [`XdmKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmKeyIndex.java#L45-L67), ob die `values`-/`entries`-Liste für rein lookup-orientierte Indizes (`DocumentKeyIndex` ruft niemals `values()` auf) optional/lazy gemacht werden kann (z. B. Konstruktor-Flag `trackInsertionOrder = false`), um das Doppel-Wachstum zweier `ArrayList`s einzusparen (nur `entries` bei `floatBuckets`-Fallback nötig).
   - Bei Lookup auf Single-Hit (`topNode == docRoot`): `NodeSequence.ofSingle(store, nodeId)` ohne Zwischen-Arrays!
2. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="key"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*PatternAndKeyDispatchBenchmark\.(dagny|saxon)KeyLookup"`
   - Commit: `perf(runtime): avoid per-key IntBucket and insertion-order list allocations in DocumentKeyIndex`

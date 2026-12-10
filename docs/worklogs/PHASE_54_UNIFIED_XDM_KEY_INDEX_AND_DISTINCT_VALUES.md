# Session Context: Phase 54 – Vereinheitlichter `XdmKeyIndex` & $O(N)$ `fn:distinct-values` (`HIGH-P6`, `MEDIUM-R1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 54** der Dagny-Architektur-Roadmap: **Extraktion eines wiederverwendbaren, XDM-konformen $O(1)$-Hash-Index (`XdmKeyIndex` / `XdmKeyHashing`) als Single Source of Truth aus [`GroupingKeyIndex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingKeyIndex.java) sowie Ablösung der quadratischen $O(N^2)$-`seenOtherNumerics`-Suche in [`HigherOrderFunctions.distinctValues`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L112-L219)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Single Source of Truth für XDM-Gleichheits-Hashing:** `GroupingRuntime` (`group-by`), `HigherOrderFunctions.distinctValues` und (in Phase 55) `KeyRuntime` (`xsl:key`) teilen sich denselben kanonischen Hash- und Bucketing-Baustein — keine duplizierte Numerik-/Temporal-/Collation-/Gregorian-Hashing-Logik mehr.
2. **Exakter `hashCode`/`equals`-Vertrag nach XPath 3.1 / F&O 3.1:** `xs:float` vs. `xs:integer`/`xs:decimal`-Rundungsgrenzen, `NaN` (`distinct-values` behält genau ein `NaN`, `key()` ignoriert `NaN`), `-0.0 == +0.0`, `xs:string`/`xs:untypedAtomic`/`xs:anyURI`/`DoeStringValue` unter beliebigen Collations, zeitzonennormalisierte Datums-/Zeit-/Gregorian-Werte, `DurationValue`, `BinaryValue` und `QNameValue` müssen fehlerfrei funktionieren.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; keine Datei > 850 LOC (leere [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) beibehalten).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer).

---

## Ausgangslage & Audit-Befunde (`HIGH-P6`, `MEDIUM-R1`)

1. **`HIGH-P6` (Quadratische $O(N^2)$-Laufzeit in [`HigherOrderFunctions.distinctValues`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L112,L152-L166)):**
   - Der Hash-Fast-Path in `distinctValues` greift nur für kleine Ganzzahlen (`|v| <= (1L << 24) - 1 = 16_777_215`).
   - Alle `xs:double` mit Nachkommastellen, alle `xs:decimal` (z. B. Preise/Beträge) und alle `xs:integer` ≥ `16_777_216` (z. B. Timestamps, große IDs) landen in `List<NumericItem> seenOtherNumerics` und werden linear durchsucht:
     ```java
     for (NumericItem prev : seenOtherNumerics) {
         if (NumericOperations.compare(ni, prev) == 0) { ... }
     }
     ```
   - Bei 50.000 eindeutigen `xs:decimal`- oder `xs:double`-Werten entstehen ~1,25 Milliarden `NumericOperations.compare`-Aufrufe.
2. **`MEDIUM-R1` (Duplizierte XDM-Kanonisierungslogik):**
   - [`GroupingKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingKeyIndex.java#L172-L235) und [`HigherOrderFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L114-L216) implementieren zweimal unabhängig nahezu identische Hashing- und Key-Normalisierungslogik (`TemporalKey`, `DurationKey`, `BinaryKey`, `QNameKey`, `GregorianValue`, `CollationKeyWrapper`).

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 54.1: Gemeinsamer `XdmKeyIndex<V>` in `:runtime` & Umstellung von `GroupingKeyIndex` + `distinctValues` (`HIGH-P6`, `MEDIUM-R1`)
1. **Neuen generischen, wiederverwendbaren Baustein `XdmKeyIndex<V>` (<= 300 LOC) in `de.lyca.dagny.runtime.xdm` (oder `de.lyca.dagny.runtime.transform`) anlegen:**
   - Extrahiere die in Phase 49 bewährte Dual-Bucket-Architektur (`primaryBuckets` + lazy `floatBuckets` für `xs:float` vs. `xs:integer`/`xs:decimal`-Grenzfälle, plus Composite-Key-Unterstützung und `Collation.collationKey(...)`) aus [`GroupingKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingKeyIndex.java).
   - Unterstütze konfigurierbares `NaN`-Verhalten (`boolean nanEqualsNan`: `true` für `distinct-values` & `group-by`, `false` für `xsl:key` in Phase 55) sowie kanonisches Einzel- und Composite-Lookup (`findSingle`, `putSingle`, `findOrComputeSingle`, `findComposite`, `findOrComputeComposite`), jeweils mit Einfüge-Reihenfolge-Erhalt.
   - Nutze für die exakte Gleichheitsprüfung im Bucket-Trefferfall eine gemeinsame, `sealed`-exhaustive `XdmKeyEquality.atomicItemsEqual(AtomicItem a1, AtomicItem a2, Collation collation, boolean nanEqualsNan)`-Methode (damit `GroupingRuntime.groupingItemsMatch`, `distinctValues` und `KeyRuntime` zu 100 % dieselbe Semantik teilen).
2. **`GroupingRuntime` / `GroupingKeyIndex` & `HigherOrderFunctions.distinctValues` umstellen:**
   - Refaktoriere [`GroupingKeyIndex.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingKeyIndex.java) auf einen dünnen Wrapper um `XdmKeyIndex<GroupRecord>` (oder ersetze ihn direkt, sofern unter LOC-Limit).
   - Ersetze `seen`, `seenSmallInts`, `seenOtherNumerics` und die duplizierten `*Key`-Records in [`HigherOrderFunctions.distinctValues`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/HigherOrderFunctions.java#L112-L219) vollständig durch `XdmKeyIndex<Item>`.
3. **Konformitäts- & Skalierungstests:**
   - Teste `fn:distinct-values()` für alle Grenztypen: gemischte `xs:integer`/`xs:decimal`/`xs:double`/`xs:float` (inkl. `0.1` decimal vs. float, `16777217`, `9007199254740993` vs. `9007199254740992.0e0`, `-0.0` vs. `+0.0`, `NaN`), `xs:anyURI`/`xs:string`/`xs:untypedAtomic` unter UCA- & Case-Insensitive-Collation, `GregorianValue`, `DurationValue`, `BinaryValue`, `QNameValue`.
   - Schreibe einen Skalierungstest für `fn:distinct-values()` mit `50.000` eindeutigen `xs:decimal`-Werten (`1.01`, `1.02`, …), `50.000` `xs:double`-Werten und `50.000` großen `xs:integer` > `10^10` (muss in klar unter 1 Sekunde abschließen).
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-distinct-values"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="for-each-group"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): extract unified XdmKeyIndex and eliminate O(N^2) numeric scan in fn:distinct-values`

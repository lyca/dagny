# Session Context: Phase 49 – $O(N)$ Hash-Bucketing für `xsl:for-each-group group-by` (`HIGH-P5`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 49** der Dagny-Architektur-Roadmap: **Ablösung der quadratischen $O(N \cdot G)$-Linear-Suche in [`GroupingRuntime.doPrepareForEachGroup`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L247-L289) durch ein kanonisches, XDM-konformes Hash-Bucketing (`LinkedHashMap`) mit $O(1)$-Lookup-Komplexität**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Exakter `hashCode`/`equals`-Vertrag nach XSLT 3.0 §14.3:** Zwei Gruppierungsschlüssel, für die [`GroupingRuntime.groupingKeysMatch`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L527-L578) `true` liefert, **müssen** zwingend denselben Hash-Bucket treffen (insbesondere `1` vs. `1.0` vs. `1.0e0` vs. `xs:float(1)`, `xs:float('NaN')` vs. `xs:double('NaN')`, `xs:string` vs. `xs:untypedAtomic` vs. `xs:anyURI` unter beliebigen Collations, sowie zeitzonennormalisierte Datums-/Zeit-/Gregorian-Werte).
2. **Erhalt der Dokument-/First-Seen-Reihenfolge:** `xsl:for-each-group` ohne `xsl:sort` muss Gruppen strikt in der Reihenfolge ihres erstmaligen Auftretens (order of first appearance) liefern (`LinkedHashMap`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; keine Datei > 850 LOC (leere [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) beibehalten).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer).

---

## Ausgangslage & Audit-Befund (`HIGH-P5`)

- In [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L247-L289) iterieren sowohl der `composite="yes"`-Zweig (`#L256-L261`) als auch der reguläre `group-by`-Zweig (`#L276-L281`) für **jedes** Element linear über alle bisher angelegten Gruppen:
  ```java
  for (GroupRecord grp : groupList) {
      if (groupingKeysMatch(grp.keySeq(), singleKey, collation)) {
          target = grp;
          break;
      }
  }
  ```
- **Auswirkung:** Bei $N = 50.000$ Elementen mit vielen eindeutigen Schlüsseln (z. B. IDs, Timestamps, Hash-Werte) degeneriert `xsl:for-each-group group-by="..."` auf $O(N \cdot G) \approx 1{,}25 \times 10^9$ `groupingKeysMatch`-Aufrufe — ein massiver Durchsatz-Engpass und algorithmischer DoS-Vektor.

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 49.1: Kanonisches `GroupKey`-Bucketing für `group-by` (`HIGH-P5`)
1. **Collation-Key-Unterstützung prüfen & ergänzen (`Collation`):**
   - Prüfe, ob [`Collation`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/Collation.java) bereits eine stabile `Object collationKey(String s)`- oder `int hashCode(String s)`-Methode besitzt (z. B. `String` selbst für `CodepointCollation`, `toLowerCase(Locale.ROOT)` für `HtmlAsciiCaseInsensitiveCollation`, ICU/JDK `CollationKey` für `UcaCollation`, und `null`/Konstanten-Fallback für beliebige Custom-`CollationResolver`-Implementierungen ohne Key-Unterstützung).
2. **Neuen Package-Private-Helper `GroupingKeyIndex` (<= 250 LOC) einführen:**
   - Implementiere eine kompakte Hash-Bucket-Struktur (z. B. `Map<GroupKeyBucket, List<GroupRecord>>` oder `LinkedHashMap<GroupKey, GroupRecord>`) in `de.lyca.dagny.runtime.grouping`, die:
     - für `NumericItem`: `NaN` auf einen festen Sentinel-Hash abbildet; alle anderen Zahlen auf einen kanonischen numerischen Bucket-Hash (z. B. ganzzahlige Werte im `long`-Bereich auf `Long.hashCode`, `double`-darstellbare Werte oder `BigDecimal.stripTrailingZeros()`-normiert, konsistent zu `NumericOperations.compare(n1, n2) == 0`, inkl. `-0.0 == +0.0`!),
     - für `StringValue`/`UntypedAtomic`/`AnyUriValue`/`DoeStringValue`: `collation.collationKey(s)` nutzt,
     - für `DateTimeValue`/`DateValue`/`TimeValue`/`GregorianValue`: den mit `implicitTimezone` normalisierten Instant-Hash verwendet,
     - für `DurationValue`: `(totalMonthsLong, totalSecondsBigDecimal.stripTrailingZeros())` hasht,
     - für `BinaryValue`: `(atomicType, Arrays.hashCode(bytes))` hasht,
     - für `BooleanValue` & `QNameValue`: direkt deren kanonischen Hash nutzt,
     - bei Hash-Kollisionen (z. B. Custom-Collation oder Float/Decimal-Grenzfälle) exakt über `GroupingRuntime.groupingKeysMatch(...)` verifiziert, sodass **niemals** falsche Gruppen entstehen.
   - Bewahre zusätzlich die `List<GroupRecord>` in exakter Einfüge-Reihenfolge (`order of first appearance`).
3. **Umstellung von [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L247-L289):**
   - Ersetze beide lineare Suchschleifen (`composite` und Single-Key) durch `GroupingKeyIndex.findOrCreate(...)`.
4. **Konformitäts- & Skalierungstests:**
   - Teste Äquivalenz über gemischte Typen im selben Bucket: `1` / `1.0` / `1.0e0` / `xs:float(1)`, `-0.0` / `0` / `+0.0`, `xs:float('NaN')` / `xs:double('NaN')`, `xs:anyURI('Abc')` / `'abc'` unter `html-ascii-case-insensitive` und UCA-Collation, `xs:dateTime('2025-01-01T12:00:00Z')` / `xs:dateTime('2025-01-01T14:00:00+02:00')`, `xs:hexBinary('0FB7')` / `xs:hexBinary('0fb7')`, sowie `composite="yes"` mit mehrteiligen Schlüsseln.
   - Schreibe einen Skalierungstest mit `50.000` eindeutigen Gruppierungsschlüsseln (`group-by` und `composite="yes"`), der in klar unter 2 Sekunden abschließt und korrekte Reihenfolge + Gruppenanzahl verifiziert.
5. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="for-each-group"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): replace O(N*G) linear group-by scan with canonical XDM hash bucketing`

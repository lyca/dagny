# Session Context: Phase 45 – `xsl:for-each-group`-Vergleichskonformität (`HIGH-S4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 45** der Dagny-Architektur-Roadmap: **Behebung der in Phase 37 übersehenen Numerik-, Typ- und Präzisionsfehler in [`GroupingRuntime.groupingItemsMatch`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L534-L638) durch Vereinheitlichung mit der kanonischen XPath-3.1-`eq`/Key-Vergleichslogik**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Single Source of Truth für XDM-Gleichheit:** Keine duplizierten, voneinander abweichenden Typ-Vergleichsmatrizen in Runtime-Helpern mehr. `GroupingRuntime` muss für numerische, zeitliche, binäre und String/URI-Vergleiche dieselbe Spezifikations-konforme Logik nutzen wie `NumericOperations` / `TransformComparisonHelper` / `MapItem`.
2. **W3C XSLT 3.0 §14.3 Konformität:** Gruppierungsschlüssel werden gemäß `eq` (mit Collation für `xs:string`/`xs:anyURI`/`xs:untypedAtomic`, `NaN = NaN`, exakter numerischer Promotion ohne Double-Rounding sowie `xs:gYear`/`xs:gMonthDay`/`xs:hexBinary`/`xs:base64Binary`-Unterstützung) verglichen.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-S4`)

Phase 37 hat `TransformComparisonHelper`, `XdmCoercion` und `MapItem` bereinigt, jedoch die handgeschriebene Duplikat-Logik in [`GroupingRuntime.groupingItemsMatch`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L534-L638) übersehen:

1. **Double-Rounding-Bug bei `xs:float` vs. `xs:integer`/`xs:decimal` (`#L551-L565`):**
   - Beim Vergleich von `FloatValue` mit `xs:integer` oder `xs:decimal` wird über `(float) toDouble(it2)` doppelt gerundet statt über präzises `BigDecimal`/`BigInteger`-zu-`float`-Runden (analog zu `NumericOperations.compare`), sodass z. B. kritische `xs:integer`/`xs:decimal`-Werte falsche Gruppenzuordnungen erhalten.
2. **Fehlende `xs:anyURI`-Behandlung in `isStringOrUntyped` (`#L635-L637`):**
   - `isStringOrUntyped` prüft nur `StringValue` und `UntypedAtomic`, nicht `AnyUriValue`. Nach XSLT 3.0 §14.3 / XPath 3.1 Typ-Promotion sind `xs:anyURI` und `xs:string` unter der aktiven Collation vergleichbar (`xs:anyURI("a") eq "a"` ist `true`).
3. **Stilles `return false;` für `GregorianValue` & `BinaryValue` (`#L615`):**
   - Gruppierungsschlüssel vom Typ `xs:gYear`, `xs:gYearMonth`, `xs:gMonth`, `xs:gMonthDay`, `xs:gDay` (`GregorianValue`) sowie `xs:hexBinary` und `xs:base64Binary` (`BinaryValue`) fallen im `else`-Zweig kommentarlos auf `return false;` — identische Werte werden fälschlich in getrennte Gruppen zerlegt!

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 45.1: `GroupingRuntime.groupingItemsMatch` auf kanonische XDM-Vergleichslogik umstellen (`HIGH-S4`)
1. **Refactoring von [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L534-L638):**
   - Ersetze den numerischen Vergleichszweig (`#L544-L570`) durch direkte Delegation an `NumericOperations.compare(...)` (inkl. korrekter `NaN == NaN`-Sonderregel für Gruppierung nach XSLT 3.0 §14.3 und ohne `(float) toDouble(...)`-Double-Rounding).
   - Erweitere `isStringOrUntyped` (umbenennen in `isStringCompatible`) um `AnyUriValue`, sodass `xs:string`, `xs:untypedAtomic` und `xs:anyURI` konsistent über die aktive Collation verglichen werden.
   - Ergänze erschöpfendes Pattern-Matching (`switch` über die in Phase 41 versiegelte `AtomicItem`-Hierarchie!) für alle verbleibenden XDM-Typen, insbesondere `GregorianValue` (inkl. Zeitzonen-Normalisierung mit `implicitTimezone`, wie in `MapItem`/Phase 37) und `BinaryValue` (`xs:hexBinary` nur mit `xs:hexBinary`, `xs:base64Binary` nur mit `xs:base64Binary`, Byte-Gleichheit).
   - Prüfe, ob `GroupingRuntime`'s Hashing/Bucket-Key-Bildung (`group-by`) für `GregorianValue`, `BinaryValue`, `AnyUriValue` und `NumericItem` (`xs:float`/`xs:double`/`xs:decimal`/`xs:integer`, z. B. `1` vs `1.0` vs `1.0e0` vs `xs:float(1)`) denselben Hashcode-Kontrakt wie `groupingItemsMatch` erfüllt!
2. **Spezifische Konformitäts-Tests:**
   - Schreibe Unit-/Stylesheet-Tests für `xsl:for-each-group` (`group-by` und `group-adjacent`):
     - `xs:float` vs. `xs:decimal`/`xs:integer` an Double-Rounding-Grenzwerten (z. B. `16777217`, `BigDecimal` nahe Float-Mittelpunkten),
     - `xs:anyURI("abc")` gruppiert mit `"abc"` und `xs:untypedAtomic("abc")` (inkl. case-insensitiver Collation),
     - `xs:gYear("2025")`, `xs:gYear("2025Z")`, `xs:gMonthDay("--05-01")`,
     - `xs:hexBinary("0FB7")` vs. `xs:hexBinary("0fb7")` und `xs:base64Binary`,
     - `xs:float('NaN')` mit `xs:double('NaN')`.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="for-each-group"`
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): unify GroupingRuntime key matching with canonical XDM numeric, URI, gregorian, and binary equality`

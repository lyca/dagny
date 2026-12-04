# Session Context: Phase 37 – Numerische Präzision, `xs:integer`-Overflow & Map-Keys (`HIGH-S2`, `HIGH-S3`, `MEDIUM-S4`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 37** der Dagny-Architektur-Roadmap: **Beseitigung der Semantik-Divergenz zwischen unboxed Bytecode-Fast-Path und [`NumericOperations`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java#L173-L183) bei `xs:integer`-Überlauf, Eliminierung von IEEE-754-`double`-Präzisionsverlusten in Vergleichen/EBV sowie Korrektur der zeitzonenbehafteten `op:same-key`-Gleichheit für [`GregorianValue`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/GregorianValue.java#L19-L25)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Semantik-Äquivalenz:** Ein Bytecode-Fast-Path darf niemals eine andere beobachtbare Semantik (Overflow-Fehler vs. Promotion) liefern als der allgemeine `Sequence`-Auswertungspfad.
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (`XPathBytecodeEquivalenceTest`, W3C, QT3) muss nach jedem Teilschritt grün bleiben.
3. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; kein Wachstum über 850 LOC bzw. [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt).
4. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`HIGH-S2`, `HIGH-S3`, `MEDIUM-S4`)

1. **`HIGH-S2` (`xs:integer`-Overflow-Divergenz):**
   - [`NumericOperations.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/NumericOperations.java#L173-L183) promoviert `xs:integer` bei `Math.addExact`-Überlauf nahtlos zu [`BigIntegerValue`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/BigIntegerValue.java#L14).
   - Im unboxed Fast-Path ([`XPathPrimitiveBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompiler.java#L151-L183) -> [`PrimitiveMathRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper.java#L21-L59)) werfen `addLong`, `subLong`, `mulLong`, `negLong` und `idivLong` stattdessen hart **`FOAR0002`**! Damit liefert `9223372036854775807 + 1` als Literal-AST `FOAR0002`, aber über eine Variable `$max + 1` korrekt `9223372036854775808`.
2. **`HIGH-S3` (IEEE-754-`double`-Präzisionsverlust):**
   - [`TransformComparisonHelper.compareRangeFast`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformComparisonHelper.java#L233-L259) wandelt `xs:integer` und `xs:decimal` per `.asDouble()` in 53-Bit-`double` um: `9007199254740993 = (9007199254740992 to 9007199254740992)` und `1.00000000000000001 = (1 to 2)` liefern fälschlich `true`.
   - [`TransformComparisonHelper.compareDuration`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformComparisonHelper.java#L473-L482) nutzt `double totalSeconds()` statt `totalSecondsBigDecimal()`.
   - [`XdmCoercion.effectiveBooleanValue`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L50-L53) prüft `xs:decimal` per `asDouble() != 0.0` – für `xs:decimal('1e-400')` tritt `double`-Underflow zu `0.0` ein, sodass `boolean(xs:decimal('1e-400'))` fälschlich `false` ergibt.
3. **`MEDIUM-S4` (`GregorianValue` in `MapItem.ItemKey`):**
   - [`MapItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L366-L368) (und `computeHash` in Zeile 484) delegiert für [`GregorianValue`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/GregorianValue.java#L19-L25) auf `Record.equals` / `hashCode`, ohne Zeitzonen gemäß W3C F&O 3.1 auf einen kanonischen UTC-Referenzzeitpunkt zu normalisieren.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 37.1: `BigIntegerValue`-Promotion im `XPathPrimitiveBytecodeCompiler` bei `long`-Overflow (`HIGH-S2`)
1. **Sichere Arithmetik-Bridge in [`PrimitiveMathRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PrimitiveMathRuntimeHelper.java#L21-L60):**
   - Ergänze geboxte Überlauf-Helfer (z. B. `addLongOrBig(long, long) -> IntegerItem`, `subLongOrBig`, `mulLongOrBig`, `negLongOrBig`, `idivLongOrBig`), die auf dem schnellen Pfad `IntegerValue.of(result)` ohne Allokations-Umweg liefern und bei `ArithmeticException` (Overflow) exakt wie `NumericOperations` auf `BigIntegerValue` promovieren statt `FOAR0002` zu werfen.
2. **Codegen anpassen ([`XPathPrimitiveBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPrimitiveBytecodeCompiler.java#L98-L210)):**
   - Behalte reine unboxed `long`-Emission nur dort bei, wo Überlauf statisch ausgeschlossen werden kann (z. B. `position()`, `last()`, `count()` oder kleine konstante Literale ohne tiefen Multiplikationsbaum) bzw. im `Sequence`-Rückgabekontext (`emitLongValue` -> `IntegerItem`), oder nutze bei potenziell überlaufenden `long`-Operationen eine Overflow-Kontrollflussverzweigung (`addExact` -> Fallback auf `BigIntegerValue` im geboxten Kontext).
   - Stelle sicher, dass interne Vergleichsketten (`canEmitLongComparison`) keine fehlerhafte `FOAR0002` bei `9223372036854775807 + 1 = 9223372036854775808` werfen.
3. **Äquivalenztests erweitern:**
   - Ergänze Grenzwert-Tests (`Long.MAX_VALUE + 1`, `Long.MIN_VALUE - 1`, `Long.MIN_VALUE * -1`, `Long.MIN_VALUE idiv -1`) in `XPathBytecodeEquivalenceTest`.
4. **Commit:** `fix(codegen,runtime): promote long overflow to BigIntegerValue in primitive math fast-path`

### Schritt 37.2: Verlustfreie Range-/Duration-Vergleiche, EBV und `GregorianValue`-`op:same-key` (`HIGH-S3`, `MEDIUM-S4`)
1. **`TransformComparisonHelper.compareRangeFast` korrigieren ([`TransformComparisonHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformComparisonHelper.java#L233-L270)):**
   - Führe für `IntegerValue` direkte `long`-Intervallprüfungen (`v >= S && v <= E`) und für `BigIntegerValue` / `DecimalValue` exakte `BigInteger`/`BigDecimal`-Vergleiche (`stripTrailingZeros().scale() <= 0`, `compareTo`) durch, statt auf `.asDouble()` herunterzubrechen.
2. **`TransformComparisonHelper.compareDuration` präzisieren ([`TransformComparisonHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformComparisonHelper.java#L473-L482)):**
   - Vergleiche `DurationValue.totalSecondsBigDecimal()` via `.compareTo(...) == 0` statt `double totalSeconds()`.
3. **`XdmCoercion.effectiveBooleanValue` ohne `asDouble()`-Underflow ([`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L48-L54)):**
   - Prüfe `IntegerValue` (`!= 0L`), `BigIntegerValue` (`signum() != 0`), `DecimalValue` (`signum() != 0`) direkt ohne `double`-Konvertierung.
4. **Zeitzonen-Normalisierung für `GregorianValue` in [`MapItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapItem.java#L366-L485):**
   - Implementiere in `MapItem.ItemKey` (`sameKey` & `computeHash`) die W3C-spezifizierte `op:same-key`-Gleichheit für `xs:gYear`, `xs:gYearMonth`, `xs:gMonth`, `xs:gMonthDay`, `xs:gDay` (mit Zeitzonen-Präsenz-Trennung und UTC-Normalisierung analog zu `DateValue`/`TimeValue`).
5. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(xdm): fix double precision loss in range/duration/EBV and GregorianValue map-key equality`

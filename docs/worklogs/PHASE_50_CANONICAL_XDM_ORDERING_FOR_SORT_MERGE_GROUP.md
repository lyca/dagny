# Session Context: Phase 50 – Kanonische XDM-Ordnung für `xsl:sort`/`xsl:merge`/`group` & `MergePreparer`-Entkopplung (`HIGH-S5`, `MEDIUM-A5`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 50** der Dagny-Architektur-Roadmap: **Vereinheitlichung der duplizierten, fehlerbehafteten Sortier- und Merge-Key-Vergleicher in [`NodeSorter`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java), [`MergePreparer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java) und [`GroupingRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L349-L351) auf eine gemeinsame kanonische `XdmOrderComparator`-Implementierung in `:runtime` sowie Verlagerung von `MergePreparer` aus `:compiler` nach `:runtime`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Single Source of Truth für totale XDM-Ordnung:** Numerik-Vergleiche (ohne `double`-Präzisionsverlust), Zeitzonen-Normalisierung für `xs:dateTime`/`xs:date`/`xs:time`, überlaufsichere `DurationValue`-Vergleiche sowie `BooleanValue`/`BinaryValue`/`AnyUriValue`-Ordnung dürfen nur noch an **einer** Stelle in `:runtime` implementiert sein.
2. **Saubere Modulgrenze `:runtime` vs. `:compiler`:** Kompilierter Stylesheet-Bytecode darf zur Laufzeit **keine** Klassen aus `de.lyca.dagny.compiler.*` direkt per `invokestatic` referenzieren.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; keine Datei > 850 LOC (leere [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) beibehalten).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer).

---

## Ausgangslage & Audit-Befunde (`HIGH-S5`, `MEDIUM-A5`)

1. **`HIGH-S5` (Präzisions-, Zeitzonen-, Overflow- & Typ-Bugs in `MergePreparer`, `NodeSorter` & `GroupingRuntime`):**
   - [`MergePreparer.compareSingleKey`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java#L453-L552):
     - Konvertiert alle `NumericItem`s (`xs:integer > 2^53`, hochpräzise `xs:decimal`) über `toDouble(...)` auf IEEE-754 `double` (`#L453-L460`) → ungleiche Schlüssel kollidieren beim Merge!
     - Vergleicht `DateValue` (`#L503-L505`) und `TimeValue` (`#L506-L508`) nur über `asLocalDate()`/`asLocalTime()` und **ignoriert Zeitzonen (`offset()`) komplett**.
     - Rechnet `compareDurations` (`#L540-L552`) mit 32-Bit-`int` (`d1.years() * 12 + d1.months()` → Overflow) und `double` (Sekunden-Präzisionsverlust) statt `totalMonthsLong()` / `totalSecondsBigDecimal()`.
     - Unterstützt weder `BinaryValue` noch `DoeStringValue` (`XTTE2230`).
   - [`NodeSorter.doSortNodes`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java#L175-L176,L203-L233,L293-L305):
     - Kürzt bei typisiertem Sortieren (`dataType == null`) alle `xs:integer`/`xs:decimal` per `((AtomicItem) head).asDouble()` auf `double` (`#L175-L176`).
     - Enthält dieselbe fehlerhafte `int`/`double`-Kopie von `compareDurations` (`#L293-L305`).
     - Konvertiert `BooleanValue` und `BinaryValue` über `rawStr` statt typisierter Ordnung (`BooleanValue` vs. `StringValue` wirft kein `XTDE1030`; `xs:hexBinary` wird lexikographisch statt byte-unsigned sortiert).
   - [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L349-L351): Gruppensortierung verkürzt `xs:integer`/`xs:decimal` ebenfalls auf `asDouble()`.
2. **`MEDIUM-A5` (Laufzeit-Kopplung generierter Stylesheets an `:compiler`):**
   - [`MergePreparer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/MergePreparer.java#L50) ist ein reiner Runtime-Orchestrator, liegt aber im Modul `:compiler` (`de.lyca.dagny.compiler.codegen`) und wird vom generierten Stylesheet-Bytecode per `invokestatic` gerufen ([`FlowInstructionCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L53-L54,L715)).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 50.1: Kanonischer `XdmOrderComparator` & Bereinigung von `NodeSorter` + `GroupingRuntime` (`HIGH-S5`, Teil 1)
1. **Neuen Helper `XdmOrderComparator` (<= 250 LOC) in `de.lyca.dagny.runtime.transform` anlegen:**
   - Implementiere `compareOrder(AtomicItem a1, AtomicItem a2, Collation collation, String incompatibleErrorCode)` über erschöpfendes Pattern-Matching auf der `sealed` `AtomicItem`-Hierarchie:
     - `NumericItem` vs. `NumericItem`: `NaN` als kleinster Wert (`NaN == NaN`, `NaN < -INF`), sonst exakt via `NumericOperations.compare(n1, n2)` (kein `asDouble()`-Präzisionsverlust für `BigInteger`/`BigDecimal`!).
     - `StringValue`/`UntypedAtomic`/`AnyUriValue`/`DoeStringValue`: Vergleich über `collation.compare(s1, s2)` (bei `xsl:merge` inkl. `UntypedAtomic`-Promotion gegen typisierten Nachbarn gemäß XSLT 3.0 §15.3).
     - `DateTimeValue`, `DateValue`, `TimeValue`: Delegation an `TransformComparisonHelper.compareDateTime` / `compareDate` / `compareTime` (inkl. `implicitTimezone`).
     - `DurationValue`: Vergleich über `totalMonthsLong()` (`xs:yearMonthDuration`) bzw. `totalSecondsBigDecimal()` (`xs:dayTimeDuration`); inkompatible Duration-Subtypen werfen `incompatibleErrorCode` (`XTDE1030` / `XTTE2230`).
     - `BooleanValue`: `Boolean.compare(b1.asBoolean(), b2.asBoolean())`.
     - `BinaryValue`: Gleicher `atomicType()` → `b1.compareBytesUnsigned(b2)`, sonst `incompatibleErrorCode`.
     - Nicht geordnete Typen (`QNameValue`, `GregorianValue`) oder inkompatible Typ-Paare → `DynamicError(incompatibleErrorCode, ...)`.
2. **Umstellung von [`NodeSorter.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/NodeSorter.java) und [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L309-L390):**
   - Speichere bei typisiertem Sortieren (`dataType == null`) das echte `AtomicItem` statt `asDouble()` / `rawStr` und delegiere den Vergleich an `XdmOrderComparator` (entferne die duplizierten `compareDateTimeValues`, `compareDateValues`, `compareTimeValues`, `compareDurations`-Methoden).
   - Bei explizitem `data-type="number"` bleibt die XSLT-Spec-Semantik (`xs:double`/NaN-Sortierung nach `number()`-Konvertierung) gewahrt.
3. **Tests & Commit:**
   - Unit-/Stylesheet-Tests für `xsl:sort` und `xsl:for-each-group`+`xsl:sort` mit `xs:integer` > $2^{53}$ (`1000000000000000001` vs. `1000000000000000002`), hochpräzisen `xs:decimal`, `xs:date`/`xs:time` mit verschiedenen Zeitzonen, großen `xs:yearMonthDuration` (> `Integer.MAX_VALUE` Monate), `xs:dayTimeDuration` mit Nanosekunden, `xs:boolean` vs. `xs:string` (`XTDE1030`) und `xs:hexBinary`.
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): introduce canonical XdmOrderComparator for NodeSorter and GroupingRuntime`

### Schritt 50.2: `MergePreparer` nach `:runtime` verschieben & auf `XdmOrderComparator` umstellen (`HIGH-S5`, Teil 2 & `MEDIUM-A5`)
1. **Verlagerung nach `runtime/src/main/java/de/lyca/dagny/runtime/transform/MergePreparer.java`:**
   - Verschiebe `MergePreparer` (inkl. `MergePlan`, `SourcePlan`, `KeyPlan`) aus `compiler/src/main/java/de/lyca/dagny/compiler/codegen/` nach `runtime/src/main/java/de/lyca/dagny/runtime/transform/` (Prüfe: es hat bereits **null** Imports aus `de.lyca.dagny.compiler.*`!).
   - Aktualisiere `cdMergePreparerUtil` / `cdMergePlan` und Imports in [`FlowInstructionCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/FlowInstructionCompiler.java#L53-L54,L653-L715).
2. **Bereinigung von `MergePreparer.compareSingleKey`:**
   - Ersetze die fehlerhaften `toDouble`-, zeitzonenlosen `DateValue`/`TimeValue`- und `int`/`double`-`compareDurations`-Pfade (`#L453-L552`) durch Delegation an `XdmOrderComparator` (mit `XTTE2230` und korrekter `UntypedAtomic`-Promotion für `xsl:merge`).
3. **Verifikation & Commit:**
   - Schreibe Tests für `xsl:merge` mit großen `xs:integer` (> $2^{53}$), `xs:decimal`, `xs:date`/`xs:time` mit Zeitzonen, `xs:dayTimeDuration` mit Bruchteilen und `xs:hexBinary`.
   - Prüfe per `grep`, dass generierter Bytecode in `compiler/src/main/java/de/lyca/dagny/compiler/codegen/` keine `de.lyca.dagny.compiler.*`-Klassen mehr per `invokestatic` referenziert.
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="merge"`
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(runtime,compiler): move MergePreparer to runtime and unify merge key comparison via XdmOrderComparator`

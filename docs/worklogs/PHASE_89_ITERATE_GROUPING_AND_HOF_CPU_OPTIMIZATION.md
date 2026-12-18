# Session Context: Phase 89 – CPU-Optimierung für `xsl:iterate`, `GroupingRuntime` & Inline-HOF (`PERF-ITER-HOF`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 89** der Dagný-Architektur-Roadmap: **Schließen der verbleibenden reinen CPU-Lücken in `Xslt30FeatureBenchmark.dagnyGroupingAndIterate` (`0,52×` trotz geringerer Allokation als Saxon-HE!) und `Xslt30FeatureBenchmark.dagnyMapsArraysHof` (`0,80×` trotz geringerer Allokation als Saxon-HE!) durch Beseitigung wiederholter `ScopedValue`-Lookups, unnötiger `NamePool.isDescendantOf`-Traversals, geboxter `xs:integer`-Arithmetik in `xsl:iterate` sowie Optimierung der Inline-HOF-Aufrufe**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Kein Verlust an Thread-/Virtual-Thread-Isolation (`ScopedValue`):**
   - `Controller` bleibt weiterhin an `ScopedValue` gebunden; Optimierungen dürfen **keine** `ThreadLocal`s und keine `synchronized`-Blöcke einführen (`ArchitectureMetricsTest`).
   - Stattdessen übergeben kompilierte Bytecode-Methoden (die `Controller ctrl` ohnehin als Parameter im Stack-Frame halten!) `ctrl` direkt an `Controller`-überladene Runtime-Methoden (`TransformRuntime.popScope(ctrl)`, `exitIterateBody(ctrl)`, `Controller.arithmetic(...)` etc.), sodass `Controller.CURRENT.isBound()` / `.get()` auf inneren Schleifen komplett entfällt!
2. **100 % XPath-3.1- / XSLT-3.0-Semantik:**
   - Überlauf-Semantik für `xs:integer` (`long` → `BigIntegerValue` bei `Long`-Overflow, Phase 37!), Typfehler (`XPTY0004`, `XTTE0570`), `xsl:iterate`-Parameter-Sichtbarkeit (`xsl:next-iteration`, `xsl:break`, `xsl:on-completion`), `NamePool`-Kompatibilität bei fremden Dokumenten (`doc(...)`, temporäre Bäume) sowie HOF-Closure-Scoping müssen 100 % unverändert korrekt bleiben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, W3C `iterate` & `for-each-group`, QT3 `fn-filter` / `fn-fold-left` / `array-for-each` / `map-merge`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `Xslt30FeatureBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-ITER-HOF`)

1. **Messbefunde nach Phase 85 (`Xslt30FeatureBenchmark`, `-prof gc`):**
   - **`dagnyGroupingAndIterate`:** `3,86 ms` / **`1.053 KiB/op`** vs. `saxonGroupingAndIterate` `2,02 ms` / `1.255 KiB/op` — Dagný allokiert bereits **16 % weniger** als Saxon, ist aber CPU-seitig noch **1,9× langsamer**!
   - **`dagnyMapsArraysHof`:** `5,26 ms` / **`3.204 KiB/op`** vs. `saxonMapsArraysHof` `4,23 ms` / `3.585 KiB/op` — Dagný allokiert bereits **11 % weniger** als Saxon, ist aber CPU-seitig noch **~20 % langsamer**.
2. **Mit JMH `-prof stack` nachgewiesene CPU-Treiber in `dagnyGroupingAndIterate`:**
   ```text
   2.9%  4.4% GroupingRuntime.doPrepareForEachGroup
   1.6%  2.4% TransformRuntime.popScope
   1.3%  2.0% java.util.ImmutableCollections$SetN.probe
   1.3%  2.0% GeneratedStylesheet_3.iterateBody_0
   1.3%  2.0% java.lang.ScopedValue.isBound
   1.1%  1.6% TransformExpressionHelper.arithmetic
   1.1%  1.6% NamePool.isDescendantOf
   1.1%  1.6% PathRuntimeHelper.findAttributeByFingerprint
   0.8%  1.2% TransformRuntime.exitIterateBody
   ```
   - **[`TransformRuntime.java#L136,L238`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L136):** `popScope()` und `exitIterateBody()` rufen `getController()` → `ScopedValue.isBound()` + `.get()` bei jedem einzelnen der 2.000 `xsl:iterate`-Schritte auf, obwohl `iterateBody_0(Controller, ...)` den `Controller` bereits als lokales Argument besitzt!
   - **[`Controller.java#L281`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L281) / [`TransformExpressionHelper.java#L272`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L272) / [`TransformFastPathHelper.java#L48`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformFastPathHelper.java#L48):** Bei jedem einzelnen Attribut-/Kind-Lookup wird `storePool.isDescendantOf(basePool)` über eine Parent-Ketten-Schleife ausgewertet (`storePool` ist ein Transform-Overlay mit `parent == basePool`, daher schlägt `storePool == basePool` fehl und `isDescendantOf` läuft auf jedem Element!). Ein 1-Element-Inline-Cache `lastCompatibleStorePool` am `Controller` (oder direkte Prüfung `storePool.getParent() == basePool`) eliminiert den Loop komplett!
   - **Geboxte `xs:integer`-Arithmetik & Scope-Frames in `xsl:iterate`:** Bei 2.000 Iterationen von `$runningSum + $v`, `if ($v gt $maxVal)` und `$highCount + (if ($v ge 150) then 1 else 0)` durchläuft jeder Operator `TransformExpressionHelper.arithmetic` + `NumericOperations` + `IntegerValue.of(...)` statt direkter `IntegerValue`-Fast-Paths (und `exitIterateBody` / `pushScope` / `popScope` kosten deutlich CPU pro Iteration).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 89.1: Direkte `Controller`-Übergabe, `NamePool`-Kompatibilitäts-Fast-Path & `xsl:iterate`-CPU-Abbau (`PERF-ITER-HOF`)
1. **Eliminierung unnötiger `ScopedValue`-Lookups in [`TransformRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java) & Bytecode-Codegen:**
   - Ergänze `Controller`-überladene Fast-Path-Methoden (`popScope(Controller)`, `pushScope(Controller)`, `enterIterateBody(Controller, ...)`, `exitIterateBody(Controller)`) und emittiere im Bytecode-Compiler die direkten `Controller`-Überladungen statt der parameterlosen `ScopedValue`-Wrapper.
   - Prüfe, woher `ImmutableCollections$SetN.probe` in `dagnyGroupingAndIterate` stammt (per `-prof stack:lines=8` auf `dagnyGroupingAndIterate` kurz verifizieren — z. B. `Frame`/`Controller`/`XdmCoercion`/Type-Check) und eliminiere unnötige Set-Probes auf dem Hot-Path.
2. **Schneller `NamePool`-Kompatibilitäts-Check ([`NamePool.java#L239`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/NamePool.java#L239), [`TransformFastPathHelper.java#L48`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformFastPathHelper.java#L48), [`TransformExpressionHelper.java#L272`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformExpressionHelper.java#L272), [`Controller.java#L281`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java#L281)):**
   - Prüfe `storePool == basePool || storePool.getParent() == basePool` direkt vor dem Schleifen-Fallback (der häufigste Fall in Produktion ist genau 1 Ebene: `TransformOverlay` → `frozenBasePool`!), und prüfe in `GroupingRuntime.doPrepareForEachGroup` den direkten Bytecode-/`@attr`-Fast-Path für `group-by="@grp"`.
3. **Schlanker `IntegerValue`-Fast-Path in `TransformExpressionHelper.arithmetic` / `valueCompare`:**
   - Wenn beide Operanden bereits `IntegerValue` sind (häufigster Fall in Zähl-/Akkumulator-Schleifen wie `xsl:iterate`): direkte `Math.addExact` / `long`-Vergleiche vor dem generischen `Sequence`-Atomisierungs-/Typ-Dispatch (mit `ArithmeticException`-Fallback auf `BigIntegerValue`).
4. **Tests & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="iterate"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="for-each-group"`
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(compiler,runtime): pass Controller directly in iterate/scope bytecode and add fast IntegerValue and NamePool-parent checks`

### Schritt 89.2: Profilierung & CPU-Feinschliff für Maps, Arrays & Inline-HOF (`PERF-ITER-HOF`)
1. **Stack-Profilierung von `Xslt30FeatureBenchmark.dagnyMapsArraysHof`:**
   - Führe `./gradlew --no-daemon :test-harness:jmh -PjmhArgs="-f 1 -wi 2 -w 500ms -i 3 -r 500ms -prof stack:lines=8 .*Xslt30FeatureBenchmark\.dagnyMapsArraysHof"` aus und identifiziere die Top-3-CPU-Hotspots (z. B. `ArrayHofFunctions.forEach`, `HigherOrderFunctions.filter`/`foldLeft`, `MapFunctions.merge`/`put`, Inline-Closure-Frame-Bindung oder `MapItem`-Lookup `$m('weighted')`).
2. **Gezielte Optimierung der Top-Hotspots:**
   - Reduziere per-Call-Overhead in `FunctionItem.invoke(...)` / Inline-Function-Aufrufen (direkte `Controller`-Weitergabe ohne wiederholte `ScopedValue`-Bindung, Vermeidung unnötiger `List<Sequence>`-Wrapper bei 1- und 2-Argument-HOFs wie `filter` / `array:for-each` / `fold-left`).
   - Prüfe `MapItem`-Lookup (`$m('score')`, `$m('weighted')`) auf unnötige Typ-/Collation-Checks bei reinen `StringValue`-Keys unter Codepoint-Collation.
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-filter"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-fold-left"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="map-merge"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="array-for-each"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*Xslt30FeatureBenchmark\.(dagny|saxon)(GroupingAndIterate|MapsArraysHof)"`
   - Commit: `perf(runtime): streamline HOF 1/2-arg invocation and string-key map lookups`

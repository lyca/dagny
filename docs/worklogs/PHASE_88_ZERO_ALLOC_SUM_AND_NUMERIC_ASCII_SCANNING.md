# Session Context: Phase 88 – Zero-Alloc ASCII-Zahlenscanner in `MathFunctions.sum` / `avg` (`PERF-SUM`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 88** der Dagný-Architektur-Roadmap: **Eliminierung der Per-Node-`String`-Allokationen (`store.getStringValue(id)`) und des `FloatingDecimal.parseDouble`-Overheads in [`MathFunctions.sum`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java#L499-L529) (und analog `avg`) durch direktes Zero-Alloc-Lesen von `store.getRawValue(...)` mit schnellem ASCII-Integer/Dezimal-Scanner**, um die letzte Lücke in `PatternAndKeyDispatchBenchmark.dagnyKeyLookup` (aktuell `5,06 ms` vs. Saxon-HE `3,12 ms`) zu schließen.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % W3C F&O 3.1 `fn:sum` / `fn:avg` / `xs:double`-Konformität:**
   - Alle Knotenarten müssen exakt spezifikationskonform behandelt werden:
     - `COMMENT`, `PROCESSING_INSTRUCTION`, `NAMESPACE` → `FORG0006` (TypeError).
     - `ATTRIBUTE` und `TEXT` → Textwert direkt über `store.getRawValue(id)`.
     - `ELEMENT` mit **genau einem `TEXT`-Kind** (und keinen weiteren Kindern) → Textwert direkt über `store.getRawValue(firstChild)` ohne `StringBuilder`/`getStringValue(id)`-Allokation!
     - `ELEMENT` mit 0 oder mehreren Kindern / verschachtelten Elementen → regulärer Fallback über `store.getStringValue(id)`.
   - **Numerische Präzision (IEEE-754 exakt!):**
     - Der schnelle ASCII-Scanner darf nur exakte Werte übernehmen, die verlustfrei in IEEE-754 `double` abbildbar sind:
       - Optionales führendes/nachlaufendes XML-Whitespace (`' '`, `'\t'`, `'\r'`, `'\n'`), optionales Vorzeichen `+`/`-` (Achtung: `-0` → `-0.0`!), bis zu 15 signifikante Dezimalziffern (optional mit Dezimalpunkt und einfachem kleinem Bruchanteil ohne Rundungsambiguität, z. B. ganze Zahlen bis `15` Ziffern exakt in `long` → `(double) val`, oder einfache Dezimalzahlen mit `<= 15` Gesamtziffern und kleinem Skalierungsfaktor `POW10[fracDigits]` genau wenn `fracDigits <= 15` — bei `e`/`E`, `NaN`, `INF`, `+INF`, `-INF`, > 15 Ziffern oder ungültigen Zeichen sofort Fallback auf `parseSumDouble(raw.toString())`, damit `FORG0001` und IEEE-754-Rundung zu 100 % bit-identisch zu `Double.parseDouble` bleiben!).
2. **Keine `ThreadLocal`s / keine `synchronized`-Blöcke** (`ArchitectureMetricsTest`).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, QT3 `fn-sum` & `fn-avg`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `PatternAndKeyDispatchBenchmark.dagnyKeyLookup` und `Xslt30FeatureBenchmark.dagnyGroupingAndIterate`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** `MathFunctions.java` steht bei 667 LOC (unter 850 LOC halten; Scanner ggf. in bestehendem `XsCastHelper` oder einer kleinen package-private Hilfsklasse unterbringen); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-SUM`)

1. **Messbefunde nach Phase 83 (`PatternAndKeyDispatchBenchmark.dagnyKeyLookup`, `-prof gc`):**
   - Phase 83 hat `dagnyKeyLookup` bereits von `10,92 ms / 10,22 MiB` auf **`5,06 ms / 3,82 MiB`** (−53,6 % Zeit, 2,7× weniger Allokation) verbessert, liegt aber noch hinter Saxon-HE (`3,12 ms / 3,33 MiB`, Faktor `0,62×`).
2. **Mit JMH `-prof stack` nachgewiesene Hauptursache:**
   ```text
   10.9%  16.4% de.lyca.dagny.runtime.fn.MathFunctions.sum
    3.5%   5.2% jdk.internal.math.FloatingDecimal.parseDouble
    3.0%   4.5% de.lyca.dagny.runtime.key.DocumentKeyIndex.populateSingleDef
    2.5%   3.7% jdk.internal.math.FloatingDecimal.readJavaFormatString
   ```
   - `DocumentKeyIndex` selbst macht nur noch ~7 % der Gesamtlaufzeit aus!
   - **Über 50 % der verbliebenen Laufzeit** entfallen auf `<hit ... sum="{sum($peers)}">` (500 Queries × 50 `<product>`-Peers = 25.000 Elemente pro Aufruf).
   - In [`MathFunctions.java#L515-L527`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java#L515-L527) ruft `sum(NodeSequence)` für jeden Knoten `parseSumDouble(store.getStringValue(id))` auf:
     - `store.getStringValue(id)` allokiert für jedes der 25.000 `<product>`-Elemente einen Wegwerf-`String` (obwohl jedes `<product>` nur ein einziges Textkind besitzt!).
     - `Double.parseDouble` durchläuft jedes Mal `FloatingDecimal.readJavaFormatString`.

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 88.1: Zero-Alloc `CharSequence`-Scanner & Single-Text-Element-Fast-Path in `MathFunctions.sum` / `avg` (`PERF-SUM`)
1. **Schneller `CharSequence`-Double-Parser (in [`XsCastHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java) oder `MathFunctions.java`):**
   - Implementiere `static double parseSumDouble(CharSequence raw)`:
     - Trimme führendes/nachlaufendes XML-Whitespace über Index-Grenzen (`start`, `end`) ohne `String.trim()`-Allokation!
     - Wenn leer → Fallback auf `parseSumDouble(String)` (wirft `FORG0001`).
     - Scanne optionales `+`/`-`, bis zu 15 Ziffern vor/nach optionalem `.` in `long mantissa` + `int fracDigits`:
       - Wenn gültig und `totalDigits <= 15` (für ganze Zahlen `fracDigits == 0`: exakt `(double) mantissa`, mit `-0.0` bei negativem Vorzeichen und `mantissa == 0`; für Dezimalzahlen mit `fracDigits <= 15` und `mantissa <= 9_007_199_254_740_991L` (2^53−1): `((double) mantissa) / POW10[fracDigits]`, was gemäß IEEE-754 exakt ist, da sowohl `mantissa` als auch `10^k` für `k <= 22` exakt als `double` darstellbar sind!).
       - Bei allem anderen (`e`/`E`, `NaN`, `INF`, > 15 Ziffern, ungültige Zeichen): Fallback `parseSumDouble(raw.toString())`.
2. **Zero-Alloc-Knotenwert-Extraktion in [`MathFunctions.sum`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/MathFunctions.java#L499-L529) (und `avg` `#L213`):**
   - Ergänze eine kompakte Hilfsmethode `static CharSequence fastNodeTextOrNull(NodeStore store, int id, byte kind)`:
     - `kind == NodeKind.ATTRIBUTE || kind == NodeKind.TEXT` → `return store.getRawValue(id);`
     - `kind == NodeKind.ELEMENT`: Prüfe `int fc = store.getFirstChild(id);` — wenn `fc != NodeStore.NULL_NODE && store.getNextSibling(fc) == NodeStore.NULL_NODE && store.getNodeKind(fc) == NodeKind.TEXT` → `return store.getRawValue(fc);`
     - Sonst `return null;` (Fallback auf `store.getStringValue(id)`).
   - Nutze `fastNodeTextOrNull` in `sum(NodeSequence, Sequence)` und ergänze denselben Fast-Path für `avg(NodeSequence)`.
3. **Tests & JMH-Verifikation:**
   - Unit-Tests in `MathFunctionsTest`: ganze Zahlen, negative Zahlen, `-0` / `-0.0`, Dezimalzahlen (inkl. Vergleich gegen `Double.parseDouble` auf Präzisionsgrenzen wie `0.1`, `12.345`, `15`-stellige Werte, `16+`-stellige Werte → Fallback), `INF`, `-INF`, `NaN`, führendes/nachlaufendes Whitespace, Elemente mit gemischten/mehreren Kindknoten, `FORG0001`, `FORG0006` (Comment/PI/Namespace).
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-sum"`
   - `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="fn-avg"`
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms .*(PatternAndKeyDispatchBenchmark\.(dagny|saxon)KeyLookup|Xslt30FeatureBenchmark\.(dagny|saxon)GroupingAndIterate)"`
   - Commit: `perf(runtime): avoid String allocation and FloatingDecimal overhead in MathFunctions.sum and avg`

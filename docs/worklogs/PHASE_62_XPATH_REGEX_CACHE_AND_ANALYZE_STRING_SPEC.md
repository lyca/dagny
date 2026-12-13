# Session Context: Phase 62 – Zentraler `XPathRegexCache`, `XTDE1150` in `xsl:analyze-string` & statische `Pattern`-Konstanten (`HIGH-PERF3`, `MEDIUM-SPEC2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 62** der Dagny-Architektur-Roadmap: **Einführung eines zentralen, thread-sicheren, nach oben begrenzten Regex-Caches (`XPathRegexCache`) zur Vereinheitlichung und Beschleunigung von [`StringFunctions`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/StringFunctions.java#L425-L438), [`AnalyzeStringFunction`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/AnalyzeStringFunction.java#L39-L65) und [`GroupingRuntime`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L449-L476), Behebung des fehlenden `XTDE1150`-Checks (Zero-Length-Match) sowie doppelter Flags (`XTDE1145`) in `xsl:analyze-string`, und Beseitigung der Inline-`Pattern.compile`-Aufrufe in [`DateTimeFunctions`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeFunctions.java#L92) und [`DateValue`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/DateValue.java#L76)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Thread-Safe, Lock-Free & Bounded Caching:** Kein `synchronized` (wird von `ArchitectureMetricsTest` erzwungen), kein unbegrenztes Memory-Leak bei dynamisch generierten Regex-Mustern (bounded `ConcurrentHashMap` analog [`WoodstoxFactoryCache`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/loader/WoodstoxFactoryCache.java) mit Eviction/Cap, z. B. 512 Einträge).
2. **Spezifikationskonforme Fehlercodes:**
   - XPath/F&O 3.1 (`fn:matches`, `fn:replace`, `fn:tokenize`, `fn:analyze-string`): ungültige/doppelte Flags → `FORX0001`, ungültiger Regex → `FORX0002`, Zero-Length-Match in `fn:replace`/`fn:tokenize`/`fn:analyze-string` → `FORX0003`.
   - XSLT 3.0 §15.2 (`xsl:analyze-string`): ungültige/doppelte Flags → `XTDE1145`, ungültiger Regex → `XTDE1140`, Regex matcht leeren String → **`XTDE1150`**.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `analyze-string` und QT3 `fn-matches`/`fn-replace`/`fn-tokenize`/`fn-analyze-string`) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF3`, `MEDIUM-SPEC2`)

1. **`HIGH-PERF3` (3× duplizierte, ungecachte Regex-Übersetzung & `Pattern.compile` auf jedem Aufruf):**
   - [`StringFunctions.compileXPathRegex`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/StringFunctions.java#L425-L438) ruft bei **jedem** `fn:matches()`, `fn:replace()` und `fn:tokenize()` erneut `XPathRegexTranslator.translate(...)` + `Pattern.compile(...)` auf.
   - [`AnalyzeStringFunction.analyzeString`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/AnalyzeStringFunction.java#L39-L65) dupliziert Flag-Parsing, `XPathRegexTranslator.translate`, `Pattern.compile` und `computeGroupParents` ungecacht auf jedem Aufruf.
   - [`GroupingRuntime.doPrepareAnalyzeStringSegments`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L449-L476) dupliziert denselben Block ein drittes Mal ungecacht.
   - [`DateTimeFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeFunctions.java#L92) (`#L92`, `#L135`, `#L179`) und [`DateValue.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/DateValue.java#L76) kompilieren `Pattern.compile("([+-])(\\d\\d):(\\d\\d)$")` inline statt eine `private static final Pattern`-Konstante zu nutzen.
2. **`MEDIUM-SPEC2` (Fehlendes `XTDE1150` & fehlender Duplicate-Flag-Check in `xsl:analyze-string`):**
   - In [`GroupingRuntime.doPrepareAnalyzeStringSegments`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L449-L498) wird `pattern.matcher("").matches()` **nie** geprüft (`XTDE1150` existiert im gesamten Repository nicht). Ein `xsl:analyze-string` mit `regex="a*"` oder `regex=""` liefert falsche Leertreffer statt `XTDE1150` zu werfen.
   - Die Flag-Schleife (`#L451-L464`) lehnt doppelte Flags (z. B. `flags="ii"`) nicht ab — prüfe gegen W3C `analyze-string`-Tests, ob doppelte Flags laut XSLT 3.0 §15.2 / F&O 3.1 §5.6.1 `XTDE1145` werfen oder zulässig sind, und richte es exakt nach Spec & W3C-Testsuite aus.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 62.1: Zentraler bounded `XPathRegexCache` & Bereinigung von `DateTimeFunctions`/`DateValue` (`HIGH-PERF3`)
1. **Neue Klasse `XPathRegexCache` in `de.lyca.dagny.runtime.fn.regex` (`<= 180 LOC`):**
   - `record RegexKey(String regex, int flags)` → gecachter `CompiledRegex(Pattern pattern, boolean matchesEmpty, int[] groupParents)` (oder `groupParents` lazy/optional nur für `fn:analyze-string`).
   - `parseFlags(String flagsStr, String invalidFlagErrorCode)`: einheitliches Flag-Parsing für `FORX0001` und `XTDE1145` (inkl. Prüfung der W3C-Semantik für doppelte Flags).
   - `compile(String regex, int flags, String invalidRegexErrorCode)`:
     - Schlägt in einer bounded `ConcurrentHashMap<RegexKey, CompiledRegex>` nach (z. B. `MAX_ENTRIES = 512`, lock-free Size-Cap oder periodischer Eviction-Reset ohne `synchronized`).
     - Berechnet `matchesEmpty = pattern.matcher("").matches()` **einmalig** beim Kompilieren (spart auch den wiederholten `pattern.matcher("").matches()`-Aufruf bei `fn:replace`, `fn:tokenize`, `fn:analyze-string` und `xsl:analyze-string`!).
     - Ungültige Regex-Strings werden **nicht** gecacht und werfen sauber `DynamicError(invalidRegexErrorCode, ...)`.
2. **Umstellung der Aufrufer:**
   - [`StringFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/StringFunctions.java#L391-L470): Delegiere `parseRegexFlagString` und `compileXPathRegex` an `XPathRegexCache`.
   - [`AnalyzeStringFunction.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/AnalyzeStringFunction.java#L39-L65): Delegiere an `XPathRegexCache` (inkl. gecachtem `matchesEmpty` und `groupParents`).
   - [`DateTimeFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeFunctions.java#L92) (`#L92`, `#L135`, `#L179`) & [`DateValue.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/DateValue.java#L76): Extrahiere eine gemeinsame `static final Pattern OFFSET_SUFFIX_PATTERN = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$")` (z. B. in `DateValue`) und entferne alle 4 Inline-`Pattern.compile`-Aufrufe.
3. **Tests & Commit:**
   - Unit-Tests in `XPathRegexCacheTest`: Referenzgleichheit bei wiederholter Kompilierung, Bound-Verhalten bei > 512 eindeutigen Mustern, Nebenläufigkeit mit Virtual Threads, Fehlercode-Mapping (`FORX0002` vs. `XTDE1140`), und Mikro-Benchmark/Budget-Test (10 000× `fn:matches` mit komplexem Unicode-XPath-Regex < 100 ms).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): add bounded XPathRegexCache and eliminate inline Pattern.compile in hot paths`

### Schritt 62.2: Vereinheitlichung in `GroupingRuntime.doPrepareAnalyzeStringSegments` & Spec-Verifikation (`MEDIUM-SPEC2`)
1. **Spec- & W3C-Audit-Befund (Korrektur gegenüber ursprünglicher Annahme):**
   - **Zero-Length-Match (`XTDE1150`):** `XTDE1150` war ausschließlich eine XSLT-2.0-Regel und wurde in **XSLT 3.0 §15.2** abgeschafft (vgl. W3C-Testsuite `error-1150a.xsl`: *"regex matches zero-length string. No longer an error in 3.0"*, `spec="XSLT20"`). Die XSLT-3.0-Tests `analyze-string-090b` (`regex="^[\t ]*$"`), `analyze-string-091b` (`regex=""`) und `analyze-string-092` (`spec="XSLT30+"`) verlangen ausdrücklich, dass Zero-Length-Matches in `xsl:analyze-string` erlaubt sind (53/53 = 100 % in `expected-pass.txt`). Daher wird in `GroupingRuntime` **kein** `XTDE1150` geworfen; `FORX0003` bleibt für F&O 3.1 (`fn:replace`, `fn:tokenize`, `fn:analyze-string`) über das gecachte `CompiledRegex.matchesEmpty()` aktiv.
   - **Wiederholte Flags:** Gemäß **F&O 3.1 §5.6.2** und **XSLT 3.0 §15.2** (*"Letters may appear in any order and may be repeated"*) sowie W3C-Test `analyze-string-071` (`flags="mixxxm"`, `flags="ssmixxxm"`) sind doppelte gültige Flags zulässig; nur unbekannte Zeichen werfen `FORX0001` bzw. `XTDE1145`.
   - **Leerer Eingabestring (`select=""` / `select="()"`):** Nach Validierung von `regex` (`XTDE1140`) und `flags` (`XTDE1145`) liefert `doPrepareAnalyzeStringSegments` bei leerem Eingabestring sofort eine leere Segmentliste, sodass gemäß XSLT 3.0 §15.2 weder `xsl:matching-substring` noch `xsl:non-matching-substring` ausgeführt werden.
2. **Umstellung von [`GroupingRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L430-L500):**
   - Ersetze den duplizierten Flag-/Compile-Block durch `XPathRegexCache.parseFlags(flagsStr, "XTDE1145")` und `XPathRegexCache.compile(regexStr, patternFlags, "XTDE1140")`.
3. **W3C-Verifikation & Tests:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="analyze-string"` → 53/53 (100.0 %), Null Regressionen; `error-1140a` und `error-1145a` grün.
   - Dedizierte Tests in [`AnalyzeStringTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/AnalyzeStringTest.java) für statische/dynamische Zero-Length-Pattern (XSLT-3.0-konform erlaubt + leerer Input → leere Ausgabe), wiederholte Flags (`flags="iixx"`), invalide Flags (`XTDE1145`) und invalide Regexes inkl. XPath-Translator-Fehler (`XTDE1140`).
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(runtime): unify xsl:analyze-string regex caching via XPathRegexCache`

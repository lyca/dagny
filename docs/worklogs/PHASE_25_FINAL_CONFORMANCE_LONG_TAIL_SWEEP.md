# Session Context: Phase 25 – Finaler W3C XSLT 3.0 & QT3 Long-Tail-Sweep (> 99,3 % XSLT 3.0 & > 98 % QT3)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 25** der Dagny-Architektur-Roadmap: **Systematisches Abräumen der verbliebenen Klein-Cluster in W3C XSLT 3.0 (< 80 verbleibende Fälle, Ziel > 99,3 % Pass-Rate) und QT3 XPath 3.1 (Ziel > 98 % Pass-Rate) sowie abschließende Architektur- und Performance-Verifikation**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (25.1, 25.2, 25.3, 25.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Nach Abschluss der Phasen 21–24 verbleiben nur noch kompakte, gut isolierte Rest-Cluster:

### A. W3C XSLT 3.0 Rest-Cluster (~90 verbleibende Tests von 10.916):
- **`error` (9 Fehler):** Spezifische statische/dynamische Fehlercodes (z. B. `XTSE*`, `XTDE*`, `XTTE*`).
- **`sx-UnionExpr` (6 Fehler):** Streamability-Analyse für `UnionExpr` (`|`) auf gestreamten Sequenzen.
- **`namespace` (6 Fehler) & `attribute` (5 Fehler):** Namespace-Fixup bei kopierten/konstruierten Knoten (`xsl:namespace`, `xsl:attribute`, `xsl:copy`), `xmlns`-Präfix-Konflikte (`XTDE0865`, `XTDE0835`, `XTDE0430`).
- **`system-property` (5 Fehler):** `xsl:is-schema-aware`, `xsl:supports-streaming`, `xsl:supports-dynamic-evaluation` (inkl. `XTDE3175` in `system-property-014b`), `xsl:product-version`.
- **`docbook` (4 Fehler):** Reales DocBook-Stylesheet! `docbook-001`/`002` scheitern an `[XTSE0660] Duplicate named template 'entry' with the same import precedence` (Diamond-Include über denselben URI darf ein zweites Mal eingebundenes Modul nicht als Duplikat mit derselben Import-Precedence behandeln, oder `xsl:include`-Dedup bei identischer Precedence prüfen!), `docbook-003` scheitert an Fragment-Identifier in `document()`.
- **`initial-template` (4 Fehler), `override` (4 Fehler), `key` (4 Fehler), `select` (4 Fehler), `xpath-default-namespace` (3 Fehler), `type` (3 Fehler), `output` (3 Fehler), `math` (3 Fehler), `construct-node` (3 Fehler), `call-template` (3 Fehler):** Kleinere, präzise Spec-Randfälle.

### B. QT3 XPath 3.1 Rest-Cluster (~250 verbleibende echte XPath-3.1-Fälle):
- **`prod-NamedFunctionRef` (37 Fehler) & `fn-function-lookup` (24 Fehler):** Kontextabhängige Funktionen über NamedFunctionRef / `function-lookup`, reservierte Funktionsnamen (`if#1`, `typeswitch#1` -> `XPST0003`), und Fokus-Capture bei `fn:position#0`, `fn:last#0`, `fn:base-uri#0`, `fn:root#0`, `fn:name#0`, `fn:string#0`.
- **`prod-ArrowPostfix` (30 Fehler):** Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/prod/ArrowPostfix` (verursacht durch `Qt3toXSLT3converter.xsl`-Serialisierung des `=>`-Operators oder fehlende Arrow-Chaining-Regeln für `=> $var(...)` / `=> (expr)(...)`!).
- **`fn-QName` (16 Fehler) & `prod-AxisStep` (14 Fehler):** Strikte QName-Lexikalprüfung (`FOCA0002` / `FONS0004` bei `fn:QName($uri, $qname)` wenn `$uri = ""` und `$qname` ein Präfix enthält, oder ungültige NCName-Zeichen!) sowie `AxisStep`-Edge-Cases (`document-node(element(a))`, `attribute(*, xs:untypedAtomic)`).

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 25.1: W3C XSLT 3.0 Core-Cluster (`docbook`, `initial-template`, `system-property`, `namespace`, `attribute`, `key`, `override`)
1. **Untersuche und behebe diese 7 W3C-XSLT-3.0-Test-Sets (~33 Tests):**
   - `docbook` (4): Prüfe Diamond-`xsl:include`-Handling (`docbook-001`, `002`) und `docbook-003`/`004`.
   - `initial-template` (4): Prüfe `initial-template-002`, `003`, `004` (Parameter-Übergabe an das Initial-Template, `xsl:initial-template`-Default-Parameter, `XTDE0700`).
   - `system-property` (5): Prüfe `system-property-012`, `014b`, `018` etc.
   - `namespace` (6) & `attribute` (5) & `construct-node` (3): Prüfe Namespace-Fixup und Attribut-Konstruktion.
   - `key` (4), `override` (4), `call-template` (3), `select` (4).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest` auf den betroffenen Sets aus.
   - **Commit:** `fix(compiler,runtime): resolve remaining W3C XSLT 3.0 docbook, initial-template, namespace, and attribute gaps`

### Schritt 25.2: W3C XSLT 3.0 Error-Codes & Streamability-Rest (`error`, `sx-UnionExpr`, `xpath-default-namespace`, `type`, `output`)
1. **Untersuche und behebe die verbleibenden W3C-Cluster (~25 Tests):**
   - `error` (9): Gezielte Prüfung der 9 fehlenden/abweichenden W3C-Fehlercodes.
   - `sx-UnionExpr` (6): Vervollständigung der Streamability-Regeln für `UnionExpr` in `XPathStreamabilityAnalyzer` / `StreamabilityChecker`.
   - `xpath-default-namespace` (3), `type` (3), `output` (3), `math` (3).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest` auf den betroffenen Sets aus.
   - **Commit:** `fix(compiler,runtime): close remaining W3C XSLT 3.0 error, sx-UnionExpr, and xpath-default-namespace gaps`

### Schritt 25.3: QT3 Rest-Cluster (`prod-NamedFunctionRef`, `fn-function-lookup`, `fn-QName`, `prod-AxisStep`, `prod-ArrowPostfix`)
1. **Untersuche und behebe die Top-QT3-Rest-Cluster (~100 Tests):**
   - `prod-NamedFunctionRef` (37) & `fn-function-lookup` (24): Fokus-Capture für 0-stellige und kontextabhängige Funktionen (`position#0`, `last#0`, `string#0`, `name#0`, `local-name#0`, `namespace-uri#0`, `number#0`, `string-length#0`, `normalize-space#0`, `root#0`, `base-uri#0`, `document-uri#0`, `id#1`, `lang#1`) zum Zeitpunkt der Funktionsreferenz-Erstellung (`FocusSnapshot`) gemäß XPath 3.1 Section 3.1.6!
   - `fn-QName` (16): Strikte Validierung von `fn:QName($paramURI, $paramQName)` (`FOCA0002` bei ungültigem lexical QName, `FONS0004` bei Präfix ohne URI).
   - `prod-AxisStep` (14) & `prod-ArrowPostfix` (30): Prüfe `XPath31.g4` / `XPathParser` für `=> $f(...)` und `(expr) => ...` sowie die 14 `AxisStep`-Fälle.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test` auf diesen Sets aus.
   - **Commit:** `fix(compiler,runtime): close remaining QT3 NamedFunctionRef, function-lookup, fn:QName, and AxisStep gaps`

### Schritt 25.4: Finales Gesamt-Audit, JMH-Smoke-Check & Finales Baseline-Update
1. **Abschluss-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Führe die Benchmark-Smoke-Tests (`./gradlew :test-harness:test`) aus, um sicherzustellen, dass keine Performance-Regression eingeschleppt wurde.
   - Dokumentiere die finalen Pass-Raten (W3C XSLT 3.0 und QT3 XPath 3.1) übersichtlich in der Commit-Message.
2. **Commit:** `test(w3c,qt3): update final conformance baselines after completing Phases 21-25`

# Session Context: Phase 36 – Error-QName-Ehrlichkeit & Test-Harness-Härtung (`HIGH-S1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 36** der Dagny-Architektur-Roadmap: **Bereinigung sämtlicher „Dual-Error-Code“-Ausnahmen zugunsten exakt spezifizierter W3C-`StructuredQName`-Fehlercodes sowie Entfernung des Substring-Fallbacks in [`ErrorAssertion`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/ErrorAssertion.java#L14-L29), damit `<xsl:try>/<xsl:catch>` und das Test-Harness wieder echte QName-Konformität erzwingen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Keine Dual-Error-Code-Workarounds:** Eine `XsltException` darf im konstruierten Fehlercode (`StructuredQName`) **niemals** einen anderen W3C-Code als im Fehlertext (`message`) führen, um gleichzeitig zwei Fehlerabfragen zu bestehen.
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC (bzw. ihren Ratchet in [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt)) anwachsen.
4. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (`36.1`, `36.2`) mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Audit-Befund (`HIGH-S1`)

Im Architektur-Audit wurde **Dual-Error-Code-Smuggling** identifiziert, das reale W3C-Spec-Verstöße gegenüber `<xsl:try>/<xsl:catch>` verdeckt:
1. [`MapArrayRuntimeHelper.putMapConstructorEntry`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/MapArrayRuntimeHelper.java#L56) wirft bei doppelten Schlüsseln in XPath-Map-Konstruktoren (`map { 'a': 1, 'a': 2 }`):
   `throw new XsltDynamicError("XTDE3365", "Duplicate key in map constructor (XQDY0137): " + keyItem);`
   Gemäß W3C XPath 3.1 §3.11.1.1 ist jedoch **`err:XQDY0137`** vorgeschrieben (`XTDE3365` gilt ausschließlich für die XSLT-Instruktion `<xsl:map>`). Ein `<xsl:catch errors="err:XQDY0137">` schlägt dadurch fehl; QT3-Tests wie `map-keys-007` und `same-key-003` scheitern daran im `<xsl:when test="local-name-from-QName($err:code)='XQDY0137'">`.
2. Weitere Dual-Code-Stellen im Compiler:
   - [`DeclarationStaticChecker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/DeclarationStaticChecker.java#L372): `new XsltStaticError("XTDE0640", "XTSE0720: Circular reference in xsl:attribute-set: " + node)` (korrekt nach XSLT 3.0 §10.2: `XTSE0720`).
   - [`ModelBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java#L376): `new XsltStaticError("XTSE0020", "xsl:param inside xsl:function must not have tunnel attribute (XTSE0760)")` (korrekt nach XSLT 3.0 §10.3: `XTSE0760`, konsistent zu Zeilen 365 & 384).
   - [`LoaderUtils.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/LoaderUtils.java#L890) (`XTSE1660` vs. `[XTSE1650]`) und [`GroupingAndMergeInstructionBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/GroupingAndMergeInstructionBuilder.java#L380) (`XTSE1650` vs. `[XTSE1660]`).
3. [`ErrorAssertion.matchesError`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/ErrorAssertion.java#L22-L27) fällt bei abweichendem `errorCode` auf `exception.getMessage().contains(expectedErrorCode)` zurück und legitimiert damit falsche `StructuredQName`-Codes im Test-Harness.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 36.1: Korrektur der W3C-`StructuredQName`-Fehlercodes in Runtime & Compiler
1. **XPath Map-Konstruktor (`MapArrayRuntimeHelper.java`):**
   - Ändere Zeile 56 in [`MapArrayRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/MapArrayRuntimeHelper.java#L56) auf den regulären Fehlercode `"XQDY0137"` (bei unverändertem `XTDE3365` für `<xsl:map>` in [`TransformInstructionHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformInstructionHelper.java#L699-L708)).
2. **Statische Fehlercodes in `:compiler` vereinheitlichen:**
   - [`DeclarationStaticChecker.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/DeclarationStaticChecker.java#L372): `XTSE0720` als `errorCode` verwenden.
   - [`ModelBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java#L376): `XTSE0760` als `errorCode` verwenden und doppelte Code-Nennung im Nachrichtentext entfernen.
   - [`LoaderUtils.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/LoaderUtils.java#L890) und [`GroupingAndMergeInstructionBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/GroupingAndMergeInstructionBuilder.java#L380): W3C-spezifizierte Zuordnung (`XTSE1660` für `validation`/`type` auf Elementebene bei Non-Schema-Aware-Prozessor, `XTSE1650` für `xsl:import-schema`) sauber vereinheitlichen.
3. **Unit-Test für `<xsl:try>/<xsl:catch errors="err:XQDY0137">` ergänzen:**
   - Verifiziere in `:compiler` / `:runtime`, dass ein doppelter Map-Key in `map{1:'a', 1:'b'}` exakt über `err:XQDY0137` (und **nicht** `err:XTDE3365`) gefangen wird, während `<xsl:map>` weiterhin `err:XTDE3365` liefert.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py test` sowie `./scripts/gradle_compact.py :test-harness:qt3Test -PtestSet="map"` und `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="attrset"` / `function`.
   - Commit: `fix(errors): emit exact W3C QName error codes instead of dual-code messages`

### Schritt 36.2: Härtung von `ErrorAssertion` & Bereinigung der QT3-/W3C-Baselines
1. **`ErrorAssertion.matchesError` verschärfen ([`ErrorAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/ErrorAssertion.java#L14-L29)):**
   - Wenn `exception instanceof XsltException` (bzw. `errorCode != null && !errorCode.isBlank()`), darf `matchesError` **ausschließlich** den strukturierten `errorCode` vergleichen – der Substring-Check `exception.getMessage().contains(expectedErrorCode)` darf bei typisierten Engine-Exceptions nicht mehr als Fallback greifen.
   - Prüfe, ob durch diese Härtung versteckte Fehlcodes in W3C/QT3 sichtbar werden, und korrigiere deren tatsächliche Fehler-QNames an der Quelle.
2. **Abschluss-Verifikation & Baseline-Abgleich:**
   - Führe `./scripts/gradle_compact.py check` vollständig aus (W3C + QT3).
   - Nimm neu bestandene QT3-Tests (u. a. `map-for-each-007`, `map-keys-007`, `map-size-007`, `same-key-003`) bei Null-Regression in `expected-pass-qt3.txt` auf.
3. **Commit:** `test(harness): enforce strict StructuredQName matching in ErrorAssertion`

# Session Context: Phase 26 – W3C XSLT 3.0 Road to 100 % (Die letzten 31 Tests)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 26** der Dagny-Architektur-Roadmap: **Vollständiges Abräumen der letzten 31 verbleibenden Fehler in der offiziellen W3C XSLT 3.0 Testsuite (von aktuell 10.891 / 10.922 = 99,72 % auf ~100 % Konformität)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `../../scripts/gradle_compact.py` für Testläufe (z. B. `./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="<case>"` oder `-PtestSet="<set>"`).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Keine Test-Hacks:** Niemals testnamenspezifische Weichen oder Sonderfälle einbauen!
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (26.1, 26.2, 26.3) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Vollständige Liste der 31 verbleibenden W3C XSLT 3.0 Fälle

Nach Phase 25 bestehen **10.891 von 10.922** W3C XSLT 3.0 Tests (**99,72 %**). Es verbleiben exakt **31 Einzeltests** in 4 sauber abgegrenzten Bereichen:

### A. Compiler, Deklarationen, Packages & Modes (7 Tests)
1. **`tunnel/tunnel-0303`**: Wirft fälschlich `[XTSE0020] xsl:param as stylesheet parameter cannot have tunnel`. Laut XSLT 3.0 Spec ist `tunnel="no"` auf einem Top-Level `<xsl:param>` zulässig; nur `tunnel="yes"` auf einem Stylesheet-Parameter ist ein statischer Fehler (`XTSE0020`).
2. **`whitespace/whitespace-015`**: Wirft fälschlich `[XTSE0010] xsl:sort must precede any other content in xsl:apply-templates`. Vorangehende Whitespace-Textknoten, Kommentare oder Processing-Instructions vor `<xsl:sort>` (bzw. `xml:space="preserve"` Whitespace-Behandlung gemäß Spec) müssen korrekt geprüft werden.
3. **`iterate/iterate-024`**: Scheitert mit `Failed to compile stylesheet` in `tests/insn/iterate/`. Prüfe die genaue Ursache (z. B. `xsl:on-completion` / `xsl:next-iteration` Parameter-Typprüfung oder Tail-Call-Scoping).
4. **`json-to-xml/json-to-xml-typed-010`**: Scheitert mit `Failed to compile stylesheet` bei typisiertem `json-to-xml`.
5. **`use-package/use-package-108b`**: `xsl:namespace-alias` über Package-Grenzen hinweg (`Expected result to contain <out:element xmlns:out="http://example.com/out.namespace"/>`).
6. **`mode/mode-1801` & `mode/mode-1802`**: Erwarten Fehlercode `XTDE1490` (Konflikt zweier Result-Documents mit derselben Ausgabe-URI).

### B. Runtime, Node-Construction & Serialisierung (10 Tests)
7. **`result-document/result-document-0304`**: `item-separator` bei gemischter Ausgabe aus `MapItem` und `NodeItem` (`<xsl:sequence select='map{"a":22}|<elem></elem>'/>` -> `XPath result '<elem/>' does not match expected '===<elem/>'`). Der `item-separator` muss zwischen beliebigen Items der Sequenz vor der Dokument-Normalisierung eingefügt werden.
8. **`element/element-0106` & `element/element-0107`**: `xsl:element` Namespace-/QName-Auflösung und Vererbung in dynamischen/Default-Namespace-Szenarien (`Expected 'true' but got 'false'`).
9. **`copy/copy-5101`**: `xsl:copy` Namespace-Kopierverhalten (`copy-namespaces` / Default-Namespace-Bindung auf `<b>`).
10. **`sequence/sequence-0135` & `sequence/sequence-0136`**: `xsl:sequence` / Text-Merging und Attribut-Serialisierung in Dokument-Bäumen.
11. **`seqtor/seqtor-043b`**: Sequenz-Konstruktor / Typ-Coercion (`Expected '123456' but got 'false'`).
12. **`number/number-4501`**: `xsl:number` Formatierung mit spezifischem Unicode-Ziffernsystem / Gruppierungstrennzeichen.
13. **`merge/merge-077`**: Erwartet dynamischen Fehler `XTDE2220` (Input-Sequenz einer Merge-Source ist nicht gemäß den angegebenen `xsl:merge-key`-Kriterien sortiert).
14. **`variable/variable-2201`**: `xsl:variable` Auswertung / XPath-Assertion auf `<out>` (`Validation failed: XPath assertion '/out = "true"' failed`).

### C. XPath / F&O in XSLT (6 Tests)
15. **`expression/expression-0931`**: XPath-Ausdrucksauswertung in `decl/expression` (`XPath assertion '//out = "true"' failed`).
16. **`base-uri/base-uri-053`**: `fn:base-uri()` Auflösung bei kopierten/konstruierten Knoten mit `xml:base`.
17. **`collection/collection-004`**: `fn:collection()` Auflösung/Filterung im W3C-Test-Harness.
18. **`function-lookup/function-lookup-004`**: `fn:function-lookup` auf XSLT-/XPath-Kontextfunktionen oder Stylesheet-Funktionen mit Sichtbarkeit.
19. **`resolve-uri/resolve-uri-021`**: `fn:resolve-uri()` mit relativen Base-URIs / Sonderzeichen.
20. **`snapshot/snapshot-0102a`**: `fn:snapshot()` auf einem Attribut- oder Nicht-Element-Knoten und anschließende Rückgabetyp-Prüfung (`XPTY0004` in `snapshot-0102a`).

### D. Streaming-Randfälle (8 Tests)
21. **`si-attribute/si-attribute-021`**: Gestreamtes `xsl:attribute` mit Fehlercode-Prüfung.
22. **`si-for-each/si-for-each-005`**: Gestreamtes `xsl:for-each` mit sortierter/mehrfach konsumierter Posture (`Expected 'true' but got 'false'`).
23. **`si-iterate/si-iterate-005`**: Gestreamtes `xsl:iterate` (`XPath assertion 'out = "131.72"' failed`).
24. **`sx-CommaExpr/sx-comma-201`**: Streamability / Auswertung einer CommaExpr im Streaming-Modus.
25. **`sf-reverse/sf-reverse-001`**: Streamability von `fn:reverse()` (`Expected '<out/>'`).
26. **`sf-xml-to-json/sf-xml-to-json-004`**: Gestreamtes `fn:xml-to-json()` auf Teilbäumen.
27. **`stream-available/stream-available-006`**: `fn:stream-available()` Prüfung auf ungültige/nicht wohlgeformte XML-Ressource.
28. **`non-stream/non-stream-201`**: Nicht-gestreamter Fallback / Streamability-Prüfung.

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 26.1: Compiler-, Deklarations-, Package- & Mode-Fixes (7 Tests)
1. **Analysiere und behebe die 7 Compiler-/Deklarationsfälle:**
   - `tunnel-0303` (`StylesheetParser`: `tunnel="yes"` vs. `tunnel="no"` auf Stylesheet-Parametern).
   - `whitespace-015` (`StylesheetParser`: `xsl:sort`-Positionierung in `xsl:apply-templates`).
   - `iterate-024`, `json-to-xml-typed-010`, `use-package-108b`, `mode-1801`, `mode-1802`.
2. **Verifikation & Commit:**
   - Prüfe alle 7 Tests mit `./scripts/gradle_compact.py :test-harness:w3cTest -PtestCase="..."`.
   - **Commit:** `fix(compiler,runtime): resolve remaining W3C XSLT 3.0 declaration, package, iterate, and mode edge cases`

### Schritt 26.2: Runtime-, Konstruktions-, Serialisierungs- & F&O-Fixes (16 Tests)
1. **Analysiere und behebe die 10 Runtime-/Serialisierungs- und 6 F&O-Fälle:**
   - `result-document-0304`, `element-0106`, `element-0107`, `copy-5101`, `sequence-0135`, `sequence-0136`, `seqtor-043b`, `number-4501`, `merge-077` (`XTDE2220` Sortierreihenfolge-Check in `xsl:merge`), `variable-2201`.
   - `expression-0931`, `base-uri-053`, `collection-004`, `function-lookup-004`, `resolve-uri-021`, `snapshot-0102a`.
2. **Verifikation & Commit:**
   - Prüfe die betroffenen Sets (`result-document`, `element`, `copy`, `sequence`, `seqtor`, `number`, `merge`, `variable`, `expression`, `base-uri`, `collection`, `function-lookup`, `resolve-uri`, `snapshot`).
   - **Commit:** `fix(runtime): resolve remaining W3C XSLT 3.0 construction, serialization, merge, and F&O edge cases`

### Schritt 26.3: Streaming-Randfälle & W3C XSLT 3.0 Baseline-Update (8 Tests)
1. **Analysiere und behebe die 8 Streaming-Tests:**
   - `si-attribute-021`, `si-for-each-005`, `si-iterate-005`, `sx-comma-201`, `sf-reverse-001`, `sf-xml-to-json-004`, `stream-available-006`, `non-stream-201`.
2. **Gesamt-Verifikation & Baseline-Update:**
   - Führe `./scripts/gradle_compact.py :test-harness:w3cTest -PupdateExpectedPass=true` sowie `./scripts/gradle_compact.py test` aus.
   - **Commit:** `fix(compiler,runtime): resolve remaining W3C XSLT 3.0 streaming edge cases and update baseline`

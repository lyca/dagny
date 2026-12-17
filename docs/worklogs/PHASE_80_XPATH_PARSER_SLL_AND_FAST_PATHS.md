# Session Context: Phase 80 – XPath-Parser SLL-Two-Stage-Parsing, Fast-Paths & AST-Caching (`PERF-COMPILE`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 80** der Dagný-Architektur-Roadmap: **Massive Beschleunigung der Stylesheet-Kompilierung (Ziel: Faktor 3–5× schneller und deutlich geringerer Heap-Churn in `CompilerLoadingBenchmark`) durch ANTLR4 Two-Stage-Parsing (`PredictionMode.SLL` → `LL`), einen Zero-ANTLR-Fast-Path für triviale XPath-3.1-Ausdrücke in [`XPathParser.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L89-L110) sowie ein pro-Stylesheet-AST-Caching im `XsltLoader`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % XPath-3.1- & Fehlercode-Konformität (`XPST0003`, `XPST0081`):**
   - Kein Fast-Path und kein SLL-Durchlauf darf jemals ein ungültiges XPath akzeptieren, einen falschen AST erzeugen oder einen anderen Fehlercode liefern als der reguläre LL-Parser inkl. `XPathSyntaxValidator.validateTokenDelimiters(...)`!
   - Der Fast-Path darf **ausschließlich** klar abgrenzbare, kommentarfreie, eindeutige Teilmengen übernehmen (z. B. `.`, einfaches QName/NCName-Kind `title`, Attribut `@id`, Variable `$local_0`, String-/Integer-Literale, einfacher 2-Step-Pfad `a/b`) — bei jedem Sonderzeichen (`(`, `[`, `:`, `::`, `*`, `/`, `!`, `?`, `|`, Operatoren, Keywords wie `div`/`mod`/`and`/`or`/`if`/`for`/`let`/`some`/`every`/`return`/`to`/`is`/`eq`/... oder `(:`-Kommentaren) sofort an ANTLR4 delegieren!
   - Achte auf exakte `SourceLocation`-Semantik und Prefix-Auflösung (`defaultElementNamespace`, `namespaces`, `XPST0081` bei undeklariertem Prefix).
2. **Thread-Safety & Zero-`ThreadLocal`-Regel:**
   - `XPathParser` darf keine `ThreadLocal`s und keine `synchronized`-Blöcke einführen (geprüft durch [`ArchitectureMetricsTest`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)).
   - Ein AST-Cache im `XsltLoader` muss auf den einzelnen `XsltLoader`-/`ParseContext`-Lauf begrenzt sein (kein unbegrenzter globaler statischer Cache!).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `./scripts/gradle_compact.py :test-harness:qt3Test`, Checkstyle (`maxWarnings = 0`) sowie JMH-Vorher/Nachher-Messung mit `CompilerLoadingBenchmark`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC (Fast-Path sauber in eine eigene package-private Klasse `XPathFastPathParser.java`, ≤ 350 LOC, auslagern); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-COMPILE`)

1. **Messbefunde aus `CompilerLoadingBenchmark` (`-prof gc`):**
   - `templateCount = 100`:
     - `modernSinglePassIngestion`: **0,88 ms** / `806 KiB/op` (XML-Parsing ist bereits extrem schnell).
     - `modernXsltLoader`: **190 ms** / **26,6 MiB/op** (85 % der gesamten Compile-Zeit und 81 % der Allokationen!).
     - `dagnyFullCompile`: **222 ms** / **32,7 MiB/op** (`BytecodeCompiler` selbst braucht nur ~30 ms / 6 MiB).
     - Vergleich `saxonCompile`: **38,7 ms** / **5,9 MiB/op** (~5,7× schneller, ~5,5× weniger Allokation).
   - `templateCount = 300`:
     - `dagnyFullCompile`: **735 ms** / **97,0 MiB/op** vs. `saxonCompile`: **122 ms** / **17,2 MiB/op** (~6× langsamer).
2. **Ursache in [`XPathParser.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L89-L110):**
   - Jeder einzelne XPath-Ausdruck (auch triviale Ausdrücke wie `@id`, `title`, `$local_i`, `item_42`, `price > 100`) instanziiert `CharStreams.fromString`, `XPath31Lexer`, `CommonTokenStream`, `XPath31Parser`, `BaseErrorListener`, füllt den Token-Stream und läuft direkt im teuersten ANTLR4-Modus **`PredictionMode.LL`** (massive `ATNConfigSet`-/`PredictionContext`-Allokationen).
   - Identische Ausdrücke (wie `@id`, `title`, `price > 100` in allen 100/300 Templates) werden 100–300× erneut vollständig durch ANTLR4 geparst.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 80.1: ANTLR4 Two-Stage-Parsing (`SLL` → `LL`) & Per-Stylesheet-AST-Cache (`PERF-COMPILE`)
1. **Two-Stage-Prediction in [`XPathParser.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L89-L110):**
   - Stelle `parser.getInterpreter().setPredictionMode(PredictionMode.SLL)` mit `BailErrorStrategy` (ohne `ErrorListener`) als ersten Durchlauf ein.
   - Nur bei `ParseCancellationException` erfolgt `tokens.seek(0)`, `parser.reset()`, Umschaltung auf `PredictionMode.LL` + `DefaultErrorStrategy` + `errListener` und regulärer `parser.xpath()`-Durchlauf.
   - Vermeide unnötiges `stripComments` (Fast-Scan: wenn `expr.indexOf("(:") < 0`, gib `xpathExpr` direkt unverändert zurück ohne String-Allokation!).
   - Vermeide das Erzeugen anonymer `BaseErrorListener`-Objekte im SLL-Erfolgsfall (statische oder erst bei Bedarf registrierte Listener).
2. **Per-Stylesheet XPath-AST-Cache im Loader ([`LoaderPatternAvtHelper.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/LoaderPatternAvtHelper.java#L125) / `ParseContext`):**
   - Cache geparste unveränderliche `XPathNode`-ASTs innerhalb eines einzelnen `XsltLoader`-Laufs anhand des Schlüssels `(expr, defaultElementNamespace, namespaces)` (wobei identische `Map`-Instanzen über `IdentityHashMap`/Referenzgleichheit + Wertgleichheit extrem billig nachzuschlagen sind).
   - Verifiziere, dass `XPathNode`-ASTs vollständig unveränderlich sind (keine mutierten Felder nach dem Parsen — bei `StylesheetStaticAnalyzer` werden Kopien/neue Knoten erzeugt).
3. **Tests & Commit:**
   - Unit-Tests für SLL→LL-Fallback (mehrdeutige XPath-3.1-Konstrukte wie Funktionsaufrufe mit reservierten Namen `if(...)`, `node()`, Typ-Tests `element(a, b)`, Kommentare `(: ... :)`, Syntaxfehler `XPST0003`).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(compiler): use ANTLR4 SLL-first prediction and per-stylesheet AST caching in XPathParser`

### Schritt 80.2: Zero-ANTLR Fast-Path-Parser `XPathFastPathParser` (`PERF-COMPILE`)
1. **Neue package-private Klasse `compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathFastPathParser.java` (≤ 350 LOC):**
   - Implementiere einen reinen Zeichen-Scanner ohne ANTLR4-Objekte für die häufigsten Ausdrücke in XSLT-Stylesheets (vorab trimmen; bei `(:` sofort `null` → ANTLR4):
     - `.` → `ContextItemExpr`
     - Einfaches unpräfigiertes NCName (kein reserviertes XPath-Keyword wie `div`, `mod`, `and`, `or`, `to`, `eq`, `ne`, `lt`, `le`, `gt`, `ge`, `is`, `in`, `if`, `for`, `let`, `some`, `every`, `return`, `then`, `else`, `satisfies`, `cast`, `treat`, `instance`, `union`, `intersect`, `except`, `array`, `map`) → `PathExpr(StepExpr(CHILD, NameTest(defaultElementNamespace, name)))`
     - `@ncname` → `PathExpr(StepExpr(ATTRIBUTE, NameTest("", name)))`
     - `$ncname` → `VariableRefExpr` (und `$prefix:ncname` mit Namespace-Auflösung + `XPST0081`)
     - Einfaches String-Literal `'...'` / `"..."` (ohne Escapes) und Integer-Literal `[0-9]+` → `LiteralExpr`
     - Einfacher relativer Kind-/Attributpfad ohne Prädikate (`a/b`, `a/b/@c`, `a/b/c`) → `PathExpr`
     - Optional: Einfacher binärer Vergleich wie `ncname > 100` / `@attr = 'val'` nur, wenn er garantiert 100 % AST-identisch zum ANTLR4-Ergebnis ist.
   - Integriere `XPathFastPathParser.tryParse(exprStr, defaultElementNamespace, namespaces)` am Anfang von `XPathParser.parse(...)`; bei `null` regulärer SLL→LL-ANTLR4-Pfad.
2. **Paritäts-Tests & Benchmark-Verifikation:**
   - Schreibe einen systematischen Paritätstest `XPathFastPathParserTest`, der für alle unterstützten und grenzwertigen Ausdrücke (`if`, `node`, `text`, `a:b`, `@xml:id`, `'a''b'`, `1.5`, `a//b`, `a[1]`, `(:c:)a`) prüft, dass `tryParse(...)` entweder `null` liefert oder einen strukturell **100 % identischen** `XPathNode` wie der vollständige ANTLR4-Parser erzeugt!
   - `./scripts/gradle_compact.py check`
   - `./scripts/gradle_compact.py :test-harness:qt3Test`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhGc -PjmhArgs="-f 1 -wi 3 -w 500ms -i 5 -r 500ms .*CompilerLoadingBenchmark\.(modernXsltLoader|dagnyFullCompile|dagnyJaxpNewTemplates|saxonCompile)"`
   - Commit: `perf(compiler): add zero-ANTLR fast path for trivial XPath expressions in XPathParser`

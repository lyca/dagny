# Session Context: Phase 42 – ANTLR4-Grammatik-Bereinigung & vollständiger Pattern-Bytecode (`MEDIUM-P5`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 42** der Dagny-Architektur-Roadmap: **Ablösung der drei zeichenbasierten Pre-Parser-String-Normalisierer (~1.408 LOC) vor ANTLR4 durch saubere Grammatik- und Lexer-Regeln in `XPath31.g4` sowie Überführung verbleibender Hybrid-Interpreter-Fallbacks (komplexe Multi-Step-Patterns und typisierte `KindTest`s) in direkten JVM-Bytecode**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Präzise Diagnostics:** Syntaxfehler (`XPST0003`) müssen exakte Zeilen- und Spaltenangaben auf dem unverfälschten Benutzer-XPath liefern (keine Verschiebung durch String-Rewriting).
2. **Qualitäts-Gate (Null Regressionen):** Alle `20.177+` QT3-Tests und `10.919+` W3C-Tests (`./scripts/gradle_compact.py check`) müssen nach jedem Teilschritt grün bleiben.
3. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; `XPathParser` (aktuell im Baseline-Ratchet von [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt)) darf nicht wachsen, sondern soll schrumpfen!
4. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`MEDIUM-P5` & Rest-Interpreter-Brücken)

1. **`MEDIUM-P5` (Fragile Pre-Parser-String-Normalisierung vor ANTLR4):**
   - [`XPathParser.parse`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L153-L155) schaltet vor `CharStreams.fromString(...)` eine Kette von über `1.400 LOC` zeichenweiser String-Manipulation:
     - [`XPathConverterNormalizer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathConverterNormalizer.java) (426 LOC),
     - [`XPathArrowNormalizer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathArrowNormalizer.java) (508 LOC),
     - [`XPathUnaryLookupNormalizer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathUnaryLookupNormalizer.java) (474 LOC).
   - Diese Normalisierer parsen manuell Klammer-/Anführungszeichen-Tiefe (`splitConcatenatedFunctions`, `parseSwallowedArgs`, `normalizeAxisGluedArrow`), verzerren Spaltenpositionen (`charPositionInLine`) bei `XPST0003` und duplizieren Parser-Verantwortung.
2. **Verbleibende Hybrid-Interpreter-Pfade in Pattern- und Path-Codegen:**
   - [`PatternBytecodeCompiler.emitPatternCheck`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java#L163-L178) delegiert komplexe Multi-Step-Patterns (z. B. mit `following-sibling::`, `preceding-sibling::` oder Nicht-Knoten-Patterns) noch an `PatternMatcher.matches(...)` via [`CompilerRuntimeBridge`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/CompilerRuntimeBridge.java#L41-L55).
   - [`XPathPathBytecodeCompiler.isSupportedKindTest`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPathBytecodeCompiler.java#L113-L128) lehnt präfixbehaftete `KindTest`s (`element(ns:foo)`, `attribute(ns:bar)`) noch ab und fällt auf `XPathEvaluator` zurück.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 42.1: Überführung der Normalisierer-Logik in die ANTLR4-Grammatik (`XPath31.g4`) (`MEDIUM-P5`)
1. **Unäre Lookups (`?key`, `?*`, `?1`, `?()`) und Arrow-Expressions (`=>`) nativ in `XPath31.g4` abbilden:**
   - Analysiere alle Edge-Cases von `XPathUnaryLookupNormalizer` und `XPathArrowNormalizer` (inkl. `UnaryLookup-011`/`012`, `FunctionCall-044` aus der QT3-Suite sowie verschachtelte `=>`-Ketten nach Achsenvorkommen) und löse diese über eindeutige ANTLR4-Parser-Produktionen bzw. kontextsensitive Lexer-Predicates / Token-Lookahead auf.
2. **Schrittweise Abschaltung der Normalisierer:**
   - Entferne zuerst `XPathUnaryLookupNormalizer`, dann `XPathArrowNormalizer` und anschließend `XPathConverterNormalizer` vollständig aus [`XPathParser.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/XPathParser.java#L153-L155), sobald alle `20.177+` QT3-Tests ohne Regression bestehen.
   - Ergänze einen Unit-Test, der exakte `line:column`-Positionen für `XPST0003`-Syntaxfehler hinter `=>`- und `?`-Konstrukten verifiziert.
3. **Commit:** `refactor(xpath): move arrow, unary-lookup, and keyword disambiguation natively into XPath31.g4`

### Schritt 42.2: Vollständiger Bytecode für präfixbehaftete `KindTest`s & komplexe Patterns + `11_risks`-Update
1. **Präfixbehaftete `KindTest`s im [`XPathPathBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathPathBytecodeCompiler.java#L113-L128):**
   - Übergebe `NamespaceContext` / aufgelöste `uri` + `localName` an `KindTest`-Codegen statt präfixbehaftete Namen (`mn.indexOf(':') >= 0`) auf `XPathEvaluator` zurückzuwerfen.
2. **Direkte Bytecode-Emission für verbleibende Achsen-Patterns ([`PatternBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/PatternBytecodeCompiler.java#L163-L178)):**
   - Kompiliere Geschwister-Achsen-Patterns (`preceding-sibling`, `following-sibling`) und Atom-/Array-/Map-Item-Patterns direkt in Bytecode, sodass der AST-Interpreter im regulären Transform-Hot-Path nur noch für dynamisches `xsl:evaluate` und Streaming benötigt wird.
3. **Abschluss-Verifikation & Architektur-Doku:**
   - Führe `./scripts/gradle_compact.py check` aus.
   - Aktualisiere [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) auf den abgeschlossenen Stand der Phasen 36–42.
4. **Commit:** `feat(codegen,docs): compile prefixed KindTests and remaining patterns directly to bytecode`

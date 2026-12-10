# Session Context: Phase 57 – Korrekte `TypeError`-Subtypen & Compile-Time-Präfixauflösung für `cast`/`castable` (`MEDIUM-E3`, `MEDIUM-C3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 57** der Dagny-Architektur-Roadmap: **Bereinigung sämtlicher als `DynamicError` getarnten Type-Error-Codes (`XPTY*` / `XTTE*`) im gesamten Produktionscode (u. a. in [`XdmOrderComparator`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmOrderComparator.java#L110-L163), [`XsCastHelper`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java#L109-L184), [`NodePathFunctions`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodePathFunctions.java#L39-L129) und `XPathNodePathEvaluator`) sowie Compile-Time-Präfixauflösung für `cast as` / `castable as` bei benutzerdefinierten XML-Schema-Präfixen in [`XPathTypeBytecodeCompiler`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L167-L228)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Strikt korrekte Exception-Kategorisierung:** Jeder W3C-Type-Error-Code (`XPTY*`, `XTTE*`) muss als [`TypeError`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/TypeError.java) geworfen werden, jeder statische Fehler (`XPST*`, `XTSE*`) als [`StaticError`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/StaticError.java) und dynamische Fehler (`XPDY*`, `XTDE*`, `FO*`, `XQDY*`) als [`DynamicError`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/DynamicError.java).
2. **Kein unnötiger Runtime-String-Fallback bei `cast as`/`castable as`:** Auch benutzerdefinierte Präfixe für `http://www.w3.org/2001/XMLSchema` (z. B. `xmlns:s="http://www.w3.org/2001/XMLSchema"`, `$x cast as s:integer`) werden zur Compile-Zeit auf das kanonische `AtomicType` / `AtomicItemType` vorgebunden.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-E3`, `MEDIUM-C3`)

1. **`MEDIUM-E3` (`DynamicError` statt `TypeError` für `XPTY*` und `XTTE*`):**
   - [`XdmOrderComparator.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmOrderComparator.java#L110-L112,L137-L146,L160-L163) wirft pauschal `new DynamicError(incompatibleErrorCode, ...)` — bei `xsl:merge` wird jedoch `XTTE2230` (Type Error) übergeben.
   - Ein Repo-weiter Scan zeigt weitere Stellen mit `new DynamicError("XPTY..."|"XTTE...")`:
     - [`XsCastHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java#L109,L115,L130,L133,L181,L184) (`XPTY0004`),
     - [`NodePathFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/NodePathFunctions.java#L39,L46,L53,L60,L75,L79,L101,L105,L124,L129) (`XPTY0004`),
     - [`XPathNodePathEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathNodePathEvaluator.java#L35,L90,L112,L139,L200,L216) (`XPTY0019`, `XPTY0020`, `XPTY0004`),
     - [`XPathContextFunctionEvaluator.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathContextFunctionEvaluator.java#L182,L278,L299) (`XPTY0004`, `XTTE3360`),
     - sowie ggf. weitere Treffer aus `grep -rn 'new DynamicError("XPTY\|new DynamicError("XTTE'`.
2. **`MEDIUM-C3` (`cast as` / `castable as` löst benutzerdefinierte XSD-Präfixe erst zur Laufzeit auf):**
   - [`SingleType.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast/SingleType.java#L11) speichert nur `(String targetType, boolean allowsEmpty)`.
   - [`XPathTypeBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L174-L193,L209-L228) prüft nur `XsCastHelper.stripXsPrefix(targetType)` (`xs:`, `xsd:`, `Q{http://www.w3.org/2001/XMLSchema}`). Bei benutzerdefinierten Präfixen wie `xmlns:s="http://www.w3.org/2001/XMLSchema"` (`$x cast as s:integer`) fällt der Bytecode auf `TypeValidator.castAs(ctrl, seq, targetType, allowsEmpty)` mit Runtime-String-Lookup zurück.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 57.1: Vollständige Korrektur aller `XPTY*`/`XTTE*`-Fehler auf `TypeError` (`MEDIUM-E3`)
1. **Kontextsensitiver Factory-Helper in [`XdmOrderComparator.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/XdmOrderComparator.java#L110-L163):**
   - Führe eine kompakte interne Helper-Methode `createError(String code, String msg, Throwable cause)` ein, die bei `code.startsWith("XTTE") || code.startsWith("XPTY")` einen `TypeError` und sonst einen `DynamicError` erzeugt (so liefert `xsl:merge` mit `XTTE2230` exakt `TypeError` und `xsl:sort` mit `XTDE1030` exakt `DynamicError`).
2. **Repo-weiter Sweep über alle `new DynamicError("XPTY*|"XTTE*")` & `new DynamicError("XPST*|"XTSE*")`:**
   - Suche per `grep -rn 'new DynamicError("XPTY\|new DynamicError("XTTE\|new DynamicError("XPST\|new DynamicError("XTSE' compiler/src/main/java runtime/src/main/java` und stelle sämtliche Treffer (u. a. in `XsCastHelper`, `NodePathFunctions`, `XPathNodePathEvaluator`, `XPathContextFunctionEvaluator` etc.) auf `TypeError` bzw. `StaticError` um.
   - Prüfe per `grep`, ob bestehende `catch (DynamicError ...)`-Blöcke ggf. `XPathException` fangen müssen (z. B. bei `castable as` oder `xsl:try`).
3. **Verifikation & Commit:**
   - Schreibe einen Architektur-/Guard-Test (oder prüfe per `grep` + Unit-Tests für `XdmOrderComparator`, `XsCastHelper`, `NodePathFunctions`), dass `XTTE2230` und `XPTY0004` als `TypeError` geworfen werden.
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime,compiler): throw TypeError for all XPTY/XTTE error codes instead of DynamicError`

### Schritt 57.2: Compile-Time-Präfixauflösung für `SingleType` (`cast as` / `castable as`) (`MEDIUM-C3`)
1. **Präfix-Auflösung zur Compile-Zeit in `SingleType` / `XPathTypeBytecodeCompiler`:**
   - Erweitere [`SingleType.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast/SingleType.java) (oder den Static-Binder / `XPathParser` mit `NamespaceResolver`), sodass bei bekannten `inScopeNamespaces` ein benutzerdefiniertes Präfix für `http://www.w3.org/2001/XMLSchema` bereits beim Parsen/Binden auf `Q{http://www.w3.org/2001/XMLSchema}<localName>` bzw. direkt auf `AtomicType` / `AtomicItemType` aufgelöst wird.
   - Stelle sicher, dass [`XPathTypeBytecodeCompiler.emitCast`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L167-L193) und [`emitCastableTest`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/XPathTypeBytecodeCompiler.java#L202-L228) für alle XSD-Präfixe (inkl. `xmlns:s="http://www.w3.org/2001/XMLSchema"`) den direkten `castToAtomicType`/`castToAtomicItemType`-Bytecode emittieren (und nicht in den dynamischen String-Fallback `TypeValidator.castAs` abfallen).
2. **Tests & Commit:**
   - Ergänze einen Test in `XPathBytecodeCompilerTest`: Stylesheet mit `xmlns:myxsd="http://www.w3.org/2001/XMLSchema"` (ohne `xs:`-Präfix!) mit `'42' cast as myxsd:integer`, `'42' cast as myxsd:positiveInteger?` und `'abc' castable as myxsd:date` — verifiziere sowohl Laufzeitergebnis als auch im generierten Bytecode, dass direkt `castToAtomicType`/`castToAtomicItemType` (nicht `castAs(String)`) aufgerufen wird.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(compiler): pre-bind custom XML Schema prefixes in cast and castable bytecode`

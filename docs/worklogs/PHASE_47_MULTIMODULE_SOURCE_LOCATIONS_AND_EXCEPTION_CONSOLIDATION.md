# Session Context: Phase 47 – Multi-Modul-Quellpositionen & Exception-Hierarchie-Konsolidierung (`MEDIUM-D1`, `MEDIUM-E1`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 47** der Dagny-Architektur-Roadmap: **Präzise Multi-Modul-Fehlerlokalisierung (echte importierte Modul-URI + Spaltennummer ohne Happy-Path-Overhead) in [`SourceLocationResolver`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/SourceLocationResolver.java) sowie vollständige Konsolidierung der halb migrierten Exception-Hierarchie (`XsltException` vs. `XPathException`) gemäß der `AGENTS.md`-Regel „No Backwards Compatibility Required“**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero Happy-Path Overhead:** Die Erweiterung der Quellpositionen um Modul-URI und Spaltennummer darf im fehlerfreien Transformationslauf **keine** zusätzlichen Heap-Allokationen und keine `Controller`-Mutationen erzeugen — Auflösung erfolgt strikt lazy im Fehlerpfad.
2. **Eine kanonische Exception-Hierarchie:** Keine parallelen Legacy-Shims (`Retained for backwards compatibility`) mehr. Entscheide dich für eine einzige, `sealed`/sauber strukturierte QName-Exception-Hierarchie und migriere alle Call-Sites direkt.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; bestehende Klassen unter [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) halten.
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer). Niemals `PHASE_*.md` stagen!

---

## Ausgangslage & Audit-Befunde (`MEDIUM-D1`, `MEDIUM-E1`)

1. **`MEDIUM-D1` (Verlust von Modul-URI & Spaltennummer in [`SourceLocationResolver`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/SourceLocationResolver.java#L50-L90)):**
   - [`InstructionBytecodeCompiler.emitLocationMetadata`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L262-L269) emittiert nur `cob.lineNumber(line)`.
   - Das JVM-`SourceFileAttribute` existiert pro generierter Klasse (`GeneratedStylesheet_N`) nur **einmal**. Bei Laufzeitfehlern in über `xsl:import` oder `xsl:include` eingebundenen Modulen meldet `frame.getFileName()` (`#L77-L90`) daher stets die URI des Haupt-Stylesheets statt des importierten Moduls; `column` ist immer `-1` (`#L53`), und Zeilennummern > 65.535 werden in der JVM-`LineNumberTable` gekappt.
2. **`MEDIUM-E1` (Halbe Exception-Migration & doppelte Error-Präfixe):**
   - [`XsltException.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XsltException.java#L11) sowie `XsltStaticError`, `XsltDynamicError` und `XsltTypeError` tragen den Kommentar `Retained for backwards compatibility; prefer XPathException / StaticError / DynamicError / TypeError`, werden aber noch **2.249-mal** verwendet gegenüber lediglich **104-mal** der neuen Hierarchie.
   - [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L99,L137) enthält noch doppelte Fehlercode-Präfixe (`"FOTY0013: ..."` im Nachrichtentext zusätzlich zum `StructuredQName`-Code).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 47.1: Lazy Multi-Modul-Quellpositionstabelle ohne Happy-Path-Kosten (`MEDIUM-D1`)
1. **Kompakte Location-Tabelle pro generierter Stylesheet-Klasse:**
   - Füge jeder generierten Stylesheet-Klasse (nur wenn mehrere Module beteiligt sind oder präzise `moduleUri`/`column`-Metadaten anfallen) eine unveränderliche, statische Lookup-Methode / Tabelle hinzu (z. B. `static final String[] __MODULE_URIS` + kompakte `Map<String, int[]>` bzw. methodenbezogene `(moduleIdx, line, col)`-Zuordnung, indiziert über die generierte Template-/Funktions-Methoden-Signatur oder `lineNumber`-ID).
   - Im Happy-Path bleibt der Bytecode unverändert bei reinem `cob.lineNumber(...)` (0 Allokationen, 0 Feldzugriffe).
   - [`SourceLocationResolver.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/SourceLocationResolver.java#L50-L90) liest im Fehlerfall über `StackFrame.getDeclaringClass()` + `getMethodName()` + `getLineNumber()` die echte `(moduleUri, line, column)`-Position aus der statischen Klassentabelle aus (Fallback: `frame.getFileName()` + `frame.getLineNumber()`).
2. **Multi-Modul-Fehler-Tests:**
   - Schreibe JUnit-Tests mit einem Haupt-Stylesheet und einem importierten/inkludierten Modul (`xsl:import` / `xsl:include`), das zur Laufzeit einen dynamischen Fehler (`XTDE*` / `FOAR0001`) auslöst, und verifiziere, dass `SourceLocation` die exakte URI, Zeile und Spalte des importierten Moduls meldet.
3. **Commit:** `feat(codegen,runtime): resolve multi-module URI and column lazily in SourceLocationResolver`

### Schritt 47.2: Exception-Hierarchie konsolidieren & Legacy-Shims entfernen (`MEDIUM-E1`)
1. **Einheitliche, `sealed` Exception-Hierarchie festlegen:**
   - Konsolidiere die parallelen Klassen (`XPathException` / `StaticError` / `DynamicError` / `TypeError` vs. `XsltException` / `XsltStaticError` / `XsltDynamicError` / `XsltTypeError`) in eine **einzige** kanonische, typsichere Hierarchie (z. B. `XPathException` als gemeinsame Basis mit `sealed` Subtypen `StaticError`, `DynamicError`, `TypeError` — oder gezielte Entfernung der redundanten Shim-Schicht).
   - Entferne alle doppelten Legacy-Shim-Klassen restlos und passe alle Call-Sites in `:runtime`, `:compiler` und `:test-harness` (inkl. `ErrorAssertion`) an.
2. **Bereinigung doppelter Error-Präfixe:**
   - Entferne `"FOTY0013: "` in [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L99,L137) und prüfe per Suche nach `"\\b(XTSE|XTDE|XPTY|XPST|FO[A-Z]{2}|XQDY)[0-9]{4}:"` in Exception-Messages auf weitere Alt-Präfixe.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(runtime,compiler): unify exception hierarchy and remove backwards-compatibility shims`

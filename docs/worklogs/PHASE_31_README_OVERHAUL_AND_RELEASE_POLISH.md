# Session Context: Phase 31 – Überarbeitung der `../../README.md` & Dokumentations-Abgleich

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 31** der Dagny-Architektur-Roadmap: **Grundlegende Überarbeitung und Aktualisierung der zentralen Projekt-[`../../README.md`](file:///projects/dagny/README.md), sodass sie den vollen XSLT-3.0- und XPath-3.1-Funktionsumfang, die erreichten W3C/QT3-Konformitätsmetriken (~100 % W3C XSLT 3.0, > 99 % QT3 XPath 3.1), korrekte Repository-Pfade, die modernen Test-/Benchmark-Kommandos und die Verlinkung zur neuen arc42-Architekturdokumentation präsentiert**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Faktentreue & Verifikation:** Alle Codebeispiele (Klassen-, Methoden- und Paketnamen), Gradle-Befehle und Conformance-Zahlen in der `../../README.md` müssen exakt gegen den aktuellen Code-Stand geprüft sein!
2. **Keine veralteten Pfade:** Entferne veraltete Hardcoded-Links (wie `file:///home/lars/git/dagny/...` in der aktuellen `../../README.md`) und nutze saubere relative Repository-Links (`runtime/`, `compiler/`, `test-harness/`, `docs/architecture/README.md`).
3. **Git-Disziplin:** Schließe die Überarbeitung mit einem atomaren **Conventional Commit** (`docs(readme): ...`, inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Schwachstellen der aktuellen `../../README.md`

Die aktuelle [`../../README.md`](file:///projects/dagny/README.md) (139 Zeilen) stammt noch aus der frühen Prototyp-Phase des Projekts und weist mehrere Lücken und Ungenauigkeiten auf:
1. **Veraltete Links:** In der Modultabelle (Zeilen 54–56) stehen noch gebrochene lokale Dateipfade (`file:///home/lars/git/dagny/runtime` etc.) und `build-logic` fehlt komplett.
2. **Fehlende XSLT 3.0 & XPath 3.1 Kernfeatures:** Die Feature-Liste erwähnt noch nicht den vollständigen XSLT-3.0- und XPath-3.1-Funktionsumfang, der in den Phasen 1–29 implementiert wurde:
   - **XSLT 3.0 Features:** Packages (`xsl:package`, `xsl:use-package`, `xsl:override`, Sichtbarkeiten), W3C Streaming (`xsl:stream`, `xsl:mode streamable="yes"`, statische Posture-/Sweep-Analyse), `xsl:iterate` (`xsl:next-iteration`, `xsl:on-completion`), `xsl:merge`, `xsl:fork`, Accumulators (`xsl:accumulator`, `accumulator-before`/`after`), `xsl:try`/`xsl:catch`, `xsl:evaluate`, `xsl:source-document`, `xsl:result-document`, Text Value Templates (`expand-text="yes"`), Shadow Attributes (`_attr="{...}"`).
   - **XPath 3.1 & XDM 3.1 Features:** First-Class Maps (`map{...}`, `map:*`), Arrays (`[...]` / `array{...}`, `array:*`), Higher-Order Functions (Inline Functions, Named Function References `fn#arity`, Partial Application `?`, Dynamic Function Calls, `fn:for-each`, `fn:filter`, `fn:fold-left`/`right`, `fn:sort`), Arrow-Operator (`=>`), String-Constructor & Simple Map (`!`), JSON-Verarbeitung (`fn:parse-json`, `fn:json-to-xml`, `fn:xml-to-json`, JSON-Output-Method), Math-Funktionen (`math:*`) und UCA-Collation / CLDR-Formatierung.
3. **Fehlende W3C & QT3 Konformitäts-Übersicht:** Es fehlt ein prominenter Abschnitt zu den offiziellen W3C XSLT 3.0 (**10.922 Tests, ~100 % Pass-Rate**) und W3C QT3 XPath 3.1 (**20.321 Tests, > 99 % Pass-Rate**) Testsuiten sowie deren Ausführung (`:test-harness:w3cTest`, `:test-harness:qt3Test`, `../../scripts/gradle_compact.py`).
4. **Fehlende Verlinkung zur arc42-Architekturdokumentation:** Die neue arc42-Dokumentation unter `../architecture/README.md` (aus Phase 30) muss im Abschnitt *Architecture Overview* prominent verlinkt werden.
5. **Code-Snippets im Quickstart prüfen:** Im Abschnitt *Direct Low-Latency Pipeline* (Zeilen 94–117) müssen die aktuellen Konstruktor- und Methodensignaturen von `XmlTreeLoader`, `XsltLoader`, `BytecodeCompiler`, `XmlSerializer` und `CompiledStylesheet` gegen den realen Code geprüft und bei Bedarf aktualisiert werden.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 31.1: Überarbeitung und Erweiterung der `../../README.md`
1. **Aktualisiere und erweitere [`../../README.md`](file:///projects/dagny/README.md) mit folgender klarer Struktur:**
   - **Header & Kurzbeschreibung:** Prägnante Vorstellung von **Dagný** als XSLT 3.0 & XPath 3.1 Bytecode-Compiler und Runtime für Java 25 LTS (JEP 484 Class-File API, Zero-Allocation SoA `FlatNodeStore`).
   - **Key Features & XSLT 3.0 / XPath 3.1 Capabilities:**
     - Architektur-Highlights (SoA `FlatNodeStore`, Two-Tier `NamePool`, Java 25 JEP 484 Bytecode-Synthese, Streaming Pipeline, Thread-Safe / Virtual-Thread-Ready).
     - Vollständige XSLT 3.0 & XPath 3.1 Feature-Matrix (Packages, Streaming, Higher-Order Functions, Maps & Arrays, JSON/XML-Konvertierung, `xsl:iterate`, `xsl:merge`, Accumulators, `xsl:try`/`xsl:catch`, `xsl:evaluate`, UCA Collation, Serialization 3.1).
   - **W3C Conformance Status:**
     - Übersichtstabelle mit den exakten, aktuellen Ergebnissen der offiziellen W3C XSLT 3.0 Testsuite (~10.922 Tests) und der W3C QT3 XPath 3.1 & F&O Testsuite (~20.321 Tests) sowie Hinweis auf das Regressions-Gating (`expected-pass.txt` / `expected-pass-qt3.txt`).
   - **Architecture Overview & arc42 Documentation:**
     - Aktualisiertes Mermaid-Architekturdiagramm (inkl. `NamePool`, `StreamabilityChecker`, `BytecodeCompiler`, `ExecutionContext`, Multi-Output Serializer).
     - Direkter Verweis und Kapitelübersicht zur ausführlichen **[arc42 Architecture Documentation](../architecture/README.md)**.
   - **Project Structure:**
     - Tabelle aller Gradle-Module (`runtime`, `compiler`, `test-harness`, `build-logic`) mit relativen Repository-Links.
   - **Quickstart:**
     - 1. *Standard JAXP Drop-In (`TransformerFactory` / `Templates` / `Transformer`)*.
     - 2. *Direct Low-Latency API* (exakt verifizierte Imports und Methodenaufrufe).
   - **Build, Conformance Testing & Benchmarks:**
     - Kommandos für Build & Unit-Tests (`./gradlew test`, `./scripts/gradle_compact.py check`), gezielte W3C-XSLT-3.0- und QT3-XPath-3.1-Testläufe (`-PtestSet`, `-PtestCase`) sowie JMH-Benchmarks.
2. **Commit:** `docs(readme): overhaul README.md with XSLT 3.0 feature matrix, W3C/QT3 conformance metrics, and arc42 links`

### Schritt 31.2: Abschließender Dokumentations- & Build-Check
1. **Verifikation:**
   - Prüfe alle relativen Markdown-Links zwischen `../../README.md` und `docs/architecture/*.md`.
   - Führe `./scripts/gradle_compact.py test` aus, um sicherzustellen, dass das gesamte Projekt sauber baut und alle Tests grün sind.
   - Prüfe mit `git status`, dass ausschließlich die vorgesehenen Dokumentations- und Code-Dateien getrackt/committet sind (und keine `PHASE_*.md`-Dateien gestaged wurden).

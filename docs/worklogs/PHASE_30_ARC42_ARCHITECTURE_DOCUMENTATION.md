# Session Context: Phase 30 – Umfassende arc42-Architekturdokumentation (`../architecture`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 30** der Dagny-Architektur-Roadmap: **Aufbau einer vollständigen, präzisen und technisch tiefgehenden Architekturdokumentation nach dem offiziellen arc42-Standard (Abschnitte 1 bis 12) unter `../architecture`**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Faktentreue & Code-Verankerung:** Alle Architekturaussagen, Klassennamen, Paketstrukturen, Metriken und Diagramme müssen exakt den realen Stand des Repositories (`/projects/dagny`) widerspiegeln. Keine Platzhalter oder generischen Textbausteine!
2. **Diagramme:** Nutze GitHub-kompatible **Mermaid-Diagramme** (`flowchart`, `sequenceDiagram`, `classDiagram`, `stateDiagram-v2`) zur Visualisierung von Kontext, Baustein-Hierarchie, Bytecode-Synthese, SoA-Speicherlayout und Streaming-Pipeline.
3. **Modularer Aufbau:** Lege unter `../architecture` eine zentrale Einstiegsdatei `README.md` (Inhaltsverzeichnis & Executive Summary) sowie sauber getrennte Kapitel-Dateien (`01_introduction_and_goals.md` bis `12_glossary.md`) an, damit die Dokumentation leicht navigierbar und wartbar bleibt.
4. **Git-Disziplin:** Die arc42-Dokumentation unter `../architecture` ist **Teil des Produkt-Repositories** und wird regulär in Git committet (im Gegensatz zu den lokalen `PHASE_*.md`-Arbeitsaufträgen, die niemals committet werden dürfen!). Schließe jeden Teilschritt (30.1, 30.2, 30.3) mit einem atomaren **Conventional Commit** (`docs(architecture): ...`, inkl. `Generated-by: Antigravity` Footer) ab.

---

## Ausgangslage & Zielstruktur der arc42-Dokumentation

Dagny hat sich von einem initialen Prototypen zu einer hochkonformen (**~100 % W3C XSLT 3.0**, **> 99,1 % QT3 XPath 3.1**), auf **Java 25 LTS** basierenden XSLT-3.0- und XPath-3.1-Compiler- und Runtime-Engine entwickelt. Diese Architektur soll nun nach dem **arc42-Template** unter `../architecture` dokumentiert werden:

```text
docs/architecture/
├── README.md                              # Übersicht, Navigation & Architektur-Highlights
├── 01_introduction_and_goals.md           # 1. Einführung und Ziele (Qualitätsziele, Stakeholder, W3C/QT3-Konformität)
├── 02_architecture_constraints.md         # 2. Randbedingungen (Java 25 LTS, JEP 484 Class-File API, Zero-Allocation, JAXP)
├── 03_system_scope_and_context.md         # 3. Kontextabgrenzung (Fachlicher & technischer Kontext, JAXP, StAX, ICU4J)
├── 04_solution_strategy.md                # 4. Lösungsstrategie (SoA FlatNodeStore, Bytecode-Synthese, Streaming, XDM)
├── 05_building_block_view.md              # 5. Bausteinsicht (Ebene 1: Gradle-Module; Ebene 2 & 3: Compiler, Runtime, Test-Harness)
├── 06_runtime_view.md                     # 6. Laufzeitsicht (XML-Ingestion, Stylesheet-Kompilierung, Template-Dispatch, Streaming)
├── 07_deployment_view.md                  # 7. Verteilungssicht (Artefakte, Java-25-Runtime, Threading / Project Loom Readiness)
├── 08_crosscutting_concepts.md            # 8. Querschnittliche Konzepte (SoA-Speicherlayout, NamePool, XDM-Typsystem, Fehlerbehandlung, Streamability)
├── 09_architecture_decisions.md           # 9. Architekturentscheidungen (ADRs: JEP 484 statt ASM, SoA statt Object-DOM, ANTLR 4, Woodstox, ICU4J)
├── 10_quality_requirements.md             # 10. Qualitätsanforderungen (Qualitätsbaum, W3C/QT3-Konformitätsszenarien, JMH-Performance)
├── 11_risks_and_technical_debt.md         # 11. Risiken und technische Schulden (JVM-Bytecode-Limits, Method-Splitting, Non-Schema-Aware Scope)
└── 12_glossary.md                         # 12. Glossar (XDM, SoA, NameCode, Posture, Sweep, JEP 484, Focus, Tunnel-Parameter)
```

---

## Arbeitsauftrag (in 3 atomaren Teilschritten)

### Schritt 30.1: arc42 Abschnitte 1 bis 5 (`../../README.md`, Einführung, Randbedingungen, Kontext, Lösungsstrategie, Bausteinsicht)
1. **Erstelle `../architecture/README.md` sowie die Kapitel `01` bis `05`:**
   - **Kapitel 1 (`01_introduction_and_goals.md`):** Aufgabenstellung, W3C XSLT 3.0 & XPath 3.1 Funktionsumfang (Packages, Streaming, Higher-Order Functions, Maps/Arrays, JSON, Try/Catch, Iterate, Merge, Accumulators), Top-5-Qualitätsziele (W3C-Spezifikationskonformität, Speichereffizienz/Zero-Allocation, Durchsatz durch native Bytecode-Synthese, Thread-Safety/Loom-Kompatibilität, Standard-Interoperabilität).
   - **Kapitel 2 (`02_architecture_constraints.md`):** Technische und organisatorische Randbedingungen (Java 25 LTS, JEP 484 `java.lang.classfile`, Gradle Multi-Project Build mit `build-logic`, Dateigrößen- und Modularitätsregeln, Regressions-Gating gegen W3C/QT3).
   - **Kapitel 3 (`03_system_scope_and_context.md`):** Fachlicher und technischer Kontext mit Mermaid-Kontextdiagramm (JAXP `TransformerFactory` / `Templates` / `Transformer`, Direct Pipeline API, Woodstox StAX XML-Parser, ANTLR 4 XPath-Frontend, ICU4J für Unicode/UCA/CLDR).
   - **Kapitel 4 (`04_solution_strategy.md`):** Kernentscheidungen und Lösungsansätze (Struct-of-Arrays `FlatNodeStore` mit 64-Bit-Packing und $O(1)$ Subtree-Skipping, Two-Tier `NamePool`, JEP 484 Bytecode-Generierung mit Method-Splitting, statische W3C-Streamability-Analyse nach Posture & Sweep).
   - **Kapitel 5 (`05_building_block_view.md`):** Whitebox-Sicht Ebene 1 (`:runtime`, `:compiler`, `:test-harness`) und Ebene 2/3 mit detaillierter Aufschlüsselung aller zentralen Packages (`de.lyca.dagny.runtime.nodestore`, `namepool`, `xdm`, `xpath`, `serializer`, `streaming`, `transform`; `de.lyca.dagny.compiler.xpath`, `xslt`, `pattern`, `codegen`, `streaming`, `jaxp`) inkl. Mermaid-Bausteindiagrammen.
2. **Commit:** `docs(architecture): add arc42 sections 1-5 (goals, constraints, context, strategy, building blocks)`

### Schritt 30.2: arc42 Abschnitte 6 bis 8 (Laufzeitsicht, Verteilungssicht, Querschnittliche Konzepte)
1. **Erstelle die Kapitel `06` bis `08`:**
   - **Kapitel 6 (`06_runtime_view.md`):** Detaillierte Mermaid-Sequenz- und Ablaufdiagramme für die 4 zentralen Laufzeitszenarien:
     1. *Stylesheet-Kompilierung & Package-Auflösung:* `XsltLoader` -> `StylesheetParser` -> `StreamabilityChecker` -> `BytecodeCompiler` (JEP 484) -> `Hidden Class` / `CompiledStylesheet`.
     2. *Zero-Copy XML-Ingestion:* StAX Event-Stream (`Woodstox`) -> `XmlTreeLoader` -> `FlatNodeStore` & `TextBuffer` & `NamePool`.
     3. *Template-Matching & Transformation:* `ExecutionContext`, Mode-Dispatch, Pattern-Matching, XPath-Auswertung, Fokus-Stack und `XmlSerializer` / `ResultDocument`-Pipeline.
     4. *Streaming-Ausführung (`streamable="yes"`):* StAX-basierte Streaming-Evaluation ohne vollständige Baum-Materialisierung.
   - **Kapitel 7 (`07_deployment_view.md`):** Artefakt-Struktur (`dagny-runtime.jar`, `dagny-compiler.jar`), SPI-Registrierung, Laufzeitumgebung (JDK 25), Zustandstrennung zwischen immutable `CompiledStylesheet` (`Templates`) und leichtgewichtigem, Thread-lokalem `ExecutionContext` (`Transformer`) für Virtual Threads (Project Loom).
   - **Kapitel 8 (`08_crosscutting_concepts.md`):** Tiefgehende technische Konzepte:
     - *SoA-Speicherlayout im `FlatNodeStore`:* Exakte Bit-Layouts, Parallele Arrays, `nextSibling` / Subtree-Skipping, Attribut- und Namespace-Speicherung.
     - *Two-Tier `NamePool`:* Globaler Basis-Pool + dokumentlokaler/threadsicherer Overlay-Pool, 32-Bit `nameCode`-Maskierung.
     - *XDM-3.1-Typsystem:* `XdmValue`, `XdmItem`, `NodeItem`, `AtomicItem`, `MapItem`, `ArrayItem`, `FunctionItem`, Sequence-Type-Matching und Function-Coercion.
     - *W3C-Fehlerbehandlung & Dynamisches Try/Catch:* Statische (`XTSE*`, `XPST*`) vs. dynamische (`XTDE*`, `XTTE*`, `XPTY*`, `FO*`) QName-Fehlercodes und `xsl:try`/`xsl:catch`-Bindungen (`$err:code`, `$err:description`, `$err:value`).
     - *Statische Streamability-Analyse:* Posture (`Grounded`, `Striding`, `Crawling`, `Climbing`, `Roaming`) und Sweep (`Motionless`, `Consuming`, `Free-Ranging`).
2. **Commit:** `docs(architecture): add arc42 sections 6-8 (runtime view, deployment view, crosscutting concepts)`

### Schritt 30.3: arc42 Abschnitte 9 bis 12 (ADRs, Qualitätsanforderungen, Risiken, Glossar)
1. **Erstelle die Kapitel `09` bis `12`:**
   - **Kapitel 9 (`09_architecture_decisions.md`):** Strukturierte Architecture Decision Records (ADR-001 bis ADR-008):
     - ADR-001: Nutzung der Java 25 Class-File API (JEP 484) statt externer Bytecode-Bibliotheken (ASM/ByteBuddy).
     - ADR-002: Struct-of-Arrays (`FlatNodeStore`) statt objektbasiertem DOM.
     - ADR-003: Two-Tier `NamePool` zur Vermeidung von Lock-Contention bei parallelen Transformationen.
     - ADR-004: ANTLR 4 als Parser-Frontend für XPath 3.1 und XSLT-Patterns.
     - ADR-005: Woodstox StAX als High-Speed XML-Parser.
     - ADR-006: ICU4J für W3C-konforme Unicode-Normalisierung, UCA-Collation und CLDR-Lokalisierung.
     - ADR-007: Strikt zustandsfreie `CompiledStylesheet`-Instanzen für Virtual-Thread-Skalierbarkeit (Project Loom).
     - ADR-008: Bewusster Fokus auf XSLT 3.0 Basic / Streaming / Higher-Order-Function Conformance (Non-Schema-Aware Processor gemäß W3C Spec).
   - **Kapitel 10 (`10_quality_requirements.md`):** Qualitätsbaum und messbare Qualitätsszenarien (W3C XSLT 3.0 Testsuite: 10.922 Tests; QT3 XPath 3.1 Testsuite: 20.321 Tests; Regressions-Gate; JMH-Benchmarks gegen JDK Xalan/DOM und Saxon).
   - **Kapitel 11 (`11_risks_and_technical_debt.md`):** Bekannte technische Herausforderungen und ihre Mitigationsstrategien (64-KB-Methodenlimit der JVM -> Method-Splitting im `BytecodeCompiler`; Grenzen als Non-Schema-Aware Processor; Komplexität der W3C-Streamability-Regeln).
   - **Kapitel 12 (`12_glossary.md`):** Präzises Fach- und Architekturglossar (XSLT 3.0, XPath 3.1, XDM, SoA, `FlatNodeStore`, `NamePool`, `nameCode`, Posture, Sweep, JEP 484, Focus, Tunnel-Parameter, Accumulator, Package).
2. **Commit:** `docs(architecture): complete arc42 documentation with sections 9-12 (ADRs, quality, risks, glossary)`

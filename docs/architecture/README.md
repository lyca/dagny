<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Dagný – Architekturdokumentation (arc42)

Diese Dokumentation beschreibt die Softwarearchitektur von **Dagný** (`de.lyca.dagny`), einer auf **Java 25 LTS** basierenden XSLT-3.0- und XPath-3.1-Compiler- und Runtime-Engine, strukturiert nach dem offiziellen [arc42-Template](https://arc42.org/).

> **Stand der Dokumentation:** Verifiziert gegen Repository-Stand `main` (`0.1.0-SNAPSHOT`), **210** `:runtime`-Klassen (~50,8 kLOC), **233** `:compiler`-Klassen + ANTLR-4-Grammatik (~50,2 kLOC) und **30** `:test-harness`-Klassen (~5,6 kLOC).

---

## Executive Summary & Architektur-Highlights

Dagný verfolgt das Ziel, **vollständige W3C-XSLT-3.0- und XPath-3.1-Konformität** mit **nativem JVM-Durchsatz** und **minimalem Speicher-Footprint** zu verbinden:

- **Direkte JEP-484-Bytecode-Synthese:** Statt Templates zu interpretieren oder externe Bytecode-Bibliotheken einzubinden, kompiliert [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) Stylesheets über die Java-25-Class-File-API (`java.lang.classfile`) direkt in **Hidden Classes mit `ClassData`** (`GeneratedStylesheet_<N>`).
- **Struct-of-Arrays (SoA) `FlatNodeStore`:** XML-Dokumente werden über Woodstox StAX (`XmlTreeLoader`) objektfrei in parallele primitive Arrays geladen (~25 B/Knoten Topologie-Footprint, $O(1)$-Subtree-Skipping über `subtreeEnd`, Zero-Copy-Textzugriff über `CharSequenceSlice`).
- **Two-Tier `NamePool` mit Child-Overlay:** 32-Bit-Fingerprints und 64-Bit-gepackte QName-Schlüssel ermöglichen allokationsfreie QName-Vergleiche und lock-freie Parallelität über dokument-/kompilierungslokale Child-Pools (`createChildPool()`).
- **Virtual-Thread-Tauglichkeit (Project Loom):** Strikt unveränderliche [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java)- und [`Executable`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java)-Artefakte, **0 `ThreadLocal`s** in `:runtime` und `:compiler`, sowie Thread-konfinierter Ausführungszustand über `ScopedValue<Controller>` (`Controller.CURRENT`).
- **Echtes StAX-Streaming (`streamable="yes"`):** Statische W3C-Posture/Sweep-Analyse (`StreamabilityChecker`) kombiniert mit einer vorwärtsgerichteten StAX-Cursor-Pipeline (`StaxStreamCursor`, `StreamingTemplateDispatcher`) für Dokumente > 100 MB bei `-Xmx64m`.
- **Verifizierte Konformität:** **100,0 %** der ausführbaren W3C-XSLT-3.0-Testsuite (**10.915 / 10.915** Tests) und **99,6 %** der ausführbaren QT3-XPath-3.1-/F&O-Testsuite (**20.173 / 20.247** Tests; **99,8 %** ohne XQuery-only `fn:load-xquery-module`).

---

## Kennzahlen auf einen Blick

| Dimension | Kennzahl / Technologie | Verankerung |
| :--- | :--- | :--- |
| **Laufzeitplattform** | Java 25 LTS (`JavaLanguageVersion.of(25)`), Gradle 9.7.1 | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) |
| **Bytecode-Backend** | Java 25 Class-File API (JEP 484), `defineHiddenClassWithClassData` | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) |
| **Baummodell** | SoA `FlatNodeStore` (25 B/Knoten Topologie, 0 B Steady-State-Lookup) | [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) |
| **XML-Parser** | Woodstox `7.1.0` + `stax2-api` `4.2.2` | [`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java) |
| **XPath-Frontend** | ANTLR `4.13.2` (`XPath31.g4`, 623 Zeilen) | [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4) |
| **W3C XSLT 3.0** | **10.915 / 10.915** (**100,0 %**, 233 Test-Sets) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 / F&O** | **20.173 / 20.247** (**99,6 %**, 419 Test-Sets) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **ThreadLocal-Nutzung** | **0** `ThreadLocal`s (`ScopedValue<Controller>` für Loom) | [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) |

---

## Inhaltsverzeichnis (arc42 Abschnitte 1–12)

| # | Kapitel | Inhaltliche Schwerpunkte |
| :-: | :--- | :--- |
| **1** | [Einführung und Ziele](01_introduction_and_goals.md) | Aufgabenstellung, XSLT-3.0-/XPath-3.1-Funktionsumfang, Top-5-Qualitätsziele, Stakeholder |
| **2** | [Randbedingungen](02_architecture_constraints.md) | Java 25 LTS, JEP 484, Gradle Multi-Project Build, Regressions-Gating, Konventionen |
| **3** | [Kontextabgrenzung](03_system_scope_and_context.md) | Fachlicher & technischer Kontext, JAXP SPI, Direct Pipeline API, Woodstox, ANTLR 4 |
| **4** | [Lösungsstrategie](04_solution_strategy.md) | SoA-Tree, Two-Tier `NamePool`, Bytecode-Synthese & Method-Splitting, Streaming, `ScopedValue` |
| **5** | [Bausteinsicht](05_building_block_view.md) | Ebene 1 (Module), Ebene 2/3 (alle realen `:runtime`-, `:compiler`- und `:test-harness`-Packages) |
| **6** | [Laufzeitsicht](06_runtime_view.md) | Stylesheet-Kompilierung, Zero-Copy XML-Ingestion, Template-Dispatch, StAX-Streaming |
| **7** | [Verteilungssicht](07_deployment_view.md) | JAR-Artefakte, JAXP SPI, JDK-25-Runtime, Immutable `Templates` vs. Loom-konformer `Controller` |
| **8** | [Querschnittliche Konzepte](08_crosscutting_concepts.md) | SoA-Bitlayouts, `NamePool`-Overlay, XDM-3.1-Typsystem, Fehler & `xsl:try`, Streamability |
| **9** | [Architekturentscheidungen](09_architecture_decisions.md) | ADR-001 bis ADR-008 (JEP 484, SoA, NamePool, ANTLR 4, Woodstox, JDK-native UCA, Loom, Basic Scope) |
| **10** | [Qualitätsanforderungen](10_quality_requirements.md) | Qualitätsbaum, W3C-/QT3-Konformitätsszenarien, JMH-Benchmarks & Memory-Gates |
| **11** | [Risiken und technische Schulden](11_risks_and_technical_debt.md) | JVM-64-KB-Limit & Method-Splitting, Non-Schema-Aware-Grenzen, 74 QT3-Restfälle, Build-Qualität |
| **12** | [Glossar](12_glossary.md) | Fach- und Architekturbegriffe (XDM, SoA, `nameCode`, `fingerprint`, Posture, Sweep, JEP 484 u. v. m.) |

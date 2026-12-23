<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# Dagný – Architekturdokumentation (arc42)

Diese Dokumentation beschreibt die Softwarearchitektur von **Dagný** (`de.lyca.dagny`), einer auf **Java 25 LTS** basierenden XSLT-3.0- und XPath-3.1-Compiler- und Runtime-Engine, strukturiert nach dem offiziellen [arc42-Template](https://arc42.org/).

> **Stand der Dokumentation:** Verifiziert gegen Repository-Stand `main` (`1.0.0`, nach Abschluss der Phasen 36–104): **266** `:runtime`-Main-Klassen (~67,5 kLOC), **268** `:compiler`-Main-Klassen + ANTLR-4-Grammatik (~62,9 kLOC) und **43** `:test-harness`-Main-Klassen (~8,5 kLOC) — insgesamt **577** Main-Klassen (~138,8 kLOC) bzw. **801** geprüfte Java-Quelldateien inkl. Tests (**0 LOC-Altlasten**, Maximum `848` LOC), **80,22 % Line / 61,08 % Branch** aggregierte JaCoCo-Coverage sowie **14 JMH-Benchmark-Klassen** (**106** `@Benchmark`-Methoden).

---

## Executive Summary & Architektur-Highlights

Dagný verfolgt das Ziel, **vollständige W3C-XSLT-3.0- und XPath-3.1-Konformität** mit **nativem JVM-Durchsatz**, **XML-Security-by-Design** und **minimalem Speicher-Footprint** zu verbinden:

- **Direkte JEP-484-Bytecode-Synthese:** Statt Templates zu interpretieren oder externe Bytecode-Bibliotheken einzubinden, kompiliert [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) Stylesheets über die Java-25-Class-File-API (`java.lang.classfile`) direkt in **Hidden Classes mit `ClassData`** (`GeneratedStylesheet_<N>`), abgesichert durch `TransformOptions.strictBytecodeOnly()` und strikte Entkopplung über `CompilerServices` (`ServiceLoader`).
- **SoA `FlatNodeStore` & Off-Heap FFM `MemorySegmentNodeStore`:** XML-Dokumente werden über Woodstox StAX (`XmlTreeLoader`) objektfrei in parallele primitive Arrays geladen (~25 B/Knoten Topologie-Footprint, $O(1)$-Subtree-Skipping über `subtreeEnd`, Zero-Copy-Textzugriff über `CharSequenceSlice`); ab `10 MB` schaltet `AdaptiveNodeStoreBuilder` transparent auf Off-Heap-`MemorySegment`s (Java 25 FFM) mit deterministischem `Arena`-Cleanup um.
- **Two-Tier `NamePool` & Persistente Zero-Alloc-Strukturen:** 32-Bit-Fingerprints mit Child-Overlays (`createChildPool()`), 32-Way HAMT (`MapItem`), 32-Way Vector Trie (`PersistentSequenceVector` in `ArrayItem`), einheitlicher `XdmKeyIndex`/`IntObjectHashMap`, $O(N+M)$-KMP-UCA-Matching sowie Zero-Alloc-Serializer (`CharMapTable` + Span-Bulk-Writes) und iterative, stack-sichere Baumtraversierungen.
- **Virtual-Thread-Tauglichkeit (Project Loom):** Strikt unveränderliche [`CompiledStylesheet`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/CompiledStylesheet.java)- und [`Executable`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Executable.java)-Artefakte, **0 `ThreadLocal`s** und **0 `synchronized`** im Produktionscode (`ArchitectureMetricsTest`), isolierte `PackageRegistry`-Snapshots, `ScopedValue<Controller>` (`Controller.CURRENT`) sowie hart begrenzte statische Caches.
- **Security-by-Design & JAXP SPI (XSLT & XPath):** Durchgängige [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) (`FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`), `WoodstoxFactoryCache`, `SafeHttpLoader`, sowie vollständige Unterstützung aller 8 JAXP-Adapter (`Stream`/`SAX`/`DOM`/`StAX` `Source` & `Result`), `getAssociatedStylesheet(...)` und `XPathFactory`.
- **Echtes StAX-Streaming (`streamable="yes"`):** Statische W3C-Posture/Sweep-Analyse (`StreamabilityChecker`) kombiniert mit einer vorwärtsgerichteten StAX-Cursor-Pipeline (`StaxStreamCursor`, `StreamingTemplateDispatcher`) für Dokumente > 100 MB bei `-Xmx64m`.
- **Verifizierte Konformität:** **100,0 %** der ausführbaren W3C-XSLT-3.0-Testsuite (**10.915 / 10.915** Tests) und **99,6 %** der ausführbaren QT3-XPath-3.1-/F&O-Testsuite (**20.173 / 20.245** Tests; **99,8 %** ohne XQuery-only `fn:load-xquery-module`).

---

## Kennzahlen auf einen Blick

| Dimension | Kennzahl / Technologie | Verankerung |
| :--- | :--- | :--- |
| **Laufzeitplattform** | Java 25 LTS (`JavaLanguageVersion.of(25)`), Gradle 9.7.1 | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) |
| **Bytecode-Backend** | Java 25 Class-File API (JEP 484), `defineHiddenClassWithClassData` | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) |
| **Baummodell** | SoA `FlatNodeStore` (25 B/Knoten) & Off-Heap FFM `MemorySegmentNodeStore` | [`FlatNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java), [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) |
| **XML-Parser & Security** | Woodstox `7.1.0` + `stax2-api` `4.2.2`, `XmlSecurityPolicy`, `SafeHttpLoader` | [`XmlTreeLoader`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlTreeLoader.java), [`XmlSecurityPolicy`](../../runtime/src/main/java/de/lyca/dagny/runtime/loader/XmlSecurityPolicy.java) |
| **XPath-Frontend** | ANTLR `4.13.2` (`XPath31.g4`, 621 Zeilen) | [`XPath31.g4`](../../compiler/src/main/antlr/de/lyca/dagny/compiler/xpath/parser/XPath31.g4) |
| **W3C XSLT 3.0** | **10.915 / 10.915** (**100,0 %**, 233 Test-Sets) | [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) |
| **QT3 XPath 3.1 / F&O** | **20.173 / 20.245** (**99,6 %**, 419 Test-Sets) | [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) |
| **Coverage & Doc-Gates** | **80,22 % Line / 61,08 % Branch** aggregiert (Ratchet ≥ 80 % / ≥ 60 %); `javadoc` (`-Xdoclint:all,-missing -Werror`) | [`build.gradle.kts`](../../build.gradle.kts), [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) |
| **JMH-Benchmark-Suite** | **14** JMH-Klassen (**106** `@Benchmark`-Methoden, `jmhCompare` / `jmhQuickCompare`, `-prof gc`) | [`test-harness/build.gradle.kts`](../../test-harness/build.gradle.kts), [`scripts/jmh_summary.py`](../../scripts/jmh_summary.py) |
| **Loom & Code-Hygiene** | **0** `ThreadLocal`s, **0** `synchronized`, **0** LOC-Altlasten (801 Dateien ≤ 850 LOC, Max. `848`) | [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java), [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) |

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
| **7** | [Verteilungssicht](07_deployment_view.md) | JAR-Artefakte, 3 SPI-Registrierungen (XSLT/XPath/`CompilerServices`), JDK-25/Off-Heap-Runtime, Loom-Modell |
| **8** | [Querschnittliche Konzepte](08_crosscutting_concepts.md) | SoA & Off-Heap FFM, `NamePool`, XDM-3.1-Tries, `sealed XPathException`, Streamability, `XmlSecurityPolicy`, Zero-Alloc |
| **9** | [Architekturentscheidungen](09_architecture_decisions.md) | ADR-001 bis ADR-011 (JEP 484, SoA, NamePool, ANTLR 4, Woodstox, UCA, Loom, Basic Scope, FFM, Security, Iterative/Tries) |
| **10** | [Qualitätsanforderungen](10_quality_requirements.md) | Qualitätsbaum, W3C-/QT3-Konformitätsszenarien, JaCoCo-/Javadoc-/Security-Gates & 14 JMH-Suiten (106 Methoden) |
| **11** | [Risiken und technische Schulden](11_risks_and_technical_debt.md) | JVM-64-KB-Limit, 0 offene Technical Debts (TD-01 & TD-02 geschlossen), Systemgrenzen & Phasen 36–104 |
| **12** | [Glossar](12_glossary.md) | Fach- und Architekturbegriffe (XDM, SoA, FFM, `XmlSecurityPolicy`, `CharMapTable`, `PersistentSequenceVector`, JEP 484 u. v. m.) |

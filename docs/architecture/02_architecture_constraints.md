<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 2. Randbedingungen

Dieses Kapitel fasst die technischen und organisatorischen Rahmenbedingungen zusammen, innerhalb derer die Architektur von Dagný entworfen und weiterentwickelt wird.

---

## 2.1 Technische Randbedingungen

| Kategorie | Randbedingung | Konkrete Ausprägung im Repository |
| :--- | :--- | :--- |
| **Java-Plattform** | **Java 25 LTS** als zwingende Ziel- und Toolchain-Version | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) konfiguriert `JavaLanguageVersion.of(25)` sowie die `javac`-Flags `-parameters`, `-Xlint:all,-serial,-processing,-classfile` und `-Werror` mit UTF-8. Voraussetzung für finale JEP-484-(`java.lang.classfile`), `ScopedValue`, `Gatherers` (JEP 485) und Foreign Function & Memory API (`java.lang.foreign.MemorySegment`) ohne Preview-Flags. |
| **Bytecode-Generierung** | **JEP 484 (`java.lang.classfile`)** ohne externe Bytecode-Bibliotheken | Keine Abhängigkeit zu ASM oder ByteBuddy. Generierte Klassen müssen den strengen JVM-Class-File-Verifikationsregeln (StackMapFrames, Typ-Hierarchie, 64-KB-Methodenlimit nach JVMS §4.7.3) genügen. |
| **Klassenladung & Entladbarkeit** | **Hidden Classes mit `ClassData`** | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) lädt kompilierte Stylesheets über `MethodHandles.Lookup.defineHiddenClassWithClassData(..., ClassOption.NESTMATE)`, sodass kurzlebige Stylesheets durch den GC entladen werden können, solange keine statischen Referenzen leaken. |
| **Externe Runtime-Abhängigkeiten** | Minimaler, auditierter Dependency-Footprint | `:runtime` hängt ausschließlich von `com.fasterxml.woodstox:woodstox-core:7.1.0` und `org.codehaus.woodstox:stax2-api:4.2.2` ab; `:compiler` ergänzt lediglich `org.antlr:antlr4-runtime:4.13.2` (plus Build-Time `org.antlr:antlr4:4.13.2`). Kein ICU4J, kein ASM, kein Jackson. |
| **Kein JPMS-Moduldeskriptor** | Klassischer Classpath-Einsatz | Weder `:runtime` noch `:compiler` definieren `module-info.java`; die SPI-Integration erfolgt klassisch über `META-INF/services/` (`javax.xml.transform.TransformerFactory`, `javax.xml.xpath.XPathFactory` sowie `de.lyca.dagny.runtime.transform.CompilerServices$Provider`). |
| **Standard-APIs & XML-Sicherheit** | **JAXP (`javax.xml.transform` & `javax.xml.xpath`)** | [`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java) und [`DagnyXPathFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java) erfüllen den JAXP-Vertrag inkl. thread-sicherer `Templates`/`XPathExpression`, `DOMSource`/`DOMResult`, `StreamSource`/`StreamResult`, `SAXSource`, `XMLConstants.FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_DTD`, `ACCESS_EXTERNAL_STYLESHEET` und Wiederverwendbarkeit von `Transformer` nach `reset()`. |
| **Non-Schema-Aware-Scope** | Fokus auf XSLT 3.0 Basic Processor | Keine XML-Schema-Validierung (XSD 1.1 / `schema_aware`-Importe werden gemäß Spezifikation mit `XTSE1650` / `XTSE1660` abgewiesen). |

---

## 2.2 Organisatorische & Build-Randbedingungen

| Kategorie | Randbedingung | Konkrete Ausprägung |
| :--- | :--- | :--- |
| **Gradle Multi-Project Build** | **Gradle 9.7.1** mit Composite Build `build-logic` | [`settings.gradle.kts`](../../settings.gradle.kts) bindet `build-logic` sowie `:runtime`, `:compiler` und `:test-harness` ein. [`gradle.properties`](../../gradle.properties) aktiviert `org.gradle.configuration-cache=true`, `org.gradle.parallel=true` und `org.gradle.caching=true`. |
| **Keine Abwärtskompatibilität für interne APIs** | Sauberes Refactoring ohne Legacy-Shims | Gemäß [`AGENTS.md`](../../AGENTS.md) sind veraltete interne Klassen, Deprecations oder Kompatibilitätsbrücken unerwünscht und werden direkt ersetzt und entfernt. |
| **Automatisiertes Regressions-Gating** | Verpflichtende Baseline-Prüfung gegen W3C & QT3 | `./scripts/gradle_compact.py check` führt `:test-harness:w3cTest` aus und vergleicht gegen [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) (10.915 Einträge). Jede Regression führt via `ExpectedPassManager` zum Build-Abbruch (`REGRESSIONS DETECTED`). Gleiches gilt für `:test-harness:qt3Test` gegen [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) (20.173 Einträge). |
| **Gepinnte Test-Suite-Artefakte** | Reproduzierbare W3C-/QT3-Katalogversion | [`test-harness/build.gradle.kts`](../../test-harness/build.gradle.kts) pinnt die `w3c/xslt30-test`-Suite exakt auf Commit-SHA `fddf1cf920087e791f13315d68dfbe874d97dc56` (inkl. `qt3-xslt.zip`) und cacht das Archiv unter `$GRADLE_USER_HOME/caches/dagny/w3c-ts/`. |
| **JVM-Ressourcenlimits im Testbetrieb** | Speicher-/Stack-Profile für Massen-Suites | `w3cTest` und `qt3Test` laufen mit `-Xmx8g`, `-XX:+UseParallelGC` und `-Xss8m`; Streaming-Integrationstests (`StreamingLargeFileMemoryIntegrationTest`) erzwingen explizit `-Xmx64m`. |
| **Statische Code-Checks & Quality-Gates** | Strikte Compile-, Style-, LOC-, Architektur- und Coverage-Gates | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) aktiviert `javac` `-Xlint:all,-serial,-processing,-classfile` + `-Werror` (ANTLR-Quellen im separaten `generatedAntlr`-SourceSet ausgenommen), **Checkstyle `14.5.0`** ([`config/checkstyle/checkstyle.xml`](../../config/checkstyle/checkstyle.xml) inkl. SPDX-Apache-2.0-Header- und Import-Hygiene), den cacheable Architektur-Guard `verifyFileSizeLimits` ([`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt) mit **vollständig leerer** [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) — 0 Altlasten > 850 LOC über alle 747 Java-Dateien) sowie **JaCoCo `0.8.16`**. Ergänzend erzwingt [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) **0 `synchronized`** im Produktionscode, strikte Compile-/Runtime-Entkopplung und korrekte Fehlerklassen-Zuordnung. |
| **Governance & Dokumentation** | Versionierte Architektur- und Worklog-Dokumentation | Sowohl die arc42-Dokumentation unter `docs/architecture/` als auch die Phasen-Worklogs unter `docs/worklogs/PHASE_*.md` sind reguläre, in Git getrackte Bestandteile des Repositories. |

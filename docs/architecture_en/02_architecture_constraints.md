<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 2. Architecture Constraints

This chapter summarizes the technical and organizational constraints within which Dagný's architecture is designed and evolved.

---

## 2.1 Technical Constraints

| Category | Constraint | Concrete Manifestation in the Repository |
| :--- | :--- | :--- |
| **Java Platform** | **Java 25 LTS** as mandatory target and toolchain version | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) configures `JavaLanguageVersion.of(25)` as well as the `javac` flags `-parameters`, `-Xlint:all,-serial,-processing,-classfile`, and `-Werror` with UTF-8. Prerequisite for finalized JEP 484 (`java.lang.classfile`), `ScopedValue`, `Gatherers` (JEP 485), and the Foreign Function & Memory API (`java.lang.foreign.MemorySegment`) without preview flags. |
| **Bytecode Generation** | **JEP 484 (`java.lang.classfile`)** without external bytecode libraries | No dependency on ASM or ByteBuddy. Generated classes must satisfy strict JVM class-file verification rules (StackMapFrames, type hierarchy, 64 KB method limit per JVMS §4.7.3). |
| **Class Loading & Unloadability** | **Hidden Classes with `ClassData`** | [`BytecodeCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java) loads compiled stylesheets via `MethodHandles.Lookup.defineHiddenClassWithClassData(..., ClassOption.NESTMATE)`, enabling short-lived stylesheets to be unloaded by the GC as long as no static references leak. |
| **External Runtime Dependencies** | Minimal, audited dependency footprint | `:runtime` depends exclusively on `com.fasterxml.woodstox:woodstox-core:7.1.0` and `org.codehaus.woodstox:stax2-api:4.2.2`; `:compiler` adds only `org.antlr:antlr4-runtime:4.13.2` (plus build-time `org.antlr:antlr4:4.13.2`). No ICU4J, no ASM, no Jackson. |
| **No JPMS Module Descriptor** | Classic classpath deployment | Neither `:runtime` nor `:compiler` defines `module-info.java`; SPI integration uses the classic `META-INF/services/` mechanism (`javax.xml.transform.TransformerFactory`, `javax.xml.xpath.XPathFactory`, and `de.lyca.dagny.runtime.transform.CompilerServices$Provider`). |
| **Standard APIs & XML Security** | **JAXP (`javax.xml.transform` & `javax.xml.xpath`)** | [`DagnyTransformerFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java) and [`DagnyXPathFactory`](../../compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java) fulfill the JAXP contract including thread-safe `Templates`/`XPathExpression`, `DOMSource`/`DOMResult`, `StreamSource`/`StreamResult`, `SAXSource`, `XMLConstants.FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_DTD`, `ACCESS_EXTERNAL_STYLESHEET`, and reusability of `Transformer` after `reset()`. |
| **Non-Schema-Aware Scope** | Focus on XSLT 3.0 Basic Processor | No XML Schema validation (XSD 1.1 / `schema_aware` imports are rejected per specification with `XTSE1650` / `XTSE1660`). |

---

## 2.2 Organizational & Build Constraints

| Category | Constraint | Concrete Manifestation |
| :--- | :--- | :--- |
| **Gradle Multi-Project Build** | **Gradle 9.7.1** with composite build `build-logic` | [`settings.gradle.kts`](../../settings.gradle.kts) includes `build-logic` as well as `:runtime`, `:compiler`, and `:test-harness`. [`gradle.properties`](../../gradle.properties) enables `org.gradle.configuration-cache=true`, `org.gradle.parallel=true`, and `org.gradle.caching=true`. |
| **No Backwards Compatibility for Internal APIs** | Clean refactoring without legacy shims | Per [`AGENTS.md`](../../AGENTS.md), obsolete internal classes, deprecations, or compatibility bridges are undesirable and are replaced and removed directly. |
| **Automated Regression Gating** | Mandatory baseline check against W3C & QT3 | `./scripts/gradle_compact.py check` runs `:test-harness:w3cTest` and compares against [`expected-pass.txt`](../../test-harness/src/test/resources/expected-pass.txt) (10,915 entries). Any regression triggers a build failure (`REGRESSIONS DETECTED`) via `ExpectedPassManager`. The same applies to `:test-harness:qt3Test` against [`expected-pass-qt3.txt`](../../test-harness/src/test/resources/expected-pass-qt3.txt) (20,173 entries). |
| **Pinned Test Suite Artifacts** | Reproducible W3C/QT3 catalog version | [`test-harness/build.gradle.kts`](../../test-harness/build.gradle.kts) pins the `w3c/xslt30-test` suite to exact commit SHA `fddf1cf920087e791f13315d68dfbe874d97dc56` (including `qt3-xslt.zip`) and caches the archive under `$GRADLE_USER_HOME/caches/dagny/w3c-ts/`. |
| **JVM Resource Limits in Testing** | Memory/stack profiles for large suites | `w3cTest` and `qt3Test` run with `-Xmx8g`, `-XX:+UseParallelGC`, and `-Xss8m`; streaming integration tests (`StreamingLargeFileMemoryIntegrationTest`) explicitly enforce `-Xmx64m`. |
| **Static Code Checks & Quality Gates** | Strict compile, style, LOC, architecture, and coverage gates | [`buildlogic.java-common-conventions.gradle.kts`](../../build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) enables `javac` `-Xlint:all,-serial,-processing,-classfile` + `-Werror` (excluding ANTLR sources in the separate `generatedAntlr` source set), **Checkstyle `14.5.0`** ([`config/checkstyle/checkstyle.xml`](../../config/checkstyle/checkstyle.xml) including SPDX Apache-2.0 header and import hygiene), the cacheable architecture guard `verifyFileSizeLimits` ([`VerifyFileSizeLimitsTask`](../../build-logic/src/main/kotlin/VerifyFileSizeLimitsTask.kt) with a **completely empty** [`config/file-size-baseline.txt`](../../config/file-size-baseline.txt) — 0 legacy violations > 850 LOC across all 747 Java files), and **JaCoCo `0.8.16`**. Additionally, [`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java) enforces **0 `synchronized`** in production code, strict compile/runtime decoupling, and proper error-class assignment. |
| **Governance & Documentation** | Versioned architecture and worklog documentation | Both the arc42 documentation (under `docs/architecture/` and `docs/architecture_en/`) and the phase worklogs under `docs/worklogs/PHASE_*.md` are regular Git-tracked artifacts in the repository. |

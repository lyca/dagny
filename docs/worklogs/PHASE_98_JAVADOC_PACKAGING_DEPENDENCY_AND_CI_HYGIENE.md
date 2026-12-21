# Session Context: Phase 98 – Javadoc-Gate, JAR/JPMS-Metadaten, Dependency-Hygiene, Dead-Code-Cleanup & CI-Artefakte (`RELEASE-HYGIENE`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Build-, JVM- & Release-Engineer für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 98** der Dagný-Architektur-Roadmap: **Behebung der aktuell fehlschlagenden Javadoc-Builds in `:runtime` und `:compiler`, Verankerung eines `javadoc`-Gates in `check`, saubere JAR-/JPMS-Paketierungsmetadaten (`Automatic-Module-Name`, `sourcesJar`, `javadocJar`), Bereinigung von Version-Catalog-Drift in `:test-harness`, Entfernung der letzten unreferenzierten Produktionsklasse (`CollationKeyWrapper`) sowie Upload des aggregierten JaCoCo-Reports in GitHub Actions**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Kein Rückwärtskompatibilitäts-Ballast (`AGENTS.md`):**
   - Verwaiste Legacy-Klassen ohne Aufrufer werden ersatzlos entfernt statt als `@Deprecated` mitgeschleppt.
2. **Strikte Build-Qualitätsgates:**
   - `:runtime:javadoc` und `:compiler:javadoc` müssen mit `-Xdoclint:all,-missing` fehlerfrei laufen und im `check`-Lifecycle verankert sein, sodass defekte Javadoc-HTML-Entitäten nie wieder unbemerkt eingeschleppt werden.
   - `javac` (`-Xlint:all,-serial,-processing,-classfile -Werror`), Checkstyle `14.5.0` (`maxWarnings = 0`), `verifyFileSizeLimits` (0 Altlasten), `ArchitectureMetricsTest` und `jacocoAggregatedVerification` müssen vollständig grün bleiben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` und `./scripts/gradle_compact.py :runtime:javadoc :compiler:javadoc`.
4. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`RELEASE-HYGIENE`)

1. **Beide Library-Javadoc-Tasks schlagen aktuell mit Doclint-Fehlern fehl** (`./scripts/gradle_compact.py :runtime:javadoc :compiler:javadoc` → `BUILD FAILED`, 6 Errors):
   - `:runtime:javadoc` (4 Fehler):
     - [`XsCastHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java#L19): `F&O` → unescapetes `&` (`error: semicolon missing`).
     - [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L141): `F&O` → unescapetes `&` (`error: semicolon missing`).
     - [`FormatRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/format/FormatRuntime.java#L26): `(<xsl:number>)` → rohes HTML-Tag statt `{@code <xsl:number>}` (`error: malformed HTML`).
     - [`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java#L748): `depth < targetDepth` → rohes `<` statt `{@code depth < targetDepth}` (`error: malformed HTML`).
   - `:compiler:javadoc` (2 Fehler):
     - [`DagnyXPathFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java#L18): `compiler & engine` → unescapetes `&` (`error: bad HTML entity`).
     - [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L45): `compiler & engine` → unescapetes `&` (`error: bad HTML entity`).
2. **Fehlende JAR-/JPMS-Metadaten & Library-Artefakte:**
   - [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts#L85-L92) packt zwar `LICENSE` und `NOTICE`, setzt aber weder `Automatic-Module-Name` noch `Implementation-Title` / `Implementation-Version` / `Implementation-Vendor` im JAR-Manifest.
   - [`buildlogic.java-library-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-library-conventions.gradle.kts) (oder `:runtime`/`compiler`) aktiviert noch kein `withSourcesJar()` / `withJavadocJar()` für saubere Library-Distributionen.
3. **Version-Catalog-Drift in `:test-harness`:**
   - [`gradle/libs.versions.toml`](file:///projects/dagny/gradle/libs.versions.toml) definiert `junit = "5.11.4"` und `assertj = "3.27.3"` (genutzt via `build-logic`), während [`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L16-L24) `org.junit.jupiter:junit-jupiter:5.12.0`, `assertj-core:3.27.3`, `jmh-core:1.37` und `Saxon-HE:12.5` direkt hardcodiert statt zentral über `libs.versions.toml`.
4. **Letzte komplett unreferenzierte Produktionsklasse im gesamten Repository:**
   - Ein statischer Referenz-Scan über alle 530 Main-Klassen in `:runtime` und `:compiler` ergab exakt **1** komplett verwaiste Top-Level-Klasse: [`CollationKeyWrapper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationKeyWrapper.java) (**0 Referenzen** in `main` und `test`, **0,0 %** JaCoCo-Coverage — abgelöst durch `XdmKeyIndex` / Phase 54 & Schwartzian UCA Keys / Phase 82).
5. **CI-Workflow (`.github/workflows/ci.yml`):**
   - [`.github/workflows/ci.yml`](file:///projects/dagny/.github/workflows/ci.yml#L27-L37) führt `./gradlew build check` aus und lädt `test-results` hoch, erzeugt/publiziert jedoch weder den in Phase 94 eingeführten aggregierten JaCoCo-Report (`jacocoAggregatedReport` → `build/reports/jacoco/aggregated/`) noch prüft es `javadoc`.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 98.1: Javadoc-Fehler beheben, `javadoc`-Gate aktivieren & `CollationKeyWrapper` entfernen (`RELEASE-HYGIENE`)
1. **Behebe alle 6 Javadoc-Doclint-Fehler:**
   - [`XsCastHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XsCastHelper.java#L19): `F&amp;O`
   - [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L141): `F&amp;O`
   - [`FormatRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/format/FormatRuntime.java#L26): `{@code <xsl:number>}`
   - [`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java#L748): `{@code depth < targetDepth}`
   - [`DagnyXPathFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyXPathFactory.java#L18): `compiler &amp; engine`
   - [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L45): `compiler &amp; engine`
2. **Konfiguriere Javadoc-Qualitätsgate in [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts):**
   - Konfiguriere `tasks.withType<Javadoc>().configureEach`:
     - `options.encoding = "UTF-8"`
     - `(options as StandardJavadocDocletOptions).addStringOption("Xdoclint:all,-missing", "-quiet")`
     - `(options as StandardJavadocDocletOptions).addBooleanOption("Werror", true)` (falls mit `-Xdoclint:all,-missing` warnungsfrei; ggf. verbleibende echte Syntax-/Reference-Warnings in `:runtime` und `:compiler` direkt mitbereinigen!).
   - Hänge `tasks.named("javadoc")` in `:runtime` und `:compiler` (z. B. über `buildlogic.java-library-conventions.gradle.kts` oder direkt in `runtime/build.gradle.kts` und `compiler/build.gradle.kts`, sodass `test-harness` JMH-Klassen keinen Overhead erzeugen) an `check` an.
3. **Entferne die unreferenzierte Klasse [`CollationKeyWrapper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationKeyWrapper.java):**
   - Lösche `runtime/src/main/java/de/lyca/dagny/runtime/collation/CollationKeyWrapper.java` ersatzlos und verifiziere mit `grep`, dass keine Code-Referenzen bestehen.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :runtime:javadoc :compiler:javadoc check`
   - Commit: `fix(build): fix Javadoc doclint errors, wire javadoc gate into check, and remove unused CollationKeyWrapper`

### Schritt 98.2: JAR-/JPMS-Manifest-Metadaten, `libs.versions.toml`-Bereinigung & CI-Report-Upload (`RELEASE-HYGIENE`)
1. **Standard-JAR-Manifest & JPMS `Automatic-Module-Name`:**
   - Setze in [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) für `tasks.withType<Jar>().configureEach`:
     - `Implementation-Title = "Dagný ${project.name}"`
     - `Implementation-Version = project.version.toString()`
     - `Implementation-Vendor = "de.lyca.dagny"`
   - Setze `Automatic-Module-Name` in den Library-Modulen:
     - [`runtime/build.gradle.kts`](file:///projects/dagny/runtime/build.gradle.kts): `"Automatic-Module-Name" to "de.lyca.dagny.runtime"` + `java { withSourcesJar(); withJavadocJar() }`
     - [`compiler/build.gradle.kts`](file:///projects/dagny/compiler/build.gradle.kts): `"Automatic-Module-Name" to "de.lyca.dagny.compiler"` + `java { withSourcesJar(); withJavadocJar() }` (beachte: `sourcesJar` sollte `generatedAntlr` nicht doppelt/fehlerhaft verpacken — sauber testen via `./scripts/gradle_compact.py :runtime:assemble :compiler:assemble`!).
2. **Bereinige Dependency-Versionen über [`gradle/libs.versions.toml`](file:///projects/dagny/gradle/libs.versions.toml):**
   - Ergänze `jmh`, `saxon-he` und vereinheitliche `junit` (entweder konsistent `5.12.0` oder `5.11.4` über `libs.versions.toml`, `build-logic` und `test-harness/build.gradle.kts`).
   - Entferne die doppelten/hardcodierten JUnit-/AssertJ-Deklarationen in [`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L16-L24) zugunsten von `libs.*` (die `JvmTestSuite` aus `build-logic` bringt JUnit Jupiter + AssertJ bereits mit!).
3. **Aktualisiere [`.github/workflows/ci.yml`](file:///projects/dagny/.github/workflows/ci.yml):**
   - Führe `./gradlew build check jacocoAggregatedReport` aus (deckt durch Schritt 98.1 auch `javadoc`, `jacocoAggregatedVerification`, `verifyFileSizeLimits`, `checkstyleMain` und `w3cTest` ab).
   - Ergänze einen Upload-Step (oder erweitere `test-results` / separaten `jacoco-report`-Artifact-Upload) für `build/reports/jacoco/aggregated/`.
4. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :runtime:assemble :compiler:assemble jacocoAggregatedReport check`
   - Prüfe per `jar xf` / `unzip -p` die erzeugten `MANIFEST.MF`-Einträge (`Automatic-Module-Name`, `Implementation-Version`) in `runtime/build/libs/*.jar` und `compiler/build/libs/*.jar`.
   - Commit: `chore(build): add JPMS Automatic-Module-Name, sources/javadoc jars, unify version catalog, and upload JaCoCo report in CI`

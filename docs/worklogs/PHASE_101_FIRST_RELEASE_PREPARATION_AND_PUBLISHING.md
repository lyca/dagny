# Session Context: Phase 101 – Vorbereitung & Durchführung des ersten Releases (`v0.1.0`) (`RELEASE-0.1.0`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Release-, Build- & JVM-Engineer für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 101** der Dagný-Architektur-Roadmap: **vollständige Release-Vorbereitung und -Automatisierung für das erste öffentliche Release `0.1.0` (`de.lyca.dagny:runtime` & `de.lyca.dagny:compiler`) inklusive zentraler Versionierung, reproduzierbarer JARs, Maven-Publishing & GPG-Signierung, `CHANGELOG.md`, `SECURITY.md`, externem Consumer-Smoke-Test, GitHub-Actions-Release-Pipeline und sauberem Release-Cut (`v0.1.0` → `0.2.0-SNAPSHOT`)**.

Beachte zwingend die folgenden **Arbeits- und Sicherheitsregeln**:
1. **Nur Library-Module publizieren:**
   - Ausschließlich `:runtime` (`de.lyca.dagny:runtime`) und `:compiler` (`de.lyca.dagny:compiler`) erhalten das Publish-Plugin. `:test-harness` (mit `jmh-core` und `Saxon-HE`) wird **nicht** publiziert.
   - Die generierten POMs dürfen ausschließlich Produktionsabhängigkeiten enthalten (`:runtime` → `woodstox-core`, `stax2-api`; `:compiler` → `:runtime`, `antlr4-runtime`), **keine** `antlr4`-Tool-, JUnit-, AssertJ-, JMH- oder Saxon-Abhängigkeiten.
2. **Gradle 9.7.1 + Configuration Cache Kompatibilität:**
   - Alle neuen Plugins/Tasks in `build-logic` müssen vollständig kompatibel mit `org.gradle.configuration-cache=true`, `parallel=true` und `caching=true` sein (kein `project`-Zugriff zur Ausführungszeit, keine impliziten Task-Abhängigkeiten bei `generatedAntlr`).
3. **Kein ungewollter Remote-Push / Publish ohne explizite Freigabe:**
   - Schritte 101.1–101.3 und der lokale Pre-Release-Verify (101.4a) laufen vollständig lokal & reproduzierbar. `git push origin main`, `git push origin v0.1.0` und tatsächliche Remote-Releases erfolgen erst nach expliziter Bestätigung durch den Nutzer!
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. voller W3C-XSLT-3.0-Suite, Checkstyle, Javadoc, `verifyFileSizeLimits`, `jacocoAggregatedVerification`), `./scripts/gradle_compact.py :test-harness:qt3Test` sowie `publishToMavenLocal` + externer JAR-Smoke-Test.
5. **Git-Disziplin:** Atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`RELEASE-0.1.0`)

1. **Repository & Projekt-Metadaten (Stand Phase 100):**
   - Remote: `git@github.com:lyca/dagny.git` (`https://github.com/lyca/dagny`), aktuell noch **0** Git-Tags und **62 Commits** vor `origin/main`.
   - Koordinaten (bereits in [`07_deployment_view.md`](file:///projects/dagny/docs/architecture_en/07_deployment_view.md#L10-L14) dokumentiert):
     - `de.lyca.dagny:runtime` (`Automatic-Module-Name: de.lyca.dagny.runtime`)
     - `de.lyca.dagny:compiler` (`Automatic-Module-Name: de.lyca.dagny.compiler`)
   - Lizenz & Copyright: Apache License, Version 2.0 ([`LICENSE`](file:///projects/dagny/LICENSE), [`NOTICE`](file:///projects/dagny/NOTICE): `Copyright 2026 Michele`).
   - JAR-Artefakte bereits vorhanden (`-jar`, `-sources.jar`, `-javadoc.jar`, `META-INF/LICENSE`, `META-INF/NOTICE`, `Implementation-*`, `Automatic-Module-Name`, 3 SPI-Dateien in `:compiler`).
2. **Konkrete Lücken vor dem ersten Release `0.1.0`:**
   - **Hardcodierte Version:** [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts#L13) setzt `version = "0.1.0-SNAPSHOT"` im Convention-Plugin statt zentral über [`gradle.properties`](file:///projects/dagny/gradle.properties).
   - **Reproduzierbare JARs:** `tasks.withType<Jar>()` setzt noch nicht `isPreserveFileTimestamps = false` und `isReproducibleFileOrder = true`.
   - **Fehlendes `maven-publish` & `signing`:** Es existiert noch kein `buildlogic.maven-publish-conventions.gradle.kts` mit POM-Metadaten (SCM, License, Developer, URL), optionalem GPG-Signing (`signingKey`/`signingPassword`), `publishToMavenLocal`, GitHub Packages und Maven-Central-Staging-Bundle.
   - **Fehlende Release-Dokumente:** Im Repo-Root fehlen [`CHANGELOG.md`](file:///projects/dagny/CHANGELOG.md) und [`SECURITY.md`](file:///projects/dagny/SECURITY.md); in [`README.md`](file:///projects/dagny/README.md) fehlt ein *Installation / Maven & Gradle Coordinates*-Abschnitt.
   - **Fehlender Release-Workflow:** Unter [`.github/workflows/`](file:///projects/dagny/.github/workflows/) existiert nur [`ci.yml`](file:///projects/dagny/.github/workflows/ci.yml), aber noch kein tag-gesteuerter `release.yml`-Workflow.

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 101.1: Zentrale Versionierung, reproduzierbare JARs & Maven-Publishing-Convention (`RELEASE-0.1.0`)
1. **Zentrale Version in [`gradle.properties`](file:///projects/dagny/gradle.properties):**
   - Ergänze `version=0.1.0-SNAPSHOT` (oder `dagnyVersion=0.1.0-SNAPSHOT`) in `gradle.properties`.
   - Ersetze die hardcodierte Zeile `version = "0.1.0-SNAPSHOT"` in [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts#L12-L13) durch das Lesen aus den Gradle-Properties (inkl. Fallback/Überschreibbarkeit per `-Pversion=...`, auch im Root-Projekt [`build.gradle.kts`](file:///projects/dagny/build.gradle.kts)).
2. **Reproduzierbare JAR-Builds:**
   - Ergänze in [`buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts#L99-L113) innerhalb von `tasks.withType<Jar>().configureEach`:
     - `isPreserveFileTimestamps = false`
     - `isReproducibleFileOrder = true`
3. **Neues Convention-Plugin `build-logic/src/main/kotlin/buildlogic.maven-publish-conventions.gradle.kts`:**
   - Plugins: `maven-publish`, `signing`.
   - `publishing.publications.register<MavenPublication>("mavenJava")`:
     - `from(components["java"])`
     - `pom`:
       - `name.set("Dagný ${project.name}")`
       - `description` (modul-spezifisch überschreibbar, Default: `"Dagný XSLT 3.0 & XPath 3.1 compiler and runtime engine for Java 25 LTS"`)
       - `url.set("https://github.com/lyca/dagny")`
       - `licenses`: Apache License, Version 2.0 (`https://www.apache.org/licenses/LICENSE-2.0.txt`)
       - `developers`: `id = "lyca"`, `name = "Michele"`, `url = "https://github.com/lyca"`
       - `scm`: `connection = "scm:git:https://github.com/lyca/dagny.git"`, `developerConnection = "scm:git:ssh://git@github.com/lyca/dagny.git"`, `url = "https://github.com/lyca/dagny"`
   - `publishing.repositories`:
     - `maven { name = "GitHubPackages"; url = uri("https://maven.pkg.github.com/lyca/dagny"); credentials { username = providers.environmentVariable("GITHUB_ACTOR").orNull; password = providers.environmentVariable("GITHUB_TOKEN").orNull } }`
     - `maven { name = "LocalStaging"; url = rootProject.layout.buildDirectory.dir("staging-deploy").get().asFile.toURI() }` (für prüfbare Release-Bundles / Maven Central Portal Upload inkl. `.asc`/`.sha256`/`.sha512`).
   - `signing`:
     - Konditionales In-Memory-PGP-Signing via `providers.gradleProperty("signingKey").orElse(providers.environmentVariable("SIGNING_KEY"))` und `signingPassword` / `SIGNING_PASSWORD`: `isRequired = signingKey.isPresent` (sodass lokale `publishToMavenLocal`-Läufe ohne GPG-Key sauber durchlaufen, CI-Release-Builds mit Key aber zwingend signieren).
4. **Aktivierung in [`runtime/build.gradle.kts`](file:///projects/dagny/runtime/build.gradle.kts) & [`compiler/build.gradle.kts`](file:///projects/dagny/compiler/build.gradle.kts):**
   - Binde `id("buildlogic.maven-publish-conventions")` in beiden Library-Modulen ein und setze je eine präzise `pom.description` (nicht in `test-harness/build.gradle.kts`!).
   - Prüfe bei `:compiler`, ob `sourcesJar` + `generateGrammarSource` sauber ohne Configuration-Cache- oder Implicit-Dependency-Fehler laufen.
5. **Lokale Publikations-, POM- & Standalone-Consumer-Verifikation:**
   - `./scripts/gradle_compact.py :runtime:publishToMavenLocal :compiler:publishToMavenLocal :runtime:publishAllPublicationsToLocalStagingRepository :compiler:publishAllPublicationsToLocalStagingRepository`
   - Prüfe die generierten POMs unter `build/staging-deploy/de/lyca/dagny/runtime/` und `compiler/`:
     - `:runtime` POM listet exakt `woodstox-core:7.1.0` & `stax2-api:4.2.2`.
     - `:compiler` POM listet exakt `de.lyca.dagny:runtime:<version>` (compile) & `antlr4-runtime:4.13.2` (runtime) — **keine** `antlr4`-Tool- oder Test-Abhängigkeiten.
   - Prüfe per `jar tf` / kurzem Java-Smoke-Test gegen die publizierten JARs aus `~/.m2/repository` (mit nur `compiler`, `runtime`, `woodstox-core`, `stax2-api`, `antlr4-runtime` im Classpath):
     - `TransformerFactory.newInstance()` liefert `DagnyTransformerFactory` und transformiert ein XSLT-3.0-Stylesheet fehlerfrei.
     - `XPathFactory.newInstance()` liefert `DagnyXPathFactory` und evaluiert einen XPath-3.1-Ausdruck (`parse-json('{"k":42}')?k` → `42`) fehlerfrei.
   - Commit: `build(release): externalize version, enable reproducible jars, and configure maven-publish with conditional signing`

### Schritt 101.2: `CHANGELOG.md`, `SECURITY.md` & Dependency-Dokumentation (`RELEASE-0.1.0`)
1. **Erstelle [`CHANGELOG.md`](file:///projects/dagny/CHANGELOG.md) (Keep a Changelog 1.1.0 & SemVer):**
   - Sektion `[Unreleased]` sowie vorbereitete Release-Sektion `[0.1.0] - YYYY-MM-DD` (mit den Highlights des Erstreleases: Java 25 LTS & JEP 484 Bytecode Synthesis, 100,0 % W3C XSLT 3.0 & 99,6 % QT3 XPath 3.1/F&O, SoA `FlatNodeStore` & Off-Heap FFM `MemorySegmentNodeStore`, StAX-Streaming `streamable="yes"`, Project-Loom-Sicherheit ohne `ThreadLocal`/`synchronized`, `XmlSecurityPolicy` & `SafeHttpLoader`, JAXP `TransformerFactory` & `XPathFactory` SPI, JMH-Performance-Profil vs. Saxon-HE 12.5 / Xalan, `Automatic-Module-Name` & Maven-Artefakte).
2. **Erstelle [`SECURITY.md`](file:///projects/dagny/SECURITY.md):**
   - Dokumentiere unterstützte Versionen (`0.1.x` auf Java 25 LTS), den sicheren Meldeweg für Schwachstellen (GitHub Private Vulnerability Reporting / Maintainer-Kontakt), sowie das eingebaute Security-Modell (`XmlSecurityPolicy`, `FEATURE_SECURE_PROCESSING`, `ACCESS_EXTERNAL_*`, `SafeHttpLoader`, XXE-/Billion-Laughs-/SSRF-Härtung).
3. **Aktualisiere [`README.md`](file:///projects/dagny/README.md) (und [`07_deployment_view.md`](file:///projects/dagny/docs/architecture_en/07_deployment_view.md) DE/EN):**
   - Ergänze im *Quickstart* von `README.md` einen kompakten Abschnitt **Installation (Gradle & Maven)** mit den Koordinaten `de.lyca.dagny:compiler:0.1.0` (inkl. Hinweis, dass `de.lyca.dagny:runtime` transitiv enthalten ist und Java 25 LTS benötigt wird) sowie Links auf `CHANGELOG.md` und `SECURITY.md`.
   - Aktualisiere in `docs/architecture/07_deployment_view.md` und `docs/architecture_en/07_deployment_view.md` den Hinweis auf `maven-publish` & reproduzierbare JARs.
4. **Verifikation & Commit:**
   - Prüfe alle neuen Markdown-Links auf Existenz.
   - Commit: `docs(release): add CHANGELOG.md, SECURITY.md, and Maven/Gradle coordinates in README`

### Schritt 101.3: GitHub-Actions-Release-Workflow & optionaler QT3-CI-Workflow (`RELEASE-0.1.0`)
1. **Erstelle [`.github/workflows/release.yml`](file:///projects/dagny/.github/workflows/release.yml):**
   - Trigger: `push.tags: ['v*']` (sowie `workflow_dispatch` mit optionalem `dry_run`-Flag).
   - Permissions: `contents: write`, `packages: write`.
   - Steps:
     1. Checkout, Setup JDK 25, Setup Gradle (konsistent mit [`.github/workflows/ci.yml`](file:///projects/dagny/.github/workflows/ci.yml)).
     2. **Tag-vs-Version-Guard:** Prüfe, dass die Version aus `gradle.properties` exakt dem Tag ohne führendes `v` entspricht (`v0.1.0` ↔ `0.1.0`) und **kein** `-SNAPSHOT` enthält!
     3. **Full Verification Gate:** `./gradlew build check jacocoAggregatedReport` (führt alle Unit-Tests, Checkstyle, Javadoc, `verifyFileSizeLimits`, `jacocoAggregatedVerification` und die komplette W3C-XSLT-3.0-Suite aus).
     4. **Publish to LocalStaging & Checksums:** `./gradlew :runtime:publishAllPublicationsToLocalStagingRepository :compiler:publishAllPublicationsToLocalStagingRepository` (mit optionalem GPG-Signing über Secrets `SIGNING_KEY` & `SIGNING_PASSWORD`) sowie Erzeugung einer `SHA256SUMS.txt` für die Release-JARs.
     5. **Publish to GitHub Packages:** `./gradlew :runtime:publishAllPublicationsToGitHubPackagesRepository :compiler:publishAllPublicationsToGitHubPackagesRepository` (via `GITHUB_TOKEN`, übersprungen bei `dry_run`).
     6. **Create GitHub Release:** via `gh release create "$GITHUB_REF_NAME"` (oder `softprops/action-gh-release`) mit den Release-Notes aus `CHANGELOG.md` sowie angehängten `runtime-*.jar`, `compiler-*.jar` (inkl. `-sources.jar`, `-javadoc.jar`) und `SHA256SUMS.txt`.
2. **Optional — separater Workflow [`.github/workflows/qt3.yml`](file:///projects/dagny/.github/workflows/qt3.yml):**
   - Trigger: `workflow_dispatch` und `schedule` (z. B. wöchentlich sonntags), führt `./gradlew :test-harness:qt3Test` aus, um neben `w3cTest` (in `ci.yml`) auch die 20.173 QT3-Tests regelmäßig in CI abzusichern.
3. **Verifikation & Commit:**
   - Validiere die YAML-Syntax aller Workflow-Dateien (`python3 -c 'import yaml ...'` bzw. Strukturcheck).
   - Commit: `ci(release): add tag-driven GitHub Actions release workflow and scheduled QT3 verification`

### Schritt 101.4: Finaler Pre-Release-Gate & Release-Cut `v0.1.0` (`RELEASE-0.1.0`)
1. **Finaler Pre-Release-Volltest (lokal, vor dem Version-Bump):**
   - `./scripts/gradle_compact.py check` (inkl. aller **10.915** W3C-XSLT-3.0-Tests, Checkstyle, Javadoc, `verifyFileSizeLimits`, `jacocoAggregatedVerification`).
   - `./scripts/gradle_compact.py :test-harness:qt3Test` (alle **20.173** QT3-Tests, 0 Regressionen).
   - Verifiziere `git status` sauber.
2. **Release-Cut `0.1.0`:**
   - Setze `version=0.1.0` in [`gradle.properties`](file:///projects/dagny/gradle.properties) und aktualisiere ggf. `0.1.0-SNAPSHOT` → `0.1.0` in [`docs/architecture/07_deployment_view.md`](file:///projects/dagny/docs/architecture/07_deployment_view.md) / [`docs/architecture_en/07_deployment_view.md`](file:///projects/dagny/docs/architecture_en/07_deployment_view.md) & `README.md` (falls Snapshot-Version erwähnt) sowie das Release-Datum in [`CHANGELOG.md`](file:///projects/dagny/CHANGELOG.md).
   - Führe `./scripts/gradle_compact.py check -PskipW3c=true :runtime:publishToMavenLocal :compiler:publishToMavenLocal` aus und prüfe die erzeugten `0.1.0`-JARs & POMs (inkl. `Implementation-Version: 0.1.0`).
   - Commit: `chore(release): prepare release 0.1.0`
   - Erstelle annotierten Git-Tag: `git tag -a v0.1.0 -m "Release v0.1.0"`
3. **Post-Release-Bump auf nächsten Entwicklungszyklus:**
   - Setze `version=0.2.0-SNAPSHOT` in [`gradle.properties`](file:///projects/dagny/gradle.properties) und ergänze eine leere `## [Unreleased]`-Sektion in [`CHANGELOG.md`](file:///projects/dagny/CHANGELOG.md).
   - Commit: `chore(release): bump version to 0.2.0-SNAPSHOT`
4. **Remote-Veröffentlichung (erst nach expliziter Nutzer-Freigabe!):**
   - `git push origin main`
   - `git push origin v0.1.0` (löst `.github/workflows/release.yml` für GitHub Release & GitHub Packages aus).
   - Optional für Maven Central Portal: ZIP-Bundle aus `build/staging-deploy/` (mit GPG `.asc`-Signaturen) im Sonatype Central Portal hochladen.

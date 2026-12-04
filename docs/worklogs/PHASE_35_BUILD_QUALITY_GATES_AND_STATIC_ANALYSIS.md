# Session Context: Phase 35 – Build-Hardening, Statische Code-Qualität & Coverage-Gates (`build-logic`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 35** der Dagny-Architektur-Roadmap: **Integration automatisierter Code-Quality-, Linting-, Lizenzheader- und Test-Coverage-Gates in `build-logic` sowie strikte Durchsetzung der Architektur- und Dateigrößen-Invarianten im Gradle-Build (`./gradlew check`), um den in [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) genannten Punkt „Fehlende Gradle-Code-Quality-Plugins" vollständig abzuschließen**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Java-25-Kompatibilität:** Alle eingesetzten Gradle-Plugins und Compiler-Checks müssen zu 100 % mit **Java 25 LTS** (OpenJDK 25) und dem Gradle-Build (`build-logic`) kompatibel sein.
2. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (bzw. `./gradlew check -PskipW3c=true`) muss nach Einführung der Quality-Gates fehler- und warnungsfrei durchlaufen.
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen.
4. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (35.1, 35.2) sofort mit einem atomaren **Conventional Commit** (inkl. `Generated-by: Antigravity` Footer) ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Technische Schuld laut `11_risks_and_technical_debt.md`

In Abschnitt 11.2 von [`11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) ist dokumentiert:
> **Fehlende Gradle-Code-Quality-Plugins:** `build-logic` konfiguriert bislang keine statischen Analyzer oder Formatter (kein Checkstyle, SpotBugs, PMD, Spotless oder JaCoCo).

Aktuell besteht [`build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts`](file:///projects/dagny/build-logic/src/main/kotlin/buildlogic.java-common-conventions.gradle.kts) aus lediglich 36 Zeilen und aktiviert außer `-parameters` keinerlei Compiler-Lints (`-Xlint`), keinen Coverage-Report (`jacoco`), keine Lizenz-/Formatierungsprüfung und keinen automatisierten Check für die Architektur-Regeln (wie das Dateigrößen-Limit aus `AGENTS.md`).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 35.1: Compiler-Warning-Gates (`-Xlint`), Checkstyle & Architektur-/LOC-Guard in `build-logic`
1. **Strikte Java-25-Compiler-Checks (`JavaCompile` in `buildlogic.java-common-conventions.gradle.kts`):**
   - Aktiviere aussagekräftige `javac`-Lints (`-Xlint:all,-serial,-processing`, bei ANTLR-generierten Quellen gezielt ausgenommen) und behebe eventuelle Compiler-Warnungen (wie ungenutzte Imports, Raw-Types, fehlende `@Override`-Annotationen oder deprecated API-Aufrufe) in `:runtime`, `:compiler` und `:test-harness`.
2. **Checkstyle & Architektur-GuardTask in `build-logic`:**
   - Integriere das Gradle `checkstyle`-Plugin in `buildlogic.java-common-conventions.gradle.kts` mit einer schlanken, auf Java 25 abgestimmten Konfiguration `config/checkstyle/checkstyle.xml` (Prüfung auf ungenutzte/Wildcard-Imports, SPDX-Apache-2.0-Header-Konsistenz, grundlegende Code-Hygiene; ANTLR-generierte Quellen unter `build/generated-src` ausgenommen).
   - Registriere in `buildlogic.java-common-conventions.gradle.kts` einen schnellen, inkrementellen Gradle-Verification-Task `verifyFileSizeLimits` (eingehängt in `check`), der automatisch sicherstellt, dass keine Java-Quelldatei im Projekt das Architektur-Hardlimit von **850 LOC** überschreitet.
3. **Commit:** `build(quality): enable javac Xlint, Checkstyle, and automated LOC architecture guard in build-logic`

### Schritt 35.2: JaCoCo Code-Coverage-Reporting & Finales Update von `11_risks_and_technical_debt.md`
1. **JaCoCo-Integration für Java 25 (`jacoco` Plugin):**
   - Konfiguriere das `jacoco`-Plugin (mit aktueller Java-25-fähiger JaCoCo-Tool-Version, z. B. `0.8.13` / `0.8.14`) in `buildlogic.java-common-conventions.gradle.kts`, sodass `./gradlew test jacocoTestReport` XML- und HTML-Coverage-Reports für `:runtime` und `:compiler` erzeugt.
2. **Abschluss-Verifikation & Dokumentations-Abgleich:**
   - Führe `./scripts/gradle_compact.py check -PskipW3c=true` sowie `jacocoTestReport` aus und prüfe, dass alle Checks, Unit-Tests und Lints grün sind.
   - Aktualisiere [`docs/architecture/11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture/11_risks_and_technical_debt.md) und [`docs/architecture/10_quality_requirements.md`](file:///projects/dagny/docs/architecture/10_quality_requirements.md), um die neuen Build-Quality-Gates zu dokumentieren.
3. **Commit:** `build(jacoco,docs): configure JaCoCo coverage reporting and update arc42 technical debt status`

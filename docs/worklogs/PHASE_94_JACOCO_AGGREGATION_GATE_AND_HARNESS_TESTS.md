# Session Context: Phase 94 – Multi-Modul-JaCoCo-Aggregation, Coverage-Gate & Test-Harness-Selbsttests (`TEST-INFRA`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 94** der Dagný-Architektur-Roadmap: **Einführung eines aggregierten Multi-Modul-JaCoCo-Coverage-Reports (`:runtime` + `:compiler` + `:test-harness`, ohne ANTLR-generierten Code und ohne JMH-Benchmarks) inklusive `jacocoTestCoverageVerification`-Floor-Gate, Entfernung des ungenutzten Legacy-Shims [`compiler/.../output/XmlSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java) sowie Schließung der 0-%-Testlücken im W3C-/QT3-Test-Harness (`ExpectedPassManager` & `ResultAssertion`-Implementierungen)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Aussagekräftige Coverage-Metriken ohne Modul-Blindflug:**
   - Bislang misst `:runtime:jacocoTestReport` nur `:runtime:test` (`50,2 %` Line), obwohl `:compiler:test` große Teile von `:runtime` mit abdeckt (aggregiert tatsächlich `69,9 %` Line / `52,4 %` Branch).
   - Ein aggregierter Gradle-Report (`jacocoAggregatedReport` + `jacocoAggregatedVerification`) führt `runtime/build/jacoco/test.exec`, `compiler/build/jacoco/test.exec` und `test-harness/build/jacoco/test.exec` zusammen und schließt `**/XPath31*.class` sowie `**/de/lyca/dagny/benchmark/**` sauber aus.
2. **Kein Legacy-Ballast:**
   - Entferne [`compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java) (ungenutzter Compatibility-Alias mit `0/2` getesteten Zeilen und 0 Referenzen im Projekt).
3. **Verlässlichkeit der W3C-/QT3-Regressionssicherung:**
   - Die Assertion- und Baseline-Klassen in `test-harness/src/main/java/de/lyca/dagny/harness/w3c/` sind der Wächter über 31.096 Konformitätstests (`expected-pass.txt` & `expected-pass-qt3.txt`) — Fehler dort könnten stille False-Positives erzeugen und müssen durch schnelle Unit-Tests abgesichert sein.
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, Checkstyle (`maxWarnings = 0`), LOC-Limit (≤ 850 LOC / neue Testklasse ≤ 500 LOC); atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`TEST-INFRA`)

1. **Aktuelle aggregierte Unit-Test-Coverage (über `:runtime:test` + `:compiler:test` + `:test-harness:test`, ohne ANTLR-Parser):**
   - `:runtime`: **69,9 % Line** (`24.926 / 35.675`), **52,4 % Branch** (`18.100 / 34.534`) — im isolierten `:runtime:jacocoTestReport` jedoch irreführend nur `50,2 % Line / 35,9 % Branch`.
   - `:compiler`: **73,1 % Line** (`24.742 / 33.837`), **52,8 % Branch** (`15.730 / 29.809`).
   - `:test-harness` (`harness.w3c`): **51,0 % Line** (`1.412 / 2.768`), **38,1 % Branch** (`1.156 / 3.034`).
   - Es existiert weder ein aggregierter JaCoCo-Report noch ein `jacocoTestCoverageVerification`-Floor-Gate in `build-logic` oder dem Root-Build.
2. **Ungenutztes Legacy-Shim:**
   - [`compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java) (`0,0 %` Coverage, 0 Referenzen).
3. **Ungetestete W3C-/QT3-Harness-Klassen (`0 %` in `:test-harness:test`):**
   - [`ExpectedPassManager.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/ExpectedPassManager.java) (`0/106` Zeilen),
   - [`ResultDocumentAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/ResultDocumentAssertion.java) (`0/47`), [`StringValueAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/StringValueAssertion.java) (`0/40`), [`AssertMessageAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/AssertMessageAssertion.java) (`0/36`), [`AssertEqAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/AssertEqAssertion.java) (`0/34`), [`AllOfAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/AllOfAssertion.java) (`0/21`), [`SerializationMatchesAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/SerializationMatchesAssertion.java) (`0/16`), [`XPathAssertAssertion.java`](file:///projects/dagny/test-harness/src/main/java/de/lyca/dagny/harness/w3c/XPathAssertAssertion.java) (`24,7 %`).

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 94.1: Aggregierter JaCoCo-Report, Coverage-Floor-Gate & Legacy-Cleanup (`TEST-INFRA`)
1. **Entferne ungenutztes Legacy-Shim:**
   - Lösche [`compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/output/XmlSerializer.java) (vorher per `grep` bestätigen, dass keine Referenz existiert).
2. **Konfiguriere aggregierten JaCoCo-Report & Verification-Gate (`build.gradle.kts` / `build-logic`):**
   - Ergänze einen Root-Task `jacocoAggregatedReport` (HTML + XML unter `build/reports/jacoco/aggregated/`), der die `test.exec`-Dateien von `:runtime`, `:compiler` und `:test-harness` über die Produktionsklassen von `:runtime` und `:compiler` (exkl. `**/XPath31*.class`) aggregiert.
   - Ergänze einen Task `jacocoAggregatedVerification` (eingebunden in `check` oder separat dokumentiert) mit einem realistischen Start-Ratchet-Floor (z. B. aggregiert `LINE >= 0.70`, `BRANCH >= 0.50` — wird in Phase 97 nach dem Testausbau hochgezogen!).
   - Schließe `**/XPath31*.class` auch im Modul-Task `:compiler:jacocoTestReport` sauber aus.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification`
   - `./scripts/gradle_compact.py check`
   - Commit: `build: add aggregated multi-module JaCoCo coverage report, ratchet gate, and remove unused XmlSerializer alias`

### Schritt 94.2: Unit-Tests für `ExpectedPassManager` & alle `ResultAssertion`-Implementierungen (`TEST-INFRA`)
1. **Neue Testklasse `test-harness/src/test/java/de/lyca/dagny/harness/w3c/ExpectedPassManagerTest.java` (≤ 300 LOC):**
   - Teste Laden existierender/fehlender Baseline-Dateien, Regressionserkennung (`previously passed → now failed`), Progressions-Aufzeichnung (`recordPassed`), sortiertes deterministisches Zurückschreiben auf `@TempDir` sowie Strict-Mode.
2. **Erweitere [`ResultAssertionTest.java`](file:///projects/dagny/test-harness/src/test/java/de/lyca/dagny/harness/w3c/ResultAssertionTest.java) (oder neue `W3cAssertionsCoverageTest.java`, ≤ 400 LOC):**
   - Decke Positiv- und Negativfälle für `AllOfAssertion`, `AnyOfAssertion`, `NotAssertion`, `AssertEqAssertion`, `AssertDeepEqAssertion`, `AssertCountAssertion`, `AssertTypeAssertion`, `AssertMessageAssertion`, `StringValueAssertion` (`normalize-space`), `SerializationMatchesAssertion` (Regex/Flags), `ResultDocumentAssertion`, `XPathAssertAssertion` und `XmlAssertion` ab.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:jacocoTestReport` (Ziel: `:test-harness` Line-Coverage von `51 %` auf **≥ 70 %**).
   - `./scripts/gradle_compact.py check`
   - Commit: `test(test-harness): add unit test coverage for ExpectedPassManager and W3C ResultAssertion implementations`

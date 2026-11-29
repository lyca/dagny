<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 11. Risiken und technische Schulden

Dieses Kapitel fasst bekannte technische Risiken, bewusste Systemgrenzen und verbleibende technische Schulden auf Basis des realen Repository-Stands zusammen.

---

## 11.1 Technische Risiken & Gegenmaßnahmen

| ID | Risiko / Herausforderung | Auswirkung | Aktuelle Mitigation |
| :-: | :--- | :--- | :--- |
| **R-01** | **64-KB-Methodenlimit der JVM (JVMS §4.7.3)** | Sehr große XSLT-Templates, tiefe `xsl:choose`-Kaskaden oder Stylesheets mit hunderten globalen Variablen/Modi können das `Code`-Attributlimit von 65.535 Bytes pro JVM-Methode sprengen und zu `VerifyError`/`ClassFormatError` bei der Class-File-Generierung führen. | [`BytecodeSizeEstimator`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeSizeEstimator.java) (`MAX_METHOD_BYTE_ESTIMATE = 8_000`), [`InstructionChunker`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionChunker.java) und [`ChunkManager`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/ChunkManager.java) zerlegen große Instruktionskörper in private `chunk_N`-Methoden; [`TransformMethodCompiler`](../../compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformMethodCompiler.java) batcht globale Variablen (40er-Batches) sowie Modi und Initial-Templates (50er-Batches). |
| **R-02** | **Komplexität der W3C-Streamability-Regeln (§19)** | Fehlerhafte Posture-/Sweep-Ableitungen bei zusammengesetzten Ausdrücken (`xsl:fork`, `xsl:merge`, benutzerdefinierten `xsl:function`-Kategorien, Accumulatoren) können fälschlich `XTSE3430` werfen oder nicht-streamable Konstrukte durchlassen. | Dedizierte, von `ThreadLocal`s befreite Analysatoren (`StreamabilityChecker`, `XPathStreamabilityAnalyzer`, `FunctionStreamabilityAnalyzer`), kontrollierte Teilbaum-Materialisierung (`materializeSubtree()`) bei `fn:copy-of`/`fn:snapshot` sowie konfigurierbares `streaming-fallback`-Attribut. |
| **R-03** | **Monolithische Einzel-Instruktionen beim Method-Splitting** | Während Instruktionslisten sauber gechunkt werden, kann ein einzelner extrem großer, tief verschachtelter XPath-/Choose-Ausdruck innerhalb einer Instruktion theoretisch weiterhin stark zum Bytecode-Wachstum einer Chunk-Methode beitragen. | Konservative Schranke (`8_000` Bytes vs. 65.535-Byte-Hardlimit) lässt ausreichend Headroom; komplexe Teilausdrücke im XPath-Compiler können bei Bedarf selektiv auf `Controller.evalSequence` zurückfallen. |
| **R-04** | **Strikte Bindung an Java 25 LTS** | Anwendungen auf älteren Java-LTS-Versionen (17/21) können Dagný nicht einsetzen. | Bewusste Architekturentscheidung (siehe [ADR-001](09_architecture_decisions.md) & [ADR-007](09_architecture_decisions.md)), da Java 25 die erste LTS-Version mit finaler Class-File-API (JEP 484) und `ScopedValue` ist. |

---

## 11.2 Bewusste Abgrenzungen & Verbleibende Lücken (Technical Debt)

| Bereich | Aktueller Befund | Einordnung & Weiteres Vorgehen |
| :--- | :--- | :--- |
| **Non-Schema-Aware-Scope** | Keine XSD-1.1-Validierung, kein `xsl:import-schema`, keine Schema-Typannotationen am `FlatNodeStore`. | Bewusste Produktentscheidung ([ADR-008](09_architecture_decisions.md)); `schema_aware`-Fälle werden mit `XTSE1650`/`XTSE1660` abgewiesen. |
| **Verbleibende 96 QT3-Testfälle (0,5 %)** | In `qt3Test` bestehen **20.151 / 20.247** Tests (**99,5 %**). Die verbleibenden **96** Fehlschläge konzentrieren sich auf wenige klar umrissene Cluster: `fn-load-xquery-module` (30 — XQuery-Modul-Laden außerhalb XSLT-Scope), `prod-UnaryLookup` (20), `fn-format-dateTime`/`fn-format-time` (13), `fn-matches.re` (8 — Randfälle zwischen JDK `java.util.regex` und XSD-Regex-Semantik), `op-same-key` (4), `map-merge` (3), `fn-normalize-unicode` (2), `fn-collation-key` (2), `fn-root` (2), `fn-transform` (2) sowie 10 Einzel-Edge-Cases. | Durch `expected-pass-qt3.txt` exakt eingegrenzt und gegen Regressionen geschützt; schrittweise Schließung der nicht-XQuery-bezogenen Lücken (v. a. `prod-UnaryLookup` und Format-/Regex-Details) ohne Auswirkung auf XSLT-3.0-Konformität (100,0 %). |
| **JDK-native UCA/Unicode statt ICU4J** | Die 4 QT3-Fälle in `fn-normalize-unicode` und `fn-collation-key` spiegeln Randunterschiede zwischen JDK `Normalizer`/`RuleBasedCollator` und der Referenz-UCA-Datenbank wider. | Bewusster Trade-off aus [ADR-006](09_architecture_decisions.md) zugunsten eines schlanken Dependency-Graphen; punktuelle Nachbesserung in `UcaCollationKeyBuilder` möglich. |
| **Restanteile von AST-Fallback-Evaluation** | Für seltene oder hochdynamische XPath-/Pattern-Teilausdrücke (`xsl:evaluate`, komplexe Achsen/Prädikate) existiert weiterhin der über `CompilerRuntimeBridge` angebundene Interpreter-Fallback (`XPathEvaluator`, `AstAvtEvaluator`, `PatternMatcher`). | Regelmäßige Stylesheet-Hot-Paths laufen vollständig in synthetisiertem Bytecode; langfristig schrittweise Erhöhung der direkten Bytecode-Abdeckung bei minimaler Code-Duplikation. |
| **Fehlende Gradle-Code-Quality-Plugins** | `build-logic` konfiguriert bislang keine statischen Analyzer oder Formatter (kein Checkstyle, SpotBugs, PMD, Spotless oder JaCoCo). | Ausgleich aktuell über harte Konformitäts- und Performance-Gates (`w3cTest`, `qt3Test`, `*BenchmarkTest`); Ergänzung von Spotless/ErrorProne oder Checkstyle als zukünftige Build-Härtung sinnvoll. |
| **XPath-Only-SPI (`XPathFactory`)** | `:compiler` registriert ausschließlich `javax.xml.transform.TransformerFactory`, nicht `javax.xml.xpath.XPathFactory`. | Für reine Java-XPath-3.1-Nutzung ohne XSLT existiert derzeit keine JAXP-`XPathFactory`-Fassade. |

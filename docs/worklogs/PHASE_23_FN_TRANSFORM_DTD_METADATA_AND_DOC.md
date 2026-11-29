# Session Context: Phase 23 – `fn:transform#1`, DTD-Metadaten (`fn:id`, `fn:idref`, `unparsed-entity-uri`) & `fn:doc`/`parse-xml-fragment`

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 23** der Dagny-Architektur-Roadmap: **Vervollständigung von `fn:transform($options as map(*))` (XSLT-in-XPath Execution), Erfassung von DTD-`ID`/`IDREF`/`IDREFS`-Attributtypen sowie DTD-Unparsed-Entities (`<!ENTITY ... NDATA ...>`) im `XmlTreeLoader` & `FlatNodeStore`, und Schließung der verbleibenden `fn:doc`- & `fn:parse-xml-fragment`-Randfälle**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Qualitäts-Gate (Null Regressionen):** Alle Unit-Tests sowie die W3C-XSLT-3.0-Testsuite (`expected-pass.txt`) und die QT3-XPath-3.1-Testsuite (`expected-pass-qt3.txt`) müssen nach jedem Teilschritt grün bleiben.
2. **Test-Ausführung:** Nutze `./gradlew test` für Unit-Tests sowie `./gradlew :test-harness:w3cTest` und `./gradlew :test-harness:qt3Test` (mit `-PtestSet=...` für gezielte Läufe).
3. **Dateigrößen-Disziplin:** Keine neue Klasse darf **500 Zeilen (LOC)** überschreiten; bestehende Klassen dürfen nicht über 850 LOC anwachsen (insbesondere [`DocumentRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/DocumentRuntime.java) mit 1.092 LOC und [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/nodestore/FlatNodeStore.java) mit 919 LOC dürfen nicht weiter wachsen – neue Funktionalität gehört in dedizierte Helferklassen!).
4. **Keine Test-Hacks:** Nur generische, spezifikationskonforme Implementierungen.
5. **Git-Disziplin:** Schließe jeden abgeschlossenen Teilschritt (23.1, 23.2, 23.3, 23.4) sofort mit einem atomaren **Conventional Commit** ab. Committe **niemals** `PHASE_*.md` oder `SESSION_CONTEXT*.md` Dateien!

---

## Ausgangslage & Problemstellung

Diese drei Funktionsbereiche umfassen zusammen **über 100 fehlgeschlagene Tests** über W3C XSLT 3.0 und QT3 XPath 3.1:
1. **`fn:transform#1` (30 Fehler in QT3 + 4 Fehler in W3C XSLT 3.0 = 34 Fehler):**
   - `fn:transform($options as map(*)) as map(*)` erlaubt es XPath-3.1- und XSLT-3.0-Ausdrücken, dynamisch ein XSLT-Stylesheet zu kompilieren und auszuführen.
   - Die Fehlerlogs zeigen konkrete Ursachen:
     - `transform-003`: `[SENR0001] Cannot serialize function or map item` (bei `delivery-format: 'raw'` darf die Ergebnis-Sequenz Maps/Funktionen/Atomics unserialisiert zurückgeben!).
     - `transform-004`: Relative `stylesheet-location`-Auflösung gegen `stylesheet-base-uri` bzw. die statische Base-URI (`FOXT0002`).
     - `transform-008`: `[XTDE1480] Cannot evaluate xsl:result-document in temporary output state` – ein innerhalb von `fn:transform` ausgeführtes `<xsl:result-document>` darf **nicht** in den äußeren Temporary-Output-State vererben, sondern schreibt in die Ergebnis-Map von `fn:transform` (unter dem Schlüssel seiner aufgelösten Output-URI, während das Hauptresultat unter dem Schlüssel `'output'` liegt)!
     - Zudem in QT3 `fn-transform`: Optionen `stylesheet-node`, `stylesheet-text`, `stylesheet-location`, `source-node`, `initial-template`, `initial-mode`, `initial-function`, `function-params`, `stylesheet-params`, `static-params`, `template-params`, `tunnel-params`, `delivery-format` (`'document'`, `'serialized'`, `'raw'`, `'saved'`), `serialization-params`, `base-output-uri`, `xslt-version` und Fehlercodes `FOXT0001`, `FOXT0002`, `FOXT0003`, `FOXT0004`, `FOXT0006`.
2. **DTD-Metadaten: `fn:id` (16 QT3 + 4 W3C), `fn:idref` (15 QT3), `unparsed-entity-uri` / `unparsed-entity-public-id` (6 + 2 W3C) = 43 Fehler:**
   - Viele `fn-id-dtd-*`, `fn-idref-dtd-*` und `unparsed-entity-uri-*` Tests verwenden eine interne oder externe DTD (`<!ATTLIST elem attr ID #IMPLIED>`, `<!ATTLIST elem ref IDREF #IMPLIED>`, `<!ENTITY logo SYSTEM "logo.gif" NDATA gif>`).
   - Aktuell liest `XmlTreeLoader` (StAX / SAX) DTD-Attributtypen (`ID`, `IDREF`, `IDREFS`) und Unparsed-Entity-Deklarationen noch nicht vollständig in `FlatNodeStore` ein!
   - Durch Speichern einer kompakten, optionalen DTD-Metadaten-Struktur (`DtdMetadata`, `null` wenn ein Dokument keine DTD besitzt $\rightarrow$ **0 Byte Overhead** für normale XML-Dokumente!) im `FlatNodeStore` werden `fn:id`, `fn:element-with-id`, `fn:idref`, `unparsed-entity-uri` und `unparsed-entity-public-id` vollständig konform!
3. **`fn:doc` (18 QT3-Fehler) & `fn:parse-xml-fragment` (13 QT3-Fehler) = 31 Fehler:**
   - Prüfe die fehlgeschlagenen Tests in `../../test-harness/build/qt3-test-suite/fn/doc` und `fn/parse-xml-fragment/`:
     - `fn:doc`: Fragment-Identifier-Handling (`FODC0005`), relative URI-Auflösung, `strip-space` vs. preserve-space, ungültige URIs (`FODC0005`) vs. nicht existierende Dokumente (`FODC0002`), Dokument-Identität (`doc($u) is doc($u)`).
     - `fn:parse-xml-fragment`: Korrekte Behandlung von XML-Deklarationen (`<?xml version="1.0" encoding="UTF-8"?>` – in einer External General Parsed Entity ist `<?xml ...?>` als TextDecl **ohne** `standalone` erlaubt, mit `standalone` hingegen ein `FODC0006`-Fehler!), Kommentaren/PIs/Text vor und nach Elementen, und Entity-/Zeichenreferenzen.

---

## Arbeitsauftrag (in 4 atomaren Teilschritten)

### Schritt 23.1: Vervollständigung von `fn:transform#1` (`TransformFunctionRuntime.java`)
1. **Untersuche die 30 Fehler in `qt3Test -PtestSet=fn-transform` und 4 Fehler in `w3cTest -PtestSet=transform`:**
   - Lagere bzw. vervollständige die `fn:transform`-Ausführung in einer fokussierten Helferklasse (< 450 LOC):
     - Isolierter Transformations-Controller pro `fn:transform`-Aufruf (kein geerbter Temporary-Output-State $\rightarrow$ behebt `transform-008`!).
     - Alle `delivery-format`-Modi (`'document'`, `'serialized'`, `'raw'`, `'saved'`) inkl. Rückgabe von Sekundär-Result-Documents in der Ergebnis-Map.
     - Unterstützung aller Standard-Optionen (`stylesheet-node`, `stylesheet-text`, `stylesheet-location`, `stylesheet-base-uri`, `source-node`, `initial-match-selection`, `initial-template`, `initial-mode`, `initial-function`, `function-params`, `stylesheet-params`, `static-params`, `template-params`, `tunnel-params`, `serialization-params`, `base-output-uri`, `xslt-version`, `package-version`) und Fehlercodes (`FOXT0001..0006`).
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=transform` und `./gradlew :test-harness:qt3Test -PtestSet=fn-transform` aus.
   - **Commit:** `fix(runtime): complete fn:transform options, result-document capture, and delivery-format modes`

### Schritt 23.2: DTD-Metadaten (`ID`, `IDREF`/`IDREFS`, Unparsed Entities) im `XmlTreeLoader` & `FlatNodeStore`
1. **Kompaktes `DtdMetadata`-Objekt (< 250 LOC) in `de.lyca.dagny.runtime.nodestore`:**
   - Speichere optional auf `FlatNodeStore` (Standard `null`, 0 Overhead ohne DTD):
     - `Map<String, UnparsedEntity>` (`systemId`, `publicId`, aufgelöst gegen die DTD-Base-URI),
     - `BitSet` oder `IntSet` der Attribut-Node-IDs mit DTD-Typ `ID` sowie `IDREF`/`IDREFS` (plus implizit `xml:id`).
   - Im `XmlTreeLoader`:
     - Erfasse beim Laden über `XMLStreamReader` (`XMLStreamReader.getAttributeType(i)` liefert `"ID"`, `"IDREF"`, `"IDREFS"` wenn DTD-Support aktiv ist!) bzw. über einen leichtgewichtigen DTD-Parser für `<!ENTITY name (SYSTEM|PUBLIC) ... NDATA notation>` die Unparsed Entities und ID/IDREF-Attribute.
     - **Wichtig:** Achte auf Sicherheit (XXE-Schutz: keine externen HTTP-Netzwerkzugriffe; nur lokale Datei-DTDs relativ zur Document-Base-URI auflösen, wenn DTD-Dateien im lokalen Dateisystem existieren).
   - Aktualisiere `fn:id`, `fn:element-with-id`, `fn:idref`, `fn:unparsed-entity-uri` und `fn:unparsed-entity-public-id`, um `DtdMetadata` aus dem `NodeStore` auszulesen.
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:w3cTest -PtestSet=unparsed-entity-uri`, `-PtestSet=sf-unparsed-entity-uri`, `-PtestSet=id` sowie `./gradlew :test-harness:qt3Test -PtestSet=fn-id`, `-PtestSet=fn-idref` aus.
   - **Commit:** `feat(runtime): capture DTD ID/IDREF attribute types and unparsed entities in XmlTreeLoader`

### Schritt 23.3: `fn:doc` & `fn:parse-xml-fragment` Edge-Cases
1. **Untersuche die 18 Fehler in `-PtestSet=fn-doc` und 13 Fehler in `-PtestSet=fn-parse-xml-fragment`:**
   - Prüfe `ParseXmlFragmentFunction.java` (211 LOC):
     - TextDecl (`<?xml version="1.0" encoding="..."?>` am Anfang ist erlaubt, `standalone="..."` in einer TextDecl muss `FODC0006` werfen; führendes Whitespace vor `<?xml` macht es zu einer illegalen PI $\rightarrow$ `FODC0006`).
     - Korrektes Escaping/Parsing von CDATA-Abschnitten, Kommentaren, PIs und Namespace-Deklarationen im Wrapper-Element.
   - Prüfe `fn:doc` / `DocumentRuntime` (inkl. `<source uri="..." file="..."/>`-URI-Mappings aus `catalog.xml` in `W3cEnvironmentResolver`!):
     - Viele `fn-doc`-Tests in QT3 nutzen URI-Mappings aus `catalog.xml` (`<source uri="http://www.w3.org/fots/docs/..." file="docs/..."/>`)! Wenn `W3cEnvironmentResolver` diese URI-zu-Datei-Mappings im `Controller` registriert, funktionieren `fn:doc('http://www.w3.org/fots/docs/...')` sofort lokal ohne Netzwerkzugriff!
2. **Verifikation & Commit:**
   - Führe `./gradlew :test-harness:qt3Test -PtestSet=fn-doc` und `-PtestSet=fn-parse-xml-fragment` aus.
   - **Commit:** `fix(runtime,harness): resolve fn:doc URI mappings and fn:parse-xml-fragment edge cases`

### Schritt 23.4: Baseline-Update für W3C & QT3
1. **Gesamt-Verifikation:**
   - Führe `./gradlew test`, `./gradlew :test-harness:w3cTest -PupdateExpectedPass=true` und `./gradlew :test-harness:qt3Test -PupdateExpectedPass=true` aus.
   - Stelle sicher, dass 0 Regressionen vorliegen.
   - **Commit:** `test(w3c,qt3): update baselines after Phase 23 fn:transform, DTD metadata, and fn:doc fixes`

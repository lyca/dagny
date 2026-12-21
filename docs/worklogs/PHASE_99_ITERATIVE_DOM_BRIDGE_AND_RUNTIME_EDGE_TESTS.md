# Session Context: Phase 99 – Abschluss-Härtung: Iterativer `DagnyDomBridge` (`TD-01`) & verbleibende 0 %-Runtime-Lücken (`DOM-ITER-COV`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 99** der Dagný-Architektur-Roadmap: **Schließung der offenen technischen Schuld `TD-01` (Umstellung der allerletzten rekursiven Baumtraversierung in `DagnyDomBridge` auf einen expliziten iterativen Stack gegen `StackOverflowError` bei tiefen `DOMSource`-Dokumenten) sowie Schließung der letzten 0 %- bis 35 %-Unit-Test-Blindspots im `:runtime`-Modul (`MapHamtNode$CollisionNode`, `PerformSortRuntime`, `DateTime*`, `AdaptiveSerializationSupport`, `DocumentRuntime`, `IterateRuntime`) mit finalem JaCoCo-Coverage-Ratchet auf ≥ 80 % Line / ≥ 60 % Branch**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % iterative Baumtraversierung im gesamten Repository (`TD-01` schließen):**
   - Alle 11 Laufzeit-Traversierungen (`NodeDeepEqual`, `AccumulatorRuntime`, `CopyNodeStoreHelper`, `DocumentKeyIndex`, `JsonParser`, `JsonToXmlConverter`, `XmlToJsonConverter`, `DomResultWriter` u. a.) arbeiten bereits iterativ. Lediglich [`DagnyDomBridge.appendElement`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java#L232-L309) / `appendChildren` traversiert W3C-DOM-Elemente und `EntityReference`-Kinder noch rekursiv.
   - Die iterative Implementierung muss exakt dieselbe Semantik bei `xml:space`, `WhitespaceFilter` (inkl. zusammenhängender Text-/CDATA-Runs), `extraNamespaces`, `parentHasDefaultNs`, `EntityReference`-Expansion sowie `domToId`/`idToDom`-Identity-Mapping bewahren und ≥ 5.000 geschachtelte DOM-Ebenen ohne `StackOverflowError` verarbeiten.
2. **Echte Spezifikations- und Randfall-Tests (kein Schein-Coverage):**
   - Jede neue Testklasse prüft reale Invarianten, Fehlercodes und Randfälle (z. B. deterministische 32-Bit-Hash-Kollisionen im HAMT `CollisionNode`, `xsl:perform-sort` ohne `@select` inkl. synthetischer/atomarer Items und `as`-Typen, F&O-Datumskomponenten & Wort-/Ordinal-Formatierung, Adaptive-Serialisierung von Maps/Arrays/Funktionen/Attributen, `fn:doc`/`document()`-Fehlerpfade).
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification check` (Ziel-Ratchet: **≥ 80 % Line**, **≥ 60 % Branch**).
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, neue Testklassen ≤ 500 LOC, 0 Checkstyle-Warnungen, 0 `ThreadLocal`/0 `synchronized`; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`DOM-ITER-COV`)

1. **Offene Technische Schuld `TD-01` ([`11_risks_and_technical_debt.md`](file:///projects/dagny/docs/architecture_en/11_risks_and_technical_debt.md#L27)):**
   - [`DagnyDomBridge.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java#L232-L309): `appendElement(...)` ruft `appendChildren(...)` rekursiv auf (und `appendChildren` rekursiert für `Node.ELEMENT_NODE` sowie `Node.ENTITY_REFERENCE_NODE`), was bei sehr tief geschachtelten W3C-`DOMSource`-Eingaben (> 5.000 Ebenen) zu `StackOverflowError` führt.
2. **Verbleibende 0 %- und Low-Coverage-Hotspots im aggregierten JaCoCo-Report nach Phase 97 (`78,18 %` Line, `59,12 %` Branch):**
   - [`MapHamtNode.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/MapHamtNode.java#L168-L257) (`MapHamtNode$CollisionNode`): **0,0 % Line (`0/57`)**, **0,0 % Branch (`0/38`)** — der komplette Hash-Kollisionspfad der persistenten 32-Way-HAMT (`get`, `getByString`, `put`, `remove`, `collectEntries`, `forEach`, `entriesMatch`, `entriesHashCode`) wird von keinem einzigen Unit-Test ausgeführt!
   - [`PerformSortRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/PerformSortRuntime.java): **0,0 % Line (`0/49`)**, **0,0 % Branch (`0/50`)** — aktiv von [`PerformSortCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/PerformSortCompiler.java#L215-L242) via `TransformRuntime` emittiert, aber nur indirekt über W3C getestet.
   - [`DateTimeComponentFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeComponentFunctions.java): **6,5 % Line (`5/77`)**, **7,1 % Branch (`6/84`)**.
   - [`DateTimeNumberWords.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeNumberWords.java): **18,3 % Line (`15/82`)**, **9,5 % Branch (`8/84`)**.
   - [`DateTimeFunctions.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/fn/DateTimeFunctions.java): **24,8 % Line (`31/125`)**, **11,0 % Branch (`13/118`)**.
   - [`AdaptiveSerializationSupport.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/AdaptiveSerializationSupport.java): **22,4 % Line (`26/116`)**, **22,5 % Branch (`20/89`)**.
   - [`DocumentRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/DocumentRuntime.java): **35,9 % Line (`60/167`)**, **31,6 % Branch (`60/190`)**.
   - [`IterateRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java): **43,0 % Line (`43/100`)**, **29,4 % Branch (`20/68`)**.
   - [`IntNodeList.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/IntNodeList.java): **40,4 % Line (`21/52`)**, **34,2 % Branch (`13/38`)**.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 99.1: `DagnyDomBridge` vollständig iterativ umbauen (`TD-01` schließen) (`DOM-ITER-COV`)
1. **Refactore [`DagnyDomBridge.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java#L232-L309):**
   - Ersetze die gegenseitige Rekursion zwischen `appendElement(...)` und `appendChildren(...)` durch einen expliziten, leichten Work-Stack (`ArrayDeque<TraversalFrame>`), der pro geöffnetem Element bzw. `EntityReference`-Container folgende Zustände verwaltet:
     - `nextChild` (`Node`), `preserveSpace` (`boolean`), `stripChildren` (`boolean`), `hasDefaultNs` (`boolean`), `closeElementOnExit` (`boolean` — `true` für `ELEMENT_NODE`, `false` für `DOCUMENT_NODE` / `DOCUMENT_FRAGMENT_NODE` / `ENTITY_REFERENCE_NODE`).
   - Beim Verlassen eines Frames mit `closeElementOnExit == true` wird exakt `builder.endElement()` aufgerufen.
   - Bewahre das Zusammenfassen angrenzender Text-/CDATA-Knoten bei aktivem `stripChildren` sowie die vollständige Pflege von `domToId` / `idToDom` und `extraNamespaces` (für das Wurzelelement bei `wrapAsDocument == true`).
2. **Ergänze Deep-Nesting- & Edge-Case-Tests in [`JaxpDomSourceResultTest.java`](file:///projects/dagny/compiler/src/test/java/de/lyca/dagny/jaxp/JaxpDomSourceResultTest.java) (oder neue Testklasse `DagnyDomBridgeIterativeTest.java`, ≤ 250 LOC):**
   - Baue ein programmatisches W3C-`Document` mit **6.000 geschachtelten Elementen** und konvertiere es über `DagnyDomBridge.fromDomDocument(...)` sowie eine echte `DOMSource` → `DOMResult` Identity-Transformation ohne `StackOverflowError`.
   - Teste explizit `xml:space="preserve"` vs. `WhitespaceFilter` über geschachtelte Elemente, gemischte Text-/CDATA-Runs, `EntityReference`-Knoten (soweit via DOM-Mock/Proxy darstellbar), Kommentare, PIs und Attribut-Startknoten.
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :compiler:test check`
   - Commit: `refactor(jaxp): convert DagnyDomBridge traversal to iterative stack to eliminate TD-01`

### Schritt 99.2: Unit-Tests für 0 %- & Low-Coverage-Runtime-Klassen und Coverage-Ratchet auf ≥ 80 % / ≥ 60 % (`DOM-ITER-COV`)
1. **HAMT-Kollisionstests in [`MapItemTest.java`](file:///projects/dagny/runtime/src/test/java/de/lyca/dagny/runtime/xdm/MapItemTest.java) (oder neue Klasse `MapHamtCollisionTest.java`, ≤ 250 LOC):**
   - Nutze bekannte Java-Strings mit identischem 32-Bit-`hashCode()` (z. B. `"Aa"`, `"BB"`, `"AaAa"`, `"AaBB"`, `"BBAa"`, `"BBBB"` — alle haben identischen Hash nach `String.hashCode()` bzw. gezielte kollidierende `ItemKey`-Schlüssel für `MapItem.put`/`get`/`getByString`/`remove`/`equals`/`hashCode`/`forEach`/`collectEntries`).
   - Decke alle Methoden von `MapHamtNode$CollisionNode` inkl. Update eines bestehenden Schlüssels, Einfügen eines 3./4. kollidierenden Schlüssels, Löschen (inkl. Rückfall von 2 auf 1 `LeafNode`), `getByString`-Treffer/Miss und `entriesMatch` (gleich/ungleich) ab.
2. **Unit-Tests für `DateTimeFunctions`, `DateTimeComponentFunctions` & `DateTimeNumberWords` (`runtime/src/test/java/de/lyca/dagny/runtime/fn/DateTimeFunctionsAndWordsTest.java`, ≤ 400 LOC):**
   - Teste alle Komponenten-Extraktoren (`year-from-dateTime`, `month-from-date`, `day-from-date`, `hours-from-time`, `minutes-from-dateTime`, `seconds-from-dateTime`, `timezone-from-dateTime`, `years-from-duration`, `months-from-duration`, `days-from-duration`, `hours-from-duration`, `minutes-from-duration`, `seconds-from-duration` inkl. leerer Sequenz und negativer Durations).
   - Teste `DateTimeFunctions` (`adjust-dateTime-to-timezone`, `adjust-date-to-timezone`, `adjust-time-to-timezone`, `dateTime(date, time)`, Zeitzonen-Fehler `FODT0003`) sowie `DateTimeNumberWords` (englische/deutsche Kardinal- & Ordinalzahlen, große Zahlen, Null, gemischte Groß-/Kleinschreibung `w`/`W`/`Ww`).
3. **Unit-Tests für `AdaptiveSerializationSupport`, `PerformSortRuntime`, `DocumentRuntime`, `IterateRuntime` & `IntNodeList` (`runtime/src/test/java/de/lyca/dagny/runtime/transform/RuntimeEdgeCasesTest.java` & Erweiterung in `runtime/src/test/java/de/lyca/dagny/runtime/serializer/AdaptiveSerializationTest.java`, jeweils ≤ 350 LOC):**
   - `AdaptiveSerializationSupport`: Serialisierung von atomaren Werten (`xs:string` mit Quotes-Escaping, `xs:double` `NaN`/`INF`/`-INF`/wissenschaftlich, `xs:boolean`, `xs:QName`, `xs:untypedAtomic`), Maps, Arrays, Funktionsitems (`fn#arity` / anonym), Attribut-/Namespace-/Dokument-/Element-/Kommentar-/PI-Knoten und benutzerdefinierten `item-separator`n.
   - `PerformSortRuntime` (via kompiliertes XSLT in `:compiler` oder direkter Runtime-Test mit `Controller` + `ScopedValue`): `xsl:perform-sort` ohne `@select` mit Kindknoten, atomaren Werten, leeren Sequenzen, `as`-Typ-Validierung und gemischten Dokument-/Synthetik-Knoten.
   - `DocumentRuntime` & `IterateRuntime` & `IntNodeList`: `document()`/`fn:doc` Fehlerfälle (relative URI-Auflösung, Multi-URI-Sequenz, blockierte externe Ressourcen gemäß `XmlSecurityPolicy`, ungültige URI `FODC0005`), `IterateRuntime` (`IterateScope`-Parameter-Update, `xsl:break`, `on-completion`), `IntNodeList` (Kapazitätswachstum, Iteration, `size()`, leere/einzelne Listen).
4. **Anhebung des aggregierten JaCoCo-Coverage-Gates in [`build.gradle.kts`](file:///projects/dagny/build.gradle.kts#L73-L86):**
   - Prüfe den neuen aggregierten Coverage-Stand via `./scripts/gradle_compact.py jacocoAggregatedReport` und hebe `jacocoAggregatedVerification` auf **≥ 80 % LINE** (`0.80`) und **≥ 60 % BRANCH** (`0.60`) an (falls eines knapp darunter liegt, schließe die fehlenden Prozentpunkte sauber über die oben genannten Runtime-Tests bzw. wähle den erreichten abgerundeten Wert als Ratchet).
5. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py jacocoAggregatedReport jacocoAggregatedVerification check`
   - Commit: `test(runtime): cover HAMT collisions, PerformSortRuntime, DateTime, Adaptive serialization, and ratchet JaCoCo gate`

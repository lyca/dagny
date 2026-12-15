# Session Context: Phase 73 – Zero-Allocation Namespace-Scope-Stack in `XmlNamespaceTracker`, `CaptureSerializer` & `DomResultWriter` (`HIGH-PERF9`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 73** der Dagny-Architektur-Roadmap: **Eliminierung der 3 eager `new HashMap<>()`-Allokationen pro serialisiertem Element in [`XmlNamespaceTracker`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlNamespaceTracker.java#L113-L141), der per-Element `HashMap`-/`Integer`-/`Boolean`-Allokationen in [`CaptureSerializer`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/CaptureSerializer.java#L527-L620) sowie der unnötigen `new HashMap<>(top.nsScope())`-Kopie pro Element in [`DomResultWriter`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java#L87)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero-Allocation-Disziplin pro Element in der Serialisierung:**
   - Ein reguläres XML-Element ohne eigene Namespace-Deklarationen darf in `XmlNamespaceTracker.pushElement(...)` / `popElement(...)` und `CaptureSerializer.startElement(...)` / `endElement(...)` **0 `HashMap`s** und **0 geboxte `Integer`/`Boolean`-Objekte** allokieren!
   - Flache, wachsende parallele Arrays (wie ein klassischer StAX-/Saxon-Namespace-Stack: `String[] nsPrefixes`, `String[] nsUris`, `int[] scopeMarks` + ein einziges `int[] elemStack` bzw. kompakte parallele Element-Arrays) ersetzen die 8 parallelen `ArrayDeque`s und 3 `HashMap`s pro Element!
2. **100 % unveränderte Namespace- & Serialisierungs-Semantik:**
   - `inherit-namespaces="no"`, `undeclare-prefixes="yes"` (XML 1.1), HTML5-Namespace-Suppression (`suppressedHtml5Ns` — nur allokieren, wenn HTML5-Suppression tatsächlich auftritt!), `generateInventedPrefix`, `getInScopeUri`, `hasActiveDefaultNamespace`, `explicitNs` (Konfliktprüfung bei doppelten/widersprüchlichen Deklarationen auf demselben Element) müssen exakt identisch funktionieren.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `namespace`, `copy`, `copy-of`, `element`, `output`, `html-output` und `JaxpDomSourceResultTest`) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF9`)

1. **[`XmlNamespaceTracker.pushElement`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlNamespaceTracker.java#L113-L126) (3 `HashMap`s pro serialisiertem XML-Element):**
   ```java
   nsScopeStack.push(new HashMap<>());
   explicitNsStack.push(new HashMap<>());
   suppressedHtml5NsStack.push(new HashMap<>());
   inheritNamespacesStack.push(Boolean.TRUE);
   ```
   - Jedes einzelne XML-Element (selbst `<item>42</item>` ohne jegliche Namespaces!) allokiert **3 `HashMap`s** + 8 `ArrayDeque.push`/`pop`-Operationen. Bei 100 000 Elementen sind das 300 000 weggeworfene `HashMap`-Instanzen!
   - Zudem ist `suppressedHtml5NsStack` für Nicht-HTML5-Serialisierung (XML/XHTML/Text/JSON) zu 100 % leerer Ballast.
2. **[`CaptureSerializer.startElement`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/CaptureSerializer.java#L554-L586):**
   - Allokiert pro Element `new HashMap<>()` (`currentScope`, `#L557`), boxt `elemId` (`ArrayDeque<Integer>`) und `Boolean` (`inheritNamespacesStack`, `lastWasAtomicStack`) und pusht auf 8 separate `ArrayDeque`s.
3. **[`DomResultWriter.writeDocument`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java#L87):**
   - Kopiert auf **jedem einzelnen Element** `Map<String, String> elemScope = new HashMap<>(top.nsScope())`, selbst wenn das Element weder eigene Namespaces deklariert noch Bindings ändert!

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 73.1: Flacher Zero-Alloc Namespace- & Element-Stack in `XmlNamespaceTracker` (`HIGH-PERF9`)
1. **Refactor [`XmlNamespaceTracker.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlNamespaceTracker.java):**
   - Ersetze die 8 `ArrayDeque`s und 3 per-Element-`HashMap`s durch kompakte, bei Bedarf wachsende parallele Arrays (Startkapazität z. B. 16):
     - **Element-Stack (`depth`):** `String[] elemQNames`, `String[] elemPrefixes`, `String[] elemLocals`, `String[] elemUris`, `boolean[] inheritNamespaces`, `int[] nsMarks`, `int[] explicitMarks`, `int[] suppressedMarks` (letzteres nur mit `suppressedCount > 0` berührt!).
     - **Flacher Namespace-Binding-Stack (`nsCount`):** `String[] nsPrefixes`, `String[] nsUris`. Beim `pushElement`: `nsMarks[depth] = nsCount;` (**0 Allokationen!**). Beim `popElement`: `nsCount = nsMarks[depth];` (Referenzen nullen oder einfach überschreiben; für GC bei großen Bäumen optional nur den verlassenen Bereich `nsCount..oldNsCount` nullen).
     - **Flacher `explicitNs`-Stack (`explicitCount`)** und **lazy `suppressedHtml5Ns`-Stack (`suppressedCount`, Arrays erst bei erstem HTML5-Suppress allokiert)**.
     - Lookups (`getInScopeUri`, `hasActiveDefaultNamespace`, `isExplicitInCurrentScope`, `getSuppressedHtml5Uri`, `generateInventedPrefix`): Rückwärts-Scan `for (int i = nsCount - 1; i >= 0; i--)` — bei typischen 0–8 aktiven Namespaces im Dokument ist ein linearer Scan über ein dichtes `String[]` (L1-Cache!) deutlich schneller als `HashMap`-Iteration über $D$ Maps und verbraucht **0 Byte Heap**!
   - Achte bei `XmlSerializer` auf alle direkten Feldzugriffe (z. B. `nsTracker.elementStack.isEmpty()` / `.size()`) und stelle dafür saubere Getter (`depth()`, `isEmpty()`, `currentQName()`, `currentPrefix()`, `currentLocalName()`, `currentUri()`) auf `XmlNamespaceTracker` bereit.
2. **Tests & Commit:**
   - Unit-Tests in `XmlNamespaceTrackerTest` (und bestehende `XmlSerializerTest`): Tiefe Verschachtelung (Tiefe 5 000), Namespace-Shadowing & Pop-Wiederherstellung, `xmlns=""`-Undeclaration, XML 1.1 `xmlns:p=""`, `inherit-namespaces="no"`, `generateInventedPrefix`, HTML5-Namespace-Suppression & Attribut-Promotion.
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): replace per-element HashMaps with flat zero-alloc namespace stack in XmlNamespaceTracker`

### Schritt 73.2: Flacher/Lazy Scope-Stack in `CaptureSerializer` & Copy-on-Write in `DomResultWriter` (`HIGH-PERF9`)
1. **Refactor [`CaptureSerializer.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/CaptureSerializer.java#L527-L630):**
   - Ersetze `nsScopeStack` (`Deque<Map<String, String>>`), `elemIdStack` (`Deque<Integer>`), `inheritNamespacesStack` (`Deque<Boolean>`) und `lastWasAtomicStack` (`Deque<Boolean>`) durch einen flachen Namespace-Stack (`String[] nsPrefixes`, `String[] nsUris`, `int[] nsMarks`) sowie primitive Arrays (`int[] elemIdStack`, `boolean[] inheritNamespaces`, `boolean[] lastWasAtomic`) — **0 `HashMap`s und 0 Boxing pro Element**!
   - Prüfe, dass `CaptureSerializer.java` dabei deutlich unter dem 850-LOC-Limit bleibt (derzeit 842 LOC — flache Hilfsstrukturen ggf. in eine kleine package-private Klasse `CaptureNamespaceStack` auslagern, um `CaptureSerializer` schlanker zu halten!).
2. **Copy-on-Write-Scope in [`DomResultWriter.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DomResultWriter.java#L85-L160):**
   - Übergib `top.nsScope()` unverändert an `createElement(...)` und kopiere die `Map` erst **on demand** (`elemScope == parentScope ? new HashMap<>(parentScope) : elemScope`), sobald `declareNamespace(...)` tatsächlich eine neue/geänderte Deklaration hinzufügt!
3. **Tests & Verifikation:**
   - Verifiziere alle Capture-, Tree-Construction-, `inherit-namespaces="no"`- und `DOMResult`-Tests (inkl. tiefer Baum mit 5 000 Elementen in `CaptureSerializer` und `DomResultWriter`).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime,jaxp): eliminate per-element HashMap and boxing allocations in CaptureSerializer and DomResultWriter`

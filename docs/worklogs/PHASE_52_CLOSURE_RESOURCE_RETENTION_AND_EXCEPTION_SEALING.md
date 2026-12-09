# Session Context: Phase 52 – Closure-Resource-Retention, Idle-Overlay-Release & vollständige Exception-Versiegelung (`MEDIUM-P6`, `MEDIUM-E2`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 52** der Dagny-Architektur-Roadmap: **Absicherung von Off-Heap-`MemorySegmentNodeStore`s innerhalb zurückgegebener `FunctionItem`-Closures in [`TransformResourceTracker`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java#L79-L119), sofortige Freigabe ungenutzter `NamePool`-Overlays nach Transformationsende in [`DagnyTransformer`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L218-L225) sowie ersatzlose Entfernung von [`XdmException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmException.java#L11), damit alle Subtypen von [`XPathException`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java#L13) `final` sind**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Keine Use-After-Free-Abstürze bei Raw-Delivery + Closures:** Ein über `rawDeliveryFormat = true` zurückgegebenes `FunctionItem`, das ein Off-Heap-`NodeItem` (oder `NodeSequence`/`MapItem`/`ArrayItem` mit Off-Heap-Knoten) im Closure-Scope captured hat, darf nach `transform()` nicht auf eine bereits geschlossene `Arena` stoßen (`IllegalStateException: Already closed`).
2. **Kein unnötiger Heap-Footprint bei gepoolten `DagnyTransformer`n:** Nach regulärem (nicht-retained) `transform()` soll das Per-Transform-`NamePool`-Overlay nicht bis zum nächsten Aufruf am `DagnyTransformer` hängen bleiben.
3. **Strikt versiegelte Exception-Hierarchie:** Keine `non-sealed`-Ausnahme mehr für `DynamicError` — `StaticError`, `DynamicError` und `TypeError` sind sämtlich `final` (und `XPTY0004` wird korrekt als `TypeError` geworfen).
4. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss nach jedem Teilschritt grün bleiben.
5. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`MEDIUM-P6`, `MEDIUM-E2`)

1. **`MEDIUM-P6` (`TransformResourceTracker`-Lücke bei `FunctionItem`-Closures & Idle-Overlay-Retention):**
   - [`TransformResourceTracker.collectFromSequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java#L79-L119) durchsucht `NodeItem`, `NodeSequence`, `ArrayItem` und `MapItem`, ignoriert aber `FunctionItem`-Instanzen (insbesondere `ClosureFunctionItem` in [`HofRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/HofRuntimeHelper.java#L167), Partial-Application-Wrapper in [`HofRuntimeHelper.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/HofRuntimeHelper.java#L129) und `FunctionLookupRuntimeHelper`, sowie `TypeValidator.java#L253`).
   - Gibt eine Transformation im Raw-Delivery-Modus eine Closure zurück, die einen Knoten aus einem Off-Heap-`MemorySegmentNodeStore` im Environment hält, schließt `closeUnretained()` die `Arena` sofort beim Verlassen von `transformInternal()` → `IllegalStateException: Already closed` beim Aufruf der Closure.
   - Zusätzlich wird `this.namePool` in [`DagnyTransformer.transformInternal`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L218-L225) im `finally`-Block nicht freigegeben, sodass ein gepoolter/idle `DagnyTransformer` das letzte Overlay bis zum nächsten `transform()`/`reset()` im Speicher hält.
2. **`MEDIUM-E2` (`XdmException` durchbricht `sealed`-Hierarchie & nutzt falschen Error-Typ für `XPTY0004`):**
   - [`DynamicError.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/DynamicError.java#L11) musste `non-sealed` bleiben, weil [`XdmException.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmException.java#L11) davon erbt.
   - [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L44-L441) wirft 23× `XdmException`, darunter 5× für `XPTY0004` (`#L172,L411,L420,L429,L432`), was semantisch ein `TypeError` statt `DynamicError` ist.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 52.1: Closure-Retention in `TransformResourceTracker` & Idle-Overlay-Release (`MEDIUM-P6`)
1. **Retention-Traversierung für `FunctionItem`-Closures:**
   - Ergänze auf [`FunctionItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/FunctionItem.java) eine Default-Methode `default void collectRetainedNodeStores(Set<NodeStore> out) {}` (bzw. `Consumer<Sequence>`-Visitor für gefangene Werte).
   - Überschreibe diese in:
     - `HofRuntimeHelper.ClosureFunctionItem` (`#L167`) und Partial-Application-`FunctionItem` (`#L129`) für gefangene Closure-Variablen (`Sequence[]` / `Map<String, Sequence>`) und Focus-`Item`/`NodeStore`,
     - `TypeValidator`-Coercion-Wrapper (`#L253`, delegiert an die gewrappte `FunctionItem`),
     - `FunctionLookupRuntimeHelper`-Wrapper (`#L697,L732`, falls Kontext/Argumente gebunden sind),
     - `XPathHofEvaluator`-Closure (`#L56`), sofern noch erreichbar.
   - Rufe `fn.collectRetainedNodeStores(out)` in [`TransformResourceTracker.collectFromSequence`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java#L79-L119) auf (mit Zyklusschutz über `IdentityHashMap<Object, Boolean>` gegen selbstreferenzielle Strukturen).
2. **Sofortige Overlay-Freigabe bei `DagnyTransformer`:**
   - Prüfe in [`DagnyTransformer.transformInternal`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformer.java#L218-L225): Wenn kein Raw-Result (`!currentOptions.rawDeliveryFormat()`) an den Aufrufer zurückgegeben wird, setze im `finally` `this.namePool = null;` und `this.overlayUsedInTransform = false;` (und löse die Referenz am `controller`, sofern nicht mehr benötigt), damit gepoolte `DagnyTransformer` im Ruhezustand kein Overlay pinnen.
3. **Tests & Commit:**
   - Schreibe einen JUnit-Test (`OffHeapTransformTest`): Transformation mit `offHeapThresholdBytes = 0` und `rawDeliveryFormat = true`, die eine XPath-3.1-Closure `function() { $doc//item/string() }` zurückgibt — rufe die Closure **nach** Ende von `transform()` auf und verifiziere, dass der Off-Heap-Store noch offen ist und das korrekte Ergebnis liefert (und dass das `Cleaner`-Sicherheitsnetz greift).
   - Teste zudem, dass ein gepoolter `DagnyTransformer` nach normaler (nicht-raw) Transformation kein altes Overlay mehr referenziert.
   - Commit: `fix(runtime,jaxp): retain off-heap stores captured in FunctionItem closures and release idle NamePool overlays`

### Schritt 52.2: `XdmException` entfernen & `XPathException`-Subtypen als `final` versiegeln (`MEDIUM-E2`)
1. **Migration der 23 Stellen in [`XdmCoercion.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmCoercion.java#L44-L441):**
   - Ersetze alle `new XdmException("XPTY0004", ...)` durch `new TypeError("XPTY0004", ...)`.
   - Ersetze alle `new XdmException("FORG0001" | "FORG0006" | "FOCA0002", ...)` durch `new DynamicError(...)`.
   - Prüfe alle Tests (u. a. `XdmCoercionTest`) auf `XdmException`-Referenzen und stelle sie auf `XPathException` / `DynamicError` / `TypeError` um.
2. **Entfernung von `XdmException` & `final` auf `DynamicError`:**
   - Lösche [`XdmException.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/xdm/XdmException.java).
   - Ändere [`DynamicError.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/DynamicError.java#L11) von `public non-sealed class DynamicError` auf `public final class DynamicError` (prüfe, dass `StaticError` und `TypeError` ebenfalls `final` sind).
3. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py check`
   - Commit: `refactor(runtime): remove XdmException and seal DynamicError as final`

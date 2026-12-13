# Session Context: Phase 63 – Lazy-`Frame`-Allokation, `IterateScope`-Entboxung & QName-Isolation in `Frame` (`HIGH-PERF4`, `MEDIUM-SPEC3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 63** der Dagny-Architektur-Roadmap: **Eliminierung der eager allokierten `HashMap`s und überdimensionierten `Sequence[16]`-Arrays in [`Frame`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L18-L49), Entboxung von `Map<Integer, Sequence>` in [`IterateRuntime.IterateScope`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java#L22-L42) sowie Behebung der Namespace-/Lokalnamen-Kollision in [`Frame.setParam`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L219-L230), [`hasLocalParam`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L202-L214) und [`hasLocalVariable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L185-L197)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Zero-Allocation-Disziplin im Call-Stack:** Ein typischer kompilierter Template-, Funktions- oder Scope-Frame (z. B. in `xsl:for-each`, `xsl:iterate`, rekursiven `xsl:function`/`xsl:call-template`) darf **keine einzige `HashMap`** allokieren, solange keine dynamischen benannten Variablen, Parameter oder Tunnel-Parameter hineingeschrieben werden.
2. **Strikte QName-Isolation (XSLT 3.0 §9.2 / §10.1):** Ein qualifiziertes `<xsl:with-param name="ns1:x"/>` (`Q{urn:1}x`) darf **niemals** ein unqualifiziertes `<xsl:param name="x"/>` oder `<xsl:param name="ns2:x"/>` (`Q{urn:2}x`) matchen. Prüfe sorgfältig alle Aufrufer von `setParam`/`getParam`/`setVariable`/`getVariable`, damit Prefix-vs-EQName-Auflösung im Compiler und in der Runtime sauber zusammenpasst.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` (inkl. W3C `param`, `variable`, `tunnel`, `package`, `iterate`) muss nach jedem Teilschritt grün bleiben.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`HIGH-PERF4`, `MEDIUM-SPEC3`)

1. **`HIGH-PERF4` (Eager-Allokation pro `Frame`-Push & Boxing in `IterateScope`):**
   - [`Frame.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L18-L49):
     - `private final Map<String, Sequence> namedVariables = new HashMap<>();` (sofort allokiert, selbst wenn 100 % der Variablen über `slots[]` laufen!)
     - `private final Map<String, Sequence> parameters = new HashMap<>();` (sofort allokiert, selbst bei 0 Parametern!)
     - `this.slots = new Sequence[Math.max(16, initialSlotCapacity)];` (allokiert mindestens ein 16-Elemente-Array, selbst wenn `initialSlotCapacity == 0` oder `2`!)
     - `this.tunnelParameters = new HashMap<>();` beim Root-Frame, auch ohne Tunnel-Parameter.
   - [`IterateRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java#L22-L42): `IterateScope` speichert Slot-Updates in `Map<Integer, Sequence> slotParams = new HashMap<>()`, boxt also bei jeder `xsl:next-iteration` jeden Slot-Index zu `Integer` und allokiert `HashMap.Node`-Einträge.
2. **`MEDIUM-SPEC3` (Namespace-Kollision in `Frame.setParam` / `hasLocalParam` / `hasLocalVariable`):**
   - [`Frame.setParam`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L219-L230) schreibt bei `name = "Q{urn:a}x"` zusätzlich `parameters.putIfAbsent("x", value)`.
   - Ruft ein Template `<xsl:call-template name="t"><xsl:with-param name="a:x" select="1"/></xsl:call-template>` auf und `t` deklariert `<xsl:param name="x" select="0"/>` (ohne Namespace), liefert `getParam("x")` fälschlich `1` statt `null` (Default `0`)!
   - Ebenso prüfen [`hasLocalVariable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L185-L197) und [`hasLocalParam`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L202-L214) bei `Q{urn:b}x` auf den unqualifizierten Schlüssel `"x"` — obwohl [`getVariable`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L158-L160) explizit kommentiert: `// explicitly qualified EQName: do not fallback to unqualified local name`.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 63.1: Lazy-Allokation in `Frame` & primitive Slot-Arrays in `IterateScope` (`HIGH-PERF4`)
1. **Lazy-Initialisierung in [`Frame.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java):**
   - `private static final Sequence[] EMPTY_SLOTS = new Sequence[0];`
   - `this.slots = initialSlotCapacity > 0 ? new Sequence[initialSlotCapacity] : EMPTY_SLOTS;` (in `setSlot(int slot, Sequence value)`: bei `slots.length == 0` direkt `new Sequence[Math.max(4, slot + 1)]`, sonst Verdopplung).
   - Mache `namedVariables`, `parameters` und `tunnelParameters` (falls `parent == null && tunnelParams == null`) **lazy (`null` bis zur ersten Schreiboperation)**; alle Getter (`getVariable`, `getParam`, `hasLocalVariable`, `hasLocalParam`, `getParameters`, `getNamedVariables`, `getTunnelParam`, `getTunnelParameters`, `clear`, `allVariables`) behandeln `null` effizient mit Zero-Alloc (`null` / `false` / `Map.of()`).
   - Prüfe `FrameManager.pushScopeFrame()` und `Controller.pushFrame()` sowie Bytecode-Aufrufer (`pushScopeFrame(0)` bzw. exakte Slot-Anzahl, wenn bekannt), sodass Scope-Frames ohne lokale Variablen `EMPTY_SLOTS` und 0 Maps allokieren.
2. **Entboxung von [`IterateRuntime.IterateScope`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/IterateRuntime.java#L22-L42):**
   - Ersetze `Map<Integer, Sequence> slotParams` durch zwei kleine, bei Bedarf wachsende parallele Arrays `int[] slotIndices` + `Sequence[] slotValues` + `int slotCount` (und `namedParams` lazy `null`).
   - Falls `xsl:next-iteration` mehrfach denselben Scope wiederverwendet, biete ein `reset()` oder kompakte Zuweisung ohne `Integer`-Boxing.
3. **Tests & Commit:**
   - Unit-Tests in `FrameTest` (und bestehende `IterateTest`): Verifiziere Lazy-Verhalten (leerer Frame mit `0` Slots, dynamisches Wachstum bei `setSlot`, `scopeFrame`-Delegation, `slotsSnapshot`, `clear`, `allVariables`, Tunnel-Vererbung).
   - `./scripts/gradle_compact.py check`
   - Commit: `perf(runtime): lazily allocate Frame maps/slots and unbox IterateScope slot parameters`

### Schritt 63.2: QName-Isolation in `Frame.setParam`, `hasLocalParam` & `hasLocalVariable` (`MEDIUM-SPEC3`)
1. **Analyse & Fix in [`Frame.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/Frame.java#L185-L237):**
   - Audit aller Aufrufer von `setParam`, `getParam`, `hasLocalParam`, `hasLocalVariable` und `setTunnelParam`:
     - Prüfe, welche Schlüsselform der Compiler (`InstructionBytecodeCompiler`, `TemplateDispatchCompiler`, `FunctionDefinition`, `ParamAndVariableHelper`) übergibt (`Q{uri}local`, `prefix:local` oder unqualifiziertes `local`).
     - Stelle sicher, dass `setParam("Q{urn:a}x", val)` **niemals** unter dem nackten unqualifizierten Namen `"x"` speichert (höchstens unter `"Q{urn:a}x"`, und falls legacy `prefix:local`-Lookup überhaupt noch irgendwo existiert, nur über `"*:local"` wie bei `setVariable` — idealerweise kläre, ob `*:local` noch benötigt wird oder alle Parameter bereits kanonisch als EQName `Q{uri}local` / unqualifiziert `local` ankommen!).
     - Gleiche `hasLocalVariable` und `hasLocalParam` an `getVariable` an: Ein explizites EQName `Q{uri}local` darf niemals auf unqualifiziertes `local` oder einen anderen Namespace zurückfallen.
2. **Konformitätstests & Commit:**
   - Ergänze XSLT-Tests (z. B. in `TemplateParamTest` / `FrameTest`):
     - `<xsl:with-param name="a:x" select="'from-a'"/>` darf `<xsl:param name="x" select="'default'"/>` **nicht** überschreiben (Ergebnis muss `'default'` sein).
     - `<xsl:with-param name="a:x" select="'from-a'"/>` darf `<xsl:param name="b:x" select="'default-b'"/>` (anderer Namespace `urn:b`) **nicht** überschreiben.
     - `<xsl:with-param name="a:x" select="'from-a'"/>` mit anderem Präfix für denselben Namespace (`xmlns:p="urn:a"`, `<xsl:param name="p:x"/>`) **muss** weiterhin `'from-a'` erhalten!
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(runtime): enforce strict QName isolation for Frame parameters and local variables`

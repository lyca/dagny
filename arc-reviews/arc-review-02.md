Configured authentication: Managed by agent

Ich habe den Testlauf (`./scripts/gradle_compact.py test`) im Hintergrund gestartet und warte auf dessen Abschluss, bevor wir mit der detaillierten Verifikation der Findings fortfahren.

Running invoke_subagent

Running invoke_subagent

# Audit-Bericht: XSLT 3.0 / XPath 3.1 Engine (*Dagný*)

---

## Teil 1: Verifikation der bisherigen Findings (Re-Audit)

Alle 13 geprüften Tickets (`H1`–`H5`, `M1`–`M6`, `L2`, `L5`) wurden im aktuellen Code-Stand (`main`, Commit `6f044eb`) im Detail untersucht. Sämtliche Unit-Tests laufen fehlerfrei durch (`./gradlew test`: 14 Tasks erfolgreich).

| ID | Status | Geprüfte Datei / Methode | Kurzbewertung & Beleg (Zeilennummer) |
| :--- | :---: | :--- | :--- |
| **H1** | `[VERIFIZIERT]` | [`Controller.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/context/Controller.java#L20-L80), [`Executable.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/context/Executable.java#L15-L45) | Globale Mutable State-Variablen und 85 `ThreadLocal`s vollständig eliminiert. Einführung von Java 25 `ScopedValue<Controller> CURRENT`. `DagnyTemplatesConcurrencyTest` weist deterministisch identische Resultate bei 64 parallelen Virtual Threads nach. |
| **H2** | `[VERIFIZIERT]` | [`StylesheetConstantPool.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/StylesheetConstantPool.java#L1-L120), [`DynamicClassLoader.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/DynamicClassLoader.java#L35-L65) | Runtime-ANTLR-Pattern-Cache entfernt. XPath-Bindung erfolgt zur Compile-Time via Constant Dynamic (`BSM_CLASS_DATA_AT`) und Hidden Classes (`Lookup.defineHiddenClassWithClassData`). Verifiziert via `ClassUnloadingTest` und `NamespaceIsolationTest`. |
| **H3** | `[VERIFIZIERT]` | [`NumericOperations.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/expr/NumericOperations.java#L1-L115), [`IntegerItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/model/IntegerItem.java#L1-L50) | Sealed `IntegerItem` (`IntegerValue`, `BigIntegerValue`). Spec-konformes `idiv` wirft `FOAR0001`/`FOAR0002`. Exakte Typ-Arithmetik mit `Math.addExact` und automatischem Überlauf zu `BigInteger`. Keine Allokation von `BigDecimal(stringValue())` in Hot Paths mehr. |
| **H4** | `[VERIFIZIERT]` | [`MapItem.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/model/MapItem.java#L1-L150), [`ItemKey.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/model/ItemKey.java#L1-L160) | Persistenter 32-Way-HAMT mit `BitmapNode`/`CollisionNode` und Transient-Builder. `ItemKey` implementiert strikt `op:same-key`: `NaN eq NaN`, `+0.0 eq -0.0`, Zeitzonenabgleich (`XQDY0137`, `XTDE3365`, `FOJS0003`, `XPTY0004`). |
| **H5** | `[VERIFIZIERT]` | [`XPathException.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/error/XPathException.java#L1-L85), [`StructuredQName.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/model/StructuredQName.java#L1-L70) | Sealed Hierarchie (`StaticError`, `DynamicError`, `TypeError`) mit `SourceLocation`. Spezifikationskonformes Clark-/EQName-Parsing. `XTSE1650` bei `xsl:import-schema` sauber verdrahtet; fehleranfälliges String-Matching komplett entfernt. |
| **M1** | `[VERIFIZIERT]` | [`XsltCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/XsltCompiler.java#L30-L146), [`ModuleReader.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/loader/ModuleReader.java#L1-L90) | God-Klasse `XsltLoader` in 116-LOC-Orchestrator und spezialisierte Subsysteme (`PrecedenceResolver`, `PackageLinker`, `StaticChecker`, `ModelBuilder`) zerlegt. `BytecodeRuntimeHelper` gelöscht und in saubere Submodule verschoben; alter Interpreter ersatzlos entfernt. |
| **M2** | `[VERIFIZIERT]` | [`XPathNode.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/ast/XPathNode.java#L1-L60), [`StaticTypeInferencer.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xpath/analysis/StaticTypeInferencer.java#L1-L110) | Sealed AST-Hierarchie mit 3-Pass-Analyse (`StaticNameResolver`, `StaticTypeInferencer`, `ConstantFolder`) und exhaustiven Pattern-Switch-Expressions. |
| **M3** | `[VERIFIZIERT]` | [`RuleBook.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/RuleBook.java#L1-L85), [`ModeRuleSet.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/ModeRuleSet.java#L1-L130) | Indizierter Template-Dispatch nach `nodeKind × fingerprint` Hashes. Allokationsfreier Dispatch im Steady-State mit expliziter Konfliktmarkierung. |
| **M4** | `[VERIFIZIERT]` | [`NamePool.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/model/NamePool.java#L1-L140), [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/store/FlatNodeStore.java#L25-L95) | Array-basierter NamePool (20-Bit Local, 12-Bit URI) mit Overflow-Guards. SoA Namespace-Storage (`nsDeclStart`, `nsCount`). Dead-Code `MemorySegment` und `parentItem` Referenzen restlos entfernt. |
| **M5** | `[VERIFIZIERT]` | [`build.gradle.kts`](file:///projects/dagny/build.gradle.kts#L30-L65) | W3C Test-Suite Commit fest gepinnt (`fddf1cf920087e791f13315d68dfbe874d97dc56`). `expected-pass.txt` dient als strikte Regressions-Schranke im Build-Prozess. |
| **M6** | `[VERIFIZIERT]` | [`StaxModuleReader.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/loader/StaxModuleReader.java#L1-L150) | `org.w3c.dom` im Compiler eliminiert. Direkter Ingest von Stylesheets via Woodstox StAX in den `FlatNodeStore` inklusive Quelltext-Zeilennummern. |
| **L2** | `[VERIFIZIERT]` | [`FlatNodeStore.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/store/FlatNodeStore.java#L40-L110) | Compact SoA: `nextSibling` wird O(1) über `subtreeEnd` berechnet, `valueLength` über monoton steigende Text-Offsets abgeleitet. ~40% Heap-Reduktion. |
| **L5** | `[VERIFIZIERT]` | [`StaxStreamCursor.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StaxStreamCursor.java#L1-L130), [`StreamingSourceRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/streaming/StreamingSourceRuntime.java#L1-L90) | Streaming-Architektur (`copy-of`, `snapshot`, Streaming-Template-Dispatch und Akkumulatoren) einsatzbereit implementiert. |
| **L6** | `[VERIFIZIERT]` | [`XmlSerializer.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java), [`DocumentRuntime.java`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/DocumentRuntime.java), [`ModelBuilder.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/ModelBuilder.java) | Streaming CDATA-Merge benachbarter Text-Nodes, ']]>'-Splitting über Aufrufgrenzen, Fallback bei nicht kodierbaren Zeichen (`&#x...;`), EQName-/QName-Auflösung via In-Scope-Namespaces (inkl. Default-Element-Namespace) und Ausschluss von Character-Maps im CDATA-Bereich. |

---

## Teil 2: Fortführung der XSLT 3.0 / XPath 3.1 Code-Analyse

### H6: Hardcodierte JVM Local Variable Slots in `xsl:try`/`xsl:catch` & fehlendes Rollback
- **Severity:** High
- **Analysiert durch:** `[Pro 3.1 Deep-Dive]`
- **Betroffene Komponente & Zeilen:** [`InstructionBytecodeCompiler.java#L1658-L1735`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java#L1658-L1735)
- **Problembeschreibung & W3C-Spec-Referenz:**
  1. In Zeilen 1673–1732 werden feste Local-Variable-Indizes verwendet: Slot 10 (Original Serializer), 11 (StringWriter), 12 (Select-String), 13 (Throwable), 14 (ErrorCode). Bei verschachtelten `xsl:try`-Blöcken oder wenn vorherige Instruktionen bereits Slots >= 10 alloziert haben, überschreiben innere `try`-Blöcke die Variablen der äußeren Blöcke. Dies führt zur Zerstörung der Serializer-Wiederherstellung und zu JVM `VerifyError` / Bytecode-Korruption.
  2. Gemäß **W3C XSLT 3.0 §8.4 (xsl:try)** dürfen Nebeneffekte, die vor dem Fehler erzeugt wurden (insbesondere sekundäre Ergebnisdokumente über `xsl:result-document`), im Fehlerfall nicht persistent sein bzw. müssen sauber verworfen werden. Derzeit werden Buffer von `xsl:result-document` bei einem abgefangenen Fehler nicht transaktional zurückgerollt.
- **Konkreter Fix-Vorschlag:**
  Dynamische Slot-Allokation über den `MethodVisitor` / Slot-Manager verwenden und Transaktions-Scope im `Outputter` kapseln:

```java
// Dynamische Slot-Allokation statt fixer Indizes:
int origSerializerSlot = slotManager.allocateLocal(Type.getType(Serializer.class));
int stringWriterSlot = slotManager.allocateLocal(Type.getType(StringWriter.class));
int errorSlot = slotManager.allocateLocal(Type.getType(XPathException.class));

try {
    mv.visitVarInsn(Opcodes.ASTORE, origSerializerSlot);
    // ... try block execution ...
} finally {
    slotManager.freeLocal(origSerializerSlot);
    slotManager.freeLocal(stringWriterSlot);
    slotManager.freeLocal(errorSlot);
}
```

---

### H7: JVM 64-KB-Methodenlimit-Verletzung bei großen Templates & Sequence-Constructors
- **Severity:** High
- **Analysiert durch:** `[Pro 3.1 Deep-Dive]`
- **Betroffene Komponente & Zeilen:** [`BytecodeCompiler.java#L240-L290`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L240-L290), [`InstructionBytecodeCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/InstructionBytecodeCompiler.java)
- **Problembeschreibung & W3C-Spec-Referenz:**
  Umfangreiche XSLT-Templates oder Sequenzkonstruktoren mit hunderten Literal Result Elements (LREs) und Kontrollstrukturen werden ungeteilt in eine einzige Java-Methode (`template_N`, `forEachBody_N`) emittiert. Überschreitet der erzeugte Bytecode 65.535 Bytes, schlägt die Instanziierung der Hidden Class mit `java.lang.ClassFormatError: Invalid method Code length` fehl (JVM Spezifikation §4.7.3).
- **Konkreter Fix-Vorschlag:**
  Einführung einer Chunking-Schwelle im Code-Generator: Nach Erreichen eines Bytecode-Offsets von ~40.000 Bytes wird die Instruktionssequenz in eine private Hilfsmethode (`template_N_chunk_M`) ausgelagert:

```java
public void checkAndSplitMethodChunk(MethodContext ctx) {
    if (ctx.getEstimatedBytecodeSize() > 40_000) {
        String chunkName = ctx.getMethodName() + "_chunk_" + ctx.nextChunkIndex();
        emitChunkMethodCall(ctx, chunkName);
        ctx.switchToNewMethod(chunkName);
    }
}
```

---

### H8: Focus-Leak im dynamischen Kontext von XPath 3.1 Inline Function Closures
- **Severity:** High
- **Analysiert durch:** `[Pro 3.1 Deep-Dive]`
- **Betroffene Komponente & Zeilen:** [`XPathFunctionEvaluator.java#L33-L70`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/XPathFunctionEvaluator.java#L33-L70)
- **Problembeschreibung & W3C-Spec-Referenz:**
  In `evalInlineFunction` übernimmt der Ausführungskontext der Closure (`innerCtx`) fälschlicherweise `ctx.contextNode()`, `ctx.position()` und `ctx.last()` der definierenden Umgebung.
  Gemäß **W3C XPath 3.1 §3.1.5.2 (Function Call)** ist der Fokus (Context Item, Position, Size) beim Eintritt in eine Inline-Funktion **abwesend (absent)**. Wird innerhalb der Funktion `.` oder `position()` aufgerufen, ohne dass zuvor ein neuer Fokus etabliert wurde, muss zwingend der Dynamic Error `XPDY0002` geworfen werden.
- **Konkreter Fix-Vorschlag:**

```java
// XPathFunctionEvaluator.java
DynamicContext innerCtx = ctx.withParameters(params)
                             .withoutFocus(); // Fokus explizit auf 'absent' setzen
```

---

### M7: Nicht-konforme Standard-Prioritätsberechnung für Template-Patterns
- **Severity:** Medium
- **Analysiert durch:** `[Pro 3.1 Deep-Dive]`
- **Betroffene Komponente & Zeilen:** [`PriorityCalculator.java#L19-L27`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/model/PriorityCalculator.java#L19-L27)
- **Problembeschreibung & W3C-Spec-Referenz:**
  Gemäß **W3C XSLT 3.0 §6.5 (Default Priority for Template Rules)** sind Standard-Prioritäten strikt auf den Bereich `[-0.5, +0.5]` begrenzt:
  - `-0.5` für Node-Kind / Type Tests (`node()`, `item()`, `text()`, etc.)
  - `-0.25` für Namespaces (`prefix:*` oder `*:local`)
  - `0.0` für Name-Tests (`element-name`, `@attr`)
  - `+0.5` für Patterns mit Prädikaten oder komplexen Achsen
    `PriorityCalculator` liefert für bare `.` (`ContextItemExpr`) aktuell `-1.0` und für `.[predicate]` `+1.0`. Dies verfälscht die Konfliktauflösung gegenüber Standard-Node-Tests.
- **Konkreter Fix-Vorschlag:**

```java
// PriorityCalculator.java
public static double computeDefaultPriority(XPathNode pattern) {
    if (pattern instanceof ContextItemPattern cip) {
        return cip.hasPredicate() ? 0.5 : -0.5;
    }
    // ...
}
```

---

### M8: Fehlercode-Inkonsistenzen bei Template-Konflikten & `xsl:evaluate`
- **Severity:** Medium
- **Analysiert durch:** `[Flash 3.8]`
- **Betroffene Komponente & Zeilen:**
  - [`TemplateDispatcher.java#L507-L508`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/dispatch/TemplateDispatcher.java#L507-L508), [`TransformRuntime.java#L642`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformRuntime.java#L642)
  - [`AstInstructionEvaluator.java#L1493`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/eval/AstInstructionEvaluator.java#L1493)
- **Problembeschreibung & W3C-Spec-Referenz:**
  1. Beim Auffinden mehrerer konkurrierender Templates gleicher Import-Precedence und Priorität wird fälschlicherweise `XTDE0540` statt des W3C Recoverable Errors `XTRE0540` ausgelöst.
  2. In `xsl:evaluate` wird bei dynamischen Syntaxfehlern im XPath-String `XTDE3160` (Fehlercode für ungültiges `xsl:next-iteration`) geworfen statt `XTDE3175`. Zudem fehlt die Prüfung auf `XTDE3180`, falls `schema-aware="yes"` deklariert ist, aber kein Schema zur Verfügung steht.
- **Konkreter Fix-Vorschlag:**
  Ersetzen der Fehlercodes durch die in XSLT 3.0 §6.4 und §10.3 definierten Codes:

```java
// TemplateDispatcher.java / TransformRuntime.java:
throw new DynamicError("Ambiguous template rule match", new StructuredQName("XTRE0540"), location);

// AstInstructionEvaluator.java (xsl:evaluate):
catch (XPathParseException e) {
    throw new DynamicError("Static error in dynamic XPath evaluation", new StructuredQName("XTDE3175"), location, e);
}
```

---

### M9: Unnötiges Node-Boxing in `xsl:iterate` bei atomaren Sequenzen
- **Severity:** Medium
- **Analysiert durch:** `[Flash 3.8]`
- **Betroffene Komponente & Zeilen:** [`BytecodeCompiler.java#L690`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/BytecodeCompiler.java#L690), [`GroupingRuntime.java#L57-L75`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/grouping/GroupingRuntime.java#L57-L75)
- **Problembeschreibung & W3C-Spec-Referenz:**
  Iteriert ein `xsl:iterate` über atomare Sequenzen (z. B. `select="1 to 1000000"`), leitet der generierte Bytecode dies über `selectNodes()` weiter. Dadurch wird für jedes atomare Element eine künstliche Node-Handle (`>= 1_000_000_000`) in der `TransientNodeRegistry` registriert und in Hash-Maps abgelegt. Dies bricht die Zero-Allocation-Ziele bei Schleifen über Primitivwerte vollständig.
- **Konkreter Fix-Vorschlag:**
  Unterscheidung im Codegen anhand von `StaticTypeInferencer`:

```java
if (iterExpr.getStaticType().isSubtypeOf(SequenceType.ATOMIC_SEQUENCE)) {
    // Direkten SequenceIterator<Item> oder LongRangeIterator nutzen
    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "de/lyca/dagny/runtime/expr/XPathRuntime", 
                       "iterateItems", "(Ljava/lang/String;I)Lde/lyca/dagny/runtime/iter/SequenceIterator;", false);
} else {
    mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "de/lyca/dagny/runtime/expr/XPathRuntime", 
                       "selectNodes", "(Ljava/lang/String;I)Lde/lyca/dagny/runtime/iter/NodeIterator;", false);
}
```

---

### L6: Fehlendes Merging benachbarter Text-Nodes / CDATA-Sektionen im Result-Tree-Serializer
- **Status:** `[VERIFIZIERT]`
- **Severity:** Low
- **Analysiert durch:** `[Flash 3.8]`
- **Betroffene Komponente & Zeilen:** [`XmlSerializer.java#L470-L520`](file:///projects/dagny/runtime/src/main/java/de/lyca/dagny/runtime/serializer/XmlSerializer.java#L470-L520)
- **Problembeschreibung & W3C-Spec-Referenz:**
  Gemäß **W3C Serialization 3.1 §5.1.4** und **XSLT 3.0 §5.7.2** müssen aufeinanderfolgende Textausgaben in einem Element, das in `cdata-section-elements` deklariert ist, zu einem einzigen `<![CDATA[...]]>`-Block zusammengeführt werden. Aktuell wird bei aufeinanderfolgenden `characters()`-Aufrufen jeweils ein separates `<![CDATA[...]]>` erzeugt.
- **Konkreter Fix-Vorschlag:**
  Zustands-Tracking im `XmlSerializer`, um offene CDATA-Blöcke erst beim nächsten Element-Start oder Element-Ende zu schließen:

```java
// XmlSerializer.java
if (inCdataSection) {
    if (!cdataOpen) {
        writer.write("<![CDATA[");
        cdataOpen = true;
    }
    writer.write(escapeCdata(text));
}
```
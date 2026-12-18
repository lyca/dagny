# Session Context: Phase 92 – `BytecodeCompiler`-ConstantPool-Caching & `jmhQuickCompare`-/`jmh_summary.py`-Feinschliff (`PERF-COMPILE3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 92** der Dagný-Architektur-Roadmap: **Reduzierung des JEP-484-`BytecodeCompiler`-Overheads (verbleibende Lücke in `CompilerLoadingBenchmark` bei `20`/`100` Templates, nachdem `modernXsltLoader` durch Phase 87 bereits um 80 % / −90 % Allokation geschrumpft ist) durch `ConstantPoolBuilder`-Entry-Caching, Ersatz der `TreeMap` in [`SourceLocationTableCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/SourceLocationTableCompiler.java#L40) sowie letzte kleine Verbesserungen an `jmhQuickCompare` ([`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L119-L130)) und [`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py)**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **100 % unveränderter generierter JVM-Bytecode & exakte `SourceLocation`-Tabellen:**
   - Gecachte `ConstantPoolBuilder`-Einträge (`MethodRefEntry`, `ClassEntry`, `Utf8Entry`) sind streng auf eine einzelne `ClassBuilder`-/`ConstantPoolBuilder`-Instanz begrenzt (niemals über Klassen hinweg geteilt!).
   - `SourceLocationTableCompiler` muss exakt dieselbe JVM-Zeilennummer→`SourceLocation`-Zuordnung erzeugen (inkl. Duplikat-Deduplizierung und monoton sortierter Lookup-Tabellen).
2. **Realistische Einordnung gegenüber Saxon-HE:**
   - Saxon-HE 12.5 generiert keinen JVM-Bytecode (interpretiert Expression-Trees), während Dagný vollständigen Java-25-Bytecode über JEP 484 synthetisiert und per `defineHiddenClassWithClassData` lädt. Bei `300` Templates schlägt Dagný Saxon-HE bereits (`152,2 ms` vs. `154,4 ms`); Ziel dieser Phase ist es, auch bei `20` und `100` Templates möglichst nah an oder vor Saxon-HE zu kommen und die Allokation von `7,4 MiB` Richtung `≤ 5,5 MiB` (bei 100 Templates) zu drücken.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check`, `ArchitectureMetricsTest`, Checkstyle (`maxWarnings = 0`) sowie JMH-Verifikation mit `CompilerLoadingBenchmark` und `jmhQuickCompare`.
4. **Dateigrößen-Disziplin & Git-Disziplin:** Keine Datei > 850 LOC, keine neue Klasse > 500 LOC; atomare **Conventional Commits** mit `Generated-by: Antigravity` Footer.

---

## Ausgangslage & Audit-Befunde (`PERF-COMPILE3`)

1. **Messbefunde nach Phase 87 (`CompilerLoadingBenchmark`, `-prof gc`):**
   - `modernXsltLoader` (`100` / `300` Templates): nur noch **`20,3 ms / 2,43 MiB`** bzw. **`43,8 ms / 6,55 MiB`** (−78 % / −81 % Zeit, **−90 % Allokation!**).
   - `dagnyFullCompileSharedBasePool`:
     - `20` Templates: `24,8 ms` / `1,78 MiB` vs. Saxon `20,3 ms` / `1,45 MiB` (`0,82×`).
     - `100` Templates: `54,9–91,4 ms` / `7,43 MiB` vs. Saxon `33,7–47,8 ms` / `5,54 MiB` (`0,52×–0,61×`).
     - `300` Templates: **`152,2 ms`** / `21,4 MiB` vs. Saxon **`154,4 ms`** / `16,6 MiB` (`1,01×` — bereits Parität!).
   - Rund **70 % der verbliebenen Compile-Allokation** (`~5,0 MiB` bei 100 Templates, `~14,8 MiB` bei 300 Templates) liegen jetzt im `BytecodeCompiler` (nicht mehr im `XsltLoader`!).
2. **Mit JMH `-prof stack:lines=6` nachgewiesene Hotspots in `BytecodeCompiler`:**
   ```text
   1.3%  1.9% SplitConstantPool.utf8Entry <- ConstantPoolBuilder.stringEntry <- CodeBuilder.loadConstant
   1.3%  1.9% ClassLoader.defineClass0 <- MethodHandles.Lookup.defineHiddenClassWithClassData
   0.5%  0.8% MethodTypeDescImpl.descriptorString <- ConstantPoolBuilder.methodRefEntry <- CodeBuilder.invokestatic
   0.5%  0.8% TreeMap.fixAfterInsertion <- SourceLocationTableCompiler.emitLocation
   0.5%  0.8% DynamicContextRegistrar.collectDynamicContextsInInstructions / AstConstantBytecodeHelper.collectFromList
   ```
   - **[`SourceLocationTableCompiler.java#L40`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/SourceLocationTableCompiler.java#L40):** Nutzt eine `TreeMap<Integer, LocationKey>` (allokiert `TreeMap.Entry` + `Integer`-Boxing + Red-Black-Tree-Rebalancing pro Instruktion), obwohl `nextJvmLine` streng monoton wächst (`int[]` + `LocationKey[]` wäre $O(1)$ ohne Boxing!).
   - **`CodeBuilder.invokestatic` / `invokevirtual` / `loadConstant`:** Jeder Aufruf löst `ClassDesc` + `MethodTypeDesc` erneut über `MethodTypeDescImpl.descriptorString()` und `SplitConstantPool.utf8Entry` auf; häufige Runtime-Methoden (`XmlSerializer.startElement`/`endElement`/`attribute`/`text`, `TransformFastPathHelper.*`, `Controller.*`) können pro `ConstantPoolBuilder` einmalig als `MethodRefEntry` gecacht werden!
   - **`DynamicContextRegistrar` & `AstConstantBytecodeHelper`:** Führen mehrfache getrennte Traversals über alle Instruktionslisten durch, obwohl sich Registrierungen bündeln bzw. für instruktionsfreie / statische Knoten abkürzen lassen.
3. **Kleine Benchmark-/Tooling-Lücken nach Phase 90:**
   - [`test-harness/build.gradle.kts#L128`](file:///projects/dagny/test-harness/build.gradle.kts#L128): `quickCompareJmhRunArgs` schließt derzeit **alle** `dagnyJaxp*`-Methoden aus (`dagnyJaxpEndToEndTransform`, `dagnyJaxpVirtualThreads`, `dagnyJaxpNewTemplates`, `dagnySharedTemplatesConcurrent`), sodass der Standard-JAXP-Drop-in-Pfad in `jmhQuickCompare` gar nicht regressionsüberwacht wird.
   - [`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py): Bei `--show-median` wird zwar `Dagný Median` angezeigt, aber `Saxon-HE` und `vs Saxon` zeigen nur den Mittelwert — eine symmetrische `Saxon Median`-Spalte bzw. `--use-median-ratios`-Option macht Vergleiche auf Boost-Clock-Hosts noch aussagekräftiger.

---

## Arbeitsauftrag (in 2 atomaren Teilschritten)

### Schritt 92.1: `SourceLocationTableCompiler`-Arrays & `ConstantPoolBuilder`-MethodRef-Caching (`PERF-COMPILE3`)
1. **[`SourceLocationTableCompiler.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/SourceLocationTableCompiler.java#L35-L120):**
   - Ersetze `TreeMap<Integer, LocationKey> jvmLineToEntry` durch parallele wachsende Arrays (`int[] jvmLines`, `LocationKey[] entries`, `int count`) — da `nextJvmLine` streng aufsteigend vergeben wird, entfällt sowohl `Integer`-Boxing als auch jegliches `TreeMap`-Rebalancing (`fixAfterInsertion`).
2. **Per-Class `ConstantPoolBuilder`-Cache in `BytecodeCompiler` / `BytecodeDescriptors`:**
   - Ergänze einen kleinen per-Compilation-Helfer (z. B. `CodegenPoolCache`, gebunden an den jeweiligen `ConstantPoolBuilder`), der die meistgenutzten `MethodRefEntry`s (`XmlSerializer`, `TransformFastPathHelper`, `TransformRuntime`, `PathRuntimeHelper`, `Controller`) und `ClassEntry`s einmalig pro generierter Klasse materialisiert und über `cb.invokestatic(MethodRefEntry)` / `cb.invokevirtual(MethodRefEntry)` emittiert, sodass `MethodTypeDescImpl.descriptorString()` und `SplitConstantPool.utf8Entry` nicht hunderte Male pro Template wiederholt werden.
   - Prüfe `DynamicContextRegistrar.collectDynamicContextsInInstructions` auf vermeidbare Allokationen (z. B. leere Listen/Collections, unnötige `MethodHandle`/Lambda-Capsules) bei einfachen Templates ohne `xsl:evaluate`/dynamische Kontexte.
3. **Tests & JMH-Verifikation:**
   - `./scripts/gradle_compact.py check`
   - JMH-Verifikation: `./gradlew --no-daemon :test-harness:jmhCompare -PjmhArgs="-f 1 -wi 4 -w 500ms -i 5 -r 500ms -e .*\.legacy.* .*CompilerLoadingBenchmark\..*"`
   - Commit: `perf(compiler): cache ConstantPoolBuilder MethodRefEntries and replace TreeMap in SourceLocationTableCompiler`

### Schritt 92.2: JAXP-Abdeckung in `jmhQuickCompare` & Symmetrischer Median in `scripts/jmh_summary.py` (`PERF-COMPILE3`)
1. **[`test-harness/build.gradle.kts`](file:///projects/dagny/test-harness/build.gradle.kts#L119-L130):**
   - Belasse die beiden wichtigsten JAXP-Drop-in-Pfade (`dagnyJaxpEndToEndTransform` und `dagnyJaxpVirtualThreads`) in `quickCompareJmhRunArgs` (+~12 s Laufzeit), damit JAXP-Regressionen auch im schnellen 5-Minuten-Lauf sofort auffallen.
2. **[`scripts/jmh_summary.py`](file:///projects/dagny/scripts/jmh_summary.py):**
   - Zeige bei `--show-median` in `Cross-Engine Comparison` symmetrisch auch `Saxon Median` (bzw. berechne mit optionalem `--median-ratios` die `vs Saxon` / `vs Xalan/DOM`-Faktoren auf Basis der Mediane, ideal für `-f 1`-Quick-Runs auf Boost-Clock-Systemen).
3. **Verifikation & Commit:**
   - Teste `python3 -u scripts/jmh_summary.py --show-median --median-ratios ...` gegen eine vorhandene JMH-JSON-Datei.
   - `./scripts/gradle_compact.py check`
   - Commit: `chore(benchmark): include key JAXP paths in jmhQuickCompare and add symmetric median comparison to jmh_summary.py`

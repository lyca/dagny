<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 7. Verteilungssicht

## 7.1 Artefaktstruktur & Deployment-Bausteine

Dagný wird als schlanke Java-Bibliothek ausgeliefert, die über den regulären Classpath sowie über stabile JPMS-`Automatic-Module-Name`-Manifest-Attribute eingebunden werden kann (ohne `module-info.java`). Alle JARs werden reproduzierbar gebaut (`isPreserveFileTimestamps = false`, `isReproducibleFileOrder = true`) und enthalten `LICENSE`, `NOTICE` sowie `Implementation-Title`, `Implementation-Version` und `Implementation-Vendor` (`de.lyca.dagny`). Ausschließlich die Library-Module `:runtime` und `:compiler` nutzen das Maven-Publishing-Convention-Plugin (`buildlogic.maven-publish-conventions` mit `maven-publish`, konditionalem In-Memory-PGP-`signing` sowie begleitenden `-sources.jar`- und `-javadoc.jar`-Artefakten); `:test-harness` wird **nicht** publiziert:

| Artefakt | Maven-Koordinate & JPMS `Automatic-Module-Name` | Transitivabhängigkeiten | Zielumgebung |
| :--- | :--- | :--- | :--- |
| **`runtime-0.1.0-SNAPSHOT.jar`** (+ `-sources.jar`, `-javadoc.jar`) | `de.lyca.dagny:runtime` (`de.lyca.dagny.runtime`) | `com.fasterxml.woodstox:woodstox-core:7.1.0`, `org.codehaus.woodstox:stax2-api:4.2.2` | Laufzeitbibliothek (kann prinzipiell auch separat für `FlatNodeStore`/`MemorySegmentNodeStore`/`XmlSerializer` genutzt werden; für XSLT-Transformationen wird `:compiler` benötigt). |
| **`compiler-0.1.0-SNAPSHOT.jar`** (+ `-sources.jar`, `-javadoc.jar`) | `de.lyca.dagny:compiler` (`de.lyca.dagny.compiler`) | `:runtime`, `org.antlr:antlr4-runtime:4.13.2` | Vollständiger XSLT-3.0-/XPath-3.1-Compiler, JEP-484-Backend sowie JAXP-SPI-Provider (`TransformerFactory`, `XPathFactory`) und `CompilerServices`-Bridge. |
| **`test-harness-0.1.0-SNAPSHOT.jar`** | `de.lyca.dagny:test-harness` | `:compiler`, `:runtime`, `jmh-core:1.37`, `Saxon-HE:12.5` | Nur für Konformitätsprüfungen (`w3cTest`, `qt3Test`) und JMH-Benchmarks; **nicht** für Produktions-Deployments. |

### SPI-Registrierungen (`META-INF/services`)
Das Artefakt `:compiler` registriert drei `ServiceLoader`-Provider:

| SPI-Datei | Implementierung | Zweck |
| :--- | :--- | :--- |
| [`META-INF/services/javax.xml.transform.TransformerFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory) | `de.lyca.dagny.jaxp.DagnyTransformerFactory` | Automatische Erkennung über `TransformerFactory.newInstance()` (XSLT 3.0). |
| [`META-INF/services/javax.xml.xpath.XPathFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.xpath.XPathFactory) | `de.lyca.dagny.jaxp.DagnyXPathFactory` | Automatische Erkennung über `XPathFactory.newInstance()` für DOM und natives `NodeStore`-Modell (XPath 3.1). |
| [`META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider`](../../compiler/src/main/resources/META-INF/services/de.lyca.dagny.runtime.transform.CompilerServices$Provider) | `de.lyca.dagny.compiler.codegen.CompilerRuntimeBridge` | Entkoppelte Laufzeit-Bindung dynamischer Compiler-Dienste (`xsl:evaluate`, `fn:transform`, Streaming-Navigation) ohne `:compiler`-Referenzen in `:runtime`. |

---

## 7.2 Laufzeitumgebung & JVM-Konfiguration

| Parameter | Vorgabe / Empfehlung | Hintergrund |
| :--- | :--- | :--- |
| **JDK-Version** | **Java 25 LTS** (final, ohne `--enable-preview`) | Erforderlich für `java.lang.classfile` (JEP 484), `java.lang.foreign` (FFM), `ScopedValue`, `Gatherers` (JEP 485) und `defineHiddenClassWithClassData`. |
| **GC, Heap & Off-Heap** | G1GC / ZGC / ParallelGC; ab `-Xmx64m` für Streaming; Off-Heap-Schwelle über `-Ddagny.nodestore.offheap.thresholdBytes` (Default: `10485760` = 10 MB) | `FlatNodeStore` minimiert langlebige Heap-Objekte; Dokumente oberhalb der Schwelle werden automatisch in ein natives [`MemorySegmentNodeStore`](../../runtime/src/main/java/de/lyca/dagny/runtime/nodestore/MemorySegmentNodeStore.java) (FFM `Arena`) ausgelagert und deterministisch am Transformationsende freigegeben. |
| **Stack-Größe (`-Xss`)** | Standard-Stack für reguläre und sehr tiefe Dokumente (auch `DOMSource`/`DOMResult`) ausreichend; `-Xss8m` im Testbetrieb für tief rekursive Stylesheets | Sämtliche Baumtraversierungen im gesamten Repository — inkl. `NodeDeepEqual`, `AccumulatorRuntime`, `CopyNodeStoreHelper`, `DocumentKeyIndex`, JSON↔XML, `DomResultWriter` und seit Phase 99 auch [`DagnyDomBridge`](../../compiler/src/main/java/de/lyca/dagny/jaxp/xpath/DagnyDomBridge.java) (verifiziert bis 6.000 geschachtelte DOM-Ebenen) — arbeiten 100 % iterativ und stack-sicher; `-Xss8m` in `test-harness/build.gradle.kts` deckt lediglich tief rekursive XSLT-Templates/Funktionen im W3C-/QT3-Katalog ab. |
| **Hidden-Class-Metaspace & Caches** | Standard-Metaspace; automatische Entladung über GC; alle statischen Caches sind hart begrenzt | Pro kompiliertem Stylesheet entsteht eine Hidden Class (`GeneratedStylesheet_<N>`). Da keine statischen Caches auf generierte Klassen verweisen und alle Runtime-Caches feste Obergrenzen besitzen (`WoodstoxFactoryCache` ≤ 64, `XPathRegexCache` ≤ 512, `CollationRegistry.DYNAMIC_CACHE` ≤ 1024), bleibt der Speicherbedarf langfristig stabil. |

---

## 7.3 Zustandstrennung & Threading-Modell (Project Loom Readiness)

Eine zentrale Deployment-Anforderung an moderne JVM-Engines ist die problemlose Skalierung über **tausende nebenläufige Virtual Threads (Project Loom)** hinweg. Dagný erzwingt dafür eine strikte Zweiteilung zwischen **unveränderlichen Shared-Artefakten** und **Thread-konfiniertem Ausführungszustand**:

```mermaid
flowchart TB
    subgraph Shared["Geteilter, unveränderlicher Zustand (Thread-Safe across Virtual Threads)"]
        Templates["DagnyTemplates (javax.xml.transform.Templates)"]
        CS["CompiledStylesheet (Hidden Class: GeneratedStylesheet_<N>)"]
        Exec["Executable & StaticContext & RuleBook"]
        ConstPool["StylesheetConstantPool (ClassData)"]
        BasePool["Basis-NamePool (Tier 1 + Tier 2)"]
        Templates --> CS
        CS --> Exec
        CS --> ConstPool
        Templates --> BasePool
    end

    subgraph VT1["Virtual Thread #1 (Transformation A)"]
        T1["DagnyTransformer"]
        C1["Controller + DynamicContext\n(ScopedValue Controller.CURRENT)"]
        F1["FrameManager / Frame.slots[] /\nControllerExecutionStacks"]
        Store1["FlatNodeStore / MemorySegmentNodeStore\n(Input A) + Child-Overlay NamePool"]
        Ser1["XmlSerializer / DomResultWriter (Output A)"]
        T1 --> C1
        C1 --> F1
        C1 --> Store1
        C1 --> Ser1
    end

    subgraph VT2["Virtual Thread #2 (Transformation B)"]
        T2["DagnyTransformer"]
        C2["Controller + DynamicContext\n(ScopedValue Controller.CURRENT)"]
        F2["FrameManager / Frame.slots[] /\nControllerExecutionStacks"]
        Store2["FlatNodeStore / MemorySegmentNodeStore\n(Input B) + Child-Overlay NamePool"]
        Ser2["XmlSerializer / DomResultWriter (Output B)"]
        T2 --> C2
        C2 --> F2
        C2 --> Store2
        C2 --> Ser2
    end

    T1 -. "nutzt shared immutable" .-> CS
    T2 -. "nutzt shared immutable" .-> CS
```

### Garantien für Virtual Threads & Parallelität
1. **0 `ThreadLocal`s & 0 `synchronized` im gesamten Produktionscode:** Statische Architektur-Gates ([`ArchitectureMetricsTest`](../../compiler/src/test/java/de/lyca/dagny/compiler/codegen/ArchitectureMetricsTest.java)) garantieren **0 `synchronized`**-Blöcke/-Methoden und **0 `ThreadLocal`-Instanzen** in `:runtime` und `:compiler`. Dagný vermeidet damit sowohl Virtual-Thread-Pinning auf Carrier-Threads als auch ThreadLocal-Memory-Bloat; punktuelle Synchronisation erfolgt ausschließlich lock-frei (`AtomicReference`, `ConcurrentHashMap`, lock-freie Generationsrotation in `XPathRegexCache`) oder über `ReentrantLock`.
2. **`ScopedValue` als Ausführungsanker:** Sowohl `DagnyTransformer.transform(...)` als auch `CompiledStylesheet.transform(...)` binden den aktuellen [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) über `ScopedValue.where(Controller.CURRENT, controller)` sowie isolierte Package-Registries über `PackageRegistry.CURRENT`. Der Zustand ist exakt auf die Dauer der Transformation begrenzt; [`TransformResourceTracker`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/TransformResourceTracker.java) schließt temporäre Off-Heap-`Arena`s am Ende deterministisch.
3. **Lock-freier `NamePool` im Hot-Path:** Jeder Kompilierungs- und Transformationslauf bezieht über `namePool.createChildPool()` einen isolierten Overlay-Pool. Lesezugriffe auf gemeinsame Namen im Eltern-Pool bleiben vollständig synchronisationsfrei; neue dynamische QNames werden lokal allokiert und nach Ende der Transformation mit dem Dokument entsorgt.
4. **Wiederverwendbare `Templates` & Factory-Isolation:** Eine einmal kompilierte `DagnyTemplates`-Instanz bedient beliebig viele parallele `newTransformer()`-Aufrufe ohne Mutex; auch `DagnyTransformerFactory` hält seinen Sicherheitszustand lock-frei in `AtomicReference<SecurityState>` und propagiert unveränderliche `PackageRegistry`-Snapshots statt globaler Singletons.

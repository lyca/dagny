<!-- SPDX-License-Identifier: Apache-2.0
      https://www.apache.org/licenses/LICENSE-2.0 -->

# 7. Verteilungssicht

## 7.1 Artefaktstruktur & Deployment-Bausteine

Dagný wird als schlanke Java-Bibliothek ausgeliefert, die über den regulären Classpath eingebunden wird (ohne JPMS-`module-info.java`):

| Artefakt | Maven-Koordinate | Transitivabhängigkeiten | Zielumgebung |
| :--- | :--- | :--- | :--- |
| **`runtime-0.1.0-SNAPSHOT.jar`** | `de.lyca.dagny:runtime` | `com.fasterxml.woodstox:woodstox-core:7.1.0`, `org.codehaus.woodstox:stax2-api:4.2.2` | Laufzeitbibliothek (kann prinzipiell auch separat für `FlatNodeStore`/`XmlSerializer` genutzt werden; für XSLT-Transformationen wird `:compiler` benötigt). |
| **`compiler-0.1.0-SNAPSHOT.jar`** | `de.lyca.dagny:compiler` | `:runtime`, `org.antlr:antlr4-runtime:4.13.2` | Vollständiger XSLT-3.0-/XPath-3.1-Compiler, JEP-484-Backend und JAXP-SPI-Provider (`META-INF/services/javax.xml.transform.TransformerFactory`). |
| **`test-harness-0.1.0-SNAPSHOT.jar`** | `de.lyca.dagny:test-harness` | `:compiler`, `:runtime`, `jmh-core:1.37`, `Saxon-HE:12.5` | Nur für Konformitätsprüfungen (`w3cTest`, `qt3Test`) und JMH-Benchmarks; **nicht** für Produktions-Deployments. |

### SPI-Registrierung
Die Datei [`compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory`](../../compiler/src/main/resources/META-INF/services/javax.xml.transform.TransformerFactory) registriert:
```text
de.lyca.dagny.jaxp.DagnyTransformerFactory
```
Damit erkennt `javax.xml.transform.TransformerFactory.newInstance()` Dagný automatisch über Java `ServiceLoader`, sobald `:compiler` im Classpath liegt. Ein separates `XPathFactory`-SPI ist aktuell nicht registriert.

---

## 7.2 Laufzeitumgebung & JVM-Konfiguration

| Parameter | Vorgabe / Empfehlung | Hintergrund |
| :--- | :--- | :--- |
| **JDK-Version** | **Java 25 LTS** (final, ohne `--enable-preview`) | Erforderlich für `java.lang.classfile` (JEP 484), `ScopedValue` und `defineHiddenClassWithClassData`. |
| **GC & Heap (Standard)** | G1GC / ZGC / ParallelGC; ab `-Xmx64m` für Streaming-Workloads | `FlatNodeStore` minimiert langlebige Heap-Objekte und reduziert GC-Scan-Zeiten erheblich. |
| **Stack-Größe (`-Xss`)** | Standard-Stack ausreichend; `-Xss8m` für extrem tief verschachtelte W3C-/QT3-Testfälle | Tief rekursive Stylesheets (z. B. `fn:deep-equal` oder Rekursionstests im Katalog) profitieren im Testbetrieb von `-Xss8m` und `-XX:+UseParallelGC` (siehe `test-harness/build.gradle.kts`). |
| **Hidden-Class-Metaspace** | Standard-Metaspace; automatische Entladung über GC | Pro kompiliertem Stylesheet entsteht eine Hidden Class (`GeneratedStylesheet_<N>`). Da keine statischen Caches auf generierte Klassen verweisen, werden ungenutzte `CompiledStylesheet`-Klassen durch den GC freigegeben. |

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
        Store1["FlatNodeStore (Input A)\n+ Child-Overlay NamePool"]
        Ser1["XmlSerializer (Output A)"]
        T1 --> C1
        C1 --> F1
        C1 --> Store1
        C1 --> Ser1
    end

    subgraph VT2["Virtual Thread #2 (Transformation B)"]
        T2["DagnyTransformer"]
        C2["Controller + DynamicContext\n(ScopedValue Controller.CURRENT)"]
        F2["FrameManager / Frame.slots[] /\nControllerExecutionStacks"]
        Store2["FlatNodeStore (Input B)\n+ Child-Overlay NamePool"]
        Ser2["XmlSerializer (Output B)"]
        T2 --> C2
        C2 --> F2
        C2 --> Store2
        C2 --> Ser2
    end

    T1 -. "nutzt shared immutable" .-> CS
    T2 -. "nutzt shared immutable" .-> CS
```

### Garantien für Virtual Threads & Parallelität
1. **Null `ThreadLocal`s im gesamten Produktcode:** Eine Codebase-weite Prüfung über `:runtime` und `:compiler` bestätigt **0 `ThreadLocal`-Instanzen**. Dagný umgeht damit das bekannte Virtual-Thread-Anti-Pattern (ThreadLocal-Memory-Bloat bei Millionen kurzlebiger Virtual Threads und Vererbungsprobleme bei Sub-Tasks).
2. **`ScopedValue<Controller>` als Ausführungsanker:** Sowohl `DagnyTransformer.transform(...)` als auch `CompiledStylesheet.transform(...)` binden den aktuellen [`Controller`](../../runtime/src/main/java/de/lyca/dagny/runtime/transform/Controller.java) lexikalisch über `ScopedValue.where(Controller.CURRENT, controller)`. Der Zustand ist exakt auf die Dauer der Transformation begrenzt und automatisch an diesen Ausführungs-Scope gebunden.
3. **Lock-freier `NamePool` im Hot-Path:** Jeder Kompilierungs- und Transformationslauf kann über `namePool.createChildPool()` einen isolierten Overlay-Pool beziehen. Lesezugriffe auf gemeinsame Namen im Eltern-Pool bleiben vollständig synchronisationsfrei; neue dynamische QNames werden lokal allokiert und nach Ende der Transformation mit dem Dokument entsorgt.
4. **Wiederverwendbare `Templates`:** Eine einmal kompilierte `DagnyTemplates`-Instanz wird im Anwendungsbetrieb idealerweise als Singleton oder im Cache gehalten und bedient beliebig viele parallele `newTransformer()`-Aufrufe ohne Mutex oder Synchronisation auf Transformationsebene.

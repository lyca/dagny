# Session Context: Phase 51 – Multi-Tenant `PackageRegistry`-Isolation (`HIGH-A3`)

## Prompt / Rolle & Auftrag
Du bist ein Principal Compiler- & JVM-Architekt für Java 25 LTS. Deine Aufgabe ist die Umsetzung von **Phase 51** der Dagny-Architektur-Roadmap: **Vollständige Entfernung des globalen mutierbaren Singletons [`PackageRegistry.getDefault()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageRegistry.java#L43-L53) aus [`DagnyTransformerFactory`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L65-L74) und [`TransformFunctionRuntime`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformFunctionRuntime.java#L210-L212) zugunsten streng isolierter, instanzgebundener Paket-Registries pro Factory/Transformation**.

Beachte zwingend die folgenden **Arbeits- und Architekturregeln**:
1. **Strikte Multi-Tenant-Isolation:** Zwei unabhängige `DagnyTransformerFactory`-Instanzen in derselben JVM dürfen niemals Pakete der jeweils anderen Factory sehen, überschreiben oder im Speicher halten — auch nicht über `fn:transform()` (`package-name` / `package-version`).
2. **Kein unbegrenztes globales Memory-Leak:** Es darf keine statische `PackageRegistry.DEFAULT`-Map mehr existieren, in der `Entry.stylesheet`-Referenzen über die Lebensdauer einer Factory hinaus verbleiben.
3. **Qualitäts-Gate (Null Regressionen):** `./scripts/gradle_compact.py check` muss grün bleiben.
4. **Dateigrößen-Disziplin:** Keine neue Klasse > 500 LOC; keine Datei > 850 LOC (leere [`config/file-size-baseline.txt`](file:///projects/dagny/config/file-size-baseline.txt) beibehalten).
5. **Git-Disziplin:** Atomare **Conventional Commits** pro Schritt (inkl. `Generated-by: Antigravity` Footer).

---

## Ausgangslage & Audit-Befund (`HIGH-A3`)

- [`DagnyTransformerFactory.registerPackage`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L65-L74) registriert jedes Paket doppelt — einmal in `this.packageRegistry` und zusätzlich in der globalen statischen [`PackageRegistry.getDefault()`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageRegistry.java#L43-L53):
  ```java
  public void registerPackage(String uri, String version, File file) {
      String systemId = file != null ? file.toURI().toASCIIString() : null;
      this.packageRegistry.register(uri, version, file, systemId);
      PackageRegistry.getDefault().register(uri, version, file, systemId);
  }
  ```
- Der einzige Grund für dieses globale Singleton ist [`TransformFunctionRuntime.resolvePackageSource`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformFunctionRuntime.java#L210-L212), das bei `fn:transform(map { 'package-name': ..., 'package-version': ... })` blind `PackageRegistry.getDefault().find(pkgName, pkgVer)` aufruft.
- **Auswirkung:**
  - Zwei Mandanten mit eigenen `DagnyTransformerFactory`-Instanzen und derselben Paket-URI (z. B. `http://example.com/lib` v1.0) kontaminieren sich gegenseitig (Race Condition / falscher Code wird ausgeführt).
  - Jeder Aufruf von `registerPackage(...)` leakt `Entry`- und gecachte `Stylesheet`-Objekte dauerhaft in `PackageRegistry.DEFAULT` (unbounded static heap leak).

---

## Arbeitsauftrag (in 1 atomaren Schritt)

### Schritt 51.1: `PackageRegistry` kontextgebunden weiterreichen & `PackageRegistry.getDefault()` entfernen (`HIGH-A3`)
1. **Read-Only-Snapshot / Lookup-Kontext für Laufzeit-Auflösung:**
   - Ergänze auf [`PackageRegistry.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageRegistry.java) eine unveränderliche `snapshot()`-Methode (oder ein kleines `PackageLookup`-Interface in `:runtime`, das `Controller`/`Executable` ohne `:compiler`-Abhängigkeit tragen können — z. B. `Object packageRegistry()` bzw. `Function<PackageKey, ...>` oder dediziertes `PackageLocator`-Interface in `de.lyca.dagny.runtime.transform`).
   - Entferne `private static final PackageRegistry DEFAULT` und `public static PackageRegistry getDefault()` vollständig aus [`PackageRegistry.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/xslt/loader/PackageRegistry.java#L43-L44).
2. **Verdrahtung durch `DagnyTransformerFactory` → `DagnyTemplates` → `Controller` → `TransformFunctionRuntime`:**
   - Entferne beide `PackageRegistry.getDefault().register(...)`-Aufrufe aus [`DagnyTransformerFactory.java`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/jaxp/DagnyTransformerFactory.java#L68,L73).
   - Übergib einen Snapshot der `this.packageRegistry` (und optional überschreibbar via `TransformOptions`) an `DagnyTemplates` / `Executable` / `Controller`.
   - Aktualisiere [`TransformFunctionRuntime.resolvePackageSource`](file:///projects/dagny/compiler/src/main/java/de/lyca/dagny/compiler/codegen/TransformFunctionRuntime.java#L210-L225) sowie die innere `DagnyTransformerFactory`, die `fn:transform()` erzeugt, sodass sie Pakete ausschließlich aus dem aktiven `Controller`-/`PackageRegistry`-Kontext auflöst (und bei verschachtelten `fn:transform()`-Aufrufen weitervererbt).
3. **Prüfung auf weitere globale `PackageRegistry`-Nutzungen:**
   - Prüfe per `grep` in `:compiler`, `:runtime` und `:test-harness`, dass keine Tests oder Runner mehr von einer globalen `PackageRegistry` abhängen (insbesondere `W3cTestSuiteRunner` bei `fn-transform`- und `package`-Tests).
4. **Multi-Tenant-Isolations-Tests:**
   - Schreibe einen JUnit-Test mit **zwei** parallelen `DagnyTransformerFactory`-Instanzen (ausgeführt auf Virtual Threads), die jeweils eine unterschiedliche Implementierung derselben Paket-URI `http://example.com/tenant-pkg` Version `1.0` registrieren und sowohl über `xsl:use-package` als auch über `fn:transform(map { 'package-name': 'http://example.com/tenant-pkg', 'package-version': '1.0', ... })` ausführen — beide Mandanten müssen strikt ihre eigene Implementierung sehen.
5. **Verifikation & Commit:**
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="fn-transform"`
   - `./scripts/gradle_compact.py :test-harness:w3cTest -PtestSet="use-package"`
   - `./scripts/gradle_compact.py check`
   - Commit: `fix(jaxp,compiler): remove global PackageRegistry singleton and isolate packages per factory and transform`

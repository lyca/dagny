// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.transform.PackageLocator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of available packages for {@code xsl:use-package} and {@code fn:transform()} resolution.
 */
public final class PackageRegistry implements PackageLocator {

    public static final ScopedValue<PackageRegistry> CURRENT = ScopedValue.newInstance();
    private static final PackageRegistry EMPTY = new PackageRegistry(Map.of(), true);

    public static final class Entry {
        private final String uri;
        private final PackageVersion version;
        private final Object source; // File, String (XML), Source, or Stylesheet
        private final String systemId;
        private final boolean readOnly;
        private volatile Stylesheet stylesheet;

        public Entry(String uri, PackageVersion version, Object source, String systemId) {
            this(uri, version, source, systemId, false);
        }

        private Entry(String uri, PackageVersion version, Object source, String systemId, boolean readOnly) {
            this.uri = uri;
            this.version = version;
            this.source = source;
            this.systemId = systemId;
            this.readOnly = readOnly;
            if (source instanceof Stylesheet s) {
                this.stylesheet = s;
            }
        }

        public String uri() { return uri; }
        public PackageVersion version() { return version; }
        public Object source() { return source; }
        public String systemId() { return systemId; }
        public Stylesheet stylesheet() { return stylesheet; }
        public void setStylesheet(Stylesheet s) {
            if (readOnly) {
                throw new UnsupportedOperationException("Cannot mutate read-only PackageRegistry snapshot entry");
            }
            this.stylesheet = s;
        }
    }

    private final Map<String, List<Entry>> packages;
    private final boolean readOnly;

    public PackageRegistry() {
        this.packages = new ConcurrentHashMap<>();
        this.readOnly = false;
    }

    private PackageRegistry(Map<String, List<Entry>> packages, boolean readOnly) {
        this.packages = packages;
        this.readOnly = readOnly;
    }

    public static PackageRegistry empty() {
        return EMPTY;
    }

    public boolean isReadOnly() {
        return readOnly;
    }

    public void register(String uri, String versionStr, Object source, String systemId) {
        if (readOnly) {
            throw new UnsupportedOperationException("PackageRegistry snapshot is read-only");
        }
        if (uri == null || uri.isBlank()) return;
        PackageVersion pv = PackageVersion.parseOrNull(versionStr != null && !versionStr.isBlank() ? versionStr : "1");
        packages.computeIfAbsent(uri, k -> new CopyOnWriteArrayList<>())
                .add(new Entry(uri, pv, source, systemId));
    }

    public PackageRegistry snapshot() {
        if (readOnly) {
            return this;
        }
        if (packages.isEmpty()) {
            return EMPTY;
        }
        Map<String, List<Entry>> copy = new HashMap<>(packages.size());
        for (var e : packages.entrySet()) {
            List<Entry> list = e.getValue();
            if (list == null || list.isEmpty()) continue;
            List<Entry> copied = new ArrayList<>(list.size());
            for (Entry entry : list) {
                copied.add(new Entry(entry.uri(), entry.version(), entry.source(), entry.systemId(), true));
            }
            if (!copied.isEmpty()) {
                copy.put(e.getKey(), List.copyOf(copied));
            }
        }
        return copy.isEmpty() ? EMPTY : new PackageRegistry(Map.copyOf(copy), true);
    }

    public PackageRegistry copyMutable() {
        PackageRegistry copy = new PackageRegistry();
        for (var e : packages.entrySet()) {
            List<Entry> list = e.getValue();
            if (list == null || list.isEmpty()) continue;
            List<Entry> copied = new CopyOnWriteArrayList<>();
            for (Entry entry : list) {
                copied.add(new Entry(entry.uri(), entry.version(), entry.source(), entry.systemId()));
            }
            if (!copied.isEmpty()) {
                copy.packages.put(e.getKey(), copied);
            }
        }
        return copy;
    }

    public Entry find(String uri, String versionRangeStr) {
        VersionRanges ranges = (versionRangeStr != null && !versionRangeStr.isBlank())
                ? VersionRanges.parse(versionRangeStr)
                : VersionRanges.parse("*");
        return find(uri, ranges);
    }

    public Entry find(String uri, VersionRanges ranges) {
        List<Entry> list = packages.get(uri);
        if (list == null || list.isEmpty()) return null;
        Entry best = null;
        for (Entry e : list) {
            if (ranges.matches(e.version())) {
                if (best == null) {
                    best = e;
                } else if (e.version() != null && best.version() != null) {
                    if (e.version().compareTo(best.version()) > 0) {
                        best = e;
                    }
                } else if (e.version() != null && best.version() == null) {
                    best = e;
                }
            }
        }
        return best;
    }

    public boolean hasPackage(String uri) {
        return packages.containsKey(uri);
    }
}

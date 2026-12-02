// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.Stylesheet;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Registry of available packages for xsl:use-package resolution.
 */
public final class PackageRegistry {

    public static final class Entry {
        private final String uri;
        private final PackageVersion version;
        private final Object source; // File, String (XML), Source, or Stylesheet
        private final String systemId;
        private volatile Stylesheet stylesheet;

        public Entry(String uri, PackageVersion version, Object source, String systemId) {
            this.uri = uri;
            this.version = version;
            this.source = source;
            this.systemId = systemId;
            if (source instanceof Stylesheet s) {
                this.stylesheet = s;
            }
        }

        public String uri() { return uri; }
        public PackageVersion version() { return version; }
        public Object source() { return source; }
        public String systemId() { return systemId; }
        public Stylesheet stylesheet() { return stylesheet; }
        public void setStylesheet(Stylesheet s) { this.stylesheet = s; }
    }

    private static final PackageRegistry DEFAULT = new PackageRegistry();
    public static PackageRegistry getDefault() { return DEFAULT; }

    private final Map<String, List<Entry>> packages = new ConcurrentHashMap<>();

    public void register(String uri, String versionStr, Object source, String systemId) {
        if (uri == null || uri.isBlank()) return;
        PackageVersion pv = PackageVersion.parseOrNull(versionStr != null && !versionStr.isBlank() ? versionStr : "1");
        packages.computeIfAbsent(uri, k -> new CopyOnWriteArrayList<>())
                .add(new Entry(uri, pv, source, systemId));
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

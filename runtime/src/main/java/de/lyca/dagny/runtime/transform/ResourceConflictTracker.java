// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/**
 * Tracks URIs read and written during a single transformation to enforce XTDE1500.
 */
final class ResourceConflictTracker {

    private final Set<String> readUris = new HashSet<>();
    private final Set<String> writeUris = new HashSet<>();

    void checkReadAllowed(String uri) {
        String key = normalize(uri);
        if (key != null && writeUris.contains(key)) {
            throw new XsltDynamicError("XTDE1500", "Cannot read from a URI already written by xsl:result-document: " + uri);
        }
    }

    void recordRead(String uri) {
        String key = normalize(uri);
        if (key == null) return;
        if (writeUris.contains(key)) {
            throw new XsltDynamicError("XTDE1500", "Cannot read from a URI already written by xsl:result-document: " + uri);
        }
        readUris.add(key);
    }

    void recordWrite(String uri) {
        String key = normalize(uri);
        if (key == null) return;
        if (readUris.contains(key)) {
            throw new XsltDynamicError("XTDE1500", "Cannot write to a URI already read during transformation: " + uri);
        }
        writeUris.add(key);
    }

    void reset() {
        readUris.clear();
        writeUris.clear();
    }

    private static String normalize(String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) {
            return null;
        }
        int hash = uriStr.indexOf('#');
        String clean = hash >= 0 ? uriStr.substring(0, hash) : uriStr;
        if (clean.isEmpty()) {
            return null;
        }
        try {
            URI u = URI.create(clean).normalize();
            if ("file".equalsIgnoreCase(u.getScheme())) {
                return Path.of(u).toAbsolutePath().normalize().toString();
            }
            if (u.getScheme() == null) {
                return Path.of(u.getPath() != null ? u.getPath() : clean).toAbsolutePath().normalize().toString();
            }
            return u.toASCIIString();
        } catch (Exception e) {
            return clean;
        }
    }
}

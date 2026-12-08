// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.error.SourceLocation;

import java.util.IdentityHashMap;

/**
 * Identity-keyed index mapping XSLT model nodes (instructions, templates, functions)
 * to their exact XML {@link SourceLocation} (module URI, line, column).
 */
public final class SourceLocationIndex {

    private final IdentityHashMap<Object, SourceLocation> locations = new IdentityHashMap<>();

    public void record(Object node, SourceLocation location) {
        if (node != null && location != null && location.isKnown()) {
            locations.put(node, location);
        }
    }

    public SourceLocation get(Object node) {
        if (node == null) {
            return null;
        }
        if (node instanceof XsltInstruction xi) {
            SourceLocation direct = xi.location();
            if (direct != null && direct.isKnown()) {
                return direct;
            }
        }
        return locations.get(node);
    }

    public void copy(Object from, Object to) {
        if (from == null || to == null || from == to) {
            return;
        }
        SourceLocation loc = get(from);
        if (loc != null && loc.isKnown()) {
            locations.put(to, loc);
        }
    }

    public void mergeFrom(SourceLocationIndex other) {
        if (other != null && other != this && !other.locations.isEmpty()) {
            locations.putAll(other.locations);
        }
    }

    public SourceLocationIndex snapshot() {
        SourceLocationIndex copy = new SourceLocationIndex();
        copy.locations.putAll(this.locations);
        return copy;
    }

    public boolean isEmpty() {
        return locations.isEmpty();
    }
}

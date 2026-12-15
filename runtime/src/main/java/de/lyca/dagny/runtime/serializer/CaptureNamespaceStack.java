// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Flat zero-allocation element and namespace scope stack for {@link CaptureSerializer}.
 * Replaces per-element {@code HashMap}, boxed {@code Integer}/{@code Boolean}, and parallel {@code ArrayDeque}
 * allocations with growable primitive and reference arrays.
 */
final class CaptureNamespaceStack {
    private static final int INITIAL_ELEM_CAPACITY = 16;
    private static final int INITIAL_NS_CAPACITY = 16;

    // Element stack indexed by 0 .. depth - 1
    private int depth = 0;
    private int[] elemIds = new int[INITIAL_ELEM_CAPACITY];
    private String[] elemPrefixes = new String[INITIAL_ELEM_CAPACITY];
    private String[] elemLocals = new String[INITIAL_ELEM_CAPACITY];
    private String[] elemUris = new String[INITIAL_ELEM_CAPACITY];
    private boolean[] lastWasAtomic = new boolean[INITIAL_ELEM_CAPACITY];
    private boolean[] inheritNamespaces = new boolean[INITIAL_ELEM_CAPACITY];
    private int[] nsMarks = new int[INITIAL_ELEM_CAPACITY];

    // Flat namespace-binding stack indexed by 0 .. nsCount - 1
    private int nsCount = 0;
    private String[] nsPrefixes = new String[INITIAL_NS_CAPACITY];
    private String[] nsUris = new String[INITIAL_NS_CAPACITY];

    // Lazy flat stack for pending non-inherited namespace prefixes (allocated only when inherit-namespaces="no")
    private int nonInheritedCount = 0;
    private String[] nonInheritedPrefixes = null;
    private int[] nonInheritedMarks = null;

    boolean isEmpty() {
        return depth == 0;
    }

    int depth() {
        return depth;
    }

    int currentElemId() {
        return depth > 0 ? elemIds[depth - 1] : NodeStore.NULL_NODE;
    }

    void setCurrentElemId(int elemId) {
        if (depth > 0) {
            elemIds[depth - 1] = elemId;
        }
    }

    String currentPrefix() {
        return depth > 0 ? elemPrefixes[depth - 1] : "";
    }

    void setCurrentPrefix(String prefix) {
        if (depth > 0) {
            elemPrefixes[depth - 1] = prefix != null ? prefix : "";
        }
    }

    String currentLocalName() {
        return depth > 0 ? elemLocals[depth - 1] : "";
    }

    String currentUri() {
        return depth > 0 ? elemUris[depth - 1] : "";
    }

    boolean isLastWasAtomic() {
        return depth > 0 && lastWasAtomic[depth - 1];
    }

    void setLastWasAtomic(boolean atomic) {
        if (depth > 0) {
            lastWasAtomic[depth - 1] = atomic;
        }
    }

    boolean isCurrentElementInheritNamespaces() {
        return depth == 0 || inheritNamespaces[depth - 1];
    }

    void setCurrentElementInheritNamespaces(boolean inherit) {
        if (depth > 0) {
            inheritNamespaces[depth - 1] = inherit;
        }
    }

    String getInScopeUri(String prefix) {
        String p = prefix != null ? prefix : "";
        for (int i = nsCount - 1; i >= 0; i--) {
            if (nsPrefixes[i].equals(p)) {
                return nsUris[i];
            }
        }
        return null;
    }

    boolean hasInCurrentScope(String prefix) {
        if (depth == 0) return false;
        int start = nsMarks[depth - 1];
        for (int i = nsCount - 1; i >= start; i--) {
            if (nsPrefixes[i].equals(prefix)) {
                return true;
            }
        }
        return false;
    }

    void putInCurrentScope(String prefix, String uri) {
        if (depth == 0) return;
        int start = nsMarks[depth - 1];
        for (int i = nsCount - 1; i >= start; i--) {
            if (nsPrefixes[i].equals(prefix)) {
                nsUris[i] = uri;
                return;
            }
        }
        if (nsCount == nsPrefixes.length) {
            int newCap = nsPrefixes.length << 1;
            nsPrefixes = Arrays.copyOf(nsPrefixes, newCap);
            nsUris = Arrays.copyOf(nsUris, newCap);
        }
        nsPrefixes[nsCount] = prefix;
        nsUris[nsCount] = uri;
        nsCount++;
    }

    void pushElement(String prefix, String localName, String uri) {
        boolean parentInherit = isCurrentElementInheritNamespaces();
        int parentNsEnd = nsCount;

        if (depth == elemIds.length) {
            growElementStack();
        }
        int d = depth;
        elemIds[d] = NodeStore.NULL_NODE;
        elemPrefixes[d] = prefix != null ? prefix : "";
        elemLocals[d] = localName != null ? localName : "";
        elemUris[d] = uri != null ? uri : "";
        lastWasAtomic[d] = false;
        inheritNamespaces[d] = true;
        nsMarks[d] = nsCount;
        if (nonInheritedMarks != null) {
            nonInheritedMarks[d] = nonInheritedCount;
        }
        depth = d + 1;

        if (!parentInherit && parentNsEnd > 0) {
            recordParentNonInheritedNamespaces(parentNsEnd);
        }
        if (prefix != null && uri != null && !uri.isEmpty()) {
            putInCurrentScope(prefix, uri);
        }
    }

    void popElement() {
        if (depth == 0) return;
        int top = --depth;
        elemIds[top] = NodeStore.NULL_NODE;
        elemPrefixes[top] = null;
        elemLocals[top] = null;
        elemUris[top] = null;

        int oldNsCount = nsCount;
        nsCount = nsMarks[top];
        for (int i = nsCount; i < oldNsCount; i++) {
            nsPrefixes[i] = null;
            nsUris[i] = null;
        }

        if (nonInheritedMarks != null) {
            int oldNonInh = nonInheritedCount;
            nonInheritedCount = nonInheritedMarks[top];
            for (int i = nonInheritedCount; i < oldNonInh; i++) {
                nonInheritedPrefixes[i] = null;
            }
        }
    }

    void flushPendingNonInheritedNamespaces(CaptureReplayBuffer replayBuffer, FlatNodeStoreBuilder elemBuilder) {
        if (depth == 0 || nonInheritedMarks == null) {
            return;
        }
        int start = nonInheritedMarks[depth - 1];
        int end = nonInheritedCount;
        if (start == end) {
            return;
        }
        nonInheritedCount = start;
        int elemId = elemIds[depth - 1];
        for (int i = start; i < end; i++) {
            String p = nonInheritedPrefixes[i];
            nonInheritedPrefixes[i] = null;
            if (hasInCurrentScope(p)) {
                continue;
            }
            putInCurrentScope(p, "");
            if (replayBuffer != null) {
                replayBuffer.addNamespace(p, "");
            } else if (elemBuilder != null && elemId != NodeStore.NULL_NODE) {
                elemBuilder.addNamespaceDeclaration(elemId, p, "");
            }
        }
    }

    private void recordParentNonInheritedNamespaces(int parentNsEnd) {
        Set<String> seen = parentNsEnd > 64 ? new HashSet<>() : null;
        for (int i = parentNsEnd - 1; i >= 0; i--) {
            String p = nsPrefixes[i];
            if ("xml".equals(p)) {
                continue;
            }
            if (seen != null) {
                if (!seen.add(p)) continue;
            } else {
                boolean shadowed = false;
                for (int j = parentNsEnd - 1; j > i; j--) {
                    if (nsPrefixes[j].equals(p)) {
                        shadowed = true;
                        break;
                    }
                }
                if (shadowed) continue;
            }
            String u = nsUris[i];
            if (u == null || u.isEmpty()) {
                continue;
            }
            appendNonInheritedPrefix(p);
        }
    }

    private void appendNonInheritedPrefix(String p) {
        if (nonInheritedMarks == null) {
            nonInheritedMarks = new int[elemIds.length];
            nonInheritedPrefixes = new String[INITIAL_NS_CAPACITY];
        }
        if (nonInheritedCount == nonInheritedPrefixes.length) {
            nonInheritedPrefixes = Arrays.copyOf(nonInheritedPrefixes, nonInheritedPrefixes.length << 1);
        }
        nonInheritedPrefixes[nonInheritedCount++] = p;
    }

    private void growElementStack() {
        int newCap = elemIds.length << 1;
        elemIds = Arrays.copyOf(elemIds, newCap);
        elemPrefixes = Arrays.copyOf(elemPrefixes, newCap);
        elemLocals = Arrays.copyOf(elemLocals, newCap);
        elemUris = Arrays.copyOf(elemUris, newCap);
        lastWasAtomic = Arrays.copyOf(lastWasAtomic, newCap);
        inheritNamespaces = Arrays.copyOf(inheritNamespaces, newCap);
        nsMarks = Arrays.copyOf(nsMarks, newCap);
        if (nonInheritedMarks != null) {
            nonInheritedMarks = Arrays.copyOf(nonInheritedMarks, newCap);
        }
    }
}

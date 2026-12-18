// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Tracks active element stacks, prefix-to-URI namespace scopes, and CDATA/indent checks
 * for a single {@link XmlSerializer} instance using flat parallel arrays with zero per-element allocations.
 */
final class XmlNamespaceTracker {
    private static final int INITIAL_ELEM_CAPACITY = 16;
    private static final int INITIAL_NS_CAPACITY = 16;

    // Element stack indexed by 0 .. depth - 1
    private int depth = 0;
    private String[] elemQNames = new String[INITIAL_ELEM_CAPACITY];
    private String[] elemPrefixes = new String[INITIAL_ELEM_CAPACITY];
    private String[] elemLocals = new String[INITIAL_ELEM_CAPACITY];
    private String[] elemUris = new String[INITIAL_ELEM_CAPACITY];
    private boolean[] inheritNamespaces = new boolean[INITIAL_ELEM_CAPACITY];
    private int[] nsMarks = new int[INITIAL_ELEM_CAPACITY];
    private int[] explicitMarks = new int[INITIAL_ELEM_CAPACITY];
    private int[] suppressedMarks = null;

    // Flat namespace-binding stack indexed by 0 .. nsCount - 1
    private int nsCount = 0;
    private String[] nsPrefixes = new String[INITIAL_NS_CAPACITY];
    private String[] nsUris = new String[INITIAL_NS_CAPACITY];

    // Flat explicit-namespace stack indexed by 0 .. explicitCount - 1
    private int explicitCount = 0;
    private String[] explicitPrefixes = new String[INITIAL_NS_CAPACITY];
    private String[] explicitUris = new String[INITIAL_NS_CAPACITY];

    // Lazy suppressed HTML5 namespace stack (allocated only on first HTML5 namespace suppression)
    private int suppressedCount = 0;
    private String[] suppressedPrefixes = null;
    private String[] suppressedUris = null;

    boolean isEmpty() {
        return depth == 0;
    }

    int depth() {
        return depth;
    }

    String currentQName() {
        return depth > 0 ? elemQNames[depth - 1] : null;
    }

    String currentPrefix() {
        return depth > 0 ? elemPrefixes[depth - 1] : "";
    }

    String currentLocalName() {
        return depth > 0 ? elemLocals[depth - 1] : "";
    }

    String currentUri() {
        return depth > 0 ? elemUris[depth - 1] : "";
    }

    boolean isCurrentElementInNoNamespace() {
        return depth == 0 || elemUris[depth - 1].isEmpty();
    }

    void setCurrentElementInheritNamespaces(boolean inherit) {
        if (depth > 0) {
            inheritNamespaces[depth - 1] = inherit;
        }
    }

    boolean isCurrentElementInheritNamespaces() {
        return depth == 0 || inheritNamespaces[depth - 1];
    }

    boolean hasActiveDefaultNamespace() {
        for (int i = nsCount - 1; i >= 0; i--) {
            if (nsPrefixes[i].isEmpty()) {
                return !nsUris[i].isEmpty();
            }
        }
        return false;
    }

    String generateInventedPrefix(String basePrefix, PendingAttributeList pendingAttributes) {
        String base = (basePrefix == null || basePrefix.isEmpty()) ? "ns" : basePrefix;
        int idx = 0;
        while (true) {
            String candidate = base + "_" + idx;
            boolean used = false;
            for (int i = nsCount - 1; i >= 0; i--) {
                if (nsPrefixes[i].equals(candidate)) {
                    used = true;
                    break;
                }
            }
            if (!used && pendingAttributes.containsKey("xmlns:" + candidate)) {
                used = true;
            }
            if (!used) {
                return candidate;
            }
            idx++;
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

    String getSuppressedHtml5Uri(String prefix) {
        if (suppressedCount == 0) {
            return null;
        }
        String p = prefix != null ? prefix : "";
        for (int i = suppressedCount - 1; i >= 0; i--) {
            if (suppressedPrefixes[i].equals(p)) {
                return suppressedUris[i];
            }
        }
        return null;
    }

    void promoteSuppressedPrefixForAttribute(String attrName, PendingAttributeList pendingAttributes) {
        if (suppressedCount == 0 || attrName == null) return;
        int colon = attrName.indexOf(':');
        if (colon <= 0) return;
        String prefix = attrName.substring(0, colon);
        if ("xml".equals(prefix)) return;
        String declKey = "xmlns:" + prefix;
        if (pendingAttributes.containsKey(declKey)) return;
        String emittedUri = getInScopeUri(prefix);
        if (emittedUri != null && !emittedUri.isEmpty()) return;
        String suppressedUri = getSuppressedHtml5Uri(prefix);
        if (suppressedUri != null && !suppressedUri.isEmpty()) {
            pendingAttributes.put(declKey, suppressedUri);
            putInCurrentNsScope(prefix, suppressedUri);
        }
    }

    void pushElement(String prefix, String localName, String uri) {
        if (depth == elemQNames.length) {
            growElementStack();
        }
        String p = prefix != null ? prefix : "";
        String l = localName != null ? localName : "";
        String u = uri != null ? uri : "";
        String qName = !p.isEmpty() ? p + ":" + l : l;
        int d = depth;
        elemQNames[d] = qName;
        elemPrefixes[d] = p;
        elemLocals[d] = l;
        elemUris[d] = u;
        inheritNamespaces[d] = true;
        nsMarks[d] = nsCount;
        explicitMarks[d] = explicitCount;
        if (suppressedMarks != null) {
            suppressedMarks[d] = suppressedCount;
        }
        depth = d + 1;
    }

    String popElement(String prefix, String localName) {
        if (depth == 0) {
            return prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName;
        }
        int top = --depth;
        String currentElem = elemQNames[top];
        elemQNames[top] = null;
        elemPrefixes[top] = null;
        elemLocals[top] = null;
        elemUris[top] = null;

        int oldNsCount = nsCount;
        nsCount = nsMarks[top];
        for (int i = nsCount; i < oldNsCount; i++) {
            nsPrefixes[i] = null;
            nsUris[i] = null;
        }

        int oldExplicitCount = explicitCount;
        explicitCount = explicitMarks[top];
        for (int i = explicitCount; i < oldExplicitCount; i++) {
            explicitPrefixes[i] = null;
            explicitUris[i] = null;
        }

        if (suppressedMarks != null) {
            int oldSupCount = suppressedCount;
            suppressedCount = suppressedMarks[top];
            for (int i = suppressedCount; i < oldSupCount; i++) {
                suppressedPrefixes[i] = null;
                suppressedUris[i] = null;
            }
        }
        return currentElem;
    }

    void declareNamespace(String p, String u, boolean undeclarePrefixes,
                          boolean normalizeHtml5, PendingAttributeList pendingAttributes) {
        if (!p.isEmpty() && u.isEmpty() && !undeclarePrefixes) {
            return;
        }
        if (normalizeHtml5 && HtmlSerializationSupport.isNormalizedHtml5Uri(u)) {
            if (!p.isEmpty() && depth > 0) {
                putInCurrentSuppressedHtml5(p, u);
            }
            return;
        }
        if (p.isEmpty() && u.isEmpty()) {
            boolean parentHasDefaultNs = false;
            int parentEnd = depth > 0 ? nsMarks[depth - 1] : nsCount;
            for (int i = parentEnd - 1; i >= 0; i--) {
                if (nsPrefixes[i].isEmpty()) {
                    if (!nsUris[i].isEmpty()) {
                        parentHasDefaultNs = true;
                    }
                    break;
                }
            }
            if (!parentHasDefaultNs) {
                return;
            }
        }

        if (p.isEmpty() && !u.isEmpty() && depth > 0
                && elemPrefixes[depth - 1].isEmpty() && elemUris[depth - 1].isEmpty()) {
            throw new DynamicError("XTDE0440", "Cannot add default namespace with non-empty URI to an element in no namespace");
        }

        String existingExplicit = getInCurrentExplicitNs(p);
        if (existingExplicit != null) {
            if (!existingExplicit.equals(u)) {
                throw new DynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u
                                + "' because prefix is already bound to '" + existingExplicit + "' on this element");
            }
            return;
        }
        if (depth > 0 && p.equals(elemPrefixes[depth - 1])) {
            int top = depth - 1;
            if (elemUris[top].isEmpty() && !u.isEmpty()) {
                elemUris[top] = u;
            } else if (!elemUris[top].isEmpty() && !u.equals(elemUris[top])) {
                String origUri = elemUris[top];
                String newPrefix = generateInventedPrefix(p, pendingAttributes);
                elemPrefixes[top] = newPrefix;
                elemQNames[top] = newPrefix + ":" + elemLocals[top];
                removeFromCurrentNsScope(p);
                putInCurrentNsScope(newPrefix, origUri);
                removeFromCurrentExplicitNs(p);
                putInCurrentExplicitNs(newPrefix, origUri);
                pendingAttributes.remove("xmlns:" + p);
                pendingAttributes.put("xmlns:" + newPrefix, origUri);
            }
        }

        putInCurrentExplicitNs(p, u);

        String existingCurrent = getInCurrentNsScope(p);
        if (existingCurrent != null) {
            if (!existingCurrent.equals(u)) {
                throw new DynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u
                                + "' because prefix is already bound to '" + existingCurrent + "' on this element");
            }
            return;
        }

        if (u.equals(getInScopeUri(p))) {
            return;
        }
        putInCurrentNsScope(p, u);
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        pendingAttributes.put(attrName, u);
    }

    void ensureElementNamespaceDeclared(PendingAttributeList pendingAttributes) {
        if (depth == 0) return;
        int top = depth - 1;
        String p = elemPrefixes[top];
        String u = elemUris[top];
        if (u == null || u.isEmpty()) return;
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        if (pendingAttributes.containsKey(attrName)) return;

        if (!u.equals(getInScopeUri(p))) {
            pendingAttributes.put(attrName, u);
            putInCurrentNsScope(p, u);
        }
    }

    void undeclareMissingNamespaces(Map<String, String> inScope, boolean undeclarePrefixes, PendingAttributeList pendingAttributes) {
        if (depth <= 1) return;
        int parentEnd = nsMarks[depth - 1];
        if (parentEnd == 0) return;

        Set<String> seen = parentEnd > 64 ? new HashSet<>() : null;
        int top = depth - 1;
        for (int i = parentEnd - 1; i >= 0; i--) {
            String p = nsPrefixes[i];
            if (seen != null) {
                if (!seen.add(p)) continue;
            } else {
                boolean shadowed = false;
                for (int j = parentEnd - 1; j > i; j--) {
                    if (nsPrefixes[j].equals(p)) {
                        shadowed = true;
                        break;
                    }
                }
                if (shadowed) continue;
            }
            String u = nsUris[i];
            if ("xml".equals(p) || u == null || u.isEmpty()) continue;
            if (!p.isEmpty() && !undeclarePrefixes) continue;
            if (p.isEmpty() && elemPrefixes[top].isEmpty() && !elemUris[top].isEmpty()) {
                continue;
            }
            if (inScope != null && inScope.containsKey(p) && !inScope.get(p).isEmpty()) continue;
            if (getInCurrentExplicitNs(p) != null) continue;
            putInCurrentNsScope(p, "");
            pendingAttributes.put(p.isEmpty() ? "xmlns" : "xmlns:" + p, "");
        }
    }

    boolean isSuppressIndentation(OutputProperties properties) {
        Set<String> suppress = properties.suppressIndentation();
        if (suppress == null || suppress.isEmpty()) {
            return false;
        }
        for (int i = depth - 1; i >= 0; i--) {
            if (suppress.contains(elemQNames[i]) || suppress.contains(elemLocals[i])) {
                return true;
            }
        }
        return false;
    }

    boolean isCdataSectionElement(OutputProperties properties) {
        if (depth == 0) return false;
        Set<String> cdataElements = properties.cdataSectionElements();
        if (cdataElements == null || cdataElements.isEmpty()) return false;
        int top = depth - 1;
        String currentElem = elemQNames[top];
        String currentLocal = elemLocals[top];
        String currentUri = elemUris[top];

        if (currentUri != null && !currentUri.isEmpty()) {
            return cdataElements.contains("Q{" + currentUri + "}" + currentLocal)
                    || (currentElem != null && currentElem.contains(":") && cdataElements.contains(currentElem));
        }
        return cdataElements.contains(currentLocal)
                || cdataElements.contains("Q{}" + currentLocal)
                || (currentElem != null && cdataElements.contains(currentElem));
    }

    private String getInCurrentNsScope(String p) {
        if (depth == 0) return null;
        int start = nsMarks[depth - 1];
        for (int i = nsCount - 1; i >= start; i--) {
            if (nsPrefixes[i].equals(p)) {
                return nsUris[i];
            }
        }
        return null;
    }

    private void putInCurrentNsScope(String p, String u) {
        if (depth == 0) return;
        int start = nsMarks[depth - 1];
        for (int i = nsCount - 1; i >= start; i--) {
            if (nsPrefixes[i].equals(p)) {
                nsUris[i] = u;
                return;
            }
        }
        if (nsCount == nsPrefixes.length) {
            int newCap = nsPrefixes.length << 1;
            nsPrefixes = Arrays.copyOf(nsPrefixes, newCap);
            nsUris = Arrays.copyOf(nsUris, newCap);
        }
        nsPrefixes[nsCount] = p;
        nsUris[nsCount] = u;
        nsCount++;
    }

    private void removeFromCurrentNsScope(String p) {
        if (depth == 0) return;
        int start = nsMarks[depth - 1];
        for (int i = nsCount - 1; i >= start; i--) {
            if (nsPrefixes[i].equals(p)) {
                int last = --nsCount;
                nsPrefixes[i] = nsPrefixes[last];
                nsUris[i] = nsUris[last];
                nsPrefixes[last] = null;
                nsUris[last] = null;
                return;
            }
        }
    }

    private String getInCurrentExplicitNs(String p) {
        if (depth == 0) return null;
        int start = explicitMarks[depth - 1];
        for (int i = explicitCount - 1; i >= start; i--) {
            if (explicitPrefixes[i].equals(p)) {
                return explicitUris[i];
            }
        }
        return null;
    }

    private void putInCurrentExplicitNs(String p, String u) {
        if (depth == 0) return;
        int start = explicitMarks[depth - 1];
        for (int i = explicitCount - 1; i >= start; i--) {
            if (explicitPrefixes[i].equals(p)) {
                explicitUris[i] = u;
                return;
            }
        }
        if (explicitCount == explicitPrefixes.length) {
            int newCap = explicitPrefixes.length << 1;
            explicitPrefixes = Arrays.copyOf(explicitPrefixes, newCap);
            explicitUris = Arrays.copyOf(explicitUris, newCap);
        }
        explicitPrefixes[explicitCount] = p;
        explicitUris[explicitCount] = u;
        explicitCount++;
    }

    private void removeFromCurrentExplicitNs(String p) {
        if (depth == 0) return;
        int start = explicitMarks[depth - 1];
        for (int i = explicitCount - 1; i >= start; i--) {
            if (explicitPrefixes[i].equals(p)) {
                int last = --explicitCount;
                explicitPrefixes[i] = explicitPrefixes[last];
                explicitUris[i] = explicitUris[last];
                explicitPrefixes[last] = null;
                explicitUris[last] = null;
                return;
            }
        }
    }

    private void putInCurrentSuppressedHtml5(String p, String u) {
        if (suppressedMarks == null) {
            suppressedMarks = new int[elemQNames.length];
            suppressedPrefixes = new String[INITIAL_NS_CAPACITY];
            suppressedUris = new String[INITIAL_NS_CAPACITY];
        }
        int start = suppressedMarks[depth - 1];
        for (int i = suppressedCount - 1; i >= start; i--) {
            if (suppressedPrefixes[i].equals(p)) {
                suppressedUris[i] = u;
                return;
            }
        }
        if (suppressedCount == suppressedPrefixes.length) {
            int newCap = suppressedPrefixes.length << 1;
            suppressedPrefixes = Arrays.copyOf(suppressedPrefixes, newCap);
            suppressedUris = Arrays.copyOf(suppressedUris, newCap);
        }
        suppressedPrefixes[suppressedCount] = p;
        suppressedUris[suppressedCount] = u;
        suppressedCount++;
    }

    private void growElementStack() {
        int newCap = elemQNames.length << 1;
        elemQNames = Arrays.copyOf(elemQNames, newCap);
        elemPrefixes = Arrays.copyOf(elemPrefixes, newCap);
        elemLocals = Arrays.copyOf(elemLocals, newCap);
        elemUris = Arrays.copyOf(elemUris, newCap);
        inheritNamespaces = Arrays.copyOf(inheritNamespaces, newCap);
        nsMarks = Arrays.copyOf(nsMarks, newCap);
        explicitMarks = Arrays.copyOf(explicitMarks, newCap);
        if (suppressedMarks != null) {
            suppressedMarks = Arrays.copyOf(suppressedMarks, newCap);
        }
    }
}

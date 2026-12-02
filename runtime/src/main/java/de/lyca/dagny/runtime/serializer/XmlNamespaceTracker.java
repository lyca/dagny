// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Tracks active element stacks, prefix-to-URI namespace scopes, and CDATA/indent checks
 * for a single {@link XmlSerializer} instance.
 */
final class XmlNamespaceTracker {
    final Deque<String> elementStack = new ArrayDeque<>();
    final Deque<String> elementPrefixStack = new ArrayDeque<>();
    final Deque<String> elementLocalNameStack = new ArrayDeque<>();
    final Deque<String> elementUriStack = new ArrayDeque<>();
    final Deque<Map<String, String>> nsScopeStack = new ArrayDeque<>();
    final Deque<Map<String, String>> explicitNsStack = new ArrayDeque<>();
    final Deque<Map<String, String>> suppressedHtml5NsStack = new ArrayDeque<>();
    final Deque<Boolean> inheritNamespacesStack = new ArrayDeque<>();

    boolean isCurrentElementInNoNamespace() {
        return elementUriStack.isEmpty() || elementUriStack.peek().isEmpty();
    }

    void setCurrentElementInheritNamespaces(boolean inherit) {
        if (!inheritNamespacesStack.isEmpty()) {
            inheritNamespacesStack.pop();
            inheritNamespacesStack.push(inherit);
        }
    }

    boolean isCurrentElementInheritNamespaces() {
        return inheritNamespacesStack.isEmpty() || Boolean.TRUE.equals(inheritNamespacesStack.peek());
    }

    boolean hasActiveDefaultNamespace() {
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey("")) {
                return !scope.get("").isEmpty();
            }
        }
        return false;
    }

    String generateInventedPrefix(String basePrefix, Map<String, String> pendingAttributes) {
        String base = (basePrefix == null || basePrefix.isEmpty()) ? "ns" : basePrefix;
        int i = 0;
        while (true) {
            String candidate = base + "_" + i;
            boolean used = false;
            for (Map<String, String> scope : nsScopeStack) {
                if (scope.containsKey(candidate)) {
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
            i++;
        }
    }

    String getInScopeUri(String prefix) {
        String p = prefix != null ? prefix : "";
        for (Map<String, String> scope : nsScopeStack) {
            if (scope.containsKey(p)) {
                return scope.get(p);
            }
        }
        return null;
    }

    String getSuppressedHtml5Uri(String prefix) {
        String p = prefix != null ? prefix : "";
        for (Map<String, String> scope : suppressedHtml5NsStack) {
            if (scope.containsKey(p)) {
                return scope.get(p);
            }
        }
        return null;
    }

    void promoteSuppressedPrefixForAttribute(String attrName, Map<String, String> pendingAttributes) {
        if (attrName == null) return;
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
            if (!nsScopeStack.isEmpty()) {
                nsScopeStack.peek().put(prefix, suppressedUri);
            }
        }
    }

    void pushElement(String prefix, String localName, String uri) {
        String p = prefix != null ? prefix : "";
        String l = localName != null ? localName : "";
        String u = uri != null ? uri : "";
        String qName = !p.isEmpty() ? p + ":" + l : l;
        elementStack.push(qName);
        elementPrefixStack.push(p);
        elementLocalNameStack.push(l);
        elementUriStack.push(u);
        nsScopeStack.push(new HashMap<>());
        explicitNsStack.push(new HashMap<>());
        suppressedHtml5NsStack.push(new HashMap<>());
        inheritNamespacesStack.push(Boolean.TRUE);
    }

    String popElement(String prefix, String localName) {
        if (!nsScopeStack.isEmpty()) nsScopeStack.pop();
        if (!explicitNsStack.isEmpty()) explicitNsStack.pop();
        if (!suppressedHtml5NsStack.isEmpty()) suppressedHtml5NsStack.pop();
        if (!inheritNamespacesStack.isEmpty()) inheritNamespacesStack.pop();
        String currentElem = !elementStack.isEmpty() ? elementStack.pop()
                : (prefix != null && !prefix.isEmpty() ? prefix + ":" + localName : localName);
        if (!elementPrefixStack.isEmpty()) {
            elementPrefixStack.pop();
            elementUriStack.pop();
        }
        if (!elementLocalNameStack.isEmpty()) elementLocalNameStack.pop();
        return currentElem;
    }

    void declareNamespace(String p, String u, boolean undeclarePrefixes,
                          boolean normalizeHtml5, Map<String, String> pendingAttributes) {
        if (!p.isEmpty() && u.isEmpty() && !undeclarePrefixes) {
            return;
        }
        if (normalizeHtml5 && HtmlSerializationSupport.isNormalizedHtml5Uri(u)) {
            if (!p.isEmpty()) {
                Map<String, String> suppressed = suppressedHtml5NsStack.peek();
                if (suppressed != null) {
                    suppressed.put(p, u);
                }
            }
            return;
        }
        if (p.isEmpty() && u.isEmpty()) {
            boolean parentHasDefaultNs = false;
            var it = nsScopeStack.iterator();
            if (it.hasNext()) it.next();
            while (it.hasNext()) {
                Map<String, String> parentScope = it.next();
                if (parentScope.containsKey("")) {
                    if (!parentScope.get("").isEmpty()) {
                        parentHasDefaultNs = true;
                    }
                    break;
                }
            }
            if (!parentHasDefaultNs) {
                return;
            }
        }

        if (p.isEmpty() && !u.isEmpty() && !elementPrefixStack.isEmpty()
                && elementPrefixStack.peek().isEmpty() && !elementUriStack.isEmpty() && elementUriStack.peek().isEmpty()) {
            throw new XsltDynamicError("XTDE0440", "Cannot add default namespace with non-empty URI to an element in no namespace");
        }

        Map<String, String> currentScope = nsScopeStack.peek();
        Map<String, String> explicitNs = explicitNsStack.peek();
        if (explicitNs != null && explicitNs.containsKey(p)) {
            String existingUri = explicitNs.get(p);
            if (!existingUri.equals(u)) {
                throw new XsltDynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u
                                + "' because prefix is already bound to '" + existingUri + "' on this element");
            }
            return;
        }
        if (!elementPrefixStack.isEmpty() && p.equals(elementPrefixStack.peek())) {
            if (!elementUriStack.isEmpty() && elementUriStack.peek().isEmpty() && !u.isEmpty()) {
                elementUriStack.pop();
                elementUriStack.push(u);
            } else if (!elementUriStack.isEmpty() && !elementUriStack.peek().isEmpty() && !u.equals(elementUriStack.peek())) {
                String origUri = elementUriStack.peek();
                String newPrefix = generateInventedPrefix(p, pendingAttributes);
                elementPrefixStack.pop();
                elementPrefixStack.push(newPrefix);
                String local = !elementLocalNameStack.isEmpty() ? elementLocalNameStack.peek() : "";
                elementStack.pop();
                elementStack.push(newPrefix + ":" + local);
                if (currentScope != null) {
                    currentScope.remove(p);
                    currentScope.put(newPrefix, origUri);
                }
                if (explicitNs != null) {
                    explicitNs.remove(p);
                    explicitNs.put(newPrefix, origUri);
                }
                pendingAttributes.remove("xmlns:" + p);
                pendingAttributes.put("xmlns:" + newPrefix, origUri);
            }
        }

        if (explicitNs != null) {
            explicitNs.put(p, u);
        }

        if (currentScope != null && currentScope.containsKey(p)) {
            String existingUri = currentScope.get(p);
            if (!existingUri.equals(u)) {
                throw new XsltDynamicError("XTDE0430",
                        "Cannot add namespace with prefix '" + p + "' and URI '" + u
                                + "' because prefix is already bound to '" + existingUri + "' on this element");
            }
            return;
        }

        for (Map<String, String> scope : nsScopeStack) {
            if (u.equals(scope.get(p))) return;
            if (scope.containsKey(p)) break;
        }
        if (currentScope != null) {
            currentScope.put(p, u);
        }
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        pendingAttributes.put(attrName, u);
    }

    void ensureElementNamespaceDeclared(Map<String, String> pendingAttributes) {
        if (elementPrefixStack.isEmpty() || elementUriStack.isEmpty()) return;
        String p = elementPrefixStack.peek();
        String u = elementUriStack.peek();
        if (u == null || u.isEmpty()) return;
        String attrName = p.isEmpty() ? "xmlns" : "xmlns:" + p;
        if (pendingAttributes.containsKey(attrName)) return;

        boolean alreadyInScope = false;
        for (Map<String, String> scope : nsScopeStack) {
            if (u.equals(scope.get(p))) {
                alreadyInScope = true;
                break;
            }
            if (scope.containsKey(p)) {
                break;
            }
        }
        if (!alreadyInScope) {
            pendingAttributes.put(attrName, u);
            Map<String, String> currentScope = nsScopeStack.peek();
            if (currentScope != null) {
                currentScope.put(p, u);
            }
        }
    }

    void undeclareMissingNamespaces(Map<String, String> inScope, boolean undeclarePrefixes, Map<String, String> pendingAttributes) {
        if (nsScopeStack.size() <= 1) return;
        Map<String, String> parentActive = new HashMap<>();
        var it = nsScopeStack.iterator();
        it.next();
        while (it.hasNext()) {
            for (var e : it.next().entrySet()) parentActive.putIfAbsent(e.getKey(), e.getValue());
        }
        Map<String, String> cur = nsScopeStack.peek();
        Map<String, String> exp = explicitNsStack.peek();
        for (var e : parentActive.entrySet()) {
            String p = e.getKey(), u = e.getValue();
            if ("xml".equals(p) || u == null || u.isEmpty()) continue;
            if (!p.isEmpty() && !undeclarePrefixes) continue;
            if (p.isEmpty() && !elementPrefixStack.isEmpty() && elementPrefixStack.peek().isEmpty()
                    && !elementUriStack.isEmpty() && !elementUriStack.peek().isEmpty()) {
                continue;
            }
            if (inScope != null && inScope.containsKey(p) && !inScope.get(p).isEmpty()) continue;
            if (exp != null && exp.containsKey(p)) continue;
            if (cur != null) cur.put(p, "");
            pendingAttributes.put(p.isEmpty() ? "xmlns" : "xmlns:" + p, "");
        }
    }

    boolean isSuppressIndentation(OutputProperties properties) {
        if (properties.suppressIndentation() == null || properties.suppressIndentation().isEmpty()) {
            return false;
        }
        for (String elem : elementStack) {
            if (properties.suppressIndentation().contains(elem)) return true;
            String local = elem != null && elem.contains(":") ? elem.substring(elem.indexOf(':') + 1) : elem;
            if (properties.suppressIndentation().contains(local)) return true;
        }
        return false;
    }

    boolean isCdataSectionElement(OutputProperties properties) {
        if (elementStack.isEmpty()) return false;
        Set<String> cdataElements = properties.cdataSectionElements();
        if (cdataElements == null || cdataElements.isEmpty()) return false;
        String currentElem = elementStack.peek();
        String currentLocal = !elementLocalNameStack.isEmpty() ? elementLocalNameStack.peek() : "";
        String currentUri = !elementUriStack.isEmpty() ? elementUriStack.peek() : "";

        if (currentUri != null && !currentUri.isEmpty()) {
            return cdataElements.contains("Q{" + currentUri + "}" + currentLocal)
                    || (currentElem != null && currentElem.contains(":") && cdataElements.contains(currentElem));
        }
        return cdataElements.contains(currentLocal)
                || cdataElements.contains("Q{}" + currentLocal)
                || (currentElem != null && cdataElements.contains(currentElem));
    }
}

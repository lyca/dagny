// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Iterative, allocation-free-on-common-path implementation of F&amp;O 3.1 §15.3.1
 * {@code fn:deep-equal} node comparison.
 */
final class NodeDeepEqual {

    private static final int LINEAR_ATTR_LIMIT = 8;

    private record ExpandedName(String uri, String localName) {}

    private NodeDeepEqual() {}

    static boolean nodeDeepEqual(NodeStore s1, int n1, NodeStore s2, int n2, Collation collation) {
        if (s1 == s2 && n1 == n2) return true;
        byte k1 = s1.getNodeKind(n1);
        if (k1 != s2.getNodeKind(n2)) return false;
        boolean samePool = s1.getNamePool() == s2.getNamePool();
        return switch (k1) {
            case NodeKind.DOCUMENT -> subtreeDeepEqual(s1, n1, s2, n2, collation, samePool, false);
            case NodeKind.ELEMENT -> subtreeDeepEqual(s1, n1, s2, n2, collation, samePool, true);
            case NodeKind.TEXT, NodeKind.COMMENT -> valuesEqual(s1, n1, s2, n2, collation);
            case NodeKind.ATTRIBUTE -> sameExpandedName(s1, n1, s2, n2, samePool)
                    && valuesEqual(s1, n1, s2, n2, collation);
            case NodeKind.PROCESSING_INSTRUCTION -> sameLocalName(s1, n1, s2, n2, samePool)
                    && valuesEqual(s1, n1, s2, n2, collation);
            case NodeKind.NAMESPACE -> Objects.toString(s1.getLocalName(n1), "")
                    .equals(Objects.toString(s2.getLocalName(n2), ""))
                    && valuesEqual(s1, n1, s2, n2, collation);
            default -> valuesEqual(s1, n1, s2, n2, collation);
        };
    }

    private static boolean subtreeDeepEqual(
            NodeStore s1, int root1, NodeStore s2, int root2,
            Collation collation, boolean samePool, boolean checkRootElement) {
        if (checkRootElement && (!sameExpandedName(s1, root1, s2, root2, samePool)
                || !attributesDeepEqual(s1, root1, s2, root2, collation, samePool))) {
            return false;
        }
        int c1 = nextSignificantChild(s1, s1.getFirstChild(root1));
        int c2 = nextSignificantChild(s2, s2.getFirstChild(root2));
        if (c1 == NodeStore.NULL_NODE || c2 == NodeStore.NULL_NODE) return c1 == c2;

        int[] stack = null;
        int top = 0;
        while (true) {
            byte k1 = s1.getNodeKind(c1);
            if (k1 != s2.getNodeKind(c2)) return false;
            if (k1 == NodeKind.TEXT) {
                if (!valuesEqual(s1, c1, s2, c2, collation)) return false;
            } else {
                if (!sameExpandedName(s1, c1, s2, c2, samePool)
                        || !attributesDeepEqual(s1, c1, s2, c2, collation, samePool)) {
                    return false;
                }
                int gc1 = nextSignificantChild(s1, s1.getFirstChild(c1));
                int gc2 = nextSignificantChild(s2, s2.getFirstChild(c2));
                if (gc1 != NodeStore.NULL_NODE || gc2 != NodeStore.NULL_NODE) {
                    if (gc1 == NodeStore.NULL_NODE || gc2 == NodeStore.NULL_NODE) return false;
                    int next1 = nextSignificantChild(s1, s1.getNextSibling(c1));
                    int next2 = nextSignificantChild(s2, s2.getNextSibling(c2));
                    if (next1 != NodeStore.NULL_NODE || next2 != NodeStore.NULL_NODE) {
                        if (next1 == NodeStore.NULL_NODE || next2 == NodeStore.NULL_NODE) return false;
                        if (stack == null) {
                            stack = new int[32];
                        } else if (top + 2 > stack.length) {
                            stack = Arrays.copyOf(stack, stack.length * 2);
                        }
                        stack[top++] = next1;
                        stack[top++] = next2;
                    }
                    c1 = gc1;
                    c2 = gc2;
                    continue;
                }
            }

            c1 = nextSignificantChild(s1, s1.getNextSibling(c1));
            c2 = nextSignificantChild(s2, s2.getNextSibling(c2));
            if (c1 != NodeStore.NULL_NODE && c2 != NodeStore.NULL_NODE) continue;
            if (c1 != c2) return false;
            if (top == 0) return true;
            c2 = stack[--top];
            c1 = stack[--top];
        }
    }

    private static boolean attributesDeepEqual(
            NodeStore s1, int e1, NodeStore s2, int e2, Collation collation, boolean samePool) {
        int first1 = s1.getFirstAttribute(e1);
        int first2 = s2.getFirstAttribute(e2);
        if (first1 == NodeStore.NULL_NODE) return first2 == NodeStore.NULL_NODE;
        if (first2 == NodeStore.NULL_NODE) return false;

        int next1 = s1.getNextAttribute(first1);
        int next2 = s2.getNextAttribute(first2);
        if (next1 == NodeStore.NULL_NODE && next2 == NodeStore.NULL_NODE) {
            return sameExpandedName(s1, first1, s2, first2, samePool)
                    && valuesEqual(s1, first1, s2, first2, collation);
        }
        if (next1 == NodeStore.NULL_NODE || next2 == NodeStore.NULL_NODE) return false;

        int count1 = 2;
        for (int a = s1.getNextAttribute(next1); a != NodeStore.NULL_NODE; a = s1.getNextAttribute(a)) count1++;
        int count2 = 2;
        for (int a = s2.getNextAttribute(next2); a != NodeStore.NULL_NODE; a = s2.getNextAttribute(a)) count2++;
        if (count1 != count2) return false;

        return count1 <= LINEAR_ATTR_LIMIT
                ? attributesLinearEqual(s1, first1, s2, first2, collation, samePool)
                : attributesMapEqual(s1, first1, s2, first2, count1, collation, samePool);
    }

    private static boolean attributesLinearEqual(
            NodeStore s1, int first1, NodeStore s2, int first2, Collation collation, boolean samePool) {
        int matchedMask = 0;
        for (int a1 = first1; a1 != NodeStore.NULL_NODE; a1 = s1.getNextAttribute(a1)) {
            boolean found = false;
            int idx2 = 0;
            for (int a2 = first2; a2 != NodeStore.NULL_NODE; a2 = s2.getNextAttribute(a2), idx2++) {
                int bit = 1 << idx2;
                if ((matchedMask & bit) == 0 && sameExpandedName(s1, a1, s2, a2, samePool)) {
                    if (!valuesEqual(s1, a1, s2, a2, collation)) return false;
                    matchedMask |= bit;
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private static boolean attributesMapEqual(
            NodeStore s1, int first1, NodeStore s2, int first2, int count, Collation collation, boolean samePool) {
        Map<Object, Integer> attrs2 = HashMap.newHashMap(count);
        for (int a2 = first2; a2 != NodeStore.NULL_NODE; a2 = s2.getNextAttribute(a2)) {
            attrs2.put(attributeKey(s2, a2, samePool), a2);
        }
        if (attrs2.size() != count) return false;
        for (int a1 = first1; a1 != NodeStore.NULL_NODE; a1 = s1.getNextAttribute(a1)) {
            Integer a2 = attrs2.remove(attributeKey(s1, a1, samePool));
            if (a2 == null || !valuesEqual(s1, a1, s2, a2, collation)) return false;
        }
        return true;
    }

    private static Object attributeKey(NodeStore store, int attrId, boolean samePool) {
        NamePool.QNameEntry entry = store.getNamePool().getEntry(store.getNameCode(attrId));
        if (samePool) {
            return entry != null ? (((long) entry.uriCode()) << 32) | (entry.localNameCode() & 0xFFFF_FFFFL) : -1L;
        }
        return entry != null
                ? new ExpandedName(Objects.toString(entry.uri(), ""), Objects.toString(entry.localName(), ""))
                : new ExpandedName("", "");
    }

    private static boolean sameExpandedName(NodeStore s1, int n1, NodeStore s2, int n2, boolean samePool) {
        int c1 = s1.getNameCode(n1);
        int c2 = s2.getNameCode(n2);
        if (samePool && c1 == c2) return true;
        if (c1 == NamePool.NULL_NAME || c2 == NamePool.NULL_NAME) return c1 == c2;
        NamePool.QNameEntry e1 = s1.getNamePool().getEntry(c1);
        NamePool.QNameEntry e2 = s2.getNamePool().getEntry(c2);
        if (e1 == null || e2 == null) return e1 == e2;
        return samePool
                ? e1.localNameCode() == e2.localNameCode() && e1.uriCode() == e2.uriCode()
                : Objects.equals(e1.localName(), e2.localName())
                        && Objects.toString(e1.uri(), "").equals(Objects.toString(e2.uri(), ""));
    }

    private static boolean sameLocalName(NodeStore s1, int n1, NodeStore s2, int n2, boolean samePool) {
        if (samePool) {
            return s1.getNameCode(n1) == s2.getNameCode(n2) || s1.getLocalNameCode(n1) == s2.getLocalNameCode(n2);
        }
        return Objects.equals(s1.getLocalName(n1), s2.getLocalName(n2));
    }

    private static boolean valuesEqual(NodeStore s1, int n1, NodeStore s2, int n2, Collation collation) {
        CharSequence v1 = Objects.requireNonNullElse(s1.getRawValue(n1), "");
        CharSequence v2 = Objects.requireNonNullElse(s2.getRawValue(n2), "");
        if (collation != CodepointCollation.INSTANCE) return collation.equals(v1.toString(), v2.toString());
        int len = v1.length();
        if (len != v2.length()) return false;
        for (int i = 0; i < len; i++) {
            if (v1.charAt(i) != v2.charAt(i)) return false;
        }
        return true;
    }

    private static int nextSignificantChild(NodeStore s, int c) {
        while (c != NodeStore.NULL_NODE) {
            byte k = s.getNodeKind(c);
            if (k == NodeKind.ELEMENT) return c;
            if (k == NodeKind.TEXT) {
                CharSequence raw = s.getRawValue(c);
                if (raw != null && raw.length() > 0) return c;
            }
            c = s.getNextSibling(c);
        }
        return NodeStore.NULL_NODE;
    }
}

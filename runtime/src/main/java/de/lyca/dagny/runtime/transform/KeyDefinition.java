// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Common runtime interface for XSLT key definitions (xsl:key).
 */
public interface KeyDefinition {

    /**
     * The name of the key (EQName or QName string).
     */
    String name();

    /**
     * The pattern against which nodes are matched.
     */
    String match();

    /**
     * The expression or sequence constructor producing the key values.
     */
    String use();

    /**
     * Whether the key values are composite (composite="yes").
     */
    boolean composite();

    /**
     * The collation URI used for string key comparisons, or null for default.
     */
    String collation();

    /**
     * Whether the key uses a sequence constructor rather than a use attribute.
     */
    boolean hasSequenceConstructor();

    default boolean matches(NodeStore store, int node, Controller ctrl) {
        return false;
    }

    default Sequence evaluateUse(NodeStore store, int node, Controller ctrl) {
        return Sequence.empty();
    }

    /**
     * Exact {@link NodeKind} matched by this key's match pattern, or {@link NodeKind#ANY}
     * when multiple node kinds may match or static metadata is unavailable.
     */
    default byte targetNodeKind() {
        return NodeKind.ANY;
    }

    /**
     * Exact namespace URI (empty string for no namespace) required on matched element/attribute nodes,
     * or {@code null} when not restricted to a single expanded name.
     */
    default String targetNameUri() {
        return null;
    }

    /**
     * Exact local name required on matched element/attribute nodes,
     * or {@code null} when not restricted to a single expanded name.
     */
    default String targetLocalName() {
        return null;
    }

    /**
     * Returns {@code true} iff this key's match pattern is strictly equivalent to matching
     * {@link #targetNodeKind()} with expanded name {@code (targetNameUri(), targetLocalName())}
     * without predicates, ancestor/parent path steps, or type checks.
     */
    default boolean isSimpleNameMatch() {
        return false;
    }

    /**
     * Namespace URI (empty string for no namespace) of the attribute if {@code use} is a simple
     * unpredicated attribute step (e.g. {@code @sku} or {@code @xml:id}), or {@code null} otherwise.
     */
    default String simpleUseAttributeUri() {
        return null;
    }

    /**
     * Local name of the attribute if {@code use} is a simple unpredicated attribute step,
     * or {@code null} otherwise.
     */
    default String simpleUseAttributeLocalName() {
        return null;
    }

    /**
     * Resolves the pre-compiled match pattern index on {@code compiled}, or {@code -1} if unavailable.
     */
    default int resolveCompiledPatternIndex(CompiledStylesheet compiled) {
        return -1;
    }

    /**
     * Resolves the pre-compiled {@code use} XPath index on {@code compiled}, or {@code -1} if unavailable.
     */
    default int resolveCompiledUseXPathIndex(CompiledStylesheet compiled) {
        return -1;
    }

    /**
     * Resolves the pre-compiled sequence-constructor body index on {@code compiled}, or {@code -1} if unavailable.
     */
    default int resolveCompiledUseBodyIndex(CompiledStylesheet compiled) {
        return -1;
    }

    /**
     * Returns {@code true} if this key's match pattern may match namespace nodes.
     */
    default boolean mayMatchNamespaceNode() {
        String m = match();
        if (m == null) {
            return false;
        }
        return m.contains("namespace") || containsStandaloneDotOutsidePredicates(m);
    }

    private static boolean containsStandaloneDotOutsidePredicates(String m) {
        int bracketDepth = 0;
        char quote = 0;
        int len = m.length();
        for (int i = 0; i < len; i++) {
            char c = m.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '[') {
                bracketDepth++;
            } else if (c == ']' && bracketDepth > 0) {
                bracketDepth--;
            } else if (c == '.' && bracketDepth == 0) {
                char prev = i > 0 ? m.charAt(i - 1) : 0;
                char next = i + 1 < len ? m.charAt(i + 1) : 0;
                boolean prevBoundary = prev == 0 || (!Character.isLetterOrDigit(prev) && prev != '.' && prev != '_' && prev != '-' && prev != ':');
                boolean nextBoundary = next == 0 || (!Character.isLetterOrDigit(next) && next != '.' && next != '_' && next != '-' && next != ':');
                if (prevBoundary && nextBoundary) {
                    return true;
                }
            }
        }
        return false;
    }
}

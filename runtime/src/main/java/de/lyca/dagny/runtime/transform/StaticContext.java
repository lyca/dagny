// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.Map;

/**
 * Immutable static context representing stylesheet-level static properties.
 *
 * @param baseUri                   The static base URI of the stylesheet.
 * @param defaultCollation          The default collation URI.
 * @param defaultElementNamespace   The default namespace for elements and types.
 * @param defaultFunctionNamespace  The default namespace for XPath functions.
 * @param namespaces                In-scope statically declared namespaces (prefix to URI).
 * @param backwardsCompatible       Whether backwards-compatible processing is enabled.
 */
public record StaticContext(
        String baseUri,
        String defaultCollation,
        String defaultElementNamespace,
        String defaultFunctionNamespace,
        Map<String, String> namespaces,
        boolean backwardsCompatible
) {
    public StaticContext {
        namespaces = namespaces != null ? Map.copyOf(namespaces) : Map.of();
    }

    public StaticContext(String baseUri, Map<String, String> namespaces) {
        this(baseUri, null, null, null, namespaces, false);
    }

    public static StaticContext empty() {
        return new StaticContext(null, null, null, null, Map.of(), false);
    }
}

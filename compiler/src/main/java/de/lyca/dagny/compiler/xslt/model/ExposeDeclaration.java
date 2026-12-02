// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:expose>} declaration in an {@code <xsl:package>}.
 *
 * @param component  The component type: "template", "function", "variable", "attribute-set", "mode", or "*".
 * @param names      The list of name patterns or QNames.
 * @param visibility The declared visibility: "public", "private", "final", or "abstract".
 */
public record ExposeDeclaration(
        String component,
        List<String> names,
        String visibility
) {}

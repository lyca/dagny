// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ValueOfInstruction(
        String select,
        XPathNode selectAst,
        boolean disableOutputEscaping,
        String separator,
        List<XsltInstruction> body,
        String defaultCollation,
        String baseUri,
        Boolean backwardsCompatible,
        AttributeValueTemplate separatorTemplate
) implements XsltInstruction {

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator, List<XsltInstruction> body, String defaultCollation, String baseUri, Boolean backwardsCompatible) {
        this(select, selectAst, disableOutputEscaping, separator, body, defaultCollation, baseUri, backwardsCompatible, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator, List<XsltInstruction> body, String defaultCollation, String baseUri) {
        this(select, selectAst, disableOutputEscaping, separator, body, defaultCollation, baseUri, null, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator, List<XsltInstruction> body, String defaultCollation) {
        this(select, selectAst, disableOutputEscaping, separator, body, defaultCollation, null, null, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator, List<XsltInstruction> body) {
        this(select, selectAst, disableOutputEscaping, separator, body, null, null, null, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping, String separator) {
        this(select, selectAst, disableOutputEscaping, separator, List.of(), null, null, null, null);
    }

    public ValueOfInstruction(String select, XPathNode selectAst, boolean disableOutputEscaping) {
        this(select, selectAst, disableOutputEscaping, " ", List.of(), null, null, null, null);
    }
}

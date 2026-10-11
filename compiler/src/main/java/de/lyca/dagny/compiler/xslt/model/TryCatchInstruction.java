package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

/**
 * Represents an {@code <xsl:try>} instruction in XSLT 3.0.
 */
public record TryCatchInstruction(
        String select,
        XPathNode selectAst,
        String rollbackOutput,
        List<XsltInstruction> tryBody,
        List<CatchClause> catchClauses
) implements XsltInstruction {

    public TryCatchInstruction(String select, String rollbackOutput, List<XsltInstruction> tryBody, List<CatchClause> catchClauses) {
        this(select, null, rollbackOutput, tryBody, catchClauses);
    }

    public record CatchClause(
            String errors,
            String select,
            XPathNode selectAst,
            List<XsltInstruction> body
    ) {
        public CatchClause(String errors, String select, List<XsltInstruction> body) {
            this(errors, select, null, body);
        }
    }
}

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:try>} instruction in XSLT 3.0.
 */
public record TryCatchInstruction(
        String select,
        String rollbackOutput,
        List<XsltInstruction> tryBody,
        List<CatchClause> catchClauses
) implements XsltInstruction {

    public record CatchClause(
            String errors,
            String select,
            List<XsltInstruction> body
    ) {
    }
}

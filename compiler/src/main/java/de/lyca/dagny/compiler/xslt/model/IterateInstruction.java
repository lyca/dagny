package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:iterate>} instruction in XSLT 3.0.
 */
public record IterateInstruction(
        String select,
        List<ParamInstruction> params,
        List<XsltInstruction> body,
        OnCompletionInstruction onCompletion
) implements XsltInstruction {
}

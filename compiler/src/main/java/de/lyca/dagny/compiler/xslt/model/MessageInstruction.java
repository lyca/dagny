package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:message>} instruction in XSLT 3.0.
 */
public record MessageInstruction(
        String select,
        String terminateAvt,
        String errorCodeAvt,
        List<XsltInstruction> body
) implements XsltInstruction {
}

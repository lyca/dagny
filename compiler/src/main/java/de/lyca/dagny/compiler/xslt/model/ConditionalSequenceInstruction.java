package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents a sequence constructor containing conditional instructions ({@code xsl:on-empty} / {@code xsl:on-non-empty}).
 */
public record ConditionalSequenceInstruction(
        List<XsltInstruction> instructions
) implements XsltInstruction {
}

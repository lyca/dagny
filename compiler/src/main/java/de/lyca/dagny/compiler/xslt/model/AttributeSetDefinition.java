package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

/**
 * Represents an {@code <xsl:attribute-set>} definition.
 */
public record AttributeSetDefinition(
        String name,
        List<String> useAttributeSets,
        List<AttributeInstruction> attributes,
        int importPrecedence
) {
    public AttributeSetDefinition(String name, List<String> useAttributeSets, List<AttributeInstruction> attributes) {
        this(name, useAttributeSets, attributes, 0);
    }
}

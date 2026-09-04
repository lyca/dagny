package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

public record LiteralResultElement(
        String prefix,
        String localName,
        String uri,
        Map<String, AttributeValueTemplate> attributes,
        List<XsltInstruction> children
) implements XsltInstruction {
}

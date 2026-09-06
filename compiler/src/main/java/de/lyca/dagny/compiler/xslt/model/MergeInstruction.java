package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record MergeInstruction(
        List<MergeSourceDefinition> sources,
        List<XsltInstruction> actionChildren,
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
}

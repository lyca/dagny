package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record FallbackInstruction(List<XsltInstruction> instructions) implements XsltInstruction {
}

package de.lyca.dagny.compiler.xslt.model;

public record LiteralText(String text, boolean preserve) implements XsltInstruction {
    public LiteralText(String text) {
        this(text, false);
    }
}

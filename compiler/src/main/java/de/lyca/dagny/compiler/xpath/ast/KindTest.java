package de.lyca.dagny.compiler.xpath.ast;

public record KindTest(byte kind, String name, String typeName) implements NodeTest {
    public KindTest(byte kind) {
        this(kind, null, null);
    }
}

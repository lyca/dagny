package de.lyca.dagny.compiler.xpath.ast;

public record KindTest(byte kind, String name, String typeName, KindTest elementTest) implements NodeTest {
    public KindTest(byte kind) {
        this(kind, null, null, null);
    }

    public KindTest(byte kind, String name, String typeName) {
        this(kind, name, typeName, null);
    }

    public KindTest(byte kind, KindTest elementTest) {
        this(kind,
                elementTest != null ? elementTest.name() : null,
                elementTest != null ? elementTest.typeName() : null,
                elementTest);
    }
}

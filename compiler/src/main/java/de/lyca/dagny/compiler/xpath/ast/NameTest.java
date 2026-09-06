package de.lyca.dagny.compiler.xpath.ast;

public record NameTest(String prefix, String localName, String uri) implements NodeTest {
    public NameTest(String prefix, String localName) {
        this(prefix, localName, null);
    }
}

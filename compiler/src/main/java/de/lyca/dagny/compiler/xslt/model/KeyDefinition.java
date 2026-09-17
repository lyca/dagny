package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

public record KeyDefinition(
        String name,
        String match,
        XPathNode matchAst,
        String use,
        XPathNode useAst,
        boolean composite,
        String collation,
        boolean hasSequenceConstructor
) {
    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst, boolean composite, String collation) {
        this(name, match, matchAst, use, useAst, composite, collation, false);
    }

    public KeyDefinition(String name, String match, XPathNode matchAst, String use, XPathNode useAst) {
        this(name, match, matchAst, use, useAst, false, null, false);
    }
}

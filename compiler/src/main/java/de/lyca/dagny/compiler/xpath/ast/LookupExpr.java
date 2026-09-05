package de.lyca.dagny.compiler.xpath.ast;

public record LookupExpr(XPathNode target, XPathNode keySpecifier) implements XPathNode {
}

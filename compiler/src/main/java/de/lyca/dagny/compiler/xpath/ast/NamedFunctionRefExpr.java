package de.lyca.dagny.compiler.xpath.ast;

/**
 * Represents a named function reference: {@code fn:concat#2}, {@code math:sqrt#1}.
 */
public record NamedFunctionRefExpr(String functionName, int arity) implements XPathNode {
}

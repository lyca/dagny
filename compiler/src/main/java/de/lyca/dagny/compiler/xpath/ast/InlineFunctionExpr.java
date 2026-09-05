package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

/**
 * Represents an inline/anonymous function expression: {@code function($x, $y) { $x + $y }}.
 */
public record InlineFunctionExpr(List<String> paramNames, XPathNode body) implements XPathNode {
}

package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

/**
 * Represents a dynamic function call: {@code $fn(arg1, arg2)} or {@code (expr)(arg1, arg2)}.
 */
public record DynamicFunctionCallExpr(XPathNode functionExpr, List<XPathNode> arguments) implements XPathNode {
}

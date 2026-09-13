package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.type.SequenceType;
import java.util.List;

/**
 * Represents an inline/anonymous function expression: {@code function($x as xs:integer, $y) as xs:integer { $x + $y }}.
 */
public record InlineFunctionExpr(
        List<String> paramNames,
        List<SequenceType> paramTypes,
        SequenceType returnType,
        XPathNode body
) implements XPathNode {

    public InlineFunctionExpr(List<String> paramNames, XPathNode body) {
        this(paramNames, null, null, body);
    }
}

package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record PathExpr(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps) implements XPathNode {
    public PathExpr {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    public PathExpr(boolean isAbsolute, List<StepExpr> steps) {
        this(isAbsolute, null, steps);
    }
}

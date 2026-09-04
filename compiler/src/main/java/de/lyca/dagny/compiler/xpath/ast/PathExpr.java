package de.lyca.dagny.compiler.xpath.ast;

import java.util.List;

public record PathExpr(boolean isAbsolute, List<StepExpr> steps) implements XPathNode {
    public PathExpr {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}

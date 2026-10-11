package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.List;

public record AccumulatorDefinition(
        String name,
        String qnameKey,
        String asType,
        SequenceType asSequenceType,
        String initialValue,
        XPathNode initialValueAst,
        boolean streamable,
        List<AccumulatorRule> rules,
        int importPrecedence
) implements de.lyca.dagny.runtime.transform.AccumulatorDefinition {
    public AccumulatorDefinition {
        rules = rules != null ? List.copyOf(rules) : List.of();
    }

    public AccumulatorDefinition(
            String name,
            String qnameKey,
            String asType,
            SequenceType asSequenceType,
            String initialValue,
            XPathNode initialValueAst,
            boolean streamable,
            List<AccumulatorRule> rules
    ) {
        this(name, qnameKey, asType, asSequenceType, initialValue, initialValueAst, streamable, rules, 0);
    }
}

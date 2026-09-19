package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;

import java.util.List;

public record ForEachGroupInstruction(
        String select,
        XPathNode selectAst,
        String groupBy,
        XPathNode groupByAst,
        String groupAdjacent,
        XPathNode groupAdjacentAst,
        String groupStartingWith,
        String groupEndingWith,
        String bindGroup,
        String bindGroupingKey,
        String collation,
        String defaultCollation,
        List<SortInstruction> sorts,
        List<XsltInstruction> body
) implements XsltInstruction {

    public ForEachGroupInstruction(
            String select,
            XPathNode selectAst,
            String groupBy,
            XPathNode groupByAst,
            String groupAdjacent,
            XPathNode groupAdjacentAst,
            String groupStartingWith,
            String groupEndingWith,
            String bindGroup,
            String bindGroupingKey,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, groupEndingWith, bindGroup, bindGroupingKey, null, null, sorts, body);
    }

    public ForEachGroupInstruction(
            String select,
            XPathNode selectAst,
            String groupBy,
            XPathNode groupByAst,
            String groupAdjacent,
            XPathNode groupAdjacentAst,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, null, null, null, null, null, null, sorts, body);
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
        XPathNode groupStartingWithAst,
        String groupEndingWith,
        XPathNode groupEndingWithAst,
        String bindGroup,
        String bindGroupingKey,
        String collation,
        String defaultCollation,
        boolean composite,
        List<SortInstruction> sorts,
        List<XsltInstruction> body,
        AttributeValueTemplate collationTemplate
) implements XsltInstruction {

    public ForEachGroupInstruction(
            String select,
            XPathNode selectAst,
            String groupBy,
            XPathNode groupByAst,
            String groupAdjacent,
            XPathNode groupAdjacentAst,
            String groupStartingWith,
            XPathNode groupStartingWithAst,
            String groupEndingWith,
            XPathNode groupEndingWithAst,
            String bindGroup,
            String bindGroupingKey,
            String collation,
            String defaultCollation,
            boolean composite,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst, bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body, null);
    }

    public ForEachGroupInstruction(
            String select,
            XPathNode selectAst,
            String groupBy,
            XPathNode groupByAst,
            String groupAdjacent,
            XPathNode groupAdjacentAst,
            String groupStartingWith,
            XPathNode groupStartingWithAst,
            String groupEndingWith,
            XPathNode groupEndingWithAst,
            String bindGroup,
            String bindGroupingKey,
            String collation,
            String defaultCollation,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst, bindGroup, bindGroupingKey, collation, defaultCollation, false, sorts, body);
    }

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
            String collation,
            String defaultCollation,
            boolean composite,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, null, groupEndingWith, null, bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body);
    }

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
            String collation,
            String defaultCollation,
            List<SortInstruction> sorts,
            List<XsltInstruction> body
    ) {
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, null, groupEndingWith, null, bindGroup, bindGroupingKey, collation, defaultCollation, false, sorts, body);
    }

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
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, groupStartingWith, null, groupEndingWith, null, bindGroup, bindGroupingKey, null, null, false, sorts, body);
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
        this(select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst, null, null, null, null, null, null, null, null, false, sorts, body);
    }
}

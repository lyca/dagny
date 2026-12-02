// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

public record AccumulatorRule(
        String match,
        XPathNode matchAst,
        String phase,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body,
        double priority
) {
    public AccumulatorRule {
        body = body != null ? List.copyOf(body) : null;
    }

    public AccumulatorRule(String match, XPathNode matchAst, String phase, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(match, matchAst, phase, select, selectAst, body, PriorityCalculator.calculateDefaultPriority(matchAst));
    }

    public AccumulatorRule(String match, XPathNode matchAst, String phase, String select, XPathNode selectAst) {
        this(match, matchAst, phase, select, selectAst, null, PriorityCalculator.calculateDefaultPriority(matchAst));
    }
}

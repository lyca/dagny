// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record MergeInstruction(
        List<MergeSourceDefinition> sources,
        List<XsltInstruction> actionChildren,
        List<XsltInstruction> fallbacks
) implements XsltInstruction {
    public MergeInstruction withSourcesAndChildren(
            List<MergeSourceDefinition> newSources,
            List<XsltInstruction> newActionChildren,
            List<XsltInstruction> newFallbacks) {
        return new MergeInstruction(newSources, newActionChildren, newFallbacks);
    }
}

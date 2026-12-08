// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.List;
import java.util.Map;

public record VariableInstruction(
        String name,
        String select,
        XPathNode selectAst,
        List<XsltInstruction> body,
        SequenceType asType,
        String visibility,
        String asTypeStr,
        boolean contextItemAbsent,
        String baseUri,
        boolean backwardsCompatible,
        boolean required,
        boolean isParam,
        Map<String, String> inScopeNamespaces,
        String xpathDefaultNamespace,
        int slotIndex
) implements XsltInstruction {

    public VariableInstruction {
        inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri, boolean backwardsCompatible, boolean required, boolean isParam, Map<String, String> inScopeNamespaces, String xpathDefaultNamespace) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, required, isParam, inScopeNamespaces, xpathDefaultNamespace, -1);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri, boolean backwardsCompatible, boolean required, boolean isParam) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, required, isParam, Map.of(), null, -1);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri, boolean backwardsCompatible) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, false, false, Map.of(), null, -1);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent, String baseUri) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, false, false, false, Map.of(), null, -1);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr, boolean contextItemAbsent) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility, String asTypeStr) {
        this(name, select, selectAst, body, asType, visibility, asTypeStr, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType, String visibility) {
        this(name, select, selectAst, body, asType, visibility, null, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body, SequenceType asType) {
        this(name, select, selectAst, body, asType, "private", null, false, null, false);
    }

    public VariableInstruction(String name, String select, XPathNode selectAst, List<XsltInstruction> body) {
        this(name, select, selectAst, body, null, "private", null, false, null, false);
    }

    public VariableInstruction withSlotIndex(int slotIndex) {
        return new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, required, isParam, inScopeNamespaces, xpathDefaultNamespace, slotIndex);
    }

    public VariableInstruction withContextItemAbsent(boolean absent) {
        return new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, absent, baseUri, backwardsCompatible, required, isParam, inScopeNamespaces, xpathDefaultNamespace, slotIndex);
    }

    public VariableInstruction withBody(List<XsltInstruction> newBody) {
        return new VariableInstruction(name, select, selectAst, newBody, asType, visibility, asTypeStr, contextItemAbsent, baseUri, backwardsCompatible, required, isParam, inScopeNamespaces, xpathDefaultNamespace, slotIndex);
    }
}

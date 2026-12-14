// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.CompiledXPathRef;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Represents an {@code <xsl:attribute-set>} definition.
 */
public record AttributeSetDefinition(
        String name,
        List<String> useAttributeSets,
        List<AttributeInstruction> attributes,
        int importPrecedence,
        String visibility,
        boolean streamable
) implements de.lyca.dagny.runtime.transform.AttributeSetDefinition {
    public AttributeSetDefinition(String name, List<String> useAttributeSets, List<AttributeInstruction> attributes, int importPrecedence, String visibility) {
        this(name, useAttributeSets, attributes, importPrecedence, visibility, false);
    }

    public AttributeSetDefinition(String name, List<String> useAttributeSets, List<AttributeInstruction> attributes, int importPrecedence) {
        this(name, useAttributeSets, attributes, importPrecedence, "private", false);
    }

    public AttributeSetDefinition(String name, List<String> useAttributeSets, List<AttributeInstruction> attributes) {
        this(name, useAttributeSets, attributes, 0, "private", false);
    }

    public AttributeSetDefinition withStreamable(boolean newStreamable) {
        return new AttributeSetDefinition(name, useAttributeSets, attributes, importPrecedence, visibility, newStreamable);
    }

    public AttributeSetDefinition withAttributes(List<AttributeInstruction> newAttributes) {
        return new AttributeSetDefinition(name, useAttributeSets, newAttributes, importPrecedence, visibility, streamable);
    }

    @Override
    public void apply(NodeStore store, int contextNode, XmlSerializer serializer, Controller ctrl) {
        if (attributes == null || attributes.isEmpty() || serializer == null) return;
        Controller c = ctrl != null ? ctrl : Controller.current();
        CompiledStylesheet compiled = c != null ? c.activeCompiledStylesheet() : null;
        if (compiled == null) {
            compiled = TransformRuntime.getActiveStylesheet();
        }
        for (AttributeInstruction attr : attributes) {
            boolean pushedBase = attr.baseUri() != null && c != null;
            if (pushedBase) {
                TransformRuntime.pushBaseUri(attr.baseUri());
            }
            try {
                String attrName = evaluateAttrAvt(compiled, c, store, contextNode, attr, 0, attr.nameTemplate(), attr.nameAvt());
                if (attrName == null) {
                    attrName = "";
                }
                String nsUri = evaluateAttrAvt(compiled, c, store, contextNode, attr, 1, attr.namespaceTemplate(), attr.namespaceAvt());
                String defaultSep = attr.selectAst() != null || attr.select() != null ? " " : "";
                String sep = evaluateAttrAvt(compiled, c, store, contextNode, attr, 2, attr.separatorTemplate(), attr.separator());
                if (sep == null) {
                    sep = defaultSep;
                }
                String val = "";
                if (attr.selectAst() != null && c != null) {
                    int xpathIdx = compiled != null ? compiled.compiledXPathIndex(attr, 0) : -1;
                    Object selectRef = xpathIdx >= 0 ? new CompiledXPathRef(xpathIdx, attr.selectAst()) : attr.selectAst();
                    Sequence seq = c.evalSequence(store, contextNode, selectRef);
                    val = TransformRuntime.constructSimpleContent(seq, sep);
                } else if (attr.children() != null && !attr.children().isEmpty()) {
                    int bodyIdx = compiled != null ? compiled.compiledBodyIndex(attr) : -1;
                    if (bodyIdx >= 0) {
                        Sequence seq = compiled.invokeCompiledBody(bodyIdx, c, store, contextNode);
                        val = TransformRuntime.constructSimpleContent(seq, sep);
                    }
                }
                TransformRuntime.attributeDynamicResolved(serializer, store, contextNode, "", attr.id(), attrName, nsUri, val);
            } finally {
                if (pushedBase) {
                    TransformRuntime.popBaseUri(attr.baseUri());
                }
            }
        }
    }

    private static String evaluateAttrAvt(
            CompiledStylesheet compiled,
            Controller c,
            NodeStore store,
            int contextNode,
            AttributeInstruction attr,
            int slot,
            AttributeValueTemplate tpl,
            String rawFallback
    ) {
        if (tpl == null && rawFallback == null) {
            return null;
        }
        if (tpl != null && !tpl.hasExpressions()) {
            String literal = tpl.evaluateStatic();
            return literal != null ? literal : "";
        }
        if (tpl == null && !rawFallback.contains("{") && !rawFallback.contains("}")) {
            return rawFallback;
        }
        if (compiled != null) {
            int avtIdx = compiled.compiledAvtIndex(attr, slot);
            if (avtIdx >= 0) {
                return compiled.invokeCompiledAvt(avtIdx, c, store, contextNode);
            }
        }
        return c != null
                ? c.evaluateAvt(store, contextNode, tpl != null ? tpl : rawFallback)
                : rawFallback;
    }
}

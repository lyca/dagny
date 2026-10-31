package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.Controller;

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

    @Override
    public void apply(NodeStore store, int contextNode, XmlSerializer serializer, Controller ctrl) {
        if (attributes == null || attributes.isEmpty() || serializer == null) return;
        Controller c = ctrl != null ? ctrl : Controller.current();
        for (AttributeInstruction attr : attributes) {
            String attrName = c != null ? c.evaluateAvt(store, contextNode, attr.nameAvt()) : attr.nameAvt();
            String val = "";
            if (attr.selectAst() != null && c != null) {
                de.lyca.dagny.runtime.xdm.Sequence seq = c.evalSequence(store, contextNode, attr.selectAst());
                val = seq.head() != null ? seq.head().stringValue() : "";
            } else if (attr.children() != null && !attr.children().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : attr.children()) {
                    if (child instanceof LiteralText lt) {
                        sb.append(lt.text());
                    } else if (child instanceof TextInstruction ti) {
                        sb.append(ti.text());
                    } else if (child instanceof ValueOfInstruction voi && voi.selectAst() != null && c != null) {
                        de.lyca.dagny.runtime.xdm.Sequence vseq = c.evalSequence(store, contextNode, voi.selectAst());
                        sb.append(vseq.head() != null ? vseq.head().stringValue() : "");
                    } else {
                        java.util.List<de.lyca.dagny.runtime.xdm.Item> temp = new java.util.ArrayList<>();
                        de.lyca.dagny.compiler.xslt.eval.AstInstructionEvaluator.evaluateFunctionInstructions(store, contextNode, java.util.List.of(child), temp);
                        for (de.lyca.dagny.runtime.xdm.Item it : temp) {
                            sb.append(it.stringValue());
                        }
                    }
                }
                val = sb.toString();
            }
            serializer.attribute(attrName, val);
        }
    }
}

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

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
                Sequence seq = c.evalSequence(store, contextNode, attr.selectAst());
                val = seq.head() != null ? seq.head().stringValue() : "";
            } else if (attr.children() != null && !attr.children().isEmpty()) {
                CompiledStylesheet compiled = c != null ? c.activeCompiledStylesheet() : null;
                if (compiled == null) {
                    compiled = TransformRuntime.getActiveStylesheet();
                }
                int bodyIdx = compiled != null ? compiled.compiledBodyIndex(attr) : -1;
                if (bodyIdx >= 0) {
                    Sequence seq = compiled.invokeCompiledBody(bodyIdx, c, store, contextNode);
                    StringBuilder sb = new StringBuilder();
                    SequenceIterator it = seq.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        sb.append(item.stringValue());
                    }
                    val = sb.toString();
                }
            }
            serializer.attribute(attrName, val);
        }
    }
}

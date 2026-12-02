// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.io.StringWriter;
import java.util.Map;

/**
 * Implements XSLT / XQuery Serialization 3.1 Section 10 ({@code method="adaptive"})
 * for maps, arrays, functions, standalone attributes, nodes, and atomic values.
 */
public final class AdaptiveSerializationSupport {

    private AdaptiveSerializationSupport() {}

    public static String serializeAdaptive(Item item, OutputProperties props) {
        StringBuilder sb = new StringBuilder();
        appendAdaptiveItem(item, props != null ? props : OutputProperties.DEFAULT, sb);
        return sb.toString();
    }

    public static String formatStandaloneAttribute(String name, String value) {
        StringBuilder sb = new StringBuilder();
        sb.append(name != null ? name : "").append("=\"");
        if (value != null) {
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                switch (c) {
                    case '&' -> sb.append("&amp;");
                    case '<' -> sb.append("&lt;");
                    case '"' -> sb.append("&quot;");
                    case '\r' -> sb.append("&#xD;");
                    case '\n' -> sb.append("&#xA;");
                    case '\t' -> sb.append("&#x9;");
                    default -> sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    public static void appendAdaptiveItem(Item item, OutputProperties props, StringBuilder sb) {
        if (item == null) {
            sb.append("()");
            return;
        }
        if (item instanceof MapItem map) {
            sb.append("map{");
            boolean first = true;
            for (Map.Entry<Item, Sequence> entry : map.asMap().entrySet()) {
                if (!first) sb.append(',');
                first = false;
                appendAdaptiveItem(entry.getKey(), props, sb);
                sb.append(':');
                appendAdaptiveSequence(entry.getValue(), props, sb);
            }
            sb.append('}');
        } else if (item instanceof ArrayItem arr) {
            sb.append('[');
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(',');
                appendAdaptiveSequence(arr.get(i), props, sb);
            }
            sb.append(']');
        } else if (item instanceof FunctionItem fi) {
            QNameValue qv = fi.functionName();
            if (qv != null) {
                String pfx = qv.prefix();
                if (pfx != null && !pfx.isEmpty()) {
                    sb.append(pfx).append(':').append(qv.localName()).append('#').append(fi.arity());
                } else if (qv.namespaceUri() != null && !qv.namespaceUri().isEmpty()) {
                    sb.append("Q{").append(qv.namespaceUri()).append('}').append(qv.localName()).append('#').append(fi.arity());
                } else {
                    sb.append(qv.localName()).append('#').append(fi.arity());
                }
            } else {
                sb.append("(anonymous-function)#").append(fi.arity());
            }
        } else if (item instanceof NodeItem ni) {
            appendAdaptiveNode(ni, props, sb);
        } else if (item instanceof StreamedNodeItem sni) {
            if (sni.nodeKind() == NodeKind.ATTRIBUTE) {
                sb.append(formatStandaloneAttribute(sni.qName(), sni.stringValue()));
            } else {
                StringWriter sw = new StringWriter();
                XmlSerializer ser = new XmlSerializer(sw, xmlNodeProps(props));
                CopyRuntime.serializeStreamedNode(sni, true, ser);
                ser.ensureDocumentEnded();
                sb.append(sw);
            }
        } else {
            appendAdaptiveAtomic(item, sb);
        }
    }

    private static void appendAdaptiveNode(NodeItem ni, OutputProperties props, StringBuilder sb) {
        byte kind = ni.nodeKind();
        if (kind == NodeKind.ATTRIBUTE) {
            sb.append(formatStandaloneAttribute(ni.qName(), ni.stringValue()));
            return;
        }
        if (kind == NodeKind.NAMESPACE) {
            throw new XsltDynamicError("SENR0001", "Cannot serialize namespace node with adaptive output method");
        }
        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, xmlNodeProps(props));
        CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), true, ser);
        ser.ensureDocumentEnded();
        sb.append(sw);
    }

    private static OutputProperties xmlNodeProps(OutputProperties props) {
        return new OutputProperties(
                "xml", false, props.cdataSectionElements(), props.doctypePublic(), props.doctypeSystem(),
                props.encoding(), props.indent(), props.mediaType(), true, "omit",
                props.version(), props.characterMaps(), props.escapeUriAttributes(), true,
                props.includeContentType(), props.htmlVersion(), props.allowDuplicateNames(),
                props.undeclarePrefixes(), props.normalizationForm(), null, props.suppressIndentation()
        );
    }

    private static void appendAdaptiveSequence(Sequence seq, OutputProperties props, StringBuilder sb) {
        if (seq == null || seq.isEmpty()) {
            sb.append("()");
        } else if (seq.size() == 1) {
            appendAdaptiveItem(seq.head(), props, sb);
        } else {
            sb.append('(');
            SequenceIterator it = seq.iterate();
            boolean first = true;
            while (it.hasNext()) {
                if (!first) sb.append(',');
                first = false;
                appendAdaptiveItem(it.next(), props, sb);
            }
            sb.append(')');
        }
    }

    private static void appendAdaptiveAtomic(Item item, StringBuilder sb) {
        if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true()" : "false()");
        } else if (item instanceof IntegerItem || item instanceof DecimalValue) {
            sb.append(item.stringValue());
        } else if (item instanceof DoubleValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else if (item instanceof QNameValue qv) {
            String pfx = qv.prefix();
            if (pfx != null && !pfx.isEmpty()) {
                sb.append(pfx).append(':').append(qv.localName());
            } else if (qv.namespaceUri() != null && !qv.namespaceUri().isEmpty()) {
                sb.append("Q{").append(qv.namespaceUri()).append('}').append(qv.localName());
            } else {
                sb.append(qv.localName());
            }
        } else {
            String s = item.stringValue();
            sb.append('"');
            if (s != null) {
                for (int i = 0; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c == '"') sb.append("\"\"");
                    else sb.append(c);
                }
            }
            sb.append('"');
        }
    }
}

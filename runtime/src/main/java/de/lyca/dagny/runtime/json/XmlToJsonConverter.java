// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Implements XPath 3.1 fn:xml-to-json($node as node()?, $options as map(*)) as xs:string?.
 */
public final class XmlToJsonConverter {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";

    private XmlToJsonConverter() {}

    public static Sequence convert(Sequence nodeSeq, Sequence optionsSeq) {
        if (nodeSeq == null || nodeSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        SequenceIterator nodeIt = nodeSeq.iterate();
        Item head = nodeIt.next();
        if (nodeIt.hasNext()) {
            throw new XsltTypeError("XPTY0004", "First argument to xml-to-json() must not contain more than one item");
        }
        NodeItem nodeItem;
        if (head instanceof NodeItem ni) {
            nodeItem = ni;
        } else if (head instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            nodeItem = sni.materializeSubtree();
        } else {
            throw new XsltTypeError("XPTY0004", "Context item for xml-to-json must be a node, found: " + head);
        }

        boolean indent = false;
        if (optionsSeq != null) {
            if (optionsSeq.size() != 1 || !(optionsSeq.head() instanceof MapItem mapItem)) {
                throw new XsltTypeError("XPTY0004", "Options parameter must be a map");
            }
            for (var entry : mapItem.asMap().entrySet()) {
                String key = entry.getKey().stringValue();
                Sequence val = entry.getValue();
                switch (key) {
                    case "indent" -> {
                        if (val == null || val.size() != 1) {
                            throw new XsltTypeError("XPTY0004", "Option 'indent' must be a single boolean value");
                        }
                        Item item = val.head();
                        if (item instanceof BooleanValue bv) {
                            indent = bv.asBoolean();
                        } else if (item instanceof UntypedAtomic uai) {
                            String s = uai.stringValue().trim();
                            if ("true".equals(s) || "1".equals(s)) indent = true;
                            else if ("false".equals(s) || "0".equals(s)) indent = false;
                            else throw new XsltTypeError("XPTY0004", "Option 'indent' cannot be cast to boolean: " + s);
                        } else {
                            throw new XsltTypeError("XPTY0004", "Option 'indent' must be xs:boolean");
                        }
                    }
                    case "fallback" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof FunctionItem fi) || fi.arity() != 1) {
                            throw new XsltTypeError("XPTY0004", "Option 'fallback' must be a function of arity 1");
                        }
                    }
                    default -> throw new XsltDynamicError("FOJS0005", "Unknown option: " + key);
                }
            }
        }

        NodeStore store = nodeItem.nodeStore();
        int nodeId = nodeItem.nodeId();
        byte kind = store.getNodeKind(nodeId);

        int rootElem = NodeStore.NULL_NODE;
        if (kind == NodeKind.DOCUMENT) {
            int child = store.getFirstChild(nodeId);
            while (child != NodeStore.NULL_NODE) {
                byte childKind = store.getNodeKind(child);
                if (childKind == NodeKind.ELEMENT) {
                    if (rootElem != NodeStore.NULL_NODE) {
                        throw new XsltDynamicError("FOJS0006", "Document node contains multiple element children");
                    }
                    rootElem = child;
                } else if (childKind == NodeKind.TEXT) {
                    String text = store.getStringValue(child);
                    if (!text.isBlank()) {
                        throw new XsltDynamicError("FOJS0006", "Document node contains non-whitespace text");
                    }
                }
                child = store.getNextSibling(child);
            }
            if (rootElem == NodeStore.NULL_NODE) {
                throw new XsltDynamicError("FOJS0006", "Document node contains no element child");
            }
        } else if (kind == NodeKind.ELEMENT) {
            rootElem = nodeId;
        } else {
            throw new XsltDynamicError("FOJS0006", "Input to xml-to-json is not document or element node");
        }

        StringBuilder sb = new StringBuilder();
        serializeElement(store, rootElem, sb, indent, 0);
        return StringValue.of(sb.toString());
    }

    private static void serializeElement(NodeStore store, int elemId, StringBuilder sb, boolean indent, int level) {
        String uri = store.getUri(elemId);
        if (!FN_URI.equals(uri)) {
            throw new XsltDynamicError("FOJS0006", "Element namespace is not " + FN_URI + ": " + uri);
        }
        String local = store.getLocalName(elemId);
        validateAttributes(store, elemId, local);

        switch (local) {
            case "null" -> {
                validateNoChildElements(store, elemId, "null");
                String text = getConcatenatedText(store, elemId);
                if (!text.isBlank()) {
                    throw new XsltDynamicError("FOJS0006", "<null> element contains non-whitespace text: " + text);
                }
                sb.append("null");
            }
            case "boolean" -> {
                validateNoChildElements(store, elemId, "boolean");
                String text = getConcatenatedText(store, elemId).trim();
                if ("true".equals(text) || "1".equals(text)) {
                    sb.append("true");
                } else if ("false".equals(text) || "0".equals(text)) {
                    sb.append("false");
                } else {
                    throw new XsltDynamicError("FOJS0006", "Invalid boolean value in <boolean>: " + text);
                }
            }
            case "number" -> {
                validateNoChildElements(store, elemId, "number");
                String text = getConcatenatedText(store, elemId).trim();
                if (text.isEmpty() || "NaN".equals(text) || "INF".equals(text) || "-INF".equals(text) || "+INF".equals(text)) {
                    throw new XsltDynamicError("FOJS0006", "Invalid number value in <number>: " + text);
                }
                double d;
                try {
                    d = Double.parseDouble(text);
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FOJS0006", "Invalid number syntax in <number>: " + text);
                }
                sb.append(formatDoubleForJson(d, text));
            }
            case "string" -> {
                validateNoChildElements(store, elemId, "string");
                String text = getConcatenatedText(store, elemId);
                boolean escaped = isAttributeTrue(store, elemId, "escaped");
                sb.append('"');
                sb.append(escapeStringForJson(text, escaped));
                sb.append('"');
            }
            case "array" -> {
                List<Integer> children = getChildElements(store, elemId);
                if (children.isEmpty()) {
                    sb.append("[]");
                } else {
                    sb.append('[');
                    for (int i = 0; i < children.size(); i++) {
                        if (indent) {
                            sb.append('\n').append("  ".repeat(level + 1));
                        }
                        serializeElement(store, children.get(i), sb, indent, level + 1);
                        if (i < children.size() - 1) {
                            sb.append(',');
                        }
                    }
                    if (indent) {
                        sb.append('\n').append("  ".repeat(level));
                    }
                    sb.append(']');
                }
            }
            case "map" -> {
                List<Integer> children = getChildElements(store, elemId);
                if (children.isEmpty()) {
                    sb.append("{}");
                } else {
                    // Check duplicate keys
                    Set<String> seenKeys = new HashSet<>();
                    for (int child : children) {
                        String key = getAttribute(store, child, "key");
                        if (key == null) {
                            throw new XsltDynamicError("FOJS0006", "Child of <map> missing 'key' attribute");
                        }
                        boolean escapedKey = isAttributeTrue(store, child, "escaped-key");
                        String decodedKey = decodeJsonEscapes(key, escapedKey);
                        if (!seenKeys.add(decodedKey)) {
                            throw new XsltDynamicError("FOJS0006", "Duplicate key in <map>: " + decodedKey);
                        }
                    }

                    sb.append('{');
                    for (int i = 0; i < children.size(); i++) {
                        int child = children.get(i);
                        if (indent) {
                            sb.append('\n').append("  ".repeat(level + 1));
                        }
                        String key = getAttribute(store, child, "key");
                        boolean escapedKey = isAttributeTrue(store, child, "escaped-key");
                        sb.append('"').append(escapeStringForJson(key, escapedKey)).append('"');
                        sb.append(indent ? ": " : ":");
                        serializeElement(store, child, sb, indent, level + 1);
                        if (i < children.size() - 1) {
                            sb.append(',');
                        }
                    }
                    if (indent) {
                        sb.append('\n').append("  ".repeat(level));
                    }
                    sb.append('}');
                }
            }
            default -> throw new XsltDynamicError("FOJS0006", "Unknown element in JSON representation: " + local);
        }
    }

    private static void validateAttributes(NodeStore store, int elemId, String elemLocal) {
        int attr = store.getFirstAttribute(elemId);
        while (attr != NodeStore.NULL_NODE) {
            String aUri = store.getUri(attr);
            String aLocal = store.getLocalName(attr);
            String aVal = store.getStringValue(attr).trim();

            if (aUri == null || aUri.isEmpty() || FN_URI.equals(aUri)) {
                if (!"key".equals(aLocal) && !"escaped".equals(aLocal) && !"escaped-key".equals(aLocal)) {
                    throw new XsltDynamicError("FOJS0006", "Invalid attribute on <" + elemLocal + ">: " + aLocal);
                }
                if ("escaped".equals(aLocal)) {
                    if (!"string".equals(elemLocal)) {
                        throw new XsltDynamicError("FOJS0006", "Attribute 'escaped' not permitted on <" + elemLocal + ">");
                    }
                    if (!aVal.equals("true") && !aVal.equals("false") && !aVal.equals("1") && !aVal.equals("0")) {
                        throw new XsltDynamicError("FOJS0006", "Invalid boolean value for 'escaped': " + aVal);
                    }
                }
                if ("escaped-key".equals(aLocal)) {
                    if (!aVal.equals("true") && !aVal.equals("false") && !aVal.equals("1") && !aVal.equals("0")) {
                        throw new XsltDynamicError("FOJS0006", "Invalid boolean value for 'escaped-key': " + aVal);
                    }
                }
            }
            attr = store.getNextAttribute(attr);
        }
    }

    private static void validateNoChildElements(NodeStore store, int elemId, String elemLocal) {
        int child = store.getFirstChild(elemId);
        while (child != NodeStore.NULL_NODE) {
            if (store.getNodeKind(child) == NodeKind.ELEMENT) {
                throw new XsltDynamicError("FOJS0006", "<" + elemLocal + "> must not have element children, found <" + store.getLocalName(child) + ">");
            }
            child = store.getNextSibling(child);
        }
    }

    private static String getConcatenatedText(NodeStore store, int elemId) {
        StringBuilder sb = new StringBuilder();
        int child = store.getFirstChild(elemId);
        while (child != NodeStore.NULL_NODE) {
            byte k = store.getNodeKind(child);
            if (k == NodeKind.TEXT) {
                sb.append(store.getStringValue(child));
            }
            child = store.getNextSibling(child);
        }
        return sb.toString();
    }

    private static List<Integer> getChildElements(NodeStore store, int elemId) {
        List<Integer> elements = new ArrayList<>();
        int child = store.getFirstChild(elemId);
        while (child != NodeStore.NULL_NODE) {
            byte k = store.getNodeKind(child);
            if (k == NodeKind.ELEMENT) {
                elements.add(child);
            } else if (k == NodeKind.TEXT) {
                String text = store.getStringValue(child);
                if (!text.isBlank()) {
                    throw new XsltDynamicError("FOJS0006", "Unexpected non-whitespace text in container: " + text);
                }
            }
            child = store.getNextSibling(child);
        }
        return elements;
    }

    private static String getAttribute(NodeStore store, int elemId, String localName) {
        int attr = store.getFirstAttribute(elemId);
        while (attr != NodeStore.NULL_NODE) {
            String aUri = store.getUri(attr);
            if (aUri == null || aUri.isEmpty() || FN_URI.equals(aUri)) {
                if (localName.equals(store.getLocalName(attr))) {
                    return store.getStringValue(attr);
                }
            }
            attr = store.getNextAttribute(attr);
        }
        return null;
    }

    private static boolean isAttributeTrue(NodeStore store, int elemId, String localName) {
        String val = getAttribute(store, elemId, localName);
        if (val == null) return false;
        val = val.trim();
        return "true".equals(val) || "1".equals(val);
    }

    private static String formatDoubleForJson(double val, String originalText) {
        if (Double.isNaN(val) || Double.isInfinite(val)) {
            throw new XsltDynamicError("FOJS0006", "Invalid number in JSON: " + val);
        }
        if (val == 0.0) {
            if (originalText != null && originalText.trim().startsWith("-")) {
                return "-0";
            }
            if (Double.doubleToRawLongBits(val) == Double.doubleToRawLongBits(-0.0)) {
                return "-0";
            }
            return "0";
        }
        double abs = Math.abs(val);
        if (abs >= 1e-6 && abs < 1e6) {
            if (val == Math.rint(val)) {
                return Long.toString((long) val);
            }
            BigDecimal bd = BigDecimal.valueOf(val);
            String s = bd.stripTrailingZeros().toPlainString();
            if (s.startsWith(".")) s = "0" + s;
            else if (s.startsWith("-.")) s = "-0" + s.substring(1);
            return s;
        } else {
            DecimalFormat df = new DecimalFormat("0.0###############E0", DecimalFormatSymbols.getInstance(Locale.US));
            return df.format(val);
        }
    }

    private static String escapeStringForJson(String str, boolean isEscaped) {
        StringBuilder sb = new StringBuilder(str.length() + 8);
        int len = str.length();
        int i = 0;

        while (i < len) {
            char c = str.charAt(i++);
            if (isEscaped) {
                if (c == '\\') {
                    if (i >= len) {
                        throw new XsltDynamicError("FOJS0007", "Trailing backslash in escaped string");
                    }
                    char next = str.charAt(i++);
                    switch (next) {
                        case '"' -> sb.append("\\\"");
                        case '\\' -> sb.append("\\\\");
                        case '/' -> sb.append("\\/");
                        case 'b' -> sb.append("\\b");
                        case 'f' -> sb.append("\\f");
                        case 'n' -> sb.append("\\n");
                        case 'r' -> sb.append("\\r");
                        case 't' -> sb.append("\\t");
                        case 'u' -> {
                            if (i + 4 > len) {
                                throw new XsltDynamicError("FOJS0007", "Short unicode escape sequence in escaped string");
                            }
                            String hex = str.substring(i, i + 4);
                            int cp;
                            try {
                                cp = Integer.parseInt(hex, 16);
                            } catch (NumberFormatException e) {
                                throw new XsltDynamicError("FOJS0007", "Invalid hex in unicode escape: " + hex);
                            }
                            i += 4;
                            sb.append("\\u").append(hex);
                        }
                        default -> throw new XsltDynamicError("FOJS0007", "Invalid escape sequence in escaped string: \\" + next);
                    }
                } else if (c == '"') {
                    sb.append("\\\"");
                } else if (c == '/') {
                    sb.append("\\/");
                } else if (c == '\b') {
                    sb.append("\\b");
                } else if (c == '\f') {
                    sb.append("\\f");
                } else if (c == '\n') {
                    sb.append("\\n");
                } else if (c == '\r') {
                    sb.append("\\r");
                } else if (c == '\t') {
                    sb.append("\\t");
                } else if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
                    sb.append(String.format("\\u%04X", (int) c));
                } else {
                    sb.append(c);
                }
            } else {
                if (c == '"') {
                    sb.append("\\\"");
                } else if (c == '\\') {
                    sb.append("\\\\");
                } else if (c == '\b') {
                    sb.append("\\b");
                } else if (c == '\f') {
                    sb.append("\\f");
                } else if (c == '\n') {
                    sb.append("\\n");
                } else if (c == '\r') {
                    sb.append("\\r");
                } else if (c == '\t') {
                    sb.append("\\t");
                } else if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
                    sb.append(String.format("\\u%04X", (int) c));
                } else {
                    sb.append(c);
                }
            }
        }
        return sb.toString();
    }

    private static String decodeJsonEscapes(String str, boolean escapedKey) {
        if (!escapedKey) {
            return str;
        }
        StringBuilder sb = new StringBuilder(str.length());
        int len = str.length();
        int i = 0;

        while (i < len) {
            char c = str.charAt(i++);
            if (c == '\\') {
                if (i >= len) {
                    throw new XsltDynamicError("FOJS0007", "Trailing backslash in key");
                }
                char next = str.charAt(i++);
                switch (next) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 > len) {
                            throw new XsltDynamicError("FOJS0007", "Short unicode escape sequence in key");
                        }
                        String hex = str.substring(i, i + 4);
                        int cp;
                        try {
                            cp = Integer.parseInt(hex, 16);
                        } catch (NumberFormatException e) {
                            throw new XsltDynamicError("FOJS0007", "Invalid hex in unicode escape in key: " + hex);
                        }
                        i += 4;
                        if (Character.isHighSurrogate((char) cp)) {
                            if (i + 6 <= len && str.charAt(i) == '\\' && str.charAt(i + 1) == 'u') {
                                String hexLow = str.substring(i + 2, i + 6);
                                try {
                                    int low = Integer.parseInt(hexLow, 16);
                                    if (Character.isLowSurrogate((char) low)) {
                                        i += 6;
                                        sb.appendCodePoint(Character.toCodePoint((char) cp, (char) low));
                                        continue;
                                    }
                                } catch (NumberFormatException ignored) {}
                            }
                        }
                        sb.appendCodePoint(cp);
                    }
                    default -> throw new XsltDynamicError("FOJS0007", "Invalid escape sequence in key: \\" + next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}

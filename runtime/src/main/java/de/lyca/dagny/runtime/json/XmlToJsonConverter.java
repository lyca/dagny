// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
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
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Implements XPath 3.1 fn:xml-to-json($node as node()?, $options as map(*)) as xs:string?.
 */
public final class XmlToJsonConverter {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";
    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();

    private XmlToJsonConverter() {}

    public static Sequence convert(Sequence nodeSeq, Sequence optionsSeq) {
        if (nodeSeq == null || nodeSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        SequenceIterator nodeIt = nodeSeq.iterate();
        Item head = nodeIt.next();
        if (nodeIt.hasNext()) {
            throw new TypeError("XPTY0004", "First argument to xml-to-json() must not contain more than one item");
        }
        NodeItem nodeItem;
        if (head instanceof NodeItem ni) {
            nodeItem = ni;
        } else if (head instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            nodeItem = sni.materializeSubtree();
        } else {
            throw new TypeError("XPTY0004", "Context item for xml-to-json must be a node, found: " + head);
        }

        boolean indent = false;
        if (optionsSeq != null) {
            if (optionsSeq.size() != 1 || !(optionsSeq.head() instanceof MapItem mapItem)) {
                throw new TypeError("XPTY0004", "Options parameter must be a map");
            }
            for (var entry : mapItem.asMap().entrySet()) {
                String key = entry.getKey().stringValue();
                Sequence val = entry.getValue();
                switch (key) {
                    case "indent" -> {
                        if (val == null || val.size() != 1) {
                            throw new TypeError("XPTY0004", "Option 'indent' must be a single boolean value");
                        }
                        Item item = val.head();
                        if (item instanceof BooleanValue bv) {
                            indent = bv.asBoolean();
                        } else if (item instanceof UntypedAtomic uai) {
                            String s = uai.stringValue().trim();
                            if ("true".equals(s) || "1".equals(s)) indent = true;
                            else if ("false".equals(s) || "0".equals(s)) indent = false;
                            else throw new TypeError("XPTY0004", "Option 'indent' cannot be cast to boolean: " + s);
                        } else {
                            throw new TypeError("XPTY0004", "Option 'indent' must be xs:boolean");
                        }
                    }
                    case "fallback" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof FunctionItem fi) || fi.arity() != 1) {
                            throw new TypeError("XPTY0004", "Option 'fallback' must be a function of arity 1");
                        }
                    }
                    default -> throw new DynamicError("FOJS0005", "Unknown option: " + key);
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
                        throw new DynamicError("FOJS0006", "Document node contains multiple element children");
                    }
                    rootElem = child;
                } else if (childKind == NodeKind.TEXT) {
                    String text = store.getStringValue(child);
                    if (!text.isBlank()) {
                        throw new DynamicError("FOJS0006", "Document node contains non-whitespace text");
                    }
                }
                child = store.getNextSibling(child);
            }
            if (rootElem == NodeStore.NULL_NODE) {
                throw new DynamicError("FOJS0006", "Document node contains no element child");
            }
        } else if (kind == NodeKind.ELEMENT) {
            rootElem = nodeId;
        } else {
            throw new DynamicError("FOJS0006", "Input to xml-to-json is not document or element node");
        }

        StringBuilder sb = new StringBuilder();
        serializeTree(store, rootElem, sb, indent);
        return StringValue.of(sb.toString());
    }

    private static final class ContainerState {
        final boolean isMap;
        final int level;
        int nextChild;
        boolean first = true;
        final Set<String> seenKeys;

        ContainerState(boolean isMap, int level, int firstChild) {
            this.isMap = isMap;
            this.level = level;
            this.nextChild = firstChild;
            this.seenKeys = isMap ? new HashSet<>() : null;
        }
    }

    private static void serializeTree(NodeStore store, int rootElem, StringBuilder sb, boolean indent) {
        ArrayDeque<ContainerState> stack = new ArrayDeque<>();
        int currentElem = rootElem;
        int currentLevel = 0;

        while (true) {
            if (currentElem != NodeStore.NULL_NODE) {
                ContainerState pushed = startOrSerializeElement(store, currentElem, sb, currentLevel);
                if (pushed != null) {
                    stack.push(pushed);
                }
                currentElem = NodeStore.NULL_NODE;
            }

            if (stack.isEmpty()) {
                return;
            }

            ContainerState top = stack.peek();
            if (top.nextChild == NodeStore.NULL_NODE) {
                stack.pop();
                if (indent) {
                    appendIndent(sb, top.level);
                }
                sb.append(top.isMap ? '}' : ']');
                continue;
            }

            int child = top.nextChild;
            top.nextChild = findNextElementSibling(store, child);

            if (!top.first) {
                sb.append(',');
            }
            top.first = false;

            if (indent) {
                appendIndent(sb, top.level + 1);
            }

            if (top.isMap) {
                String key = getAttribute(store, child, "key");
                if (key == null) {
                    throw new DynamicError("FOJS0006", "Child of <map> missing 'key' attribute");
                }
                boolean escapedKey = isAttributeTrue(store, child, "escaped-key");
                String decodedKey = decodeJsonEscapes(key, escapedKey);
                if (!top.seenKeys.add(decodedKey)) {
                    throw new DynamicError("FOJS0006", "Duplicate key in <map>: " + decodedKey);
                }
                sb.append('"');
                appendEscapedStringForJson(sb, key, escapedKey);
                sb.append('"');
                sb.append(indent ? ": " : ":");
            }

            currentElem = child;
            currentLevel = top.level + 1;
        }
    }

    private static ContainerState startOrSerializeElement(NodeStore store, int elemId, StringBuilder sb, int level) {
        String uri = store.getUri(elemId);
        if (!FN_URI.equals(uri)) {
            throw new DynamicError("FOJS0006", "Element namespace is not " + FN_URI + ": " + uri);
        }
        String local = store.getLocalName(elemId);
        validateAttributes(store, elemId, local);

        switch (local) {
            case "null" -> {
                validateNoChildElements(store, elemId, "null");
                String text = getConcatenatedText(store, elemId);
                if (!text.isBlank()) {
                    throw new DynamicError("FOJS0006", "<null> element contains non-whitespace text: " + text);
                }
                sb.append("null");
                return null;
            }
            case "boolean" -> {
                validateNoChildElements(store, elemId, "boolean");
                String text = getConcatenatedText(store, elemId).trim();
                if ("true".equals(text) || "1".equals(text)) {
                    sb.append("true");
                } else if ("false".equals(text) || "0".equals(text)) {
                    sb.append("false");
                } else {
                    throw new DynamicError("FOJS0006", "Invalid boolean value in <boolean>: " + text);
                }
                return null;
            }
            case "number" -> {
                validateNoChildElements(store, elemId, "number");
                String text = getConcatenatedText(store, elemId).trim();
                if (text.isEmpty() || "NaN".equals(text) || "INF".equals(text) || "-INF".equals(text) || "+INF".equals(text)) {
                    throw new DynamicError("FOJS0006", "Invalid number value in <number>: " + text);
                }
                double d;
                try {
                    d = Double.parseDouble(text);
                } catch (NumberFormatException e) {
                    throw new DynamicError("FOJS0006", "Invalid number syntax in <number>: " + text);
                }
                sb.append(formatDoubleForJson(d, text));
                return null;
            }
            case "string" -> {
                validateNoChildElements(store, elemId, "string");
                String text = getConcatenatedText(store, elemId);
                boolean escaped = isAttributeTrue(store, elemId, "escaped");
                sb.append('"');
                appendEscapedStringForJson(sb, text, escaped);
                sb.append('"');
                return null;
            }
            case "array" -> {
                int firstChild = findFirstElementChild(store, elemId);
                if (firstChild == NodeStore.NULL_NODE) {
                    sb.append("[]");
                    return null;
                }
                sb.append('[');
                return new ContainerState(false, level, firstChild);
            }
            case "map" -> {
                int firstChild = findFirstElementChild(store, elemId);
                if (firstChild == NodeStore.NULL_NODE) {
                    sb.append("{}");
                    return null;
                }
                sb.append('{');
                return new ContainerState(true, level, firstChild);
            }
            default -> throw new DynamicError("FOJS0006", "Unknown element in JSON representation: " + local);
        }
    }

    private static void appendIndent(StringBuilder sb, int level) {
        sb.append('\n');
        if (level > 0) {
            sb.repeat(' ', level * 2);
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
                    throw new DynamicError("FOJS0006", "Invalid attribute on <" + elemLocal + ">: " + aLocal);
                }
                if ("escaped".equals(aLocal)) {
                    if (!"string".equals(elemLocal)) {
                        throw new DynamicError("FOJS0006", "Attribute 'escaped' not permitted on <" + elemLocal + ">");
                    }
                    if (!aVal.equals("true") && !aVal.equals("false") && !aVal.equals("1") && !aVal.equals("0")) {
                        throw new DynamicError("FOJS0006", "Invalid boolean value for 'escaped': " + aVal);
                    }
                }
                if ("escaped-key".equals(aLocal)) {
                    if (!aVal.equals("true") && !aVal.equals("false") && !aVal.equals("1") && !aVal.equals("0")) {
                        throw new DynamicError("FOJS0006", "Invalid boolean value for 'escaped-key': " + aVal);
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
                throw new DynamicError("FOJS0006", "<" + elemLocal + "> must not have element children, found <" + store.getLocalName(child) + ">");
            }
            child = store.getNextSibling(child);
        }
    }

    private static String getConcatenatedText(NodeStore store, int elemId) {
        String first = null;
        StringBuilder sb = null;
        int child = store.getFirstChild(elemId);
        while (child != NodeStore.NULL_NODE) {
            if (store.getNodeKind(child) == NodeKind.TEXT) {
                String text = store.getStringValue(child);
                if (first == null) {
                    first = text;
                } else {
                    if (sb == null) {
                        sb = new StringBuilder(first.length() + text.length());
                        sb.append(first);
                    }
                    sb.append(text);
                }
            }
            child = store.getNextSibling(child);
        }
        if (sb != null) {
            return sb.toString();
        }
        return first != null ? first : "";
    }

    private static int findFirstElementChild(NodeStore store, int elemId) {
        return findElementFrom(store, store.getFirstChild(elemId));
    }

    private static int findNextElementSibling(NodeStore store, int nodeId) {
        return findElementFrom(store, store.getNextSibling(nodeId));
    }

    private static int findElementFrom(NodeStore store, int child) {
        while (child != NodeStore.NULL_NODE) {
            byte k = store.getNodeKind(child);
            if (k == NodeKind.ELEMENT) {
                return child;
            } else if (k == NodeKind.TEXT) {
                String text = store.getStringValue(child);
                if (!text.isBlank()) {
                    throw new DynamicError("FOJS0006", "Unexpected non-whitespace text in container: " + text);
                }
            }
            child = store.getNextSibling(child);
        }
        return NodeStore.NULL_NODE;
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
            throw new DynamicError("FOJS0006", "Invalid number in JSON: " + val);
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

    private static void appendEscapedStringForJson(StringBuilder sb, String str, boolean isEscaped) {
        int len = str.length();
        int runStart = 0;
        int i = 0;

        while (i < len) {
            char c = str.charAt(i);
            if (isEscaped) {
                if (c == '\\') {
                    if (i + 1 >= len) {
                        throw new DynamicError("FOJS0007", "Trailing backslash in escaped string");
                    }
                    char next = str.charAt(i + 1);
                    switch (next) {
                        case '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> i += 2;
                        case 'u' -> {
                            if (i + 6 > len) {
                                throw new DynamicError("FOJS0007", "Short unicode escape sequence in escaped string");
                            }
                            if (parseHex4(str, i + 2) < 0) {
                                throw new DynamicError("FOJS0007", "Invalid hex in unicode escape: " + str.substring(i + 2, i + 6));
                            }
                            i += 6;
                        }
                        default -> throw new DynamicError("FOJS0007", "Invalid escape sequence in escaped string: \\" + next);
                    }
                    continue;
                }
                String repl = switch (c) {
                    case '"' -> "\\\"";
                    case '/' -> "\\/";
                    case '\b' -> "\\b";
                    case '\f' -> "\\f";
                    case '\n' -> "\\n";
                    case '\r' -> "\\r";
                    case '\t' -> "\\t";
                    default -> null;
                };
                if (repl != null) {
                    if (i > runStart) sb.append(str, runStart, i);
                    sb.append(repl);
                    i++;
                    runStart = i;
                } else if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
                    if (i > runStart) sb.append(str, runStart, i);
                    appendUnicodeEscapeUpper(sb, c);
                    i++;
                    runStart = i;
                } else {
                    i++;
                }
            } else {
                String repl = switch (c) {
                    case '"' -> "\\\"";
                    case '\\' -> "\\\\";
                    case '\b' -> "\\b";
                    case '\f' -> "\\f";
                    case '\n' -> "\\n";
                    case '\r' -> "\\r";
                    case '\t' -> "\\t";
                    default -> null;
                };
                if (repl != null) {
                    if (i > runStart) sb.append(str, runStart, i);
                    sb.append(repl);
                    i++;
                    runStart = i;
                } else if (c < 0x20 || (c >= 0x7F && c <= 0x9F)) {
                    if (i > runStart) sb.append(str, runStart, i);
                    appendUnicodeEscapeUpper(sb, c);
                    i++;
                    runStart = i;
                } else {
                    i++;
                }
            }
        }
        if (runStart < len) {
            sb.append(str, runStart, len);
        }
    }

    private static void appendUnicodeEscapeUpper(StringBuilder sb, int cp) {
        sb.append("\\u")
                .append(HEX_UPPER[(cp >>> 12) & 0xF])
                .append(HEX_UPPER[(cp >>> 8) & 0xF])
                .append(HEX_UPPER[(cp >>> 4) & 0xF])
                .append(HEX_UPPER[cp & 0xF]);
    }

    private static int parseHex4(String s, int offset) {
        int val = 0;
        for (int k = 0; k < 4; k++) {
            char ch = s.charAt(offset + k);
            int d;
            if (ch >= '0' && ch <= '9') {
                d = ch - '0';
            } else if (ch >= 'a' && ch <= 'f') {
                d = ch - 'a' + 10;
            } else if (ch >= 'A' && ch <= 'F') {
                d = ch - 'A' + 10;
            } else {
                return -1;
            }
            val = (val << 4) | d;
        }
        return val;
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
                    throw new DynamicError("FOJS0007", "Trailing backslash in key");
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
                            throw new DynamicError("FOJS0007", "Short unicode escape sequence in key");
                        }
                        int cp = parseHex4(str, i);
                        if (cp < 0) {
                            throw new DynamicError("FOJS0007", "Invalid hex in unicode escape in key: " + str.substring(i, i + 4));
                        }
                        i += 4;
                        if (Character.isHighSurrogate((char) cp)) {
                            if (i + 6 <= len && str.charAt(i) == '\\' && str.charAt(i + 1) == 'u') {
                                int low = parseHex4(str, i + 2);
                                if (low >= 0 && Character.isLowSurrogate((char) low)) {
                                    i += 6;
                                    sb.appendCodePoint(Character.toCodePoint((char) cp, (char) low));
                                    continue;
                                }
                            }
                        }
                        sb.appendCodePoint(cp);
                    }
                    default -> throw new DynamicError("FOJS0007", "Invalid escape sequence in key: \\" + next);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}

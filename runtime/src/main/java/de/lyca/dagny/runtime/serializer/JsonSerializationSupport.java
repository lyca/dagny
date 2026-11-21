package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.*;

import java.io.StringWriter;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * JSON item/sequence serialization support for {@code method="json"} and {@code fn:serialize()}.
 */
public final class JsonSerializationSupport {

    private JsonSerializationSupport() {}

    public static String serializeJson(Item item, boolean allowDuplicateNames) {
        return serializeJson(item, allowDuplicateNames, OutputProperties.DEFAULT);
    }

    public static String serializeJson(Item item, OutputProperties properties) {
        OutputProperties props = properties != null ? properties : OutputProperties.DEFAULT;
        return serializeJson(item, props.allowDuplicateNames(), props);
    }

    private static String serializeJson(Item item, boolean allowDuplicateNames, OutputProperties props) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, allowDuplicateNames, true, true, props, sb);
        return sb.toString();
    }

    public static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, true, false, false, OutputProperties.DEFAULT, sb);
        return sb.toString();
    }

    private static void appendJson(Item item, boolean allowDuplicateNames, boolean checkDuplicates,
                                   boolean escapeSlash, OutputProperties props, StringBuilder sb) {
        Map<String, String> charMaps = props != null ? props.characterMaps() : Map.of();
        if (item == null) {
            sb.append("null");
            return;
        }
        if (item instanceof MapItem map) {
            sb.append('{');
            boolean first = true;
            Set<String> seenKeys = (checkDuplicates && !allowDuplicateNames) ? new HashSet<>() : null;
            for (Map.Entry<Item, Sequence> entry : map.asMap().entrySet()) {
                String keyStr = entry.getKey().stringValue();
                if (seenKeys != null && !seenKeys.add(keyStr)) {
                    throw new XsltDynamicError("SERE0022", "Duplicate key in JSON map serialization: " + keyStr);
                }
                if (!first) sb.append(',');
                first = false;
                escapeJsonString(keyStr, sb, charMaps, escapeSlash);
                sb.append(':');
                appendJsonSequenceValue(entry.getValue(), allowDuplicateNames, checkDuplicates, escapeSlash, props, sb);
            }
            sb.append('}');
        } else if (item instanceof ArrayItem arr) {
            sb.append('[');
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(',');
                appendJsonSequenceValue(arr.get(i), allowDuplicateNames, checkDuplicates, escapeSlash, props, sb);
            }
            sb.append(']');
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof IntegerItem || item instanceof DoubleValue || item instanceof DecimalValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else if (item instanceof NodeItem || item instanceof StreamedNodeItem) {
            String serializedNode = serializeNodeForJson(item, props);
            escapeJsonString(serializedNode, sb, charMaps, escapeSlash);
        } else if (item instanceof FunctionItem) {
            throw new XsltDynamicError("SERE0021", "Cannot serialize function item with JSON output method");
        } else {
            escapeJsonString(item.stringValue(), sb, charMaps, escapeSlash);
        }
    }

    private static String serializeNodeForJson(Item item, OutputProperties props) {
        OutputProperties p = props != null ? props : OutputProperties.DEFAULT;
        String nodeMethod = p.effectiveJsonNodeOutputMethod();
        OutputProperties nodeProps = new OutputProperties(
                nodeMethod, false, p.cdataSectionElements(), null, null,
                p.encoding(), p.indent(), p.mediaType(), true, "omit",
                "html".equalsIgnoreCase(nodeMethod) ? null : p.version(),
                Map.of(), p.escapeUriAttributes(), true, p.includeContentType(),
                p.htmlVersion(), p.allowDuplicateNames(), p.undeclarePrefixes(),
                p.normalizationForm(), null, p.suppressIndentation()
        );
        StringWriter sw = new StringWriter();
        XmlSerializer nodeSer = new XmlSerializer(sw, nodeProps);
        if (item instanceof NodeItem ni) {
            CopyRuntime.serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), true, nodeSer);
        } else if (item instanceof StreamedNodeItem sni) {
            CopyRuntime.serializeStreamedNode(sni, true, nodeSer);
        }
        nodeSer.ensureDocumentEnded();
        return sw.toString();
    }

    private static void appendJsonSequenceValue(Sequence val, boolean allowDuplicateNames, boolean checkDuplicates,
                                                boolean escapeSlash, OutputProperties props, StringBuilder sb) {
        if (val == null || val.isEmpty()) {
            sb.append("null");
        } else if (val.size() == 1) {
            appendJson(val.head(), allowDuplicateNames, checkDuplicates, escapeSlash, props, sb);
        } else {
            sb.append('[');
            SequenceIterator it = val.iterate();
            boolean first = true;
            while (it.hasNext()) {
                if (!first) sb.append(',');
                first = false;
                appendJson(it.next(), allowDuplicateNames, checkDuplicates, escapeSlash, props, sb);
            }
            sb.append(']');
        }
    }

    public static void escapeJsonString(String s, StringBuilder sb) {
        escapeJsonString(s, sb, Map.of(), true);
    }

    public static void escapeJsonString(String s, StringBuilder sb, Map<String, String> charMaps) {
        escapeJsonString(s, sb, charMaps, true);
    }

    private static void escapeJsonString(String s, StringBuilder sb, Map<String, String> charMaps, boolean escapeSlash) {
        sb.append('"');
        if (s != null) {
            boolean hasMaps = charMaps != null && !charMaps.isEmpty();
            int len = s.length();
            for (int i = 0; i < len; ) {
                int cp = s.codePointAt(i);
                int count = Character.charCount(cp);
                String chStr = s.substring(i, i + count);
                if (hasMaps) {
                    String mapped = charMaps.get(chStr);
                    if (mapped != null) {
                        sb.append(mapped);
                        i += count;
                        continue;
                    }
                }
                switch (cp) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '/' -> sb.append(escapeSlash ? "\\/" : "/");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (cp < 0x20) {
                            sb.append(String.format("\\u%04x", cp));
                        } else {
                            sb.appendCodePoint(cp);
                        }
                    }
                }
                i += count;
            }
        }
        sb.append('"');
    }
}

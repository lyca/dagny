// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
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
import de.lyca.dagny.runtime.xdm.Sequence;

import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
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

    public static String serializeJson(Sequence seq, OutputProperties properties) {
        if (seq == null || seq.isEmpty()) {
            return "null";
        }
        if (seq.size() > 1) {
            throw new XsltDynamicError("SERE0023",
                    "Cannot serialize a sequence of length > 1 with JSON output method");
        }
        OutputProperties props = properties != null ? properties : OutputProperties.DEFAULT;
        return serializeJson(seq.head(), props.allowDuplicateNames(), props, false);
    }

    public static String serializeJson(Item item, OutputProperties properties) {
        OutputProperties props = properties != null ? properties : OutputProperties.DEFAULT;
        return serializeJson(item, props.allowDuplicateNames(), props, true);
    }

    private static String serializeJson(Item item, boolean allowDuplicateNames, OutputProperties props) {
        return serializeJson(item, allowDuplicateNames, props, true);
    }

    private static String serializeJson(Item item, boolean allowDuplicateNames, OutputProperties props,
                                        boolean escapeSlash) {
        StringBuilder sb = new StringBuilder();
        CharsetEncoder encoder = createEncoder(props != null ? props.encoding() : null);
        appendJson(item, allowDuplicateNames, true, escapeSlash, props, encoder, sb);
        return sb.toString();
    }

    public static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, true, false, false, OutputProperties.DEFAULT, null, sb);
        return sb.toString();
    }

    private static CharsetEncoder createEncoder(String encoding) {
        if (encoding == null || encoding.isBlank()) {
            return null;
        }
        try {
            Charset cs = Charset.forName(encoding.trim());
            String canonical = cs.name();
            if (canonical.toUpperCase().startsWith("UTF-")) {
                return null;
            }
            return cs.newEncoder();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean canEncode(CharsetEncoder encoder, int cp) {
        if (encoder == null) {
            return true;
        }
        return cp <= 0xFFFF
                ? encoder.canEncode((char) cp)
                : encoder.canEncode(Character.toString(cp));
    }

    private static void appendJson(Item item, boolean allowDuplicateNames, boolean checkDuplicates,
                                   boolean escapeSlash, OutputProperties props, CharsetEncoder encoder, StringBuilder sb) {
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
                escapeJsonString(keyStr, sb, charMaps, escapeSlash, encoder);
                sb.append(':');
                appendJsonSequenceValue(entry.getValue(), allowDuplicateNames, checkDuplicates, escapeSlash, props, encoder, sb);
            }
            sb.append('}');
        } else if (item instanceof ArrayItem arr) {
            sb.append('[');
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(',');
                appendJsonSequenceValue(arr.get(i), allowDuplicateNames, checkDuplicates, escapeSlash, props, encoder, sb);
            }
            sb.append(']');
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof DoubleValue dv) {
            double d = dv.asDouble();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new XsltDynamicError("SERE0020", "Cannot serialize " + dv.stringValue() + " with JSON output method");
            }
            sb.append(dv.stringValue());
        } else if (item instanceof FloatValue fv) {
            float f = fv.asFloat();
            if (Float.isNaN(f) || Float.isInfinite(f)) {
                throw new XsltDynamicError("SERE0020", "Cannot serialize " + fv.stringValue() + " with JSON output method");
            }
            sb.append(fv.stringValue());
        } else if (item instanceof IntegerItem || item instanceof DecimalValue) {
            sb.append(item.stringValue());
        } else if (item instanceof NodeItem || item instanceof StreamedNodeItem) {
            String serializedNode = serializeNodeForJson(item, props);
            escapeJsonString(serializedNode, sb, charMaps, escapeSlash, encoder);
        } else if (item instanceof FunctionItem) {
            throw new XsltDynamicError("SERE0021", "Cannot serialize function item with JSON output method");
        } else {
            escapeJsonString(item.stringValue(), sb, charMaps, escapeSlash, encoder);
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
                                                boolean escapeSlash, OutputProperties props, CharsetEncoder encoder, StringBuilder sb) {
        if (val == null || val.isEmpty()) {
            sb.append("null");
        } else if (val.size() == 1) {
            appendJson(val.head(), allowDuplicateNames, checkDuplicates, escapeSlash, props, encoder, sb);
        } else {
            throw new XsltDynamicError("SERE0023",
                    "Cannot serialize a sequence of length > 1 with JSON output method");
        }
    }

    public static void escapeJsonString(String s, StringBuilder sb) {
        escapeJsonString(s, sb, Map.of(), true, null);
    }

    public static void escapeJsonString(String s, StringBuilder sb, Map<String, String> charMaps) {
        escapeJsonString(s, sb, charMaps, true, null);
    }

    private static void escapeJsonString(String s, StringBuilder sb, Map<String, String> charMaps,
                                         boolean escapeSlash, CharsetEncoder encoder) {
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
                        if (cp < 0x20 || !canEncode(encoder, cp)) {
                            if (cp <= 0xFFFF) {
                                sb.append(String.format("\\u%04x", cp));
                            } else {
                                sb.append(String.format("\\u%04x\\u%04x",
                                        (int) Character.highSurrogate(cp),
                                        (int) Character.lowSurrogate(cp)));
                            }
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

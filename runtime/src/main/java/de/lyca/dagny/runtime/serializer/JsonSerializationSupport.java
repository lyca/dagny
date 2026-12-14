// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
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
import java.nio.CharBuffer;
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
            throw new DynamicError("SERE0023",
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
        String encoding = props != null ? props.encoding() : null;
        int maxEncodable = maxEncodableFor(encoding);
        CharsetEncoder encoder = maxEncodable == -1 ? createEncoder(encoding) : null;
        if (maxEncodable == -1) {
            maxEncodable = 0x10FFFF;
        }
        CharMapTable charMapTable = props != null ? CharMapTable.from(props.characterMaps()) : null;
        appendJson(item, allowDuplicateNames, true, escapeSlash, props, charMapTable, encoder, maxEncodable, sb);
        return sb.toString();
    }

    public static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, true, false, false, OutputProperties.DEFAULT, null, null, 0x10FFFF, sb);
        return sb.toString();
    }

    /**
     * Returns fast-path max encodable codepoint for common charsets, or {@code -1} if a {@link CharsetEncoder} is needed.
     */
    private static int maxEncodableFor(String encoding) {
        if (encoding == null || encoding.isBlank()) {
            return 0x10FFFF;
        }
        try {
            Charset cs = Charset.forName(encoding.trim());
            String canonical = cs.name();
            if ("UTF-8".equalsIgnoreCase(canonical) || canonical.toUpperCase().startsWith("UTF-")) {
                return 0x10FFFF;
            }
            if ("US-ASCII".equalsIgnoreCase(canonical)) {
                return 0x7F;
            }
            if ("ISO-8859-1".equalsIgnoreCase(canonical)) {
                return 0xFF;
            }
            return -1;
        } catch (Exception e) {
            return 0x10FFFF;
        }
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

    private static boolean canEncodeWithEncoder(CharsetEncoder encoder, int cp) {
        if (cp <= 0xFFFF) {
            return encoder.canEncode((char) cp);
        }
        return encoder.canEncode(CharBuffer.wrap(new char[]{Character.highSurrogate(cp), Character.lowSurrogate(cp)}));
    }

    private static void appendJson(Item item, boolean allowDuplicateNames, boolean checkDuplicates,
                                   boolean escapeSlash, OutputProperties props, CharMapTable charMaps,
                                   CharsetEncoder encoder, int maxEncodable, StringBuilder sb) {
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
                    throw new DynamicError("SERE0022", "Duplicate key in JSON map serialization: " + keyStr);
                }
                if (!first) sb.append(',');
                first = false;
                escapeJsonString(keyStr, sb, charMaps, escapeSlash, encoder, maxEncodable);
                sb.append(':');
                appendJsonSequenceValue(entry.getValue(), allowDuplicateNames, checkDuplicates, escapeSlash,
                        props, charMaps, encoder, maxEncodable, sb);
            }
            sb.append('}');
        } else if (item instanceof ArrayItem arr) {
            sb.append('[');
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(',');
                appendJsonSequenceValue(arr.get(i), allowDuplicateNames, checkDuplicates, escapeSlash,
                        props, charMaps, encoder, maxEncodable, sb);
            }
            sb.append(']');
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof DoubleValue dv) {
            double d = dv.asDouble();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new DynamicError("SERE0020", "Cannot serialize " + dv.stringValue() + " with JSON output method");
            }
            sb.append(dv.stringValue());
        } else if (item instanceof FloatValue fv) {
            float f = fv.asFloat();
            if (Float.isNaN(f) || Float.isInfinite(f)) {
                throw new DynamicError("SERE0020", "Cannot serialize " + fv.stringValue() + " with JSON output method");
            }
            sb.append(fv.stringValue());
        } else if (item instanceof IntegerItem || item instanceof DecimalValue) {
            sb.append(item.stringValue());
        } else if (item instanceof NodeItem || item instanceof StreamedNodeItem) {
            String serializedNode = serializeNodeForJson(item, props);
            escapeJsonString(serializedNode, sb, charMaps, escapeSlash, encoder, maxEncodable);
        } else if (item instanceof FunctionItem) {
            throw new DynamicError("SERE0021", "Cannot serialize function item with JSON output method");
        } else {
            escapeJsonString(item.stringValue(), sb, charMaps, escapeSlash, encoder, maxEncodable);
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
                                                boolean escapeSlash, OutputProperties props, CharMapTable charMaps,
                                                CharsetEncoder encoder, int maxEncodable, StringBuilder sb) {
        if (val == null || val.isEmpty()) {
            sb.append("null");
        } else if (val.size() == 1) {
            appendJson(val.head(), allowDuplicateNames, checkDuplicates, escapeSlash,
                    props, charMaps, encoder, maxEncodable, sb);
        } else {
            throw new DynamicError("SERE0023",
                    "Cannot serialize a sequence of length > 1 with JSON output method");
        }
    }

    public static void escapeJsonString(String s, StringBuilder sb) {
        escapeJsonString(s, sb, (CharMapTable) null, true, null, 0x10FFFF);
    }

    public static void escapeJsonString(String s, StringBuilder sb, Map<String, String> charMaps) {
        escapeJsonString(s, sb, CharMapTable.from(charMaps), true, null, 0x10FFFF);
    }

    private static void escapeJsonString(String s, StringBuilder sb, CharMapTable charMaps,
                                         boolean escapeSlash, CharsetEncoder encoder, int maxEncodable) {
        sb.append('"');
        if (s != null) {
            int len = s.length();
            int runStart = 0;
            int i = 0;
            while (i < len) {
                char c = s.charAt(i);
                if (charMaps == null && c >= 0x20 && c < 0x7F && c != '"' && c != '\\' && (!escapeSlash || c != '/')) {
                    if (encoder == null || encoder.canEncode(c)) {
                        i++;
                        continue;
                    }
                }

                int cp;
                int count;
                if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(s.charAt(i + 1))) {
                    cp = Character.toCodePoint(c, s.charAt(i + 1));
                    count = 2;
                } else {
                    cp = c;
                    count = 1;
                }

                if (charMaps != null) {
                    String mapped = charMaps.get(cp);
                    if (mapped != null) {
                        if (i > runStart) {
                            sb.append(s, runStart, i);
                        }
                        sb.append(mapped);
                        i += count;
                        runStart = i;
                        continue;
                    }
                }

                switch (cp) {
                    case '"' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\\"");
                        runStart = i + 1;
                    }
                    case '\\' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\\\");
                        runStart = i + 1;
                    }
                    case '/' -> {
                        if (escapeSlash) {
                            if (i > runStart) sb.append(s, runStart, i);
                            sb.append("\\/");
                            runStart = i + 1;
                        }
                    }
                    case '\b' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\b");
                        runStart = i + 1;
                    }
                    case '\f' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\f");
                        runStart = i + 1;
                    }
                    case '\n' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\n");
                        runStart = i + 1;
                    }
                    case '\r' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\r");
                        runStart = i + 1;
                    }
                    case '\t' -> {
                        if (i > runStart) sb.append(s, runStart, i);
                        sb.append("\\t");
                        runStart = i + 1;
                    }
                    default -> {
                        if (cp < 0x20 || cp > maxEncodable || (encoder != null && !canEncodeWithEncoder(encoder, cp))) {
                            if (i > runStart) sb.append(s, runStart, i);
                            if (cp <= 0xFFFF) {
                                appendJsonUnicodeEscape(sb, cp);
                            } else {
                                appendJsonUnicodeEscape(sb, Character.highSurrogate(cp));
                                appendJsonUnicodeEscape(sb, Character.lowSurrogate(cp));
                            }
                            runStart = i + count;
                        }
                    }
                }
                i += count;
            }
            if (runStart < len) {
                sb.append(s, runStart, len);
            }
        }
        sb.append('"');
    }

    private static void appendJsonUnicodeEscape(StringBuilder sb, int unit) {
        sb.append("\\u");
        sb.append(XmlTextEscaper.HEX_LOWER[(unit >>> 12) & 0xF]);
        sb.append(XmlTextEscaper.HEX_LOWER[(unit >>> 8) & 0xF]);
        sb.append(XmlTextEscaper.HEX_LOWER[(unit >>> 4) & 0xF]);
        sb.append(XmlTextEscaper.HEX_LOWER[unit & 0xF]);
    }
}

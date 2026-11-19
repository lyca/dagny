package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.*;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * JSON and adaptive item/sequence serialization support for {@code method="json"},
 * {@code method="adaptive"}, and {@code fn:serialize()}.
 */
public final class JsonSerializationSupport {

    private JsonSerializationSupport() {}

    public static String serializeJson(Item item, boolean allowDuplicateNames) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, allowDuplicateNames, true, sb);
        return sb.toString();
    }

    public static String serializeToJson(Item item) {
        StringBuilder sb = new StringBuilder();
        appendJson(item, true, false, sb);
        return sb.toString();
    }

    private static void appendJson(Item item, boolean allowDuplicateNames, boolean checkDuplicates, StringBuilder sb) {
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
                escapeJsonString(keyStr, sb);
                sb.append(':');
                appendJsonSequenceValue(entry.getValue(), allowDuplicateNames, checkDuplicates, sb);
            }
            sb.append('}');
        } else if (item instanceof ArrayItem arr) {
            sb.append('[');
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(',');
                appendJsonSequenceValue(arr.get(i), allowDuplicateNames, checkDuplicates, sb);
            }
            sb.append(']');
        } else if (item instanceof BooleanValue bv) {
            sb.append(bv.asBoolean() ? "true" : "false");
        } else if (item instanceof IntegerItem || item instanceof DoubleValue || item instanceof DecimalValue || item instanceof FloatValue) {
            sb.append(item.stringValue());
        } else {
            escapeJsonString(item.stringValue(), sb);
        }
    }

    private static void appendJsonSequenceValue(Sequence val, boolean allowDuplicateNames, boolean checkDuplicates, StringBuilder sb) {
        if (val == null || val.isEmpty()) {
            sb.append("null");
        } else if (val.size() == 1) {
            appendJson(val.head(), allowDuplicateNames, checkDuplicates, sb);
        } else {
            sb.append('[');
            SequenceIterator it = val.iterate();
            boolean first = true;
            while (it.hasNext()) {
                if (!first) sb.append(',');
                first = false;
                appendJson(it.next(), allowDuplicateNames, checkDuplicates, sb);
            }
            sb.append(']');
        }
    }

    public static void escapeJsonString(String s, StringBuilder sb) {
        sb.append('"');
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            sb.append(String.format("\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
        }
        sb.append('"');
    }
}

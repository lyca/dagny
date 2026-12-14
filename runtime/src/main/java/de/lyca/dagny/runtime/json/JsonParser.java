// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Implements XPath 3.1 fn:parse-json($json as xs:string?, $options as map(*)) as item()?.
 */
public final class JsonParser {

    private JsonParser() {}

    private record ParseOptions(boolean liberal, String duplicates, boolean escape, FunctionItem fallback, Sequence nullValue) {}

    public static Sequence parse(Sequence jsonSeq) {
        return parseInternal(jsonSeq, null, false);
    }

    public static Sequence parse(Sequence jsonSeq, Sequence optionsSeq) {
        return parseInternal(jsonSeq, optionsSeq, true);
    }

    public static void validateOptions(Sequence optionsSeq) {
        parseOptions(optionsSeq);
    }

    private static Sequence parseInternal(Sequence jsonSeq, Sequence optionsSeq, boolean hasOptions) {
        ParseOptions opts = hasOptions
                ? parseOptions(optionsSeq)
                : new ParseOptions(false, "use-first", false, null, EmptySequence.INSTANCE);

        String json = extractJsonString(jsonSeq);
        if (json == null) {
            return EmptySequence.INSTANCE;
        }
        return new Parser(json, opts.liberal(), opts.duplicates(), opts.escape(), opts.fallback(), opts.nullValue()).parse();
    }

    private static String extractJsonString(Sequence jsonSeq) {
        if (jsonSeq == null || jsonSeq.isEmpty()) {
            return null;
        }
        if (jsonSeq.size() > 1) {
            throw new TypeError("XPTY0004", "First argument to parse-json must be xs:string?");
        }
        Item head = jsonSeq.head();
        if (head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue
                || head instanceof NodeItem || head instanceof StreamedNodeItem) {
            return head.stringValue();
        }
        throw new TypeError("XPTY0004", "First argument to parse-json must be xs:string?, found " + head.getClass().getSimpleName());
    }

    private static ParseOptions parseOptions(Sequence optionsSeq) {
        if (optionsSeq == null || optionsSeq.size() != 1 || !(optionsSeq.head() instanceof MapItem mapItem)) {
            throw new TypeError("XPTY0004", "Options parameter must be a single map(*)");
        }
        boolean liberal = false;
        String duplicates = "use-first";
        boolean escape = false;
        FunctionItem fallback = null;
        Sequence nullValue = EmptySequence.INSTANCE;

        for (var entry : mapItem.asMap().entrySet()) {
            Item keyItem = entry.getKey();
            if (!(keyItem instanceof StringValue || keyItem instanceof UntypedAtomic || keyItem instanceof AnyUriValue)) {
                continue;
            }
            String key = keyItem.stringValue();
            Sequence val = entry.getValue();
            switch (key) {
                case "liberal" -> liberal = extractBooleanOption(val, "liberal");
                case "duplicates" -> {
                    String d = extractStringOption(val, "duplicates");
                    if (!d.equals("reject") && !d.equals("use-first") && !d.equals("use-last")) {
                        throw new DynamicError("FOJS0005", "Invalid duplicates option value: " + d);
                    }
                    duplicates = d;
                }
                case "escape" -> escape = extractBooleanOption(val, "escape");
                case "fallback" -> fallback = extractFallbackOption(val);
                case "null" -> nullValue = val != null ? val : EmptySequence.INSTANCE;
                default -> {
                    // Unrecognized options are permitted and ignored per XPath 3.1 F&O 17.5.2
                }
            }
        }
        if (escape && fallback != null) {
            throw new DynamicError("FOJS0005", "Options 'escape' and 'fallback' cannot both be specified");
        }
        return new ParseOptions(liberal, duplicates, escape, fallback, nullValue);
    }

    private static boolean extractBooleanOption(Sequence val, String name) {
        if (val == null || val.size() != 1) {
            throw new TypeError("XPTY0004", "Option '" + name + "' must be xs:boolean");
        }
        Item head = val.head();
        if (head instanceof BooleanValue bv) {
            return bv.asBoolean();
        }
        if (head instanceof UntypedAtomic ua) {
            String s = ua.stringValue().trim();
            if ("true".equals(s) || "1".equals(s)) return true;
            if ("false".equals(s) || "0".equals(s)) return false;
        }
        throw new TypeError("XPTY0004", "Option '" + name + "' must be xs:boolean");
    }

    private static String extractStringOption(Sequence val, String name) {
        if (val == null || val.size() != 1) {
            throw new TypeError("XPTY0004", "Option '" + name + "' must be xs:string");
        }
        Item head = val.head();
        if (head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue) {
            return head.stringValue();
        }
        throw new TypeError("XPTY0004", "Option '" + name + "' must be xs:string");
    }

    private static FunctionItem extractFallbackOption(Sequence val) {
        if (val == null || val.size() != 1 || !(val.head() instanceof FunctionItem fi)
                || fi instanceof MapItem || fi instanceof ArrayItem) {
            throw new TypeError("XPTY0004", "Option 'fallback' must match function(xs:string) as xs:string");
        }
        if (fi.arity() != -1 && fi.arity() != 1) {
            throw new TypeError("XPTY0004", "Option 'fallback' must have arity 1");
        }
        List<SequenceType> paramTypes = fi.parameterTypes();
        if (paramTypes != null) {
            if (paramTypes.size() != 1 || !SequenceType.STRING.isSubtypeOf(paramTypes.get(0))) {
                throw new TypeError("XPTY0004", "Option 'fallback' parameter must accept xs:string");
            }
        }
        SequenceType retType = fi.returnType();
        if (retType != null && !isCompatibleWithStringReturn(retType)) {
            throw new TypeError("XPTY0004", "Option 'fallback' return type must be compatible with xs:string");
        }
        return fi;
    }

    private static boolean isCompatibleWithStringReturn(SequenceType retType) {
        if (retType.occurrence() == Occurrence.EMPTY) {
            return false;
        }
        ItemType it = retType.itemType();
        if (it == null || it == AnyItemType.INSTANCE) {
            return true;
        }
        if (it == AtomicItemType.ANY_ATOMIC_TYPE || it == AtomicItemType.UNTYPED_ATOMIC || it == AtomicItemType.ANY_URI) {
            return true;
        }
        if (it.isSubtypeOf(AtomicItemType.STRING)) {
            return true;
        }
        return it.isSubtypeOf(AnyNodeType.INSTANCE);
    }

    private static final class Parser {
        private final String input;
        private final int length;
        private final boolean liberal;
        private final String duplicates;
        private final boolean escape;
        private final FunctionItem fallback;
        private final Sequence nullValue;
        private int pos = 0;

        Parser(String input, boolean liberal, String duplicates, boolean escape, FunctionItem fallback, Sequence nullValue) {
            this.input = input;
            this.length = input.length();
            this.liberal = liberal;
            this.duplicates = duplicates;
            this.escape = escape;
            this.fallback = fallback;
            this.nullValue = nullValue;
        }

        Sequence parse() {
            skipWhitespace();
            if (pos >= length) {
                throw new DynamicError("FOJS0001", "Empty or whitespace-only JSON input");
            }
            Sequence result = parseValue();
            skipWhitespace();
            if (pos < length) {
                throw new DynamicError("FOJS0001", "Extra content after JSON value: " + input.substring(pos));
            }
            return result != null ? result : EmptySequence.INSTANCE;
        }

        private void skipWhitespace() {
            while (pos < length) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        private sealed interface ContainerFrame permits ObjectFrame, ArrayFrame {}

        private static final class ObjectFrame implements ContainerFrame {
            final MapItem.Builder builder = MapItem.builder();
            MapItem.ItemKey pendingKey;
        }

        private static final class ArrayFrame implements ContainerFrame {
            final ArrayItem.Builder builder = ArrayItem.builder();
        }

        private Sequence parseValue() {
            ArrayDeque<ContainerFrame> stack = new ArrayDeque<>();
            while (true) {
                skipWhitespace();
                if (pos >= length) {
                    throw new DynamicError("FOJS0001", "Unexpected end of JSON input");
                }
                Sequence completed;
                char c = input.charAt(pos);
                if (c == '{') {
                    pos++; // consume '{'
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == '}') {
                        pos++; // consume '}'
                        completed = MapItem.EMPTY;
                    } else {
                        ObjectFrame frame = new ObjectFrame();
                        stack.push(frame);
                        readObjectKeyAndColon(frame);
                        continue;
                    }
                } else if (c == '[') {
                    pos++; // consume '['
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == ']') {
                        pos++; // consume ']'
                        completed = ArrayItem.EMPTY;
                    } else {
                        stack.push(new ArrayFrame());
                        continue;
                    }
                } else if (c == '"') {
                    completed = StringValue.of(parseStringContent());
                } else if (c == '-' || (c >= '0' && c <= '9') || (liberal && c == '+')) {
                    completed = parseNumber();
                } else if (c == 't' || c == 'f') {
                    completed = parseBoolean();
                } else if (c == 'n') {
                    completed = parseNull();
                } else {
                    throw new DynamicError("FOJS0001", "Unexpected character in JSON: '" + c + "'");
                }

                // Deliver completed value up the container stack
                while (true) {
                    Sequence val = completed != null ? completed : EmptySequence.INSTANCE;
                    if (stack.isEmpty()) {
                        return val;
                    }
                    ContainerFrame top = stack.peek();
                    if (top instanceof ObjectFrame obj) {
                        if (obj.pendingKey != null) {
                            obj.builder.put(obj.pendingKey, val);
                            obj.pendingKey = null;
                        }
                        skipWhitespace();
                        if (pos >= length) {
                            throw new DynamicError("FOJS0001", "Unterminated JSON object");
                        }
                        char next = input.charAt(pos);
                        if (next == ',') {
                            pos++;
                            skipWhitespace();
                            if (pos < length && input.charAt(pos) == '}') {
                                if (liberal) {
                                    pos++;
                                    stack.pop();
                                    completed = obj.builder.build();
                                    continue;
                                } else {
                                    throw new DynamicError("FOJS0001", "Trailing comma in JSON object");
                                }
                            }
                            readObjectKeyAndColon(obj);
                            break;
                        } else if (next == '}') {
                            pos++;
                            stack.pop();
                            completed = obj.builder.build();
                        } else {
                            throw new DynamicError("FOJS0001", "Expected ',' or '}' in JSON object, found '" + next + "'");
                        }
                    } else {
                        ArrayFrame arr = (ArrayFrame) top;
                        arr.builder.add(val);
                        skipWhitespace();
                        if (pos >= length) {
                            throw new DynamicError("FOJS0001", "Unterminated JSON array");
                        }
                        char next = input.charAt(pos);
                        if (next == ',') {
                            pos++;
                            skipWhitespace();
                            if (pos < length && input.charAt(pos) == ']') {
                                if (liberal) {
                                    pos++;
                                    stack.pop();
                                    completed = arr.builder.build();
                                    continue;
                                } else {
                                    throw new DynamicError("FOJS0001", "Trailing comma in JSON array");
                                }
                            }
                            break;
                        } else if (next == ']') {
                            pos++;
                            stack.pop();
                            completed = arr.builder.build();
                        } else {
                            throw new DynamicError("FOJS0001", "Expected ',' or ']' in JSON array, found '" + next + "'");
                        }
                    }
                }
            }
        }

        private void readObjectKeyAndColon(ObjectFrame obj) {
            skipWhitespace();
            if (pos >= length || input.charAt(pos) != '"') {
                throw new DynamicError("FOJS0001", "Expected string key in JSON object");
            }
            String keyStr = parseStringContent();
            skipWhitespace();
            if (pos >= length || input.charAt(pos) != ':') {
                throw new DynamicError("FOJS0001", "Expected ':' after key in JSON object");
            }
            pos++; // consume ':'
            skipWhitespace();

            MapItem.ItemKey itemKey = new MapItem.ItemKey(StringValue.of(keyStr));
            boolean isDup = obj.builder.containsKey(itemKey);
            if (isDup && duplicates.equals("reject")) {
                throw new DynamicError("FOJS0003", "Duplicate key in JSON object: " + keyStr);
            }
            obj.pendingKey = (isDup && duplicates.equals("use-first")) ? null : itemKey;
        }

        private String parseStringContent() {
            if (pos >= length || input.charAt(pos) != '"') {
                throw new DynamicError("FOJS0001", "Expected '\"' at start of string");
            }
            pos++; // consume '"'
            StringBuilder out = new StringBuilder();

            while (pos < length) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return out.toString();
                }
                if (c < 0x20) {
                    throw new DynamicError("FOJS0001", "Unescaped control character in JSON string: " + (int) c);
                }
                if (c == '\\') {
                    if (pos >= length) {
                        throw new DynamicError("FOJS0001", "Trailing backslash in JSON string");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append(escape ? "\\\\" : "\\");
                        case '/' -> out.append('/');
                        case 'b' -> appendNonXmlControl(out, "\\b");
                        case 'f' -> appendNonXmlControl(out, "\\f");
                        case 'n' -> out.append(escape ? "\\n" : "\n");
                        case 'r' -> out.append(escape ? "\\r" : "\r");
                        case 't' -> out.append(escape ? "\\t" : "\t");
                        case 'u' -> parseUnicodeEscape(out);
                        default -> throw new DynamicError("FOJS0001", "Invalid escape sequence: \\" + esc);
                    }
                } else if (Character.isHighSurrogate(c)) {
                    if (pos < length && Character.isLowSurrogate(input.charAt(pos))) {
                        out.append(c).append(input.charAt(pos++));
                    } else {
                        appendInvalidXmlChar(out, c);
                    }
                } else if (Character.isLowSurrogate(c) || c == 0xFFFE || c == 0xFFFF) {
                    appendInvalidXmlChar(out, c);
                } else {
                    out.append(c);
                }
            }
            throw new DynamicError("FOJS0001", "Unclosed string in JSON");
        }

        private void parseUnicodeEscape(StringBuilder out) {
            if (pos + 4 > length) {
                throw new DynamicError("FOJS0001", "Short unicode escape sequence in JSON string");
            }
            String hex = input.substring(pos, pos + 4);
            int cp;
            try {
                cp = Integer.parseInt(hex, 16);
            } catch (NumberFormatException e) {
                throw new DynamicError("FOJS0001", "Invalid hex digits in unicode escape: " + hex);
            }
            pos += 4;

            if (Character.isHighSurrogate((char) cp) && pos + 6 <= length
                    && input.charAt(pos) == '\\' && input.charAt(pos + 1) == 'u') {
                String hexLow = input.substring(pos + 2, pos + 6);
                try {
                    int low = Integer.parseInt(hexLow, 16);
                    if (Character.isLowSurrogate((char) low)) {
                        pos += 6;
                        out.appendCodePoint(Character.toCodePoint((char) cp, (char) low));
                        return;
                    }
                } catch (NumberFormatException ignored) {}
            }

            switch (cp) {
                case '\\' -> out.append(escape ? "\\\\" : "\\");
                case '\b' -> appendNonXmlControl(out, "\\b");
                case '\f' -> appendNonXmlControl(out, "\\f");
                case '\n' -> out.append(escape ? "\\n" : "\n");
                case '\r' -> out.append(escape ? "\\r" : "\r");
                case '\t' -> out.append(escape ? "\\t" : "\t");
                default -> {
                    if (!isValidXml10(cp)) {
                        appendInvalidXmlChar(out, cp);
                    } else {
                        out.append((char) cp);
                    }
                }
            }
        }

        private void appendNonXmlControl(StringBuilder out, String esc) {
            if (escape) {
                out.append(esc);
            } else if (fallback != null) {
                out.append(callFallback(esc));
            } else {
                out.append('\uFFFD');
            }
        }

        private void appendInvalidXmlChar(StringBuilder out, int cp) {
            String esc = String.format("\\u%04X", cp);
            if (escape) {
                out.append(esc);
            } else if (fallback != null) {
                out.append(callFallback(esc));
            } else {
                out.append('\uFFFD');
            }
        }

        private String callFallback(String esc) {
            Sequence res = fallback.invoke(List.of(StringValue.of(esc)));
            if (res == null || res.size() != 1) {
                throw new TypeError("XPTY0004", "Fallback function must return a single xs:string");
            }
            Item head = res.head();
            if (head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue
                    || head instanceof NodeItem || head instanceof StreamedNodeItem) {
                return head.stringValue();
            }
            throw new TypeError("XPTY0004", "Fallback function must return xs:string, found " + head.getClass().getSimpleName());
        }

        private static boolean isValidXml10(int cp) {
            return cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || (cp >= 0x10000 && cp <= 0x10FFFF);
        }

        private Sequence parseNumber() {
            int start = pos;
            if (pos < length && input.charAt(pos) == '+') {
                if (!liberal) {
                    throw new DynamicError("FOJS0001", "Leading '+' in JSON number not allowed");
                }
                pos++;
            } else if (pos < length && input.charAt(pos) == '-') {
                pos++;
            }

            int intStart = pos;
            while (pos < length && Character.isDigit(input.charAt(pos))) {
                pos++;
            }
            int intLen = pos - intStart;
            if (intLen == 0) {
                throw new DynamicError("FOJS0001", "Invalid JSON number: missing integer digits");
            }
            if (intLen > 1 && input.charAt(intStart) == '0' && !liberal) {
                throw new DynamicError("FOJS0001", "Leading zeroes in JSON number not allowed");
            }

            if (pos < length && input.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                while (pos < length && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
                if (pos == fracStart) {
                    throw new DynamicError("FOJS0001", "Trailing decimal point in JSON number");
                }
            }

            if (pos < length && (input.charAt(pos) == 'e' || input.charAt(pos) == 'E')) {
                pos++;
                if (pos < length && (input.charAt(pos) == '+' || input.charAt(pos) == '-')) {
                    pos++;
                }
                int expStart = pos;
                while (pos < length && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
                if (pos == expStart) {
                    throw new DynamicError("FOJS0001", "Missing digits in exponent of JSON number");
                }
            }

            if (pos < length && Character.isLetter(input.charAt(pos))) {
                throw new DynamicError("FOJS0001", "Invalid alphanumeric character in JSON number");
            }

            String numStr = input.substring(start, pos);
            if (numStr.startsWith("+")) {
                numStr = numStr.substring(1);
            }
            try {
                return DoubleValue.of(Double.parseDouble(numStr));
            } catch (NumberFormatException e) {
                throw new DynamicError("FOJS0001", "Failed to parse JSON number: " + numStr);
            }
        }

        private BooleanValue parseBoolean() {
            if (input.startsWith("true", pos)) {
                pos += 4;
                return BooleanValue.TRUE;
            } else if (input.startsWith("false", pos)) {
                pos += 5;
                return BooleanValue.FALSE;
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }

        private Sequence parseNull() {
            if (input.startsWith("null", pos)) {
                pos += 4;
                if (nullValue instanceof FunctionItem fi && fi.arity() == 0) {
                    return fi.invoke(List.of());
                }
                return nullValue;
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }
    }
}

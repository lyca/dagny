package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.*;

import java.util.*;

/**
 * Implements XPath 3.1 fn:parse-json($json as xs:string?, $options as map(*)) as item()?.
 */
public final class JsonParser {

    private JsonParser() {}

    public static Sequence parse(Sequence jsonSeq, Sequence optionsSeq) {
        if (jsonSeq == null || jsonSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String json = jsonSeq.head().stringValue();
        if (json == null) {
            return EmptySequence.INSTANCE;
        }

        boolean liberal = false;
        String duplicates = "use-first";
        boolean escape = false;
        FunctionItem fallback = null;
        Sequence nullValue = EmptySequence.INSTANCE;

        if (optionsSeq != null && !optionsSeq.isEmpty()) {
            if (!(optionsSeq.head() instanceof MapItem mapItem)) {
                throw new XsltTypeError("XPTY0004", "Options parameter must be a map");
            }
            for (var entry : mapItem.asMap().entrySet()) {
                String key = entry.getKey().stringValue();
                Sequence val = entry.getValue();
                switch (key) {
                    case "liberal" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof BooleanValue bv)) {
                            throw new XsltTypeError("XPTY0004", "Option 'liberal' must be xs:boolean");
                        }
                        liberal = bv.asBoolean();
                    }
                    case "duplicates" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof StringValue sv)) {
                            throw new XsltTypeError("XPTY0004", "Option 'duplicates' must be xs:string");
                        }
                        String d = sv.stringValue();
                        if (!d.equals("reject") && !d.equals("use-first") && !d.equals("use-last")) {
                            throw new XsltDynamicError("FOJS0005", "Invalid duplicates option value: " + d);
                        }
                        duplicates = d;
                    }
                    case "escape" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof BooleanValue bv)) {
                            throw new XsltTypeError("XPTY0004", "Option 'escape' must be xs:boolean");
                        }
                        escape = bv.asBoolean();
                    }
                    case "fallback" -> {
                        if (val != null && !val.isEmpty()) {
                            if (!(val.head() instanceof FunctionItem fi)) {
                                throw new XsltTypeError("XPTY0004", "Option 'fallback' must be a function item");
                            }
                            fallback = fi;
                        }
                    }
                    case "null" -> {
                        nullValue = val != null ? val : EmptySequence.INSTANCE;
                    }
                    default -> {
                        // Other options or user options are permitted or ignored per spec
                    }
                }
            }
        }

        return new Parser(json, liberal, duplicates, escape, fallback, nullValue).parse();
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
                throw new XsltDynamicError("FOJS0001", "Empty or whitespace-only JSON input");
            }
            Sequence result = parseValue();
            skipWhitespace();
            if (pos < length) {
                throw new XsltDynamicError("FOJS0001", "Extra content after JSON value: " + input.substring(pos));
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

        private Sequence parseValue() {
            skipWhitespace();
            if (pos >= length) {
                throw new XsltDynamicError("FOJS0001", "Unexpected end of JSON input");
            }
            char c = input.charAt(pos);
            if (c == '{') {
                return parseObject();
            } else if (c == '[') {
                return parseArray();
            } else if (c == '"') {
                return parseString();
            } else if (c == '-' || (c >= '0' && c <= '9') || (liberal && c == '+')) {
                return parseNumber();
            } else if (c == 't' || c == 'f') {
                return parseBoolean();
            } else if (c == 'n') {
                return parseNull();
            } else {
                throw new XsltDynamicError("FOJS0001", "Unexpected character in JSON: '" + c + "'");
            }
        }

        private MapItem parseObject() {
            pos++; // consume '{'
            skipWhitespace();
            if (pos < length && input.charAt(pos) == '}') {
                pos++; // consume '}'
                return MapItem.EMPTY;
            }

            Map<MapItem.ItemKey, Sequence> entries = new LinkedHashMap<>();
            Set<String> seenKeys = new HashSet<>();

            while (true) {
                skipWhitespace();
                if (pos >= length || input.charAt(pos) != '"') {
                    throw new XsltDynamicError("FOJS0001", "Expected string key in JSON object");
                }
                ParsedString parsedKey = parseStringContent();
                skipWhitespace();
                if (pos >= length || input.charAt(pos) != ':') {
                    throw new XsltDynamicError("FOJS0001", "Expected ':' after key in JSON object");
                }
                pos++; // consume ':'
                skipWhitespace();

                boolean isDup = !seenKeys.add(parsedKey.decoded);
                if (isDup && duplicates.equals("reject")) {
                    throw new XsltDynamicError("FOJS0003", "Duplicate key in JSON object: " + parsedKey.decoded);
                }

                Sequence val = parseValue();

                if (isDup && duplicates.equals("use-first")) {
                    // Do not overwrite first
                } else {
                    entries.put(new MapItem.ItemKey(StringValue.of(parsedKey.decoded)), val != null ? val : EmptySequence.INSTANCE);
                }

                skipWhitespace();
                if (pos >= length) {
                    throw new XsltDynamicError("FOJS0001", "Unterminated JSON object");
                }
                char next = input.charAt(pos);
                if (next == ',') {
                    pos++;
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == '}') {
                        if (liberal) {
                            pos++;
                            break;
                        } else {
                            throw new XsltDynamicError("FOJS0001", "Trailing comma in JSON object");
                        }
                    }
                } else if (next == '}') {
                    pos++;
                    break;
                } else {
                    throw new XsltDynamicError("FOJS0001", "Expected ',' or '}' in JSON object, found '" + next + "'");
                }
            }
            return new MapItem(entries);
        }

        private ArrayItem parseArray() {
            pos++; // consume '['
            skipWhitespace();
            if (pos < length && input.charAt(pos) == ']') {
                pos++; // consume ']'
                return ArrayItem.EMPTY;
            }

            List<Sequence> members = new ArrayList<>();
            while (true) {
                skipWhitespace();
                Sequence val = parseValue();
                members.add(val != null ? val : EmptySequence.INSTANCE);

                skipWhitespace();
                if (pos >= length) {
                    throw new XsltDynamicError("FOJS0001", "Unterminated JSON array");
                }
                char next = input.charAt(pos);
                if (next == ',') {
                    pos++;
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == ']') {
                        if (liberal) {
                            pos++;
                            break;
                        } else {
                            throw new XsltDynamicError("FOJS0001", "Trailing comma in JSON array");
                        }
                    }
                } else if (next == ']') {
                    pos++;
                    break;
                } else {
                    throw new XsltDynamicError("FOJS0001", "Expected ',' or ']' in JSON array, found '" + next + "'");
                }
            }
            return new ArrayItem(members);
        }

        private StringValue parseString() {
            ParsedString parsed = parseStringContent();
            return StringValue.of(parsed.decoded);
        }

        private record ParsedString(String content, String decoded, boolean escaped) {}

        private ParsedString parseStringContent() {
            if (pos >= length || input.charAt(pos) != '"') {
                throw new XsltDynamicError("FOJS0001", "Expected '\"' at start of string");
            }
            pos++; // consume '"'
            StringBuilder content = new StringBuilder();
            StringBuilder decoded = new StringBuilder();
            boolean hasEscaped = false;

            while (pos < length) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return new ParsedString(content.toString(), decoded.toString(), hasEscaped);
                }
                if (c < 0x20) {
                    throw new XsltDynamicError("FOJS0001", "Unescaped control character in JSON string: " + (int) c);
                }
                if (c == '\\') {
                    if (pos >= length) {
                        throw new XsltDynamicError("FOJS0001", "Trailing backslash in JSON string");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> { content.append('"'); decoded.append('"'); }
                        case '\\' -> { content.append('\\'); decoded.append('\\'); }
                        case '/' -> { content.append('/'); decoded.append('/'); }
                        case 'b' -> {
                            decoded.append('\b');
                            content.append("\\b");
                        }
                        case 'f' -> {
                            decoded.append('\f');
                            content.append("\\f");
                        }
                        case 'n' -> { content.append("\\n"); decoded.append('\n'); }
                        case 'r' -> { content.append("\\r"); decoded.append('\r'); }
                        case 't' -> { content.append("\\t"); decoded.append('\t'); }
                        case 'u' -> {
                            if (pos + 4 > length) {
                                throw new XsltDynamicError("FOJS0001", "Short unicode escape sequence in JSON string");
                            }
                            String hex = input.substring(pos, pos + 4);
                            int cp;
                            try {
                                cp = Integer.parseInt(hex, 16);
                            } catch (NumberFormatException e) {
                                throw new XsltDynamicError("FOJS0001", "Invalid hex digits in unicode escape: " + hex);
                            }
                            pos += 4;

                            // High surrogate?
                            if (Character.isHighSurrogate((char) cp)) {
                                if (pos + 6 <= length && input.charAt(pos) == '\\' && input.charAt(pos + 1) == 'u') {
                                    String hexLow = input.substring(pos + 2, pos + 6);
                                    try {
                                        int low = Integer.parseInt(hexLow, 16);
                                        if (Character.isLowSurrogate((char) low)) {
                                            pos += 6;
                                            int fullCp = Character.toCodePoint((char) cp, (char) low);
                                            decoded.appendCodePoint(fullCp);
                                            content.appendCodePoint(fullCp);
                                            continue;
                                        }
                                    } catch (NumberFormatException ignored) {}
                                }
                            }

                            decoded.appendCodePoint(cp);
                            content.appendCodePoint(cp);
                        }
                        default -> throw new XsltDynamicError("FOJS0001", "Invalid escape sequence: \\" + esc);
                    }
                } else {
                    content.append(c);
                    decoded.append(c);
                }
            }
            throw new XsltDynamicError("FOJS0001", "Unclosed string in JSON");
        }

        private Sequence parseNumber() {
            int start = pos;
            if (pos < length && input.charAt(pos) == '+') {
                if (!liberal) {
                    throw new XsltDynamicError("FOJS0001", "Leading '+' in JSON number not allowed");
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
                throw new XsltDynamicError("FOJS0001", "Invalid JSON number: missing integer digits");
            }
            if (intLen > 1 && input.charAt(intStart) == '0' && !liberal) {
                throw new XsltDynamicError("FOJS0001", "Leading zeroes in JSON number not allowed");
            }

            if (pos < length && input.charAt(pos) == '.') {
                pos++;
                int fracStart = pos;
                while (pos < length && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
                if (pos == fracStart) {
                    throw new XsltDynamicError("FOJS0001", "Trailing decimal point in JSON number");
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
                    throw new XsltDynamicError("FOJS0001", "Missing digits in exponent of JSON number");
                }
            }

            if (pos < length && Character.isLetter(input.charAt(pos))) {
                throw new XsltDynamicError("FOJS0001", "Invalid alphanumeric character in JSON number");
            }

            String numStr = input.substring(start, pos);
            if (numStr.startsWith("+")) {
                numStr = numStr.substring(1);
            }
            try {
                double d = Double.parseDouble(numStr);
                return DoubleValue.of(d);
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FOJS0001", "Failed to parse JSON number: " + numStr);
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
                throw new XsltDynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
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
                throw new XsltDynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }
    }
}

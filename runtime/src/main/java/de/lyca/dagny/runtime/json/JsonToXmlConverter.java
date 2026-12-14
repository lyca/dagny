// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Implements XPath 3.1 fn:json-to-xml($json as xs:string?, $options as map(*)) as document-node()?.
 */
public final class JsonToXmlConverter {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";
    private static final char[] HEX_UPPER = "0123456789ABCDEF".toCharArray();

    private JsonToXmlConverter() {}

    public static Sequence convert(Sequence jsonSeq, Sequence optionsSeq) {
        if (jsonSeq == null || jsonSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String json = jsonSeq.head().stringValue();
        if (json == null) {
            return EmptySequence.INSTANCE;
        }

        boolean liberal = false;
        String duplicates = "retain";
        boolean validate = false;
        boolean escape = false;
        FunctionItem fallback = null;

        if (optionsSeq != null && !optionsSeq.isEmpty()) {
            if (!(optionsSeq.head() instanceof MapItem mapItem)) {
                throw new TypeError("XPTY0004", "Options parameter must be a map");
            }
            for (var entry : mapItem.asMap().entrySet()) {
                String key = entry.getKey().stringValue();
                Sequence val = entry.getValue();
                switch (key) {
                    case "liberal" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof BooleanValue bv)) {
                            throw new TypeError("XPTY0004", "Option 'liberal' must be xs:boolean");
                        }
                        liberal = bv.asBoolean();
                    }
                    case "duplicates" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof StringValue sv)) {
                            throw new TypeError("XPTY0004", "Option 'duplicates' must be xs:string");
                        }
                        String d = sv.stringValue();
                        if (!d.equals("reject") && !d.equals("retain") && !d.equals("use-first")) {
                            throw new DynamicError("FOJS0005", "Invalid duplicates option value: " + d);
                        }
                        duplicates = d;
                    }
                    case "validate" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof BooleanValue bv)) {
                            throw new TypeError("XPTY0004", "Option 'validate' must be xs:boolean");
                        }
                        validate = bv.asBoolean();
                        if (validate) {
                            throw new DynamicError("FOJS0004", "Schema validation is not supported");
                        }
                    }
                    case "escape" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof BooleanValue bv)) {
                            throw new TypeError("XPTY0004", "Option 'escape' must be xs:boolean");
                        }
                        escape = bv.asBoolean();
                    }
                    case "fallback" -> {
                        if (val == null || val.size() != 1 || !(val.head() instanceof FunctionItem fi) || fi.arity() != 1) {
                            throw new TypeError("XPTY0004", "Option 'fallback' must be a function of arity 1");
                        }
                        fallback = fi;
                    }
                    default -> throw new DynamicError("FOJS0005", "Unknown option: " + key);
                }
            }
        }

        if (escape && fallback != null) {
            throw new DynamicError("FOJS0005", "Cannot specify both escape=true() and fallback in fn:json-to-xml");
        }

        Controller ctrl = Controller.current();
        NamePool pool = ctrl != null ? ctrl.namePool() : NamePool.getDefault();
        String baseUri = DocumentRuntime.currentBaseUri(ctrl);

        Parser parser = new Parser(json, liberal, duplicates, escape, fallback, pool, baseUri);
        FlatNodeStore store = parser.parse();
        return Sequence.of(NodeItem.of(store, store.getDocumentNode()));
    }

    private static final class ContainerFrame {
        final boolean isObject;
        final boolean emit;
        final Set<String> seenKeys;

        ContainerFrame(boolean isObject, boolean emit, boolean trackDuplicates) {
            this.isObject = isObject;
            this.emit = emit;
            this.seenKeys = (isObject && emit && trackDuplicates) ? new HashSet<>() : null;
        }
    }

    private record ParsedString(String content, String decoded, boolean escaped) {}

    private static final class Parser {
        private final String input;
        private final int length;
        private final boolean liberal;
        private final String duplicates;
        private final boolean trackDuplicates;
        private final boolean escape;
        private final FunctionItem fallback;
        private final FlatNodeStoreBuilder builder;

        private final int mapCode;
        private final int arrayCode;
        private final int stringCode;
        private final int numberCode;
        private final int booleanCode;
        private final int nullCode;
        private final int keyAttrCode;
        private final int escapedAttrCode;
        private final int escapedKeyAttrCode;
        private final int emptyPrefixCode;
        private final int fnUriCode;

        private int pos = 0;

        private String nextKey;
        private boolean nextEscapedKey;
        private boolean nextEmit = true;

        Parser(String input, boolean liberal, String duplicates, boolean escape, FunctionItem fallback,
               NamePool pool, String baseUri) {
            this.input = input;
            this.length = input.length();
            this.liberal = liberal;
            this.duplicates = duplicates;
            this.trackDuplicates = !duplicates.equals("retain");
            this.escape = escape;
            this.fallback = fallback;
            this.builder = new FlatNodeStoreBuilder(pool);
            if (baseUri != null) {
                this.builder.setBaseUri(baseUri);
            }
            this.mapCode = pool.allocate("", FN_URI, "map");
            this.arrayCode = pool.allocate("", FN_URI, "array");
            this.stringCode = pool.allocate("", FN_URI, "string");
            this.numberCode = pool.allocate("", FN_URI, "number");
            this.booleanCode = pool.allocate("", FN_URI, "boolean");
            this.nullCode = pool.allocate("", FN_URI, "null");
            this.keyAttrCode = pool.allocate("", "", "key");
            this.escapedAttrCode = pool.allocate("", "", "escaped");
            this.escapedKeyAttrCode = pool.allocate("", "", "escaped-key");
            this.emptyPrefixCode = pool.allocatePrefixCode("");
            this.fnUriCode = pool.allocateUriCode(FN_URI);
        }

        FlatNodeStore parse() {
            skipWhitespace();
            if (pos >= length) {
                throw new DynamicError("FOJS0001", "JSON input is empty");
            }
            builder.startDocument();
            parseRootIterative();
            skipWhitespace();
            if (pos < length) {
                throw new DynamicError("FOJS0001", "Extra content after JSON value: " + input.substring(pos));
            }
            builder.endDocument();
            return builder.build();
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

        private void startElement(int elemCode, String key, boolean escapedKey, boolean isRoot) {
            int elemId = builder.startElement(elemCode);
            if (isRoot) {
                builder.addNamespaceDeclaration(elemId, emptyPrefixCode, fnUriCode);
            }
            if (key != null) {
                builder.addAttribute(keyAttrCode, key);
                if (escapedKey) {
                    builder.addAttribute(escapedKeyAttrCode, "true");
                }
            }
        }

        private void parseRootIterative() {
            ArrayDeque<ContainerFrame> stack = new ArrayDeque<>();
            boolean isRoot = true;
            nextKey = null;
            nextEscapedKey = false;
            nextEmit = true;

            while (true) {
                skipWhitespace();
                if (pos >= length) {
                    throw new DynamicError("FOJS0001", "Unexpected end of JSON input");
                }

                String key = nextKey;
                boolean escapedKey = nextEscapedKey;
                boolean emit = nextEmit;
                boolean root = isRoot;
                isRoot = false;

                char c = input.charAt(pos);
                if (c == '{') {
                    pos++; // consume '{'
                    if (emit) {
                        startElement(mapCode, key, escapedKey, root);
                    }
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == '}') {
                        pos++; // consume '}'
                        if (emit) {
                            builder.endElement();
                        }
                    } else {
                        ContainerFrame frame = new ContainerFrame(true, emit, trackDuplicates);
                        stack.push(frame);
                        prepareNextObjectEntry(frame);
                        continue;
                    }
                } else if (c == '[') {
                    pos++; // consume '['
                    if (emit) {
                        startElement(arrayCode, key, escapedKey, root);
                    }
                    skipWhitespace();
                    if (pos < length && input.charAt(pos) == ']') {
                        pos++; // consume ']'
                        if (emit) {
                            builder.endElement();
                        }
                    } else {
                        stack.push(new ContainerFrame(false, emit, false));
                        nextKey = null;
                        nextEscapedKey = false;
                        nextEmit = emit;
                        continue;
                    }
                } else if (c == '"') {
                    ParsedString parsed = parseStringContent(false);
                    if (emit) {
                        startElement(stringCode, key, escapedKey, root);
                        if (parsed.escaped) {
                            builder.addAttribute(escapedAttrCode, "true");
                        }
                        if (!parsed.content.isEmpty()) {
                            builder.addText(parsed.content);
                        }
                        builder.endElement();
                    }
                } else if (c == '-' || (c >= '0' && c <= '9') || (liberal && c == '+')) {
                    String numStr = parseNumber();
                    if (emit) {
                        startElement(numberCode, key, escapedKey, root);
                        builder.addText(numStr);
                        builder.endElement();
                    }
                } else if (c == 't' || c == 'f') {
                    String boolStr = parseBoolean();
                    if (emit) {
                        startElement(booleanCode, key, escapedKey, root);
                        builder.addText(boolStr);
                        builder.endElement();
                    }
                } else if (c == 'n') {
                    parseNull();
                    if (emit) {
                        startElement(nullCode, key, escapedKey, root);
                        builder.endElement();
                    }
                } else {
                    throw new DynamicError("FOJS0001", "Unexpected character in JSON: '" + c + "'");
                }

                // Close completed containers or advance to next sibling in top container
                while (true) {
                    if (stack.isEmpty()) {
                        return;
                    }
                    ContainerFrame top = stack.peek();
                    skipWhitespace();
                    if (pos >= length) {
                        throw new DynamicError("FOJS0001",
                                top.isObject ? "Unterminated JSON object" : "Unterminated JSON array");
                    }
                    char next = input.charAt(pos);
                    char closeChar = top.isObject ? '}' : ']';
                    if (next == ',') {
                        pos++;
                        skipWhitespace();
                        if (pos < length && input.charAt(pos) == closeChar) {
                            if (liberal) {
                                pos++;
                                stack.pop();
                                if (top.emit) {
                                    builder.endElement();
                                }
                                continue;
                            } else {
                                throw new DynamicError("FOJS0001",
                                        top.isObject ? "Trailing comma in JSON object" : "Trailing comma in JSON array");
                            }
                        }
                        if (top.isObject) {
                            prepareNextObjectEntry(top);
                        } else {
                            nextKey = null;
                            nextEscapedKey = false;
                            nextEmit = top.emit;
                        }
                        break;
                    } else if (next == closeChar) {
                        pos++;
                        stack.pop();
                        if (top.emit) {
                            builder.endElement();
                        }
                    } else {
                        throw new DynamicError("FOJS0001", top.isObject
                                ? "Expected ',' or '}' in JSON object, found '" + next + "'"
                                : "Expected ',' or ']' in JSON array, found '" + next + "'");
                    }
                }
            }
        }

        private void prepareNextObjectEntry(ContainerFrame obj) {
            skipWhitespace();
            if (pos >= length || input.charAt(pos) != '"') {
                throw new DynamicError("FOJS0001", "Expected string key in JSON object");
            }
            ParsedString parsedKey = parseStringContent(obj.seenKeys != null);
            skipWhitespace();
            if (pos >= length || input.charAt(pos) != ':') {
                throw new DynamicError("FOJS0001", "Expected ':' after key in JSON object");
            }
            pos++; // consume ':'
            skipWhitespace();

            if (!obj.emit) {
                nextKey = null;
                nextEscapedKey = false;
                nextEmit = false;
                return;
            }

            if (obj.seenKeys != null) {
                boolean isDup = !obj.seenKeys.add(parsedKey.decoded);
                if (isDup) {
                    if (duplicates.equals("reject")) {
                        throw new DynamicError("FOJS0003", "Duplicate key in JSON map: " + parsedKey.decoded);
                    }
                    if (duplicates.equals("use-first")) {
                        nextKey = null;
                        nextEscapedKey = false;
                        nextEmit = false;
                        return;
                    }
                }
            }

            nextKey = parsedKey.content;
            nextEscapedKey = parsedKey.escaped;
            nextEmit = true;
        }

        private ParsedString parseStringContent(boolean needDecoded) {
            if (pos >= length || input.charAt(pos) != '"') {
                throw new DynamicError("FOJS0001", "Expected '\"' at start of string");
            }
            pos++; // consume '"'
            StringBuilder content = new StringBuilder();
            StringBuilder decoded = needDecoded ? new StringBuilder() : null;
            boolean hasEscaped = false;

            while (pos < length) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return new ParsedString(content.toString(), decoded != null ? decoded.toString() : null, hasEscaped);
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
                        case '"' -> {
                            content.append('"');
                            if (decoded != null) decoded.append('"');
                        }
                        case '\\' -> {
                            if (escape) {
                                content.append("\\\\");
                                hasEscaped = true;
                            } else {
                                content.append('\\');
                            }
                            if (decoded != null) decoded.append('\\');
                        }
                        case '/' -> {
                            content.append('/');
                            if (decoded != null) decoded.append('/');
                        }
                        case 'b' -> {
                            if (escape) {
                                content.append("\\b");
                                hasEscaped = true;
                            } else if (fallback != null) {
                                content.append(callFallback("\\b"));
                            } else {
                                content.append('\uFFFD');
                            }
                            if (decoded != null) decoded.append('\b');
                        }
                        case 'f' -> {
                            if (escape) {
                                content.append("\\f");
                                hasEscaped = true;
                            } else if (fallback != null) {
                                content.append(callFallback("\\f"));
                            } else {
                                content.append('\uFFFD');
                            }
                            if (decoded != null) decoded.append('\f');
                        }
                        case 'n' -> {
                            if (escape) {
                                content.append("\\n");
                                hasEscaped = true;
                            } else {
                                content.append('\n');
                            }
                            if (decoded != null) decoded.append('\n');
                        }
                        case 'r' -> {
                            if (escape) {
                                content.append("\\r");
                                hasEscaped = true;
                            } else {
                                content.append('\r');
                            }
                            if (decoded != null) decoded.append('\r');
                        }
                        case 't' -> {
                            if (escape) {
                                content.append("\\t");
                                hasEscaped = true;
                            } else {
                                content.append('\t');
                            }
                            if (decoded != null) decoded.append('\t');
                        }
                        case 'u' -> {
                            if (pos + 4 > length) {
                                throw new DynamicError("FOJS0001", "Short unicode escape sequence in JSON string");
                            }
                            int cp = parseHex4(input, pos);
                            if (cp < 0) {
                                throw new DynamicError("FOJS0001",
                                        "Invalid hex digits in unicode escape: " + input.substring(pos, pos + 4));
                            }
                            pos += 4;

                            if (Character.isHighSurrogate((char) cp)
                                    && pos + 6 <= length
                                    && input.charAt(pos) == '\\'
                                    && input.charAt(pos + 1) == 'u') {
                                int low = parseHex4(input, pos + 2);
                                if (low >= 0 && Character.isLowSurrogate((char) low)) {
                                    pos += 6;
                                    int fullCp = Character.toCodePoint((char) cp, (char) low);
                                    if (decoded != null) decoded.appendCodePoint(fullCp);
                                    if (escape) {
                                        appendUnicodeEscapeUpper(content, cp);
                                        appendUnicodeEscapeUpper(content, low);
                                        hasEscaped = true;
                                    } else {
                                        content.appendCodePoint(fullCp);
                                    }
                                    continue;
                                }
                            }

                            if (decoded != null) decoded.appendCodePoint(cp);
                            boolean validXml = isValidXml10(cp);
                            if (escape) {
                                if (cp == '\\') {
                                    content.append("\\\\");
                                    hasEscaped = true;
                                } else if (cp == '\b') {
                                    content.append("\\b");
                                    hasEscaped = true;
                                } else if (cp == '\f') {
                                    content.append("\\f");
                                    hasEscaped = true;
                                } else if (cp == '\n') {
                                    content.append("\\n");
                                    hasEscaped = true;
                                } else if (cp == '\r') {
                                    content.append("\\r");
                                    hasEscaped = true;
                                } else if (cp == '\t') {
                                    content.append("\\t");
                                    hasEscaped = true;
                                } else if (!validXml || isControlChar(cp)) {
                                    appendUnicodeEscapeUpper(content, cp);
                                    hasEscaped = true;
                                } else {
                                    content.appendCodePoint(cp);
                                }
                            } else {
                                if (!validXml) {
                                    if (fallback != null) {
                                        content.append(callFallback(formatUnicodeEscapeUpper(cp)));
                                    } else {
                                        content.append('\uFFFD');
                                    }
                                } else {
                                    content.appendCodePoint(cp);
                                }
                            }
                        }
                        default -> throw new DynamicError("FOJS0001", "Invalid escape sequence: \\" + esc);
                    }
                } else {
                    content.append(c);
                    if (decoded != null) decoded.append(c);
                }
            }
            throw new DynamicError("FOJS0001", "Unclosed string in JSON");
        }

        private String callFallback(String esc) {
            try {
                Sequence res = fallback.invoke(List.of(StringValue.of(esc)));
                return res != null && !res.isEmpty() ? res.head().stringValue() : "";
            } catch (Exception e) {
                return "\uFFFD";
            }
        }

        private static boolean isValidXml10(int cp) {
            if (cp == 0x9 || cp == 0xA || cp == 0xD) return true;
            if (cp >= 0x20 && cp <= 0xD7FF) return true;
            if (cp >= 0xE000 && cp <= 0xFFFD) return true;
            return cp >= 0x10000 && cp <= 0x10FFFF;
        }

        private static boolean isControlChar(int cp) {
            return (cp >= 0x01 && cp <= 0x1F && cp != 0x9 && cp != 0xA && cp != 0xD)
                    || (cp >= 0x7F && cp <= 0x9F);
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

        private static void appendUnicodeEscapeUpper(StringBuilder sb, int cp) {
            sb.append("\\u")
                    .append(HEX_UPPER[(cp >>> 12) & 0xF])
                    .append(HEX_UPPER[(cp >>> 8) & 0xF])
                    .append(HEX_UPPER[(cp >>> 4) & 0xF])
                    .append(HEX_UPPER[cp & 0xF]);
        }

        private static String formatUnicodeEscapeUpper(int cp) {
            return new String(new char[]{
                    '\\', 'u',
                    HEX_UPPER[(cp >>> 12) & 0xF],
                    HEX_UPPER[(cp >>> 8) & 0xF],
                    HEX_UPPER[(cp >>> 4) & 0xF],
                    HEX_UPPER[cp & 0xF]
            });
        }

        private String parseNumber() {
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

            // If leading '+', strip it for XML
            if (input.charAt(start) == '+') {
                return input.substring(start + 1, pos);
            }
            return input.substring(start, pos);
        }

        private String parseBoolean() {
            if (input.startsWith("true", pos)) {
                pos += 4;
                return "true";
            } else if (input.startsWith("false", pos)) {
                pos += 5;
                return "false";
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }

        private void parseNull() {
            if (input.startsWith("null", pos)) {
                pos += 4;
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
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

import javax.xml.stream.XMLStreamException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Implements XPath 3.1 fn:json-to-xml($json as xs:string?, $options as map(*)) as document-node()?.
 */
public final class JsonToXmlConverter {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";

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

        Parser parser = new Parser(json, liberal, duplicates, escape, fallback);
        String xml = parser.parse();

        try {
            Controller ctrl = Controller.current();
            NamePool pool = ctrl != null ? ctrl.namePool() : NamePool.getDefault();
            String baseUri = DocumentRuntime.currentBaseUri(ctrl);
            XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
            FlatNodeStore store = new XmlTreeLoader(pool, policy).load(new StringReader(xml), null, null, baseUri);
            return Sequence.of(NodeItem.of(store, store.getDocumentNode()));
        } catch (XMLStreamException e) {
            throw new DynamicError("FOJS0001", "Internal error building XML from JSON: " + e.getMessage());
        }
    }

    private static final class Parser {
        private final String input;
        private final int length;
        private final boolean liberal;
        private final String duplicates;
        private final boolean escape;
        private final FunctionItem fallback;
        private int pos = 0;

        Parser(String input, boolean liberal, String duplicates, boolean escape, FunctionItem fallback) {
            this.input = input;
            this.length = input.length();
            this.liberal = liberal;
            this.duplicates = duplicates;
            this.escape = escape;
            this.fallback = fallback;
        }

        String parse() {
            skipWhitespace();
            if (pos >= length) {
                throw new DynamicError("FOJS0001", "JSON input is empty");
            }
            StringBuilder sb = new StringBuilder();
            sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            parseValue(sb, null, false, true);
            skipWhitespace();
            if (pos < length) {
                throw new DynamicError("FOJS0001", "Extra content after JSON value: " + input.substring(pos));
            }
            return sb.toString();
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

        private void parseValue(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            skipWhitespace();
            if (pos >= length) {
                throw new DynamicError("FOJS0001", "Unexpected end of JSON input");
            }
            char c = input.charAt(pos);
            if (c == '{') {
                parseObject(sb, key, escapedKey, isRoot);
            } else if (c == '[') {
                parseArray(sb, key, escapedKey, isRoot);
            } else if (c == '"') {
                parseString(sb, key, escapedKey, isRoot);
            } else if (c == '-' || (c >= '0' && c <= '9') || (liberal && c == '+')) {
                parseNumber(sb, key, escapedKey, isRoot);
            } else if (c == 't' || c == 'f') {
                parseBoolean(sb, key, escapedKey, isRoot);
            } else if (c == 'n') {
                parseNull(sb, key, escapedKey, isRoot);
            } else {
                throw new DynamicError("FOJS0001", "Unexpected character in JSON: '" + c + "'");
            }
        }

        private void appendElementStart(StringBuilder sb, String elemName, String key, boolean escapedKey, boolean isRoot) {
            sb.append('<').append(elemName);
            if (isRoot) {
                sb.append(" xmlns=\"").append(FN_URI).append("\"");
            }
            if (key != null) {
                sb.append(" key=\"").append(escapeXmlAttribute(key)).append("\"");
                if (escapedKey) {
                    sb.append(" escaped-key=\"true\"");
                }
            }
        }

        private void parseObject(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            pos++; // consume '{'
            appendElementStart(sb, "map", key, escapedKey, isRoot);
            skipWhitespace();
            if (pos < length && input.charAt(pos) == '}') {
                pos++; // consume '}'
                sb.append("/>");
                return;
            }
            sb.append('>');

            Set<String> seenKeys = new HashSet<>();
            while (true) {
                skipWhitespace();
                if (pos >= length || input.charAt(pos) != '"') {
                    throw new DynamicError("FOJS0001", "Expected string key in JSON object");
                }
                ParsedString parsedKey = parseStringContent();
                skipWhitespace();
                if (pos >= length || input.charAt(pos) != ':') {
                    throw new DynamicError("FOJS0001", "Expected ':' after key in JSON object");
                }
                pos++; // consume ':'
                skipWhitespace();

                boolean isDup = !seenKeys.add(parsedKey.decoded);
                if (isDup && duplicates.equals("reject")) {
                    throw new DynamicError("FOJS0003", "Duplicate key in JSON map: " + parsedKey.decoded);
                }

                if (isDup && duplicates.equals("use-first")) {
                    // Parse into dummy to advance parser
                    StringBuilder dummy = new StringBuilder();
                    parseValue(dummy, null, false, false);
                } else {
                    parseValue(sb, parsedKey.content, parsedKey.escaped, false);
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
                            break;
                        } else {
                            throw new DynamicError("FOJS0001", "Trailing comma in JSON object");
                        }
                    }
                } else if (next == '}') {
                    pos++;
                    break;
                } else {
                    throw new DynamicError("FOJS0001", "Expected ',' or '}' in JSON object, found '" + next + "'");
                }
            }
            sb.append("</map>");
        }

        private void parseArray(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            pos++; // consume '['
            appendElementStart(sb, "array", key, escapedKey, isRoot);
            skipWhitespace();
            if (pos < length && input.charAt(pos) == ']') {
                pos++; // consume ']'
                sb.append("/>");
                return;
            }
            sb.append('>');

            while (true) {
                skipWhitespace();
                parseValue(sb, null, false, false);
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
                            break;
                        } else {
                            throw new DynamicError("FOJS0001", "Trailing comma in JSON array");
                        }
                    }
                } else if (next == ']') {
                    pos++;
                    break;
                } else {
                    throw new DynamicError("FOJS0001", "Expected ',' or ']' in JSON array, found '" + next + "'");
                }
            }
            sb.append("</array>");
        }

        private void parseString(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            ParsedString parsed = parseStringContent();
            appendElementStart(sb, "string", key, escapedKey, isRoot);
            if (parsed.escaped) {
                sb.append(" escaped=\"true\"");
            }
            sb.append('>');
            sb.append(escapeXmlContent(parsed.content));
            sb.append("</string>");
        }

        private record ParsedString(String content, String decoded, boolean escaped) {}

        private ParsedString parseStringContent() {
            if (pos >= length || input.charAt(pos) != '"') {
                throw new DynamicError("FOJS0001", "Expected '\"' at start of string");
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
                    throw new DynamicError("FOJS0001", "Unescaped control character in JSON string: " + (int) c);
                }
                if (c == '\\') {
                    if (pos >= length) {
                        throw new DynamicError("FOJS0001", "Trailing backslash in JSON string");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> { content.append('"'); decoded.append('"'); }
                        case '\\' -> {
                            if (escape) {
                                content.append("\\\\");
                                hasEscaped = true;
                            } else {
                                content.append('\\');
                            }
                            decoded.append('\\');
                        }
                        case '/' -> { content.append('/'); decoded.append('/'); }
                        case 'b' -> {
                            if (escape) {
                                content.append("\\b");
                                hasEscaped = true;
                            } else if (fallback != null) {
                                content.append(callFallback("\\b"));
                            } else {
                                content.append('\uFFFD');
                            }
                            decoded.append('\b');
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
                            decoded.append('\f');
                        }
                        case 'n' -> {
                            if (escape) {
                                content.append("\\n");
                                hasEscaped = true;
                            } else {
                                content.append('\n');
                            }
                            decoded.append('\n');
                        }
                        case 'r' -> {
                            if (escape) {
                                content.append("\\r");
                                hasEscaped = true;
                            } else {
                                content.append('\r');
                            }
                            decoded.append('\r');
                        }
                        case 't' -> {
                            if (escape) {
                                content.append("\\t");
                                hasEscaped = true;
                            } else {
                                content.append('\t');
                            }
                            decoded.append('\t');
                        }
                        case 'u' -> {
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
                                            if (escape) {
                                                content.append("\\u").append(hex.toUpperCase()).append("\\u").append(hexLow.toUpperCase());
                                                hasEscaped = true;
                                            } else {
                                                content.appendCodePoint(fullCp);
                                            }
                                            continue;
                                        }
                                    } catch (NumberFormatException ignored) {}
                                }
                            }

                            decoded.appendCodePoint(cp);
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
                                    content.append(String.format("\\u%04X", cp));
                                    hasEscaped = true;
                                } else {
                                    content.appendCodePoint(cp);
                                }
                            } else {
                                if (!validXml) {
                                    if (fallback != null) {
                                        content.append(callFallback(String.format("\\u%04X", cp)));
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
                    decoded.append(c);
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

        private void parseNumber(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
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
            // If leading +, strip it for XML
            if (numStr.startsWith("+")) {
                numStr = numStr.substring(1);
            }
            appendElementStart(sb, "number", key, escapedKey, isRoot);
            sb.append('>').append(numStr).append("</number>");
        }

        private void parseBoolean(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            if (input.startsWith("true", pos)) {
                pos += 4;
                appendElementStart(sb, "boolean", key, escapedKey, isRoot);
                sb.append(">true</boolean>");
            } else if (input.startsWith("false", pos)) {
                pos += 5;
                appendElementStart(sb, "boolean", key, escapedKey, isRoot);
                sb.append(">false</boolean>");
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }

        private void parseNull(StringBuilder sb, String key, boolean escapedKey, boolean isRoot) {
            if (input.startsWith("null", pos)) {
                pos += 4;
                appendElementStart(sb, "null", key, escapedKey, isRoot);
                sb.append("/>");
            } else {
                throw new DynamicError("FOJS0001", "Unexpected token in JSON: " + input.substring(pos, Math.min(pos + 5, length)));
            }
        }

        private static String escapeXmlContent(String s) {
            StringBuilder sb = new StringBuilder(s.length() + 8);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '&' -> sb.append("&amp;");
                    case '<' -> sb.append("&lt;");
                    case '>' -> sb.append("&gt;");
                    case '\r' -> sb.append("&#xD;");
                    default -> sb.append(c);
                }
            }
            return sb.toString();
        }

        private static String escapeXmlAttribute(String s) {
            StringBuilder sb = new StringBuilder(s.length() + 8);
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '&' -> sb.append("&amp;");
                    case '<' -> sb.append("&lt;");
                    case '>' -> sb.append("&gt;");
                    case '"' -> sb.append("&quot;");
                    case '\r' -> sb.append("&#xD;");
                    case '\n' -> sb.append("&#xA;");
                    case '\t' -> sb.append("&#x9;");
                    default -> sb.append(c);
                }
            }
            return sb.toString();
        }
    }
}

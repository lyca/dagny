package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.type.*;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Parses W3C SequenceType expressions (e.g., "xs:string", "element()*", "item()?", "function(xs:int) as xs:string", "empty-sequence()").
 */
public final class SequenceTypeParser {

    private SequenceTypeParser() {}

    public static SequenceType parse(String typeStr) {
        return parse(typeStr, null);
    }

    public static SequenceType parse(String typeStr, Function<String, String> namespaceResolver) {
        if (typeStr == null || typeStr.isBlank()) {
            return SequenceType.ANY;
        }

        String str = stripComments(typeStr).trim();

        if ("empty-sequence()".equals(str) || "empty-sequence ( )".replaceAll("\\s+", "").equals(str)) {
            return SequenceType.EMPTY;
        }

        // Check if enclosed in outer parentheses: ( ... ) or ( ... )* etc.
        if (str.startsWith("(")) {
            int matching = findMatchingParen(str, 0);
            if (matching == str.length() - 1) {
                // Entirely parenthesized: unwrap
                return parse(str.substring(1, matching).trim(), namespaceResolver);
            }
            String after = str.substring(matching + 1).trim();
            Occurrence occ = switch (after) {
                case "?" -> Occurrence.ZERO_OR_ONE;
                case "*" -> Occurrence.ZERO_OR_MORE;
                case "+" -> Occurrence.ONE_OR_MORE;
                default -> null;
            };
            if (occ != null) {
                ItemType inner = parseItemType(str.substring(1, matching).trim(), namespaceResolver);
                return new SequenceType(inner, occ);
            }
        }

        // Check function(...)
        if (str.startsWith("function(") || str.startsWith("function (")) {
            int openParen = str.indexOf('(');
            int closeParen = findMatchingParen(str, openParen);
            if (closeParen == -1) {
                throw new XsltStaticError("XPST0003", "Unclosed parenthesis in function type: " + str);
            }
            String inside = str.substring(openParen + 1, closeParen).trim();
            String after = str.substring(closeParen + 1).trim();

            if (after.isEmpty()) {
                if ("*".equals(inside)) {
                    return SequenceType.FUNCTION;
                }
                throw new XsltStaticError("XPST0003", "Function test must specify return type: " + str);
            }

            if (after.equals("?") || after.equals("*") || after.equals("+")) {
                if ("*".equals(inside)) {
                    Occurrence occ = switch (after) {
                        case "?" -> Occurrence.ZERO_OR_ONE;
                        case "*" -> Occurrence.ZERO_OR_MORE;
                        case "+" -> Occurrence.ONE_OR_MORE;
                        default -> Occurrence.EXACTLY_ONE;
                    };
                    return new SequenceType(FunctionTest.ANY, occ);
                }
                throw new XsltStaticError("XPST0003", "Function test must specify return type: " + str);
            }

            if (after.startsWith("as")) {
                String retStr = after.substring(2).trim();
                List<String> paramStrs = splitCommaAtDepthZero(inside);
                List<SequenceType> paramTypes = new ArrayList<>();
                for (String p : paramStrs) {
                    if (!p.isEmpty()) {
                        paramTypes.add(parse(p, namespaceResolver));
                    }
                }
                SequenceType returnType = parse(retStr, namespaceResolver);
                return new SequenceType(new TypedFunctionTest(paramTypes, returnType), Occurrence.EXACTLY_ONE);
            }

            throw new XsltStaticError("XPST0003", "Invalid function test syntax: " + str);
        }

        // Other item types with parentheses: element(...), map(...), etc.
        int parenIdx = str.indexOf('(');
        if (parenIdx > 0) {
            int closeIdx = findMatchingParen(str, parenIdx);
            if (closeIdx != -1) {
                Occurrence occurrence = Occurrence.EXACTLY_ONE;
                String itemTypeStr;
                String after = str.substring(closeIdx + 1).trim();
                if (after.isEmpty()) {
                    itemTypeStr = str.substring(0, closeIdx + 1).trim();
                } else {
                    occurrence = switch (after) {
                        case "?" -> Occurrence.ZERO_OR_ONE;
                        case "*" -> Occurrence.ZERO_OR_MORE;
                        case "+" -> Occurrence.ONE_OR_MORE;
                        default -> throw new XsltStaticError("XPST0003", "Invalid occurrence indicator: " + after);
                    };
                    itemTypeStr = str.substring(0, closeIdx + 1).trim();
                }
                ItemType itemType = parseItemType(itemTypeStr, namespaceResolver);
                return new SequenceType(itemType, occurrence);
            }
        }

        Occurrence occurrence = Occurrence.EXACTLY_ONE;
        String itemTypeStr = str;

        if (str.endsWith("?")) {
            occurrence = Occurrence.ZERO_OR_ONE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        } else if (str.endsWith("*")) {
            occurrence = Occurrence.ZERO_OR_MORE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        } else if (str.endsWith("+")) {
            occurrence = Occurrence.ONE_OR_MORE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        }

        ItemType itemType = parseItemType(itemTypeStr, namespaceResolver);
        return new SequenceType(itemType, occurrence);
    }

    public static int findMatchingParen(String s, int openPos) {
        int depth = 0;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    public static List<String> splitCommaAtDepthZero(String s) {
        List<String> list = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                list.add(s.substring(start, i).trim());
                start = i + 1;
            }
        }
        if (start < s.length()) {
            String last = s.substring(start).trim();
            if (!last.isEmpty()) {
                list.add(last);
            }
        }
        return list;
    }

    private static String stripComments(String s) {
        if (!s.contains("(:")) {
            return s;
        }
        StringBuilder sb = new StringBuilder(s.length());
        int len = s.length();
        int depth = 0;
        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            char next = (i + 1 < len) ? s.charAt(i + 1) : '\0';
            if (depth > 0) {
                if (ch == '(' && next == ':') {
                    depth++;
                    i++;
                } else if (ch == ':' && next == ')') {
                    depth--;
                    i++;
                }
                continue;
            }
            if (ch == '(' && next == ':') {
                depth++;
                i++;
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private static ItemType parseItemType(String str, Function<String, String> namespaceResolver) {
        String s = str.trim();

        if (s.startsWith("(") && s.endsWith(")")) {
            int matching = findMatchingParen(s, 0);
            if (matching == s.length() - 1) {
                return parseItemType(s.substring(1, s.length() - 1).trim(), namespaceResolver);
            }
        }

        if ("item()".equals(s) || s.startsWith("item(")) {
            return AnyItemType.INSTANCE;
        }
        if ("node()".equals(s) || s.startsWith("node(")) {
            return AnyNodeType.INSTANCE;
        }
        if (s.startsWith("schema-element(") && s.endsWith(")")) {
            String inside = s.substring("schema-element(".length(), s.length() - 1).trim();
            String resolvedName = resolveName(inside, namespaceResolver);
            return new SchemaElementTest(resolvedName);
        }
        if (s.startsWith("schema-attribute(") && s.endsWith(")")) {
            String inside = s.substring("schema-attribute(".length(), s.length() - 1).trim();
            String resolvedName = resolveName(inside, namespaceResolver);
            return new SchemaAttributeTest(resolvedName);
        }
        if (s.startsWith("element(") && s.endsWith(")")) {
            String inside = s.substring("element(".length(), s.length() - 1).trim();
            if (inside.isEmpty() || "*".equals(inside)) {
                return ElementTest.ANY;
            }
            int comma = inside.indexOf(',');
            String namePart = comma >= 0 ? inside.substring(0, comma).trim() : inside;
            String typePart = comma >= 0 ? inside.substring(comma + 1).trim() : null;
            boolean nillable = false;
            String typeName = null;
            if (typePart != null && !typePart.isEmpty()) {
                if (typePart.endsWith("?")) {
                    nillable = true;
                    typeName = typePart.substring(0, typePart.length() - 1).trim();
                } else {
                    typeName = typePart;
                }
            }
            String resolvedName = resolveName(namePart, namespaceResolver);
            return new ElementTest(resolvedName, typeName, nillable);
        }
        if (s.startsWith("attribute(") && s.endsWith(")")) {
            String inside = s.substring("attribute(".length(), s.length() - 1).trim();
            if (inside.isEmpty() || "*".equals(inside)) {
                return AttributeTest.ANY;
            }
            int comma = inside.indexOf(',');
            String namePart = comma >= 0 ? inside.substring(0, comma).trim() : inside;
            String typePart = comma >= 0 ? inside.substring(comma + 1).trim() : null;
            String resolvedName = resolveName(namePart, namespaceResolver);
            return new AttributeTest(resolvedName, typePart);
        }
        if ("text()".equals(s)) {
            return TextTest.INSTANCE;
        }
        if ("comment()".equals(s)) {
            return CommentTest.INSTANCE;
        }
        if (s.startsWith("processing-instruction(") && s.endsWith(")")) {
            String inside = s.substring("processing-instruction(".length(), s.length() - 1).trim();
            if (inside.isEmpty()) {
                return PiTest.INSTANCE;
            }
            if ((inside.startsWith("'") && inside.endsWith("'")) || (inside.startsWith("\"") && inside.endsWith("\""))) {
                inside = inside.substring(1, inside.length() - 1).trim();
            }
            return new PiTest(inside);
        }
        if ("namespace-node()".equals(s) || s.startsWith("namespace-node(")) {
            return NamespaceNodeTest.INSTANCE;
        }
        if (s.startsWith("document-node(") && s.endsWith(")")) {
            String inside = s.substring("document-node(".length(), s.length() - 1).trim();
            if (inside.isEmpty()) {
                return DocumentTest.ANY;
            }
            ItemType childTest = parseItemType(inside, namespaceResolver);
            return new DocumentTest(childTest);
        }
        if (s.startsWith("map(") && s.endsWith(")")) {
            return MapTest.ANY;
        }
        if (s.startsWith("array(") && s.endsWith(")")) {
            return ArrayTest.ANY;
        }
        if (s.startsWith("function(") && s.endsWith(")")) {
            String inside = s.substring("function(".length(), s.length() - 1).trim();
            if ("*".equals(inside)) {
                return FunctionTest.ANY;
            }
            throw new XsltStaticError("XPST0003", "Function test must specify return type: " + s);
        }
        if (s.contains("as ") && (s.startsWith("function(") || s.startsWith("function ("))) {
            return parse(s, namespaceResolver).itemType();
        }

        // Atomic / schema types
        String typeName = s;
        if (typeName.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
            typeName = typeName.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
        } else if (typeName.startsWith("xs:") || typeName.startsWith("xsd:")) {
            typeName = typeName.substring(typeName.indexOf(':') + 1);
        }

        return switch (typeName) {
            case "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" -> AtomicItemType.STRING;
            case "boolean" -> AtomicItemType.BOOLEAN;
            case "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
                 "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
                 "positiveInteger" -> AtomicItemType.INTEGER;
            case "decimal" -> AtomicItemType.DECIMAL;
            case "double" -> AtomicItemType.DOUBLE;
            case "float" -> AtomicItemType.FLOAT;
            case "numeric" -> AtomicItemType.NUMERIC;
            case "date" -> AtomicItemType.DATE;
            case "dateTime" -> AtomicItemType.DATE_TIME;
            case "time" -> AtomicItemType.TIME;
            case "duration" -> AtomicItemType.DURATION;
            case "dayTimeDuration" -> AtomicItemType.DAY_TIME_DURATION;
            case "yearMonthDuration" -> AtomicItemType.YEAR_MONTH_DURATION;
            case "gYearMonth" -> AtomicItemType.G_YEAR_MONTH;
            case "gYear" -> AtomicItemType.G_YEAR;
            case "gMonthDay" -> AtomicItemType.G_MONTH_DAY;
            case "gDay" -> AtomicItemType.G_DAY;
            case "gMonth" -> AtomicItemType.G_MONTH;
            case "hexBinary" -> AtomicItemType.HEX_BINARY;
            case "base64Binary" -> AtomicItemType.BASE64_BINARY;
            case "anyURI" -> AtomicItemType.ANY_URI;
            case "QName" -> AtomicItemType.QNAME;
            case "untypedAtomic" -> AtomicItemType.UNTYPED_ATOMIC;
            case "anyAtomicType" -> AtomicItemType.ANY_ATOMIC_TYPE;
            default -> {
                if (!s.matches("([a-zA-Z_][a-zA-Z0-9_.-]*:)?[a-zA-Z_][a-zA-Z0-9_.-]*")) {
                    throw new XsltStaticError("XPST0003", "Invalid SequenceType syntax: " + s);
                }
                yield new AtomicNamedType(s);
            }
        };
    }

    private static String resolveName(String name, Function<String, String> resolver) {
        if (name == null || name.isEmpty() || "*".equals(name) || name.startsWith("Q{")) {
            return name;
        }
        int colon = name.indexOf(':');
        if (colon > 0 && resolver != null) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = resolver.apply(prefix);
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            }
        } else if (colon < 0 && resolver != null) {
            String uri = resolver.apply("");
            if (uri != null && !uri.isEmpty()) {
                return "Q{" + uri + "}" + name;
            }
        }
        return name;
    }

    private record AtomicNamedType(String name) implements ItemType {
        @Override
        public boolean matches(Item item) {
            return item instanceof AtomicItem;
        }

        @Override
        public String typeName() {
            return name;
        }
    }
}

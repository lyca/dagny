// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.type;

import de.lyca.dagny.runtime.error.XsltStaticError;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Parses W3C SequenceType expressions (e.g., "xs:string", "element()*", "item()?", "function(xs:int) as xs:string", "empty-sequence()").
 */
public final class SequenceTypeParser {

    private static final String XS_URI = "http://www.w3.org/2001/XMLSchema";
    private static final String XML_URI = "http://www.w3.org/XML/1998/namespace";
    private static final String FN_URI = "http://www.w3.org/2005/xpath-functions";

    private static final Set<String> FN_SCHEMA_TYPES = Set.of(
            "mapType", "arrayType", "stringType", "numberType", "nullType"
    );

    private static final Set<String> BUILTIN_SCHEMA_TYPES = Set.of(
            "anyType", "anySimpleType", "untyped", "anyAtomicType", "untypedAtomic",
            "string", "normalizedString", "token", "language", "NMTOKEN", "NMTOKENS",
            "Name", "NCName", "ID", "IDREF", "IDREFS", "ENTITY", "ENTITIES",
            "boolean", "decimal", "integer", "nonPositiveInteger", "negativeInteger",
            "long", "int", "short", "byte", "nonNegativeInteger", "unsignedLong",
            "unsignedInt", "unsignedShort", "unsignedByte", "positiveInteger",
            "double", "float", "numeric", "date", "dateTime", "dateTimeStamp", "time",
            "duration", "dayTimeDuration", "yearMonthDuration",
            "gYearMonth", "gYear", "gMonthDay", "gDay", "gMonth",
            "hexBinary", "base64Binary", "anyURI", "QName", "NOTATION", "error"
    );

    private SequenceTypeParser() {}

    public static SequenceType parse(String typeStr) {
        return parse(typeStr, null);
    }

    public static SequenceType parse(String typeStr, Function<String, String> namespaceResolver) {
        if (typeStr == null || typeStr.isBlank()) {
            return SequenceType.ANY;
        }

        String str = stripComments(typeStr).trim();

        if (isZeroArgTest(str, "empty-sequence")) {
            return SequenceType.EMPTY;
        }

        // Check if enclosed in outer parentheses: ( ... ) or ( ... )* etc.
        if (str.startsWith("(")) {
            int matching = findMatchingParen(str, 0);
            if (matching == str.length() - 1) {
                return parse(str.substring(1, matching).trim(), namespaceResolver);
            }
            if (matching > 0) {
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
        }

        // Check function(...)
        if (hasKeywordParenPrefix(str, "function")) {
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

            if (after.startsWith("as") && after.length() > 2 && (Character.isWhitespace(after.charAt(2)) || after.charAt(2) == '(')) {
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

        // Other item types with parentheses: element(...), map(...), array(...), etc.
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
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
            } else if (inDouble) {
                if (c == '"') inDouble = false;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '(') {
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
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
            } else if (inDouble) {
                if (c == '"') inDouble = false;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '(') {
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

    private static boolean hasKeywordParenPrefix(String s, String keyword) {
        if (!s.startsWith(keyword)) return false;
        int open = s.indexOf('(', keyword.length());
        return open >= keyword.length() && s.substring(keyword.length(), open).isBlank();
    }

    private static String extractParenBody(String s, String keyword) {
        if (!s.startsWith(keyword) || !s.endsWith(")")) return null;
        int open = s.indexOf('(', keyword.length());
        if (open < keyword.length() || !s.substring(keyword.length(), open).isBlank()) return null;
        if (findMatchingParen(s, open) != s.length() - 1) return null;
        return s.substring(open + 1, s.length() - 1).trim();
    }

    private static boolean isZeroArgTest(String s, String keyword) {
        String body = extractParenBody(s, keyword);
        return body != null && body.isEmpty();
    }

    private static ItemType parseItemType(String str, Function<String, String> namespaceResolver) {
        String s = str.trim();

        if (s.startsWith("(") && s.endsWith(")")) {
            int matching = findMatchingParen(s, 0);
            if (matching == s.length() - 1) {
                return parseItemType(s.substring(1, s.length() - 1).trim(), namespaceResolver);
            }
        }

        if (isZeroArgTest(s, "item")) {
            return AnyItemType.INSTANCE;
        }
        if (isZeroArgTest(s, "node")) {
            return AnyNodeType.INSTANCE;
        }
        String schemaElemBody = extractParenBody(s, "schema-element");
        if (schemaElemBody != null) {
            String resolvedName = resolveName(schemaElemBody, namespaceResolver);
            return new SchemaElementTest(resolvedName);
        }
        String schemaAttrBody = extractParenBody(s, "schema-attribute");
        if (schemaAttrBody != null) {
            String resolvedName = resolveName(schemaAttrBody, namespaceResolver);
            return new SchemaAttributeTest(resolvedName);
        }
        String elemBody = extractParenBody(s, "element");
        if (elemBody != null) {
            if (elemBody.isEmpty() || "*".equals(elemBody)) {
                return ElementTest.ANY;
            }
            int comma = elemBody.indexOf(',');
            String namePart = comma >= 0 ? elemBody.substring(0, comma).trim() : elemBody;
            String typePart = comma >= 0 ? elemBody.substring(comma + 1).trim() : null;
            boolean nillable = false;
            String typeName = null;
            if (typePart != null && !typePart.isEmpty()) {
                if (typePart.endsWith("?")) {
                    nillable = true;
                    typeName = typePart.substring(0, typePart.length() - 1).trim();
                } else {
                    typeName = typePart;
                }
                validateBuiltinSchemaType(typeName, namespaceResolver);
            }
            String resolvedName = resolveName(namePart, namespaceResolver);
            return new ElementTest(resolvedName, typeName, nillable);
        }
        String attrBody = extractParenBody(s, "attribute");
        if (attrBody != null) {
            if (attrBody.isEmpty() || "*".equals(attrBody)) {
                return AttributeTest.ANY;
            }
            int comma = attrBody.indexOf(',');
            String namePart = comma >= 0 ? attrBody.substring(0, comma).trim() : attrBody;
            String typePart = comma >= 0 ? attrBody.substring(comma + 1).trim() : null;
            if (typePart != null && !typePart.isEmpty()) {
                validateBuiltinSchemaType(typePart, namespaceResolver);
            }
            String resolvedName = resolveName(namePart, namespaceResolver);
            return new AttributeTest(resolvedName, typePart);
        }
        if (isZeroArgTest(s, "text")) {
            return TextTest.INSTANCE;
        }
        if (isZeroArgTest(s, "comment")) {
            return CommentTest.INSTANCE;
        }
        String piBody = extractParenBody(s, "processing-instruction");
        if (piBody != null) {
            if (piBody.isEmpty()) {
                return PiTest.INSTANCE;
            }
            if ((piBody.startsWith("'") && piBody.endsWith("'")) || (piBody.startsWith("\"") && piBody.endsWith("\""))) {
                piBody = piBody.substring(1, piBody.length() - 1).trim();
            }
            return new PiTest(piBody);
        }
        if (isZeroArgTest(s, "namespace-node")) {
            return NamespaceNodeTest.INSTANCE;
        }
        String docBody = extractParenBody(s, "document-node");
        if (docBody != null) {
            if (docBody.isEmpty()) {
                return DocumentTest.ANY;
            }
            ItemType childTest = parseItemType(docBody, namespaceResolver);
            return new DocumentTest(childTest);
        }
        String mapBody = extractParenBody(s, "map");
        if (mapBody != null) {
            if ("*".equals(mapBody)) {
                return MapTest.ANY;
            }
            if (mapBody.isEmpty()) {
                throw new XsltStaticError("XPST0003", "Invalid map test syntax: " + s);
            }
            List<String> parts = splitCommaAtDepthZero(mapBody);
            if (parts.size() != 2) {
                throw new XsltStaticError("XPST0003", "Typed MapTest must have key and value type: " + s);
            }
            AtomicItemType keyType = parseAtomicItemType(parts.get(0), namespaceResolver);
            SequenceType valType = parse(parts.get(1), namespaceResolver);
            return new MapTest(keyType, valType);
        }
        String arrayBody = extractParenBody(s, "array");
        if (arrayBody != null) {
            if ("*".equals(arrayBody)) {
                return ArrayTest.ANY;
            }
            if (arrayBody.isEmpty()) {
                throw new XsltStaticError("XPST0003", "Invalid array test syntax: " + s);
            }
            List<String> parts = splitCommaAtDepthZero(arrayBody);
            if (parts.size() != 1) {
                throw new XsltStaticError("XPST0003", "Typed ArrayTest must have exactly 1 SequenceType argument: " + s);
            }
            return new ArrayTest(parse(parts.get(0), namespaceResolver));
        }
        String fnBody = extractParenBody(s, "function");
        if (fnBody != null) {
            if ("*".equals(fnBody)) {
                return FunctionTest.ANY;
            }
            throw new XsltStaticError("XPST0003", "Function test must specify return type: " + s);
        }
        if (hasKeywordParenPrefix(s, "function")) {
            return parse(s, namespaceResolver).itemType();
        }

        return parseAtomicItemType(s, namespaceResolver);
    }

    private static AtomicItemType parseAtomicItemType(String s, Function<String, String> namespaceResolver) {
        String typeName = resolveAtomicTypeLocalName(s, namespaceResolver);
        AtomicItemType atomic = AtomicItemType.fromSchemaTypeName(typeName);
        if (atomic != null) {
            return atomic;
        }
        if (!s.matches("([a-zA-Z_][a-zA-Z0-9_.-]*:)?[a-zA-Z_][a-zA-Z0-9_.-]*") && !s.startsWith("Q{")) {
            throw new XsltStaticError("XPST0003", "Invalid SequenceType syntax: " + s);
        }
        throw new XsltStaticError("XPST0051", "Unknown atomic type: " + s);
    }

    private static String resolveAtomicTypeLocalName(String s, Function<String, String> resolver) {
        if (s.startsWith("Q{")) {
            int close = s.indexOf('}');
            if (close < 0) {
                throw new XsltStaticError("XPST0003", "Invalid EQName in SequenceType: " + s);
            }
            String uri = s.substring(2, close);
            String local = s.substring(close + 1);
            if (XS_URI.equals(uri)) {
                return local;
            }
            throw new XsltStaticError("XPST0051", "Unknown atomic type: " + s);
        }
        int colon = s.indexOf(':');
        if (colon > 0) {
            String prefix = s.substring(0, colon);
            String local = s.substring(colon + 1);
            if ("xs".equals(prefix) || "xsd".equals(prefix)) {
                if (resolver != null) {
                    String uri = resolver.apply(prefix);
                    if (uri != null && !XS_URI.equals(uri)) {
                        throw new XsltStaticError("XPST0051", "Unknown atomic type: " + s);
                    }
                }
                return local;
            }
            if (resolver != null) {
                String uri = resolver.apply(prefix);
                if (uri == null && !"xml".equals(prefix)) {
                    throw new XsltStaticError("XPST0081", "Undeclared namespace prefix in SequenceType: " + prefix);
                }
                if (XS_URI.equals(uri)) {
                    return local;
                }
            }
            throw new XsltStaticError("XPST0051", "Unknown atomic type: " + s);
        }
        if (!s.matches("[a-zA-Z_][a-zA-Z0-9_.-]*")) {
            throw new XsltStaticError("XPST0003", "Invalid SequenceType syntax: " + s);
        }
        if (resolver == null || XS_URI.equals(resolver.apply(""))) {
            return s;
        }
        throw new XsltStaticError("XPST0051", "Unknown or unprefixed atomic type: " + s);
    }

    private static void validateBuiltinSchemaType(String typeName, Function<String, String> resolver) {
        if (typeName.startsWith("Q{")) {
            int close = typeName.indexOf('}');
            if (close > 2) {
                String uri = typeName.substring(2, close);
                String local = typeName.substring(close + 1);
                if (FN_URI.equals(uri) && FN_SCHEMA_TYPES.contains(local)) {
                    return;
                }
            }
        } else if (typeName.indexOf(':') > 0 && resolver != null) {
            int colon = typeName.indexOf(':');
            String uri = resolver.apply(typeName.substring(0, colon));
            String local = typeName.substring(colon + 1);
            if (FN_URI.equals(uri) && FN_SCHEMA_TYPES.contains(local)) {
                return;
            }
        }
        String local = resolveAtomicTypeLocalName(typeName, resolver);
        if (!BUILTIN_SCHEMA_TYPES.contains(local)) {
            throw new XsltStaticError("XPST0051", "Unknown schema type: " + typeName);
        }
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
}

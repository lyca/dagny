package de.lyca.dagny.compiler.type;

import de.lyca.dagny.runtime.type.*;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.Objects;
import java.util.function.Function;

/**
 * Parses W3C SequenceType expressions (e.g., "xs:string", "element()*", "item()?", "empty-sequence()").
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

    private static String stripComments(String s) {
        if (s == null || !s.contains("(:")) {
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
            return PiTest.INSTANCE;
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
            return FunctionTest.ANY;
        }

        // Atomic / schema types
        String typeName = s;
        if (typeName.startsWith("xs:") || typeName.startsWith("xsd:")) {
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
            case "duration", "dayTimeDuration", "yearMonthDuration" -> AtomicItemType.DURATION;
            case "anyURI" -> AtomicItemType.ANY_URI;
            case "QName" -> AtomicItemType.QNAME;
            case "untypedAtomic" -> AtomicItemType.UNTYPED_ATOMIC;
            case "anyAtomicType" -> AtomicItemType.ANY_ATOMIC_TYPE;
            default -> {
                if (!s.matches("([a-zA-Z_][a-zA-Z0-9_.-]*:)?[a-zA-Z_][a-zA-Z0-9_.-]*")) {
                    throw new IllegalArgumentException("Invalid SequenceType syntax: " + s);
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

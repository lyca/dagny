package de.lyca.dagny.compiler.type;

import de.lyca.dagny.runtime.type.*;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.Objects;

/**
 * Parses W3C SequenceType expressions (e.g., "xs:string", "element()*", "item()?", "empty-sequence()").
 */
public final class SequenceTypeParser {

    private SequenceTypeParser() {}

    public static SequenceType parse(String typeStr) {
        if (typeStr == null || typeStr.isBlank()) {
            return SequenceType.ANY;
        }

        String str = typeStr.trim();

        if ("empty-sequence()".equals(str) || "empty-sequence ( )".replaceAll("\\s+", "").equals(str)) {
            return SequenceType.EMPTY;
        }

        Occurrence occurrence = Occurrence.EXACTLY_ONE;
        String itemTypeStr = str;

        if (str.endsWith(")")) {
            occurrence = Occurrence.EXACTLY_ONE;
        } else if (str.endsWith("?")) {
            occurrence = Occurrence.ZERO_OR_ONE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        } else if (str.endsWith("*")) {
            occurrence = Occurrence.ZERO_OR_MORE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        } else if (str.endsWith("+")) {
            occurrence = Occurrence.ONE_OR_MORE;
            itemTypeStr = str.substring(0, str.length() - 1).trim();
        }

        ItemType itemType = parseItemType(itemTypeStr);
        return new SequenceType(itemType, occurrence);
    }

    private static ItemType parseItemType(String str) {
        String s = str.trim();

        if ("item()".equals(s) || s.startsWith("item(")) {
            return AnyItemType.INSTANCE;
        }
        if ("node()".equals(s) || s.startsWith("node(")) {
            return AnyNodeType.INSTANCE;
        }
        if (s.startsWith("schema-element(") && s.endsWith(")")) {
            String inside = s.substring("schema-element(".length(), s.length() - 1).trim();
            return new ElementTest(inside);
        }
        if (s.startsWith("schema-attribute(") && s.endsWith(")")) {
            String inside = s.substring("schema-attribute(".length(), s.length() - 1).trim();
            return new AttributeTest(inside);
        }
        if (s.startsWith("element(") && s.endsWith(")")) {
            String inside = s.substring("element(".length(), s.length() - 1).trim();
            if (inside.isEmpty() || "*".equals(inside)) {
                return ElementTest.ANY;
            }
            int comma = inside.indexOf(',');
            String elementName = comma >= 0 ? inside.substring(0, comma).trim() : inside;
            return new ElementTest(elementName);
        }
        if (s.startsWith("attribute(") && s.endsWith(")")) {
            String inside = s.substring("attribute(".length(), s.length() - 1).trim();
            if (inside.isEmpty() || "*".equals(inside)) {
                return AttributeTest.ANY;
            }
            int comma = inside.indexOf(',');
            String attrName = comma >= 0 ? inside.substring(0, comma).trim() : inside;
            return new AttributeTest(attrName);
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
            return DocumentTest.INSTANCE;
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

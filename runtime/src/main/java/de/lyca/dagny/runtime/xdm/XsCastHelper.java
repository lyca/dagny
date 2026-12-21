// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.AtomicItemType;

import java.math.BigInteger;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Spec-compliant XPath 3.1 / F&amp;O Section 19 type casting, lexical validation,
 * and range checking for primitive and built-in derived XML Schema types.
 */
public final class XsCastHelper {

    public static final String XS_NS = "http://www.w3.org/2001/XMLSchema";
    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private static final Pattern LANGUAGE_LEXICAL = Pattern.compile("^[a-zA-Z]{1,8}(?:-[a-zA-Z0-9]{1,8})*$");

    private static final BigInteger MAX_UNSIGNED_LONG = new BigInteger("18446744073709551615");
    private static final BigInteger MAX_UNSIGNED_INT = BigInteger.valueOf(0xFFFFFFFFL);
    private static final BigInteger MAX_UNSIGNED_SHORT = BigInteger.valueOf(0xFFFFL);
    private static final BigInteger MAX_UNSIGNED_BYTE = BigInteger.valueOf(0xFFL);
    private static final BigInteger MIN_INT = BigInteger.valueOf(Integer.MIN_VALUE);
    private static final BigInteger MAX_INT = BigInteger.valueOf(Integer.MAX_VALUE);
    private static final BigInteger MIN_SHORT = BigInteger.valueOf(Short.MIN_VALUE);
    private static final BigInteger MAX_SHORT = BigInteger.valueOf(Short.MAX_VALUE);
    private static final BigInteger MIN_BYTE = BigInteger.valueOf(Byte.MIN_VALUE);
    private static final BigInteger MAX_BYTE = BigInteger.valueOf(Byte.MAX_VALUE);
    private static final BigInteger MIN_LONG = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);

    private static final Set<String> KNOWN_CAST_ATOMIC_TYPES = Set.of(
            "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY",
            "boolean",
            "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
            "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte", "positiveInteger",
            "decimal", "double", "float",
            "date", "dateTime", "dateTimeStamp", "time", "duration", "dayTimeDuration", "yearMonthDuration",
            "gYearMonth", "gYear", "gMonthDay", "gDay", "gMonth",
            "hexBinary", "base64Binary", "anyURI", "QName", "untypedAtomic"
    );

    private XsCastHelper() {}

    public static String stripXsPrefix(String typeName) {
        if (typeName == null) return "";
        String s = typeName.trim();
        if (s.startsWith("Q{" + XS_NS + "}")) {
            return s.substring(("Q{" + XS_NS + "}").length());
        }
        if (s.startsWith("xs:") || s.startsWith("xsd:")) {
            return s.substring(s.indexOf(':') + 1);
        }
        return s;
    }

    public static boolean isAbstractTargetType(String typeName) {
        String s = stripXsPrefix(typeName);
        return "anyAtomicType".equals(s) || "anySimpleType".equals(s) || "NOTATION".equals(s);
    }

    public static boolean isValidConstructorType(String localName) {
        return KNOWN_CAST_ATOMIC_TYPES.contains(localName)
                || "numeric".equals(localName)
                || "error".equals(localName)
                || "NMTOKENS".equals(localName)
                || "IDREFS".equals(localName)
                || "ENTITIES".equals(localName);
    }

    public static boolean isKnownCastAtomicType(String typeName) {
        return KNOWN_CAST_ATOMIC_TYPES.contains(stripXsPrefix(typeName));
    }

    public static Sequence castSequence(Sequence seq, String targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        String clean = stripXsPrefix(targetType);
        if (isAbstractTargetType(clean)) {
            throw new StaticError("XPST0080", "Target type of cast cannot be " + targetType);
        }
        boolean isList = "NMTOKENS".equals(clean) || "IDREFS".equals(clean) || "ENTITIES".equals(clean);
        if (!"numeric".equals(clean) && !"error".equals(clean) && !isList && !KNOWN_CAST_ATOMIC_TYPES.contains(clean)) {
            throw new StaticError("XPST0051", "Unknown atomic type: " + targetType);
        }
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new TypeError("XPTY0004", "Empty sequence not allowed for cast as " + targetType);
        }
        if (isList) {
            return constructListType(atomized, clean);
        }
        if (atomized.size() > 1) {
            throw new TypeError("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
        }
        AtomicItem item = (AtomicItem) atomized.head();
        return castAtomicItem(item, clean, namespaces);
    }

    public static Sequence castSequence(Sequence seq, AtomicType targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        if (targetType == null) {
            throw new StaticError("XPST0051", "Unknown atomic type: null");
        }
        if (targetType == AtomicType.INTEGER) {
            if (seq instanceof IntegerValue iv) {
                return iv.schemaTypeName() == null ? iv : IntegerValue.of(iv.value());
            }
            if (seq instanceof NodeItem ni) {
                return parseIntegerLexical(nodeRawCharSequence(ni.nodeStore(), ni.nodeId()));
            }
            if (seq instanceof NodeSequence ns && ns.size() == 1) {
                return parseIntegerLexical(nodeRawCharSequence(ns.nodeStore(), ns.firstNodeId()));
            }
        }
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new TypeError("XPTY0004", "Empty sequence not allowed for cast as " + targetType);
        }
        if (atomized.size() > 1) {
            throw new TypeError("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
        }
        AtomicItem item = (AtomicItem) atomized.head();
        return targetType == AtomicType.QNAME ? castToQName(item, namespaces) : XdmCoercion.castAs(item, targetType);
    }

    public static boolean castableSequence(Sequence seq, AtomicType targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        if (targetType == null) {
            throw new StaticError("XPST0051", "Unknown atomic type: null");
        }
        Sequence atomized;
        try {
            atomized = XdmCoercion.atomize(seq);
        } catch (Exception e) {
            return false;
        }
        if (atomized.isEmpty()) {
            return allowsEmpty;
        }
        if (atomized.size() > 1 || !(atomized.head() instanceof AtomicItem item)) {
            return false;
        }
        try {
            if (targetType == AtomicType.QNAME) {
                castToQName(item, namespaces);
            } else {
                XdmCoercion.castAs(item, targetType);
            }
            return true;
        } catch (StaticError se) {
            throw se;
        } catch (Exception e) {
            return false;
        }
    }

    public static Sequence castSequence(Sequence seq, AtomicItemType targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        if (targetType == null) {
            throw new StaticError("XPST0051", "Unknown atomic type: null");
        }
        if (targetType == AtomicItemType.ANY_ATOMIC_TYPE || targetType == AtomicItemType.NOTATION) {
            throw new StaticError("XPST0080", "Target type of cast cannot be " + targetType.typeName());
        }
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new TypeError("XPTY0004", "Empty sequence not allowed for cast as " + targetType.typeName());
        }
        if (atomized.size() > 1) {
            throw new TypeError("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
        }
        AtomicItem item = (AtomicItem) atomized.head();
        return castAtomicItem(item, targetType, namespaces);
    }

    public static boolean castableSequence(Sequence seq, AtomicItemType targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        if (targetType == null) {
            throw new StaticError("XPST0051", "Unknown atomic type: null");
        }
        if (targetType == AtomicItemType.ANY_ATOMIC_TYPE || targetType == AtomicItemType.NOTATION) {
            throw new StaticError("XPST0080", "Target type of castable cannot be " + targetType.typeName());
        }
        Sequence atomized;
        try {
            atomized = XdmCoercion.atomize(seq);
        } catch (Exception e) {
            return false;
        }
        if (atomized.isEmpty()) {
            return allowsEmpty;
        }
        if (atomized.size() > 1 || !(atomized.head() instanceof AtomicItem item)) {
            return false;
        }
        try {
            castAtomicItem(item, targetType, namespaces);
            return true;
        } catch (StaticError se) {
            throw se;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean castableSequence(Sequence seq, String targetType, boolean allowsEmpty, Map<String, String> namespaces) {
        String clean = stripXsPrefix(targetType);
        if (isAbstractTargetType(clean)) {
            throw new StaticError("XPST0080", "Target type of castable cannot be " + targetType);
        }
        boolean isList = "NMTOKENS".equals(clean) || "IDREFS".equals(clean) || "ENTITIES".equals(clean);
        if (!"numeric".equals(clean) && !"error".equals(clean) && !isList && !KNOWN_CAST_ATOMIC_TYPES.contains(clean)) {
            throw new StaticError("XPST0051", "Unknown atomic type: " + targetType);
        }
        Sequence atomized;
        try {
            atomized = XdmCoercion.atomize(seq);
        } catch (Exception e) {
            return false;
        }
        if (atomized.isEmpty()) {
            return allowsEmpty;
        }
        if (isList) {
            try {
                constructListType(atomized, clean);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        if (atomized.size() > 1 || !(atomized.head() instanceof AtomicItem item)) {
            return false;
        }
        try {
            castAtomicItem(item, clean, namespaces);
            return true;
        } catch (StaticError se) {
            throw se;
        } catch (Exception e) {
            return false;
        }
    }

    private static CharSequence nodeRawCharSequence(NodeStore store, int nodeId) {
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.TEXT || kind == NodeKind.COMMENT
                || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            return store.getRawValue(nodeId);
        }
        return store.getStringValue(nodeId);
    }

    private static IntegerItem parseIntegerLexical(CharSequence raw) {
        int start = 0;
        int end = raw.length();
        while (start < end && isXmlWhitespace(raw.charAt(start))) start++;
        while (end > start && isXmlWhitespace(raw.charAt(end - 1))) end--;
        int len = end - start;
        if (len == 0) {
            throw new DynamicError("FORG0001", "Cannot cast to integer: ");
        }
        int i = start;
        boolean neg = false;
        char first = raw.charAt(i);
        if (first == '+' || first == '-') {
            if (len == 1) {
                throw new DynamicError("FORG0001", "Cannot cast to integer: " + raw.subSequence(start, end));
            }
            neg = (first == '-');
            i++;
        }
        while (i < end && raw.charAt(i) == '0') i++;
        if (end - i <= 18) {
            long acc = 0L;
            for (; i < end; i++) {
                char c = raw.charAt(i);
                if (c < '0' || c > '9') {
                    throw new DynamicError("FORG0001", "Cannot cast to integer: " + raw.subSequence(start, end));
                }
                acc = acc * 10L + (c - '0');
            }
            return IntegerValue.of(neg ? -acc : acc);
        }
        String s = raw.subSequence(start, end).toString();
        if (!isValidIntegerLexical(s)) {
            throw new DynamicError("FORG0001", "Cannot cast to integer: " + s);
        }
        try {
            return IntegerItem.of(s);
        } catch (NumberFormatException e) {
            throw new DynamicError("FORG0001", "Cannot cast to integer: " + s);
        }
    }

    public static AtomicItem castAtomicItem(AtomicItem item, String targetType, Map<String, String> namespaces) {
        String clean = stripXsPrefix(targetType);
        return switch (clean) {
            case "error" -> throw new DynamicError("FORG0001", "Cannot cast non-empty value to xs:error");
            case "numeric" -> XdmCoercion.castToNumeric(item);
            case "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" ->
                    castToStringSubtype(item.stringValue(), clean);
            case "integer" -> XdmCoercion.castAs(item, AtomicType.INTEGER);
            case "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
                 "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte", "positiveInteger" -> {
                IntegerItem ii = XdmCoercion.castAs(item, AtomicType.INTEGER) instanceof IntegerItem intItem
                        ? intItem
                        : IntegerValue.of(item.asLong());
                validateIntegerRange(ii.asBigInteger(), clean, item.stringValue());
                yield ii instanceof BigIntegerValue bv
                        ? BigIntegerValue.of(bv.asBigInteger(), clean)
                        : IntegerValue.of(ii.asLong(), clean);
            }
            case "QName" -> castToQName(item, namespaces);
            case "dateTimeStamp" -> {
                DateTimeValue dt = (DateTimeValue) XdmCoercion.castAs(item, AtomicType.DATE_TIME);
                if (dt.offset() == null) {
                    throw new DynamicError("FORG0001", "xs:dateTimeStamp requires an explicit timezone: " + item.stringValue());
                }
                yield new DateTimeValue(dt.asLocalDateTime(), dt.offset(), dt.rawString(), "dateTimeStamp");
            }
            default -> {
                AtomicType targetAtomicType = toPrimitiveAtomicType(clean);
                if (targetAtomicType == null) {
                    throw new StaticError("XPST0051", "Unknown atomic type: " + targetType);
                }
                yield XdmCoercion.castAs(item, targetAtomicType);
            }
        };
    }

    public static AtomicItem castAtomicItem(AtomicItem item, AtomicItemType targetType, Map<String, String> namespaces) {
        if (targetType == null) {
            throw new StaticError("XPST0051", "Unknown atomic type: null");
        }
        return switch (targetType) {
            case ERROR -> throw new DynamicError("FORG0001", "Cannot cast non-empty value to xs:error");
            case NUMERIC -> XdmCoercion.castToNumeric(item);
            case STRING, NORMALIZED_STRING, TOKEN, LANGUAGE, NMTOKEN, NAME, NCNAME, ID, IDREF, ENTITY ->
                    castToStringSubtype(item.stringValue(), targetType.localName());
            case INTEGER -> XdmCoercion.castAs(item, AtomicType.INTEGER);
            case NON_POSITIVE_INTEGER, NEGATIVE_INTEGER, LONG, INT, SHORT, BYTE,
                 NON_NEGATIVE_INTEGER, UNSIGNED_LONG, UNSIGNED_INT, UNSIGNED_SHORT, UNSIGNED_BYTE, POSITIVE_INTEGER -> {
                IntegerItem ii = XdmCoercion.castAs(item, AtomicType.INTEGER) instanceof IntegerItem intItem
                        ? intItem
                        : IntegerValue.of(item.asLong());
                String local = targetType.localName();
                validateIntegerRange(ii.asBigInteger(), local, item.stringValue());
                yield ii instanceof BigIntegerValue bv
                        ? BigIntegerValue.of(bv.asBigInteger(), local)
                        : IntegerValue.of(ii.asLong(), local);
            }
            case QNAME -> castToQName(item, namespaces);
            case DATE_TIME_STAMP -> {
                DateTimeValue dt = (DateTimeValue) XdmCoercion.castAs(item, AtomicType.DATE_TIME);
                if (dt.offset() == null) {
                    throw new DynamicError("FORG0001", "xs:dateTimeStamp requires an explicit timezone: " + item.stringValue());
                }
                yield new DateTimeValue(dt.asLocalDateTime(), dt.offset(), dt.rawString(), "dateTimeStamp");
            }
            case ANY_ATOMIC_TYPE, NOTATION ->
                    throw new StaticError("XPST0080", "Target type of cast cannot be " + targetType.typeName());
            default -> {
                AtomicType prim = targetType.targetAtomicType();
                if (prim == null) {
                    throw new StaticError("XPST0051", "Unknown atomic type: " + targetType.typeName());
                }
                yield XdmCoercion.castAs(item, prim);
            }
        };
    }

    public static Sequence constructListType(Sequence seq, String localName) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            return Sequence.empty();
        }
        if (atomized.size() > 1) {
            throw new TypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:" + localName);
        }
        Item head = atomized.head();
        if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof DoeStringValue)) {
            throw new TypeError("XPTY0004", "Cannot cast " + head.getClass().getSimpleName() + " to xs:" + localName);
        }
        String collapsed = collapseXmlWhitespace(head.stringValue());
        if (collapsed.isEmpty()) {
            throw new DynamicError("FORG0001", "Empty value is invalid for xs:" + localName + " (minLength=1)");
        }
        String[] parts = collapsed.split(" ");
        String itemSubtype = switch (localName) {
            case "NMTOKENS" -> "NMTOKEN";
            case "IDREFS" -> "IDREF";
            case "ENTITIES" -> "ENTITY";
            default -> null;
        };
        Sequence.Builder b = Sequence.builder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            switch (localName) {
                case "NMTOKENS" -> {
                    if (!isValidNmtoken(part)) {
                        throw new DynamicError("FORG0001", "Invalid NMTOKEN in xs:NMTOKENS: " + part);
                    }
                }
                case "IDREFS", "ENTITIES" -> {
                    if (!isValidNCName(part)) {
                        throw new DynamicError("FORG0001", "Invalid NCName in xs:" + localName + ": " + part);
                    }
                }
                default -> {}
            }
            b.add(StringValue.of(part, itemSubtype));
        }
        return b.build();
    }

    public static AtomicType toPrimitiveAtomicType(String cleanName) {
        return switch (cleanName) {
            case "string" -> AtomicType.STRING;
            case "untypedAtomic" -> AtomicType.UNTYPED_ATOMIC;
            case "boolean" -> AtomicType.BOOLEAN;
            case "integer" -> AtomicType.INTEGER;
            case "decimal" -> AtomicType.DECIMAL;
            case "double" -> AtomicType.DOUBLE;
            case "float" -> AtomicType.FLOAT;
            case "date" -> AtomicType.DATE;
            case "dateTime" -> AtomicType.DATE_TIME;
            case "time" -> AtomicType.TIME;
            case "duration" -> AtomicType.DURATION;
            case "dayTimeDuration" -> AtomicType.DAY_TIME_DURATION;
            case "yearMonthDuration" -> AtomicType.YEAR_MONTH_DURATION;
            case "gYearMonth" -> AtomicType.G_YEAR_MONTH;
            case "gYear" -> AtomicType.G_YEAR;
            case "gMonthDay" -> AtomicType.G_MONTH_DAY;
            case "gDay" -> AtomicType.G_DAY;
            case "gMonth" -> AtomicType.G_MONTH;
            case "hexBinary" -> AtomicType.HEX_BINARY;
            case "base64Binary" -> AtomicType.BASE64_BINARY;
            case "anyURI" -> AtomicType.ANY_URI;
            case "QName" -> AtomicType.QNAME;
            default -> null;
        };
    }

    public static boolean isStringCompatible(AtomicType t) {
        return t == AtomicType.STRING || t == AtomicType.UNTYPED_ATOMIC;
    }

    public static boolean isValidIntegerLexical(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int len = s.length();
        int i = 0;
        char first = s.charAt(0);
        if (first == '+' || first == '-') {
            if (len == 1) {
                return false;
            }
            i = 1;
        }
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public static boolean isValidDecimalLexical(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int len = s.length();
        int i = 0;
        char first = s.charAt(0);
        if (first == '+' || first == '-') {
            i = 1;
        }
        boolean hasDigit = false;
        boolean hasDot = false;
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
            } else if (c == '.' && !hasDot) {
                hasDot = true;
            } else {
                return false;
            }
        }
        return hasDigit;
    }

    public static boolean isValidFloatDoubleLexical(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        int len = s.length();
        int i = 0;
        char first = s.charAt(0);
        if (first == '+' || first == '-') {
            i = 1;
        }
        boolean hasDigit = false;
        boolean hasDot = false;
        while (i < len) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
                i++;
            } else if (c == '.' && !hasDot) {
                hasDot = true;
                i++;
            } else {
                break;
            }
        }
        if (!hasDigit) {
            return false;
        }
        if (i == len) {
            return true;
        }
        char exp = s.charAt(i);
        if (exp != 'e' && exp != 'E') {
            return false;
        }
        i++;
        if (i < len && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
            i++;
        }
        if (i == len) {
            return false;
        }
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    public static StringValue castToStringSubtype(String raw, String subtype) {
        if ("string".equals(subtype)) {
            return StringValue.of(raw);
        }
        if ("normalizedString".equals(subtype)) {
            return StringValue.of(normalizeXmlWhitespace(raw), subtype);
        }
        String collapsed = collapseXmlWhitespace(raw);
        boolean valid = switch (subtype) {
            case "token" -> true;
            case "language" -> isValidLanguage(collapsed);
            case "NMTOKEN" -> isValidNmtoken(collapsed);
            case "Name" -> isValidName(collapsed);
            case "NCName", "ID", "IDREF", "ENTITY" -> isValidNCName(collapsed);
            default -> false;
        };
        if (!valid) {
            throw new DynamicError("FORG0001", "Invalid xs:" + subtype + " value: '" + raw + "'");
        }
        return StringValue.of(collapsed, subtype);
    }

    public static QNameValue castToQName(AtomicItem item, Map<String, String> namespaces) {
        if (item instanceof QNameValue qv) {
            return qv;
        }
        if (!isStringCompatible(item.atomicType())) {
            throw new TypeError("XPTY0004", "Cannot cast " + item.atomicType() + " to xs:QName");
        }
        String str = trimXmlWhitespace(item.stringValue());
        if (!isValidQName(str)) {
            throw new DynamicError("FORG0001", "Invalid lexical QName: '" + item.stringValue() + "'");
        }
        int colon = str.indexOf(':');
        if (colon > 0) {
            String prefix = str.substring(0, colon);
            String local = str.substring(colon + 1);
            String uri = XML_NS.equals(prefix) || "xml".equals(prefix)
                    ? XML_NS
                    : (namespaces != null ? namespaces.get(prefix) : null);
            if (uri == null) {
                throw new DynamicError("FONS0004", "Namespace prefix '" + prefix + "' is not declared for QName cast");
            }
            return QNameValue.of(prefix, uri, local);
        }
        String defaultUri = namespaces != null ? namespaces.getOrDefault("", "") : "";
        return QNameValue.of("", defaultUri, str);
    }

    private static void validateIntegerRange(BigInteger val, String type, String raw) {
        boolean ok = switch (type) {
            case "integer" -> true;
            case "nonPositiveInteger" -> val.signum() <= 0;
            case "negativeInteger" -> val.signum() < 0;
            case "nonNegativeInteger" -> val.signum() >= 0;
            case "positiveInteger" -> val.signum() > 0;
            case "long" -> val.compareTo(MIN_LONG) >= 0 && val.compareTo(MAX_LONG) <= 0;
            case "int" -> val.compareTo(MIN_INT) >= 0 && val.compareTo(MAX_INT) <= 0;
            case "short" -> val.compareTo(MIN_SHORT) >= 0 && val.compareTo(MAX_SHORT) <= 0;
            case "byte" -> val.compareTo(MIN_BYTE) >= 0 && val.compareTo(MAX_BYTE) <= 0;
            case "unsignedLong" -> val.signum() >= 0 && val.compareTo(MAX_UNSIGNED_LONG) <= 0;
            case "unsignedInt" -> val.signum() >= 0 && val.compareTo(MAX_UNSIGNED_INT) <= 0;
            case "unsignedShort" -> val.signum() >= 0 && val.compareTo(MAX_UNSIGNED_SHORT) <= 0;
            case "unsignedByte" -> val.signum() >= 0 && val.compareTo(MAX_UNSIGNED_BYTE) <= 0;
            default -> false;
        };
        if (!ok) {
            throw new DynamicError("FORG0001", "Value '" + raw + "' is out of range for xs:" + type);
        }
    }

    public static String trimXmlWhitespace(String s) {
        if (s == null || s.isEmpty()) return "";
        int start = 0;
        int end = s.length();
        while (start < end && isXmlWhitespace(s.charAt(start))) start++;
        while (end > start && isXmlWhitespace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    public static String normalizeXmlWhitespace(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r' || c == '\n' || c == '\t') {
                if (sb == null) {
                    sb = new StringBuilder(s.length());
                    sb.append(s, 0, i);
                }
                sb.append(' ');
            } else if (sb != null) {
                sb.append(c);
            }
        }
        return sb != null ? sb.toString() : s;
    }

    public static String collapseXmlWhitespace(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean pendingSpace = false;
        boolean seenContent = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isXmlWhitespace(c)) {
                if (seenContent) {
                    pendingSpace = true;
                }
            } else {
                if (pendingSpace) {
                    sb.append(' ');
                    pendingSpace = false;
                }
                sb.append(c);
                seenContent = true;
            }
        }
        return sb.toString();
    }

    private static boolean isXmlWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    public static boolean isValidLanguage(String s) {
        return s != null && LANGUAGE_LEXICAL.matcher(s).matches();
    }

    public static boolean isValidQName(String s) {
        if (s == null || s.isEmpty()) return false;
        int colon = s.indexOf(':');
        if (colon < 0) {
            return isValidNCName(s);
        }
        if (s.indexOf(':', colon + 1) >= 0) {
            return false;
        }
        return isValidNCName(s.substring(0, colon)) && isValidNCName(s.substring(colon + 1));
    }

    public static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty()) return false;
        int cp0 = s.codePointAt(0);
        if (cp0 == ':' || !isNameStartChar(cp0)) return false;
        for (int i = Character.charCount(cp0); i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (cp == ':' || !isNameChar(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    public static boolean isValidName(String s) {
        if (s == null || s.isEmpty()) return false;
        int cp0 = s.codePointAt(0);
        if (!isNameStartChar(cp0)) return false;
        for (int i = Character.charCount(cp0); i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!isNameChar(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    public static boolean isValidNmtoken(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (!isNameChar(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private static boolean isNameStartChar(int c) {
        return c == ':'
                || (c >= 'A' && c <= 'Z')
                || c == '_'
                || (c >= 'a' && c <= 'z')
                || (c >= 0xC0 && c <= 0xD6)
                || (c >= 0xD8 && c <= 0xF6)
                || (c >= 0xF8 && c <= 0x2FF)
                || (c >= 0x370 && c <= 0x37D)
                || (c >= 0x37F && c <= 0x1FFF)
                || (c >= 0x200C && c <= 0x200D)
                || (c >= 0x2070 && c <= 0x218F)
                || (c >= 0x2C00 && c <= 0x2FEF)
                || (c >= 0x3001 && c <= 0xD7FF)
                || (c >= 0xF900 && c <= 0xFDCF)
                || (c >= 0xFDF0 && c <= 0xFFFD)
                || (c >= 0x10000 && c <= 0xEFFFF);
    }

    private static boolean isNameChar(int c) {
        return isNameStartChar(c)
                || c == '-'
                || c == '.'
                || (c >= '0' && c <= '9')
                || c == 0xB7
                || (c >= 0x0300 && c <= 0x036F)
                || (c >= 0x203F && c <= 0x2040);
    }
}

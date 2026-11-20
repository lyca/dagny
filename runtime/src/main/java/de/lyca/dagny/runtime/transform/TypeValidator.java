package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.xdm.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Validates and coerces runtime sequences against XDM SequenceTypes.
 */
public final class TypeValidator {

    private static final Map<String, SequenceType> SEQUENCE_TYPE_CACHE = new ConcurrentHashMap<>();

    private TypeValidator() {}

    public static SequenceType parseSequenceType(String asTypeStr) {
        if (asTypeStr == null || asTypeStr.isBlank()) {
            return SequenceType.ANY;
        }
        return SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr.trim(), SequenceTypeParser::parse);
    }

    public static boolean matchesSequenceType(Controller ctrl, Sequence seq, SequenceType sequenceType) {
        return sequenceType == null || sequenceType.matches(seq != null ? seq : Sequence.empty());
    }

    public static Sequence treatAs(Controller ctrl, Sequence seq, SequenceType sequenceType) {
        Sequence val = seq != null ? seq : Sequence.empty();
        if (sequenceType != null && !sequenceType.matches(val)) {
            throw new XsltDynamicError("XPDY0050", "Value (" + val + ") does not match treat as type " + sequenceType);
        }
        return val;
    }

    public static boolean isNumericUnionType(String typeStr) {
        if (typeStr == null) return false;
        String s = typeStr.trim();
        if (s.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
            s = s.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
        } else if (s.startsWith("xs:") || s.startsWith("xsd:")) {
            s = s.substring(s.indexOf(':') + 1);
        }
        return "numeric".equals(s);
    }

    public static AtomicType resolveCastAtomicType(String typeStr) {
        String s = typeStr != null ? typeStr.trim() : "";
        if (s.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
            s = s.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
        } else if (s.startsWith("xs:") || s.startsWith("xsd:")) {
            s = s.substring(s.indexOf(':') + 1);
        }
        return switch (s) {
            case "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" -> AtomicType.STRING;
            case "boolean" -> AtomicType.BOOLEAN;
            case "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
                 "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
                 "positiveInteger" -> AtomicType.INTEGER;
            case "decimal" -> AtomicType.DECIMAL;
            case "double" -> AtomicType.DOUBLE;
            case "float" -> AtomicType.FLOAT;
            case "date" -> AtomicType.DATE;
            case "dateTime" -> AtomicType.DATE_TIME;
            case "time" -> AtomicType.TIME;
            case "duration" -> AtomicType.DURATION;
            case "dayTimeDuration" -> AtomicType.DAY_TIME_DURATION;
            case "yearMonthDuration" -> AtomicType.YEAR_MONTH_DURATION;
            case "anyURI" -> AtomicType.ANY_URI;
            case "QName" -> AtomicType.QNAME;
            case "untypedAtomic" -> AtomicType.UNTYPED_ATOMIC;
            default -> throw new XsltStaticError("XPST0051", "Unknown atomic type: " + typeStr);
        };
    }

    public static Sequence castAs(Controller ctrl, Sequence seq, String targetType, boolean allowsEmpty) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new XsltDynamicError("XPTY0004", "Empty sequence not allowed for cast as " + targetType);
        }
        if (atomized.size() > 1) {
            throw new XsltDynamicError("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
        }
        AtomicItem item = (AtomicItem) atomized.head();
        if (isNumericUnionType(targetType)) {
            return XdmCoercion.castToNumeric(item);
        }
        AtomicType targetAtomicType = resolveCastAtomicType(targetType);
        if (targetAtomicType == AtomicType.QNAME && item.atomicType() != AtomicType.QNAME
                && ctrl != null && ctrl.stylesheetNamespaces() != null) {
            String str = item.stringValue().trim();
            int colon = str.indexOf(':');
            if (colon > 0) {
                String prefix = str.substring(0, colon);
                String local = str.substring(colon + 1);
                String uri = ctrl.stylesheetNamespaces().get(prefix);
                if (uri != null) {
                    return QNameValue.of(prefix, uri, local);
                }
            }
        }
        return XdmCoercion.castAs(item, targetAtomicType);
    }

    public static boolean castableAs(Controller ctrl, Sequence seq, String targetType, boolean allowsEmpty) {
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
            if (isNumericUnionType(targetType)) {
                XdmCoercion.castToNumeric(item);
                return true;
            }
            AtomicType targetAtomicType = resolveCastAtomicType(targetType);
            XdmCoercion.castAs(item, targetAtomicType);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Sequence validateAndCoerce(String name, Sequence val, String asTypeStr) {
        return validateAndCoerce(name, val, asTypeStr, "XTTE0570");
    }

    public static Sequence validateAndCoerce(String name, Sequence val, SequenceType st) {
        return validateAndCoerce(name, val, st, "XTTE0570");
    }

    public static Sequence validateAndCoerceFunctionParam(String desc, Sequence val, SequenceType asType) {
        if (asType == null) {
            return val != null ? val : Sequence.empty();
        }
        boolean allowsEmpty = asType.allowsEmpty();
        if (val == null || val.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("with-param") ? "XTTE0590" : "XPTY0004";
            throw new XsltTypeError(code, "Argument for " + desc + " () does not match declared type " + asType);
        }
        if (asType.itemType() instanceof TypedFunctionTest) {
            return coerceFunctionSequence(val, asType, desc, false);
        }
        if (asType.matches(val)) {
            return val;
        }
        String code = desc.startsWith("with-param") ? "XTTE0590" : "XPTY0004";
        Sequence coerced;
        try {
            coerced = coerceFunctionParamToType(val, asType.toString());
        } catch (XsltDynamicError de) {
            if (isCastError(de)) {
                throw new XsltTypeError(code, "Argument for " + desc + " (" + val + ") does not match declared type " + asType, de);
            }
            throw de;
        }
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new XsltTypeError(code, "Argument for " + desc + " () does not match declared type " + asType);
        }
        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new XsltTypeError("XPTY0004", "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
            }
            throw new XsltTypeError(code, "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
        }
        return coerced;
    }

    public static Sequence validateAndCoerceFunctionReturn(String desc, Sequence val, SequenceType asType) {
        if (asType == null) {
            return val != null ? val : Sequence.empty();
        }
        boolean allowsEmpty = asType.allowsEmpty();
        if (val == null || val.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("xsl:evaluate") ? "XPTY0004" : "XTTE0780";
            throw new XsltTypeError(code, "Result of " + desc + " () does not match declared return type " + asType);
        }
        if (asType.itemType() instanceof TypedFunctionTest) {
            return coerceFunctionSequence(val, asType, desc, true);
        }
        if (asType.matches(val)) {
            return val;
        }
        String code = desc.startsWith("xsl:evaluate") ? "XPTY0004" : "XTTE0780";
        Sequence coerced;
        try {
            coerced = coerceToType(val, asType.toString());
        } catch (XsltDynamicError de) {
            if (isCastError(de)) {
                throw new XsltTypeError(code, "Result of " + desc + " (" + val + ") does not match declared return type " + asType, de);
            }
            throw de;
        }
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new XsltTypeError(code, "Result of " + desc + " () does not match declared return type " + asType);
        }
        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new XsltTypeError("XPTY0004", "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
            }
            throw new XsltTypeError(code, "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
        }
        return coerced;
    }

    private static Sequence coerceFunctionSequence(Sequence val, SequenceType asType, String desc, boolean isReturn) {
        if (asType == null || !(asType.itemType() instanceof TypedFunctionTest tft)) {
            return val;
        }
        if (val == null || val.isEmpty()) {
            if (asType.occurrence() == Occurrence.ZERO_OR_ONE || asType.occurrence() == Occurrence.ZERO_OR_MORE) {
                return val;
            }
            throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " is empty sequence, expected " + asType);
        }
        if (asType.occurrence() == Occurrence.EXACTLY_ONE || asType.occurrence() == Occurrence.ZERO_OR_ONE) {
            if (val.size() > 1) {
                throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " has " + val.size() + " items, expected at most one");
            }
        }
        List<Item> coercedItems = new ArrayList<>();
        SequenceIterator it = val.iterate();
        while (it.hasNext()) {
            Item itm = it.next();
            if (!(itm instanceof FunctionItem fn)) {
                throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " item " + itm + " is not a function item");
            }
            if (fn.arity() != -1 && fn.arity() != tft.paramTypes().size()) {
                throw new XsltTypeError("XPTY0004", "Function arity " + fn.arity() + " does not match expected arity " + tft.paramTypes().size());
            }

            FunctionItem coercedFn = new FunctionItem() {
                @Override
                public int arity() {
                    return tft.paramTypes().size();
                }

                @Override
                public QNameValue functionName() {
                    return fn.functionName();
                }

                @Override
                public List<SequenceType> parameterTypes() {
                    return tft.paramTypes();
                }

                @Override
                public SequenceType returnType() {
                    return tft.returnType();
                }

                @Override
                public Sequence invoke(List<Sequence> args) {
                    return invoke(args, null);
                }

                @Override
                public Sequence invoke(List<Sequence> args, DynamicCallContext callContext) {
                    List<Sequence> fnArgs = new ArrayList<>();
                    List<SequenceType> expectedArgTypes = (fn.parameterTypes() != null && fn.parameterTypes().size() == tft.paramTypes().size())
                            ? fn.parameterTypes()
                            : tft.paramTypes();

                    for (int i = 0; i < args.size(); i++) {
                        Sequence a = args.get(i);
                        if (i < tft.paramTypes().size()) {
                            SequenceType wrapperType = tft.paramTypes().get(i);
                            if (wrapperType != null && !wrapperType.matches(a)) {
                                Sequence coercedArg;
                                try {
                                    coercedArg = coerceFunctionParamToType(a, wrapperType.toString());
                                } catch (XsltDynamicError de) {
                                    if (isCastError(de)) {
                                        throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to wrapper type " + wrapperType, de);
                                    }
                                    throw de;
                                }
                                if (!wrapperType.matches(coercedArg)) {
                                    throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to wrapper type " + wrapperType);
                                }
                                a = coercedArg;
                            }
                        }
                        if (i < expectedArgTypes.size()) {
                            SequenceType fnType = expectedArgTypes.get(i);
                            if (fnType != null && !fnType.matches(a)) {
                                Sequence coercedArg;
                                try {
                                    coercedArg = coerceFunctionParamToType(a, fnType.toString());
                                } catch (XsltDynamicError de) {
                                    if (isCastError(de)) {
                                        throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to function parameter type " + fnType, de);
                                    }
                                    throw de;
                                }
                                if (!fnType.matches(coercedArg)) {
                                    throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to function parameter type " + fnType);
                                }
                                a = coercedArg;
                            }
                        }
                        fnArgs.add(a);
                    }

                    Sequence res = fn.invoke(fnArgs, callContext);

                    if (tft.returnType() != null && !tft.returnType().matches(res)) {
                        Sequence coercedRes;
                        try {
                            coercedRes = coerceToType(res, tft.returnType().toString());
                        } catch (XsltDynamicError de) {
                            if (isCastError(de)) {
                                throw new XsltTypeError("XPTY0004", "Return value (" + res + ") cannot be converted to " + tft.returnType(), de);
                            }
                            throw de;
                        }
                        if (!tft.returnType().matches(coercedRes)) {
                            throw new XsltTypeError("XPTY0004", "Return value (" + res + ") cannot be converted to " + tft.returnType());
                        }
                        res = coercedRes;
                    }
                    return res;
                }
            };
            coercedItems.add(coercedFn);
        }
        return Sequence.of(coercedItems.toArray(Item[]::new));
    }

    public static Sequence validateAndCoerceTemplateReturn(String templateName, Sequence result, SequenceType expectedType) {
        if (expectedType == null) return result != null ? result : Sequence.empty();
        Sequence seq = result != null ? result : Sequence.empty();
        if (seq.isEmpty()) {
            if (expectedType.allowsEmpty()) return Sequence.empty();
            throw new XsltDynamicError("XTTE0505", "Template result must not be empty");
        }
        if (expectedType.matches(seq)) return seq;
        if (expectedType.toString().contains("text()")) {
            List<Item> textItems = new ArrayList<>();
            SequenceIterator it = seq.iterate();
            boolean allText = true;
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof XdmNode ni && ni.nodeKind() == NodeKind.TEXT) {
                    textItems.add(item);
                } else if (item instanceof StringValue || item instanceof DoeStringValue || item instanceof UntypedAtomic) {
                    FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
                    int tid = b.addRootText(item.stringValue());
                    textItems.add(NodeItem.of(b.build(), tid));
                } else {
                    allText = false;
                    break;
                }
            }
            if (allText) {
                Sequence textSeq = Sequence.of(textItems.toArray(Item[]::new));
                if (expectedType.matches(textSeq)) return textSeq;
            }
        }
        return validateAndCoerce(templateName, seq, expectedType, "XTTE0505");
    }

    public static Sequence validateAndCoerce(String name, Sequence val, String asTypeStr, String errorCode) {
        if (asTypeStr == null || asTypeStr.isBlank()) {
            return val != null ? val : Sequence.empty();
        }
        SequenceType st = SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr.trim(), SequenceTypeParser::parse);
        return validateAndCoerce(name, val, st, errorCode);
    }

    public static Sequence validateAndCoerce(String name, Sequence val, SequenceType st, String errorCode) {
        String code = errorCode != null ? errorCode : "XTTE0570";
        if (st == null || st == SequenceType.ANY) {
            return val != null ? val : Sequence.empty();
        }
        if (st == SequenceType.EMPTY) {
            if (val != null && !val.isEmpty()) {
                throwTypeOrDynamicError(code, "Value for " + name + " must be empty-sequence()");
            }
            return Sequence.empty();
        }
        if (val == null || val.isEmpty()) {
            if (st.allowsEmpty()) {
                return Sequence.empty();
            }
            throwTypeOrDynamicError(code, "Value for " + name + " cannot be empty; expected " + st);
        }
        if (st.matches(val)) {
            return val;
        }
        if (st.toString().contains("text()")) {
            List<Item> textItems = new ArrayList<>();
            SequenceIterator it = val.iterate();
            boolean allText = true;
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof XdmNode ni && ni.nodeKind() == NodeKind.TEXT) {
                    textItems.add(item);
                } else if (item instanceof StringValue || item instanceof DoeStringValue || item instanceof UntypedAtomic) {
                    FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
                    int tid = b.addRootText(item.stringValue());
                    textItems.add(NodeItem.of(b.build(), tid));
                } else {
                    allText = false;
                    break;
                }
            }
            if (allText) {
                Sequence textSeq = Sequence.of(textItems.toArray(Item[]::new));
                if (st.matches(textSeq)) return textSeq;
            }
        }
        Sequence coerced;
        try {
            coerced = coerceToType(val, st.toString());
        } catch (XsltDynamicError de) {
            if (isCastError(de)) {
                throwTypeOrDynamicError(code, "Value for " + name + " (" + val + ") does not match declared type " + st);
                return Sequence.empty();
            }
            throw de;
        }
        if (!st.matches(coerced)) {
            throwTypeOrDynamicError(code, "Value for " + name + " (" + val + ") does not match declared type " + st);
        }
        return coerced;
    }

    private static boolean isCastError(XsltDynamicError de) {
        String code = de.errorCode();
        return "FORG0001".equals(code) || "FODT0001".equals(code);
    }

    private static void throwTypeOrDynamicError(String code, String message) {
        if ("XTTE0505".equals(code) || (code != null && code.startsWith("XTDE"))) {
            throw new XsltDynamicError(code, message);
        }
        throw new XsltTypeError(code, message);
    }

    private static Sequence coerceFunctionParamToType(Sequence seq, String asType) {
        if (asType == null || asType.isEmpty() || seq == null || seq.isEmpty()) {
            return seq != null ? seq : Sequence.empty();
        }
        String baseType = asType.trim();
        if (baseType.endsWith("?") || baseType.endsWith("*") || baseType.endsWith("+")) {
            baseType = baseType.substring(0, baseType.length() - 1).trim();
        }
        if (seq.size() == 1 && seq.head() instanceof StringValue sv) {
            String cleanType = baseType;
            if (cleanType.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
                cleanType = cleanType.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
            } else if (cleanType.startsWith("xs:") || cleanType.startsWith("xsd:")) {
                cleanType = cleanType.substring(cleanType.indexOf(":") + 1);
            }
            return switch (cleanType) {
                case "anyURI" -> Sequence.of(AnyUriValue.of(sv.value()));
                case "untypedAtomic" -> Sequence.of(UntypedAtomic.of(sv.value()));
                case "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" -> {
                    Item c = NodeSequence.castStringToTargetType(sv.value(), baseType);
                    yield c != null ? Sequence.of(c) : seq;
                }
                default -> seq;
            };
        }
        return coerceToType(seq, asType);
    }

    public static Sequence coerceToType(Sequence seq, String asType) {
        if (asType == null || asType.isEmpty() || seq == null || seq.isEmpty()) {
            return seq != null ? seq : Sequence.empty();
        }
        String type = asType.trim();
        String baseType = type;
        if (baseType.endsWith("?") || baseType.endsWith("*") || baseType.endsWith("+")) {
            baseType = baseType.substring(0, baseType.length() - 1).trim();
        }
        if (baseType.equals("item()") || baseType.equals("node()")) {
            return seq;
        }
        if (seq instanceof NodeSequence ns) {
            return ns.atomize(baseType);
        }
        if (seq.size() == 1) {
            Item coerced = coerceItemToType(seq.head(), baseType);
            return coerced != null ? Sequence.of(coerced) : seq;
        }
        Sequence.Builder b = Sequence.builder();
        boolean changed = false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Item coerced = coerceItemToType(item, baseType);
            if (coerced != null && coerced != item) {
                b.add(coerced);
                changed = true;
            } else {
                b.add(item);
            }
        }
        return changed ? b.build() : seq;
    }

    public static Item coerceItemToType(Item item, String baseType) {
        if (item == null) return null;
        if (baseType.equals("item()") || baseType.startsWith("node") || baseType.startsWith("element")
                || baseType.startsWith("document-node") || baseType.startsWith("attribute") || baseType.startsWith("text") || baseType.startsWith("comment")) {
            return item;
        }
        if (item instanceof XdmNode ni) {
            return NodeSequence.castStringToTargetType(ni.stringValue(), baseType);
        }
        if (item instanceof UntypedAtomic ua) {
            return NodeSequence.castStringToTargetType(ua.stringValue(), baseType);
        }
        if (item instanceof StringValue sv) {
            String cleanType = baseType;
            if (cleanType.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
                cleanType = cleanType.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
            } else if (cleanType.startsWith("xs:") || cleanType.startsWith("xsd:")) {
                cleanType = cleanType.substring(cleanType.indexOf(":") + 1);
            }
            return switch (cleanType) {
                case "anyURI" -> AnyUriValue.of(sv.value());
                case "untypedAtomic" -> UntypedAtomic.of(sv.value());
                case "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" ->
                        NodeSequence.castStringToTargetType(sv.value(), baseType);
                default -> item;
            };
        }
        if (item instanceof IntegerItem iv) {
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of(iv.asDouble());
            }
            if (baseType.equals("xs:float") || baseType.endsWith(":float")) {
                return FloatValue.of((float) iv.asDouble());
            }
            if (baseType.equals("xs:decimal") || baseType.endsWith(":decimal")) {
                return DecimalValue.of(iv.asBigDecimal());
            }
            return item;
        }
        if (item instanceof DoubleValue dv) {
            if (baseType.equals("xs:integer") || baseType.endsWith(":integer")) {
                if (!Double.isNaN(dv.value()) && !Double.isInfinite(dv.value()) && dv.value() == (long) dv.value()) {
                    return IntegerValue.of((long) dv.value());
                }
            }
            return item;
        }
        if (item instanceof DecimalValue dv) {
            if (baseType.equals("xs:integer") || baseType.endsWith(":integer")) {
                try {
                    return NumericOperations.toIntegerItem(dv.asBigDecimal().toBigIntegerExact());
                } catch (ArithmeticException e) {
                    return item;
                }
            }
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of(dv.asDouble());
            }
            if (baseType.equals("xs:float") || baseType.endsWith(":float")) {
                return FloatValue.of((float) dv.asDouble());
            }
            return item;
        }
        if (item instanceof FloatValue fv) {
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of(fv.asDouble());
            }
            return item;
        }
        if (item instanceof AnyUriValue au) {
            if (baseType.equals("xs:string") || baseType.endsWith(":string")) {
                return StringValue.of(au.stringValue());
            }
            return item;
        }
        return item;
    }

    public static boolean isValidEQNameOrQName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("Q{")) {
            int close = name.indexOf("}");
            if (close < 0) return false;
            String local = name.substring(close + 1);
            return isValidNCName(local);
        }
        return isValidQName(name);
    }

    public static boolean isValidQName(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] parts = name.split(":", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (part.isEmpty() || !isValidNCName(part)) return false;
        }
        return true;
    }

    public static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }
}

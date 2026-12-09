// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DynamicCallContext;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmNode;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates and coerces runtime sequences against XDM SequenceTypes.
 */
public final class TypeValidator {

    private TypeValidator() {}

    public static SequenceType parseSequenceType(String asTypeStr) {
        if (asTypeStr == null || asTypeStr.isBlank()) {
            return SequenceType.ANY;
        }
        return SequenceTypeParser.parse(asTypeStr.trim());
    }

    public static boolean matchesSequenceType(Controller ctrl, Sequence seq, SequenceType sequenceType) {
        return sequenceType == null || sequenceType.matches(seq != null ? seq : Sequence.empty());
    }

    public static Sequence treatAs(Controller ctrl, Sequence seq, SequenceType sequenceType) {
        Sequence val = seq != null ? seq : Sequence.empty();
        if (sequenceType != null && !sequenceType.matches(val)) {
            throw new DynamicError("XPDY0050", "Value (" + val + ") does not match treat as type " + sequenceType);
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
        String s = XsCastHelper.stripXsPrefix(typeStr);
        if (XsCastHelper.isAbstractTargetType(s)) {
            throw new StaticError("XPST0080", "Target type of cast cannot be " + typeStr);
        }
        AtomicType primitive = XsCastHelper.toPrimitiveAtomicType(s);
        if (primitive != null) {
            return primitive;
        }
        if (XsCastHelper.isKnownCastAtomicType(s)) {
            return s.contains("Integer") || s.contains("Int") || s.contains("Byte") || s.contains("Short") || s.contains("Long")
                    || "int".equals(s) || "short".equals(s) || "byte".equals(s) || "long".equals(s)
                    ? AtomicType.INTEGER
                    : AtomicType.STRING;
        }
        throw new StaticError("XPST0051", "Unknown atomic type: " + typeStr);
    }

    public static Sequence castAs(Controller ctrl, Sequence seq, String targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castSequence(seq, targetType, allowsEmpty, ns);
    }

    public static boolean castableAs(Controller ctrl, Sequence seq, String targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castableSequence(seq, targetType, allowsEmpty, ns);
    }

    public static Sequence castToAtomicType(Controller ctrl, Sequence seq, AtomicType targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castSequence(seq, targetType, allowsEmpty, ns);
    }

    public static boolean castableAsAtomicType(Controller ctrl, Sequence seq, AtomicType targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castableSequence(seq, targetType, allowsEmpty, ns);
    }

    public static Sequence castToAtomicItemType(Controller ctrl, Sequence seq, AtomicItemType targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castSequence(seq, targetType, allowsEmpty, ns);
    }

    public static boolean castableAsAtomicItemType(Controller ctrl, Sequence seq, AtomicItemType targetType, boolean allowsEmpty) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        Map<String, String> ns = eff != null ? eff.stylesheetNamespaces() : null;
        return XsCastHelper.castableSequence(seq, targetType, allowsEmpty, ns);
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
            throw new TypeError(code, "Argument for " + desc + " () does not match declared type " + asType);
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
            coerced = coerceFunctionParamToType(val, asType);
        } catch (DynamicError de) {
            if (isCastError(de)) {
                throw new TypeError(code, "Argument for " + desc + " (" + val + ") does not match declared type " + asType, de);
            }
            throw de;
        }
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new TypeError(code, "Argument for " + desc + " () does not match declared type " + asType);
        }
        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new TypeError("XPTY0004", "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
            }
            throw new TypeError(code, "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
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
            throw new TypeError(code, "Result of " + desc + " () does not match declared return type " + asType);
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
            coerced = coerceToType(val, asType);
        } catch (DynamicError de) {
            if (isCastError(de)) {
                throw new TypeError(code, "Result of " + desc + " (" + val + ") does not match declared return type " + asType, de);
            }
            throw de;
        }
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new TypeError(code, "Result of " + desc + " () does not match declared return type " + asType);
        }
        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new TypeError("XPTY0004", "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
            }
            throw new TypeError(code, "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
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
            throw new TypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " is empty sequence, expected " + asType);
        }
        if (asType.occurrence() == Occurrence.EXACTLY_ONE || asType.occurrence() == Occurrence.ZERO_OR_ONE) {
            if (val.size() > 1) {
                throw new TypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " has " + val.size() + " items, expected at most one");
            }
        }
        List<Item> coercedItems = new ArrayList<>();
        SequenceIterator it = val.iterate();
        while (it.hasNext()) {
            Item itm = it.next();
            if (!(itm instanceof FunctionItem fn)) {
                throw new TypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " item " + itm + " is not a function item");
            }
            if (fn.arity() != -1 && fn.arity() != tft.paramTypes().size()) {
                throw new TypeError("XPTY0004", "Function arity " + fn.arity() + " does not match expected arity " + tft.paramTypes().size());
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
                                    coercedArg = coerceFunctionParamToType(a, wrapperType);
                                } catch (DynamicError de) {
                                    if (isCastError(de)) {
                                        throw new TypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to wrapper type " + wrapperType, de);
                                    }
                                    throw de;
                                }
                                if (!wrapperType.matches(coercedArg)) {
                                    throw new TypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to wrapper type " + wrapperType);
                                }
                                a = coercedArg;
                            }
                        }
                        if (i < expectedArgTypes.size()) {
                            SequenceType fnType = expectedArgTypes.get(i);
                            if (fnType != null && !fnType.matches(a)) {
                                Sequence coercedArg;
                                try {
                                    coercedArg = coerceFunctionParamToType(a, fnType);
                                } catch (DynamicError de) {
                                    if (isCastError(de)) {
                                        throw new TypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to function parameter type " + fnType, de);
                                    }
                                    throw de;
                                }
                                if (!fnType.matches(coercedArg)) {
                                    throw new TypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to function parameter type " + fnType);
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
                            coercedRes = coerceToType(res, tft.returnType());
                        } catch (DynamicError de) {
                            if (isCastError(de)) {
                                throw new TypeError("XPTY0004", "Return value (" + res + ") cannot be converted to " + tft.returnType(), de);
                            }
                            throw de;
                        }
                        if (!tft.returnType().matches(coercedRes)) {
                            throw new TypeError("XPTY0004", "Return value (" + res + ") cannot be converted to " + tft.returnType());
                        }
                        res = coercedRes;
                    }
                    return res;
                }

                @Override
                public void collectRetainedNodeStores(Set<NodeStore> out, Set<Object> visited) {
                    if (out == null || visited == null || fn == null) {
                        return;
                    }
                    TransformResourceTracker.collectFromSequence(fn, out, visited);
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
            throw new DynamicError("XTTE0505", "Template result must not be empty");
        }
        if (expectedType.matches(seq)) return seq;
        if (expectedType.itemType() instanceof TextTest) {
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
        if (st.itemType() instanceof TextTest) {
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
            coerced = coerceToType(val, st);
        } catch (DynamicError de) {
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

    private static boolean isCastError(DynamicError de) {
        String code = de.errorCode();
        return "FORG0001".equals(code) || "FODT0001".equals(code);
    }

    private static void throwTypeOrDynamicError(String code, String message) {
        if ("XTTE0505".equals(code) || (code != null && code.startsWith("XTDE"))) {
            throw new DynamicError(code, message);
        }
        throw new TypeError(code, message);
    }

    private static Sequence coerceFunctionParamToType(Sequence seq, SequenceType asType) {
        if (asType == null || seq == null || seq.isEmpty()) {
            return seq != null ? seq : Sequence.empty();
        }
        if (seq.size() == 1 && seq.head() instanceof StringValue sv && asType.itemType() instanceof AtomicItemType ait) {
            return switch (ait) {
                case ANY_URI -> Sequence.of(AnyUriValue.of(sv.value()));
                case UNTYPED_ATOMIC -> Sequence.of(UntypedAtomic.of(sv.value()));
                case NORMALIZED_STRING, TOKEN, LANGUAGE, NMTOKEN, NAME, NCNAME, ID, IDREF, ENTITY ->
                        Sequence.of(NodeSequence.castStringToTargetType(sv.value(), ait));
                default -> seq;
            };
        }
        return coerceToType(seq, asType);
    }

    public static Sequence coerceToType(Sequence seq, SequenceType asType) {
        if (asType == null || seq == null || seq.isEmpty()) {
            return seq != null ? seq : Sequence.empty();
        }
        ItemType itemType = asType.itemType();
        if (itemType == null || itemType == AnyItemType.INSTANCE || itemType.isNodeTest()) {
            return seq;
        }
        if (seq instanceof NodeSequence ns) {
            return ns.atomize(itemType);
        }
        if (seq.size() == 1) {
            Item coerced = coerceItemToType(seq.head(), itemType);
            return coerced != null ? Sequence.of(coerced) : seq;
        }
        Sequence.Builder b = Sequence.builder();
        boolean changed = false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Item coerced = coerceItemToType(item, itemType);
            if (coerced != null && coerced != item) {
                b.add(coerced);
                changed = true;
            } else {
                b.add(item);
            }
        }
        return changed ? b.build() : seq;
    }

    public static Item coerceItemToType(Item item, ItemType itemType) {
        if (item == null) return null;
        if (itemType == null || itemType == AnyItemType.INSTANCE || itemType.isNodeTest()) {
            return item;
        }
        if (item instanceof XdmNode ni) {
            return itemType instanceof AtomicItemType ait ? NodeSequence.castStringToTargetType(ni.stringValue(), ait) : item;
        }
        if (item instanceof UntypedAtomic ua) {
            return itemType instanceof AtomicItemType ait ? NodeSequence.castStringToTargetType(ua.stringValue(), ait) : item;
        }
        if (item instanceof StringValue sv) {
            if (itemType instanceof AtomicItemType ait) {
                return switch (ait) {
                    case ANY_URI -> AnyUriValue.of(sv.value());
                    case UNTYPED_ATOMIC -> UntypedAtomic.of(sv.value());
                    case NORMALIZED_STRING, TOKEN, LANGUAGE, NMTOKEN, NAME, NCNAME, ID, IDREF, ENTITY ->
                            NodeSequence.castStringToTargetType(sv.value(), ait);
                    default -> item;
                };
            }
            return item;
        }
        if (item instanceof IntegerItem iv) {
            if (itemType == AtomicItemType.DOUBLE) {
                return DoubleValue.of(iv.asDouble());
            }
            if (itemType == AtomicItemType.FLOAT) {
                return FloatValue.of((float) iv.asDouble());
            }
            if (itemType == AtomicItemType.DECIMAL) {
                return DecimalValue.of(iv.asBigDecimal());
            }
            return item;
        }
        if (item instanceof DoubleValue dv) {
            if (itemType == AtomicItemType.INTEGER) {
                if (!Double.isNaN(dv.value()) && !Double.isInfinite(dv.value()) && dv.value() == (long) dv.value()) {
                    return IntegerValue.of((long) dv.value());
                }
            }
            return item;
        }
        if (item instanceof DecimalValue dv) {
            if (itemType == AtomicItemType.INTEGER) {
                try {
                    return NumericOperations.toIntegerItem(dv.asBigDecimal().toBigIntegerExact());
                } catch (ArithmeticException e) {
                    return item;
                }
            }
            if (itemType == AtomicItemType.DOUBLE) {
                return DoubleValue.of(dv.asDouble());
            }
            if (itemType == AtomicItemType.FLOAT) {
                return FloatValue.of((float) dv.asDouble());
            }
            return item;
        }
        if (item instanceof FloatValue fv) {
            if (itemType == AtomicItemType.DOUBLE) {
                return DoubleValue.of(fv.asDouble());
            }
            return item;
        }
        if (item instanceof AnyUriValue au) {
            if (itemType == AtomicItemType.STRING) {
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

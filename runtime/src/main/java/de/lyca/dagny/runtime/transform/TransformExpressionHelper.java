// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Canonical runtime execution helper for compiled and interpreted XPath arithmetic,
 * comparisons, and simple path steps.
 */
public final class TransformExpressionHelper {

    private static final FunctionRegistry STANDARD_FUNCTIONS = FunctionRegistry.standardShared();
    private TransformExpressionHelper() {}

    // --- Context Resolution & Path Navigation ---

    private static NodeStore resolveStore(Controller controller, NodeStore store, int contextNode) {
        if (TransientNodeRegistry.isSyntheticId(contextNode) && controller != null) {
            Item synth = controller.getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) return ni.nodeStore();
        }
        if (contextNode < 0 && controller != null) {
            if (controller.currentIterationItem() instanceof NodeItem ni) {
                return ni.nodeStore();
            }
        }
        return store;
    }

    private static int resolveNodeId(Controller controller, NodeStore store, int contextNode) {
        if (TransientNodeRegistry.isSyntheticId(contextNode) && controller != null) {
            Item synth = controller.getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) return ni.nodeId();
            if (synth != null) {
                throw new TypeError("XPTY0020", "Context item is not a node for axis step: " + synth);
            }
        }
        if (contextNode < 0 && controller != null) {
            Item it = controller.currentIterationItem();
            if (it instanceof NodeItem ni) {
                return ni.nodeId();
            }
            if (it != null) {
                throw new TypeError("XPTY0020", "Context item is not a node for axis step: " + it);
            }
        }
        if (store == null || contextNode < 0) {
            throw new DynamicError("XPDY0002", "Context item is absent for axis navigation");
        }
        return contextNode;
    }

    private static Sequence selectStreamedChildElements(StreamedNodeItem sni, String localName, String uri) {
        if (sni.nodeKind() == NodeKind.ELEMENT && sni.streamContext() != null && sni.streamContext().cursor() != null) {
            try {
                StreamContext sCtx = sni.streamContext();
                int parentDepth = sni.depth();
                List<Item> children = new ArrayList<>();
                while (sCtx.nextChildElement(parentDepth)) {
                    StreamedNodeItem childItem = sCtx.currentNode();
                    int chDepth = sCtx.depth();
                    boolean match = localName == null ||
                            (localName.equals(childItem.localName()) &&
                             (uri == null || uri.isEmpty()
                                     ? (childItem.uri() == null || childItem.uri().isEmpty())
                                     : uri.equals(childItem.uri())));
                    if (match) {
                        NodeItem materialized = sCtx.cursor().materializeSnapshotSubtree();
                        children.add(materialized);
                    }
                    if (childItem.nodeKind() == NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
                if (children.isEmpty()) return Sequence.empty();
                if (children.size() == 1) return children.get(0);
                return Sequence.of(children.toArray(Item[]::new));
            } catch (Exception e) {
                throw new RuntimeException("Failed to stream child elements", e);
            }
        }
        if (sni.nodeKind() == NodeKind.DOCUMENT && sni.streamContext() != null) {
            NodeItem doc = sni.streamContext().getOrMaterializeDocument();
            if (doc != null) {
                NodeStore s = doc.nodeStore();
                int id = doc.nodeId();
                if (localName == null) {
                    return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elements());
                }
                int fp = s.getNamePool().findFingerprint(uri != null ? uri : "", localName);
                if (fp < 0) {
                    return Sequence.empty();
                }
                return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elementByFingerprint(fp));
            }
        }
        return Sequence.empty();
    }

    private static StreamedNodeItem resolveStreamedContext(Controller controller, NodeStore store, int contextNode) {
        if (controller == null) {
            return null;
        }
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = controller.getSyntheticItem(contextNode);
            return synth instanceof StreamedNodeItem sni ? sni : null;
        }
        if (store == null || contextNode < 0) {
            Item iterItem = controller.currentIterationItem();
            if (iterItem instanceof StreamedNodeItem sni) {
                return sni;
            }
            if (iterItem == null && controller.hasStreamContext()) {
                return controller.currentStreamedNode();
            }
        }
        return null;
    }

    public static Sequence selectChildElements(Controller controller, NodeStore store, int contextNode) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            return selectStreamedChildElements(sni, null, null);
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elements());
    }

    public static Sequence selectChildByName(Controller controller, NodeStore store, int contextNode, String localName) {
        return selectChildByName(controller, store, contextNode, localName, -1);
    }

    public static Sequence selectChildByName(Controller controller, NodeStore store, int contextNode, String localName, int preResolvedFp) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            return selectStreamedChildElements(sni, localName, null);
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = resolveRuntimeFingerprint(controller, s, "", localName, preResolvedFp);
        if (fp < 0) {
            return Sequence.empty();
        }
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elementByFingerprint(fp));
    }

    public static Sequence selectChildByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) {
        return selectChildByUriAndLocalName(controller, store, contextNode, uri, localName, -1);
    }

    public static Sequence selectChildByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName, int preResolvedFp) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            return selectStreamedChildElements(sni, localName, uri);
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = resolveRuntimeFingerprint(controller, s, uri != null ? uri : "", localName, preResolvedFp);
        if (fp < 0) {
            return Sequence.empty();
        }
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elementByFingerprint(fp));
    }

    public static Sequence selectAttribute(Controller controller, NodeStore store, int contextNode, String localName) {
        return selectAttribute(controller, store, contextNode, localName, -1);
    }

    public static Sequence selectAttribute(Controller controller, NodeStore store, int contextNode, String localName, int preResolvedFp) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            for (StreamedNodeItem attr : sni.attributes()) {
                if (localName.equals(attr.localName()) && (attr.uri() == null || attr.uri().isEmpty())) {
                    return attr;
                }
            }
            return Sequence.empty();
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = resolveRuntimeFingerprint(controller, s, "", localName, preResolvedFp);
        if (fp < 0) {
            return Sequence.empty();
        }
        int attr = s.getFirstAttribute(id);
        while (attr != -1) {
            if (s.getFingerprint(attr) == fp) {
                return NodeItem.of(s, attr);
            }
            attr = s.getNextAttribute(attr);
        }
        return Sequence.empty();
    }

    public static Sequence selectAttributeByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) {
        return selectAttributeByUriAndLocalName(controller, store, contextNode, uri, localName, -1);
    }

    public static Sequence selectAttributeByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName, int preResolvedFp) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            for (StreamedNodeItem attr : sni.attributes()) {
                if (localName.equals(attr.localName()) && Objects.equals(uri, attr.uri())) {
                    return attr;
                }
            }
            return Sequence.empty();
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = resolveRuntimeFingerprint(controller, s, uri != null ? uri : "", localName, preResolvedFp);
        if (fp < 0) {
            return Sequence.empty();
        }
        int attr = s.getFirstAttribute(id);
        while (attr != -1) {
            if (s.getFingerprint(attr) == fp) {
                return NodeItem.of(s, attr);
            }
            attr = s.getNextAttribute(attr);
        }
        return Sequence.empty();
    }

    private static int resolveRuntimeFingerprint(Controller controller, NodeStore store, String uri, String localName, int preResolvedFp) {
        NamePool storePool = store.getNamePool();
        if (preResolvedFp >= 0 && controller != null) {
            NamePool basePool = controller.baseNamePool();
            if (basePool != null && (storePool == basePool || storePool.getParent() == basePool || storePool.isDescendantOf(basePool))) {
                return preResolvedFp;
            }
        }
        return storePool.findFingerprint(uri, localName);
    }

    public static Sequence selectAllAttributes(Controller controller, NodeStore store, int contextNode) {
        StreamedNodeItem sni = resolveStreamedContext(controller, store, contextNode);
        if (sni != null) {
            List<StreamedNodeItem> attrs = sni.attributes();
            if (attrs.isEmpty()) return Sequence.empty();
            return Sequence.of(attrs.toArray(Item[]::new));
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        return AxisNavigator.select(AxisKind.ATTRIBUTE, s, id, NodeFilters.attributes());
    }

    // --- Arithmetic (+, -, *, div, idiv, mod) ---

    public enum ArithmeticOp { PLUS, MINUS, MULTIPLY, DIV, IDIV, MOD }

    private static boolean isBackwardsCompatible(Controller ctrl) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        return effective != null && effective.isBackwardsCompatible();
    }

    public static Sequence add(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri && !isBackwardsCompatible(ctrl)) {
            try {
                return IntegerValue.of(Math.addExact(li.value(), ri.value()));
            } catch (ArithmeticException e) {
                return NumericOperations.add(li, ri, false);
            }
        }
        return arithmetic(ctrl, left, right, ArithmeticOp.PLUS);
    }

    public static Sequence subtract(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri && !isBackwardsCompatible(ctrl)) {
            try {
                return IntegerValue.of(Math.subtractExact(li.value(), ri.value()));
            } catch (ArithmeticException e) {
                return NumericOperations.subtract(li, ri, false);
            }
        }
        return arithmetic(ctrl, left, right, ArithmeticOp.MINUS);
    }

    public static Sequence multiply(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri && !isBackwardsCompatible(ctrl)) {
            try {
                return IntegerValue.of(Math.multiplyExact(li.value(), ri.value()));
            } catch (ArithmeticException e) {
                return NumericOperations.multiply(li, ri, false);
            }
        }
        return arithmetic(ctrl, left, right, ArithmeticOp.MULTIPLY);
    }

    public static Sequence divide(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.DIV);
    }

    public static Sequence integerDivide(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri && !isBackwardsCompatible(ctrl)) {
            long lv = li.value();
            long rv = ri.value();
            if (rv != 0L && !(lv == Long.MIN_VALUE && rv == -1L)) {
                return IntegerValue.of(lv / rv);
            }
            return NumericOperations.integerDivide(li, ri);
        }
        return arithmetic(ctrl, left, right, ArithmeticOp.IDIV);
    }

    public static Sequence mod(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri && !isBackwardsCompatible(ctrl)) {
            long rv = ri.value();
            if (rv != 0L) {
                return IntegerValue.of(li.value() % rv);
            }
            return NumericOperations.mod(li, ri, false);
        }
        return arithmetic(ctrl, left, right, ArithmeticOp.MOD);
    }

    public static Sequence unaryPlus(Controller ctrl, Sequence seq) {
        return unary(ctrl, seq, true);
    }

    public static Sequence negateSequence(Controller ctrl, Sequence seq) {
        return unary(ctrl, seq, false);
    }

    public static Sequence negateSequence(Sequence seq) {
        return unary(null, seq, false);
    }

    public static Sequence unary(Controller ctrl, Sequence opSeq, boolean isPlus) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = effective != null && effective.isBackwardsCompatible();
        return unary(opSeq, isPlus, bc);
    }

    public static Sequence unary(Sequence opSeq, boolean isPlus, boolean bc) {
        if (opSeq == null || opSeq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(opSeq);
        if (atom.isEmpty()) return Sequence.empty();
        if (!bc && atom.size() > 1) {
            throw new TypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item head = atom.head();
        if (isPlus) {
            if (head instanceof NumericItem) {
                return bc ? DoubleValue.of(NumericOperations.toPrecisionDouble((AtomicItem) head, true)) : head;
            }
            if (head instanceof UntypedAtomic ua) {
                try {
                    return XdmCoercion.castAs(ua, AtomicType.DOUBLE);
                } catch (Exception e) {
                    if (bc) {
                        return DoubleValue.NaN;
                    }
                    throw new DynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
                }
            }
            if (bc && head instanceof AtomicItem ai) {
                return DoubleValue.of(NumericOperations.toPrecisionDouble(ai, true));
            }
            throw new TypeError("XPTY0004", "Unary plus operand is not numeric: " + head);
        }
        if (head instanceof AtomicItem ai) {
            try {
                return NumericOperations.negate(ai, bc);
            } catch (TypeError | DynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new TypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
            }
        }
        throw new TypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
    }

    public static Sequence arithmetic(Controller ctrl, Sequence left, Sequence right, ArithmeticOp op) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = effective != null && effective.isBackwardsCompatible();
        return arithmetic(left, right, op, bc);
    }

    public static Sequence arithmetic(Sequence left, Sequence right, ArithmeticOp op, boolean bc) {
        if (!bc && left instanceof IntegerValue li && right instanceof IntegerValue ri) {
            long lv = li.value();
            long rv = ri.value();
            switch (op) {
                case PLUS -> {
                    try {
                        return IntegerValue.of(Math.addExact(lv, rv));
                    } catch (ArithmeticException e) {
                        return NumericOperations.add(li, ri, false);
                    }
                }
                case MINUS -> {
                    try {
                        return IntegerValue.of(Math.subtractExact(lv, rv));
                    } catch (ArithmeticException e) {
                        return NumericOperations.subtract(li, ri, false);
                    }
                }
                case MULTIPLY -> {
                    try {
                        return IntegerValue.of(Math.multiplyExact(lv, rv));
                    } catch (ArithmeticException e) {
                        return NumericOperations.multiply(li, ri, false);
                    }
                }
                case IDIV -> {
                    if (rv != 0L && !(lv == Long.MIN_VALUE && rv == -1L)) {
                        return IntegerValue.of(lv / rv);
                    }
                    return NumericOperations.integerDivide(li, ri);
                }
                case MOD -> {
                    if (rv != 0L) {
                        return IntegerValue.of(lv % rv);
                    }
                    return NumericOperations.mod(li, ri, false);
                }
                case DIV -> {
                    return NumericOperations.divide(li, ri, false);
                }
            }
        }
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();

        if (!bc && (left.isEmpty() || right.isEmpty())) {
            return Sequence.empty();
        }
        Sequence atomLeft = left.isEmpty() && bc ? DoubleValue.NaN : XdmCoercion.atomize(left);
        Sequence atomRight = right.isEmpty() && bc ? DoubleValue.NaN : XdmCoercion.atomize(right);
        if (bc) {
            if (atomLeft.isEmpty()) atomLeft = DoubleValue.NaN;
            if (atomRight.isEmpty()) atomRight = DoubleValue.NaN;
        } else {
            if (atomLeft.isEmpty() || atomRight.isEmpty()) return Sequence.empty();
        }
        if (!bc && (atomLeft.size() > 1 || atomRight.size() > 1)) {
            throw new TypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item l = atomLeft.head();
        Item r = atomRight.head();

        // Duration / Date / Time arithmetic
        if (l instanceof DurationValue dv && (op == ArithmeticOp.MULTIPLY || op == ArithmeticOp.DIV)
                && (r instanceof NumericItem || r instanceof UntypedAtomic)) {
            if (dv.durationType() != AtomicType.YEAR_MONTH_DURATION && dv.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("XPTY0004", "Cannot multiply/divide xs:duration: " + dv);
            }
            double factor = toDurationFactor(r);
            return op == ArithmeticOp.MULTIPLY ? dv.multiply(factor) : dv.divide(factor);
        }
        if (r instanceof DurationValue dv && op == ArithmeticOp.MULTIPLY
                && (l instanceof NumericItem || l instanceof UntypedAtomic)) {
            if (dv.durationType() != AtomicType.YEAR_MONTH_DURATION && dv.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("XPTY0004", "Cannot multiply xs:duration: " + dv);
            }
            double factor = toDurationFactor(l);
            return dv.multiply(factor);
        }
        if (l instanceof DurationValue dv1 && r instanceof DurationValue dv2) {
            if (op == ArithmeticOp.MINUS || op == ArithmeticOp.PLUS) {
                if (dv1.durationType() != dv2.durationType()
                        || (dv1.durationType() != AtomicType.YEAR_MONTH_DURATION && dv1.durationType() != AtomicType.DAY_TIME_DURATION)) {
                    throw new TypeError("XPTY0004", "Cannot add/subtract durations of incompatible types: " + dv1.durationType() + " and " + dv2.durationType());
                }
                return op == ArithmeticOp.MINUS ? dv1.subtract(dv2) : dv1.add(dv2);
            }
            if (op == ArithmeticOp.DIV) {
                if (dv1.durationType() == AtomicType.YEAR_MONTH_DURATION && dv2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                    long m2 = dv2.totalMonthsLong();
                    if (m2 == 0) throw new DynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalMonthsLong()).divide(BigDecimal.valueOf(m2), MathContext.DECIMAL128).stripTrailingZeros());
                }
                if (dv1.durationType() == AtomicType.DAY_TIME_DURATION && dv2.durationType() == AtomicType.DAY_TIME_DURATION) {
                    BigDecimal s2 = dv2.totalSecondsBigDecimal();
                    if (s2.signum() == 0) throw new DynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(dv1.totalSecondsBigDecimal().divide(s2, MathContext.DECIMAL128).stripTrailingZeros());
                }
                throw new TypeError("XPTY0004", "Cannot divide durations of different types: " + dv1 + " div " + dv2);
            }
        }
        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2 && op == ArithmeticOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = dt1.offset() != null ? dt1.offset() : (dt2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = dt2.offset() != null ? dt2.offset() : (dt1.offset() != null ? defaultTz : null);
            long sec1, sec2;
            int nano1, nano2;
            if (off1 != null && off2 != null) {
                sec1 = dt1.asLocalDateTime().atOffset(off1).toInstant().getEpochSecond();
                nano1 = dt1.asLocalDateTime().getNano();
                sec2 = dt2.asLocalDateTime().atOffset(off2).toInstant().getEpochSecond();
                nano2 = dt2.asLocalDateTime().getNano();
            } else {
                sec1 = dt1.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                nano1 = dt1.asLocalDateTime().getNano();
                sec2 = dt2.asLocalDateTime().toEpochSecond(ZoneOffset.UTC);
                nano2 = dt2.asLocalDateTime().getNano();
            }
            double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
            return DurationValue.ofSeconds(diffSecs);
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2 && op == ArithmeticOp.MINUS) {
            if (d1.offset() != null || d2.offset() != null) {
                ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
                ZoneOffset off1 = d1.offset() != null ? d1.offset() : defaultTz;
                ZoneOffset off2 = d2.offset() != null ? d2.offset() : defaultTz;
                long sec1 = d1.asLocalDate().atStartOfDay().atOffset(off1).toInstant().getEpochSecond();
                long sec2 = d2.asLocalDate().atStartOfDay().atOffset(off2).toInstant().getEpochSecond();
                return DurationValue.ofSeconds((double) (sec1 - sec2));
            } else {
                long days = java.time.temporal.ChronoUnit.DAYS.between(d2.asLocalDate(), d1.asLocalDate());
                return DurationValue.ofSeconds(days * 86400.0);
            }
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2 && op == ArithmeticOp.MINUS) {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset off1 = t1.offset() != null ? t1.offset() : (t2.offset() != null ? defaultTz : null);
            ZoneOffset off2 = t2.offset() != null ? t2.offset() : (t1.offset() != null ? defaultTz : null);
            long sec1, sec2;
            int nano1, nano2;
            if (off1 != null && off2 != null) {
                sec1 = LocalDate.of(1972, 1, 1).atTime(t1.asLocalTime()).atOffset(off1).toInstant().getEpochSecond();
                nano1 = t1.asLocalTime().getNano();
                sec2 = LocalDate.of(1972, 1, 1).atTime(t2.asLocalTime()).atOffset(off2).toInstant().getEpochSecond();
                nano2 = t2.asLocalTime().getNano();
            } else {
                sec1 = t1.asLocalTime().toSecondOfDay();
                nano1 = t1.asLocalTime().getNano();
                sec2 = t2.asLocalTime().toSecondOfDay();
                nano2 = t2.asLocalTime().getNano();
            }
            double diffSecs = (sec1 - sec2) + (nano1 - nano2) / 1_000_000_000.0;
            return DurationValue.ofSeconds(diffSecs);
        }
        if (l instanceof DateValue dateVal && r instanceof DurationValue durVal && (op == ArithmeticOp.PLUS || op == ArithmeticOp.MINUS)) {
            requireDateOrDateTimeDuration(durVal, "xs:date");
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.negate() : durVal;
            return DateValue.of(eff.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateValue dateVal && op == ArithmeticOp.PLUS) {
            requireDateOrDateTimeDuration(durVal, "xs:date");
            return DateValue.of(durVal.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof TimeValue timeVal && r instanceof DurationValue durVal && (op == ArithmeticOp.PLUS || op == ArithmeticOp.MINUS)) {
            if (durVal.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("XPTY0004", "Cannot add/subtract " + durVal.durationType() + " to/from xs:time");
            }
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.negate() : durVal;
            return TimeValue.of(eff.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof TimeValue timeVal && op == ArithmeticOp.PLUS) {
            if (durVal.durationType() != AtomicType.DAY_TIME_DURATION) {
                throw new TypeError("XPTY0004", "Cannot add " + durVal.durationType() + " to xs:time");
            }
            return TimeValue.of(durVal.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DateTimeValue dtVal && r instanceof DurationValue durVal && (op == ArithmeticOp.PLUS || op == ArithmeticOp.MINUS)) {
            requireDateOrDateTimeDuration(durVal, "xs:dateTime");
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.negate() : durVal;
            return DateTimeValue.of(eff.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateTimeValue dtVal && op == ArithmeticOp.PLUS) {
            requireDateOrDateTimeDuration(durVal, "xs:dateTime");
            return DateTimeValue.of(durVal.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }

        if (bc) {
            if (l instanceof StringValue sv) {
                try {
                    l = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
            if (r instanceof StringValue sv) {
                try {
                    r = DoubleValue.of(Double.parseDouble(sv.stringValue().trim()));
                } catch (Exception ignored) {}
            }
        }

        if (l instanceof AtomicItem al && r instanceof AtomicItem ar) {
            return switch (op) {
                case PLUS -> NumericOperations.add(al, ar, bc);
                case MINUS -> NumericOperations.subtract(al, ar, bc);
                case MULTIPLY -> NumericOperations.multiply(al, ar, bc);
                case DIV -> NumericOperations.divide(al, ar, bc);
                case IDIV -> NumericOperations.integerDivide(al, ar);
                case MOD -> NumericOperations.mod(al, ar, bc);
            };
        }
        throw new TypeError("XPTY0004", "Unsupported operands for arithmetic: " + l + ", " + r);
    }

    private static double toDurationFactor(Item item) {
        if (item instanceof NumericItem ni) {
            return ni.asDouble();
        }
        if (item instanceof UntypedAtomic ua) {
            return XdmCoercion.castAs(ua, AtomicType.DOUBLE).asDouble();
        }
        throw new TypeError("XPTY0004", "Duration multiplier/divisor must be numeric, got " + item);
    }

    private static void requireDateOrDateTimeDuration(DurationValue durVal, String targetType) {
        if (durVal.durationType() != AtomicType.YEAR_MONTH_DURATION && durVal.durationType() != AtomicType.DAY_TIME_DURATION) {
            throw new TypeError("XPTY0004", "Cannot add/subtract xs:duration to/from " + targetType);
        }
    }

    // --- Comparisons (=, !=, <, <=, >, >=, eq, ne, lt, le, gt, ge) ---

    public enum CompareOp { EQ, NE, LT, LE, GT, GE }

    public static Sequence generalEqual(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.EQ, false); }
    public static Sequence generalNotEqual(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.NE, false); }
    public static Sequence valueEqual(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() == ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.EQ, true);
    }
    public static Sequence valueNotEqual(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() != ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.NE, true);
    }
    public static Sequence generalLessThan(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.LT, false); }
    public static Sequence generalLessOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.LE, false); }
    public static Sequence generalGreaterThan(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.GT, false); }
    public static Sequence generalGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.GE, false); }
    public static Sequence valueLessThan(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() < ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.LT, true);
    }
    public static Sequence valueLessOrEqual(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() <= ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.LE, true);
    }
    public static Sequence valueGreaterThan(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() > ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.GT, true);
    }
    public static Sequence valueGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) {
        if (left instanceof IntegerValue li && right instanceof IntegerValue ri) return BooleanValue.of(li.value() >= ri.value());
        return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.GE, true);
    }
    public static Sequence compare(Controller ctrl, Sequence left, Sequence right, CompareOp op, boolean isValueComp) { return TransformComparisonHelper.compare(ctrl, left, right, op, isValueComp); }
    public static Sequence compare(Controller ctrl, Sequence left, Sequence right, CompareOp op, boolean isValueComp, Map<String, String> inScopeNamespaces) { return TransformComparisonHelper.compare(ctrl, left, right, op, isValueComp, inScopeNamespaces); }
    public static Sequence compare(Sequence left, Sequence right, CompareOp op, boolean isValueComp, boolean bc, String defaultCollation) { return TransformComparisonHelper.compare(left, right, op, isValueComp, bc, defaultCollation); }
    public static Sequence compare(Sequence left, Sequence right, CompareOp op, boolean isValueComp, boolean bc, String defaultCollation, Map<String, String> inScopeNamespaces) { return TransformComparisonHelper.compare(left, right, op, isValueComp, bc, defaultCollation, inScopeNamespaces); }
    public static Sequence generalCompareWithNamespaces(Controller ctrl, Sequence left, Sequence right, String opName, Map<String, String> inScopeNamespaces) { return TransformComparisonHelper.compare(ctrl, left, right, CompareOp.valueOf(opName), false, inScopeNamespaces); }

    // --- Concat (||), Range (to), Set (|, intersect, except) & Node Comparisons (is, <<, >>) ---

    public static Sequence concatOperator(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.concatOperator(ctrl, left, right); }
    public static Sequence range(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.range(ctrl, left, right); }
    public static Sequence range(Sequence left, Sequence right, boolean backwardsCompatible) { return TransformNodeSetAndTypeHelper.range(left, right, backwardsCompatible); }
    public static Sequence union(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.union(ctrl, left, right); }
    public static Sequence intersect(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.intersect(ctrl, left, right); }
    public static Sequence except(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.except(ctrl, left, right); }
    public static Sequence nodeIs(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.nodeIs(ctrl, left, right); }
    public static Sequence nodeBefore(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.nodeBefore(ctrl, left, right); }
    public static Sequence nodeAfter(Controller ctrl, Sequence left, Sequence right) { return TransformNodeSetAndTypeHelper.nodeAfter(ctrl, left, right); }
    public static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) { return TransformNodeSetAndTypeHelper.sortAndDeduplicateNodeItems(nodes); }
    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) { return TransformNodeSetAndTypeHelper.toDocumentOrderedNodeSequence(nodes); }
    public static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) { return TransformNodeSetAndTypeHelper.toDocumentOrderedSequence(nodes); }

    public static boolean isStreamingFocusActive(Controller ctrl, NodeStore store, int contextNode) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        return effective != null && (store == null || contextNode < 0)
                && effective.hasStreamContext() && effective.currentIterationItem() == null;
    }

    // --- Compiled Built-in Function Helpers ---

    private static Item resolveContextItemForBuiltIn(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = eff != null ? eff.getSyntheticItem(contextNode) : null;
            if (synth != null) {
                return synth;
            }
        }
        if (contextNode < 0) {
            if (eff != null && eff.currentIterationItem() != null) {
                return eff.currentIterationItem();
            }
            if (eff != null && eff.hasStreamContext()) {
                StreamedNodeItem sni = eff.currentStreamedNode();
                if (sni != null) {
                    return sni;
                }
            }
            throw new DynamicError("XPDY0002", "Context item is absent");
        }
        if (store == null) {
            throw new DynamicError("XPDY0002", "Context item is absent");
        }
        return NodeItem.of(store, contextNode);
    }

    public static Sequence fnPosition(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        int curPos = eff != null ? eff.currentPosition() : 0;
        if (curPos > 0) {
            return IntegerValue.of(curPos);
        }
        if (contextNode < 0 && (eff == null || (eff.currentIterationItem() == null && !eff.hasStreamContext()))) {
            throw new DynamicError("XPDY0002", "Context item is absent for fn:position()");
        }
        return IntegerValue.of(1);
    }

    public static Sequence fnLast(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        int curSize = eff != null ? eff.currentSize() : 0;
        if (curSize > 0) {
            return IntegerValue.of(curSize);
        }
        if (contextNode < 0 && (eff == null || (eff.currentIterationItem() == null && !eff.hasStreamContext()))) {
            throw new DynamicError("XPDY0002", "Context item is absent for fn:last()");
        }
        return IntegerValue.of(1);
    }

    public static Sequence fnString(Controller ctrl, NodeStore store, int contextNode) {
        Item item = resolveContextItemForBuiltIn(ctrl, store, contextNode);
        return StringValue.of(item.stringValue());
    }

    public static Sequence fnNumber(Controller ctrl, NodeStore store, int contextNode) {
        Item item = resolveContextItemForBuiltIn(ctrl, store, contextNode);
        return BuiltInFunctions.number(item);
    }

    public static Sequence fnStringLength(Controller ctrl, NodeStore store, int contextNode) {
        Item item = resolveContextItemForBuiltIn(ctrl, store, contextNode);
        String s = item.stringValue();
        return IntegerValue.of(s.codePointCount(0, s.length()));
    }

    public static Sequence fnNormalizeSpace(Controller ctrl, NodeStore store, int contextNode) {
        Item item = resolveContextItemForBuiltIn(ctrl, store, contextNode);
        return BuiltInFunctions.normalizeSpace(StringValue.of(item.stringValue()));
    }

    public static Sequence fnData(Controller ctrl, NodeStore store, int contextNode) {
        Item item = resolveContextItemForBuiltIn(ctrl, store, contextNode);
        return XdmCoercion.atomize(item);
    }

    public static Sequence callBuiltInFunction(Controller ctrl, String uri, String localName, Sequence[] args) {
        XPathFunction fn = STANDARD_FUNCTIONS.lookup(uri, localName, args.length);
        if (fn == null) {
            throw new StaticError("XPST0017", "Unknown function: " + localName + "#" + args.length);
        }
        if (!Controller.CURRENT.isBound() && ctrl != null) {
            try {
                return ScopedValue.where(Controller.CURRENT, ctrl).call(() -> fn.call(args));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new DynamicError("FOER0000", e.getMessage(), e);
            }
        }
        return fn.call(args);
    }

    // --- Attribute Value Template (AVT) Formatting Helpers ---

    public static String avtPartToString(Controller ctrl, Sequence seq) { return TransformAvtFormattingHelper.avtPartToString(ctrl, seq); }
    public static void appendAvtPart(Controller ctrl, StringBuilder sb, Sequence seq) { TransformAvtFormattingHelper.appendAvtPart(ctrl, sb, seq); }
}

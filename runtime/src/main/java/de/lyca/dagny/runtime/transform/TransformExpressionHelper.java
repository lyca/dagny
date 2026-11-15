package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.fn.XPathFunction;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.CompositeSequence;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Canonical runtime execution helper for compiled and interpreted XPath arithmetic,
 * comparisons, and simple path steps.
 */
public final class TransformExpressionHelper {

    private static final FunctionRegistry STANDARD_FUNCTIONS = FunctionRegistry.standard();
    private TransformExpressionHelper() {}

    // --- Context Resolution & Path Navigation ---

    private static NodeStore resolveStore(Controller controller, NodeStore store, int contextNode) {
        if (contextNode >= 1_000_000_000 && controller != null) {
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
        if (contextNode >= 1_000_000_000 && controller != null) {
            Item synth = controller.getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) return ni.nodeId();
            if (synth != null) {
                throw new XsltDynamicError("XPTY0019", "Context item is not a node for axis step: " + synth);
            }
        }
        if (contextNode < 0 && controller != null) {
            Item it = controller.currentIterationItem();
            if (it instanceof NodeItem ni) {
                return ni.nodeId();
            }
            if (it != null) {
                throw new XsltDynamicError("XPTY0019", "Context item is not a node for axis step: " + it);
            }
        }
        if (store == null || contextNode < 0) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis navigation");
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

    public static Sequence selectChildElements(Controller controller, NodeStore store, int contextNode) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                return selectStreamedChildElements(sni, null, null);
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elements());
    }

    public static Sequence selectChildByName(Controller controller, NodeStore store, int contextNode, String localName) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                return selectStreamedChildElements(sni, localName, null);
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = s.getNamePool().findFingerprint("", localName);
        if (fp < 0) {
            return Sequence.empty();
        }
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elementByFingerprint(fp));
    }

    public static Sequence selectChildByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                return selectStreamedChildElements(sni, localName, uri);
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = s.getNamePool().findFingerprint(uri != null ? uri : "", localName);
        if (fp < 0) {
            return Sequence.empty();
        }
        return AxisNavigator.select(AxisKind.CHILD, s, id, NodeFilters.elementByFingerprint(fp));
    }

    public static Sequence selectAttribute(Controller controller, NodeStore store, int contextNode, String localName) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                for (StreamedNodeItem attr : sni.attributes()) {
                    if (localName.equals(attr.localName()) && (attr.uri() == null || attr.uri().isEmpty())) {
                        return attr;
                    }
                }
                return Sequence.empty();
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = s.getNamePool().findFingerprint("", localName);
        if (fp < 0) {
            return Sequence.empty();
        }
        int attr = s.getFirstAttribute(id);
        while (attr != -1) {
            if (s.getFingerprint(attr) == fp) {
                return NodeSequence.of(s, new int[]{attr}, 1);
            }
            attr = s.getNextAttribute(attr);
        }
        return Sequence.empty();
    }

    public static Sequence selectAttributeByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                for (StreamedNodeItem attr : sni.attributes()) {
                    if (localName.equals(attr.localName()) && Objects.equals(uri, attr.uri())) {
                        return attr;
                    }
                }
                return Sequence.empty();
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        int fp = s.getNamePool().findFingerprint(uri != null ? uri : "", localName);
        if (fp < 0) {
            return Sequence.empty();
        }
        int attr = s.getFirstAttribute(id);
        while (attr != -1) {
            if (s.getFingerprint(attr) == fp) {
                return NodeSequence.of(s, new int[]{attr}, 1);
            }
            attr = s.getNextAttribute(attr);
        }
        return Sequence.empty();
    }

    public static Sequence selectAllAttributes(Controller controller, NodeStore store, int contextNode) {
        if ((store == null || contextNode < 0) && controller != null && controller.hasStreamContext()) {
            StreamedNodeItem sni = controller.currentStreamedNode();
            if (sni != null) {
                List<StreamedNodeItem> attrs = sni.attributes();
                if (attrs.isEmpty()) return Sequence.empty();
                return Sequence.of(attrs.toArray(Item[]::new));
            }
        }
        NodeStore s = resolveStore(controller, store, contextNode);
        int id = resolveNodeId(controller, store, contextNode);
        return AxisNavigator.select(AxisKind.ATTRIBUTE, s, id, NodeFilters.attributes());
    }

    // --- Arithmetic (+, -, *, div, idiv, mod) ---

    public enum ArithmeticOp { PLUS, MINUS, MULTIPLY, DIV, IDIV, MOD }

    public static Sequence add(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.PLUS);
    }

    public static Sequence subtract(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.MINUS);
    }

    public static Sequence multiply(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.MULTIPLY);
    }

    public static Sequence divide(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.DIV);
    }

    public static Sequence integerDivide(Controller ctrl, Sequence left, Sequence right) {
        return arithmetic(ctrl, left, right, ArithmeticOp.IDIV);
    }

    public static Sequence mod(Controller ctrl, Sequence left, Sequence right) {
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
            throw new XsltTypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item head = atom.head();
        if (isPlus) {
            if (head instanceof UntypedAtomic ua) {
                try {
                    return DoubleValue.of(Double.parseDouble(ua.stringValue()));
                } catch (NumberFormatException e) {
                    if (bc) {
                        return DoubleValue.NaN;
                    }
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double: " + ua.stringValue());
                }
            }
            return atom;
        }
        if (head instanceof AtomicItem ai) {
            try {
                return NumericOperations.negate(ai, bc);
            } catch (XsltTypeError | XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltTypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
            }
        }
        throw new XsltTypeError("XPTY0004", "Unary minus operand is not numeric: " + head);
    }

    public static Sequence arithmetic(Controller ctrl, Sequence left, Sequence right, ArithmeticOp op) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = effective != null && effective.isBackwardsCompatible();
        return arithmetic(left, right, op, bc);
    }

    public static Sequence arithmetic(Sequence left, Sequence right, ArithmeticOp op, boolean bc) {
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
            throw new XsltTypeError("XPTY0004", "Arithmetic operand sequence has more than one item");
        }
        Item l = atomLeft.head();
        Item r = atomRight.head();

        // Duration / Date / Time arithmetic
        if (l instanceof DurationValue dv && NumericOperations.isNumeric(r)) {
            double factor = (r instanceof AtomicItem ai && NumericOperations.isNumeric(ai) ? ai.asDouble() : Double.parseDouble(r.stringValue()));
            if (op == ArithmeticOp.MULTIPLY) return dv.multiply(factor);
            if (op == ArithmeticOp.DIV) {
                if (factor == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                return dv.divide(factor);
            }
        }
        if (r instanceof DurationValue dv && NumericOperations.isNumeric(l) && op == ArithmeticOp.MULTIPLY) {
            double factor = (l instanceof AtomicItem ai && NumericOperations.isNumeric(ai) ? ai.asDouble() : Double.parseDouble(l.stringValue()));
            return dv.multiply(factor);
        }
        if (l instanceof DurationValue dv1 && r instanceof DurationValue dv2) {
            if (op == ArithmeticOp.MINUS) return dv1.subtract(dv2);
            if (op == ArithmeticOp.PLUS) return dv1.add(dv2);
            if (op == ArithmeticOp.DIV) {
                if (dv1.durationType() == AtomicType.YEAR_MONTH_DURATION && dv2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                    if (dv2.totalMonths() == 0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalMonths()).divide(BigDecimal.valueOf(dv2.totalMonths()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                if (dv1.durationType() == AtomicType.DAY_TIME_DURATION && dv2.durationType() == AtomicType.DAY_TIME_DURATION) {
                    if (dv2.totalSeconds() == 0.0) throw new XsltDynamicError("FOAR0001", "Division by zero");
                    return DecimalValue.of(BigDecimal.valueOf(dv1.totalSeconds()).divide(BigDecimal.valueOf(dv2.totalSeconds()), MathContext.DECIMAL128).stripTrailingZeros());
                }
                throw new XsltTypeError("XPTY0004", "Cannot divide durations of different types: " + dv1 + " div " + dv2);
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
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateValue.of(eff.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateValue dateVal && op == ArithmeticOp.PLUS) {
            return DateValue.of(durVal.addToDate(dateVal.asLocalDate()), dateVal.offset());
        }
        if (l instanceof TimeValue timeVal && r instanceof DurationValue durVal && (op == ArithmeticOp.PLUS || op == ArithmeticOp.MINUS)) {
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return TimeValue.of(eff.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof TimeValue timeVal && op == ArithmeticOp.PLUS) {
            return TimeValue.of(durVal.addToTime(timeVal.asLocalTime()), timeVal.offset());
        }
        if (l instanceof DateTimeValue dtVal && r instanceof DurationValue durVal && (op == ArithmeticOp.PLUS || op == ArithmeticOp.MINUS)) {
            DurationValue eff = (op == ArithmeticOp.MINUS) ? durVal.multiply(-1.0) : durVal;
            return DateTimeValue.of(eff.addToDateTime(dtVal.asLocalDateTime()), dtVal.offset());
        }
        if (l instanceof DurationValue durVal && r instanceof DateTimeValue dtVal && op == ArithmeticOp.PLUS) {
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
                case PLUS -> NumericOperations.add(al, ar);
                case MINUS -> NumericOperations.subtract(al, ar);
                case MULTIPLY -> NumericOperations.multiply(al, ar);
                case DIV -> NumericOperations.divide(al, ar);
                case IDIV -> NumericOperations.integerDivide(al, ar);
                case MOD -> NumericOperations.mod(al, ar);
            };
        }
        throw new XsltTypeError("XPTY0004", "Unsupported operands for arithmetic: " + l + ", " + r);
    }

    // --- Comparisons (=, !=, <, <=, >, >=, eq, ne, lt, le, gt, ge) ---

    public enum CompareOp { EQ, NE, LT, LE, GT, GE }

    public static Sequence generalEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.EQ, false);
    }

    public static Sequence generalNotEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.NE, false);
    }

    public static Sequence valueEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.EQ, true);
    }

    public static Sequence valueNotEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.NE, true);
    }

    public static Sequence generalLessThan(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.LT, false);
    }

    public static Sequence generalLessOrEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.LE, false);
    }

    public static Sequence generalGreaterThan(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.GT, false);
    }

    public static Sequence generalGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.GE, false);
    }

    public static Sequence valueLessThan(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.LT, true);
    }

    public static Sequence valueLessOrEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.LE, true);
    }

    public static Sequence valueGreaterThan(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.GT, true);
    }

    public static Sequence valueGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) {
        return compare(ctrl, left, right, CompareOp.GE, true);
    }

    // --- Concat (||), Range (to), Set (|, intersect, except) & Node Comparisons (is, <<, >>) ---

    public static Sequence concatOperator(Controller ctrl, Sequence left, Sequence right) {
        String s1 = evalConcatOperand(left != null ? left : Sequence.empty());
        String s2 = evalConcatOperand(right != null ? right : Sequence.empty());
        return StringValue.of(s1 + s2);
    }

    private static String evalConcatOperand(Sequence seq) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.size() > 1) {
            throw new XsltTypeError("XPTY0004",
                    "Operands to '||' must not contain more than one item (got " + atomized.size() + ")");
        }
        return atomized.isEmpty() ? "" : atomized.head().stringValue();
    }

    public static Sequence range(Controller ctrl, Sequence left, Sequence right) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = effective != null && effective.isBackwardsCompatible();
        return range(left, right, bc);
    }

    public static Sequence range(Sequence left, Sequence right, boolean backwardsCompatible) {
        IntegerItem startItem = toRangeOperand(left != null ? left : Sequence.empty(), backwardsCompatible);
        IntegerItem endItem = toRangeOperand(right != null ? right : Sequence.empty(), backwardsCompatible);
        if (startItem == null || endItem == null) {
            return Sequence.empty();
        }
        return switch (startItem) {
            case de.lyca.dagny.runtime.xdm.IntegerValue sv when endItem instanceof de.lyca.dagny.runtime.xdm.IntegerValue ev ->
                    RangeSequence.of(sv.asLong(), ev.asLong());
            default -> {
                BigInteger startBi = startItem.asBigInteger();
                BigInteger endBi = endItem.asBigInteger();
                int cmp = startBi.compareTo(endBi);
                if (cmp > 0) {
                    yield Sequence.empty();
                }
                if (cmp == 0) {
                    yield startItem;
                }
                try {
                    yield RangeSequence.of(startBi.longValueExact(), endBi.longValueExact());
                } catch (ArithmeticException e) {
                    throw new XsltDynamicError("FOAR0002",
                            "Range bounds overflow 64-bit integer: " + startBi + " to " + endBi, e);
                }
            }
        };
    }

    private static IntegerItem toRangeOperand(Sequence seq, boolean backwardsCompatible) {
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            return null;
        }
        if (atomized.size() > 1 && !backwardsCompatible) {
            throw new XsltTypeError("XPTY0004",
                    "Operands to 'to' must contain at most one item (got " + atomized.size() + ")");
        }
        Item item = atomized.head();
        if (item instanceof UntypedAtomic ua) {
            return (IntegerItem) NodeSequence.castStringToTargetType(ua.stringValue(), "xs:integer");
        }
        if (item instanceof IntegerItem ii) {
            return ii;
        }
        throw new XsltTypeError("XPTY0004",
                "Operands to 'to' must be xs:integer?, got: " + item.getClass().getSimpleName());
    }

    public static Sequence union(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.union(nsRight);
        }
        if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
            return nsLeft.toCanonicalNodeSequence();
        }
        if (left.isEmpty() && right instanceof NodeSequence nsRight) {
            return nsRight.toCanonicalNodeSequence();
        }
        List<XdmNode> leftNodes = toNodeList(left);
        List<XdmNode> rightNodes = toNodeList(right);
        List<XdmNode> combined = new ArrayList<>(leftNodes.size() + rightNodes.size());
        combined.addAll(leftNodes);
        combined.addAll(rightNodes);
        return toDocumentOrderedSequence(combined);
    }

    public static Sequence intersect(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.intersect(nsRight);
        }
        if ((left instanceof NodeSequence && right.isEmpty()) || (left.isEmpty() && right instanceof NodeSequence)) {
            return Sequence.empty();
        }
        List<XdmNode> leftNodes = toNodeList(left);
        List<XdmNode> rightNodes = toNodeList(right);
        List<XdmNode> common = new ArrayList<>();
        for (XdmNode li : leftNodes) {
            for (XdmNode ri : rightNodes) {
                if (areSameNode(li, ri)) {
                    common.add(li);
                    break;
                }
            }
        }
        return toDocumentOrderedSequence(common);
    }

    public static Sequence except(Controller ctrl, Sequence left, Sequence right) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();
        if (left instanceof NodeSequence nsLeft && right instanceof NodeSequence nsRight
                && nsLeft.nodeStore() == nsRight.nodeStore()) {
            return nsLeft.except(nsRight);
        }
        if (left instanceof NodeSequence nsLeft && right.isEmpty()) {
            return nsLeft.toCanonicalNodeSequence();
        }
        if (left.isEmpty() && right instanceof NodeSequence) {
            return Sequence.empty();
        }
        List<XdmNode> leftNodes = toNodeList(left);
        List<XdmNode> rightNodes = toNodeList(right);
        List<XdmNode> diff = new ArrayList<>();
        for (XdmNode li : leftNodes) {
            boolean found = false;
            for (XdmNode ri : rightNodes) {
                if (areSameNode(li, ri)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                diff.add(li);
            }
        }
        return toDocumentOrderedSequence(diff);
    }

    public static Sequence nodeIs(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
        if (left.size() != 1 || right.size() != 1) {
            throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be single nodes");
        }
        Item li = left.head();
        Item ri = right.head();
        if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
            throw new XsltDynamicError("XPTY0004", "Operands to 'is' must be nodes");
        }
        if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
            return BooleanValue.of(lni.nodeStore() == rni.nodeStore() && lni.nodeId() == rni.nodeId());
        }
        return BooleanValue.of(ln.equals(rn));
    }

    public static Sequence nodeBefore(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
        if (left.size() != 1 || right.size() != 1) {
            throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be single nodes");
        }
        Item li = left.head();
        Item ri = right.head();
        if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
            throw new XsltDynamicError("XPTY0004", "Operands to '<<' must be nodes");
        }
        if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
            if (lni.nodeStore() != rni.nodeStore()) {
                return BooleanValue.of(lni.nodeStore().documentId() < rni.nodeStore().documentId());
            }
            return BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) < 0);
        }
        if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
            return BooleanValue.of(lsn.depth() < rsn.depth());
        }
        return BooleanValue.FALSE;
    }

    public static Sequence nodeAfter(Controller ctrl, Sequence left, Sequence right) {
        if (left == null || right == null || left.isEmpty() || right.isEmpty()) return Sequence.empty();
        if (left.size() != 1 || right.size() != 1) {
            throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be single nodes");
        }
        Item li = left.head();
        Item ri = right.head();
        if (!(li instanceof XdmNode ln) || !(ri instanceof XdmNode rn)) {
            throw new XsltDynamicError("XPTY0004", "Operands to '>>' must be nodes");
        }
        if (ln instanceof NodeItem lni && rn instanceof NodeItem rni) {
            if (lni.nodeStore() != rni.nodeStore()) {
                return BooleanValue.of(lni.nodeStore().documentId() > rni.nodeStore().documentId());
            }
            return BooleanValue.of(lni.nodeStore().compareDocumentOrder(lni.nodeId(), rni.nodeId()) > 0);
        }
        if (ln instanceof StreamedNodeItem lsn && rn instanceof StreamedNodeItem rsn) {
            return BooleanValue.of(lsn.depth() > rsn.depth());
        }
        return BooleanValue.FALSE;
    }

    public static boolean isStreamingFocusActive(Controller ctrl, NodeStore store, int contextNode) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        return effective != null && (store == null || contextNode < 0)
                && effective.hasStreamContext() && effective.currentIterationItem() == null;
    }

    public static List<NodeItem> sortAndDeduplicateNodeItems(List<NodeItem> nodes) {
        if (nodes.size() <= 1) return nodes;
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int len = nodes.size();
            int[] nodeIds = new int[len];
            for (int i = 0; i < len; i++) nodeIds[i] = nodes.get(i).nodeId();
            NodeSequence seq = NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
            int sz = seq.size();
            int[] sortedIds = seq.nodeIds();
            List<NodeItem> result = new ArrayList<>(sz);
            for (int i = 0; i < sz; i++) result.add(NodeItem.of(firstStore, sortedIds[i]));
            return result;
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : nodes) {
            if (seen.add(ni)) distinct.add(ni);
        }
        distinct.sort((a, b) -> a.nodeStore() == b.nodeStore()
                ? a.nodeStore().compareDocumentOrder(a.nodeId(), b.nodeId())
                : Long.compare(a.nodeStore().documentId(), b.nodeStore().documentId()));
        return distinct;
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) return Sequence.empty();
        if (nodes.size() == 1) {
            NodeItem single = nodes.get(0);
            return NodeSequence.of(single.nodeStore(), new int[]{single.nodeId()}, 1);
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int len = nodes.size();
            int[] nodeIds = new int[len];
            for (int i = 0; i < len; i++) nodeIds[i] = nodes.get(i).nodeId();
            return NodeSequence.sortAndDeduplicate(firstStore, nodeIds, len);
        }
        List<NodeItem> sorted = sortAndDeduplicateNodeItems(nodes);
        return Sequence.of(sorted.toArray(Item[]::new));
    }

    public static Sequence toDocumentOrderedSequence(List<XdmNode> nodes) {
        if (nodes.isEmpty()) return Sequence.empty();
        boolean allNodeItems = true;
        for (XdmNode n : nodes) {
            if (!(n instanceof NodeItem)) {
                allNodeItems = false;
                break;
            }
        }
        if (allNodeItems) {
            List<NodeItem> niList = new ArrayList<>(nodes.size());
            for (XdmNode n : nodes) niList.add((NodeItem) n);
            return toDocumentOrderedNodeSequence(niList);
        }
        List<XdmNode> distinct = new ArrayList<>(nodes.size());
        for (XdmNode xn : nodes) {
            boolean found = false;
            for (XdmNode existing : distinct) {
                if (areSameNode(xn, existing)) {
                    found = true;
                    break;
                }
            }
            if (!found) distinct.add(xn);
        }
        distinct.sort(TransformExpressionHelper::compareXdmNodes);
        return Sequence.of(distinct.toArray(Item[]::new));
    }

    private static int getNodeDepth(XdmNode node) {
        if (node instanceof StreamedNodeItem sni) return sni.depth();
        if (node instanceof NodeItem ni) {
            int d = 0;
            for (int p = ni.nodeStore().getParent(ni.nodeId()); p != -1; p = ni.nodeStore().getParent(p)) d++;
            return d;
        }
        return 0;
    }

    private static boolean areSameNode(XdmNode a, XdmNode b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a instanceof NodeItem na && b instanceof NodeItem nb) {
            return na.nodeStore() == nb.nodeStore() && na.nodeId() == nb.nodeId();
        }
        if (a.nodeKind() != b.nodeKind()) return false;
        if (!Objects.equals(a.localName(), b.localName())) return false;
        if (!Objects.equals(a.uri(), b.uri())) return false;
        if (getNodeDepth(a) != getNodeDepth(b)) return false;
        return a.nodeKind() != NodeKind.ATTRIBUTE || Objects.equals(a.stringValue(), b.stringValue());
    }

    private static int compareXdmNodes(XdmNode a, XdmNode b) {
        if (a == b) return 0;
        if (a instanceof NodeItem na && b instanceof NodeItem nb) {
            if (na.nodeStore() == nb.nodeStore()) {
                return na.nodeStore().compareDocumentOrder(na.nodeId(), nb.nodeId());
            }
            return Long.compare(na.nodeStore().documentId(), nb.nodeStore().documentId());
        }
        int depthA = getNodeDepth(a);
        int depthB = getNodeDepth(b);
        if (depthA != depthB) return Integer.compare(depthA, depthB);
        if (a.nodeKind() != b.nodeKind()) {
            if (a.nodeKind() == NodeKind.ELEMENT) return -1;
            if (b.nodeKind() == NodeKind.ELEMENT) return 1;
        }
        return 0;
    }

    private static List<XdmNode> toNodeList(Sequence seq) {
        List<XdmNode> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            int sz = ns.size();
            for (int i = 0; i < sz; i++) list.add((NodeItem) ns.itemAt(i));
        } else {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof XdmNode xn) {
                    list.add(xn);
                } else {
                    throw new XsltDynamicError("XPTY0004", "Sequence operand of set operation contains non-node item: " + item);
                }
            }
        }
        return list;
    }

    public static Sequence compare(Controller ctrl, Sequence left, Sequence right, CompareOp op, boolean isValueComp) {
        Controller effective = ctrl != null ? ctrl : Controller.current();
        boolean bc = !isValueComp && (effective != null && effective.isBackwardsCompatible());
        String defColl = (effective != null && effective.defaultCollation() != null)
                ? effective.defaultCollation()
                : CollationContext.getDefaultCollation();
        return compare(left, right, op, isValueComp, bc, defColl);
    }

    public static Sequence compare(Sequence left, Sequence right, CompareOp op, boolean isValueComp, boolean bc, String defaultCollation) {
        if (left == null) left = Sequence.empty();
        if (right == null) right = Sequence.empty();

        boolean effectiveBc = !isValueComp && bc;
        if (effectiveBc) {
            boolean isEq = (op == CompareOp.EQ || op == CompareOp.NE);
            boolean leftHasBool = left.size() == 1 && left.head() instanceof BooleanValue;
            boolean rightHasBool = right.size() == 1 && right.head() instanceof BooleanValue;
            if (leftHasBool || rightHasBool) {
                boolean b1 = leftHasBool ? ((BooleanValue) left.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(left);
                boolean b2 = rightHasBool ? ((BooleanValue) right.head()).asBoolean() : XdmCoercion.effectiveBooleanValue(right);
                if (isEq) {
                    return BooleanValue.of(op == CompareOp.EQ ? b1 == b2 : b1 != b2);
                } else {
                    return BooleanValue.of(testDouble(op, b1 ? 1.0 : 0.0, b2 ? 1.0 : 0.0));
                }
            }
        }

        if (left.isEmpty() || right.isEmpty()) {
            return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        }

        Sequence atomLeft = XdmCoercion.atomize(left);
        Sequence atomRight = XdmCoercion.atomize(right);
        if (atomLeft.isEmpty() || atomRight.isEmpty()) {
            return isValueComp ? Sequence.empty() : BooleanValue.FALSE;
        }

        if (isValueComp) {
            if (atomLeft.size() > 1 || atomRight.size() > 1) {
                throw new XsltTypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
            }
            return BooleanValue.of(compareAtomicPair(atomLeft.head(), atomRight.head(), op, true, false, defaultCollation));
        }

        // Fast-path: RangeSequence and CompositeSequence comparisons
        if (atomLeft instanceof RangeSequence rL && atomRight instanceof RangeSequence rR) {
            return BooleanValue.of(compareRangesFast(rL, rR, op));
        } else if (atomRight instanceof RangeSequence rR) {
            if (atomLeft instanceof CompositeSequence compL) {
                for (Sequence subL : compL.sequences()) {
                    if (compare(subL, rR, op, false, effectiveBc, defaultCollation) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itL = atomLeft.iterate();
            while (itL.hasNext()) {
                Item l = itL.next();
                Boolean res = compareRangeFast(l, rR, true, op, effectiveBc);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itR = rR.iterate();
                    while (itR.hasNext()) {
                        if (compareAtomicPair(l, itR.next(), op, false, effectiveBc, defaultCollation)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof RangeSequence rL) {
            if (atomRight instanceof CompositeSequence compR) {
                for (Sequence subR : compR.sequences()) {
                    if (compare(rL, subR, op, false, effectiveBc, defaultCollation) == BooleanValue.TRUE) {
                        return BooleanValue.TRUE;
                    }
                }
                return BooleanValue.FALSE;
            }
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                Boolean res = compareRangeFast(r, rL, false, op, effectiveBc);
                if (res != null) {
                    if (res) return BooleanValue.TRUE;
                } else {
                    SequenceIterator itL = rL.iterate();
                    while (itL.hasNext()) {
                        if (compareAtomicPair(itL.next(), r, op, false, effectiveBc, defaultCollation)) {
                            return BooleanValue.TRUE;
                        }
                    }
                }
            }
            return BooleanValue.FALSE;
        } else if (atomLeft instanceof CompositeSequence compL) {
            for (Sequence subL : compL.sequences()) {
                if (compare(subL, atomRight, op, false, effectiveBc, defaultCollation) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        } else if (atomRight instanceof CompositeSequence compR) {
            for (Sequence subR : compR.sequences()) {
                if (compare(atomLeft, subR, op, false, effectiveBc, defaultCollation) == BooleanValue.TRUE) {
                    return BooleanValue.TRUE;
                }
            }
            return BooleanValue.FALSE;
        }

        SequenceIterator itL = atomLeft.iterate();
        while (itL.hasNext()) {
            Item l = itL.next();
            SequenceIterator itR = atomRight.iterate();
            while (itR.hasNext()) {
                Item r = itR.next();
                if (compareAtomicPair(l, r, op, false, effectiveBc, defaultCollation)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static boolean compareRangesFast(RangeSequence r1, RangeSequence r2, CompareOp op) {
        long S1 = r1.start(), E1 = r1.end();
        long S2 = r2.start(), E2 = r2.end();
        if (S1 > E1 || S2 > E2) return false;
        return switch (op) {
            case EQ -> Math.max(S1, S2) <= Math.min(E1, E2);
            case NE -> (S1 != E1) || (S2 != E2) || (S1 != S2);
            case LT -> S1 < E2;
            case LE -> S1 <= E2;
            case GT -> E1 > S2;
            case GE -> E1 >= S2;
        };
    }

    private static Boolean compareRangeFast(Item item, RangeSequence range, boolean itemOnLeft, CompareOp op, boolean bc) {
        double v;
        if (NumericOperations.isNumeric(item)) {
            v = ((AtomicItem) item).asDouble();
        } else if (!bc && item instanceof UntypedAtomic) {
            try {
                v = Double.parseDouble(item.stringValue());
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + item.stringValue(), e);
            }
        } else {
            return null;
        }

        long S = range.start();
        long E = range.end();
        if (S > E) return false;

        if (itemOnLeft) {
            return switch (op) {
                case EQ -> (v == Math.floor(v)) && (v >= S && v <= E);
                case NE -> (S < E) || (v != S);
                case LT -> v < E;
                case LE -> v <= E;
                case GT -> v > S;
                case GE -> v >= S;
            };
        } else {
            return switch (op) {
                case EQ -> (v == Math.floor(v)) && (v >= S && v <= E);
                case NE -> (S < E) || (v != S);
                case LT -> S < v;
                case LE -> S <= v;
                case GT -> E > v;
                case GE -> E >= v;
            };
        }
    }

    private static boolean compareAtomicPair(Item l, Item r, CompareOp op, boolean isValueComp, boolean bc, String defaultCollation) {
        if (isValueComp) {
            if (l instanceof UntypedAtomic ua) {
                l = StringValue.of(ua.stringValue());
            }
            if (r instanceof UntypedAtomic ua) {
                r = StringValue.of(ua.stringValue());
            }
        }

        if (l instanceof QNameValue q1 && r instanceof QNameValue q2) {
            if (op == CompareOp.EQ) {
                return q1.equals(q2);
            } else if (op == CompareOp.NE) {
                return !q1.equals(q2);
            }
            throw new XsltTypeError("XPTY0004", "xs:QName values cannot be compared using ordering operators");
        }

        boolean effectiveBc = !isValueComp && bc;
        if (effectiveBc) {
            boolean isEq = (op == CompareOp.EQ || op == CompareOp.NE);
            if (isEq && (l instanceof BooleanValue || r instanceof BooleanValue)) {
                boolean b1 = (l instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(l));
                boolean b2 = (r instanceof BooleanValue bv) ? bv.asBoolean() : XdmCoercion.effectiveBooleanValue(Sequence.of(r));
                return op == CompareOp.EQ ? b1 == b2 : b1 != b2;
            }
            if (NumericOperations.isNumeric(l) || NumericOperations.isNumeric(r) || !isEq) {
                double d1 = NumericOperations.isNumeric(l) ? ((AtomicItem) l).asDouble() : BuiltInFunctions.toDouble(Sequence.of(l));
                double d2 = NumericOperations.isNumeric(r) ? ((AtomicItem) r).asDouble() : BuiltInFunctions.toDouble(Sequence.of(r));
                return testDouble(op, d1, d2);
            }
        }

        if (l instanceof UntypedAtomic ua && r instanceof BooleanValue) {
            try {
                l = XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to xs:boolean: " + ua.stringValue(), e);
            }
        }
        if (r instanceof UntypedAtomic ua && l instanceof BooleanValue) {
            try {
                r = XdmCoercion.castAs(ua, AtomicType.BOOLEAN);
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to xs:boolean: " + ua.stringValue(), e);
            }
        }

        if (l instanceof BooleanValue b1 && r instanceof BooleanValue b2) {
            if (op == CompareOp.EQ) {
                return b1.asBoolean() == b2.asBoolean();
            } else if (op == CompareOp.NE) {
                return b1.asBoolean() != b2.asBoolean();
            }
            throw new XsltTypeError("XPTY0004", "xs:boolean values cannot be compared using ordering operators");
        }

        if (l instanceof UntypedAtomic ua && (r instanceof DateTimeValue || r instanceof DateValue || r instanceof TimeValue || r instanceof DurationValue)) {
            try {
                if (r instanceof DateTimeValue) l = DateTimeValue.of(ua.stringValue());
                else if (r instanceof DateValue) l = DateValue.of(ua.stringValue());
                else if (r instanceof TimeValue) l = TimeValue.of(ua.stringValue());
                else if (r instanceof DurationValue dv) l = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to target temporal/duration type: " + ua.stringValue(), e);
            }
        }
        if (r instanceof UntypedAtomic ua && (l instanceof DateTimeValue || l instanceof DateValue || l instanceof TimeValue || l instanceof DurationValue)) {
            try {
                if (l instanceof DateTimeValue) r = DateTimeValue.of(ua.stringValue());
                else if (l instanceof DateValue) r = DateValue.of(ua.stringValue());
                else if (l instanceof TimeValue) r = TimeValue.of(ua.stringValue());
                else if (l instanceof DurationValue dv) r = DurationValue.parse(ua.stringValue(), dv.durationType());
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to target temporal/duration type: " + ua.stringValue(), e);
            }
        }

        if (l instanceof DateTimeValue dt1 && r instanceof DateTimeValue dt2) {
            return testInt(op, compareDateTime(dt1, dt2), 0);
        }
        if (l instanceof DateValue d1 && r instanceof DateValue d2) {
            return testInt(op, compareDate(d1, d2), 0);
        }
        if (l instanceof TimeValue t1 && r instanceof TimeValue t2) {
            return testInt(op, compareTime(t1, t2), 0);
        }
        if (l instanceof DurationValue dur1 && r instanceof DurationValue dur2) {
            return testInt(op, compareDuration(dur1, dur2, op), 0);
        }

        if (l instanceof NumericItem ln && r instanceof NumericItem rn) {
            if (NumericOperations.isNaN(ln) || NumericOperations.isNaN(rn)) {
                return op == CompareOp.NE;
            }
            return testInt(op, NumericOperations.compare(ln, rn), 0);
        }
        boolean lIsNum = NumericOperations.isNumeric(l);
        boolean rIsNum = NumericOperations.isNumeric(r);
        if (lIsNum && r instanceof UntypedAtomic) {
            try {
                return testDouble(op, ((AtomicItem) l).asDouble(), Double.parseDouble(r.stringValue()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + r.stringValue(), e);
            }
        }
        if (rIsNum && l instanceof UntypedAtomic) {
            try {
                return testDouble(op, Double.parseDouble(l.stringValue()), ((AtomicItem) r).asDouble());
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot cast xs:untypedAtomic to double: " + l.stringValue(), e);
            }
        }

        if (!effectiveBc) {
            if (!isStringCompatible(l) || !isStringCompatible(r)) {
                throw new XsltTypeError("XPTY0004", "Cannot compare incompatible atomic types: "
                        + l.getClass().getSimpleName() + " and " + r.getClass().getSimpleName() + " in XPath 2.0+ mode");
            }
        }

        Collation col = CollationRegistry.getCollation(defaultCollation);
        return testInt(op, col.compare(l.stringValue(), r.stringValue()), 0);
    }

    private static boolean isStringCompatible(Item item) {
        return item instanceof StringValue || item instanceof AnyUriValue || item instanceof UntypedAtomic || item instanceof DoeStringValue;
    }

    private static boolean testDouble(CompareOp op, double a, double b) {
        return switch (op) {
            case EQ -> a == b;
            case NE -> a != b;
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
        };
    }

    private static boolean testInt(CompareOp op, int a, int b) {
        return switch (op) {
            case EQ -> a == b;
            case NE -> a != b;
            case LT -> a < b;
            case LE -> a <= b;
            case GT -> a > b;
            case GE -> a >= b;
        };
    }

    private static int compareDuration(DurationValue dur1, DurationValue dur2, CompareOp op) {
        if (dur1.durationType() == AtomicType.YEAR_MONTH_DURATION && dur2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            return Integer.compare(dur1.totalMonths(), dur2.totalMonths());
        }
        if (dur1.durationType() == AtomicType.DAY_TIME_DURATION && dur2.durationType() == AtomicType.DAY_TIME_DURATION) {
            return Double.compare(dur1.totalSeconds(), dur2.totalSeconds());
        }
        if (op == CompareOp.EQ || op == CompareOp.NE) {
            int m1 = dur1.totalMonths();
            int m2 = dur2.totalMonths();
            double s1 = dur1.totalSeconds();
            double s2 = dur2.totalSeconds();
            return (m1 == m2 && Double.compare(s1, s2) == 0) ? 0 : 1;
        }
        throw new XsltTypeError("XPTY0004", "xs:duration values can only be compared for equality, not ordering: " + dur1 + " vs " + dur2);
    }

    private static int compareDateTime(DateTimeValue dt1, DateTimeValue dt2) {
        ZoneOffset off1 = dt1.offset();
        ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    private static int compareDate(DateValue d1, DateValue d2) {
        ZoneOffset off1 = d1.offset();
        ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                    .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
        }
    }

    private static int compareTime(TimeValue t1, TimeValue t2) {
        ZoneOffset off1 = t1.offset();
        ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        } else {
            ZoneOffset defaultTz = BuiltInFunctions.currentImplicitZoneOffset();
            ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                    .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
        }
    }

    // --- Compiled Built-in Function Helpers ---

    private static Item resolveContextItemForBuiltIn(Controller ctrl, NodeStore store, int contextNode) {
        Controller eff = ctrl != null ? ctrl : Controller.current();
        if (contextNode >= 1_000_000_000) {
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
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        if (store == null) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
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
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:position()");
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
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:last()");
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
            throw new XsltStaticError("XPST0017", "Unknown function: " + localName + "#" + args.length);
        }
        if (!Controller.CURRENT.isBound() && ctrl != null) {
            try {
                return ScopedValue.where(Controller.CURRENT, ctrl).call(() -> fn.call(args));
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FOER0000", e.getMessage(), e);
            }
        }
        return fn.call(args);
    }

    // --- Attribute Value Template (AVT) Formatting Helpers ---

    public static String avtPartToString(Controller ctrl, Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return "";
        }
        if (seq instanceof AtomicItem ai) {
            String s = ai.stringValue();
            return s != null ? s : "";
        }
        if (seq instanceof XdmNode xn) {
            String s = xn.stringValue();
            return s != null ? s : "";
        }
        if (seq.size() == 1) {
            Item head = seq.head();
            if (head instanceof AtomicItem || head instanceof XdmNode) {
                String s = head.stringValue();
                return s != null ? s : "";
            }
        }
        Sequence effective = mergeAdjacentTextNodes(seq);
        if (effective.isEmpty()) {
            return "";
        }
        Sequence atomized = XdmCoercion.atomize(effective);
        if (atomized == null || atomized.isEmpty()) {
            return "";
        }
        if (atomized.size() == 1) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            return s != null ? s : "";
        }
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            return s != null ? s : "";
        }
        StringBuilder sb = new StringBuilder();
        appendAtomizedItems(sb, atomized);
        return sb.toString();
    }

    public static void appendAvtPart(Controller ctrl, StringBuilder sb, Sequence seq) {
        if (sb == null || seq == null || seq.isEmpty()) {
            return;
        }
        if (seq instanceof AtomicItem ai) {
            String s = ai.stringValue();
            if (s != null) sb.append(s);
            return;
        }
        if (seq instanceof XdmNode xn) {
            String s = xn.stringValue();
            if (s != null) sb.append(s);
            return;
        }
        if (seq.size() == 1) {
            Item head = seq.head();
            if (head instanceof AtomicItem || head instanceof XdmNode) {
                String s = head.stringValue();
                if (s != null) sb.append(s);
                return;
            }
        }
        Sequence effective = mergeAdjacentTextNodes(seq);
        if (effective.isEmpty()) {
            return;
        }
        Sequence atomized = XdmCoercion.atomize(effective);
        if (atomized == null || atomized.isEmpty()) {
            return;
        }
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            if (s != null) sb.append(s);
            return;
        }
        appendAtomizedItems(sb, atomized);
    }

    private static Sequence mergeAdjacentTextNodes(Sequence seq) {
        if (seq instanceof RangeSequence || seq instanceof ArrayItem || seq instanceof FunctionItem) {
            return seq;
        }
        boolean hasTextNode = false;
        SequenceIterator scanIt = seq.iterate();
        while (scanIt.hasNext()) {
            Item itm = scanIt.next();
            if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                hasTextNode = true;
                break;
            }
        }
        if (!hasTextNode) {
            return seq;
        }
        List<Item> merged = new ArrayList<>(seq.size());
        StringBuilder pendingText = null;
        SequenceIterator rawIt = seq.iterate();
        while (rawIt.hasNext()) {
            Item itm = rawIt.next();
            if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                String s = xn.stringValue();
                if (s != null && !s.isEmpty()) {
                    if (pendingText == null) {
                        pendingText = new StringBuilder(s);
                    } else {
                        pendingText.append(s);
                    }
                }
            } else {
                if (pendingText != null) {
                    merged.add(StringValue.of(pendingText.toString()));
                    pendingText = null;
                }
                merged.add(itm);
            }
        }
        if (pendingText != null) {
            merged.add(StringValue.of(pendingText.toString()));
        }
        return merged.isEmpty() ? Sequence.empty() : Sequence.of(merged.toArray(Item[]::new));
    }

    private static void appendAtomizedItems(StringBuilder sb, Sequence atomized) {
        SequenceIterator it = atomized.iterate();
        boolean first = true;
        while (it.hasNext()) {
            if (!first) {
                sb.append(' ');
            }
            String s = it.next().stringValue();
            if (s != null) {
                sb.append(s);
            }
            first = false;
        }
    }
}

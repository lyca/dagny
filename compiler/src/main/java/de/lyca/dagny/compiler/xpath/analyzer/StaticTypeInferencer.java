// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.ForExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.InlineFunctionExpr;
import de.lyca.dagny.compiler.xpath.ast.InstanceOfExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.ArrayTest;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.AttributeTest;
import de.lyca.dagny.runtime.type.CommentTest;
import de.lyca.dagny.runtime.type.DocumentTest;
import de.lyca.dagny.runtime.type.ElementTest;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.MapTest;
import de.lyca.dagny.runtime.type.NamespaceNodeTest;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.PiTest;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Pass 2 of the static analysis pipeline: Infers SequenceType bottom-up for all AST nodes
 * and detects early static type errors (XPTY0004, XPTY0019).
 */
public final class StaticTypeInferencer {

    private final FunctionRegistry functionRegistry;
    private final SequenceType contextItemType;
    private final boolean backwardsCompatible;

    public StaticTypeInferencer() {
        this(FunctionRegistry.standard(), SequenceType.NODE_STAR, false);
    }

    public StaticTypeInferencer(FunctionRegistry functionRegistry) {
        this(functionRegistry, SequenceType.NODE_STAR, false);
    }

    public StaticTypeInferencer(FunctionRegistry functionRegistry, SequenceType contextItemType) {
        this(functionRegistry, contextItemType, false);
    }

    public StaticTypeInferencer(FunctionRegistry functionRegistry, SequenceType contextItemType, boolean backwardsCompatible) {
        this.functionRegistry = functionRegistry != null ? functionRegistry : FunctionRegistry.standard();
        this.contextItemType = contextItemType != null ? contextItemType : SequenceType.NODE_STAR;
        this.backwardsCompatible = backwardsCompatible;
    }

    public static XPathNode inferTypes(XPathNode node) {
        return new StaticTypeInferencer().infer(node, new StaticTypeScope());
    }

    public static XPathNode inferTypes(XPathNode node, StaticTypeScope scope) {
        return new StaticTypeInferencer().infer(node, scope);
    }

    public static XPathNode inferTypes(XPathNode node, FunctionRegistry registry, StaticTypeScope scope) {
        return new StaticTypeInferencer(registry).infer(node, scope);
    }

    public XPathNode infer(XPathNode node) {
        return infer(node, new StaticTypeScope());
    }

    public XPathNode infer(XPathNode node, StaticTypeScope scope) {
        if (node == null) return null;
        return switch (node) {
            case ArgumentPlaceholder aph -> new ArgumentPlaceholder(aph.location(), SequenceType.ANY);
            case EmptySequenceExpr es -> new EmptySequenceExpr(es.location(), SequenceType.EMPTY);
            case ContextItemExpr ci -> new ContextItemExpr(ci.location(), contextItemType);
            case WildcardExpr wc -> new WildcardExpr(wc.location(), SequenceType.NODE_STAR);
            case LiteralExpr lit -> inferLiteral(lit);
            case VariableRefExpr vr -> inferVariableRef(vr, scope);
            case UnaryExpr un -> inferUnary(un, scope);
            case BinaryExpr bin -> inferBinary(bin, scope);
            case PathExpr pe -> inferPath(pe, scope);
            case SimpleMapExpr sme -> inferSimpleMap(sme, scope);
            case StepExpr se -> inferStep(se, scope);
            case FilterExpr fe -> inferFilter(fe, scope);
            case FunctionCallExpr fn -> inferFunctionCall(fn, scope);
            case NamedFunctionRefExpr nfr -> new NamedFunctionRefExpr(nfr.functionName(), nfr.arity(), nfr.location(), SequenceType.FUNCTION, nfr.inScopeNamespaces());
            case InlineFunctionExpr ife -> inferInlineFunction(ife, scope);
            case DynamicFunctionCallExpr dfc -> inferDynamicFunctionCall(dfc, scope);
            case ForExpr fe -> inferFor(fe, scope);
            case LetExpr le -> inferLet(le, scope);
            case QuantifiedExpr qe -> inferQuantified(qe, scope);
            case IfExpr ife -> inferIf(ife, scope);
            case MapConstructorExpr mce -> inferMapConstructor(mce, scope);
            case ArrayConstructorExpr ace -> inferArrayConstructor(ace, scope);
            case SequenceConstructorExpr sce -> inferSequenceConstructor(sce, scope);
            case CastExpr ce -> inferCast(ce, scope);
            case CastableExpr ce -> inferCastable(ce, scope);
            case TreatExpr te -> inferTreat(te, scope);
            case InstanceOfExpr ioe -> inferInstanceOf(ioe, scope);
            case LookupExpr lke -> inferLookup(lke, scope);
            case ArrowExpr ae -> inferArrow(ae, scope);
        };
    }

    private LiteralExpr inferLiteral(LiteralExpr lit) {
        AtomicItem val = lit.value();
        SequenceType st = typeForLiteral(val);
        return new LiteralExpr(val, lit.location(), st);
    }

    private SequenceType typeForLiteral(AtomicItem val) {
        if (val == null) return SequenceType.EMPTY;
        if (val instanceof IntegerValue) return SequenceType.INTEGER;
        if (val instanceof DecimalValue) return SequenceType.DECIMAL;
        if (val instanceof DoubleValue) return SequenceType.DOUBLE;
        if (val instanceof FloatValue) return SequenceType.FLOAT;
        if (val instanceof StringValue) return SequenceType.STRING;
        if (val instanceof BooleanValue) return SequenceType.BOOLEAN;
        if (val instanceof DateValue) return SequenceType.DATE;
        if (val instanceof TimeValue) return SequenceType.TIME;
        if (val instanceof DateTimeValue) return SequenceType.DATE_TIME;
        if (val instanceof DurationValue dv) {
            if (dv.atomicType() == AtomicType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION;
            if (dv.atomicType() == AtomicType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION;
            return SequenceType.DURATION;
        }
        if (val instanceof AnyUriValue) return SequenceType.ANY_URI;
        if (val instanceof QNameValue) return SequenceType.QNAME;
        if (val instanceof UntypedAtomic) return SequenceType.UNTYPED_ATOMIC;
        return SequenceType.ANY_ATOMIC_TYPE;
    }

    private VariableRefExpr inferVariableRef(VariableRefExpr vr, StaticTypeScope scope) {
        SequenceType st = scope.lookupType(vr.slotIndex(), vr.qname());
        return new VariableRefExpr(vr.qname(), vr.slotIndex(), vr.location(), st != null ? st : SequenceType.ITEM_STAR);
    }

    private UnaryExpr inferUnary(UnaryExpr un, StaticTypeScope scope) {
        XPathNode child = infer(un.operand(), scope);
        SequenceType ct = child.staticType();

        if (!backwardsCompatible) {
            if (isKnownNonNumeric(ct)) {
                throw new TypeError(TypeError.XPTY0004, un.location(),
                        "Operand of unary " + un.op() + " cannot be " + ct);
            }
            if (ct.occurrence().min() > 1) {
                throw new TypeError(TypeError.XPTY0004, un.location(),
                        "Operand of unary " + un.op() + " cannot contain more than one item, got " + ct);
            }
        }

        SequenceType resType;
        if (ct.occurrence() == Occurrence.EMPTY) {
            resType = SequenceType.EMPTY;
        } else {
            Occurrence occ = ct.allowsEmpty() ? Occurrence.ZERO_OR_ONE : Occurrence.EXACTLY_ONE;
            if (ct.itemType() == AtomicItemType.INTEGER) {
                resType = SequenceType.INTEGER.withOccurrence(occ);
            } else if (ct.itemType() == AtomicItemType.DECIMAL) {
                resType = SequenceType.DECIMAL.withOccurrence(occ);
            } else if (ct.itemType() == AtomicItemType.FLOAT) {
                resType = SequenceType.FLOAT.withOccurrence(occ);
            } else if (ct.itemType() == AtomicItemType.DOUBLE || ct.itemType() == AtomicItemType.UNTYPED_ATOMIC) {
                resType = SequenceType.DOUBLE.withOccurrence(occ);
            } else {
                resType = SequenceType.NUMERIC.withOccurrence(occ);
            }
        }
        return new UnaryExpr(un.op(), child, un.location(), resType);
    }

    private BinaryExpr inferBinary(BinaryExpr bin, StaticTypeScope scope) {
        XPathNode left = infer(bin.left(), scope);
        XPathNode right = infer(bin.right(), scope);
        SequenceType lt = left.staticType();
        SequenceType rt = right.staticType();

        SequenceType resType = switch (bin.op()) {
            case OR, AND -> SequenceType.BOOLEAN;
            case EQ, NE -> {
                validateEqualityComparison(lt, rt, bin.location());
                yield SequenceType.BOOLEAN;
            }
            case LT, LE, GT, GE -> {
                validateRelationalComparison(lt, rt, bin.location());
                yield SequenceType.BOOLEAN;
            }
            case EQ_V, NE_V -> {
                validateValueComparison(lt, rt, bin.location(), false);
                yield (lt.allowsEmpty() || rt.allowsEmpty()) ? SequenceType.BOOLEAN_OPTIONAL : SequenceType.BOOLEAN;
            }
            case LT_V, LE_V, GT_V, GE_V -> {
                validateValueComparison(lt, rt, bin.location(), true);
                yield (lt.allowsEmpty() || rt.allowsEmpty()) ? SequenceType.BOOLEAN_OPTIONAL : SequenceType.BOOLEAN;
            }
            case IS, NODE_BEFORE, NODE_AFTER -> {
                if (isStaticallyNonNode(lt) || isStaticallyNonNode(rt)) {
                    throw new TypeError(TypeError.XPTY0004, bin.location(),
                            "Operands of node comparison " + bin.op() + " must be node()?, got " + lt + " and " + rt);
                }
                if (lt.occurrence().min() > 1 || rt.occurrence().min() > 1) {
                    throw new TypeError(TypeError.XPTY0004, bin.location(),
                            "Operands of node comparison cannot have more than one item");
                }
                yield (lt.allowsEmpty() || rt.allowsEmpty()) ? SequenceType.BOOLEAN_OPTIONAL : SequenceType.BOOLEAN;
            }
            case UNION, INTERSECT, EXCEPT -> {
                if (isStaticallyNonNode(lt) || isStaticallyNonNode(rt)) {
                    throw new TypeError(TypeError.XPTY0004, bin.location(),
                            "Operands of set operation " + bin.op() + " must be node()*, got " + lt + " and " + rt);
                }
                yield SequenceType.NODE_STAR;
            }
            case CONCAT -> SequenceType.STRING;
            case TO -> {
                if (isStaticallyNonInteger(lt) || isStaticallyNonInteger(rt)) {
                    throw new TypeError(TypeError.XPTY0004, bin.location(),
                            "Operands of 'to' operator must be integer, got " + lt + " and " + rt);
                }
                yield SequenceType.INTEGER_STAR;
            }
            case PLUS, MINUS, MULTIPLY, DIV, IDIV, MOD -> inferArithmetic(bin.op(), lt, rt, bin.location());
            case BANG -> {
                Occurrence combinedOcc = combineOccurrences(lt.occurrence(), rt.occurrence());
                yield rt.withOccurrence(combinedOcc);
            }
        };

        return new BinaryExpr(bin.op(), left, right, bin.location(), resType, bin.inScopeNamespaces());
    }

    private void validateEqualityComparison(SequenceType lt, SequenceType rt, SourceLocation loc) {
        if (backwardsCompatible) {
            return;
        }
        if (isStrictlyIncomparable(lt, rt)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Cannot compare incomparable types: " + lt + " and " + rt);
        }
    }

    private void validateRelationalComparison(SequenceType lt, SequenceType rt, SourceLocation loc) {
        validateEqualityComparison(lt, rt, loc);
        if (backwardsCompatible) {
            return;
        }
        if (isOrderingDisallowed(lt) || isOrderingDisallowed(rt)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Ordering comparison (<, <=, >, >=) not supported for type " + (isOrderingDisallowed(lt) ? lt : rt));
        }
    }

    private void validateValueComparison(SequenceType lt, SequenceType rt, SourceLocation loc, boolean isRelational) {
        if (!backwardsCompatible && (lt.occurrence().min() > 1 || rt.occurrence().min() > 1)) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Value comparison operands cannot contain more than one item, got " + lt + " and " + rt);
        }
        if (isRelational) {
            validateRelationalComparison(lt, rt, loc);
        } else {
            validateEqualityComparison(lt, rt, loc);
        }
    }

    private boolean isOrderingDisallowed(SequenceType st) {
        if (st.itemType() instanceof AtomicItemType atomic) {
            return atomic == AtomicItemType.QNAME
                    || atomic == AtomicItemType.DURATION;
        }
        return false;
    }

    private boolean isStrictlyIncomparable(SequenceType lt, SequenceType rt) {
        if (lt.itemType() instanceof AtomicItemType atL && rt.itemType() instanceof AtomicItemType atR) {
            if (atL == AtomicItemType.ANY_ATOMIC_TYPE || atR == AtomicItemType.ANY_ATOMIC_TYPE) return false;
            if (atL == AtomicItemType.UNTYPED_ATOMIC || atR == AtomicItemType.UNTYPED_ATOMIC) return false;
            if (isNumeric(atL) && isNumeric(atR)) return false;
            if (atL == AtomicItemType.STRING && atR == AtomicItemType.STRING) return false;
            if (atL == AtomicItemType.STRING && atR == AtomicItemType.ANY_URI) return false;
            if (atL == AtomicItemType.ANY_URI && atR == AtomicItemType.STRING) return false;
            if (atL == AtomicItemType.ANY_URI && atR == AtomicItemType.ANY_URI) return false;
            if (atL == AtomicItemType.BOOLEAN && atR == AtomicItemType.BOOLEAN) return false;
            if (atL == AtomicItemType.DATE && atR == AtomicItemType.DATE) return false;
            if (atL == AtomicItemType.TIME && atR == AtomicItemType.TIME) return false;
            if (atL == AtomicItemType.DATE_TIME && atR == AtomicItemType.DATE_TIME) return false;
            if (atL == AtomicItemType.QNAME && atR == AtomicItemType.QNAME) return false;
            if (atL == AtomicItemType.DAY_TIME_DURATION && atR == AtomicItemType.DAY_TIME_DURATION) return false;
            if (atL == AtomicItemType.YEAR_MONTH_DURATION && atR == AtomicItemType.YEAR_MONTH_DURATION) return false;
            if (atL == AtomicItemType.DURATION && isDuration(atR)) return false;
            if (isDuration(atL) && atR == AtomicItemType.DURATION) return false;
            return true;
        }
        return false;
    }

    private SequenceType inferArithmetic(BinaryOp op, SequenceType lt, SequenceType rt, SourceLocation loc) {
        if (!backwardsCompatible && (isStaticallyIncompatibleArithmetic(lt) || isStaticallyIncompatibleArithmetic(rt))) {
            throw new TypeError(TypeError.XPTY0004, loc,
                    "Incompatible type for arithmetic " + op + ": " + lt + " and " + rt);
        }

        if (lt.occurrence() == Occurrence.EMPTY || rt.occurrence() == Occurrence.EMPTY) {
            return SequenceType.EMPTY;
        }

        Occurrence occ = (lt.allowsEmpty() || rt.allowsEmpty()) ? Occurrence.ZERO_OR_ONE : Occurrence.EXACTLY_ONE;

        // Numeric arithmetic
        boolean leftNumeric = isNumericOrUntyped(lt);
        boolean rightNumeric = isNumericOrUntyped(rt);

        if (leftNumeric && rightNumeric) {
            if (op == BinaryOp.IDIV) {
                return SequenceType.INTEGER.withOccurrence(occ);
            }
            if (backwardsCompatible) {
                return SequenceType.DOUBLE.withOccurrence(occ);
            }
            if (op == BinaryOp.DIV) {
                if (isInteger(lt) && isInteger(rt)) {
                    return SequenceType.DECIMAL.withOccurrence(occ);
                }
            }
            if (isDoubleOrUntyped(lt) || isDoubleOrUntyped(rt)) {
                return SequenceType.DOUBLE.withOccurrence(occ);
            }
            if (isFloat(lt) || isFloat(rt)) {
                return SequenceType.FLOAT.withOccurrence(occ);
            }
            if (isDecimal(lt) || isDecimal(rt)) {
                return SequenceType.DECIMAL.withOccurrence(occ);
            }
            if (isInteger(lt) && isInteger(rt)) {
                return SequenceType.INTEGER.withOccurrence(occ);
            }
            return SequenceType.NUMERIC.withOccurrence(occ);
        }

        // Date/Time/Duration combinations
        ItemType lit = lt.itemType();
        ItemType rit = rt.itemType();

        if (lit instanceof AtomicItemType lat && rit instanceof AtomicItemType rat) {
            if (op == BinaryOp.PLUS) {
                if (lat == AtomicItemType.DATE && isDuration(rat)) return SequenceType.DATE.withOccurrence(occ);
                if (isDuration(lat) && rat == AtomicItemType.DATE) return SequenceType.DATE.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && isDuration(rat)) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (isDuration(lat) && rat == AtomicItemType.DATE_TIME) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.TIME) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.MINUS) {
                if (lat == AtomicItemType.DATE && rat == AtomicItemType.DATE) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && rat == AtomicItemType.DATE_TIME) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.TIME) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DATE && isDuration(rat)) return SequenceType.DATE.withOccurrence(occ);
                if (lat == AtomicItemType.DATE_TIME && isDuration(rat)) return SequenceType.DATE_TIME.withOccurrence(occ);
                if (lat == AtomicItemType.TIME && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.TIME.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.MULTIPLY) {
                if (lat == AtomicItemType.DAY_TIME_DURATION && isNumeric(rat)) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (isNumeric(lat) && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && isNumeric(rat)) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
                if (isNumeric(lat) && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
            } else if (op == BinaryOp.DIV) {
                if (lat == AtomicItemType.DAY_TIME_DURATION && isNumeric(rat)) return SequenceType.DAY_TIME_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && isNumeric(rat)) return SequenceType.YEAR_MONTH_DURATION.withOccurrence(occ);
                if (lat == AtomicItemType.DAY_TIME_DURATION && rat == AtomicItemType.DAY_TIME_DURATION) return SequenceType.DECIMAL.withOccurrence(occ);
                if (lat == AtomicItemType.YEAR_MONTH_DURATION && rat == AtomicItemType.YEAR_MONTH_DURATION) return SequenceType.DECIMAL.withOccurrence(occ);
            }

            // If we reached here with concrete date/time/duration atomic types, the combination is invalid!
            if (!backwardsCompatible
                    && lat != AtomicItemType.ANY_ATOMIC_TYPE && rat != AtomicItemType.ANY_ATOMIC_TYPE
                    && lat != AtomicItemType.UNTYPED_ATOMIC && rat != AtomicItemType.UNTYPED_ATOMIC
                    && (isDateOrTimeOrDuration(lat) || isDateOrTimeOrDuration(rat))) {
                throw new TypeError(TypeError.XPTY0004, loc,
                        "Operator " + op + " not defined for " + lat + " and " + rat);
            }
        }

        return SequenceType.ANY_ATOMIC_TYPE_OPTIONAL;
    }

    private PathExpr inferPath(PathExpr pe, StaticTypeScope scope) {
        XPathNode init = null;
        if (pe.initialExpr() != null) {
            init = infer(pe.initialExpr(), scope);
            if (isStaticallyNonNode(init.staticType())) {
                throw new TypeError(TypeError.XPTY0019, init.location(),
                        "Leading expression of path must be a node sequence, got " + init.staticType());
            }
        }

        List<StepExpr> inferredSteps = new ArrayList<>(pe.steps().size());
        for (StepExpr step : pe.steps()) {
            inferredSteps.add(inferStep(step, scope));
        }

        SequenceType resType;
        if (inferredSteps.isEmpty()) {
            resType = init != null ? init.staticType() : SequenceType.NODE_STAR;
        } else {
            resType = inferredSteps.get(inferredSteps.size() - 1).staticType();
        }

        return new PathExpr(pe.isAbsolute(), init, inferredSteps, pe.location(), resType);
    }

    private SimpleMapExpr inferSimpleMap(SimpleMapExpr sme, StaticTypeScope scope) {
        XPathNode left = infer(sme.left(), scope);
        if (sme.isSlash()) {
            if (isStaticallyNonNode(left.staticType())) {
                throw new TypeError(TypeError.XPTY0019, left.location(),
                        "Left operand of '/' must be a node sequence, got " + left.staticType());
            }
            // Context item for right is a node from left
            SequenceType stepCtx = left.staticType().withOccurrence(Occurrence.EXACTLY_ONE);
            StaticTypeInferencer stepInferencer = new StaticTypeInferencer(functionRegistry, stepCtx, backwardsCompatible);
            XPathNode right = stepInferencer.infer(sme.right(), scope);
            return new SimpleMapExpr(left, right, true, sme.location(), right.staticType());
        } else {
            SequenceType itemCtx = left.staticType().withOccurrence(Occurrence.EXACTLY_ONE);
            StaticTypeInferencer itemInferencer = new StaticTypeInferencer(functionRegistry, itemCtx, backwardsCompatible);
            XPathNode right = itemInferencer.infer(sme.right(), scope);
            Occurrence combinedOcc = combineOccurrences(left.staticType().occurrence(), right.staticType().occurrence());
            SequenceType resType = right.staticType().withOccurrence(combinedOcc);
            return new SimpleMapExpr(left, right, false, sme.location(), resType);
        }
    }

    private StepExpr inferStep(StepExpr se, StaticTypeScope scope) {
        SequenceType itemType;
        if (se.axis() == Axis.ATTRIBUTE) {
            itemType = SequenceType.ATTRIBUTE_STAR;
        } else if (se.nodeTest() instanceof KindTest kt) {
            itemType = switch (kt.kind()) {
                case NodeKind.ATTRIBUTE -> SequenceType.ATTRIBUTE_STAR;
                case NodeKind.ELEMENT -> SequenceType.ELEMENT_STAR;
                case NodeKind.TEXT -> new SequenceType(TextTest.INSTANCE, Occurrence.ZERO_OR_MORE);
                case NodeKind.COMMENT -> new SequenceType(CommentTest.INSTANCE, Occurrence.ZERO_OR_MORE);
                case NodeKind.PROCESSING_INSTRUCTION -> new SequenceType(PiTest.INSTANCE, Occurrence.ZERO_OR_MORE);
                case NodeKind.DOCUMENT -> new SequenceType(new DocumentTest(ElementTest.ANY), Occurrence.ZERO_OR_MORE);
                case NodeKind.NAMESPACE -> new SequenceType(NamespaceNodeTest.INSTANCE, Occurrence.ZERO_OR_MORE);
                default -> SequenceType.NODE_STAR;
            };
        } else if (se.axis() == Axis.CHILD && (se.nodeTest() instanceof NameTest || se.nodeTest() instanceof WildcardTest)) {
            itemType = SequenceType.ELEMENT_STAR;
        } else {
            itemType = SequenceType.NODE_STAR;
        }

        List<XPathNode> inferredPreds = new ArrayList<>(se.predicates().size());
        boolean hasPositionalFirst = false;
        for (XPathNode pred : se.predicates()) {
            XPathNode p = infer(pred, scope);
            inferredPreds.add(p);
            if (p instanceof LiteralExpr lit && lit.value() instanceof IntegerValue iv && iv.asLong() == 1) {
                hasPositionalFirst = true;
            }
        }

        SequenceType finalType = itemType;
        if (hasPositionalFirst) {
            finalType = itemType.withOccurrence(Occurrence.ZERO_OR_ONE);
        }
        return new StepExpr(se.axis(), se.nodeTest(), inferredPreds, se.location(), finalType, se.resolvedName());
    }

    private FilterExpr inferFilter(FilterExpr fe, StaticTypeScope scope) {
        XPathNode expr = infer(fe.expr(), scope);
        SequenceType et = expr.staticType();

        SequenceType predCtxType = et.withOccurrence(Occurrence.EXACTLY_ONE);
        StaticTypeInferencer predInferencer = new StaticTypeInferencer(functionRegistry, predCtxType, backwardsCompatible);
        List<XPathNode> inferredPreds = new ArrayList<>(fe.predicates().size());
        boolean hasPositionalFirst = false;
        for (XPathNode pred : fe.predicates()) {
            XPathNode p = predInferencer.infer(pred, scope);
            inferredPreds.add(p);
            if (p instanceof LiteralExpr lit && lit.value() instanceof IntegerValue iv && iv.asLong() == 1) {
                hasPositionalFirst = true;
            }
        }

        SequenceType resType;
        if (et.occurrence() == Occurrence.EMPTY) {
            resType = SequenceType.EMPTY;
        } else if (hasPositionalFirst || et.occurrence() == Occurrence.EXACTLY_ONE || et.occurrence() == Occurrence.ZERO_OR_ONE) {
            resType = et.withOccurrence(Occurrence.ZERO_OR_ONE);
        } else {
            resType = et.withOccurrence(Occurrence.ZERO_OR_MORE);
        }

        return new FilterExpr(expr, inferredPreds, fe.location(), resType);
    }

    private FunctionCallExpr inferFunctionCall(FunctionCallExpr fn, StaticTypeScope scope) {
        List<XPathNode> inferredArgs = new ArrayList<>(fn.arguments().size());
        boolean hasPlaceholder = false;
        for (XPathNode arg : fn.arguments()) {
            XPathNode inferred = infer(arg, scope);
            if (inferred instanceof ArgumentPlaceholder) {
                hasPlaceholder = true;
            }
            inferredArgs.add(inferred);
        }

        String uri = fn.namespaceUri() != null ? fn.namespaceUri() : "";
        String local = fn.localName();
        int arity = inferredArgs.size();

        if (!hasPlaceholder) {
            validateStandardFunctionArguments(uri, local, inferredArgs, fn.location());
        }
        SequenceType returnType = hasPlaceholder ? SequenceType.FUNCTION : functionRegistry.lookupReturnType(uri, local, arity);
        return new FunctionCallExpr(fn.prefix(), local, inferredArgs, fn.namespaceUri(), fn.location(), returnType, fn.inScopeNamespaces());
    }

    private void validateStandardFunctionArguments(String uri, String local, List<XPathNode> args, SourceLocation loc) {
        if (backwardsCompatible) {
            return;
        }
        String u = FunctionRegistry.normalizeUri(uri);
        if (FunctionRegistry.FN_URI.equals(u)) {
            if (args.size() == 1) {
                SequenceType arg0 = args.get(0).staticType();
                switch (local) {
                    case "abs", "floor", "ceiling", "round" -> {
                        if (isKnownNonNumeric(arg0)) {
                            throw new TypeError(TypeError.XPTY0004, loc, "Argument to fn:" + local + " must be numeric, got " + arg0);
                        }
                    }
                    case "not", "boolean" -> {
                        if (isFunctionOrMapOrArray(arg0)) {
                            throw new TypeError(TypeError.XPTY0004, loc, "Cannot compute effective boolean value of " + arg0);
                        }
                    }
                }
            }
        }
    }

    private InlineFunctionExpr inferInlineFunction(InlineFunctionExpr ife, StaticTypeScope scope) {
        StaticTypeScope childScope = scope.createChildScope();
        for (int i = 0; i < ife.paramNames().size(); i++) {
            String param = ife.paramNames().get(i);
            SequenceType pType = (ife.paramTypes() != null && i < ife.paramTypes().size())
                    ? ife.paramTypes().get(i)
                    : SequenceType.ITEM_STAR;
            childScope.bindVariable(param, pType);
        }

        XPathNode body = infer(ife.body(), childScope);
        if (ife.returnType() != null && !body.staticType().isSubtypeOf(ife.returnType())) {
            if (isStaticallyIncompatibleSubtype(body.staticType(), ife.returnType())) {
                throw new TypeError(TypeError.XPTY0004, ife.location(),
                        "Inline function body type " + body.staticType() + " is not compatible with declared return type " + ife.returnType());
            }
        }

        SequenceType fnType = ife.paramTypes() != null && ife.returnType() != null
                ? new SequenceType(new TypedFunctionTest(ife.paramTypes(), ife.returnType()), Occurrence.EXACTLY_ONE)
                : SequenceType.FUNCTION;

        return new InlineFunctionExpr(ife.paramNames(), ife.paramTypes(), ife.returnType(), body, ife.location(), fnType, ife.paramSlots());
    }

    private DynamicFunctionCallExpr inferDynamicFunctionCall(DynamicFunctionCallExpr dfc, StaticTypeScope scope) {
        XPathNode fnExpr = infer(dfc.functionExpr(), scope);
        SequenceType ft = fnExpr.staticType();
        if (isStaticallyNonCallable(ft)) {
            throw new TypeError(TypeError.XPTY0004, dfc.location(),
                    "Expression before '(' is not a function, map, or array: " + ft);
        }

        List<XPathNode> args = new ArrayList<>(dfc.arguments().size());
        boolean hasPlaceholder = false;
        for (XPathNode arg : dfc.arguments()) {
            XPathNode inferred = infer(arg, scope);
            if (inferred instanceof ArgumentPlaceholder) {
                hasPlaceholder = true;
            }
            args.add(inferred);
        }

        SequenceType retType = SequenceType.ITEM_STAR;
        if (hasPlaceholder) {
            retType = SequenceType.FUNCTION;
        } else if (ft.itemType() instanceof TypedFunctionTest tft) {
            retType = tft.returnType();
        }
        return new DynamicFunctionCallExpr(fnExpr, args, dfc.location(), retType);
    }

    private ForExpr inferFor(ForExpr fe, StaticTypeScope scope) {
        StaticTypeScope childScope = scope.createChildScope();
        List<ForExpr.ForBinding> newBindings = new ArrayList<>(fe.bindings().size());
        for (ForExpr.ForBinding b : fe.bindings()) {
            XPathNode in = infer(b.inExpr(), childScope);
            SequenceType varType = in.staticType().withOccurrence(Occurrence.EXACTLY_ONE);
            childScope.bindVariable(b.slotIndex(), b.varQName(), varType);
            newBindings.add(new ForExpr.ForBinding(b.varName(), in, b.varQName(), b.slotIndex()));
        }

        XPathNode ret = infer(fe.returnExpr(), childScope);
        SequenceType resType = ret.staticType().withOccurrence(Occurrence.ZERO_OR_MORE);
        return new ForExpr(newBindings, ret, fe.location(), resType);
    }

    private LetExpr inferLet(LetExpr le, StaticTypeScope scope) {
        StaticTypeScope childScope = scope.createChildScope();
        List<LetExpr.LetBinding> newBindings = new ArrayList<>(le.bindings().size());
        for (LetExpr.LetBinding b : le.bindings()) {
            XPathNode assign = infer(b.assignExpr(), childScope);
            SequenceType varType = assign.staticType();
            childScope.bindVariable(b.slotIndex(), b.varQName(), varType);
            newBindings.add(new LetExpr.LetBinding(b.varName(), assign, b.varQName(), b.slotIndex()));
        }

        XPathNode ret = infer(le.returnExpr(), childScope);
        return new LetExpr(newBindings, ret, le.location(), ret.staticType());
    }

    private QuantifiedExpr inferQuantified(QuantifiedExpr qe, StaticTypeScope scope) {
        StaticTypeScope childScope = scope.createChildScope();
        List<QuantifiedExpr.QuantBinding> newBindings = new ArrayList<>(qe.bindings().size());
        for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
            XPathNode in = infer(b.inExpr(), childScope);
            SequenceType varType = in.staticType().withOccurrence(Occurrence.EXACTLY_ONE);
            childScope.bindVariable(b.slotIndex(), b.varQName(), varType);
            newBindings.add(new QuantifiedExpr.QuantBinding(b.varName(), in, b.varQName(), b.slotIndex()));
        }

        XPathNode satisfies = infer(qe.satisfiesExpr(), childScope);
        return new QuantifiedExpr(qe.isEvery(), newBindings, satisfies, qe.location(), SequenceType.BOOLEAN);
    }

    private IfExpr inferIf(IfExpr ife, StaticTypeScope scope) {
        XPathNode cond = infer(ife.condition(), scope);
        XPathNode thenBranch = infer(ife.thenExpr(), scope);
        XPathNode elseBranch = infer(ife.elseExpr(), scope);

        SequenceType combinedType = combineTypes(thenBranch.staticType(), elseBranch.staticType());
        return new IfExpr(cond, thenBranch, elseBranch, ife.location(), combinedType);
    }

    private MapConstructorExpr inferMapConstructor(MapConstructorExpr mce, StaticTypeScope scope) {
        List<MapEntry> newEntries = new ArrayList<>(mce.entries().size());
        for (MapEntry me : mce.entries()) {
            XPathNode key = infer(me.key(), scope);
            XPathNode val = infer(me.value(), scope);
            SequenceType kt = key.staticType();
            if (kt.occurrence() == Occurrence.EMPTY) {
                throw new TypeError(TypeError.XPTY0004, me.key().location(), "Map key cannot be an empty sequence");
            }
            if (kt.occurrence().min() > 1) {
                throw new TypeError(TypeError.XPTY0004, me.key().location(), "Map key cannot have more than one item, got " + kt);
            }
            if (isFunctionOrMapOrArray(kt)) {
                throw new TypeError(TypeError.XPTY0004, me.key().location(), "Map key cannot be a function, map, or array, got " + kt);
            }
            newEntries.add(new MapEntry(key, val));
        }
        return new MapConstructorExpr(newEntries, mce.location(), SequenceType.MAP);
    }

    private ArrayConstructorExpr inferArrayConstructor(ArrayConstructorExpr ace, StaticTypeScope scope) {
        List<XPathNode> newItems = new ArrayList<>(ace.items().size());
        for (XPathNode item : ace.items()) {
            newItems.add(infer(item, scope));
        }
        return new ArrayConstructorExpr(newItems, ace.isCurly(), ace.location(), SequenceType.ARRAY);
    }

    private SequenceConstructorExpr inferSequenceConstructor(SequenceConstructorExpr sce, StaticTypeScope scope) {
        List<XPathNode> newItems = new ArrayList<>(sce.items().size());
        for (XPathNode item : sce.items()) {
            newItems.add(infer(item, scope));
        }

        SequenceType resType;
        if (newItems.isEmpty()) {
            resType = SequenceType.EMPTY;
        } else if (newItems.size() == 1) {
            resType = newItems.get(0).staticType();
        } else {
            SequenceType combined = newItems.get(0).staticType();
            for (int i = 1; i < newItems.size(); i++) {
                combined = combineTypes(combined, newItems.get(i).staticType());
            }
            resType = combined.withOccurrence(Occurrence.ONE_OR_MORE);
        }
        return new SequenceConstructorExpr(newItems, sce.location(), resType);
    }

    private CastExpr inferCast(CastExpr ce, StaticTypeScope scope) {
        XPathNode expr = infer(ce.expr(), scope);
        SequenceType et = expr.staticType();
        if (et.occurrence().min() > 1) {
            throw new TypeError(TypeError.XPTY0004, ce.location(), "Cannot cast sequence with more than one item to single type");
        }
        if (isFunctionOrMapOrArray(et)) {
            throw new TypeError(TypeError.XPTY0004, ce.location(), "Cannot cast function, map, or array to atomic type");
        }

        SequenceType resType = resolveSingleType(ce.singleType(), et.allowsEmpty());
        return new CastExpr(expr, ce.singleType(), ce.location(), resType);
    }

    private CastableExpr inferCastable(CastableExpr ce, StaticTypeScope scope) {
        XPathNode expr = infer(ce.expr(), scope);
        return new CastableExpr(expr, ce.singleType(), ce.location(), SequenceType.BOOLEAN);
    }

    private TreatExpr inferTreat(TreatExpr te, StaticTypeScope scope) {
        // Per XPath 3.1 Section 3.15.4, 'treat as' checks the dynamic type at runtime and raises XPDY0050 (not static XPTY0004).
        XPathNode expr = infer(te.expr(), scope);
        return new TreatExpr(expr, te.sequenceType(), te.location(), te.sequenceType());
    }

    private InstanceOfExpr inferInstanceOf(InstanceOfExpr ioe, StaticTypeScope scope) {
        XPathNode expr = infer(ioe.expr(), scope);
        return new InstanceOfExpr(expr, ioe.sequenceType(), ioe.location(), SequenceType.BOOLEAN);
    }

    private LookupExpr inferLookup(LookupExpr lke, StaticTypeScope scope) {
        XPathNode target = infer(lke.target(), scope);
        XPathNode keySpecifier = infer(lke.keySpecifier(), scope);

        if (isStaticallyNonMapOrArray(target.staticType())) {
            throw new TypeError(TypeError.XPTY0004, lke.location(),
                    "Lookup target must be map or array, got " + target.staticType());
        }

        return new LookupExpr(target, keySpecifier, lke.location(), SequenceType.ITEM_STAR);
    }

    private ArrowExpr inferArrow(ArrowExpr ae, StaticTypeScope scope) {
        XPathNode target = infer(ae.target(), scope);
        FunctionCallExpr fnCall = ae.functionCall();
        List<XPathNode> inferredArgs = new ArrayList<>(fnCall.arguments().size());
        for (XPathNode arg : fnCall.arguments()) {
            inferredArgs.add(infer(arg, scope));
        }

        String uri = fnCall.namespaceUri() != null ? fnCall.namespaceUri() : "";
        SequenceType returnType = functionRegistry.lookupReturnType(uri, fnCall.localName(), inferredArgs.size() + 1);
        FunctionCallExpr newFn = new FunctionCallExpr(fnCall.prefix(), fnCall.localName(), inferredArgs, fnCall.namespaceUri(), fnCall.location(), returnType, fnCall.inScopeNamespaces());

        return new ArrowExpr(target, newFn, ae.location(), returnType);
    }

    // Helper classification methods

    public static boolean isStaticallyNonNode(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null) return false;
        return it instanceof AtomicItemType
                || it instanceof MapTest
                || it instanceof ArrayTest
                || it instanceof FunctionTest
                || it instanceof TypedFunctionTest;
    }

    public static boolean isStaticallyNonCallable(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        return it instanceof AtomicItemType
                || it instanceof AnyNodeType
                || it instanceof ElementTest
                || it instanceof AttributeTest
                || it instanceof TextTest
                || it instanceof CommentTest
                || it instanceof PiTest
                || it instanceof DocumentTest
                || it instanceof NamespaceNodeTest;
    }

    public static boolean isStaticallyNonMapOrArray(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY
                || st.occurrence() == Occurrence.ZERO_OR_ONE
                || st.occurrence() == Occurrence.ZERO_OR_MORE) {
            return false;
        }
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        return it instanceof AtomicItemType
                || it instanceof AnyNodeType
                || it instanceof ElementTest
                || it instanceof AttributeTest
                || it instanceof TextTest
                || it instanceof CommentTest
                || it instanceof PiTest
                || it instanceof DocumentTest
                || it instanceof NamespaceNodeTest
                || (it instanceof TypedFunctionTest tft && tft.paramTypes().size() != 1);
    }

    public static boolean isStaticallyIncompatibleArithmetic(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return atomic.isSubtypeOfAtomic(AtomicItemType.STRING)
                    || atomic == AtomicItemType.BOOLEAN
                    || atomic == AtomicItemType.QNAME
                    || atomic == AtomicItemType.ANY_URI;
        }
        return false;
    }

    public static boolean isKnownNonNumeric(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return !atomic.isSubtypeOfAtomic(AtomicItemType.NUMERIC)
                    && atomic != AtomicItemType.UNTYPED_ATOMIC
                    && atomic != AtomicItemType.ANY_ATOMIC_TYPE;
        }
        return false;
    }

    public static boolean isStaticallyNonInteger(SequenceType st) {
        if (st == null || st.occurrence() == Occurrence.EMPTY) return false;
        ItemType it = st.itemType();
        if (it == null || it instanceof AnyItemType) return false;
        if (it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest) {
            return true;
        }
        if (it instanceof AtomicItemType atomic) {
            return !atomic.isSubtypeOfAtomic(AtomicItemType.INTEGER)
                    && atomic != AtomicItemType.UNTYPED_ATOMIC
                    && atomic != AtomicItemType.ANY_ATOMIC_TYPE;
        }
        return false;
    }

    private static boolean isFunctionOrMapOrArray(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return it instanceof MapTest || it instanceof ArrayTest || it instanceof FunctionTest || it instanceof TypedFunctionTest;
    }

    private static boolean isNumeric(ItemType it) {
        return it instanceof AtomicItemType atomic && atomic.isSubtypeOfAtomic(AtomicItemType.NUMERIC);
    }

    private static boolean isNumeric(SequenceType st) {
        return st != null && isNumeric(st.itemType());
    }

    private static boolean isNumericOrUntyped(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return isNumeric(it) || it == AtomicItemType.UNTYPED_ATOMIC;
    }

    private static boolean isInteger(SequenceType st) {
        return st != null && st.itemType() instanceof AtomicItemType atomic && atomic.isSubtypeOfAtomic(AtomicItemType.INTEGER);
    }

    private static boolean isDecimal(SequenceType st) {
        return st != null && st.itemType() == AtomicItemType.DECIMAL;
    }

    private static boolean isFloat(SequenceType st) {
        return st != null && st.itemType() == AtomicItemType.FLOAT;
    }

    private static boolean isDoubleOrUntyped(SequenceType st) {
        if (st == null) return false;
        ItemType it = st.itemType();
        return it == AtomicItemType.DOUBLE || it == AtomicItemType.UNTYPED_ATOMIC;
    }

    private static boolean isDuration(ItemType it) {
        return it == AtomicItemType.DURATION || it == AtomicItemType.DAY_TIME_DURATION || it == AtomicItemType.YEAR_MONTH_DURATION;
    }

    private static boolean isDateOrTimeOrDuration(ItemType it) {
        return it == AtomicItemType.DATE || it == AtomicItemType.TIME || it == AtomicItemType.DATE_TIME || isDuration(it);
    }

    private static boolean isStaticallyIncompatibleSubtype(SequenceType src, SequenceType target) {
        if (src == null || target == null) return false;
        if (src.itemType() instanceof AtomicItemType srcAt && target.itemType() instanceof AtomicItemType tgtAt) {
            if (srcAt == AtomicItemType.ANY_ATOMIC_TYPE || tgtAt == AtomicItemType.ANY_ATOMIC_TYPE
                    || srcAt == AtomicItemType.UNTYPED_ATOMIC) {
                return false;
            }
            if (tgtAt == AtomicItemType.NUMERIC) return !isNumeric(srcAt);
            if (srcAt == AtomicItemType.NUMERIC) return !isNumeric(tgtAt);
            return !srcAt.isSubtypeOfAtomic(tgtAt) && !tgtAt.isSubtypeOfAtomic(srcAt);
        }
        if (isStaticallyNonNode(src) && target.itemType() instanceof AnyNodeType) {
            return true;
        }
        return false;
    }

    private SequenceType combineTypes(SequenceType a, SequenceType b) {
        if (a == null || a.occurrence() == Occurrence.EMPTY) return b;
        if (b == null || b.occurrence() == Occurrence.EMPTY) return a;

        ItemType combinedItem;
        if (Objects.equals(a.itemType(), b.itemType())) {
            combinedItem = a.itemType();
        } else if (isNumeric(a) && isNumeric(b)) {
            if (isDoubleOrUntyped(a) || isDoubleOrUntyped(b)) combinedItem = AtomicItemType.DOUBLE;
            else if (isFloat(a) || isFloat(b)) combinedItem = AtomicItemType.FLOAT;
            else if (isDecimal(a) || isDecimal(b)) combinedItem = AtomicItemType.DECIMAL;
            else combinedItem = AtomicItemType.INTEGER;
        } else if (a.itemType() instanceof AnyNodeType && b.itemType() instanceof AnyNodeType) {
            combinedItem = AnyNodeType.INSTANCE;
        } else if (a.itemType() instanceof AtomicItemType && b.itemType() instanceof AtomicItemType) {
            combinedItem = AtomicItemType.ANY_ATOMIC_TYPE;
        } else {
            combinedItem = AnyItemType.INSTANCE;
        }

        Occurrence combinedOcc = combineOccurrences(a.occurrence(), b.occurrence());
        return new SequenceType(combinedItem, combinedOcc);
    }

    private static Occurrence combineOccurrences(Occurrence a, Occurrence b) {
        if (a == null) return b != null ? b : Occurrence.ZERO_OR_MORE;
        if (b == null) return a;
        int min = Math.min(a.min(), b.min());
        int max = Math.max(a.max(), b.max());
        if (min == 0 && max == 0) return Occurrence.EMPTY;
        if (min == 1 && max == 1) return Occurrence.EXACTLY_ONE;
        if (min == 0 && max == 1) return Occurrence.ZERO_OR_ONE;
        if (min == 1 && max > 1) return Occurrence.ONE_OR_MORE;
        return Occurrence.ZERO_OR_MORE;
    }

    private SequenceType resolveSingleType(SingleType st, boolean allowsEmpty) {
        String target = st.targetType();
        String local = extractLocalTypeName(target);
        Occurrence occ = (st.allowsEmpty() && allowsEmpty) ? Occurrence.ZERO_OR_ONE : Occurrence.EXACTLY_ONE;
        AtomicItemType resolved = AtomicItemType.fromSchemaTypeName(local);
        ItemType itemType = resolved != null ? resolved : AtomicItemType.ANY_ATOMIC_TYPE;
        return new SequenceType(itemType, occ);
    }

    private static String extractLocalTypeName(String target) {
        if (target == null) return "";
        if (target.startsWith("Q{") && target.contains("}")) {
            return target.substring(target.indexOf('}') + 1);
        }
        int colon = target.indexOf(':');
        return colon >= 0 ? target.substring(colon + 1) : target;
    }
}

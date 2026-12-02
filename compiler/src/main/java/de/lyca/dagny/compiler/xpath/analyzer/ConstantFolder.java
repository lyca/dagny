// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.ArrayConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.ArrowExpr;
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
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.MapConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.MapEntry;
import de.lyca.dagny.compiler.xpath.ast.NamedFunctionRefExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.QuantifiedExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryOp;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.FunctionRegistry;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Pass 3 of the XPath static analysis pipeline: Constant Folding and AST Optimization.
 *
 * <p>Performs bottom-up constant evaluation and algebraic simplifications:
 * <ul>
 *   <li>Arithmetic on constant operands (e.g. {@code 2 + 3 -> 5}, {@code 10 div 2 -> 5.0})</li>
 *   <li>String concatenation (e.g. {@code concat('a', 'b') -> "ab"}, {@code 'a' || 'b' -> "ab"})</li>
 *   <li>Boolean short-circuiting and logic (e.g. {@code true() and $x -> $x}, {@code false() and $x -> false()})</li>
 *   <li>Dead-branch elimination (e.g. {@code if (true()) then A else B -> A})</li>
 *   <li>Elimination of empty sequences and redundant sequence constructors</li>
 *   <li>Constant type checks and casts (e.g. {@code 42 instance of xs:integer -> true()})</li>
 * </ul>
 */
public final class ConstantFolder {

    private final boolean backwardsCompatible;

    public ConstantFolder() {
        this(false);
    }

    public ConstantFolder(boolean backwardsCompatible) {
        this.backwardsCompatible = backwardsCompatible;
    }

    /**
     * Folds constants and simplifies the given AST node.
     */
    public static XPathNode foldExpression(XPathNode node) {
        return new ConstantFolder().fold(node);
    }

    public static XPathNode foldExpression(XPathNode node, boolean backwardsCompatible) {
        return new ConstantFolder(backwardsCompatible).fold(node);
    }

    /**
     * Statically evaluates an expression to a constant {@link Sequence} if possible,
     * or returns {@code null} if the expression cannot be fully evaluated at compile time.
     */
    public static Sequence evaluateConstant(XPathNode node) {
        if (node == null) {
            return null;
        }
        XPathNode folded = foldExpression(node);
        return extractConstantSequence(folded);
    }

    private static Sequence extractConstantSequence(XPathNode node) {
        if (node instanceof EmptySequenceExpr) {
            return Sequence.empty();
        }
        if (node instanceof LiteralExpr lit) {
            return lit.value();
        }
        if (node instanceof SequenceConstructorExpr sce) {
            Sequence.Builder builder = Sequence.builder();
            for (XPathNode item : sce.items()) {
                Sequence s = extractConstantSequence(item);
                if (s == null) {
                    return null;
                }
                builder.addSequence(s);
            }
            return builder.build();
        }
        return null;
    }

    /**
     * Traverses the AST bottom-up and folds constant expressions.
     */
    public XPathNode fold(XPathNode node) {
        if (node == null) return null;

        return switch (node) {
            case LiteralExpr lit -> lit;
            case EmptySequenceExpr es -> es;
            case ContextItemExpr ci -> ci;
            case WildcardExpr wc -> wc;
            case VariableRefExpr vr -> vr;
            case ArgumentPlaceholder aph -> aph;
            case NamedFunctionRefExpr nfr -> nfr;

            case UnaryExpr un -> foldUnary(un);
            case BinaryExpr bin -> foldBinary(bin);
            case IfExpr ife -> foldIf(ife);
            case FunctionCallExpr fn -> foldFunctionCall(fn);
            case CastExpr ce -> foldCast(ce);
            case CastableExpr ce -> foldCastable(ce);
            case InstanceOfExpr ioe -> foldInstanceOf(ioe);
            case TreatExpr te -> foldTreat(te);
            case SequenceConstructorExpr sce -> foldSequenceConstructor(sce);
            case FilterExpr fe -> foldFilter(fe);
            case PathExpr pe -> foldPath(pe);
            case SimpleMapExpr sme -> foldSimpleMap(sme);
            case StepExpr se -> foldStep(se);
            case ForExpr fe -> foldFor(fe);
            case LetExpr le -> foldLet(le);
            case QuantifiedExpr qe -> foldQuantified(qe);
            case MapConstructorExpr mce -> foldMapConstructor(mce);
            case ArrayConstructorExpr ace -> foldArrayConstructor(ace);
            case LookupExpr lke -> foldLookup(lke);
            case ArrowExpr ae -> foldArrow(ae);
            case InlineFunctionExpr ife -> foldInlineFunction(ife);
            case DynamicFunctionCallExpr dfc -> foldDynamicFunctionCall(dfc);
        };
    }

    private XPathNode foldUnary(UnaryExpr un) {
        XPathNode operand = fold(un.operand());
        if (operand instanceof LiteralExpr lit && lit.value() instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            if (un.op() == UnaryOp.PLUS) {
                return new LiteralExpr(ai, un.location(), un.staticType() != null ? un.staticType() : lit.staticType());
            } else if (un.op() == UnaryOp.MINUS) {
                if (ai instanceof IntegerItem ii && ii.asLong() == 0) {
                    return new UnaryExpr(un.op(), operand, un.location(), un.staticType());
                }
                try {
                    AtomicItem negated = NumericOperations.negate(ai, backwardsCompatible);
                    return new LiteralExpr(negated, un.location(), un.staticType() != null ? un.staticType() : lit.staticType());
                } catch (Exception ignored) {
                    // Retain unsimplified node if negation fails
                }
            }
        }
        return new UnaryExpr(un.op(), operand, un.location(), un.staticType());
    }

    private XPathNode foldBinary(BinaryExpr bin) {
        XPathNode left = fold(bin.left());
        XPathNode right = fold(bin.right());

        // 1. Boolean logic with short-circuiting: AND / OR
        if (bin.op() == BinaryOp.AND) {
            Boolean leftBool = getStaticBooleanValue(left);
            Boolean rightBool = getStaticBooleanValue(right);
            if (leftBool != null && rightBool != null) {
                return new LiteralExpr(BooleanValue.of(leftBool && rightBool), bin.location(), SequenceType.BOOLEAN);
            }
            if (leftBool != null) {
                if (!leftBool) {
                    return new LiteralExpr(BooleanValue.FALSE, bin.location(), SequenceType.BOOLEAN);
                } else if (right.staticType() != null && right.staticType().isSubtypeOf(SequenceType.BOOLEAN)) {
                    return right;
                }
            }
            if (rightBool != null) {
                if (!rightBool) {
                    return new LiteralExpr(BooleanValue.FALSE, bin.location(), SequenceType.BOOLEAN);
                } else if (left.staticType() != null && left.staticType().isSubtypeOf(SequenceType.BOOLEAN)) {
                    return left;
                }
            }
        } else if (bin.op() == BinaryOp.OR) {
            Boolean leftBool = getStaticBooleanValue(left);
            Boolean rightBool = getStaticBooleanValue(right);
            if (leftBool != null && rightBool != null) {
                return new LiteralExpr(BooleanValue.of(leftBool || rightBool), bin.location(), SequenceType.BOOLEAN);
            }
            if (leftBool != null) {
                if (leftBool) {
                    return new LiteralExpr(BooleanValue.TRUE, bin.location(), SequenceType.BOOLEAN);
                } else if (right.staticType() != null && right.staticType().isSubtypeOf(SequenceType.BOOLEAN)) {
                    return right;
                }
            }
            if (rightBool != null) {
                if (rightBool) {
                    return new LiteralExpr(BooleanValue.TRUE, bin.location(), SequenceType.BOOLEAN);
                } else if (left.staticType() != null && left.staticType().isSubtypeOf(SequenceType.BOOLEAN)) {
                    return left;
                }
            }
        }

        // 2. Arithmetic on numeric constants
        if (left instanceof LiteralExpr litL && right instanceof LiteralExpr litR) {
            if (NumericOperations.isNumeric(litL.value()) && NumericOperations.isNumeric(litR.value())) {
                try {
                    AtomicItem res = switch (bin.op()) {
                        case PLUS -> NumericOperations.add(litL.value(), litR.value(), backwardsCompatible);
                        case MINUS -> NumericOperations.subtract(litL.value(), litR.value(), backwardsCompatible);
                        case MULTIPLY -> NumericOperations.multiply(litL.value(), litR.value(), backwardsCompatible);
                        case DIV -> NumericOperations.divide(litL.value(), litR.value(), backwardsCompatible);
                        case IDIV -> NumericOperations.integerDivide(litL.value(), litR.value());
                        case MOD -> NumericOperations.mod(litL.value(), litR.value(), backwardsCompatible);
                        default -> null;
                    };
                    if (res != null) {
                        return new LiteralExpr(res, bin.location(), bin.staticType());
                    }
                } catch (Exception ignored) {
                    // Division by zero or overflow: leave unfolded for runtime error
                }
            }

            // 3. Comparisons on constants
            if (isComparisonOp(bin.op())) {
                XPathNode cmpFolded = foldComparison(bin.op(), litL, litR, bin.location());
                if (cmpFolded != null) {
                    return cmpFolded;
                }
            }
        }

        // 4. String concatenation operator '||'
        if (bin.op() == BinaryOp.CONCAT) {
            if ((left instanceof LiteralExpr || left instanceof EmptySequenceExpr)
                    && (right instanceof LiteralExpr || right instanceof EmptySequenceExpr)) {
                String s1 = left instanceof LiteralExpr l ? l.value().stringValue() : "";
                String s2 = right instanceof LiteralExpr r ? r.value().stringValue() : "";
                return new LiteralExpr(StringValue.of(s1 + s2), bin.location(), SequenceType.STRING);
            }
        }

        return new BinaryExpr(bin.op(), left, right, bin.location(), bin.staticType(), bin.inScopeNamespaces());
    }

    private static boolean isComparisonOp(BinaryOp op) {
        return switch (op) {
            case EQ, NE, LT, LE, GT, GE, EQ_V, NE_V, LT_V, LE_V, GT_V, GE_V -> true;
            default -> false;
        };
    }

    private static XPathNode foldComparison(BinaryOp op, LiteralExpr litL, LiteralExpr litR, de.lyca.dagny.runtime.error.SourceLocation loc) {
        // Numeric comparison
        if (NumericOperations.isNumeric(litL.value()) && NumericOperations.isNumeric(litR.value())) {
            double d1 = litL.value().asDouble();
            double d2 = litR.value().asDouble();
            if (Double.isNaN(d1) || Double.isNaN(d2)) {
                boolean isNe = (op == BinaryOp.NE || op == BinaryOp.NE_V);
                return new LiteralExpr(BooleanValue.of(isNe), loc, SequenceType.BOOLEAN);
            }
            try {
                int cmp = NumericOperations.compare(litL.value(), litR.value());
                boolean b = evaluateComparison(op, cmp);
                return new LiteralExpr(BooleanValue.of(b), loc, SequenceType.BOOLEAN);
            } catch (Exception ignored) {}
        }
        // String comparison: only fold when strings are identical because non-identical strings
        // depend on the in-scope default collation (e.g. case-blind collations).
        if (litL.value() instanceof StringValue svL && litR.value() instanceof StringValue svR) {
            if (svL.stringValue().equals(svR.stringValue())) {
                boolean b = switch (op) {
                    case EQ, EQ_V, LE, LE_V, GE, GE_V -> true;
                    case NE, NE_V, LT, LT_V, GT, GT_V -> false;
                    default -> false;
                };
                return new LiteralExpr(BooleanValue.of(b), loc, SequenceType.BOOLEAN);
            }
            return null;
        }
        // Boolean comparison
        if (litL.value() instanceof BooleanValue bvL && litR.value() instanceof BooleanValue bvR) {
            int cmp = Boolean.compare(bvL.asBoolean(), bvR.asBoolean());
            return new LiteralExpr(BooleanValue.of(evaluateComparison(op, cmp)), loc, SequenceType.BOOLEAN);
        }
        return null;
    }

    private static boolean evaluateComparison(BinaryOp op, int cmp) {
        return switch (op) {
            case EQ, EQ_V -> cmp == 0;
            case NE, NE_V -> cmp != 0;
            case LT, LT_V -> cmp < 0;
            case LE, LE_V -> cmp <= 0;
            case GT, GT_V -> cmp > 0;
            case GE, GE_V -> cmp >= 0;
            default -> false;
        };
    }

    private XPathNode foldIf(IfExpr ife) {
        XPathNode cond = fold(ife.condition());
        XPathNode thenBranch = fold(ife.thenExpr());
        XPathNode elseBranch = fold(ife.elseExpr());

        Boolean condVal = getStaticBooleanValue(cond);
        if (condVal != null) {
            return condVal ? thenBranch : elseBranch;
        }
        return new IfExpr(cond, thenBranch, elseBranch, ife.location(), ife.staticType());
    }

    private XPathNode foldFunctionCall(FunctionCallExpr fn) {
        List<XPathNode> foldedArgs = new ArrayList<>(fn.arguments().size());
        for (XPathNode arg : fn.arguments()) {
            foldedArgs.add(fold(arg));
        }

        String uri = fn.namespaceUri() != null ? fn.namespaceUri() : "";
        if (uri.isEmpty() && ("xs".equals(fn.prefix()) || "xsd".equals(fn.prefix()))) {
            uri = FunctionRegistry.XS_URI;
        }
        boolean isFnNs = (fn.prefix() == null || fn.prefix().isEmpty() || "fn".equals(fn.prefix()))
                && (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri));
        String local = fn.localName();
        int arity = foldedArgs.size();

        // 1. fn:true() -> true()
        if (isFnNs && "true".equals(local) && arity == 0) {
            return new LiteralExpr(BooleanValue.TRUE, fn.location(), SequenceType.BOOLEAN);
        }

        // 2. fn:false() -> false()
        if (isFnNs && "false".equals(local) && arity == 0) {
            return new LiteralExpr(BooleanValue.FALSE, fn.location(), SequenceType.BOOLEAN);
        }

        // 3. fn:not(arg)
        if (isFnNs && "not".equals(local) && arity == 1) {
            Boolean b = getStaticBooleanValue(foldedArgs.get(0));
            if (b != null) {
                return new LiteralExpr(BooleanValue.of(!b), fn.location(), SequenceType.BOOLEAN);
            }
        }

        // 4. fn:boolean(arg)
        if (isFnNs && "boolean".equals(local) && arity == 1) {
            Boolean b = getStaticBooleanValue(foldedArgs.get(0));
            if (b != null) {
                return new LiteralExpr(BooleanValue.of(b), fn.location(), SequenceType.BOOLEAN);
            }
        }

        // 5. fn:concat(a, b, ...)
        if (isFnNs && "concat".equals(local) && arity >= 2) {
            boolean allConstants = true;
            for (XPathNode a : foldedArgs) {
                if (!(a instanceof LiteralExpr || a instanceof EmptySequenceExpr)) {
                    allConstants = false;
                    break;
                }
            }
            if (allConstants) {
                StringBuilder sb = new StringBuilder();
                for (XPathNode a : foldedArgs) {
                    if (a instanceof LiteralExpr lit) {
                        sb.append(lit.value().stringValue());
                    }
                }
                return new LiteralExpr(StringValue.of(sb.toString()), fn.location(), SequenceType.STRING);
            }
        }

        // 6. fn:string-length(str)
        if (isFnNs && "string-length".equals(local) && arity == 1) {
            if (foldedArgs.get(0) instanceof LiteralExpr lit && lit.value() instanceof StringValue sv) {
                String s = sv.stringValue(); return new LiteralExpr(IntegerValue.of(s.codePointCount(0, s.length())), fn.location(), SequenceType.INTEGER);
            }
        }

        // 7. fn:abs(x)
        if (isFnNs && "abs".equals(local) && arity == 1) {
            if (foldedArgs.get(0) instanceof LiteralExpr lit && NumericOperations.isNumeric(lit.value())) {
                AtomicItem val = lit.value();
                if (val instanceof IntegerValue iv && iv.asLong() != Long.MIN_VALUE) {
                    return new LiteralExpr(IntegerValue.of(Math.abs(iv.asLong())), fn.location(), SequenceType.INTEGER);
                } else if (val instanceof DecimalValue dv) {
                    return new LiteralExpr(DecimalValue.of(dv.value().abs()), fn.location(), SequenceType.DECIMAL);
                } else if (val instanceof DoubleValue dv) {
                    return new LiteralExpr(DoubleValue.of(Math.abs(dv.value())), fn.location(), SequenceType.DOUBLE);
                } else if (val instanceof FloatValue fv) {
                    return new LiteralExpr(FloatValue.of(Math.abs(fv.value())), fn.location(), SequenceType.FLOAT);
                }
            }
        }

        // 8. XML Schema constructor functions: xs:integer, xs:string, xs:double, xs:boolean, etc.
        if (FunctionRegistry.XS_URI.equals(uri) && arity == 1) {
            if (XsCastHelper.isValidConstructorType(local)) {
                XPathNode arg0 = foldedArgs.get(0);
                if (arg0 instanceof EmptySequenceExpr) {
                    return new EmptySequenceExpr(fn.location(), SequenceType.EMPTY);
                }
                if (arg0 instanceof LiteralExpr lit
                        && ("numeric".equals(local) || XsCastHelper.isKnownCastAtomicType(local))
                        && (!"QName".equals(local) || fn.inScopeNamespaces() != null)) {
                    try {
                        AtomicItem casted = XsCastHelper.castAtomicItem(lit.value(), local, fn.inScopeNamespaces());
                        return new LiteralExpr(casted, fn.location(), fn.staticType());
                    } catch (DynamicError | TypeError ignored) {}
                }
            }
        }

        return new FunctionCallExpr(fn.prefix(), fn.localName(), foldedArgs, fn.namespaceUri(), fn.location(), fn.staticType(), fn.inScopeNamespaces());
    }

    private XPathNode foldCast(CastExpr ce) {
        XPathNode expr = fold(ce.expr());
        String target = ce.singleType().targetType();
        String clean = XsCastHelper.stripXsPrefix(target);
        boolean validNonQNameTarget = (TypeValidator.isNumericUnionType(target) || XsCastHelper.isKnownCastAtomicType(clean))
                && !"QName".equals(clean);
        if (validNonQNameTarget && expr instanceof LiteralExpr lit) {
            try {
                AtomicItem casted = XsCastHelper.castAtomicItem(lit.value(), target, null);
                return new LiteralExpr(casted, ce.location(), ce.staticType());
            } catch (DynamicError | TypeError ignored) {}
        }
        if (validNonQNameTarget && expr instanceof EmptySequenceExpr && ce.singleType().allowsEmpty()) {
            return expr;
        }
        return new CastExpr(expr, ce.singleType(), ce.location(), ce.staticType());
    }

    private XPathNode foldCastable(CastableExpr ce) {
        XPathNode expr = fold(ce.expr());
        String target = ce.singleType().targetType();
        String clean = XsCastHelper.stripXsPrefix(target);
        boolean validNonQNameTarget = (TypeValidator.isNumericUnionType(target) || XsCastHelper.isKnownCastAtomicType(clean))
                && !"QName".equals(clean);
        if (validNonQNameTarget && expr instanceof LiteralExpr lit) {
            try {
                XsCastHelper.castAtomicItem(lit.value(), target, null);
                return new LiteralExpr(BooleanValue.TRUE, ce.location(), SequenceType.BOOLEAN);
            } catch (DynamicError | TypeError e) {
                return new LiteralExpr(BooleanValue.FALSE, ce.location(), SequenceType.BOOLEAN);
            }
        }
        if (validNonQNameTarget && expr instanceof EmptySequenceExpr) {
            return new LiteralExpr(BooleanValue.of(ce.singleType().allowsEmpty()), ce.location(), SequenceType.BOOLEAN);
        }
        return new CastableExpr(expr, ce.singleType(), ce.location(), SequenceType.BOOLEAN);
    }

    private XPathNode foldInstanceOf(InstanceOfExpr ioe) {
        XPathNode expr = fold(ioe.expr());
        if (expr instanceof LiteralExpr lit) {
            boolean matches = ioe.sequenceType().matches(lit.value());
            return new LiteralExpr(BooleanValue.of(matches), ioe.location(), SequenceType.BOOLEAN);
        }
        if (expr instanceof EmptySequenceExpr) {
            boolean matches = ioe.sequenceType().matches(Sequence.empty());
            return new LiteralExpr(BooleanValue.of(matches), ioe.location(), SequenceType.BOOLEAN);
        }
        return new InstanceOfExpr(expr, ioe.sequenceType(), ioe.location(), SequenceType.BOOLEAN);
    }

    private XPathNode foldTreat(TreatExpr te) {
        XPathNode expr = fold(te.expr());
        if (expr instanceof LiteralExpr lit && te.sequenceType().matches(lit.value())) {
            return expr;
        }
        if (expr instanceof EmptySequenceExpr && te.sequenceType().matches(Sequence.empty())) {
            return expr;
        }
        return new TreatExpr(expr, te.sequenceType(), te.location(), te.sequenceType());
    }

    private XPathNode foldSequenceConstructor(SequenceConstructorExpr sce) {
        List<XPathNode> folded = new ArrayList<>();
        for (XPathNode item : sce.items()) {
            XPathNode f = fold(item);
            if (!(f instanceof EmptySequenceExpr)) {
                folded.add(f);
            }
        }
        if (folded.isEmpty()) {
            return new EmptySequenceExpr(sce.location(), SequenceType.EMPTY);
        }
        if (folded.size() == 1) {
            return folded.get(0);
        }
        return new SequenceConstructorExpr(folded, sce.location(), sce.staticType());
    }

    private XPathNode foldFilter(FilterExpr fe) {
        XPathNode expr = fold(fe.expr());
        if (expr instanceof EmptySequenceExpr) {
            return expr;
        }

        List<XPathNode> foldedPreds = new ArrayList<>();
        for (XPathNode pred : fe.predicates()) {
            XPathNode p = fold(pred);
            // Only eliminate predicates that are statically known booleans (not positional numerics!)
            if (p instanceof LiteralExpr lit && lit.value() instanceof BooleanValue bv) {
                if (!bv.asBoolean()) {
                    return new EmptySequenceExpr(fe.location(), SequenceType.EMPTY);
                }
                // [true()] matches everything -> omit predicate
                continue;
            }
            foldedPreds.add(p);
        }

        if (foldedPreds.isEmpty()) {
            return expr;
        }
        return new FilterExpr(expr, foldedPreds, fe.location(), fe.staticType());
    }

    private XPathNode foldPath(PathExpr pe) {
        XPathNode init = pe.initialExpr() != null ? fold(pe.initialExpr()) : null;
        if (init instanceof EmptySequenceExpr) {
            return init;
        }
        List<StepExpr> foldedSteps = new ArrayList<>(pe.steps().size());
        for (StepExpr step : pe.steps()) {
            foldedSteps.add((StepExpr) fold(step));
        }
        return new PathExpr(pe.isAbsolute(), init, foldedSteps, pe.location(), pe.staticType());
    }

    private XPathNode foldSimpleMap(SimpleMapExpr sme) {
        XPathNode left = fold(sme.left());
        if (left instanceof EmptySequenceExpr) {
            return left;
        }
        XPathNode right = fold(sme.right());
        return new SimpleMapExpr(left, right, sme.isSlash(), sme.location(), sme.staticType());
    }

    private XPathNode foldStep(StepExpr se) {
        List<XPathNode> foldedPreds = new ArrayList<>(se.predicates().size());
        for (XPathNode pred : se.predicates()) {
            foldedPreds.add(fold(pred));
        }
        return new StepExpr(se.axis(), se.nodeTest(), foldedPreds, se.location(), se.staticType(), se.resolvedName());
    }

    private XPathNode foldFor(ForExpr fe) {
        List<ForExpr.ForBinding> bindings = new ArrayList<>(fe.bindings().size());
        for (ForExpr.ForBinding b : fe.bindings()) {
            XPathNode in = fold(b.inExpr());
            if (in instanceof EmptySequenceExpr) {
                return in;
            }
            bindings.add(new ForExpr.ForBinding(b.varName(), in, b.varQName(), b.slotIndex()));
        }
        XPathNode ret = fold(fe.returnExpr());
        return new ForExpr(bindings, ret, fe.location(), fe.staticType());
    }

    private XPathNode foldLet(LetExpr le) {
        List<LetExpr.LetBinding> bindings = new ArrayList<>(le.bindings().size());
        for (LetExpr.LetBinding b : le.bindings()) {
            XPathNode assign = fold(b.assignExpr());
            bindings.add(new LetExpr.LetBinding(b.varName(), assign, b.varQName(), b.slotIndex()));
        }
        XPathNode ret = fold(le.returnExpr());
        if (ret instanceof LiteralExpr || ret instanceof EmptySequenceExpr) {
            return ret;
        }
        return new LetExpr(bindings, ret, le.location(), le.staticType());
    }

    private XPathNode foldQuantified(QuantifiedExpr qe) {
        List<QuantifiedExpr.QuantBinding> bindings = new ArrayList<>(qe.bindings().size());
        for (QuantifiedExpr.QuantBinding b : qe.bindings()) {
            XPathNode in = fold(b.inExpr());
            if (in instanceof EmptySequenceExpr) {
                return new LiteralExpr(BooleanValue.of(qe.isEvery()), qe.location(), SequenceType.BOOLEAN);
            }
            bindings.add(new QuantifiedExpr.QuantBinding(b.varName(), in, b.varQName(), b.slotIndex()));
        }
        XPathNode sat = fold(qe.satisfiesExpr());
        return new QuantifiedExpr(qe.isEvery(), bindings, sat, qe.location(), qe.staticType());
    }

    private XPathNode foldMapConstructor(MapConstructorExpr mce) {
        List<MapEntry> foldedEntries = new ArrayList<>(mce.entries().size());
        for (MapEntry me : mce.entries()) {
            foldedEntries.add(new MapEntry(fold(me.key()), fold(me.value())));
        }
        return new MapConstructorExpr(foldedEntries, mce.location(), mce.staticType());
    }

    private XPathNode foldArrayConstructor(ArrayConstructorExpr ace) {
        List<XPathNode> foldedItems = new ArrayList<>(ace.items().size());
        for (XPathNode item : ace.items()) {
            foldedItems.add(fold(item));
        }
        return new ArrayConstructorExpr(foldedItems, ace.isCurly(), ace.location(), ace.staticType());
    }

    private XPathNode foldLookup(LookupExpr lke) {
        return new LookupExpr(fold(lke.target()), fold(lke.keySpecifier()), lke.location(), lke.staticType());
    }

    private XPathNode foldArrow(ArrowExpr ae) {
        XPathNode target = fold(ae.target());
        FunctionCallExpr fn = ae.functionCall();
        List<XPathNode> foldedArgs = new ArrayList<>(fn.arguments().size());
        for (XPathNode a : fn.arguments()) {
            foldedArgs.add(fold(a));
        }
        FunctionCallExpr newFn = new FunctionCallExpr(fn.prefix(), fn.localName(), foldedArgs, fn.namespaceUri(), fn.location(), fn.staticType(), fn.inScopeNamespaces());
        return new ArrowExpr(target, newFn, ae.location(), ae.staticType());
    }

    private XPathNode foldInlineFunction(InlineFunctionExpr ife) {
        return new InlineFunctionExpr(ife.paramNames(), ife.paramTypes(), ife.returnType(), fold(ife.body()), ife.location(), ife.staticType(), ife.paramSlots());
    }

    private XPathNode foldDynamicFunctionCall(DynamicFunctionCallExpr dfc) {
        XPathNode fnExpr = fold(dfc.functionExpr());
        List<XPathNode> foldedArgs = new ArrayList<>(dfc.arguments().size());
        for (XPathNode arg : dfc.arguments()) {
            foldedArgs.add(fold(arg));
        }
        return new DynamicFunctionCallExpr(fnExpr, foldedArgs, dfc.location(), dfc.staticType());
    }

    /**
     * Determines whether an AST node evaluates to a known static boolean value (EBV).
     * Returns {@code null} if the boolean value cannot be statically determined.
     */
    public static Boolean getStaticBooleanValue(XPathNode node) {
        if (node instanceof LiteralExpr lit) {
            if (lit.value() instanceof BooleanValue bv) {
                return bv.asBoolean();
            }
            try {
                return XdmCoercion.effectiveBooleanValue(lit.value());
            } catch (Exception ignored) {
                return null;
            }
        }
        if (node instanceof EmptySequenceExpr) {
            return false;
        }
        if (node instanceof FunctionCallExpr fn && fn.arguments().isEmpty()) {
            String uri = fn.namespaceUri() != null ? fn.namespaceUri() : "";
            if (uri.isEmpty() || FunctionRegistry.FN_URI.equals(uri)) {
                if ("true".equals(fn.localName())) return true;
                if ("false".equals(fn.localName())) return false;
            }
        }
        return null;
    }
}

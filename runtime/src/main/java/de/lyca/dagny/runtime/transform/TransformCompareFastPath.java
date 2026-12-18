// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XsCastHelper;

/**
 * Zero-sequence and zero-String comparison fast-path helpers for simple node-vs-literal
 * predicates and tests in match patterns, step predicates, and conditionals.
 */
public final class TransformCompareFastPath {

    public static final int OP_EQ = 0;
    public static final int OP_NE = 1;
    public static final int OP_LT = 2;
    public static final int OP_LE = 3;
    public static final int OP_GT = 4;
    public static final int OP_GE = 5;

    private static final double[] POW10 = {
            1e0, 1e1, 1e2, 1e3, 1e4, 1e5, 1e6, 1e7, 1e8, 1e9, 1e10, 1e11, 1e12, 1e13, 1e14, 1e15
    };

    private TransformCompareFastPath() {}

    public static boolean testAttrStringCompare(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp,
            String literal, boolean isNotEqual, boolean isValueComp) {
        if (!TransformFastPathHelper.isDirectNode(store, contextNode)) {
            return fallbackNodeStringCompare(ctrl, store, contextNode, true, uri, local, preResolvedFp, literal, isNotEqual, isValueComp);
        }
        if (store.getNodeKind(contextNode) != NodeKind.ELEMENT) {
            return false;
        }
        int fp = TransformFastPathHelper.resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
        if (fp < 0) {
            return false;
        }
        int attr = TransformFastPathHelper.findAttributeByFingerprint(store, contextNode, fp);
        if (attr == NodeStore.NULL_NODE) {
            return false;
        }
        boolean eq = equalsWithActiveCollation(ctrl, store.getRawValue(attr), literal);
        return isNotEqual ? !eq : eq;
    }

    public static boolean testChildStringCompare(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp,
            String literal, boolean isNotEqual, boolean isValueComp) {
        if (!TransformFastPathHelper.isDirectNode(store, contextNode)) {
            return fallbackNodeStringCompare(ctrl, store, contextNode, false, uri, local, preResolvedFp, literal, isNotEqual, isValueComp);
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
            return false;
        }
        int fp = TransformFastPathHelper.resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
        if (fp < 0) {
            return false;
        }
        boolean matched = false;
        int count = 0;
        for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == fp) {
                count++;
                if (isValueComp && count > 1) {
                    throw new TypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
                }
                if (!matched) {
                    boolean eq = equalsWithActiveCollation(ctrl, TransformFastPathHelper.nodeRawCharSequence(store, c), literal);
                    if (isNotEqual ? !eq : eq) {
                        matched = true;
                        if (!isValueComp) {
                            return true;
                        }
                    }
                }
            }
        }
        return matched;
    }

    public static boolean testAttrDoubleCompare(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp,
            double rhs, int opCode, boolean isValueComp) {
        if (!TransformFastPathHelper.isDirectNode(store, contextNode)) {
            return fallbackNodeDoubleCompare(ctrl, store, contextNode, true, uri, local, preResolvedFp, rhs, opCode, isValueComp);
        }
        if (store.getNodeKind(contextNode) != NodeKind.ELEMENT) {
            return false;
        }
        int fp = TransformFastPathHelper.resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
        if (fp < 0) {
            return false;
        }
        int attr = TransformFastPathHelper.findAttributeByFingerprint(store, contextNode, fp);
        if (attr == NodeStore.NULL_NODE) {
            return false;
        }
        boolean bc = !isValueComp && ctrl != null && ctrl.isBackwardsCompatible();
        double lhs = parseNodeDouble(store.getRawValue(attr), bc);
        return compareDoubles(lhs, rhs, opCode);
    }

    public static boolean testChildDoubleCompare(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp,
            double rhs, int opCode, boolean isValueComp) {
        if (!TransformFastPathHelper.isDirectNode(store, contextNode)) {
            return fallbackNodeDoubleCompare(ctrl, store, contextNode, false, uri, local, preResolvedFp, rhs, opCode, isValueComp);
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
            return false;
        }
        int fp = TransformFastPathHelper.resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
        if (fp < 0) {
            return false;
        }
        boolean bc = !isValueComp && ctrl != null && ctrl.isBackwardsCompatible();
        boolean matched = false;
        int count = 0;
        for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
            if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == fp) {
                count++;
                if (isValueComp && count > 1) {
                    throw new TypeError("XPTY0004", "Value comparison operand cannot be a sequence of length greater than one");
                }
                double lhs = parseNodeDouble(TransformFastPathHelper.nodeRawCharSequence(store, c), bc);
                if (!matched && compareDoubles(lhs, rhs, opCode)) {
                    matched = true;
                    if (!isValueComp) {
                        return true;
                    }
                }
            }
        }
        return matched;
    }

    private static boolean equalsWithActiveCollation(Controller ctrl, CharSequence raw, String literal) {
        String defColl = ctrl != null ? ctrl.defaultCollation() : null;
        if (defColl == null || CollationRegistry.CODEPOINT_URI.equals(defColl)) {
            String fallbackColl = defColl == null ? CollationContext.getDefaultCollation() : defColl;
            if (fallbackColl == null || CollationRegistry.CODEPOINT_URI.equals(fallbackColl)) {
                return charSequenceEquals(raw, literal);
            }
            defColl = fallbackColl;
        }
        Collation col = CollationRegistry.getCollation(defColl);
        return col.compare(raw.toString(), literal) == 0;
    }

    private static boolean charSequenceEquals(CharSequence cs, String s) {
        int len = s.length();
        if (cs.length() != len) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (cs.charAt(i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static double parseNodeDouble(CharSequence cs, boolean backwardsCompatible) {
        int len = cs.length();
        int start = 0;
        while (start < len && cs.charAt(start) <= ' ') {
            start++;
        }
        int end = len;
        while (end > start && cs.charAt(end - 1) <= ' ') {
            end--;
        }
        if (start == end) {
            if (backwardsCompatible) {
                return Double.NaN;
            }
            throw new DynamicError("FORG0001", "Cannot cast empty string to xs:double");
        }
        int i = start;
        boolean neg = false;
        char first = cs.charAt(i);
        if (first == '-') {
            neg = true;
            i++;
        } else if (first == '+') {
            i++;
        }
        if (i < end) {
            long mantissa = 0L;
            int digits = 0;
            int fracDigits = 0;
            boolean seenDot = false;
            boolean fastOk = true;
            for (; i < end; i++) {
                char c = cs.charAt(i);
                if (c >= '0' && c <= '9') {
                    if (digits < 15) {
                        mantissa = mantissa * 10L + (c - '0');
                        digits++;
                        if (seenDot) {
                            fracDigits++;
                        }
                    } else {
                        fastOk = false;
                        break;
                    }
                } else if (c == '.' && !seenDot) {
                    seenDot = true;
                } else {
                    fastOk = false;
                    break;
                }
            }
            if (fastOk && digits > 0) {
                double val = (double) mantissa;
                if (fracDigits > 0) {
                    val /= POW10[fracDigits];
                }
                return neg ? -val : val;
            }
        }
        String trimmed = cs.subSequence(start, end).toString();
        if ("INF".equals(trimmed) || "+INF".equals(trimmed)) {
            return Double.POSITIVE_INFINITY;
        }
        if ("-INF".equals(trimmed)) {
            return Double.NEGATIVE_INFINITY;
        }
        if ("NaN".equals(trimmed)) {
            return Double.NaN;
        }
        if (!XsCastHelper.isValidFloatDoubleLexical(trimmed)) {
            if (backwardsCompatible) {
                return Double.NaN;
            }
            throw new DynamicError("FORG0001", "Cannot cast '" + trimmed + "' to xs:double");
        }
        try {
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException e) {
            if (backwardsCompatible) {
                return Double.NaN;
            }
            throw new DynamicError("FORG0001", "Cannot cast '" + trimmed + "' to xs:double");
        }
    }

    private static boolean compareDoubles(double lhs, double rhs, int opCode) {
        return switch (opCode) {
            case OP_EQ -> lhs == rhs;
            case OP_NE -> lhs != rhs;
            case OP_LT -> lhs < rhs;
            case OP_LE -> lhs <= rhs;
            case OP_GT -> lhs > rhs;
            case OP_GE -> lhs >= rhs;
            default -> false;
        };
    }

    private static boolean fallbackNodeStringCompare(
            Controller ctrl, NodeStore store, int contextNode, boolean isAttr,
            String uri, String local, int preResolvedFp,
            String literal, boolean isNotEqual, boolean isValueComp) {
        Sequence lhs = selectFallbackNodes(ctrl, store, contextNode, isAttr, uri, local, preResolvedFp);
        TransformExpressionHelper.CompareOp op = isNotEqual
                ? TransformExpressionHelper.CompareOp.NE
                : TransformExpressionHelper.CompareOp.EQ;
        Sequence res = TransformComparisonHelper.compare(ctrl, lhs, StringValue.of(literal), op, isValueComp);
        return TransformRuntime.test(res);
    }

    private static boolean fallbackNodeDoubleCompare(
            Controller ctrl, NodeStore store, int contextNode, boolean isAttr,
            String uri, String local, int preResolvedFp,
            double rhs, int opCode, boolean isValueComp) {
        Sequence lhs = selectFallbackNodes(ctrl, store, contextNode, isAttr, uri, local, preResolvedFp);
        TransformExpressionHelper.CompareOp op = switch (opCode) {
            case OP_EQ -> TransformExpressionHelper.CompareOp.EQ;
            case OP_NE -> TransformExpressionHelper.CompareOp.NE;
            case OP_LT -> TransformExpressionHelper.CompareOp.LT;
            case OP_LE -> TransformExpressionHelper.CompareOp.LE;
            case OP_GT -> TransformExpressionHelper.CompareOp.GT;
            case OP_GE -> TransformExpressionHelper.CompareOp.GE;
            default -> TransformExpressionHelper.CompareOp.EQ;
        };
        Sequence res = TransformComparisonHelper.compare(ctrl, lhs, DoubleValue.of(rhs), op, isValueComp);
        return TransformRuntime.test(res);
    }

    private static Sequence selectFallbackNodes(
            Controller ctrl, NodeStore store, int contextNode, boolean isAttr,
            String uri, String local, int preResolvedFp) {
        boolean hasUri = uri != null && !uri.isEmpty();
        if (isAttr) {
            return hasUri
                    ? TransformExpressionHelper.selectAttributeByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                    : TransformExpressionHelper.selectAttribute(ctrl, store, contextNode, local, preResolvedFp);
        }
        return hasUri
                ? TransformExpressionHelper.selectChildByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                : TransformExpressionHelper.selectChildByName(ctrl, store, contextNode, local, preResolvedFp);
    }
}

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

final class XPathCastEvaluator {
    private XPathCastEvaluator() {}

    static AtomicType resolveAtomicType(String typeStr) {
        String s = typeStr.trim();
        if (s.startsWith("xs:") || s.startsWith("xsd:")) {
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

    static Sequence evalCast(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        Sequence seq = XPathEvaluator.eval(expr, ctx);
        Sequence atomized = XdmCoercion.atomize(seq);
        if (atomized.isEmpty()) {
            if (singleType.allowsEmpty()) {
                return Sequence.empty();
            }
            throw new XsltDynamicError("XPTY0004", "Empty sequence not allowed for cast as " + singleType.targetType());
        }
        if (atomized.size() > 1) {
            throw new XsltDynamicError("XPTY0004", "Sequence of more than one item cannot be cast to atomic type: size=" + atomized.size());
        }
        AtomicItem item = (AtomicItem) atomized.head();
        AtomicType targetAtomicType = resolveAtomicType(singleType.targetType());
        return XdmCoercion.castAs(item, targetAtomicType);
    }

    static Sequence evalCastable(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        Sequence seq = XPathEvaluator.eval(expr, ctx);
        Sequence atomized;
        try {
            atomized = XdmCoercion.atomize(seq);
        } catch (Exception e) {
            return BooleanValue.FALSE;
        }
        if (atomized.isEmpty()) {
            return BooleanValue.of(singleType.allowsEmpty());
        }
        if (atomized.size() > 1) {
            return BooleanValue.FALSE;
        }
        if (!(atomized.head() instanceof AtomicItem item)) {
            return BooleanValue.FALSE;
        }
        try {
            AtomicType targetAtomicType = resolveAtomicType(singleType.targetType());
            XdmCoercion.castAs(item, targetAtomicType);
            return BooleanValue.TRUE;
        } catch (Exception e) {
            return BooleanValue.FALSE;
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.SingleType;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Sequence;

final class XPathCastEvaluator {
    private XPathCastEvaluator() {}

    static AtomicType resolveAtomicType(String typeStr) {
        return TypeValidator.resolveCastAtomicType(typeStr);
    }

    static Sequence evalCast(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        Sequence seq = XPathEvaluator.eval(expr, ctx);
        Controller ctrl = ctx != null ? ctx.controller() : null;
        if (singleType.resolvedAtomicType() != null) {
            return TypeValidator.castToAtomicType(ctrl, seq, singleType.resolvedAtomicType(), singleType.allowsEmpty());
        }
        if (singleType.resolvedItemType() != null) {
            return TypeValidator.castToAtomicItemType(ctrl, seq, singleType.resolvedItemType(), singleType.allowsEmpty());
        }
        return TypeValidator.castAs(ctrl, seq, singleType.targetType(), singleType.allowsEmpty());
    }

    static Sequence evalCastable(XPathNode expr, SingleType singleType, DynamicContext ctx) {
        Sequence seq = XPathEvaluator.eval(expr, ctx);
        Controller ctrl = ctx != null ? ctx.controller() : null;
        if (singleType.resolvedAtomicType() != null) {
            return BooleanValue.of(TypeValidator.castableAsAtomicType(ctrl, seq, singleType.resolvedAtomicType(), singleType.allowsEmpty()));
        }
        if (singleType.resolvedItemType() != null) {
            return BooleanValue.of(TypeValidator.castableAsAtomicItemType(ctrl, seq, singleType.resolvedItemType(), singleType.allowsEmpty()));
        }
        return BooleanValue.of(TypeValidator.castableAs(ctrl, seq, singleType.targetType(), singleType.allowsEmpty()));
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.List;
import java.util.Map;

record AssertDeepEqAssertion(String expectedExpr) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (rawResult != null) {
            try {
                FlatNodeStore dummyStore = FlatNodeStore.builder().build();
                var ast = XPathParser.parse(expectedExpr);
                Sequence expectedSeq = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                Sequence eqRes = BuiltInFunctions.deepEqual(rawResult, expectedSeq);
                if (XdmCoercion.effectiveBooleanValue(eqRes)) {
                    return true;
                }
            } catch (Exception ignored) {}
        }
        String normActual = actualOutput != null ? actualOutput.replaceAll("\\s+", " ").trim() : "";
        String normExp = expectedExpr.replaceAll("\\s+", " ").replaceAll(",", " ").trim();
        return normActual.equals(normExp);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertDeepEq: " + expectedExpr;
    }
}

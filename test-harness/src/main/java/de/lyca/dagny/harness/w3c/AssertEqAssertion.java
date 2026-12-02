// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

/**
 * Evaluates W3C catalog {@code <assert-eq>} assertions via XPath {@code eq} (and {@code deep-equal} fallback).
 */
record AssertEqAssertion(String expectedExpr) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return matchesSuccess(actualOutput, null, Map.of(), List.of());
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        Sequence actual = rawResult != null ? rawResult : toDocumentSequence(actualOutput);
        if (actual == null) {
            return false;
        }
        try {
            FlatNodeStore dummy = FlatNodeStore.builder().build();
            var cmpAst = XPathParser.parse("$result eq (" + expectedExpr + ")");
            Sequence eqRes = XPathEvaluator.eval(cmpAst, dummy, -1, Map.of("result", actual));
            if (XdmCoercion.effectiveBooleanValue(eqRes)) {
                return true;
            }
        } catch (Exception ignored) {
        }
        try {
            FlatNodeStore dummy = FlatNodeStore.builder().build();
            Sequence expectedSeq = XPathEvaluator.eval(XPathParser.parse(expectedExpr), dummy, -1, Map.of());
            Sequence eqRes = BuiltInFunctions.deepEqual(actual, expectedSeq);
            if (XdmCoercion.effectiveBooleanValue(eqRes)) {
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static Sequence toDocumentSequence(String actualOutput) {
        if (actualOutput == null) {
            return null;
        }
        try {
            FlatNodeStore store = new XmlTreeLoader().load(new StringReader(actualOutput));
            return Sequence.of(NodeItem.of(store, store.getDocumentNode()));
        } catch (Exception ignored) {
            String clean = actualOutput.replaceFirst("^<\\?xml[^>]*\\?>\\s*", "");
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            b.startDocument();
            b.addText(clean);
            b.endDocument();
            FlatNodeStore store = b.build();
            return Sequence.of(NodeItem.of(store, store.getDocumentNode()));
        }
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertEq: " + expectedExpr;
    }
}

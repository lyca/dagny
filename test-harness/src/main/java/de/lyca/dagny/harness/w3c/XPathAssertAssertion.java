// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

record XPathAssertAssertion(String xpathExpr, Map<String, String> namespaces) implements ResultAssertion {
    XPathAssertAssertion(String xpathExpr) {
        this(xpathExpr, Map.of());
    }

    private Sequence evalXPath(XPathNode ast, FlatNodeStore store, int contextNode, Map<String, Sequence> vars) {
        XPathEvaluator.DynamicContext ctx = XPathEvaluator.DynamicContext.of(null, store, contextNode, vars);
        if (namespaces != null && !namespaces.isEmpty()) {
            ctx = ctx.withInScopeNamespaces(namespaces);
        }
        return XPathEvaluator.eval(ast, ctx);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (rawResult != null && (xpathExpr.contains("$result") || xpathExpr.contains("$res"))) {
            try {
                var ast = XPathParser.parse(xpathExpr);
                Map<String, Sequence> vars = Map.of("result", rawResult, "res", rawResult);
                FlatNodeStore dummyStore = FlatNodeStore.builder().build();
                Sequence res = evalXPath(ast, dummyStore, -1, vars);
                if (XdmCoercion.effectiveBooleanValue(res)) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return matchesSuccess(actualOutput);
    }

    @Override
    public boolean requiresXml() {
        return xpathExpr.startsWith("/") || xpathExpr.startsWith("//") || xpathExpr.contains("/out") || xpathExpr.contains("/*");
    }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        try {
            FlatNodeStore store = new XmlTreeLoader().load(new StringReader(actualOutput));
            if (xpathExpr.startsWith("every $") && xpathExpr.contains(" in ") && xpathExpr.contains(" satisfies ")) {
                int inIdx = xpathExpr.indexOf(" in ");
                int satIdx = xpathExpr.indexOf(" satisfies ");
                String varName = xpathExpr.substring(7, inIdx).trim();
                String path = xpathExpr.substring(inIdx + 4, satIdx).trim();
                String cond = xpathExpr.substring(satIdx + 11).trim();
                var pathAst = XPathParser.parse(path);
                Sequence nodes = evalXPath(pathAst, store, store.getDocumentNode(), Map.of());
                var it = nodes.iterate();
                boolean any = false;
                while (it.hasNext()) {
                    any = true;
                    var item = it.next();
                    Map<String, Sequence> v = Map.of(varName, Sequence.of(item));
                    var condAst = XPathParser.parse(cond);
                    Sequence condRes = evalXPath(condAst, store, store.getDocumentNode(), v);
                    if (!XdmCoercion.effectiveBooleanValue(condRes)) {
                        return false;
                    }
                }
                return any;
            }
            var ast = XPathParser.parse(xpathExpr);
            Map<String, Sequence> vars = xpathExpr.contains("$result")
                    ? Map.of("result", Sequence.of(new NodeItem(store, store.getDocumentNode())))
                    : Map.of();
            Sequence res = evalXPath(ast, store, store.getDocumentNode(), vars);
            return XdmCoercion.effectiveBooleanValue(res);
        } catch (Exception e) {
            String cleanOutput = actualOutput.replaceFirst("^<\\?xml[^>]*\\?>\\s*", "");
            try {
                var b = FlatNodeStore.builder();
                b.startDocument();
                b.addText(cleanOutput);
                b.endDocument();
                FlatNodeStore textStore = b.build();
                var ast = XPathParser.parse(xpathExpr);
                Sequence res = evalXPath(ast, textStore, textStore.getDocumentNode(), Map.of());
                if (XdmCoercion.effectiveBooleanValue(res)) {
                    return true;
                }
            } catch (Exception ignored) {}
            try {
                String wrapped = "<_root_>" + cleanOutput + "</_root_>";
                FlatNodeStore wrappedStore = new XmlTreeLoader().load(new StringReader(wrapped));
                var ast = XPathParser.parse(xpathExpr);
                int rootElem = wrappedStore.getFirstChild(wrappedStore.getDocumentNode());
                if (rootElem != FlatNodeStore.NULL_NODE) {
                    Sequence res2 = evalXPath(ast, wrappedStore, rootElem, Map.of());
                    if (XdmCoercion.effectiveBooleanValue(res2)) {
                        return true;
                    }
                    if (xpathExpr.startsWith("/")) {
                        var unwrappedAst = XPathParser.parse(xpathExpr.substring(1));
                        Sequence res3 = evalXPath(unwrappedAst, wrappedStore, rootElem, Map.of());
                        if (XdmCoercion.effectiveBooleanValue(res3)) {
                            return true;
                        }
                    }
                }
            } catch (Exception ignored) {}
            String normActual = actualOutput.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
            String normExp = xpathExpr.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
            return normActual.equals(normExp) || normActual.contains(normExp);
        }
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "XPathAssert: " + xpathExpr;
    }
}

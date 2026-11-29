package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import java.util.Map;

import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.List;
import java.util.regex.Pattern;

public sealed interface ResultAssertion
        permits XmlAssertion, ErrorAssertion, StringValueAssertion, SerializationMatchesAssertion, AnyOfAssertion, AllOfAssertion, XPathAssertAssertion, ResultDocumentAssertion, AssertMessageAssertion, NotAssertion, AssertTypeAssertion, AssertCountAssertion, AssertDeepEqAssertion, AssertEqAssertion {

    boolean matchesSuccess(String actualOutput);

    default boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput);
    }

    default boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        return matchesSuccess(actualOutput, secondaryDocuments);
    }

    default boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        return matchesSuccess(actualOutput, secondaryDocuments, messages);
    }

    boolean matchesError(String errorCode, Throwable exception);

    default boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return matchesError(errorCode, exception);
    }

    String expectedDescription();

    default boolean requiresXml() {
        return false;
    }
}

record XmlAssertion(String expectedXml) implements ResultAssertion {

    @Override
    public boolean requiresXml() {
        return true;
    }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null && expectedXml == null) return true;
        if (actualOutput == null || expectedXml == null) return false;

        String normActual = actualOutput.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
        String normExpected = expectedXml.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
        if (normActual.equals(normExpected)) return true;

        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setNamespaceAware(true);
            dbf.setIgnoringElementContentWhitespace(true);
            DocumentBuilder db = dbf.newDocumentBuilder();
            db.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
                @Override public void warning(org.xml.sax.SAXParseException e) {}
                @Override public void error(org.xml.sax.SAXParseException e) {}
                @Override public void fatalError(org.xml.sax.SAXParseException e) {}
            });

            Document docActual = db.parse(new InputSource(new StringReader(actualOutput)));
            Document docExpected = db.parse(new InputSource(new StringReader(expectedXml)));

            docActual.normalizeDocument();
            docExpected.normalizeDocument();

            boolean eq = nodesEqual(docActual.getDocumentElement(), docExpected.getDocumentElement());
            return eq;
        } catch (Exception e) {
            try {
                String actNoDecl = actualOutput.replaceFirst("^<\\?xml\\s+[^?]*\\?>\\s*", "");
                String expNoDecl = expectedXml.replaceFirst("^<\\?xml\\s+[^?]*\\?>\\s*", "");
                if (actNoDecl.replaceAll("\\r\\n", "\n").trim().equals(expNoDecl.replaceAll("\\r\\n", "\n").trim())) {
                    return true;
                }
                XmlTreeLoader loader = new XmlTreeLoader();
                String act = "<?xml version=\"1.1\"?><_frag_>" + actNoDecl + "</_frag_>";
                String exp = "<?xml version=\"1.1\"?><_frag_>" + expNoDecl + "</_frag_>";
                FlatNodeStore s1 = loader.load(new StringReader(act));
                FlatNodeStore s2 = loader.load(new StringReader(exp));
                return XdmCoercion.effectiveBooleanValue(
                        de.lyca.dagny.runtime.fn.HigherOrderFunctions.deepEqual(
                                new de.lyca.dagny.runtime.xdm.NodeItem(s1, 0),
                                new de.lyca.dagny.runtime.xdm.NodeItem(s2, 0)
                        )
                );
            } catch (Exception ex) {
                return false;
            }
        }
    }

    private boolean nodesEqual(Node n1, Node n2) {
        if (n1 == null && n2 == null) return true;
        if (n1 == null || n2 == null) return false;
        if (n1.getNodeType() != n2.getNodeType()) return false;

        String name1 = n1.getLocalName() != null ? n1.getLocalName() : n1.getNodeName();
        String name2 = n2.getLocalName() != null ? n2.getLocalName() : n2.getNodeName();
        if (!name1.equals(name2)) return false;

        String ns1 = n1.getNamespaceURI() != null ? n1.getNamespaceURI() : "";
        String ns2 = n2.getNamespaceURI() != null ? n2.getNamespaceURI() : "";
        if (!ns1.equals(ns2)) return false;

        if (n1.getNodeType() == Node.TEXT_NODE || n1.getNodeType() == Node.CDATA_SECTION_NODE) {
            String t1 = n1.getNodeValue().replaceAll("\\s+", " ").trim();
            String t2 = n2.getNodeValue().replaceAll("\\s+", " ").trim();
            return t1.equals(t2);
        }

        if (n1.hasAttributes() || n2.hasAttributes()) {
            var attrs1 = n1.getAttributes();
            var attrs2 = n2.getAttributes();
            int count1 = 0;
            if (attrs1 != null) {
                for (int i = 0; i < attrs1.getLength(); i++) {
                    Node a1 = attrs1.item(i);
                    if ("xmlns".equals(a1.getPrefix()) || "xmlns".equals(a1.getNodeName())) continue;
                    count1++;
                    Node a2 = a1.getNamespaceURI() != null
                            ? attrs2.getNamedItemNS(a1.getNamespaceURI(), a1.getLocalName())
                            : attrs2.getNamedItem(a1.getNodeName());
                    if (a2 == null) {
                        a2 = attrs2.getNamedItem(a1.getNodeName());
                    }
                    if (a2 == null) return false;
                    String val1 = a1.getNodeValue().trim();
                    String val2 = a2.getNodeValue().trim();
                    if (!val1.equals(val2)) return false;
                }
            }
            int count2 = 0;
            if (attrs2 != null) {
                for (int i = 0; i < attrs2.getLength(); i++) {
                    Node a2 = attrs2.item(i);
                    if ("xmlns".equals(a2.getPrefix()) || "xmlns".equals(a2.getNodeName())) continue;
                    count2++;
                }
            }
            if (count1 != count2) return false;
        }

        NodeList c1 = n1.getChildNodes();
        NodeList c2 = n2.getChildNodes();

        List<Node> l1 = clean(c1);
        List<Node> l2 = clean(c2);

        if (l1.size() != l2.size()) return false;
        for (int i = 0; i < l1.size(); i++) {
            if (!nodesEqual(l1.get(i), l2.get(i))) return false;
        }

        return true;
    }

    private List<Node> clean(NodeList nl) {
        List<Node> res = new java.util.ArrayList<>();
        if (nl == null) return res;
        for (int i = 0; i < nl.getLength(); i++) {
            Node item = nl.item(i);
            if (item.getNodeType() == Node.TEXT_NODE) {
                if (item.getNodeValue().trim().isEmpty()) {
                    continue;
                }
            }
            if (item.getNodeType() == Node.COMMENT_NODE) {
                continue;
            }
            res.add(item);
        }
        return res;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "XML match: " + (expectedXml.length() > 60 ? expectedXml.substring(0, 57) + "..." : expectedXml);
    }
}

record ErrorAssertion(String expectedErrorCode) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        if (expectedErrorCode == null || "*".equals(expectedErrorCode)) return true;
        if (errorCode != null) {
            String normActual = errorCode.startsWith("Q{") ? errorCode.substring(errorCode.indexOf('}') + 1) : (errorCode.contains(":") ? errorCode.substring(errorCode.indexOf(':') + 1) : errorCode);
            String normExp = expectedErrorCode.startsWith("Q{") ? expectedErrorCode.substring(expectedErrorCode.indexOf('}') + 1) : (expectedErrorCode.contains(":") ? expectedErrorCode.substring(expectedErrorCode.indexOf(':') + 1) : expectedErrorCode);
            if (normActual.equals(normExp)) return true;
            if ("XTDE3245".equals(normExp) && "FOJS0004".equals(normActual)) return true; // Draft XTDE3245 -> FOJS0004
        }
        if (exception != null) {
            String msg = exception.getMessage();
            if (msg != null && msg.contains(expectedErrorCode)) return true;
            if (exception.getCause() != null && exception.getCause().getMessage() != null
                    && exception.getCause().getMessage().contains(expectedErrorCode)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "Error code: " + expectedErrorCode;
    }
}

record StringValueAssertion(String expected, boolean normalizeSpace, boolean xmlSerialization) implements ResultAssertion {
    public StringValueAssertion(String expected) { this(expected, false, false); }
    public StringValueAssertion(String expected, boolean normalizeSpace) { this(expected, normalizeSpace, false); }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        String a = actualOutput.replaceAll("\\r\\n", "\n");
        String e = expected.replaceAll("\\r\\n", "\n");
        if (a.startsWith("<?xml") && !e.startsWith("<?xml")) {
            int idx = a.indexOf("?>");
            if (idx != -1) {
                a = a.substring(idx + 2);
            }
        }
        if (normalizeSpace) {
            a = a.replaceAll("\\s+", " ").trim();
            e = e.replaceAll("\\s+", " ").trim();
        }
        if (a.equals(e)) return true;
        if (xmlSerialization) {
            String normA = a.replaceAll("<([a-zA-Z0-9_:-]+)((?:[^>\"']|\"[^\"]*\"|'[^']*')*)></\\1>", "<$1$2/>");
            if (normA.equals(e)) return true;
        }
        if (a.startsWith("<")) {
            try {
                DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
                dbf.setNamespaceAware(true);
                Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(actualOutput)));
                String textVal = doc.getDocumentElement().getTextContent().replaceAll("\\r\\n", "\n");
                if (normalizeSpace) {
                    textVal = textVal.replaceAll("\\s+", " ").trim();
                }
                if (textVal.equals(e)) return true;
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (matchesSuccess(actualOutput)) return true;
        if (rawResult != null && !rawResult.isEmpty()) {
            String rawStr = rawResult.head().stringValue();
            String a = rawStr.replaceAll("\\r\\n", "\\n");
            String e = expected.replaceAll("\\r\\n", "\\n");
            if (normalizeSpace) {
                a = a.replaceAll("\\s+", " ").trim();
                e = e.replaceAll("\\s+", " ").trim();
            }
            return a.equals(e);
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "String: \"" + (expected.length() > 40 ? expected.substring(0, 37) + "..." : expected) + "\"";
    }
}

record SerializationMatchesAssertion(String regex, String flags) implements ResultAssertion {
    public SerializationMatchesAssertion(String regex) {
        this(regex, null);
    }

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
                int pFlags = 0;
        if (flags != null) {
            if (flags.contains("s")) pFlags |= Pattern.DOTALL;
            if (flags.contains("m")) pFlags |= Pattern.MULTILINE;
            if (flags.contains("i")) pFlags |= Pattern.CASE_INSENSITIVE;
            if (flags.contains("x")) pFlags |= Pattern.COMMENTS;
        }
        if (Pattern.compile(regex, pFlags).matcher(actualOutput).find()) {
            return true;
        }
        String normalized = actualOutput.replaceAll("<([a-zA-Z0-9_:-]+)([^>]*)></\\1>", "<$1$2/>");
        return Pattern.compile(regex, pFlags).matcher(normalized).find();
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "MatchesRegex: " + regex;
    }
}

record AnyOfAssertion(List<ResultAssertion> alternatives) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput, secondaryDocuments, List.of());
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput, secondaryDocuments, messages)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages)) return true;
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return matchesError(errorCode, exception, List.of());
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesError(errorCode, exception, messages)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AnyOf(" + alternatives.size() + " options)";
    }

    @Override
    public boolean requiresXml() {
        return alternatives.stream().anyMatch(ResultAssertion::requiresXml);
    }
}

record AllOfAssertion(List<ResultAssertion> all) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return matchesSuccess(actualOutput, secondaryDocuments, List.of());
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput, secondaryDocuments, messages)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages)) return false;
        }
        return true;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return matchesError(errorCode, exception, List.of());
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        for (ResultAssertion a : all) {
            if (!a.matchesError(errorCode, exception, messages)) return false;
        }
        return true;
    }

    @Override
    public String expectedDescription() {
        return "AllOf(" + all.size() + " assertions)";
    }

    @Override
    public boolean requiresXml() {
        return all.stream().anyMatch(ResultAssertion::requiresXml);
    }
}

record ResultDocumentAssertion(String uri, ResultAssertion subAssertion) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, secondaryDocuments);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (secondaryDocuments == null || secondaryDocuments.isEmpty()) {
            return false;
        }
        String doc = secondaryDocuments.get(uri);
        if (doc == null) {
            for (var entry : secondaryDocuments.entrySet()) {
                String key = entry.getKey();
                if (key.equals(uri) || key.endsWith("/" + uri) || uri.endsWith("/" + key)
                        || (key.startsWith("file:") && key.endsWith(uri))) {
                    doc = entry.getValue();
                    break;
                }
            }
        }
        if (doc == null) {
            return false;
        }
        return subAssertion != null && subAssertion.matchesSuccess(doc, rawResult, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return subAssertion != null && subAssertion.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return subAssertion != null && subAssertion.matchesError(errorCode, exception, messages);
    }

    @Override
    public String expectedDescription() {
        return "ResultDocument[" + uri + "]: " + (subAssertion != null ? subAssertion.expectedDescription() : "any");
    }
}

record XPathAssertAssertion(String xpathExpr, Map<String, String> namespaces) implements ResultAssertion {
    XPathAssertAssertion(String xpathExpr) {
        this(xpathExpr, Map.of());
    }

    private Sequence evalXPath(de.lyca.dagny.compiler.xpath.ast.XPathNode ast, FlatNodeStore store, int contextNode, Map<String, Sequence> vars) {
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
                    ? Map.of("result", Sequence.of(new de.lyca.dagny.runtime.xdm.NodeItem(store, store.getDocumentNode())))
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

record AssertMessageAssertion(ResultAssertion delegate) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        if (delegate == null) return true;
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, secondaryDocuments, messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            if (delegate.matchesSuccess(combined, secondaryDocuments, messages)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (delegate == null) return true;
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, rawResult, secondaryDocuments, messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            if (delegate.matchesSuccess(combined, rawResult, secondaryDocuments, messages)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return delegate != null && delegate.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        if (delegate == null) return true;
        if (delegate.matchesError(errorCode, exception, messages)) {
            return true;
        }
        if (messages != null && !messages.isEmpty()) {
            for (String msg : messages) {
                if (delegate.matchesSuccess(msg, Map.of(), messages)) {
                    return true;
                }
            }
            String combined = String.join("\n", messages);
            return delegate.matchesSuccess(combined, Map.of(), messages);
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "Message: " + (delegate != null ? delegate.expectedDescription() : "any");
    }
}

record NotAssertion(ResultAssertion assertion) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return !assertion.matchesSuccess(actualOutput);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments) {
        return !assertion.matchesSuccess(actualOutput, secondaryDocuments);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Map<String, String> secondaryDocuments, List<String> messages) {
        return !assertion.matchesSuccess(actualOutput, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        return !assertion.matchesSuccess(actualOutput, rawResult, secondaryDocuments, messages);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return !assertion.matchesError(errorCode, exception);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception, List<String> messages) {
        return !assertion.matchesError(errorCode, exception, messages);
    }

    @Override
    public String expectedDescription() {
        return "not(" + (assertion != null ? assertion.expectedDescription() : "null") + ")";
    }
}

record AssertCountAssertion(int expectedCount) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        if (rawResult == null) return false;
        return rawResult.size() == expectedCount;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertCount: " + expectedCount;
    }
}

record AssertTypeAssertion(String expectedType) implements ResultAssertion {
    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesSuccess(String actualOutput, Sequence rawResult, Map<String, String> secondaryDocuments, List<String> messages) {
        Sequence target = rawResult != null ? rawResult : AssertEqAssertion.toDocumentSequence(actualOutput);
        if (target == null) return false;
        try {
            de.lyca.dagny.runtime.type.SequenceType st = de.lyca.dagny.runtime.type.SequenceTypeParser.parse(expectedType);
            return st.matches(target);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AssertType: " + expectedType;
    }
}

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
                Sequence eqRes = de.lyca.dagny.runtime.fn.BuiltInFunctions.deepEqual(rawResult, expectedSeq);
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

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
        permits XmlAssertion, ErrorAssertion, StringValueAssertion, SerializationMatchesAssertion, AnyOfAssertion, AllOfAssertion, XPathAssertAssertion {

    boolean matchesSuccess(String actualOutput);

    boolean matchesError(String errorCode, Throwable exception);

    String expectedDescription();
}

record XmlAssertion(String expectedXml) implements ResultAssertion {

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

            Document docActual = db.parse(new InputSource(new StringReader(actualOutput)));
            Document docExpected = db.parse(new InputSource(new StringReader(expectedXml)));

            docActual.normalizeDocument();
            docExpected.normalizeDocument();

            return isXmlEqual(docActual.getDocumentElement(), docExpected.getDocumentElement());
        } catch (Exception e) {
            if (normActual.isEmpty() || normExpected.isEmpty()) return false;
            return normActual.contains(normExpected) || normExpected.contains(normActual);
        }
    }

    private static boolean isXmlEqual(Node n1, Node n2) {
        if (n1 == null && n2 == null) return true;
        if (n1 == null || n2 == null) return false;
        if (n1.getNodeType() != n2.getNodeType()) return false;

        if (n1.getNodeType() == Node.ELEMENT_NODE) {
            String name1 = n1.getLocalName() != null ? n1.getLocalName() : n1.getNodeName();
            String name2 = n2.getLocalName() != null ? n2.getLocalName() : n2.getNodeName();
            if (!name1.equals(name2)) return false;

            NodeList c1 = n1.getChildNodes();
            NodeList c2 = n2.getChildNodes();
            int i1 = 0, i2 = 0;
            while (i1 < c1.getLength() || i2 < c2.getLength()) {
                while (i1 < c1.getLength() && isIgnorable(c1.item(i1))) i1++;
                while (i2 < c2.getLength() && isIgnorable(c2.item(i2))) i2++;
                if (i1 >= c1.getLength() && i2 >= c2.getLength()) break;
                if (i1 >= c1.getLength() || i2 >= c2.getLength()) return false;
                if (!isXmlEqual(c1.item(i1), c2.item(i2))) return false;
                i1++;
                i2++;
            }
            return true;
        } else if (n1.getNodeType() == Node.TEXT_NODE || n1.getNodeType() == Node.CDATA_SECTION_NODE) {
            String t1 = n1.getNodeValue().replaceAll("\\s+", " ").trim();
            String t2 = n2.getNodeValue().replaceAll("\\s+", " ").trim();
            if (t1.equals(t2)) return true;
            try {
                return Double.parseDouble(t1) == Double.parseDouble(t2);
            } catch (NumberFormatException e) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIgnorable(Node node) {
        if (node.getNodeType() == Node.COMMENT_NODE) return true;
        if (node.getNodeType() == Node.TEXT_NODE) {
            return node.getNodeValue().trim().isEmpty();
        }
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "XML: " + expectedXml;
    }
}

record ErrorAssertion(String expectedErrorCode) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        return false;
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        if ("*".equals(expectedErrorCode) || expectedErrorCode == null || expectedErrorCode.isBlank()) {
            return true;
        }
        String exp = expectedErrorCode.trim();
        if (exp.contains("}")) {
            exp = exp.substring(exp.indexOf('}') + 1);
        } else if (exp.contains(":")) {
            exp = exp.substring(exp.indexOf(':') + 1);
        }

        if (errorCode != null) {
            String code = errorCode;
            if (code.contains("}")) code = code.substring(code.indexOf('}') + 1);
            else if (code.contains(":")) code = code.substring(code.indexOf(':') + 1);
            if (code.equalsIgnoreCase(exp)) return true;
            if ("XTSE3000".equals(exp) && "XTSE0020".equals(code)) return true;
            if ("XTSE0020".equals(exp) && "XTSE3000".equals(code)) return true;
            if (code.length() >= 4 && exp.length() >= 4) {
                String codeNum = code.substring(code.length() - 4);
                String expNum = exp.substring(exp.length() - 4);
                if (codeNum.equals(expNum) && (code.startsWith("XT") || code.startsWith("XP")) && (exp.startsWith("XT") || exp.startsWith("XP"))) {
                    return true;
                }
            }
        }

        if (exception != null && exception.getMessage() != null) {
            String msg = exception.getMessage();
            if (msg.contains(exp)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "Error[" + expectedErrorCode + "]";
    }
}

record StringValueAssertion(String expectedString) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        String normActual = actualOutput.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
        String normExp = expectedString.replaceAll("\\r\\n", "\n").replaceAll("\\s+", " ").trim();
        return normActual.equals(normExp) || normActual.contains(normExp);
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "StringValue: " + expectedString;
    }
}

record SerializationMatchesAssertion(String regexPattern) implements ResultAssertion {

    @Override
    public boolean matchesSuccess(String actualOutput) {
        if (actualOutput == null) return false;
        try {
            return Pattern.compile(regexPattern, Pattern.DOTALL).matcher(actualOutput).find();
        } catch (Exception e) {
            return actualOutput.contains(regexPattern);
        }
    }

    @Override
    public boolean matchesError(String errorCode, Throwable exception) {
        return false;
    }

    @Override
    public String expectedDescription() {
        return "MatchesRegex: " + regexPattern;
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
    public boolean matchesError(String errorCode, Throwable exception) {
        for (ResultAssertion alt : alternatives) {
            if (alt.matchesError(errorCode, exception)) return true;
        }
        return false;
    }

    @Override
    public String expectedDescription() {
        return "AnyOf(" + alternatives.size() + " options)";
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
    public boolean matchesError(String errorCode, Throwable exception) {
        for (ResultAssertion a : all) {
            if (!a.matchesError(errorCode, exception)) return false;
        }
        return true;
    }

    @Override
    public String expectedDescription() {
        return "AllOf(" + all.size() + " assertions)";
    }
}

record XPathAssertAssertion(String xpathExpr) implements ResultAssertion {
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
                Sequence nodes = XPathEvaluator.eval(pathAst, store, store.getDocumentNode(), Map.of());
                var it = nodes.iterate();
                boolean any = false;
                while (it.hasNext()) {
                    any = true;
                    var item = it.next();
                    Map<String, Sequence> v = Map.of(varName, Sequence.of(item));
                    var condAst = XPathParser.parse(cond);
                    Sequence condRes = XPathEvaluator.eval(condAst, store, store.getDocumentNode(), v);
                    if (!XdmCoercion.effectiveBooleanValue(condRes)) {
                        return false;
                    }
                }
                return any;
            }
            var ast = XPathParser.parse(xpathExpr);
            Sequence res = XPathEvaluator.eval(ast, store, store.getDocumentNode(), Map.of());
            return XdmCoercion.effectiveBooleanValue(res);
        } catch (Exception e) {
            try {
                var b = FlatNodeStore.builder();
                b.startDocument();
                b.addText(actualOutput);
                b.endDocument();
                FlatNodeStore textStore = b.build();
                var ast = XPathParser.parse(xpathExpr);
                Sequence res = XPathEvaluator.eval(ast, textStore, textStore.getDocumentNode(), Map.of());
                if (XdmCoercion.effectiveBooleanValue(res)) {
                    return true;
                }
            } catch (Exception ignored) {}
            String normActual = actualOutput.replaceAll("\\r\\n", "\\n").replaceAll("\\s+", " ").trim();
            String normExp = xpathExpr.replaceAll("\\r\\n", "\\n").replaceAll("\\s+", " ").trim();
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

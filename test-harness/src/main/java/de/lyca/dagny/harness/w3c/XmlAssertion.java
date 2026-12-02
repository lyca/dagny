// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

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

            return nodesEqual(docActual.getDocumentElement(), docExpected.getDocumentElement());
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
        List<Node> res = new ArrayList<>();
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

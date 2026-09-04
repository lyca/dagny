package de.lyca.dagny.harness.w3c;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/**
 * Loads test cases from an XML-based test catalog.
 */
public final class W3cCatalogLoader {

    public List<W3cTestCase> load(Reader reader) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(new InputSource(reader));

        List<W3cTestCase> cases = new ArrayList<>();
        NodeList testCaseNodes = doc.getElementsByTagName("test-case");

        for (int i = 0; i < testCaseNodes.getLength(); i++) {
            Element tcElem = (Element) testCaseNodes.item(i);
            String id = tcElem.getAttribute("id");

            String desc = getChildText(tcElem, "description");
            String stylesheet = getChildText(tcElem, "stylesheet");
            String input = getChildText(tcElem, "input");
            String result = getChildText(tcElem, "result");

            cases.add(new W3cTestCase(id, desc, stylesheet, input, result));
        }

        return cases;
    }

    private String getChildText(Element parent, String childName) {
        NodeList list = parent.getElementsByTagName(childName);
        if (list.getLength() > 0) {
            return list.item(0).getTextContent().trim();
        }
        return "";
    }
}

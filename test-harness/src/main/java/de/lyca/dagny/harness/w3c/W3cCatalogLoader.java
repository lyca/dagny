package de.lyca.dagny.harness.w3c;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Reader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads test cases from an XML-based test catalog or official W3C test-set files.
 */
public final class W3cCatalogLoader {

    public List<W3cTestCase> load(Reader reader) throws Exception {
        return parseDocument(parseXml(reader), null);
    }

    public List<W3cTestCase> load(File testSetFile) throws Exception {
        try (InputStream is = new BufferedInputStream(new FileInputStream(testSetFile))) {
            return parseDocument(parseXml(is), testSetFile.getParentFile());
        }
    }

    private Document parseXml(Reader reader) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new InputSource(reader));
    }

    private Document parseXml(InputStream is) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(is);
    }

    private List<W3cTestCase> parseDocument(Document doc, File baseDir) throws Exception {
        List<W3cTestCase> cases = new ArrayList<>();

        // Map environments
        Map<String, String> environments = new HashMap<>();
        NodeList envNodes = doc.getElementsByTagName("environment");
        for (int i = 0; i < envNodes.getLength(); i++) {
            Element envElem = (Element) envNodes.item(i);
            String name = envElem.getAttribute("name");
            if (!name.isEmpty()) {
                String content = extractSourceContent(envElem, baseDir);
                if (content != null) {
                    environments.put(name, content);
                }
            }
        }

        NodeList testCaseNodes = doc.getElementsByTagName("test-case");
        for (int i = 0; i < testCaseNodes.getLength(); i++) {
            Element tcElem = (Element) testCaseNodes.item(i);
            String id = tcElem.getAttribute("name");
            if (id.isEmpty()) {
                id = tcElem.getAttribute("id");
            }

            String desc = getChildText(tcElem, "description");

            // Extract stylesheet
            String stylesheet = extractStylesheet(tcElem, baseDir);

            // Extract input source
            String input = extractInput(tcElem, environments, baseDir);

            // Extract expected result
            String result = extractResult(tcElem, baseDir);

            if (!stylesheet.isBlank() && !input.isBlank()) {
                cases.add(new W3cTestCase(id, desc, stylesheet, input, result));
            }
        }

        return cases;
    }

    private String extractSourceContent(Element parent, File baseDir) {
        NodeList sources = parent.getElementsByTagName("source");
        if (sources.getLength() == 0) return null;
        Element src = (Element) sources.item(0);

        String fileAttr = src.getAttribute("file");
        if (!fileAttr.isEmpty() && baseDir != null) {
            File f = new File(baseDir, fileAttr);
            if (f.exists()) {
                try {
                    return Files.readString(f.toPath());
                } catch (Exception ignored) {}
            }
        }

        NodeList contents = src.getElementsByTagName("content");
        if (contents.getLength() > 0) {
            return contents.item(0).getTextContent().trim();
        }
        return null;
    }

    private String extractStylesheet(Element tcElem, File baseDir) {
        NodeList stylesheets = tcElem.getElementsByTagName("stylesheet");
        if (stylesheets.getLength() > 0) {
            Element sheetElem = (Element) stylesheets.item(0);
            String fileAttr = sheetElem.getAttribute("file");
            if (!fileAttr.isEmpty() && baseDir != null) {
                File f = new File(baseDir, fileAttr);
                if (f.exists()) {
                    try {
                        return Files.readString(f.toPath());
                    } catch (Exception ignored) {}
                }
            }
            String content = sheetElem.getTextContent().trim();
            if (!content.isEmpty()) return content;
        }
        return "";
    }

    private String extractInput(Element tcElem, Map<String, String> environments, File baseDir) {
        // Direct child input (legacy)
        String directInput = getChildText(tcElem, "input");
        if (!directInput.isEmpty()) return directInput;

        // Inline environment
        String inlineContent = extractSourceContent(tcElem, baseDir);
        if (inlineContent != null) return inlineContent;

        // Referenced environment
        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && environments.containsKey(ref)) {
                return environments.get(ref);
            }
        }

        return "";
    }

    private String extractResult(Element tcElem, File baseDir) {
        // Legacy direct result
        String directResult = getChildText(tcElem, "result");
        if (!directResult.isEmpty()) return directResult;

        NodeList results = tcElem.getElementsByTagName("result");
        if (results.getLength() > 0) {
            Element resElem = (Element) results.item(0);
            NodeList asserts = resElem.getElementsByTagName("assert-xml");
            if (asserts.getLength() > 0) {
                Element assertElem = (Element) asserts.item(0);
                String fileAttr = assertElem.getAttribute("file");
                if (!fileAttr.isEmpty() && baseDir != null) {
                    File f = new File(baseDir, fileAttr);
                    if (f.exists()) {
                        try {
                            return Files.readString(f.toPath());
                        } catch (Exception ignored) {}
                    }
                }
                return assertElem.getTextContent().trim();
            }
        }
        return "";
    }

    private String getChildText(Element parent, String childName) {
        NodeList list = parent.getElementsByTagName(childName);
        if (list.getLength() > 0) {
            return list.item(0).getTextContent().trim();
        }
        return "";
    }
}

package de.lyca.dagny.harness.w3c;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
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
        Map<String, String> environmentStylesheets = new HashMap<>();
        Map<String, String> environmentStylesheetSystemIds = new HashMap<>();
        Map<String, String> environmentSourceSystemIds = new HashMap<>();
        NodeList envNodes = doc.getElementsByTagName("environment");
        for (int i = 0; i < envNodes.getLength(); i++) {
            Element envElem = (Element) envNodes.item(i);
            String name = envElem.getAttribute("name");
            if (!name.isEmpty()) {
                String content = extractSourceContent(envElem, baseDir);
                if (content != null) {
                    environments.put(name, content);
                }
                String srcSysId = extractSourceSystemId(envElem, baseDir);
                if (srcSysId != null) {
                    environmentSourceSystemIds.put(name, srcSysId);
                }
                String sheet = extractStylesheet(envElem, Map.of(), baseDir);
                if (sheet != null && !sheet.isEmpty()) {
                    environmentStylesheets.put(name, sheet);
                }
                String sysId = extractStylesheetSystemId(envElem, Map.of(), baseDir);
                if (sysId != null && !sysId.isEmpty()) {
                    environmentStylesheetSystemIds.put(name, sysId);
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

            NodeList specNodes = tcElem.getElementsByTagName("spec");
            boolean specSupported = true;
            for (int s = 0; s < specNodes.getLength(); s++) {
                String specVal = ((Element) specNodes.item(s)).getAttribute("value").trim();
                if ("XSLT10".equals(specVal) || "XSLT20".equals(specVal) || "XSLT10 XSLT20".equals(specVal)) {
                    specSupported = false;
                    break;
                }
            }
            if (!specSupported) continue;

            NodeList featNodes = tcElem.getElementsByTagName("feature");
            boolean featSupported = true;
            for (int f = 0; f < featNodes.getLength(); f++) {
                Element fe = (Element) featNodes.item(f);
                String featVal = fe.getAttribute("value").trim();
                String sat = fe.getAttribute("satisfied");
                boolean satisfied = !"false".equals(sat);
                if (satisfied) {
                    if ("schema_aware".equals(featVal) || "streaming".equals(featVal) || "streaming-fallback".equals(featVal)) {
                        featSupported = false;
                        break;
                    }
                }
            }
            if (!featSupported) continue;

            String desc = getChildText(tcElem, "description");

            // Extract stylesheet
            String stylesheet = extractStylesheet(tcElem, environmentStylesheets, baseDir);

            // Extract input source
            String input = extractInput(tcElem, environments, baseDir);
            String inputSystemId = extractInputSystemId(tcElem, environmentSourceSystemIds, baseDir);

            // Extract expected result assertion
            ResultAssertion assertion = extractResultAssertion(tcElem, baseDir);

            String initialTemplate = null;
            NodeList inits = tcElem.getElementsByTagName("initial-template");
            if (inits.getLength() > 0) {
                Element initElem = (Element) inits.item(0);
                initialTemplate = initElem.getAttribute("name");
                if (initialTemplate.isEmpty()) {
                    initialTemplate = null;
                } else {
                    int colon = initialTemplate.indexOf(':');
                    if (colon > 0 && !initialTemplate.startsWith("Q{")) {
                        String prefix = initialTemplate.substring(0, colon);
                        String uri = initElem.lookupNamespaceURI(prefix);
                        if (uri != null) {
                            initialTemplate = "Q{" + uri + "}" + initialTemplate.substring(colon + 1);
                        }
                    }
                }
            }
            if ((input == null || input.isBlank()) && initialTemplate == null) {
                input = "<dummy/>";
            }
            String initialMode = null;
            NodeList initModes = tcElem.getElementsByTagName("initial-mode");
            if (initModes.getLength() > 0) {
                initialMode = ((Element) initModes.item(0)).getAttribute("name");
                if (initialMode.isEmpty()) initialMode = null;
            }
            Map<String, String> staticParams = new HashMap<>();
            Map<String, String> dynamicParams = new HashMap<>();
            NodeList paramNodes = tcElem.getElementsByTagName("param");
            for (int p = 0; p < paramNodes.getLength(); p++) {
                Element pElem = (Element) paramNodes.item(p);
                String pName = pElem.getAttribute("name");
                String pSelect = pElem.getAttribute("select");
                String pStatic = pElem.getAttribute("static");
                if ("yes".equals(pStatic) || "true".equals(pStatic) || "1".equals(pStatic)) {
                    staticParams.put(pName, pSelect);
                } else {
                    dynamicParams.put(pName, pSelect);
                }
            }

            String stylesheetSystemId = extractStylesheetSystemId(tcElem, environmentStylesheetSystemIds, baseDir);
            if (!stylesheet.isBlank()) {
                cases.add(new W3cTestCase(id, desc, stylesheet, input,
                        assertion != null ? assertion.expectedDescription() : "", assertion,
                        initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId));
            }
        }

        return cases;
    }

    private String extractSourceSystemId(Element parent, File baseDir) {
        NodeList sources = parent.getElementsByTagName("source");
        if (sources.getLength() == 0) return null;
        Element src = (Element) sources.item(0);

        String fileAttr = src.getAttribute("file");
        if (!fileAttr.isEmpty() && baseDir != null) {
            File f = new File(baseDir, fileAttr);
            if (f.exists()) {
                return f.toURI().toASCIIString();
            }
        }
        return null;
    }

    private String extractInputSystemId(Element tcElem, Map<String, String> environmentSourceSystemIds, File baseDir) {
        String inlineSysId = extractSourceSystemId(tcElem, baseDir);
        if (inlineSysId != null) return inlineSysId;

        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && environmentSourceSystemIds.containsKey(ref)) {
                return environmentSourceSystemIds.get(ref);
            }
        }
        return null;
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

    private String extractStylesheetSystemId(Element tcElem, Map<String, String> envSystemIds, File baseDir) {
        NodeList stylesheets = tcElem.getElementsByTagName("stylesheet");
        if (stylesheets.getLength() == 0) {
            stylesheets = tcElem.getElementsByTagName("package");
            for (int i = 0; i < stylesheets.getLength(); i++) {
                Element el = (Element) stylesheets.item(i);
                if ("principal".equals(el.getAttribute("role"))) {
                    stylesheets = createSingleNodeList(el);
                    break;
                }
            }
        }
        if (stylesheets.getLength() > 0) {
            Element sheetElem = (Element) stylesheets.item(0);
            String fileAttr = sheetElem.getAttribute("file");
            if (!fileAttr.isEmpty() && baseDir != null) {
                File f = new File(baseDir, fileAttr);
                if (f.exists()) {
                    return f.toURI().toASCIIString();
                }
            }
        }
        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && envSystemIds.containsKey(ref)) {
                return envSystemIds.get(ref);
            }
        }
        return null;
    }

    private String extractStylesheet(Element tcElem, Map<String, String> envStylesheets, File baseDir) {
        NodeList stylesheets = tcElem.getElementsByTagName("stylesheet");
        if (stylesheets.getLength() == 0) {
            stylesheets = tcElem.getElementsByTagName("package");
            for (int i = 0; i < stylesheets.getLength(); i++) {
                Element el = (Element) stylesheets.item(i);
                if ("principal".equals(el.getAttribute("role"))) {
                    stylesheets = createSingleNodeList(el);
                    break;
                }
            }
        }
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
        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && envStylesheets.containsKey(ref)) {
                return envStylesheets.get(ref);
            }
        }
        return "";
    }

    private NodeList createSingleNodeList(Element el) {
        return new NodeList() {
            @Override public Node item(int index) { return index == 0 ? el : null; }
            @Override public int getLength() { return 1; }
        };
    }

    private String unused(Element tcElem, File baseDir) {
        NodeList stylesheets = tcElem.getElementsByTagName("stylesheet");
        if (stylesheets.getLength() == 0) {
            stylesheets = tcElem.getElementsByTagName("package");
        }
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

    private ResultAssertion extractResultAssertion(Element tcElem, File baseDir) {
        NodeList results = tcElem.getElementsByTagName("result");
        if (results.getLength() > 0) {
            Element resElem = (Element) results.item(0);
            return parseAssertionNode(resElem, baseDir);
        }
        String directResult = getChildText(tcElem, "result");
        if (!directResult.isEmpty()) {
            return new XmlAssertion(directResult);
        }
        return null;
    }

    private ResultAssertion parseAssertionNode(Element parent, File baseDir) {
        List<ResultAssertion> children = new ArrayList<>();
        NodeList nl = parent.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            if (nl.item(i).getNodeType() == Node.ELEMENT_NODE) {
                Element elem = (Element) nl.item(i);
                String tag = elem.getLocalName() != null ? elem.getLocalName() : elem.getNodeName();
                if (tag.contains(":")) tag = tag.substring(tag.indexOf(':') + 1);

                switch (tag) {
                    case "assert-xml" -> {
                        String fileAttr = elem.getAttribute("file");
                        if (!fileAttr.isEmpty() && baseDir != null) {
                            File f = new File(baseDir, fileAttr);
                            if (f.exists()) {
                                try {
                                    children.add(new XmlAssertion(Files.readString(f.toPath())));
                                } catch (Exception ignored) {}
                            }
                        } else {
                            children.add(new XmlAssertion(elem.getTextContent().trim()));
                        }
                    }
                    case "error", "assert-error" -> {
                        String code = elem.getAttribute("code");
                        children.add(new ErrorAssertion(code.isEmpty() ? "*" : code));
                    }
                    case "assert-string-value" -> {
                        children.add(new StringValueAssertion(elem.getTextContent().trim()));
                    }
                    case "assert-serialization" -> {
                        String fileAttr = elem.getAttribute("file");
                        if (!fileAttr.isEmpty() && baseDir != null) {
                            File f = new File(baseDir, fileAttr);
                            if (f.exists()) {
                                try {
                                    children.add(new StringValueAssertion(Files.readString(f.toPath())));
                                } catch (Exception ignored) {}
                            }
                        } else {
                            children.add(new StringValueAssertion(elem.getTextContent().trim()));
                        }
                    }
                    case "serialization-matches" -> {
                        children.add(new SerializationMatchesAssertion(elem.getTextContent().trim()));
                    }
                    case "any-of" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir);
                        if (sub instanceof AnyOfAssertion ao) children.addAll(ao.alternatives());
                        else if (sub != null) children.add(sub);
                    }
                    case "all-of" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir);
                        if (sub instanceof AllOfAssertion ao) children.addAll(ao.all());
                        else if (sub != null) children.add(sub);
                    }
                    case "assert" -> {
                        children.add(new XPathAssertAssertion(elem.getTextContent().trim()));
                    }
                    default -> {}
                }
            }
        }
        if (children.isEmpty()) {
            String text = parent.getTextContent().trim();
            if (!text.isEmpty()) {
                return new XmlAssertion(text);
            }
            return null;
        }
        if (children.size() == 1) return children.get(0);
        String tag = parent.getLocalName() != null ? parent.getLocalName() : parent.getNodeName();
        if (tag.contains(":")) tag = tag.substring(tag.indexOf(':') + 1);
        if ("all-of".equals(tag)) {
            return new AllOfAssertion(children);
        }
        return new AnyOfAssertion(children);
    }

    private String getChildText(Element parent, String childName) {
        NodeList list = parent.getElementsByTagName(childName);
        if (list.getLength() > 0) {
            return list.item(0).getTextContent().trim();
        }
        return "";
    }
}

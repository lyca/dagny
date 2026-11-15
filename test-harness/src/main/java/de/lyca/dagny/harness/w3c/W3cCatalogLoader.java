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
import java.util.Set;
import java.util.HashSet;

/**
 * Loads test cases from an XML-based test catalog or official W3C test-set files.
 */
public final class W3cCatalogLoader {

    public List<W3cTestCase> load(Reader reader) throws Exception {
        return parseDocument(parseXml(reader), null, null);
    }

    public List<W3cTestCase> load(File testSetFile) throws Exception {
        try (InputStream is = new BufferedInputStream(new FileInputStream(testSetFile))) {
            return parseDocument(parseXml(is), testSetFile.getParentFile(), testSetFile);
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

    private Map<String, List<String>> extractCollections(Element parent, File baseDir, Map<String, Map<String, List<String>>> envCollections) {
        Map<String, List<String>> result = new HashMap<>();
        NodeList envRefs = parent.getElementsByTagName("environment");
        for (int i = 0; i < envRefs.getLength(); i++) {
            Element refEl = (Element) envRefs.item(i);
            String ref = refEl.getAttribute("ref");
            if (envCollections != null && envCollections.containsKey(ref)) {
                result.putAll(envCollections.get(ref));
            }
        }
        NodeList collNodes = parent.getElementsByTagName("collection");
        for (int i = 0; i < collNodes.getLength(); i++) {
            Element cEl = (Element) collNodes.item(i);
            String uri = cEl.getAttribute("uri");
            List<String> docUris = new ArrayList<>();
            NodeList srcNodes = cEl.getElementsByTagName("source");
            if (srcNodes.getLength() > 0) {
                for (int s = 0; s < srcNodes.getLength(); s++) {
                    Element sEl = (Element) srcNodes.item(s);
                    String file = sEl.getAttribute("file");
                    if (!file.isEmpty()) {
                        docUris.add(new File(baseDir, file).toURI().toString());
                    }
                }
            } else {
                NodeList parentSrcNodes = parent.getElementsByTagName("source");
                for (int s = 0; s < parentSrcNodes.getLength(); s++) {
                    Element sEl = (Element) parentSrcNodes.item(s);
                    if (sEl.getParentNode() == parent) {
                        String file = sEl.getAttribute("file");
                        if (!file.isEmpty()) {
                            docUris.add(new File(baseDir, file).toURI().toString());
                        }
                    }
                }
            }
            result.put(uri, docUris);
            if (!uri.isEmpty() && !uri.startsWith("file:") && !uri.startsWith("http:") && !uri.startsWith("https:")) {
                result.put(new File(baseDir, uri).toURI().toString(), docUris);
            }
        }
        return result;
    }

    private record SourceRef(File file, String content, String systemId, String select) {}
    private record StylesheetRef(File file, String content, String systemId) {}

    private List<W3cTestCase> parseDocument(Document doc, File baseDir, File testSetFile) throws Exception {
        List<W3cTestCase> cases = new ArrayList<>();
        Map<File, String> fileStringCache = new HashMap<>();

        // Map environments
        Map<String, SourceRef> envSources = new HashMap<>();
        Map<String, StylesheetRef> envStylesheets = new HashMap<>();
        Map<String, List<SecondaryPackageRef>> envPackages = new HashMap<>();
        Map<String, Map<String, List<String>>> envCollections = new HashMap<>();
        Set<String> schemaEnvironments = new HashSet<>();
        NodeList envNodes = doc.getElementsByTagName("environment");
        for (int i = 0; i < envNodes.getLength(); i++) {
            Element envElem = (Element) envNodes.item(i);
            String name = envElem.getAttribute("name");
            if (!name.isEmpty()) {
                if (envElem.getElementsByTagName("schema").getLength() > 0) {
                    schemaEnvironments.add(name);
                }
                NodeList envFeats = envElem.getElementsByTagName("feature");
                for (int f = 0; f < envFeats.getLength(); f++) {
                    Element fe = (Element) envFeats.item(f);
                    if ("schema_aware".equals(fe.getAttribute("value").trim()) && !"false".equals(fe.getAttribute("satisfied"))) {
                        schemaEnvironments.add(name);
                        break;
                    }
                }
                SourceRef srcRef = extractSourceRef(envElem, baseDir, testSetFile);
                if (srcRef != null) {
                    envSources.put(name, srcRef);
                }
                StylesheetRef sheetRef = extractStylesheetRef(envElem, Map.of(), baseDir, testSetFile);
                if (sheetRef != null) {
                    envStylesheets.put(name, sheetRef);
                }
                List<SecondaryPackageRef> pList = extractSecondaryPackages(envElem, baseDir);
                if (!pList.isEmpty()) {
                    envPackages.put(name, pList);
                }
                Map<String, List<String>> cols = extractCollections(envElem, baseDir, null);
                if (!cols.isEmpty()) {
                    envCollections.put(name, cols);
                }
            }
        }

        boolean testSetSpecSupported = true;
        Element rootEl = doc.getDocumentElement();
        if (rootEl != null) {
            NodeList rootChildren = rootEl.getChildNodes();
            for (int rc = 0; rc < rootChildren.getLength(); rc++) {
                if (rootChildren.item(rc) instanceof Element depEl && "dependencies".equals(depEl.getLocalName())) {
                    NodeList rootSpecs = depEl.getElementsByTagName("spec");
                    for (int s = 0; s < rootSpecs.getLength(); s++) {
                        String specVal = ((Element) rootSpecs.item(s)).getAttribute("value").trim();
                        if ("XSLT10".equals(specVal) || "XSLT20".equals(specVal) || "XSLT10 XSLT20".equals(specVal)) {
                            testSetSpecSupported = false;
                            break;
                        }
                    }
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
            boolean specSupported = testSetSpecSupported;
            if (specNodes.getLength() > 0) {
                specSupported = true;
                for (int s = 0; s < specNodes.getLength(); s++) {
                    String specVal = ((Element) specNodes.item(s)).getAttribute("value").trim();
                    if ("XSLT10".equals(specVal) || "XSLT20".equals(specVal) || "XSLT10 XSLT20".equals(specVal)) {
                        specSupported = false;
                        break;
                    }
                }
            }
            if (!specSupported) continue;

            NodeList featNodes = tcElem.getElementsByTagName("feature");
            boolean featSupported = true;
            boolean dynamicEvaluationEnabled = true;
            for (int f = 0; f < featNodes.getLength(); f++) {
                Element fe = (Element) featNodes.item(f);
                String featVal = fe.getAttribute("value").trim();
                String sat = fe.getAttribute("satisfied");
                boolean satisfied = !"false".equals(sat);
                if (satisfied) {
                    if ("schema_aware".equals(featVal)) {
                        featSupported = false;
                        break;
                    }
                } else {
                    if ("dynamic_evaluation".equals(featVal)) {
                        dynamicEvaluationEnabled = false;
                    } else if ("XSD_1.1".equals(featVal) || "disabling_output_escaping".equals(featVal) || "XPath_3.1".equals(featVal)) {
                        featSupported = false;
                        break;
                    }
                }
            }
            if (!featSupported) continue;

            boolean hasSchema = tcElem.getElementsByTagName("schema").getLength() > 0;
            if (!hasSchema) {
                NodeList envRefs = tcElem.getElementsByTagName("environment");
                for (int e = 0; e < envRefs.getLength(); e++) {
                    String ref = ((Element) envRefs.item(e)).getAttribute("ref");
                    if (schemaEnvironments.contains(ref)) {
                        hasSchema = true;
                        break;
                    }
                }
            }
            if (hasSchema) {
                boolean targetsNonSchemaAware = false;
                for (int f = 0; f < featNodes.getLength(); f++) {
                    Element fe = (Element) featNodes.item(f);
                    if ("schema_aware".equals(fe.getAttribute("value").trim()) && "false".equals(fe.getAttribute("satisfied"))) {
                        targetsNonSchemaAware = true;
                        break;
                    }
                }
                if (!targetsNonSchemaAware) {
                    NodeList errorNodes = tcElem.getElementsByTagName("error");
                    for (int err = 0; err < errorNodes.getLength(); err++) {
                        String code = ((Element) errorNodes.item(err)).getAttribute("code");
                        if ("XTSE1650".equals(code) || "XTSE1660".equals(code)) {
                            targetsNonSchemaAware = true;
                            break;
                        }
                    }
                }
                if (!targetsNonSchemaAware) {
                    continue;
                }
            }

            if (tcElem.getElementsByTagName("combinations_for_numbering").getLength() > 0) {
                continue;
            }

            NodeList pvrNodes = tcElem.getElementsByTagName("package_version_resolution");
            boolean pvrSupported = true;
            for (int p = 0; p < pvrNodes.getLength(); p++) {
                Element pe = (Element) pvrNodes.item(p);
                String val = pe.getAttribute("value");
                String sat = pe.getAttribute("satisfied");
                boolean satisfied = !"false".equals(sat);
                if (satisfied && val != null && !val.isEmpty() && !"highest_version".equals(val) && !"unspecified".equals(val)) {
                    pvrSupported = false;
                    break;
                }
                if (!satisfied && "highest_version".equals(val)) {
                    pvrSupported = false;
                    break;
                }
            }
            if (!pvrSupported) continue;

            NodeList ycvNodes = tcElem.getElementsByTagName("year_component_values");
            boolean ycvSupported = true;
            for (int y = 0; y < ycvNodes.getLength(); y++) {
                Element ye = (Element) ycvNodes.item(y);
                String sat = ye.getAttribute("satisfied");
                if ("false".equals(sat)) {
                    ycvSupported = false;
                    break;
                }
            }
            if (!ycvSupported) continue;

            NodeList idfNodes = tcElem.getElementsByTagName("ignore_doc_failure");
            boolean idfSupported = true;
            for (int d = 0; d < idfNodes.getLength(); d++) {
                Element ie = (Element) idfNodes.item(d);
                String sat = ie.getAttribute("satisfied");
                if ("true".equals(sat) || "yes".equals(sat) || "1".equals(sat)) {
                    idfSupported = false;
                    break;
                }
            }
            if (!idfSupported) continue;

            boolean isCatalogSelfTest = false;
            NodeList keywordNodes = tcElem.getElementsByTagName("keywords");
            for (int k = 0; k < keywordNodes.getLength(); k++) {
                String kw = keywordNodes.item(k).getTextContent();
                if (kw != null && kw.contains("catalog-self-test")) {
                    isCatalogSelfTest = true;
                    break;
                }
            }
            if (isCatalogSelfTest && !(Boolean.getBoolean("dagny.w3c.includeCatalogSelfTests") || Boolean.getBoolean("w3c.includeCatalogSelfTests"))) {
                continue;
            }

            String desc = getChildText(tcElem, "description");

            // Extract stylesheet and input references
            StylesheetRef sheetRef = extractStylesheetRef(tcElem, envStylesheets, baseDir, testSetFile);
            SourceRef srcRef = extractSourceRef(tcElem, envSources, baseDir, testSetFile);

            File stylesheetFile = sheetRef != null ? sheetRef.file() : null;
            String stylesheetXml = sheetRef != null ? sheetRef.content() : null;
            String stylesheetSystemId = sheetRef != null ? sheetRef.systemId() : null;

            File inputFile = srcRef != null ? srcRef.file() : null;
            String inputXml = srcRef != null ? srcRef.content() : null;
            String inputSystemId = srcRef != null ? srcRef.systemId() : null;

            // Extract expected result assertion
            ResultAssertion assertion = extractResultAssertion(tcElem, baseDir, fileStringCache);

            W3cTestCase.InitialFunctionCall initialFunctionCall = null;
            NodeList initFuncs = tcElem.getElementsByTagName("initial-function");
            if (initFuncs.getLength() == 0) {
                initFuncs = tcElem.getElementsByTagNameNS("*", "initial-function");
            }
            if (initFuncs.getLength() > 0) {
                Element initFuncElem = (Element) initFuncs.item(0);
                String rawName = initFuncElem.getAttribute("name").trim();
                String funcName = null;
                if (!rawName.isEmpty()) {
                    int colon = rawName.indexOf(":");
                    if (colon > 0 && !rawName.startsWith("Q{")) {
                        String prefix = rawName.substring(0, colon);
                        String uri = initFuncElem.lookupNamespaceURI(prefix);
                        if (uri != null) {
                            funcName = "Q{" + uri + "}" + rawName.substring(colon + 1);
                        } else {
                            funcName = rawName;
                        }
                    } else if (!rawName.startsWith("Q{")) {
                        funcName = "Q{}" + rawName;
                    } else {
                        funcName = rawName;
                    }
                } else {
                    funcName = "";
                }
                List<W3cTestCase.InitialFunctionParam> funcParams = new ArrayList<>();
                NodeList childNodes = initFuncElem.getChildNodes();
                for (int ci = 0; ci < childNodes.getLength(); ci++) {
                    if (childNodes.item(ci).getNodeType() == Node.ELEMENT_NODE) {
                        Element ce = (Element) childNodes.item(ci);
                        String cTag = ce.getLocalName() != null ? ce.getLocalName() : ce.getNodeName();
                        if (cTag.contains(":")) cTag = cTag.substring(cTag.indexOf(":") + 1);
                        if ("param".equals(cTag)) {
                            String pSelect = ce.getAttribute("select");
                            String pAs = ce.getAttribute("as");
                            funcParams.add(new W3cTestCase.InitialFunctionParam(pSelect, pAs.isEmpty() ? null : pAs));
                        }
                    }
                }
                initialFunctionCall = new W3cTestCase.InitialFunctionCall(funcName, funcParams);
            }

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
            if (initialTemplate == null && inputFile == null && (inputXml == null || inputXml.isBlank()) && sheetRef != null) {
                try {
                    String sContent = sheetRef.content();
                    if (sContent == null && sheetRef.file() != null && sheetRef.file().exists()) {
                        sContent = java.nio.file.Files.readString(sheetRef.file().toPath());
                    }
                    if (sContent != null && sContent.contains("xsl:initial-template")) {
                        initialTemplate = "xsl:initial-template";
                    }
                } catch (Exception ignored) {}
            }

            boolean assertionsEnabled = true;
            NodeList enableAssertNodes = tcElem.getElementsByTagName("enable_assertions");
            if (enableAssertNodes.getLength() > 0) {
                Element ea = (Element) enableAssertNodes.item(0);
                if ("false".equalsIgnoreCase(ea.getAttribute("satisfied"))) {
                    assertionsEnabled = false;
                }
            }

            List<SecondaryPackageRef> secondaryPkgs = new ArrayList<>();
            NodeList envRefs = tcElem.getElementsByTagName("environment");
            for (int e = 0; e < envRefs.getLength(); e++) {
                String ref = ((Element) envRefs.item(e)).getAttribute("ref");
                if (!ref.isEmpty() && envPackages.containsKey(ref)) {
                    secondaryPkgs.addAll(envPackages.get(ref));
                }
            }
            secondaryPkgs.addAll(extractSecondaryPackages(tcElem, baseDir));

            String initialMode = null;
            String initialModeSelect = null;
            NodeList initModes = tcElem.getElementsByTagName("initial-mode");
            if (initModes.getLength() > 0) {
                Element imElem = (Element) initModes.item(0);
                initialMode = imElem.getAttribute("name");
                if (initialMode.isEmpty()) {
                    initialMode = null;
                } else if (initialMode.contains(":") && !initialMode.startsWith("Q{")) {
                    int colon = initialMode.indexOf(':');
                    String prefix = initialMode.substring(0, colon);
                    String local = initialMode.substring(colon + 1);
                    String uri = imElem.lookupNamespaceURI(prefix);
                    if (uri != null && !uri.isEmpty()) {
                        initialMode = "Q{" + uri + "}" + local;
                    }
                }
                if (imElem.hasAttribute("select")) {
                    initialModeSelect = imElem.getAttribute("select").trim();
                }
            }
            if (inputFile == null && (inputXml == null || inputXml.isBlank()) && initialTemplate == null) {
                if (initialModeSelect != null && !initialModeSelect.isEmpty()) {
                    String raw = initialModeSelect;
                    if ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith("\"") && raw.endsWith("\""))) {
                        raw = raw.substring(1, raw.length() - 1);
                    }
                    inputXml = "<dummy>" + raw + "</dummy>";
                }
            }
            Map<String, String> staticParams = new HashMap<>();
            Map<String, String> dynamicParams = new HashMap<>();
            List<W3cTestCase.InitialCallParam> initialTemplateParams = new ArrayList<>();
            List<W3cTestCase.InitialCallParam> initialModeParams = new ArrayList<>();
            NodeList paramNodes = tcElem.getElementsByTagName("param");
            for (int p = 0; p < paramNodes.getLength(); p++) {
                Element pElem = (Element) paramNodes.item(p);
                Node parentNode = pElem.getParentNode();
                String parentTag = parentNode != null ? (parentNode.getLocalName() != null ? parentNode.getLocalName() : parentNode.getNodeName()) : "";
                if (parentTag != null && parentTag.endsWith("initial-function")) {
                    continue;
                }
                String pName = pElem.getAttribute("name");
                if (pName == null || pName.isEmpty()) {
                    continue;
                }
                if (pName.contains(":")) {
                    int colon = pName.indexOf(':');
                    String prefix = pName.substring(0, colon);
                    String local = pName.substring(colon + 1);
                    String uri = pElem.lookupNamespaceURI(prefix);
                    if (uri != null && !uri.isEmpty()) {
                        pName = "Q{" + uri + "}" + local;
                    }
                }
                String pSelect = pElem.getAttribute("select");
                boolean tunnel = "yes".equals(pElem.getAttribute("tunnel")) || "true".equals(pElem.getAttribute("tunnel")) || "1".equals(pElem.getAttribute("tunnel"));
                if (parentTag != null && parentTag.endsWith("initial-template")) {
                    initialTemplateParams.add(new W3cTestCase.InitialCallParam(pName, pSelect, tunnel));
                } else if (parentTag != null && parentTag.endsWith("initial-mode")) {
                    initialModeParams.add(new W3cTestCase.InitialCallParam(pName, pSelect, tunnel));
                } else {
                    String pStatic = pElem.getAttribute("static");
                    if ("yes".equals(pStatic) || "true".equals(pStatic) || "1".equals(pStatic)) {
                        staticParams.put(pName, pSelect);
                    } else {
                        dynamicParams.put(pName, pSelect);
                    }
                }
            }

            String baseOutputUri = null;
            NodeList outputNodes = tcElem.getElementsByTagName("output");
            for (int o = 0; o < outputNodes.getLength(); o++) {
                Element outElem = (Element) outputNodes.item(o);
                if (outElem.hasAttribute("file")) {
                    String f = outElem.getAttribute("file");
                    if (!f.startsWith("#")) {
                        baseOutputUri = new File(baseDir, f).toURI().toString();
                        break;
                    }
                }
            }

            if (stylesheetFile != null || (stylesheetXml != null && !stylesheetXml.isBlank())) {
                String finalSourceSelect = srcRef != null && srcRef.select() != null ? srcRef.select() : initialModeSelect;
                Map<String, List<String>> tcCollections = extractCollections(tcElem, baseDir, envCollections);
                cases.add(new W3cTestCase(id, desc, stylesheetXml, stylesheetFile, inputXml, inputFile,
                        assertion != null ? assertion.expectedDescription() : "", assertion,
                        initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPkgs, assertionsEnabled, baseOutputUri, initialFunctionCall, finalSourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, tcCollections));
            }
        }

        return cases;
    }

    private List<SecondaryPackageRef> extractSecondaryPackages(Element parent, File baseDir) {
        List<SecondaryPackageRef> list = new ArrayList<>();
        NodeList pkgNodes = parent.getElementsByTagName("package");
        for (int i = 0; i < pkgNodes.getLength(); i++) {
            Element pElem = (Element) pkgNodes.item(i);
            String role = pElem.getAttribute("role");
            if ("secondary".equals(role)) {
                String uri = pElem.getAttribute("uri");
                String pVer = pElem.getAttribute("package-version");
                String fileAttr = pElem.getAttribute("file");
                File f = !fileAttr.isEmpty() && baseDir != null ? new File(baseDir, fileAttr) : null;
                String content = pElem.getTextContent().trim();
                String sysId = f != null ? f.toURI().toASCIIString() : null;
                list.add(new SecondaryPackageRef(uri, pVer, f, content.isEmpty() ? null : content, sysId));
            }
        }
        return list;
    }

    private SourceRef extractSourceRef(Element parent, File baseDir, File testSetFile) {
        NodeList sources = parent.getElementsByTagName("source");
        if (sources.getLength() == 0) return null;
        Element src = null;
        for (int i = 0; i < sources.getLength(); i++) {
            Element s = (Element) sources.item(i);
            if (".".equals(s.getAttribute("role"))) {
                src = s;
                break;
            }
        }
        if (src == null) {
            src = (Element) sources.item(0);
        }

        String selectAttr = src.hasAttribute("select") ? src.getAttribute("select").trim() : null;
        if (selectAttr != null && selectAttr.isEmpty()) selectAttr = null;

        String fileAttr = src.getAttribute("file");
        if (!fileAttr.isEmpty() && baseDir != null) {
            File f = new File(baseDir, fileAttr);
            if (f.exists()) {
                return new SourceRef(f, null, f.toURI().toASCIIString(), selectAttr);
            }
        }

        NodeList contents = src.getElementsByTagName("content");
        if (contents.getLength() > 0) {
            String systemId = testSetFile != null ? testSetFile.toURI().toASCIIString() : null;
            return new SourceRef(null, contents.item(0).getTextContent().trim(), systemId, selectAttr);
        }

        if (selectAttr != null) {
            if (selectAttr.contains("parse-xml(") && selectAttr.contains("'")) {
                int start = selectAttr.indexOf('\'');
                int end = selectAttr.lastIndexOf('\'');
                if (start >= 0 && end > start) {
                    return new SourceRef(null, selectAttr.substring(start + 1, end), null, null);
                }
            }
            return new SourceRef(null, null, null, selectAttr);
        }
        return null;
    }

    private SourceRef extractSourceRef(Element tcElem, Map<String, SourceRef> envSources, File baseDir, File testSetFile) {
        // Direct child input (legacy)
        String directInput = getChildText(tcElem, "input");
        if (!directInput.isEmpty()) return new SourceRef(null, directInput, null, null);

        // Inline environment or source
        SourceRef inline = extractSourceRef(tcElem, baseDir, testSetFile);
        if (inline != null) return inline;

        // Referenced environment
        NodeList envRefs = tcElem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && envSources.containsKey(ref)) {
                return envSources.get(ref);
            }
        }
        return null;
    }

    private StylesheetRef extractStylesheetRef(Element elem, Map<String, StylesheetRef> envSheets, File baseDir, File testSetFile) {
        Element targetElem = null;

        // 1. Look for package or stylesheet with role="principal"
        NodeList packages = elem.getElementsByTagName("package");
        for (int i = 0; i < packages.getLength(); i++) {
            Element el = (Element) packages.item(i);
            if ("principal".equals(el.getAttribute("role"))) {
                targetElem = el;
                break;
            }
        }
        if (targetElem == null) {
            NodeList stylesheets = elem.getElementsByTagName("stylesheet");
            for (int i = 0; i < stylesheets.getLength(); i++) {
                Element el = (Element) stylesheets.item(i);
                if ("principal".equals(el.getAttribute("role"))) {
                    targetElem = el;
                    break;
                }
            }
        }

        // 2. If no role="principal", look for stylesheet or package that is NOT role="secondary"
        if (targetElem == null) {
            NodeList stylesheets = elem.getElementsByTagName("stylesheet");
            for (int i = 0; i < stylesheets.getLength(); i++) {
                Element el = (Element) stylesheets.item(i);
                if (!"secondary".equals(el.getAttribute("role"))) {
                    targetElem = el;
                    break;
                }
            }
        }
        if (targetElem == null) {
            for (int i = 0; i < packages.getLength(); i++) {
                Element el = (Element) packages.item(i);
                if (!"secondary".equals(el.getAttribute("role"))) {
                    targetElem = el;
                    break;
                }
            }
        }

        if (targetElem != null) {
            String fileAttr = targetElem.getAttribute("file");
            if (!fileAttr.isEmpty() && baseDir != null) {
                File f = new File(baseDir, fileAttr);
                if (f.exists()) {
                    return new StylesheetRef(f, null, f.toURI().toASCIIString());
                }
            }
            String content = targetElem.getTextContent().trim();
            if (!content.isEmpty()) {
                String sysId = testSetFile != null ? testSetFile.toURI().toASCIIString() : null;
                return new StylesheetRef(null, content, sysId);
            }
        }

        NodeList envRefs = elem.getElementsByTagName("environment");
        if (envRefs.getLength() > 0) {
            Element envRef = (Element) envRefs.item(0);
            String ref = envRef.getAttribute("ref");
            if (!ref.isEmpty() && envSheets.containsKey(ref)) {
                return envSheets.get(ref);
            }
        }
        return null;
    }

    private NodeList createSingleNodeList(Element el) {
        return new NodeList() {
            @Override public Node item(int index) { return index == 0 ? el : null; }
            @Override public int getLength() { return 1; }
        };
    }

    private ResultAssertion extractResultAssertion(Element tcElem, File baseDir, Map<File, String> fileStringCache) {
        NodeList results = tcElem.getElementsByTagName("result");
        if (results.getLength() > 0) {
            Element resElem = (Element) results.item(0);
            return parseAssertionNode(resElem, baseDir, fileStringCache);
        }
        String directResult = getChildText(tcElem, "result");
        if (!directResult.isEmpty()) {
            return new XmlAssertion(directResult);
        }
        return null;
    }

    private ResultAssertion parseAssertionNode(Element parent, File baseDir, Map<File, String> fileStringCache) {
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
                                String content = fileStringCache.computeIfAbsent(f, file -> {
                                    try {
                                        String str = Files.readString(file.toPath());
                                        if (str.startsWith("\uFEFF")) str = str.substring(1);
                                        return str;
                                    } catch (Exception e) {
                                        return "";
                                    }
                                });
                                children.add(new XmlAssertion(content));
                            }
                        } else {
                            children.add(new XmlAssertion(elem.getTextContent().trim()));
                        }
                    }
                    case "error", "assert-error", "assert-serialization-error" -> {
                        String code = elem.getAttribute("code");
                        children.add(new ErrorAssertion(code.isEmpty() ? "*" : code));
                    }
                    case "assert-string-value" -> {
                        boolean norm = true;
                        if (elem.hasAttribute("normalize-space")) {
                            String ns = elem.getAttribute("normalize-space").trim();
                            norm = "true".equals(ns) || "1".equals(ns);
                        }
                        children.add(new StringValueAssertion(elem.getTextContent(), norm));
                    }
                    case "assert-serialization" -> {
                        String fileAttr = elem.getAttribute("file");
                        if (!fileAttr.isEmpty() && baseDir != null) {
                            File f = new File(baseDir, fileAttr);
                            if (f.exists()) {
                                String content = fileStringCache.computeIfAbsent(f, file -> {
                                    try {
                                        return Files.readString(file.toPath());
                                    } catch (Exception e) {
                                        return "";
                                    }
                                });
                                children.add(new StringValueAssertion(content));
                            }
                        } else {
                            children.add(new StringValueAssertion(elem.getTextContent().trim()));
                        }
                    }
                    case "serialization-matches" -> {
                        String flags = elem.hasAttribute("flags") ? elem.getAttribute("flags") : null;
                        children.add(new SerializationMatchesAssertion(elem.getTextContent().trim(), flags));
                    }
                    case "not" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir, fileStringCache);
                        if (sub != null) children.add(new NotAssertion(sub));
                    }
                    case "any-of" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir, fileStringCache);
                        if (sub instanceof AnyOfAssertion ao) children.addAll(ao.alternatives());
                        else if (sub != null) children.add(sub);
                    }
                    case "all-of" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir, fileStringCache);
                        if (sub instanceof AllOfAssertion ao) children.addAll(ao.all());
                        else if (sub != null) children.add(sub);
                    }
                    case "assert" -> {
                        children.add(new XPathAssertAssertion(elem.getTextContent().trim(), collectInScopeNamespaces(elem)));
                    }
                    case "assert-result-document" -> {
                        String uri = elem.getAttribute("uri");
                        ResultAssertion sub = parseAssertionNode(elem, baseDir, fileStringCache);
                        children.add(new ResultDocumentAssertion(uri, sub));
                    }
                    case "assert-message" -> {
                        ResultAssertion sub = parseAssertionNode(elem, baseDir, fileStringCache);
                        if (sub != null) {
                            children.add(new AssertMessageAssertion(sub));
                        }
                    }
                    case "assert-eq" -> {
                        children.add(new StringValueAssertion(elem.getTextContent().trim()));
                    }
                    case "assert-type" -> {
                        children.add(new AssertTypeAssertion(elem.getTextContent().trim()));
                    }
                    case "assert-count" -> {
                        try {
                            children.add(new AssertCountAssertion(Integer.parseInt(elem.getTextContent().trim())));
                        } catch (NumberFormatException ignored) {}
                    }
                    case "assert-deep-eq" -> {
                        children.add(new AssertDeepEqAssertion(elem.getTextContent().trim()));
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

    private Map<String, String> collectInScopeNamespaces(Element elem) {
        Map<String, String> namespaces = new HashMap<>();
        Node cur = elem;
        while (cur != null) {
            if (cur instanceof Element el && el.hasAttributes()) {
                var attrs = el.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    String name = attr.getNodeName();
                    if (name != null && name.startsWith("xmlns:") && name.length() > 6) {
                        namespaces.putIfAbsent(name.substring(6), attr.getNodeValue());
                    }
                }
            }
            cur = cur.getParentNode();
        }
        return namespaces.isEmpty() ? Map.of() : Map.copyOf(namespaces);
    }

    private String getChildText(Element parent, String childName) {
        NodeList list = parent.getElementsByTagName(childName);
        if (list.getLength() > 0) {
            return list.item(0).getTextContent().trim();
        }
        return "";
    }
}

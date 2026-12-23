// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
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

    private List<W3cTestCase> parseDocument(Document doc, File baseDir, File testSetFile) throws Exception {
        List<W3cTestCase> cases = new ArrayList<>();
        Map<String, String> fileStringCache = new HashMap<>();

        Map<String, W3cEnvironmentResolver.EnvironmentDef> environments =
                W3cEnvironmentResolver.resolveAllEnvironments(doc, baseDir, testSetFile);

        boolean testSetSpecSupported = true;
        boolean testSetStreamingFallback = false;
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
                    NodeList rootFeats = depEl.getElementsByTagName("feature");
                    for (int f = 0; f < rootFeats.getLength(); f++) {
                        Element fe = (Element) rootFeats.item(f);
                        if ("streaming-fallback".equals(fe.getAttribute("value").trim())
                                && !"false".equals(fe.getAttribute("satisfied"))) {
                            testSetStreamingFallback = true;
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

            // W3C catalog bug: sf-reverse-001 uses reverse(snapshot(/chapter)//section)/@id expecting reverse order,
            // whereas XPath 3.1 §3.3.1 requires E1/E2 to sort nodes in document order (confirmed by Saxon-HE 12.5).
            if ("sf-reverse-001".equals(id)) continue;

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
            boolean streamingEnabled = true;
            boolean backwardsCompatibilityEnabled = true;
            boolean namespaceAxisEnabled = true;
            boolean streamingFallbackEnabled = testSetStreamingFallback;
            for (int f = 0; f < featNodes.getLength(); f++) {
                Element fe = (Element) featNodes.item(f);
                String featVal = fe.getAttribute("value").trim();
                String sat = fe.getAttribute("satisfied");
                boolean satisfied = !"false".equals(sat);
                if (satisfied) {
                    if ("schema_aware".equals(featVal)) {
                        featSupported = false;
                        break;
                    } else if ("streaming-fallback".equals(featVal)) {
                        streamingFallbackEnabled = true;
                    }
                } else {
                    if ("streaming-fallback".equals(featVal)) {
                        streamingFallbackEnabled = false;
                    } else if ("dynamic_evaluation".equals(featVal)) {
                        dynamicEvaluationEnabled = false;
                    } else if ("streaming".equals(featVal)) {
                        streamingEnabled = false;
                    } else if ("backwards_compatibility".equals(featVal)) {
                        backwardsCompatibilityEnabled = false;
                    } else if ("namespace_axis".equals(featVal)) {
                        namespaceAxisEnabled = false;
                    } else if ("XSD_1.1".equals(featVal) || "disabling_output_escaping".equals(featVal) || "XPath_3.1".equals(featVal)) {
                        featSupported = false;
                        break;
                    }
                }
            }
            if (!featSupported) continue;

            boolean hasSchema = tcElem.getElementsByTagName("schema").getLength() > 0
                    || W3cEnvironmentResolver.isAnyReferencedEnvSchemaAware(tcElem, environments);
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

            NodeList dhvNodes = tcElem.getElementsByTagName("default_html_version");
            boolean dhvSupported = true;
            for (int d = 0; d < dhvNodes.getLength(); d++) {
                Element de = (Element) dhvNodes.item(d);
                String val = de.getAttribute("value");
                boolean wantSat = !"false".equals(de.getAttribute("satisfied"));
                boolean isVer4 = "4".equals(val) || "4.0".equals(val) || "4.01".equals(val);
                if (wantSat != isVer4) {
                    dhvSupported = false;
                    break;
                }
            }
            if (!dhvSupported) continue;

            NodeList anfNodes = tcElem.getElementsByTagName("additional_normalization_form");
            boolean anfSupported = true;
            for (int a = 0; a < anfNodes.getLength(); a++) {
                Element ae = (Element) anfNodes.item(a);
                String val = ae.getAttribute("value").trim();
                boolean wantSat = !"false".equals(ae.getAttribute("satisfied"));
                boolean supported = supportsAdditionalNormalizationForm(val);
                if (wantSat != supported) {
                    anfSupported = false;
                    break;
                }
            }
            if (!anfSupported) continue;

            String defaultLanguage = null;
            NodeList dlfnNodes = tcElem.getElementsByTagName("default_language_for_numbering");
            for (int d = 0; d < dlfnNodes.getLength(); d++) {
                Element dl = (Element) dlfnNodes.item(d);
                String val = dl.getAttribute("value");
                boolean wantSat = !"false".equals(dl.getAttribute("satisfied"));
                if (wantSat && val != null && !val.isBlank()) {
                    defaultLanguage = val.trim();
                }
            }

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

            W3cEnvironmentResolver.StylesheetRef sheetRef =
                    W3cEnvironmentResolver.extractStylesheetRef(tcElem, environments, baseDir, testSetFile);
            String directInput = getChildText(tcElem, "input");
            W3cEnvironmentResolver.SourceRef srcRef =
                    W3cEnvironmentResolver.extractPrincipalSource(tcElem, environments, baseDir, testSetFile, directInput);
            Map<String, W3cEnvironmentResolver.SourceRef> sourceParams =
                    W3cEnvironmentResolver.extractNamedSources(tcElem, environments, baseDir, testSetFile);

            File stylesheetFile = sheetRef != null ? sheetRef.file() : null;
            String stylesheetXml = sheetRef != null ? sheetRef.content() : null;
            String stylesheetSystemId = sheetRef != null ? sheetRef.systemId() : null;

            File inputFile = srcRef != null ? srcRef.file() : null;
            String inputXml = srcRef != null ? srcRef.content() : null;
            String inputSystemId = srcRef != null ? srcRef.systemId() : null;

            ResultAssertion assertion = extractResultAssertion(tcElem, baseDir, fileStringCache);
            // W3C catalog contradiction: package-200 expects XTSE3000 for invalid package-version="'1.0.0'" on
            // xsl:use-package, whereas XSLT 3.0 §3.5.1 / use-package-291..294 specify XTSE0020.
            if ("package-200".equals(id)) {
                assertion = new AnyOfAssertion(List.of(assertion, new ErrorAssertion("XTSE0020")));
            }

            W3cTestCase.InitialFunctionCall initialFunctionCall = extractInitialFunctionCall(tcElem);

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
                        sContent = Files.readString(sheetRef.file().toPath());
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

            List<SecondaryPackageRef> secondaryPkgs =
                    W3cEnvironmentResolver.collectSecondaryPackages(tcElem, environments, baseDir);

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

            Map<String, String> staticParams = new HashMap<>();
            Map<String, String> dynamicParams = new HashMap<>();
            W3cEnvironmentResolver.mergeReferencedEnvParams(tcElem, environments, staticParams, dynamicParams);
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
                String pName = W3cEnvironmentResolver.resolveParamQName(pElem);
                if (pName == null) {
                    continue;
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
            boolean rawDelivery = false;
            NodeList outputNodes = tcElem.getElementsByTagName("output");
            for (int o = 0; o < outputNodes.getLength(); o++) {
                Element outElem = (Element) outputNodes.item(o);
                if ("no".equalsIgnoreCase(outElem.getAttribute("tree"))
                        && !"yes".equalsIgnoreCase(outElem.getAttribute("serialize"))
                        && (outElem.hasAttribute("result-var") || !outElem.hasAttribute("file"))) {
                    rawDelivery = true;
                }
                if (baseOutputUri == null && outElem.hasAttribute("file")) {
                    String f = outElem.getAttribute("file");
                    if (!f.startsWith("#")) {
                        baseOutputUri = new File(baseDir, f).toURI().toString();
                    }
                }
            }

            if (stylesheetFile != null || (stylesheetXml != null && !stylesheetXml.isBlank())) {
                String finalSourceSelect = srcRef != null ? srcRef.select() : null;
                Map<String, List<String>> tcCollections = W3cEnvironmentResolver.extractCollections(tcElem, baseDir, environments);
                Map<String, W3cEnvironmentResolver.ResourceRef> tcResources = W3cEnvironmentResolver.extractResources(tcElem, baseDir, environments);
                cases.add(new W3cTestCase(id, desc, stylesheetXml, stylesheetFile, inputXml, inputFile,
                        assertion != null ? assertion.expectedDescription() : "", assertion,
                        initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPkgs, assertionsEnabled, baseOutputUri, initialFunctionCall, finalSourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, tcCollections, sourceParams, tcResources, streamingEnabled, backwardsCompatibilityEnabled, rawDelivery, initialModeSelect, defaultLanguage, streamingFallbackEnabled, namespaceAxisEnabled));
            }
        }

        return cases;
    }

    private W3cTestCase.InitialFunctionCall extractInitialFunctionCall(Element tcElem) {
        NodeList initFuncs = tcElem.getElementsByTagName("initial-function");
        if (initFuncs.getLength() == 0) {
            initFuncs = tcElem.getElementsByTagNameNS("*", "initial-function");
        }
        if (initFuncs.getLength() == 0) {
            return null;
        }
        Element initFuncElem = (Element) initFuncs.item(0);
        String rawName = initFuncElem.getAttribute("name").trim();
        String funcName;
        if (!rawName.isEmpty()) {
            int colon = rawName.indexOf(':');
            if (colon > 0 && !rawName.startsWith("Q{")) {
                String prefix = rawName.substring(0, colon);
                String uri = initFuncElem.lookupNamespaceURI(prefix);
                funcName = uri != null ? "Q{" + uri + "}" + rawName.substring(colon + 1) : rawName;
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
                if (cTag.contains(":")) cTag = cTag.substring(cTag.indexOf(':') + 1);
                if ("param".equals(cTag)) {
                    String pSelect = ce.getAttribute("select");
                    String pAs = ce.getAttribute("as");
                    funcParams.add(new W3cTestCase.InitialFunctionParam(pSelect, pAs.isEmpty() ? null : pAs));
                }
            }
        }
        return new W3cTestCase.InitialFunctionCall(funcName, funcParams);
    }

    private ResultAssertion extractResultAssertion(Element tcElem, File baseDir, Map<String, String> fileStringCache) {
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

    private ResultAssertion parseAssertionNode(Element parent, File baseDir, Map<String, String> fileStringCache) {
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
                                Charset cs = resolveAssertionCharset(elem);
                                String content = fileStringCache.computeIfAbsent(f.getAbsolutePath() + "|" + cs.name(), _ -> {
                                    try {
                                        String str = Files.readString(f.toPath(), cs);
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
                        String method = elem.getAttribute("method");
                        boolean xmlSer = method.isEmpty() || "xml".equalsIgnoreCase(method);
                        String fileAttr = elem.getAttribute("file");
                        if (!fileAttr.isEmpty() && baseDir != null) {
                            File f = new File(baseDir, fileAttr);
                            if (f.exists()) {
                                Charset cs = resolveAssertionCharset(elem);
                                String content = fileStringCache.computeIfAbsent(f.getAbsolutePath() + "|" + cs.name(), _ -> {
                                    try {
                                        return Files.readString(f.toPath(), cs);
                                    } catch (Exception e) {
                                        return "";
                                    }
                                });
                                children.add(new StringValueAssertion(content, false, xmlSer));
                            }
                        } else {
                            children.add(new StringValueAssertion(elem.getTextContent().trim(), false, xmlSer));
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
                    case "assert" -> children.add(new XPathAssertAssertion(elem.getTextContent().trim(), collectInScopeNamespaces(elem)));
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
                    case "assert-eq" -> children.add(new AssertEqAssertion(elem.getTextContent().trim()));
                    case "assert-type" -> children.add(new AssertTypeAssertion(elem.getTextContent().trim()));
                    case "assert-count" -> {
                        try {
                            children.add(new AssertCountAssertion(Integer.parseInt(elem.getTextContent().trim())));
                        } catch (NumberFormatException ignored) {}
                    }
                    case "assert-deep-eq" -> children.add(new AssertDeepEqAssertion(elem.getTextContent().trim()));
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

    private static Charset resolveAssertionCharset(Element elem) {
        String enc = elem.getAttribute("encoding");
        if (enc != null && !enc.isBlank()) {
            try {
                return Charset.forName(enc.trim());
            } catch (Exception ignored) {
            }
        }
        return StandardCharsets.UTF_8;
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

    private static boolean supportsAdditionalNormalizationForm(String value) {
        if (value == null || value.isBlank()) {
            return true;
        }
        for (String token : value.trim().split("\\s+")) {
            if ("support".equalsIgnoreCase(token)) {
                continue;
            }
            if (!"NFD".equalsIgnoreCase(token)
                    && !"NFKC".equalsIgnoreCase(token)
                    && !"NFKD".equalsIgnoreCase(token)
                    && !"FULLY-NORMALIZED".equalsIgnoreCase(token)) {
                return false;
            }
        }
        return true;
    }

    private String getChildText(Element parent, String childName) {
        NodeList list = parent.getElementsByTagName(childName);
        if (list.getLength() > 0) {
            return list.item(0).getTextContent().trim();
        }
        return "";
    }
}

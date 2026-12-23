// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.compiler.streaming.StreamingFallbackPolicy;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.jaxp.TransformOptions;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.collation.CollationResolver;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Executes test cases using the Dagný XSLT engine and generates a {@link TestReport}.
 */
public final class W3cTestSuiteRunner {

    private final TransformerFactory transformerFactory = new DagnyTransformerFactory();

    private static final Pattern PACKAGE_TAG_PATTERN =
            Pattern.compile("<(?:xsl:)?package\\b([^>]*)>", Pattern.DOTALL);
    private static final Pattern PACKAGE_NAME_ATTR_PATTERN =
            Pattern.compile("\\bname\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final String QT_FOTS_CASEBLIND_URI =
            "http://www.w3.org/2010/09/qt-fots-catalog/collation/caseblind";
    private static final Collation QT_FOTS_CASEBLIND_COLLATION =
            CollationRegistry.getCollation(CollationRegistry.UCA_BASE_URI + "?strength=secondary");
    private static final CollationResolver HARNESS_COLLATION_RESOLVER = uri ->
            uri != null && QT_FOTS_CASEBLIND_URI.equals(uri.toString()) ? QT_FOTS_CASEBLIND_COLLATION : null;

    private record TemplatesCacheKey(
        String stylesheetKey,
        Map<String, String> staticParams,
        List<SecondaryPackageRef> secondaryPackages,
        boolean streamingEnabled,
        boolean dynamicEvaluationEnabled,
        boolean backwardsCompatibilityEnabled,
        boolean namespaceAxisEnabled,
        boolean streamingFallbackEnabled
    ) {
        public static TemplatesCacheKey of(W3cTestCase tc) {
            String key;
            if (tc.stylesheetFile() != null && tc.stylesheetFile().exists()) {
                key = "file:" + tc.stylesheetFile().getAbsolutePath() +
                        (tc.stylesheetSystemId() != null ? "#" + tc.stylesheetSystemId() : "");
            } else if (tc.stylesheetXml() != null && !tc.stylesheetXml().isEmpty()) {
                key = "xml:" + (tc.stylesheetSystemId() != null ? tc.stylesheetSystemId() + "#" : "") + tc.stylesheetXml();
            } else {
                return null;
            }
            Map<String, String> sp = tc.staticParams() != null && !tc.staticParams().isEmpty() ? tc.staticParams() : Map.of();
            List<SecondaryPackageRef> pkgs = tc.secondaryPackages() != null && !tc.secondaryPackages().isEmpty() ? tc.secondaryPackages() : List.of();
            return new TemplatesCacheKey(key, sp, pkgs,
                    tc.streamingEnabled(), tc.dynamicEvaluationEnabled(),
                    tc.backwardsCompatibilityEnabled(), tc.namespaceAxisEnabled(),
                    tc.streamingFallbackEnabled());
        }
    }

    private final Map<TemplatesCacheKey, Templates> templatesCache = new ConcurrentHashMap<>();
    private final boolean cachingEnabled = Boolean.parseBoolean(System.getProperty("dagny.w3c.cacheTemplates", "true"));

    public void clearCache() {
        templatesCache.clear();
    }

    private static class BoundedStringWriter extends Writer {
        private final StringBuilder sb = new StringBuilder();
        private final int maxChars;

        public BoundedStringWriter(int maxChars) {
            this.maxChars = maxChars;
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            if (sb.length() + len > maxChars) {
                int allowed = Math.max(0, maxChars - sb.length());
                if (allowed > 0) {
                    sb.append(cbuf, off, allowed);
                }
                throw new IllegalStateException("Transformation output exceeded maximum size limit of " + (maxChars / (1024 * 1024)) + "MB (possible infinite loop)");
            }
            sb.append(cbuf, off, len);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}

        @Override
        public String toString() {
            return sb.toString();
        }
    }

    public TestResult runTestCase(W3cTestCase tc) {
        long start = System.nanoTime();
        List<String> recordedMessages = Collections.synchronizedList(new ArrayList<>());
        Transformer transformer = null;
        TemplatesCacheKey cacheKey = cachingEnabled ? TemplatesCacheKey.of(tc) : null;
        try {
            Templates templates = cacheKey != null ? templatesCache.get(cacheKey) : null;
            if (templates == null) {
                DagnyTransformerFactory factory = new DagnyTransformerFactory();
                factory.setAttribute("supports-streaming", tc.streamingEnabled());
                factory.setAttribute("supports-dynamic-evaluation", tc.dynamicEvaluationEnabled());
                factory.setAttribute("supports-backwards-compatibility", tc.backwardsCompatibilityEnabled());
                factory.setAttribute("supports-namespace-axis", tc.namespaceAxisEnabled());
                factory.setStreamingFallbackPolicy(tc.streamingFallbackEnabled()
                        ? StreamingFallbackPolicy.FALLBACK_TO_NON_STREAMING
                        : StreamingFallbackPolicy.STRICT);
                if (tc.staticParams() != null && !tc.staticParams().isEmpty()) {
                    Map<String, Sequence> evaluatedStatic = new HashMap<>();
                    NodeStore dummyStore = FlatNodeStore.builder().build();
                    for (var entry : tc.staticParams().entrySet()) {
                        XPathNode ast = XPathParser.parse(entry.getValue());
                        Sequence val = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                        evaluatedStatic.put(entry.getKey(), val);
                    }
                    factory.setStaticParameters(evaluatedStatic);
                }

                StreamSource stylesheetSource = null;
                if (tc.stylesheetFile() != null && tc.stylesheetFile().exists()) {
                    String preprocessed = Qt3UnfoldedStylesheetPreprocessor.preprocessFile(tc.stylesheetFile());
                    if (preprocessed != null) {
                        String sysId = tc.stylesheetSystemId() != null
                                ? tc.stylesheetSystemId()
                                : tc.stylesheetFile().toURI().toASCIIString();
                        stylesheetSource = new StreamSource(new StringReader(preprocessed), sysId);
                    } else {
                        stylesheetSource = new StreamSource(tc.stylesheetFile());
                        if (tc.stylesheetSystemId() != null) {
                            stylesheetSource.setSystemId(tc.stylesheetSystemId());
                        }
                    }
                } else if (tc.stylesheetXml() != null && !tc.stylesheetXml().isEmpty()) {
                    String preprocessed = Qt3UnfoldedStylesheetPreprocessor.preprocess(tc.stylesheetXml());
                    stylesheetSource = tc.stylesheetSystemId() != null
                            ? new StreamSource(new StringReader(preprocessed), tc.stylesheetSystemId())
                            : new StreamSource(new StringReader(preprocessed));
                }

                if (tc.secondaryPackages() != null) {
                    for (var sp : tc.secondaryPackages()) {
                        registerSecondaryPackage(factory, sp);
                    }
                }

                final StreamSource finalStylesheetSource = stylesheetSource;
                templates = ScopedValue.where(CollationRegistry.CURRENT_RESOLVER, HARNESS_COLLATION_RESOLVER)
                        .call(() -> factory.newTemplates(finalStylesheetSource));
                if (cacheKey != null) {
                    templatesCache.put(cacheKey, templates);
                }
            }

            transformer = templates.newTransformer();

            if (tc.initialTemplate() != null) {
                transformer.setParameter("initial-template", tc.initialTemplate());
            }
            if (tc.initialMode() != null) {
                transformer.setParameter("initial-mode", tc.initialMode());
            }
            if (tc.initialFunctionCall() != null) {
                transformer.setParameter("initial-function", tc.initialFunctionCall().name());
                List<Sequence> funcArgs = new ArrayList<>();
                NodeStore dummyStore = FlatNodeStore.builder().build();
                for (var paramDef : tc.initialFunctionCall().params()) {
                    XPathNode ast = XPathParser.parse(paramDef.select());
                    Sequence val = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                    funcArgs.add(val);
                }
                transformer.setParameter("initial-function-params", funcArgs);
            }
            if (tc.dynamicParams() != null && !tc.dynamicParams().isEmpty()) {
                NodeStore dummyStore = FlatNodeStore.builder().build();
                for (var entry : tc.dynamicParams().entrySet()) {
                    XPathNode ast = XPathParser.parse(entry.getValue());
                    Sequence val = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                    transformer.setParameter(entry.getKey(), val);
                }
            }
            if (tc.initialTemplateParams() != null && !tc.initialTemplateParams().isEmpty()) {
                Map<String, Object> regular = new HashMap<>();
                Map<String, Object> tunnel = new HashMap<>();
                NodeStore dummyStore = FlatNodeStore.builder().build();
                for (var p : tc.initialTemplateParams()) {
                    XPathNode ast = XPathParser.parse(p.select());
                    Sequence val = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                    if (p.tunnel()) {
                        tunnel.put(p.name(), val);
                    } else {
                        regular.put(p.name(), val);
                    }
                }
                if (!regular.isEmpty()) transformer.setParameter("initial-template-params", regular);
                if (!tunnel.isEmpty()) transformer.setParameter("initial-template-tunnel-params", tunnel);
            }
            if (tc.initialModeParams() != null && !tc.initialModeParams().isEmpty()) {
                Map<String, Object> regular = new HashMap<>();
                Map<String, Object> tunnel = new HashMap<>();
                NodeStore dummyStore = FlatNodeStore.builder().build();
                for (var p : tc.initialModeParams()) {
                    XPathNode ast = XPathParser.parse(p.select());
                    Sequence val = XPathEvaluator.eval(ast, dummyStore, -1, Map.of());
                    if (p.tunnel()) {
                        tunnel.put(p.name(), val);
                    } else {
                        regular.put(p.name(), val);
                    }
                }
                if (!regular.isEmpty()) transformer.setParameter("initial-mode-params", regular);
                if (!tunnel.isEmpty()) transformer.setParameter("initial-mode-tunnel-params", tunnel);
            }
            if (tc.sourceParams() != null && !tc.sourceParams().isEmpty()) {
                XmlTreeLoader paramLoader = (transformer instanceof DagnyTransformer dt)
                        ? new XmlTreeLoader(dt.namePool())
                        : new XmlTreeLoader();
                de.lyca.dagny.runtime.loader.WhitespaceFilter filter =
                        (transformer instanceof DagnyTransformer dt && dt.compiledStylesheet() != null)
                                ? dt.compiledStylesheet().getWhitespaceFilter()
                                : null;
                for (var entry : tc.sourceParams().entrySet()) {
                    W3cEnvironmentResolver.SourceRef sref = entry.getValue();
                    FlatNodeStore docStore = null;
                    if (sref.file() != null && sref.file().exists()) {
                        docStore = paramLoader.load(sref.file().toPath(), filter, sref.systemId());
                    } else if (sref.content() != null) {
                        docStore = paramLoader.load(new StringReader(sref.content()), filter, sref.systemId());
                    }
                    if (docStore != null) {
                        Sequence paramVal;
                        if (sref.select() != null && !sref.select().isEmpty()) {
                            var selAst = XPathParser.parse(sref.select());
                            paramVal = XPathEvaluator.eval(selAst, docStore, docStore.getDocumentNode(), Map.of());
                        } else {
                            paramVal = new NodeItem(docStore, docStore.getDocumentNode());
                        }
                        transformer.setParameter(entry.getKey(), paramVal);
                    }
                }
            }

            BoundedStringWriter writer = new BoundedStringWriter(5 * 1024 * 1024);
            InMemoryResultDocumentHandler resultDocHandler = new InMemoryResultDocumentHandler();
            TransformOptions.Builder optionsBuilder = TransformOptions.builder()
                    .collationResolver(HARNESS_COLLATION_RESOLVER)
                    .resultDocumentHandler(resultDocHandler)
                    .messageListener(recordedMessages::add)
                    .assertionsEnabled(tc.assertionsEnabled())
                    .streamingEnabled(tc.streamingEnabled())
                    .dynamicEvaluationEnabled(tc.dynamicEvaluationEnabled())
                    .backwardsCompatibilityEnabled(tc.backwardsCompatibilityEnabled())
                    .namespaceAxisEnabled(tc.namespaceAxisEnabled())
                    .rawDeliveryFormat(tc.rawDelivery());
            if (tc.defaultLanguage() != null) {
                optionsBuilder.defaultLanguage(tc.defaultLanguage());
            }

            StreamSource src = null;
            if (tc.inputFile() != null && tc.inputFile().exists()) {
                src = new StreamSource(tc.inputFile());
                if (tc.inputSystemId() != null) {
                    optionsBuilder.initialDocumentUri(tc.inputSystemId());
                }
            } else if (tc.inputXml() != null && !tc.inputXml().isEmpty()) {
                src = tc.inputSystemId() != null
                        ? new StreamSource(new StringReader(tc.inputXml()), tc.inputSystemId())
                        : new StreamSource(new StringReader(tc.inputXml()));
            }
            if (tc.assertion() != null && tc.assertion().requiresXml()) {
                transformer.setOutputProperty(javax.xml.transform.OutputKeys.METHOD, "xml");
            }

            StreamResult streamResult = new StreamResult(writer);
            if (tc.baseOutputUri() != null) {
                streamResult.setSystemId(tc.baseOutputUri());
                transformer.setParameter("base-output-uri", tc.baseOutputUri());
            }

            if (tc.collections() != null && transformer instanceof DagnyTransformer dt && dt.controller() != null) {
                for (var entry : tc.collections().entrySet()) {
                    dt.controller().registerCollection(entry.getKey(), entry.getValue());
                }
            }
            if (tc.resources() != null && transformer instanceof DagnyTransformer dt && dt.controller() != null) {
                for (var entry : tc.resources().entrySet()) {
                    W3cEnvironmentResolver.ResourceRef r = entry.getValue();
                    dt.controller().registerResource(entry.getKey(), r.filePath(), r.encoding(), r.mediaType());
                }
            }

            if (tc.initialModeSelect() != null && !tc.initialModeSelect().isEmpty() && transformer instanceof DagnyTransformer dt && dt.controller() != null) {
                var selAst = XPathParser.parse(tc.initialModeSelect());
                var ctrl = dt.controller();
                FlatNodeStore docStore;
                int contextNode = -1;
                de.lyca.dagny.runtime.loader.WhitespaceFilter filter = dt.compiledStylesheet() != null
                        ? dt.compiledStylesheet().getWhitespaceFilter() : null;
                XmlTreeLoader loader = new XmlTreeLoader(dt.namePool());
                if (tc.inputFile() != null && tc.inputFile().exists()) {
                    docStore = loader.load(tc.inputFile().toPath(), filter, tc.inputSystemId());
                    contextNode = docStore.getDocumentNode();
                } else if (tc.inputXml() != null && !tc.inputXml().isEmpty()) {
                    docStore = loader.load(new StringReader(tc.inputXml()), filter, tc.inputSystemId());
                    contextNode = docStore.getDocumentNode();
                } else {
                    docStore = FlatNodeStore.builder(dt.namePool()).build();
                }
                final FlatNodeStore evalStore = docStore;
                final int evalNode = contextNode;
                ctrl.setNamePool(dt.namePool());
                ctrl.setActiveCompiledStylesheet(dt.compiledStylesheet());
                if (tc.stylesheetSystemId() != null) ctrl.pushBaseUri(tc.stylesheetSystemId());
                try {
                    Sequence selSeq = ScopedValue.where(de.lyca.dagny.runtime.transform.Controller.CURRENT, ctrl).call(() ->
                            XPathEvaluator.eval(selAst, evalStore, evalNode, Map.of()));
                    transformer.setParameter("initial-match-selection", selSeq);
                } finally {
                    if (tc.stylesheetSystemId() != null) ctrl.popBaseUri(tc.stylesheetSystemId());
                }
            }

            if (tc.sourceSelect() != null && !tc.sourceSelect().isEmpty()) {
                try {
                    FlatNodeStore docStore = null;
                    XmlTreeLoader loader = (transformer instanceof DagnyTransformer dt)
                            ? new XmlTreeLoader(dt.namePool())
                            : new XmlTreeLoader();
                    de.lyca.dagny.runtime.loader.WhitespaceFilter filter =
                            (transformer instanceof DagnyTransformer dt && dt.compiledStylesheet() != null)
                                    ? dt.compiledStylesheet().getWhitespaceFilter()
                                    : null;
                    if (tc.inputFile() != null) {
                        docStore = loader.load(tc.inputFile().toPath(), filter, tc.inputSystemId());
                    } else if (tc.inputXml() != null) {
                        docStore = loader.load(new StringReader(tc.inputXml()), filter, tc.inputSystemId());
                    }
                    if (docStore != null) {
                        var selAst = XPathParser.parse(tc.sourceSelect());
                        Sequence selSeq = XPathEvaluator.eval(selAst, docStore, docStore.getDocumentNode(), Map.of());
                        if (selSeq != null && !selSeq.isEmpty() && selSeq.head() instanceof NodeItem ni) {
                            optionsBuilder.initialContextNode(ni.nodeId());
                        } else if (selSeq == null || selSeq.isEmpty()) {
                            optionsBuilder.initialContextNode(-1);
                        }
                    }
                } catch (Exception ignored) {}
            }

            if (transformer instanceof DagnyTransformer dt) {
                dt.setOptions(optionsBuilder.build());
            }

            transformer.transform(src, streamResult);

            long duration = System.nanoTime() - start;
            String actual = writer.toString();
            Map<String, String> secondaryDocs = resultDocHandler.getResults();
            List<String> messages = List.copyOf(recordedMessages);

            Sequence rawResult = null;
            if (transformer instanceof DagnyTransformer dt) {
                rawResult = dt.getLastRawResult();
            }
            ResultAssertion assertion = tc.assertion();
            if (assertion != null) {
                if (assertion.matchesSuccess(actual, rawResult, secondaryDocs, messages)) {
                    return TestResult.success(tc.id(), actual, assertion.expectedDescription(), duration);
                } else {
                    String truncatedActual = actual;
                    return TestResult.failure(
                            tc.id(), truncatedActual, assertion.expectedDescription(),
                            "Output did not match expected result", duration
                    );
                }
            } else {
                return TestResult.success(tc.id(), actual, "", duration);
            }
        } catch (Throwable e) {
            if (e.getMessage() != null && e.getMessage().contains("NullPointerException") || e.getCause() instanceof NullPointerException) {
                e.printStackTrace(System.err);
            }
            long duration = System.nanoTime() - start;
            String errorCode = extractErrorCode(e);
            List<String> messages = List.copyOf(recordedMessages);
            ResultAssertion assertion = tc.assertion();
            if (assertion != null && assertion.matchesError(errorCode, e, messages)) {
                return TestResult.success(tc.id(), "[" + errorCode + "]", assertion.expectedDescription(), duration);
            } else {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (msg != null && msg.length() > 500) {
                    msg = msg.substring(0, 500) + "...";
                }
                return TestResult.failure(tc.id(), null,
                        assertion != null ? assertion.expectedDescription() : tc.expectedOutput(),
                        msg, duration);
            }
        }
    }

    public TestReport run(List<W3cTestCase> testCases) {
        List<TestResult> results = new ArrayList<>(testCases.size());
        for (W3cTestCase tc : testCases) {
            results.add(runTestCase(tc));
        }
        return new TestReport(results);
    }

    private String extractErrorCode(Throwable t) {
        if (t == null) return null;
        if (t instanceof XPathException xe && xe.errorCode() != null) {
            return xe.errorCode();
        }
        String msg = t.getMessage();
        if (msg != null) {
            int start = msg.indexOf('[');
            int end = msg.indexOf(']');
            if (start >= 0 && end > start + 1) {
                String potential = msg.substring(start + 1, end).trim();
                if (potential.matches("^[A-Z]{4}\\d{4}$")) {
                    return potential;
                }
            }
        }
        if (t.getCause() != null && t.getCause() != t) {
            return extractErrorCode(t.getCause());
        }
        return null;
    }

    private static void registerSecondaryPackage(DagnyTransformerFactory factory, SecondaryPackageRef sp)
            throws IOException {
        if (sp.file() != null && sp.file().exists()) {
            String preprocessed = Qt3UnfoldedStylesheetPreprocessor.preprocessFile(sp.file());
            if (preprocessed != null) {
                String pkgSysId = sp.systemId() != null ? sp.systemId() : sp.file().toURI().toASCIIString();
                factory.registerPackage(sp.uri(), sp.packageVersion(), preprocessed, pkgSysId);
                String declaredName = extractDeclaredPackageName(preprocessed);
                if (declaredName != null && !declaredName.equals(sp.uri())) {
                    factory.registerPackage(declaredName, sp.packageVersion(), preprocessed, pkgSysId);
                }
            } else {
                factory.registerPackage(sp.uri(), sp.packageVersion(), sp.file());
                String declaredName = extractDeclaredPackageName(readHeader(sp.file()));
                if (declaredName != null && !declaredName.equals(sp.uri())) {
                    factory.registerPackage(declaredName, sp.packageVersion(), sp.file());
                }
            }
        } else if (sp.content() != null && !sp.content().isEmpty()) {
            String preprocessed = Qt3UnfoldedStylesheetPreprocessor.preprocess(sp.content());
            factory.registerPackage(sp.uri(), sp.packageVersion(), preprocessed, sp.systemId());
            String declaredName = extractDeclaredPackageName(preprocessed);
            if (declaredName != null && !declaredName.equals(sp.uri())) {
                factory.registerPackage(declaredName, sp.packageVersion(), preprocessed, sp.systemId());
            }
        }
    }

    private static String extractDeclaredPackageName(String xmlPrefix) {
        if (xmlPrefix == null || xmlPrefix.isEmpty()) {
            return null;
        }
        Matcher mTag = PACKAGE_TAG_PATTERN.matcher(xmlPrefix);
        if (!mTag.find()) {
            return null;
        }
        Matcher mName = PACKAGE_NAME_ATTR_PATTERN.matcher(mTag.group(1));
        if (!mName.find()) {
            return null;
        }
        String name = mName.group(1).trim();
        return name.isEmpty() ? null : name;
    }

    private static String readHeader(File f) {
        byte[] bytes = new byte[2048];
        try (FileInputStream fis = new FileInputStream(f)) {
            int read = fis.read(bytes);
            return read > 0 ? new String(bytes, 0, read, StandardCharsets.UTF_8) : "";
        } catch (IOException ignored) {
            return "";
        }
    }
}

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.xdm.NodeItem;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
import java.io.IOException;
import java.io.Writer;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import java.util.HashMap;
import java.util.Map;
import de.lyca.dagny.runtime.error.XsltException;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Executes test cases using the Dagný XSLT engine and generates a {@link TestReport}.
 */
public final class W3cTestSuiteRunner {

    private final TransformerFactory transformerFactory = new DagnyTransformerFactory();

    private record TemplatesCacheKey(
        String stylesheetKey,
        Map<String, String> staticParams,
        List<SecondaryPackageRef> secondaryPackages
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
            return new TemplatesCacheKey(key, sp, pkgs);
        }
    }

    private final Map<TemplatesCacheKey, Templates> templatesCache = new ConcurrentHashMap<>();
    private final boolean cachingEnabled = Boolean.parseBoolean(System.getProperty("dagny.w3c.cacheTemplates", "true"));

    public void clearCache() {
        templatesCache.clear();
        TransformRuntime.clearAllStylesheetRegistrations();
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
        boolean isFallback = tc.id() != null && tc.id().startsWith("streaming-fallback");
        if (isFallback) {
            de.lyca.dagny.compiler.streaming.StreamabilityChecker.STREAMING_FALLBACK.set(true);
        }
        TransformRuntime.clearUnboundController();
        Transformer transformer = null;
        TemplatesCacheKey cacheKey = cachingEnabled ? TemplatesCacheKey.of(tc) : null;
        try {
            Templates templates = cacheKey != null ? templatesCache.get(cacheKey) : null;
            if (templates == null) {
                DagnyTransformerFactory factory = new DagnyTransformerFactory();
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
                    stylesheetSource = new StreamSource(tc.stylesheetFile());
                    if (tc.stylesheetSystemId() != null) {
                        stylesheetSource.setSystemId(tc.stylesheetSystemId());
                    }
                } else if (tc.stylesheetXml() != null && !tc.stylesheetXml().isEmpty()) {
                    stylesheetSource = tc.stylesheetSystemId() != null
                            ? new StreamSource(new StringReader(tc.stylesheetXml()), tc.stylesheetSystemId())
                            : new StreamSource(new StringReader(tc.stylesheetXml()));
                }

                if (tc.secondaryPackages() != null) {
                    for (var sp : tc.secondaryPackages()) {
                        if (sp.file() != null && sp.file().exists()) {
                            factory.registerPackage(sp.uri(), sp.packageVersion(), sp.file());
                        } else if (sp.content() != null && !sp.content().isEmpty()) {
                            factory.registerPackage(sp.uri(), sp.packageVersion(), sp.content(), sp.systemId());
                        }
                    }
                }

                templates = factory.newTemplates(stylesheetSource);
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

            BoundedStringWriter writer = new BoundedStringWriter(5 * 1024 * 1024);
            StreamSource src = null;
            if (tc.inputFile() != null && tc.inputFile().exists()) {
                src = new StreamSource(tc.inputFile());
                if (tc.inputSystemId() != null) {
                    src.setSystemId(tc.inputSystemId());
                }
            } else if (tc.inputXml() != null && !tc.inputXml().isEmpty()) {
                src = tc.inputSystemId() != null
                        ? new StreamSource(new StringReader(tc.inputXml()), tc.inputSystemId())
                        : new StreamSource(new StringReader(tc.inputXml()));
            }
            InMemoryResultDocumentHandler resultDocHandler = new InMemoryResultDocumentHandler();
            TransformRuntime.setCurrentResultDocumentHandler(resultDocHandler);
            TransformRuntime.clearRecordedMessages();
            TransformRuntime.setAssertionsEnabled(tc.assertionsEnabled());
            TransformRuntime.setDynamicEvaluationEnabled(tc.dynamicEvaluationEnabled());
            if (tc.assertion() != null && tc.assertion().requiresXml()) {
                transformer.setOutputProperty(javax.xml.transform.OutputKeys.METHOD, "xml");
            }

            StreamResult streamResult = new StreamResult(writer);
            if (tc.baseOutputUri() != null) {
                streamResult.setSystemId(tc.baseOutputUri());
                transformer.setParameter("base-output-uri", tc.baseOutputUri());
                TransformRuntime.setBaseOutputUri(tc.baseOutputUri());
            }

            if (tc.collections() != null && transformer instanceof de.lyca.dagny.jaxp.DagnyTransformer dt && dt.controller() != null) {
                for (var entry : tc.collections().entrySet()) {
                    dt.controller().registerCollection(entry.getKey(), entry.getValue());
                }
            }

            if (tc.sourceSelect() != null && !tc.sourceSelect().isEmpty()) {
                try {
                    FlatNodeStore docStore = null;
                    if (tc.inputFile() != null) {
                        docStore = new XmlTreeLoader().load(tc.inputFile().toPath());
                    } else if (tc.inputXml() != null) {
                        docStore = new XmlTreeLoader().load(new StringReader(tc.inputXml()));
                    }
                    if (docStore != null) {
                        var selAst = XPathParser.parse(tc.sourceSelect());
                        Sequence selSeq = XPathEvaluator.eval(selAst, docStore, docStore.getDocumentNode(), Map.of());
                        if (selSeq != null && !selSeq.isEmpty() && selSeq.head() instanceof NodeItem ni) {
                            TransformRuntime.setInitialContextNode(ni.nodeId());
                        }
                    }
                } catch (Exception ignored) {}
            }

            transformer.transform(src, streamResult);

            long duration = System.nanoTime() - start;
            String actual = writer.toString();
            Map<String, String> secondaryDocs = resultDocHandler.getResults();
            List<String> messages = (transformer instanceof de.lyca.dagny.jaxp.DagnyTransformer dt && dt.controller() != null)
                    ? new java.util.ArrayList<>(dt.controller().recordedMessages())
                    : TransformRuntime.getRecordedMessages();

            Sequence rawResult = null;
            if (transformer instanceof DagnyTransformer dt) {
                rawResult = dt.getLastRawResult();
            }
            if (rawResult == null) {
                rawResult = TransformRuntime.getRawResultSequence();
            }
            ResultAssertion assertion = tc.assertion();
            if (assertion != null) {
                if (assertion.matchesSuccess(actual, rawResult, secondaryDocs, messages)) {
                    return TestResult.success(tc.id(), actual, assertion.expectedDescription(), duration);
                } else {
                    String truncatedActual = actual;
                    if (System.getProperty("dagny.w3c.caseFilter") != null && !System.getProperty("dagny.w3c.caseFilter").isEmpty()) {
                        System.err.println("FAILURE_ACTUAL: " + tc.id() + " actual=[" + (actual != null ? actual.replace("\n", "\\n") : "null") + "] expected=[" + (assertion.expectedDescription() != null ? assertion.expectedDescription().replace("\n", "\\n") : "") + "]");
                    }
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
            List<String> messages = TransformRuntime.getRecordedMessages();
            ResultAssertion assertion = tc.assertion();
            if (assertion != null && assertion.matchesError(errorCode, e, messages)) {
                return TestResult.success(tc.id(), "[" + errorCode + "]", assertion.expectedDescription(), duration);
            } else {
                String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                if (System.getProperty("dagny.w3c.caseFilter") != null && !System.getProperty("dagny.w3c.caseFilter").isEmpty()) {
                    System.err.println("FAILURE_ERROR: " + tc.id() + " error=[" + errorCode + " / " + msg + "] expected=[" + (assertion != null ? assertion.expectedDescription() : tc.expectedOutput()) + "]");
                }
                if (msg != null && msg.length() > 500) {
                    msg = msg.substring(0, 500) + "...";
                }
                return TestResult.failure(tc.id(), null,
                        assertion != null ? assertion.expectedDescription() : tc.expectedOutput(),
                        msg, duration);
            }
        } finally {
            if (isFallback) {
                de.lyca.dagny.compiler.streaming.StreamabilityChecker.STREAMING_FALLBACK.set(false);
            }
            if (cacheKey == null) {
                if (transformer instanceof DagnyTransformer dt && dt.compiledStylesheet() != null) {
                    TransformRuntime.unregisterStylesheet(dt.compiledStylesheet().getClass().getName());
                }
            }
            TransformRuntime.cleanupTransform();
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
        if (t instanceof XsltException xe && xe.errorCode() != null) {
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
}

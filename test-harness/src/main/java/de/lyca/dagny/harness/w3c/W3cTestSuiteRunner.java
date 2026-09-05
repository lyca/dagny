package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltException;

import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Executes test cases using the Dagný XSLT engine and generates a {@link TestReport}.
 */
public final class W3cTestSuiteRunner {

    private final TransformerFactory transformerFactory = new DagnyTransformerFactory();

    public TestReport run(List<W3cTestCase> testCases) {
        List<TestResult> results = new ArrayList<>();

        for (W3cTestCase tc : testCases) {
            long start = System.nanoTime();
            try {
                Transformer transformer = transformerFactory.newTransformer(
                        new StreamSource(new StringReader(tc.stylesheetXml()))
                );

                StringWriter writer = new StringWriter();
                transformer.transform(
                        new StreamSource(new StringReader(tc.inputXml() != null && !tc.inputXml().isEmpty() ? tc.inputXml() : "<dummy/>")),
                        new StreamResult(writer)
                );

                long duration = System.nanoTime() - start;
                String actual = writer.toString();

                ResultAssertion assertion = tc.assertion();
                if (assertion != null) {
                    if (assertion.matchesSuccess(actual)) {
                        results.add(TestResult.success(tc.id(), actual, assertion.expectedDescription(), duration));
                    } else {
                        results.add(TestResult.failure(
                                tc.id(), actual, assertion.expectedDescription(),
                                "Output did not match expected result", duration
                        ));
                    }
                } else {
                    results.add(TestResult.success(tc.id(), actual, "", duration));
                }
            } catch (Throwable e) {
                long duration = System.nanoTime() - start;
                String errorCode = extractErrorCode(e);
                ResultAssertion assertion = tc.assertion();
                if (assertion != null && assertion.matchesError(errorCode, e)) {
                    results.add(TestResult.success(tc.id(), "[" + errorCode + "]", assertion.expectedDescription(), duration));
                } else {
                    String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    results.add(TestResult.failure(tc.id(), null,
                            assertion != null ? assertion.expectedDescription() : tc.expectedOutput(),
                            msg, duration));
                }
            }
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
            int bracketStart = msg.indexOf('[');
            int bracketEnd = msg.indexOf(']');
            if (bracketStart >= 0 && bracketEnd > bracketStart) {
                return msg.substring(bracketStart + 1, bracketEnd);
            }
            int colon = msg.indexOf(':');
            if (colon > 0 && colon < 20) {
                return msg.substring(0, colon).trim();
            }
        }
        if (t.getCause() != null && t.getCause() != t) {
            return extractErrorCode(t.getCause());
        }
        return null;
    }
}

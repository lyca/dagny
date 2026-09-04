package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;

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
                        new StreamSource(new StringReader(tc.inputXml())),
                        new StreamResult(writer)
                );

                long duration = System.nanoTime() - start;
                String actual = writer.toString();

                if (matchesExpected(actual, tc.expectedOutput())) {
                    results.add(TestResult.success(tc.id(), actual, tc.expectedOutput(), duration));
                } else {
                    results.add(TestResult.failure(
                            tc.id(), actual, tc.expectedOutput(),
                            "Output did not match expected result", duration
                    ));
                }
            } catch (Exception e) {
                long duration = System.nanoTime() - start;
                results.add(TestResult.failure(tc.id(), null, tc.expectedOutput(), e.getMessage(), duration));
            }
        }

        return new TestReport(results);
    }

    private boolean matchesExpected(String actual, String expected) {
        if (actual == null && expected == null) return true;
        if (actual == null || expected == null) return false;

        String normActual = normalizeXml(actual);
        String normExpected = normalizeXml(expected);

        return normActual.equals(normExpected);
    }

    private String normalizeXml(String xml) {
        return xml.trim()
                .replaceAll(">\\s+<", "><")
                .replaceAll("\\r\\n", "\n")
                .replaceAll("\\r", "\n");
    }
}

package de.lyca.dagny.harness.w3c;

import java.util.Map;

/**
 * Encapsulates a single XSLT 3.0 test case definition from a test catalog.
 */
public record W3cTestCase(
        String id,
        String description,
        String stylesheetXml,
        String inputXml,
        String expectedOutput,
        ResultAssertion assertion,
        String initialTemplate,
        String initialMode,
        Map<String, String> staticParams,
        Map<String, String> dynamicParams,
        String stylesheetSystemId
) {
    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams) {
        this(id, description, stylesheetXml, inputXml, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion) {
        this(id, description, stylesheetXml, inputXml, expectedOutput, assertion, null, null, Map.of(), Map.of(), null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput) {
        this(id, description, stylesheetXml, inputXml, expectedOutput,
                expectedOutput != null && !expectedOutput.isEmpty() ? new XmlAssertion(expectedOutput) : null,
                null, null, Map.of(), Map.of(), null);
    }
}

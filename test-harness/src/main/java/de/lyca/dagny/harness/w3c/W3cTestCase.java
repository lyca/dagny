package de.lyca.dagny.harness.w3c;

/**
 * Encapsulates a single XSLT 3.0 test case definition from a test catalog.
 */
public record W3cTestCase(
        String id,
        String description,
        String stylesheetXml,
        String inputXml,
        String expectedOutput,
        ResultAssertion assertion
) {
    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput) {
        this(id, description, stylesheetXml, inputXml, expectedOutput,
                expectedOutput != null && !expectedOutput.isEmpty() ? new XmlAssertion(expectedOutput) : null);
    }
}

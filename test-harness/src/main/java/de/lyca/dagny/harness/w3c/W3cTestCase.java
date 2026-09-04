package de.lyca.dagny.harness.w3c;

/**
 * Encapsulates a single XSLT 3.0 test case definition from a test catalog.
 */
public record W3cTestCase(
        String id,
        String description,
        String stylesheetXml,
        String inputXml,
        String expectedOutput
) {}

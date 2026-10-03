package de.lyca.dagny.harness.w3c;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;

/**
 * Encapsulates a single XSLT 3.0 test case definition from a test catalog.
 */
public record W3cTestCase(
        String id,
        String description,
        String stylesheetXml,
        File stylesheetFile,
        String inputXml,
        File inputFile,
        String expectedOutput,
        ResultAssertion assertion,
        String initialTemplate,
        String initialMode,
        Map<String, String> staticParams,
        Map<String, String> dynamicParams,
        String stylesheetSystemId,
        String inputSystemId,
        List<SecondaryPackageRef> secondaryPackages,
        boolean assertionsEnabled,
        String baseOutputUri,
        InitialFunctionCall initialFunctionCall
) {
    public record InitialFunctionParam(String select, String as) {}
    public record InitialFunctionCall(String name, List<InitialFunctionParam> params) {}

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, List.of(), true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, List.of(), true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, null, List.of(), true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, null, null, List.of(), true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, null, null, Map.of(), Map.of(), null, null, List.of(), true, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput,
                expectedOutput != null && !expectedOutput.isEmpty() ? new XmlAssertion(expectedOutput) : null,
                null, null, Map.of(), Map.of(), null, null, List.of(), true, null, null);
    }

    @Override
    public String stylesheetXml() {
        if (stylesheetXml != null) return stylesheetXml;
        if (stylesheetFile != null && stylesheetFile.exists()) {
            try {
                return Files.readString(stylesheetFile.toPath());
            } catch (Exception ignored) {}
        }
        return null;
    }

    @Override
    public String inputXml() {
        if (inputXml != null) return inputXml;
        if (inputFile != null && inputFile.exists()) {
            try {
                return Files.readString(inputFile.toPath());
            } catch (Exception ignored) {}
        }
        return null;
    }
}

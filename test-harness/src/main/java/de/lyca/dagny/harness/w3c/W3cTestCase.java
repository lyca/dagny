// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.io.File;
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
        InitialFunctionCall initialFunctionCall,
        String sourceSelect,
        boolean dynamicEvaluationEnabled,
        List<InitialCallParam> initialTemplateParams,
        List<InitialCallParam> initialModeParams,
        Map<String, List<String>> collections,
        Map<String, W3cEnvironmentResolver.SourceRef> sourceParams,
        Map<String, W3cEnvironmentResolver.ResourceRef> resources,
        boolean streamingEnabled,
        boolean backwardsCompatibilityEnabled,
        boolean rawDelivery,
        String initialModeSelect,
        String defaultLanguage,
        boolean streamingFallbackEnabled,
        boolean namespaceAxisEnabled
) {
    public record InitialCallParam(String name, String select, boolean tunnel) {}
    public record InitialFunctionParam(String select, String as) {}
    public record InitialFunctionCall(String name, List<InitialFunctionParam> params) {}

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams, Map<String, W3cEnvironmentResolver.ResourceRef> resources, boolean streamingEnabled, boolean backwardsCompatibilityEnabled, boolean rawDelivery, String initialModeSelect, String defaultLanguage, boolean streamingFallbackEnabled) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, resources, streamingEnabled, backwardsCompatibilityEnabled, rawDelivery, initialModeSelect, defaultLanguage, streamingFallbackEnabled, true);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams, Map<String, W3cEnvironmentResolver.ResourceRef> resources, boolean streamingEnabled, boolean backwardsCompatibilityEnabled, boolean rawDelivery, String initialModeSelect, String defaultLanguage) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, resources, streamingEnabled, backwardsCompatibilityEnabled, rawDelivery, initialModeSelect, defaultLanguage, false);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams, Map<String, W3cEnvironmentResolver.ResourceRef> resources, boolean streamingEnabled, boolean backwardsCompatibilityEnabled, boolean rawDelivery, String initialModeSelect) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, resources, streamingEnabled, backwardsCompatibilityEnabled, rawDelivery, initialModeSelect, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams, Map<String, W3cEnvironmentResolver.ResourceRef> resources, boolean streamingEnabled, boolean backwardsCompatibilityEnabled, boolean rawDelivery) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, resources, streamingEnabled, backwardsCompatibilityEnabled, rawDelivery, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams, Map<String, W3cEnvironmentResolver.ResourceRef> resources) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, resources, true, true, false);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections, Map<String, W3cEnvironmentResolver.SourceRef> sourceParams) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, sourceParams, Map.of(), true, true, false);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams, Map<String, List<String>> collections) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, collections, Map.of(), Map.of(), true, true, false);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled, List<InitialCallParam> initialTemplateParams, List<InitialCallParam> initialModeParams) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, initialTemplateParams, initialModeParams, Map.of(), Map.of());
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect, boolean dynamicEvaluationEnabled) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, dynamicEvaluationEnabled, List.of(), List.of(), Map.of(), Map.of());
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall, String sourceSelect) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, sourceSelect, true);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri, InitialFunctionCall initialFunctionCall) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, initialFunctionCall, null, true);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled, String baseOutputUri) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, baseOutputUri, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages, boolean assertionsEnabled) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, assertionsEnabled, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId, List<SecondaryPackageRef> secondaryPackages) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, secondaryPackages, true, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, File stylesheetFile, String inputXml, File inputFile, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId) {
        this(id, description, stylesheetXml, stylesheetFile, inputXml, inputFile, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, List.of(), true, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId, String inputSystemId) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, inputSystemId, List.of(), true, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams, String stylesheetSystemId) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, stylesheetSystemId, null, List.of(), true, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion, String initialTemplate, String initialMode, Map<String, String> staticParams, Map<String, String> dynamicParams) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, initialTemplate, initialMode, staticParams, dynamicParams, null, null, List.of(), true, null, null, null);
    }

    public W3cTestCase(String id, String description, String stylesheetXml, String inputXml, String expectedOutput, ResultAssertion assertion) {
        this(id, description, stylesheetXml, null, inputXml, null, expectedOutput, assertion, null, null, Map.of(), Map.of(), null, null, List.of(), true, null, null, null);
    }
}

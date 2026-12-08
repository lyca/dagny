// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record ParseContext(
        String baseUri,
        Map<String, String> namespaces,
        String xpathDefaultNamespace,
        String defaultMode,
        boolean expandText,
        String version,
        int importPrecedence,
        int minImportPrecedence,
        boolean isPackage,
        Set<String> extensionNamespaces,
        int templateDepth,
        boolean insideConditionalConstructor,
        List<NamespaceAliasDefinition> namespaceAliases,
        boolean declaredModesRequired,
        Set<String> declaredModeNames,
        Set<String> declaredAccumulators,
        Set<String> usedPackagePrivateFunctions,
        Set<String> usedPackagePrivateTemplates,
        Set<String> usedPackagePrivateVariables,
        Set<String> usedPackagePrivateAttributeSets,
        String defaultCollation,
        Map<Integer, Map<String, String>> attributeOverrides,
        Map<Integer, String> textOverrides,
        Set<Integer> excludedElements,
        boolean inIterate,
        boolean inOverride,
        boolean inFunction,
        List<Map<String, SequenceType>> iterateParamStack,
        SourceLocationIndex sourceLocations
) {
    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Map<Integer, String> textOverrides,
            Set<Integer> excludedElements,
            boolean inIterate,
            boolean inOverride,
            boolean inFunction,
            List<Map<String, SequenceType>> iterateParamStack
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, new SourceLocationIndex());
    }
    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Map<Integer, String> textOverrides,
            Set<Integer> excludedElements,
            boolean inIterate,
            boolean inOverride,
            boolean inFunction
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                List.of());
    }
    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Map<Integer, String> textOverrides,
            Set<Integer> excludedElements,
            boolean inIterate,
            boolean inOverride
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, false);
    }
    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Map<Integer, String> textOverrides,
            Set<Integer> excludedElements,
            boolean inIterate
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, false);
    }

    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Map<Integer, String> textOverrides,
            Set<Integer> excludedElements
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, false);
    }

    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation,
            Map<Integer, Map<String, String>> attributeOverrides,
            Set<Integer> excludedElements
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, null, excludedElements, false);
    }

    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence,
            boolean isPackage,
            Set<String> extensionNamespaces,
            int templateDepth,
            boolean insideConditionalConstructor,
            List<NamespaceAliasDefinition> namespaceAliases,
            boolean declaredModesRequired,
            Set<String> declaredModeNames,
            Set<String> declaredAccumulators,
            Set<String> usedPackagePrivateFunctions,
            Set<String> usedPackagePrivateTemplates,
            Set<String> usedPackagePrivateVariables,
            Set<String> usedPackagePrivateAttributeSets,
            String defaultCollation
    ) {
        this(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                null, null, null);
    }

    public ParseContext(
            String baseUri,
            Map<String, String> namespaces,
            String xpathDefaultNamespace,
            String defaultMode,
            boolean expandText,
            String version,
            int importPrecedence,
            int minImportPrecedence
    ) {
        this(baseUri, namespaces != null ? Map.copyOf(namespaces) : Map.of(),
                xpathDefaultNamespace, defaultMode != null ? defaultMode : "#default",
                expandText, version != null ? version : "3.0",
                importPrecedence, minImportPrecedence,
                false, Set.of(), 0, false,
                List.of(), false, Set.of(), Set.of(),
                Set.of(), Set.of(), Set.of(), Set.of(), null,
                null, null, null);
    }

    public static ParseContext createRoot(String baseUri, Map<String, String> namespaces, String version) {
        return new ParseContext(
                baseUri, namespaces != null ? Map.copyOf(namespaces) : Map.of(),
                null, "#default", false, version != null ? version : "3.0",
                0, 0
        );
    }

    public void recordLocation(Object node, SourceLocation loc) {
        if (sourceLocations != null) {
            sourceLocations.record(node, loc);
        }
    }

    public void recordLocations(List<XsltInstruction> list, int fromIndex, SourceLocation loc) {
        if (sourceLocations != null && list != null && loc != null && loc.isKnown()) {
            for (int i = Math.max(0, fromIndex); i < list.size(); i++) {
                sourceLocations.record(list.get(i), loc);
            }
        }
    }

    public void copyLocation(Object from, Object to) {
        if (sourceLocations != null) {
            sourceLocations.copy(from, to);
        }
    }

    public ParseContext withBaseUri(String newBase) {
        return new ParseContext(newBase, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withNamespaces(Map<String, String> newNamespaces) {
        return new ParseContext(baseUri, newNamespaces != null ? Map.copyOf(newNamespaces) : Map.of(),
                xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withXpathDefaultNamespace(String newXpathDefaultNamespace) {
        return new ParseContext(baseUri, namespaces, newXpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withDefaultMode(String newDefaultMode) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, newDefaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withExpandText(boolean newExpandText) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, newExpandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withVersion(String newVersion) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, newVersion,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withPrecedence(int newImportPrecedence, int newMinImportPrecedence) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                newImportPrecedence, newMinImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withIsPackage(boolean pkg) {
        return withPackage(pkg);
    }

    public ParseContext withPackage(boolean pkg) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, pkg, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withExtensionNamespaces(Set<String> exts) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage,
                exts != null ? Set.copyOf(exts) : Set.of(), templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withTemplateDepth(int depth) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, depth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withInsideConditionalConstructor(boolean inside) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                inside, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withNamespaceAliases(List<NamespaceAliasDefinition> aliases) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, aliases != null ? List.copyOf(aliases) : List.of(),
                declaredModesRequired, declaredModeNames, declaredAccumulators, usedPackagePrivateFunctions,
                usedPackagePrivateTemplates, usedPackagePrivateVariables, usedPackagePrivateAttributeSets,
                defaultCollation, attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withDeclaredModesRequired(boolean required) {
        return withDeclaredModes(required, declaredModeNames);
    }

    public ParseContext withDeclaredModeNames(Set<String> names) {
        return withDeclaredModes(declaredModesRequired, names);
    }

    public ParseContext withDeclaredModes(boolean required, Set<String> names) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, required,
                names != null ? Set.copyOf(names) : Set.of(), declaredAccumulators,
                usedPackagePrivateFunctions, usedPackagePrivateTemplates, usedPackagePrivateVariables,
                usedPackagePrivateAttributeSets, defaultCollation, attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withDeclaredAccumulators(Set<String> accs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                accs != null ? (accs.isEmpty() ? Set.of() : Collections.unmodifiableSet(new HashSet<>(accs))) : Set.of(),
                usedPackagePrivateFunctions, usedPackagePrivateTemplates, usedPackagePrivateVariables,
                usedPackagePrivateAttributeSets, defaultCollation, attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withUsedPackagePrivate(Set<String> funcs, Set<String> tmpls, Set<String> vars, Set<String> attrs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, funcs != null ? Set.copyOf(funcs) : Set.of(),
                tmpls != null ? Set.copyOf(tmpls) : Set.of(), vars != null ? Set.copyOf(vars) : Set.of(),
                attrs != null ? Set.copyOf(attrs) : Set.of(), defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withDefaultCollation(String collation) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, collation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withAttributeOverrides(Map<Integer, Map<String, String>> overrides) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                overrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withTextOverrides(Map<Integer, String> overrides) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, overrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withExcludedElements(Set<Integer> excluded) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excluded, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withInIterate(boolean inIterate) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withInOverride(boolean inOverride) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withInFunction(boolean inFunction) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations);
    }

    public ParseContext withSourceLocations(SourceLocationIndex locs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction, iterateParamStack, locs);
    }

    public ParseContext pushIterateParams(Map<String, SequenceType> params) {
        Map<String, SequenceType> snapshot = params != null ? Collections.unmodifiableMap(new LinkedHashMap<>(params)) : Map.of();
        List<Map<String, SequenceType>> next = new ArrayList<>(iterateParamStack != null ? iterateParamStack.size() + 1 : 1);
        if (iterateParamStack != null) {
            next.addAll(iterateParamStack);
        }
        next.add(snapshot);
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                Collections.unmodifiableList(next), sourceLocations);
    }

    public Map<String, SequenceType> currentIterateParams() {
        return (iterateParamStack == null || iterateParamStack.isEmpty()) ? null : iterateParamStack.getLast();
    }

    public String getAttribute(FlatNodeStore store, int elemId, String name) {
        return LoaderUtils.getAttribute(store, elemId, name, attributeOverrides);
    }

    public String getAttribute(FlatNodeStore store, int elemId, String nsUri, String localName) {
        return LoaderUtils.getAttribute(store, elemId, nsUri, localName, attributeOverrides);
    }

    public boolean hasAttribute(FlatNodeStore store, int elemId, String name) {
        return LoaderUtils.hasAttribute(store, elemId, name, attributeOverrides);
    }

    public boolean hasAttribute(FlatNodeStore store, int elemId, String nsUri, String localName) {
        return LoaderUtils.hasAttribute(store, elemId, nsUri, localName, attributeOverrides);
    }

    public String getText(FlatNodeStore store, int nodeId) {
        if (textOverrides != null && textOverrides.containsKey(nodeId)) {
            return textOverrides.get(nodeId);
        }
        return store.getStringValue(nodeId);
    }

    public boolean isExcluded(int nodeId) {
        return excludedElements != null && excludedElements.contains(nodeId);
    }

    public ParseContext withElementScope(FlatNodeStore store, int elemId) {
        String elemNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, attributeOverrides);
        String activeNs = elemNs != null ? (elemNs.isEmpty() ? null : elemNs) : xpathDefaultNamespace;
        Map<String, String> inScopeNs = store != null && elemId >= 0 ? store.getInScopeNamespaces(elemId) : null;
        Map<String, String> activeNamespaces = namespaces;
        if (inScopeNs != null && !inScopeNs.isEmpty()) {
            activeNamespaces = new HashMap<>(namespaces != null ? namespaces : Map.of());
            activeNamespaces.putAll(inScopeNs);
        }
        return this.withNamespaces(activeNamespaces).withXpathDefaultNamespace(activeNs);
    }

    public static ParseContext root(FlatNodeStore store, int rootNodeId, String baseUri, String version) {
        Map<String, String> ns = (store != null && rootNodeId >= 0) ? store.getInScopeNamespaces(rootNodeId) : Map.of();
        boolean expandText = store != null && rootNodeId >= 0 && LoaderUtils.getInScopeExpandText(store, rootNodeId);
        String defaultCollation = store != null && rootNodeId >= 0 ? LoaderUtils.getInScopeDefaultCollation(store, rootNodeId) : null;
        return new ParseContext(
                baseUri != null ? baseUri : "", ns,
                null, "#default", expandText, version != null ? version : "3.0",
                0, 0
        ).withDefaultCollation(defaultCollation);
    }

    public static ParseContext root(FlatNodeStore store, int rootNodeId) {
        String baseUri = (store != null && rootNodeId >= 0) ? store.getBaseUri(rootNodeId) : null;
        String version = (store != null && rootNodeId >= 0) ? LoaderUtils.extractVersion(store, rootNodeId) : null;
        return root(store, rootNodeId, baseUri, version);
    }
}

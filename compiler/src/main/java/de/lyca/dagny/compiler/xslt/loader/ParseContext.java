// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import de.lyca.dagny.compiler.xslt.model.SourceLocationIndex;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
        SourceLocationIndex sourceLocations,
        InheritedScope inheritedScope
) {
    /**
     * Tracks which ancestor node in a {@link FlatNodeStore} produced the cached {@code namespaces},
     * {@code excludedPrefixes}, and {@code defaultCollation} values so descendants without local
     * overrides can reuse them in O(1) without repeated ancestor walks or map allocations.
     */
    public record InheritedScope(
            FlatNodeStore store,
            int namespacesNodeId,
            int excludedPrefixesNodeId,
            Set<String> excludedPrefixes,
            int defaultCollationNodeId
    ) {
        public static final InheritedScope NONE = new InheritedScope(
                null, NodeStore.NULL_NODE, NodeStore.NULL_NODE, Set.of(), NodeStore.NULL_NODE);

        InheritedScope withNamespacesNode(FlatNodeStore newStore, int newNsNodeId) {
            if (store == newStore && namespacesNodeId == newNsNodeId) {
                return this;
            }
            if (store == newStore) {
                return new InheritedScope(store, newNsNodeId, excludedPrefixesNodeId, excludedPrefixes, defaultCollationNodeId);
            }
            return new InheritedScope(newStore, newNsNodeId, NodeStore.NULL_NODE, Set.of(), NodeStore.NULL_NODE);
        }

        InheritedScope withoutNamespacesNode() {
            return namespacesNodeId == NodeStore.NULL_NODE
                    ? this
                    : new InheritedScope(store, NodeStore.NULL_NODE, excludedPrefixesNodeId, excludedPrefixes, defaultCollationNodeId);
        }

        InheritedScope withoutDefaultCollationNode() {
            return defaultCollationNodeId == NodeStore.NULL_NODE
                    ? this
                    : new InheritedScope(store, namespacesNodeId, excludedPrefixesNodeId, excludedPrefixes, NodeStore.NULL_NODE);
        }
    }

    public ParseContext {
        if (inheritedScope == null) {
            inheritedScope = InheritedScope.NONE;
        }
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
                null, null, null, false, false, false,
                List.of(), new SourceLocationIndex(), InheritedScope.NONE);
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

    public boolean inheritsNamespacesAt(FlatNodeStore store, int nodeId) {
        if (store == null || nodeId < 0 || inheritedScope.store() != store
                || inheritedScope.namespacesNodeId() < 0 || namespaces == null) {
            return false;
        }
        int nsNode = inheritedScope.namespacesNodeId();
        int curr = nodeId;
        while (curr != NodeStore.NULL_NODE) {
            if (curr == nsNode) {
                return true;
            }
            if (store.getNodeKind(curr) == NodeKind.ELEMENT && store.getNsDeclCount(curr) > 0) {
                return false;
            }
            curr = store.getParent(curr);
        }
        return false;
    }

    public Map<String, String> resolveInScopeNamespaces(FlatNodeStore store, int nodeId) {
        if (store == null || nodeId < 0) {
            return namespaces != null ? namespaces : Map.of();
        }
        return inheritsNamespacesAt(store, nodeId) ? namespaces : store.getInScopeNamespaces(nodeId);
    }

    public String resolveDefaultCollation(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0) {
            return defaultCollation;
        }
        if (inheritedScope.store() == store && inheritedScope.defaultCollationNodeId() >= 0 && defaultCollation != null) {
            int stopNode = inheritedScope.defaultCollationNodeId();
            int curr = elemId;
            while (curr != NodeStore.NULL_NODE && curr >= 0) {
                if (curr == stopNode) {
                    return defaultCollation;
                }
                String val = LoaderUtils.extractOwnDefaultCollation(store, curr);
                if (val != null) {
                    return val;
                }
                curr = store.getParent(curr);
            }
        }
        return LoaderUtils.getInScopeDefaultCollation(store, elemId);
    }

    public ParseContext withInheritedRoot(FlatNodeStore store, int rootNodeId) {
        if (store == null || rootNodeId < 0) {
            return this;
        }
        Set<String> rootExcluded = LiteralAndTvtParser.collectElementExcludedPrefixes(store, rootNodeId, this, namespaces);
        int collationNode = defaultCollation != null ? rootNodeId : NodeStore.NULL_NODE;
        InheritedScope scope = new InheritedScope(store, rootNodeId, rootNodeId, rootExcluded, collationNode);
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, scope);
    }

    private Map<String, String> resolveMergedNamespaces(FlatNodeStore store, int elemId) {
        if (store == null || elemId < 0 || inheritsNamespacesAt(store, elemId)) {
            return namespaces;
        }
        Map<String, String> inScopeNs = store.getInScopeNamespaces(elemId);
        if (inheritedScope.store() == store) {
            return inScopeNs.isEmpty() ? Map.of() : Map.copyOf(inScopeNs);
        }
        if (inScopeNs == null || inScopeNs.isEmpty()) {
            return namespaces;
        }
        Map<String, String> merged = new HashMap<>(namespaces != null ? namespaces : Map.of());
        merged.putAll(inScopeNs);
        return Map.copyOf(merged);
    }

    private InheritedScope nextInheritedScope(FlatNodeStore store, int elemId, Map<String, String> nextNamespaces) {
        if (nextNamespaces == namespaces) {
            return inheritedScope;
        }
        if (store != null && elemId >= 0 && inheritedScope.store() == store) {
            return inheritedScope.withNamespacesNode(store, elemId);
        }
        return inheritedScope.withoutNamespacesNode();
    }

    public ParseContext withChildListScope(
            FlatNodeStore store, int parent, boolean newExpandText,
            String newXpathDefaultNs, String newDefaultMode, boolean newInIterate) {
        Map<String, String> nextNs = resolveMergedNamespaces(store, parent);
        InheritedScope nextScope = nextInheritedScope(store, parent, nextNs);
        if (nextNs == namespaces && nextScope == inheritedScope
                && newExpandText == expandText
                && Objects.equals(newXpathDefaultNs, xpathDefaultNamespace)
                && Objects.equals(newDefaultMode, defaultMode)
                && newInIterate == inIterate) {
            return this;
        }
        return new ParseContext(baseUri, nextNs, newXpathDefaultNs, newDefaultMode, newExpandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, newInIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, nextScope);
    }

    public ParseContext withInstructionScope(
            FlatNodeStore store, int elemId, String newBaseUri, String newXpathDefaultNs,
            String newDefaultMode, boolean newExpandText, String newVersion, Set<String> newExtNs) {
        Map<String, String> nextNs = resolveMergedNamespaces(store, elemId);
        InheritedScope nextScope = nextInheritedScope(store, elemId, nextNs);
        Set<String> nextExt = (newExtNs == extensionNamespaces)
                ? extensionNamespaces
                : (newExtNs != null ? Set.copyOf(newExtNs) : Set.of());
        if (nextNs == namespaces && nextScope == inheritedScope
                && Objects.equals(newBaseUri, baseUri)
                && Objects.equals(newXpathDefaultNs, xpathDefaultNamespace)
                && Objects.equals(newDefaultMode, defaultMode)
                && newExpandText == expandText
                && Objects.equals(newVersion, version)
                && nextExt == extensionNamespaces) {
            return this;
        }
        return new ParseContext(newBaseUri, nextNs, newXpathDefaultNs, newDefaultMode, newExpandText, newVersion,
                importPrecedence, minImportPrecedence, isPackage, nextExt, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, nextScope);
    }

    public ParseContext withVarOrParamScope(
            FlatNodeStore store, int elemId, String newBaseUri, String newXpathDefaultNs, boolean newExpandText) {
        Map<String, String> nextNs = resolveMergedNamespaces(store, elemId);
        InheritedScope nextScope = nextInheritedScope(store, elemId, nextNs);
        if (nextNs == namespaces && nextScope == inheritedScope
                && Objects.equals(newBaseUri, baseUri)
                && Objects.equals(newXpathDefaultNs, xpathDefaultNamespace)
                && newExpandText == expandText
                && !inIterate) {
            return this;
        }
        return new ParseContext(newBaseUri, nextNs, newXpathDefaultNs, defaultMode, newExpandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, false, inOverride, inFunction,
                iterateParamStack, sourceLocations, nextScope);
    }

    public ParseContext withBaseUri(String newBase) {
        if (Objects.equals(newBase, baseUri)) return this;
        return new ParseContext(newBase, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withNamespaces(Map<String, String> newNamespaces) {
        if (newNamespaces == namespaces) return this;
        return new ParseContext(baseUri, newNamespaces != null ? Map.copyOf(newNamespaces) : Map.of(),
                xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope.withoutNamespacesNode());
    }

    public ParseContext withXpathDefaultNamespace(String newXpathDefaultNamespace) {
        if (Objects.equals(newXpathDefaultNamespace, xpathDefaultNamespace)) return this;
        return new ParseContext(baseUri, namespaces, newXpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withDefaultMode(String newDefaultMode) {
        if (Objects.equals(newDefaultMode, defaultMode)) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, newDefaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withExpandText(boolean newExpandText) {
        if (newExpandText == expandText) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, newExpandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withVersion(String newVersion) {
        if (Objects.equals(newVersion, version)) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, newVersion,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withPrecedence(int newImportPrecedence, int newMinImportPrecedence) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                newImportPrecedence, newMinImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withIsPackage(boolean pkg) {
        return withPackage(pkg);
    }

    public ParseContext withPackage(boolean pkg) {
        if (pkg == isPackage) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, pkg, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withExtensionNamespaces(Set<String> exts) {
        if (exts == extensionNamespaces) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage,
                exts != null ? Set.copyOf(exts) : Set.of(), templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withTemplateDepth(int depth) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, depth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withInsideConditionalConstructor(boolean inside) {
        if (inside == insideConditionalConstructor) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                inside, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withNamespaceAliases(List<NamespaceAliasDefinition> aliases) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, aliases != null ? List.copyOf(aliases) : List.of(),
                declaredModesRequired, declaredModeNames, declaredAccumulators, usedPackagePrivateFunctions,
                usedPackagePrivateTemplates, usedPackagePrivateVariables, usedPackagePrivateAttributeSets,
                defaultCollation, attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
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
                usedPackagePrivateAttributeSets, defaultCollation, attributeOverrides, textOverrides,
                excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withDeclaredAccumulators(Set<String> accs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                accs != null ? (accs.isEmpty() ? Set.of() : Collections.unmodifiableSet(new HashSet<>(accs))) : Set.of(),
                usedPackagePrivateFunctions, usedPackagePrivateTemplates, usedPackagePrivateVariables,
                usedPackagePrivateAttributeSets, defaultCollation, attributeOverrides, textOverrides,
                excludedElements, inIterate, inOverride, inFunction, iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withUsedPackagePrivate(Set<String> funcs, Set<String> tmpls, Set<String> vars, Set<String> attrs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, funcs != null ? Set.copyOf(funcs) : Set.of(),
                tmpls != null ? Set.copyOf(tmpls) : Set.of(), vars != null ? Set.copyOf(vars) : Set.of(),
                attrs != null ? Set.copyOf(attrs) : Set.of(), defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withDefaultCollation(String collation) {
        if (Objects.equals(collation, defaultCollation)) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, collation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope.withoutDefaultCollationNode());
    }

    public ParseContext withAttributeOverrides(Map<Integer, Map<String, String>> overrides) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                overrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withTextOverrides(Map<Integer, String> overrides) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, overrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withExcludedElements(Set<Integer> excluded) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excluded, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withInIterate(boolean inIterate) {
        if (inIterate == this.inIterate) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withInOverride(boolean inOverride) {
        if (inOverride == this.inOverride) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withInFunction(boolean inFunction) {
        if (inFunction == this.inFunction) return this;
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, inheritedScope);
    }

    public ParseContext withSourceLocations(SourceLocationIndex locs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, locs, inheritedScope);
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
                Collections.unmodifiableList(next), sourceLocations, inheritedScope);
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
        if (textOverrides != null && !textOverrides.isEmpty() && textOverrides.containsKey(nodeId)) {
            return textOverrides.get(nodeId);
        }
        return store.getStringValue(nodeId);
    }

    public boolean isExcluded(int nodeId) {
        return excludedElements != null && !excludedElements.isEmpty() && excludedElements.contains(nodeId);
    }

    public ParseContext withElementScope(FlatNodeStore store, int elemId) {
        String elemNs = LoaderUtils.extractXpathDefaultNamespace(store, elemId, attributeOverrides);
        String activeNs = elemNs != null ? (elemNs.isEmpty() ? null : elemNs) : xpathDefaultNamespace;
        Map<String, String> nextNs = resolveMergedNamespaces(store, elemId);
        InheritedScope nextScope = nextInheritedScope(store, elemId, nextNs);
        if (nextNs == namespaces && nextScope == inheritedScope && Objects.equals(activeNs, xpathDefaultNamespace)) {
            return this;
        }
        return new ParseContext(baseUri, nextNs, activeNs, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation,
                attributeOverrides, textOverrides, excludedElements, inIterate, inOverride, inFunction,
                iterateParamStack, sourceLocations, nextScope);
    }

    public static ParseContext root(FlatNodeStore store, int rootNodeId, String baseUri, String version) {
        Map<String, String> ns = (store != null && rootNodeId >= 0) ? store.getInScopeNamespaces(rootNodeId) : Map.of();
        boolean expandText = store != null && rootNodeId >= 0 && LoaderUtils.getInScopeExpandText(store, rootNodeId);
        String defaultCollation = store != null && rootNodeId >= 0 ? LoaderUtils.getInScopeDefaultCollation(store, rootNodeId) : null;
        return new ParseContext(
                baseUri != null ? baseUri : "", ns,
                null, "#default", expandText, version != null ? version : "3.0",
                0, 0
        ).withDefaultCollation(defaultCollation).withInheritedRoot(store, rootNodeId);
    }

    public static ParseContext root(FlatNodeStore store, int rootNodeId) {
        String baseUri = (store != null && rootNodeId >= 0) ? store.getBaseUri(rootNodeId) : null;
        String version = (store != null && rootNodeId >= 0) ? LoaderUtils.extractVersion(store, rootNodeId) : null;
        return root(store, rootNodeId, baseUri, version);
    }
}

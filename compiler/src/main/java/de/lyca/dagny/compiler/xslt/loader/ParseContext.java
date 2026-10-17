package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.xslt.model.NamespaceAliasDefinition;
import org.w3c.dom.Element;

import java.util.*;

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
        Map<String, Element> declaredAccumulators,
        Set<String> usedPackagePrivateFunctions,
        Set<String> usedPackagePrivateTemplates,
        Set<String> usedPackagePrivateVariables,
        Set<String> usedPackagePrivateAttributeSets,
        String defaultCollation
) {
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
                List.of(), false, Set.of(), Map.of(),
                Set.of(), Set.of(), Set.of(), Set.of(), null);
    }

    public static ParseContext createRoot(String baseUri, Map<String, String> namespaces, String version) {
        return new ParseContext(
                baseUri, namespaces != null ? Map.copyOf(namespaces) : Map.of(),
                null, "#default", false, version != null ? version : "3.0",
                0, 0
        );
    }

    public ParseContext withBaseUri(String newBase) {
        return new ParseContext(newBase, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withNamespaces(Map<String, String> extra) {
        if (extra == null || extra.isEmpty()) return this;
        Map<String, String> merged = new HashMap<>(namespaces);
        merged.putAll(extra);
        return new ParseContext(baseUri, Collections.unmodifiableMap(merged), xpathDefaultNamespace, defaultMode,
                expandText, version, importPrecedence, minImportPrecedence, isPackage, extensionNamespaces,
                templateDepth, insideConditionalConstructor, namespaceAliases, declaredModesRequired,
                declaredModeNames, declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withXpathDefaultNamespace(String newNs) {
        return new ParseContext(baseUri, namespaces, newNs, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withDefaultMode(String newMode) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, newMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withExpandText(boolean newExpandText) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, newExpandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withVersion(String newVersion) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, newVersion,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withPrecedence(int prec, int minPrec) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                prec, minPrec, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withIsPackage(boolean pkg) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, pkg, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withExtensionNamespaces(Set<String> newExt) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, newExt != null ? Set.copyOf(newExt) : Set.of(),
                templateDepth, insideConditionalConstructor, namespaceAliases, declaredModesRequired,
                declaredModeNames, declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withTemplateDepth(int depth) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, depth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withInsideConditionalConstructor(boolean inside) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                inside, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withNamespaceAliases(List<NamespaceAliasDefinition> aliases) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, aliases != null ? List.copyOf(aliases) : List.of(),
                declaredModesRequired, declaredModeNames, declaredAccumulators, usedPackagePrivateFunctions,
                usedPackagePrivateTemplates, usedPackagePrivateVariables, usedPackagePrivateAttributeSets,
                defaultCollation);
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
                usedPackagePrivateAttributeSets, defaultCollation);
    }

    public ParseContext withDeclaredAccumulators(Map<String, Element> accs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                accs != null ? (accs.isEmpty() ? Map.of() : Collections.unmodifiableMap(new HashMap<>(accs))) : Map.of(), usedPackagePrivateFunctions,
                usedPackagePrivateTemplates, usedPackagePrivateVariables, usedPackagePrivateAttributeSets,
                defaultCollation);
    }

    public ParseContext withUsedPackagePrivate(Set<String> funcs, Set<String> tmpls, Set<String> vars, Set<String> attrs) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, funcs != null ? Set.copyOf(funcs) : Set.of(),
                tmpls != null ? Set.copyOf(tmpls) : Set.of(), vars != null ? Set.copyOf(vars) : Set.of(),
                attrs != null ? Set.copyOf(attrs) : Set.of(), defaultCollation);
    }

    public ParseContext withDefaultCollation(String collation) {
        return new ParseContext(baseUri, namespaces, xpathDefaultNamespace, defaultMode, expandText, version,
                importPrecedence, minImportPrecedence, isPackage, extensionNamespaces, templateDepth,
                insideConditionalConstructor, namespaceAliases, declaredModesRequired, declaredModeNames,
                declaredAccumulators, usedPackagePrivateFunctions, usedPackagePrivateTemplates,
                usedPackagePrivateVariables, usedPackagePrivateAttributeSets, collation);
    }

    public static ParseContext root(org.w3c.dom.Element elem, String baseUri, String version) {
        Map<String, String> ns = elem != null ? LoaderUtils.getInScopeNamespaces(elem) : Map.of();
        boolean expandText = elem != null && LoaderUtils.getInScopeExpandText(elem);
        String defaultCollation = elem != null ? LoaderUtils.getInScopeDefaultCollation(elem) : null;
        return new ParseContext(
                baseUri != null ? baseUri : "", ns,
                null, "#default", expandText, version != null ? version : "3.0",
                0, 0
        ).withDefaultCollation(defaultCollation);
    }

}

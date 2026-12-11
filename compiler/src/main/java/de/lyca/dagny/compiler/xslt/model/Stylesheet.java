// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import java.util.LinkedHashMap;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public record Stylesheet(
        String version,
        Map<String, String> namespaces,
        List<TemplateRule> templates,
        List<VariableInstruction> globalVariables,
        List<FunctionDefinition> functions,
        List<ModeDeclaration> modes,
        List<AttributeSetDefinition> attributeSets,
        List<KeyDefinition> keys,
        List<NamespaceAliasDefinition> namespaceAliases,
        List<OutputDefinition> outputs,
        List<CharacterMapDefinition> characterMaps,
        List<WhitespaceRule> whitespaceRules,
        String defaultMode,
        String baseUri,
        de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore,
        boolean isPackage,
        String packageName,
        String packageVersion,
        List<ExposeDeclaration> exposeDeclarations,
        boolean declaredModesRequired,
        List<AccumulatorDefinition> accumulators,
        List<DecimalFormatDefinition> decimalFormats,
        String defaultCollation,
        String globalContextItemUse,
        SequenceType globalContextItemAs,
        boolean libraryGlobalContextItemRequired,
        SourceLocationIndex sourceLocations
) {
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations, boolean declaredModesRequired, List<AccumulatorDefinition> accumulators, List<DecimalFormatDefinition> decimalFormats, String defaultCollation, String globalContextItemUse, SequenceType globalContextItemAs, boolean libraryGlobalContextItemRequired) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired, accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, new SourceLocationIndex());
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations, boolean declaredModesRequired, List<AccumulatorDefinition> accumulators, List<DecimalFormatDefinition> decimalFormats, String defaultCollation) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired, accumulators, decimalFormats, defaultCollation, null, null, false);
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations, boolean declaredModesRequired, List<AccumulatorDefinition> accumulators, List<DecimalFormatDefinition> decimalFormats) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired, accumulators, decimalFormats, null);
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations, boolean declaredModesRequired, List<AccumulatorDefinition> accumulators) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired, accumulators, List.of(), null);
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations, boolean declaredModesRequired) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired, List.of(), List.of());
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore, boolean isPackage, String packageName, String packageVersion, List<ExposeDeclaration> exposeDeclarations) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, isPackage, List.of(), List.of());
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri, de.lyca.dagny.runtime.nodestore.FlatNodeStore stylesheetStore) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, stylesheetStore, false, null, null, List.of(), false, List.of(), List.of());
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode, String baseUri) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, baseUri, null);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, List<WhitespaceRule> whitespaceRules, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, null, null);
    }
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, List<CharacterMapDefinition> characterMaps, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, List<OutputDefinition> outputs, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, List.of(), List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, String defaultMode) {
        this(version, namespaces, templates, globalVariables, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, String defaultMode) {
        this(version, namespaces, templates, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates) {
        this(version, namespaces, templates, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");
    }

    public SourceLocation sourceLocationOf(Object node) {
        if (sourceLocations != null) {
            SourceLocation loc = sourceLocations.get(node);
            if (loc != null && loc.isKnown()) {
                return loc;
            }
        }
        if (node instanceof XsltInstruction xi) {
            return xi.location();
        }
        return null;
    }

    public TemplateRule findTemplateByName(String name) {
        if (templates == null || name == null) return null;
        TemplateRule best = null;
        for (TemplateRule t : templates) {
            if (name.equals(t.name())) {
                if (best == null || t.importPrecedence() > best.importPrecedence() ||
                        (t.importPrecedence() == best.importPrecedence() && !"private".equals(t.visibility()) && "private".equals(best.visibility()))) {
                    best = t;
                }
            }
        }
        if (best != null) return best;
        if ("xsl:initial-template".equals(name)) {
            for (TemplateRule t : templates) {
                if ("Q{http://www.w3.org/1999/XSL/Transform}initial-template".equals(t.name())) {
                    if (best == null || t.importPrecedence() > best.importPrecedence() ||
                            (t.importPrecedence() == best.importPrecedence() && !"private".equals(t.visibility()) && "private".equals(best.visibility()))) {
                        best = t;
                    }
                }
            }
            if (best != null) return best;
        }
        for (TemplateRule t : templates) {
            if (t.name() != null && t.name().contains(":")) {
                String local = t.name().substring(t.name().indexOf(':') + 1);
                if (name.equals(local)) {
                    if (best == null || t.importPrecedence() > best.importPrecedence() ||
                            (t.importPrecedence() == best.importPrecedence() && !"private".equals(t.visibility()) && "private".equals(best.visibility()))) {
                        best = t;
                    }
                }
            }
        }
        for (TemplateRule t : templates) {
            if (t.name() != null && t.name().startsWith("Q{") && t.name().contains("}")) {
                String local = t.name().substring(t.name().indexOf('}') + 1);
                if (name.equals(local)) {
                    if (best == null || t.importPrecedence() > best.importPrecedence() ||
                            (t.importPrecedence() == best.importPrecedence() && !"private".equals(t.visibility()) && "private".equals(best.visibility()))) {
                        best = t;
                    }
                }
            }
        }
        return best;
    }

    public WhitespaceFilter createWhitespaceFilter() {
        if (whitespaceRules == null || whitespaceRules.isEmpty()) {
            return null;
        }
        List<WhitespaceRule> rules = List.copyOf(whitespaceRules);
        return (uri, localName) -> {
            String elementUri = uri != null ? uri : "";
            WhitespaceRule bestRule = null;
            for (WhitespaceRule rule : rules) {
                if (rule.matches(elementUri, localName)) {
                    if (bestRule == null) {
                        bestRule = rule;
                    } else {
                        if (rule.importPrecedence() > bestRule.importPrecedence()) {
                            bestRule = rule;
                        } else if (rule.importPrecedence() == bestRule.importPrecedence()) {
                            if (rule.priority() > bestRule.priority()) {
                                bestRule = rule;
                            } else if (rule.priority() == bestRule.priority()) {
                                if (rule.declarationOrder() >= bestRule.declarationOrder()) {
                                    bestRule = rule;
                                }
                            }
                        }
                    }
                }
            }
            return bestRule != null && bestRule.strip();
        };
    }

    public String resolveNamedOutputFormat(String formatName, Map<String, String> inScopeNs) {
        if (outputs == null || formatName == null) return null;
        for (OutputDefinition out : outputs) {
            if (formatName.equals(out.name())) return out.name();
        }
        // If formatName is Q{uri}local
        if (formatName.startsWith("Q{") && formatName.contains("}")) {
            for (OutputDefinition out : outputs) {
                if (formatName.equals(out.name())) return out.name();
            }
            return null;
        }
        // If formatName is prefix:local
        if (formatName.contains(":")) {
            String pfx = formatName.substring(0, formatName.indexOf(":"));
            String loc = formatName.substring(formatName.indexOf(":") + 1);
            String uri = (inScopeNs != null) ? inScopeNs.get(pfx) : null;
            if (uri != null) {
                String eqName = "Q{" + uri + "}" + loc;
                for (OutputDefinition out : outputs) {
                    if (eqName.equals(out.name())) return out.name();
                }
            }
        }
        return null;
    }

    public boolean hasNamedOutput(String formatName) {
        return resolveNamedOutputFormat(formatName, Map.of()) != null;
    }

    public DecimalFormatDefinition findDecimalFormat(String formatName, Map<String, String> inScopeNs) {
        if (decimalFormats == null || decimalFormats.isEmpty()) {
            return (formatName == null || formatName.isEmpty()) ? DecimalFormatDefinition.DEFAULT : null;
        }
        String resolvedTarget = null;
        if (formatName != null && !formatName.isEmpty()) {
            if (formatName.startsWith("Q{") && formatName.contains("}")) {
                resolvedTarget = formatName;
            } else if (formatName.contains(":")) {
                String pfx = formatName.substring(0, formatName.indexOf(':'));
                String loc = formatName.substring(formatName.indexOf(':') + 1);
                String uri = (inScopeNs != null) ? inScopeNs.get(pfx) : null;
                if (uri == null && stylesheetStore != null) {
                    for (int n = 0; n < stylesheetStore.nodeCount(); n++) {
                        String u = stylesheetStore.getInScopeNamespaces(n).get(pfx);
                        if (u != null) {
                            uri = u;
                            break;
                        }
                    }
                }
                resolvedTarget = uri != null ? "Q{" + uri + "}" + loc : formatName;
            } else {
                resolvedTarget = formatName;
            }
        }

        // Collect all definitions matching the target name
        List<DecimalFormatDefinition> matching = new ArrayList<>();
        for (DecimalFormatDefinition df : decimalFormats) {
            if (resolvedTarget == null) {
                if (df.isDefault()) matching.add(df);
            } else {
                if (resolvedTarget.equals(df.name())) {
                    matching.add(df);
                } else if (df.name() != null && df.name().startsWith("Q{") && resolvedTarget.contains(":")) {
                    // Match prefix:loc to Q{uri}loc
                    String pfx = resolvedTarget.substring(0, resolvedTarget.indexOf(':'));
                    String loc = resolvedTarget.substring(resolvedTarget.indexOf(':') + 1);
                    String uri = (inScopeNs != null) ? inScopeNs.get(pfx) : null;
                    if (uri == null && stylesheetStore != null) {
                        for (int n = 0; n < stylesheetStore.nodeCount(); n++) {
                            String u = stylesheetStore.getInScopeNamespaces(n).get(pfx);
                            if (u != null) {
                                uri = u;
                                break;
                            }
                        }
                    }
                    if (uri != null && df.name().equals("Q{" + uri + "}" + loc)) {
                        matching.add(df);
                    }
                } else if (df.name() != null && !df.name().startsWith("Q{") && resolvedTarget.startsWith("Q{")) {
                    String localOnly = resolvedTarget.substring(resolvedTarget.indexOf('}') + 1);
                    if (df.name().equals(localOnly) || df.name().endsWith(":" + localOnly)) {
                        matching.add(df);
                    }
                }
            }
        }

        if (matching.isEmpty()) {
            return (formatName == null || formatName.isEmpty()) ? DecimalFormatDefinition.DEFAULT : null;
        }

        // Sort descending by import precedence
        matching.sort(Comparator.comparingInt(DecimalFormatDefinition::importPrecedence).reversed());
        int maxPrec = matching.get(0).importPrecedence();

        // Merge properties across precedences (highest precedence first)
        String decimalSep = null;
        String groupingSep = null;
        String infinity = null;
        String minusSign = null;
        String nan = null;
        String percent = null;
        String perMille = null;
        String zeroDigit = null;
        String digit = null;
        String patternSep = null;
        String expSep = null;

        for (DecimalFormatDefinition df : matching) {
            if (decimalSep == null && df.decimalSeparator() != null) decimalSep = df.decimalSeparator();
            if (groupingSep == null && df.groupingSeparator() != null) groupingSep = df.groupingSeparator();
            if (infinity == null && df.infinity() != null) infinity = df.infinity();
            if (minusSign == null && df.minusSign() != null) minusSign = df.minusSign();
            if (nan == null && df.nan() != null) nan = df.nan();
            if (percent == null && df.percent() != null) percent = df.percent();
            if (perMille == null && df.perMille() != null) perMille = df.perMille();
            if (zeroDigit == null && df.zeroDigit() != null) zeroDigit = df.zeroDigit();
            if (digit == null && df.digit() != null) digit = df.digit();
            if (patternSep == null && df.patternSeparator() != null) patternSep = df.patternSeparator();
            if (expSep == null && df.exponentSeparator() != null) expSep = df.exponentSeparator();
        }

        return new DecimalFormatDefinition(
                resolvedTarget,
                decimalSep != null ? decimalSep : ".",
                groupingSep != null ? groupingSep : ",",
                infinity != null ? infinity : "Infinity",
                minusSign != null ? minusSign : "-",
                nan != null ? nan : "NaN",
                percent != null ? percent : "%",
                perMille != null ? perMille : "\u2030",
                zeroDigit != null ? zeroDigit : "0",
                digit != null ? digit : "#",
                patternSep != null ? patternSep : ";",
                expSep != null ? expSep : "e",
                maxPrec
        );
    }

    public OutputProperties effectiveOutputProperties() {
        return effectiveOutputProperties(null, XmlSecurityPolicy.DEFAULT);
    }

    public OutputProperties effectiveOutputProperties(String formatName) {
        return effectiveOutputProperties(formatName, XmlSecurityPolicy.DEFAULT);
    }

    public OutputProperties effectiveOutputProperties(String formatName, XmlSecurityPolicy securityPolicy) {
        if (outputs == null || outputs.isEmpty()) {
            return OutputProperties.DEFAULT;
        }

        List<OutputDefinition> matching = new ArrayList<>();
        for (OutputDefinition out : outputs) {
            if ((formatName == null && out.name() == null) ||
                    (formatName != null && formatName.equals(out.name()))) {
                matching.add(out);
            }
        }

        if (matching.isEmpty()) {
            return OutputProperties.DEFAULT;
        }

        matching.sort(Comparator.comparingInt(OutputDefinition::importPrecedence).reversed());

        Set<String> cdataElements = new HashSet<>();
        String method = null;
        String byteOrderMark = null;
        String doctypePublic = null;
        String doctypeSystem = null;
        String encoding = null;
        String indent = null;
        String mediaType = null;
        String omitXmlDeclaration = null;
        String standalone = null;
        String outVersion = null;
        String escapeUriAttributes = null;
        String includeContentType = null;
        String htmlVersion = null;
        String allowDuplicateNames = null;
        String undeclarePrefixes = null;
        String normalizationForm = null;
        String itemSeparator = null;
        Set<String> suppressIndentation = new HashSet<>();
        String buildTreeStr = null;
        String jsonNodeOutputMethod = null;
        Map<String, String> mergedCharMaps = new LinkedHashMap<>();

        for (OutputDefinition def : matching) {
            var pd = (def.parameterDocument() != null && !def.parameterDocument().isBlank())
                    ? de.lyca.dagny.runtime.serializer.SerializationParameterParser.loadParameterDocument(
                            def.parameterDocument(), def.baseUri() != null ? def.baseUri() : baseUri, null, securityPolicy)
                    : de.lyca.dagny.runtime.serializer.SerializationParameterParser.ParsedParams.EMPTY;
            if (pd.characterMaps() != null) mergedCharMaps.putAll(pd.characterMaps());
            if (def.useCharacterMaps() != null && !def.useCharacterMaps().isEmpty()) {
                mergedCharMaps.putAll(resolveCharacterMaps(def.useCharacterMaps()));
            }
            if (pd.cdataSectionElements() != null) cdataElements.addAll(pd.cdataSectionElements());
            if (def.cdataSectionElements() != null) {
                cdataElements.addAll(def.cdataSectionElements());
            }
            if (pd.suppressIndentation() != null) suppressIndentation.addAll(pd.suppressIndentation());
            if (def.suppressIndentation() != null) {
                suppressIndentation.addAll(def.suppressIndentation());
            }
            if (method == null) method = def.method() != null ? def.method() : pd.method();
            if (byteOrderMark == null) byteOrderMark = def.byteOrderMark() != null ? def.byteOrderMark() : pd.byteOrderMark();
            if (doctypePublic == null) doctypePublic = def.doctypePublic() != null ? def.doctypePublic() : pd.doctypePublic();
            if (doctypeSystem == null) doctypeSystem = def.doctypeSystem() != null ? def.doctypeSystem() : pd.doctypeSystem();
            if (encoding == null) encoding = def.encoding() != null ? def.encoding() : pd.encoding();
            if (indent == null) indent = def.indent() != null ? def.indent() : pd.indent();
            if (mediaType == null) mediaType = def.mediaType() != null ? def.mediaType() : pd.mediaType();
            if (omitXmlDeclaration == null) omitXmlDeclaration = def.omitXmlDeclaration() != null ? def.omitXmlDeclaration() : pd.omitXmlDeclaration();
            if (standalone == null) standalone = def.standalone() != null ? def.standalone() : pd.standalone();
            if (outVersion == null) outVersion = def.version() != null ? def.version() : pd.version();
            if (escapeUriAttributes == null) escapeUriAttributes = def.escapeUriAttributes() != null ? def.escapeUriAttributes() : pd.escapeUriAttributes();
            if (includeContentType == null) includeContentType = def.includeContentType() != null ? def.includeContentType() : pd.includeContentType();
            if (htmlVersion == null) htmlVersion = def.htmlVersion() != null ? def.htmlVersion() : pd.htmlVersion();
            if (allowDuplicateNames == null) allowDuplicateNames = def.allowDuplicateNames() != null ? def.allowDuplicateNames() : pd.allowDuplicateNames();
            if (undeclarePrefixes == null) undeclarePrefixes = def.undeclarePrefixes() != null ? def.undeclarePrefixes() : pd.undeclarePrefixes();
            if (normalizationForm == null) normalizationForm = def.normalizationForm() != null ? def.normalizationForm() : pd.normalizationForm();
            if (itemSeparator == null) itemSeparator = def.itemSeparator() != null ? def.itemSeparator() : pd.itemSeparator();
            if (buildTreeStr == null) buildTreeStr = def.buildTree() != null ? def.buildTree() : pd.buildTree();
            if (jsonNodeOutputMethod == null) jsonNodeOutputMethod = def.jsonNodeOutputMethod() != null ? def.jsonNodeOutputMethod() : pd.jsonNodeOutputMethod();
        }

        Boolean buildTree = null;
        if (buildTreeStr != null) {
            String val = buildTreeStr.trim();
            buildTree = "yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val) || "1".equals(val);
        }

        boolean escapeUri = true;
        if (escapeUriAttributes != null) {
            String val = escapeUriAttributes.trim();
            if ("no".equalsIgnoreCase(val) || "false".equalsIgnoreCase(val) || "0".equals(val)) {
                escapeUri = false;
            }
        }

        boolean incContentType = true;
        if (includeContentType != null) {
            String val = includeContentType.trim();
            if ("no".equalsIgnoreCase(val) || "false".equalsIgnoreCase(val) || "0".equals(val)) {
                incContentType = false;
            }
        }

        boolean allowDup = false;
        if (allowDuplicateNames != null) {
            String val = allowDuplicateNames.trim();
            if ("yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val) || "1".equals(val)) {
                allowDup = true;
            }
        }

        boolean undecl = false;
        if (undeclarePrefixes != null) {
            String val = undeclarePrefixes.trim();
            if ("yes".equalsIgnoreCase(val) || "true".equalsIgnoreCase(val) || "1".equals(val)) {
                undecl = true;
            }
        }

        boolean omitXml;
        if (omitXmlDeclaration != null) {
            omitXml = "yes".equalsIgnoreCase(omitXmlDeclaration);
        } else {
            omitXml = "html".equalsIgnoreCase(method);
        }

        return new OutputProperties(
                method != null ? method : "xml",
                "yes".equalsIgnoreCase(byteOrderMark),
                cdataElements,
                doctypePublic,
                doctypeSystem,
                encoding != null ? encoding : "UTF-8",
                "yes".equalsIgnoreCase(indent),
                mediaType,
                omitXml,
                standalone,
                outVersion != null ? outVersion : "1.0",
                mergedCharMaps,
                escapeUri,
                method != null,
                incContentType,
                htmlVersion,
                allowDup,
                undecl,
                normalizationForm,
                itemSeparator,
                suppressIndentation,
                buildTree,
                jsonNodeOutputMethod
        );
    }

    public Map<String, String> resolveCharacterMaps(List<String> mapNames) {
        if (mapNames == null || mapNames.isEmpty()) {
            return Map.of();
        }

        Map<String, String> result = new LinkedHashMap<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (String mapName : mapNames) {
            collectCharacterMaps(mapName.trim(), result, visiting);
        }
        return result;
    }

    private CharacterMapDefinition findCharacterMap(String mapName) {
        if (characterMaps == null) return null;
        CharacterMapDefinition best = null;
        for (CharacterMapDefinition cmd : characterMaps) {
            if (mapName.equals(cmd.name()) ||
                (cmd.name().contains("}") && mapName.equals(cmd.name().substring(cmd.name().indexOf('}') + 1))) ||
                (cmd.name().contains(":") && mapName.equals(cmd.name().substring(cmd.name().indexOf(':') + 1)))) {
                if (best == null || cmd.importPrecedence() > best.importPrecedence()) {
                    best = cmd;
                }
            }
        }
        return best;
    }

    private void collectCharacterMaps(String mapName, Map<String, String> acc, Set<String> visiting) {
        if (mapName.isEmpty()) return;
        if (!visiting.add(mapName)) {
            throw new de.lyca.dagny.runtime.error.StaticError("XTSE1600", "Circular character-map reference detected: " + mapName);
        }

        CharacterMapDefinition cmd = findCharacterMap(mapName);
        if (cmd == null) {
            throw new de.lyca.dagny.runtime.error.StaticError("XTSE1590", "Character map not found: " + mapName);
        }

        if (cmd.useCharacterMaps() != null) {
            for (String ref : cmd.useCharacterMaps()) {
                collectCharacterMaps(ref.trim(), acc, visiting);
            }
        }
        if (cmd.mappings() != null) {
            acc.putAll(cmd.mappings());
        }

        visiting.remove(mapName);
    }
    public Stylesheet withExposes(List<ExposeDeclaration> exposes) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposes, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withAccumulators(List<AccumulatorDefinition> accs) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accs, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public boolean isBackwardsCompatible() {
        if (version == null) return false;
        try {
            return Double.parseDouble(version) < 2.0;
        } catch (Exception e) {
            return false;
        }
    }

    public Stylesheet withDecimalFormats(List<DecimalFormatDefinition> dfs) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, dfs, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withTemplates(List<TemplateRule> newTemplates) {
        return new Stylesheet(
                version, namespaces, newTemplates, globalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withGlobalVariables(List<VariableInstruction> newGlobalVariables) {
        return new Stylesheet(
                version, namespaces, templates, newGlobalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withFunctions(List<FunctionDefinition> newFunctions) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, newFunctions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withModes(List<ModeDeclaration> newModes) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, newModes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withAttributeSets(List<AttributeSetDefinition> newAttributeSets) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, modes, newAttributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, sourceLocations
        );
    }

    public Stylesheet withSourceLocations(SourceLocationIndex newSourceLocations) {
        return new Stylesheet(
                version, namespaces, templates, globalVariables, functions, modes, attributeSets,
                keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode,
                baseUri, stylesheetStore, isPackage, packageName, packageVersion, exposeDeclarations, declaredModesRequired,
                accumulators, decimalFormats, defaultCollation, globalContextItemUse, globalContextItemAs, libraryGlobalContextItemRequired, newSourceLocations
        );
    }
}

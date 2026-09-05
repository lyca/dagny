package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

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
        String defaultMode
) {
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), List.of(), List.of(), List.of(), "#default");
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables) {
        this(version, namespaces, templates, globalVariables, List.of(), List.of(), List.of(), List.of(), List.of(), "#default");
    }
}

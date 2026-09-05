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
        String defaultMode
) {
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), "#default");
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables) {
        this(version, namespaces, templates, globalVariables, List.of(), List.of(), "#default");
    }
}

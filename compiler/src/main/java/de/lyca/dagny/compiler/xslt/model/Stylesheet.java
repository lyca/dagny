package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

public record Stylesheet(
        String version,
        Map<String, String> namespaces,
        List<TemplateRule> templates,
        List<VariableInstruction> globalVariables,
        List<FunctionDefinition> functions
) {
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables) {
        this(version, namespaces, templates, globalVariables, List.of());
    }
}

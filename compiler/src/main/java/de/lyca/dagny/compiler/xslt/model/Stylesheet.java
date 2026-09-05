package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.serializer.OutputProperties;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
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
        String defaultMode
) {
    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, List<NamespaceAliasDefinition> namespaceAliases, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, List<KeyDefinition> keys, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, List<AttributeSetDefinition> attributeSets, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, attributeSets, List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, List<ModeDeclaration> modes, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, modes, List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions, String defaultMode) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), List.of(), List.of(), List.of(), List.of(), defaultMode);
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables, List<FunctionDefinition> functions) {
        this(version, namespaces, templates, globalVariables, functions, List.of(), List.of(), List.of(), List.of(), List.of(), "#default");
    }

    public Stylesheet(String version, Map<String, String> namespaces, List<TemplateRule> templates, List<VariableInstruction> globalVariables) {
        this(version, namespaces, templates, globalVariables, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");
    }

    public OutputProperties effectiveOutputProperties() {
        return effectiveOutputProperties(null);
    }

    public OutputProperties effectiveOutputProperties(String formatName) {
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

        for (OutputDefinition def : matching) {
            if (def.cdataSectionElements() != null) {
                cdataElements.addAll(def.cdataSectionElements());
            }
            if (method == null && def.method() != null) method = def.method();
            if (byteOrderMark == null && def.byteOrderMark() != null) byteOrderMark = def.byteOrderMark();
            if (doctypePublic == null && def.doctypePublic() != null) doctypePublic = def.doctypePublic();
            if (doctypeSystem == null && def.doctypeSystem() != null) doctypeSystem = def.doctypeSystem();
            if (encoding == null && def.encoding() != null) encoding = def.encoding();
            if (indent == null && def.indent() != null) indent = def.indent();
            if (mediaType == null && def.mediaType() != null) mediaType = def.mediaType();
            if (omitXmlDeclaration == null && def.omitXmlDeclaration() != null) omitXmlDeclaration = def.omitXmlDeclaration();
            if (standalone == null && def.standalone() != null) standalone = def.standalone();
            if (outVersion == null && def.version() != null) outVersion = def.version();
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
                omitXmlDeclaration == null || "yes".equalsIgnoreCase(omitXmlDeclaration),
                standalone,
                outVersion != null ? outVersion : "1.0",
                Map.of()
        );
    }
}

package de.lyca.dagny.compiler.xslt.model;

public record NamespaceAliasDefinition(
        String stylesheetPrefix,
        String resultPrefix,
        String stylesheetUri,
        String resultUri,
        int importPrecedence
) {}

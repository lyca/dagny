package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Set;

public record OutputDefinition(
        String name,
        String method,
        String byteOrderMark,
        Set<String> cdataSectionElements,
        String doctypePublic,
        String doctypeSystem,
        String encoding,
        String indent,
        String mediaType,
        String omitXmlDeclaration,
        String standalone,
        String version,
        List<String> useCharacterMaps,
        int importPrecedence
) {
    public static OutputDefinition defaultDefinition() {
        return new OutputDefinition(
                null, "xml", "no", Set.of(), null, null, "UTF-8", "no", null, "yes", null, "1.0", List.of(), 0
        );
    }
}

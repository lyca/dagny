package de.lyca.dagny.runtime.serializer;

import java.util.Collections;
import java.util.Map;
import java.util.Set;

/**
 * Immutable properties controlling the serialization of XML, HTML, and text output trees.
 */
public record OutputProperties(
        String method,
        boolean byteOrderMark,
        Set<String> cdataSectionElements,
        String doctypePublic,
        String doctypeSystem,
        String encoding,
        boolean indent,
        String mediaType,
        boolean omitXmlDeclaration,
        String standalone,
        String version,
        Map<String, String> characterMaps
) {
    public static final OutputProperties DEFAULT = new OutputProperties(
            "xml",
            false,
            Set.of(),
            null,
            null,
            "UTF-8",
            false,
            null,
            true,
            null,
            "1.0",
            Map.of()
    );

    public OutputProperties {
        if (method == null) method = "xml";
        if (cdataSectionElements == null) cdataSectionElements = Collections.emptySet();
        if (characterMaps == null) characterMaps = Collections.emptyMap();
        if (encoding == null) encoding = "UTF-8";
    }
}

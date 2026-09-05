package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

public record CharacterMapDefinition(
        String name,
        List<String> useCharacterMaps,
        Map<Character, String> mappings,
        int importPrecedence
) {}

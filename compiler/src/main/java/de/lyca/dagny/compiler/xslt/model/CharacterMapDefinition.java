// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.List;
import java.util.Map;

public record CharacterMapDefinition(
        String name,
        List<String> useCharacterMaps,
        Map<String, String> mappings,
        int importPrecedence
) {}

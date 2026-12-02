// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import java.util.Map;

public record RawModeDeclaration(
        String name,
        int importPrecedence,
        String onNoMatch,
        String onMultipleMatch,
        Boolean warningOnNoMatch,
        Boolean warningOnMultipleMatch,
        Boolean streamable,
        String visibility,
        String useAccumulators,
        String typed,
        Map<String, String> inScopeNamespaces
) {}

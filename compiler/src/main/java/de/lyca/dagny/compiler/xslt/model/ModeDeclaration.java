// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import java.util.Set;

public record ModeDeclaration(
        String name,
        String onNoMatch,
        String onMultipleMatch,
        boolean warningOnNoMatch,
        boolean warningOnMultipleMatch,
        boolean streamable,
        String visibility,
        String typed,
        Set<String> useAccumulators,
        boolean eligibleInitialMode,
        boolean isImplicit
) {
    public static final String DEFAULT_ON_NO_MATCH = "text-only-copy";

    public ModeDeclaration(String name, String onNoMatch, String onMultipleMatch,
                           boolean warningOnNoMatch, boolean warningOnMultipleMatch,
                           boolean streamable, String visibility, String typed,
                           Set<String> useAccumulators) {
        this(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch,
                streamable, visibility, typed, useAccumulators, !"private".equals(visibility), false);
    }

    public ModeDeclaration(String name, String onNoMatch) {
        this(name, onNoMatch, "fail", false, true, false, "private", "unspecified", Set.of(), false, false);
    }

    public ModeDeclaration(String name, String onNoMatch, String onMultipleMatch,
                           boolean warningOnNoMatch, boolean warningOnMultipleMatch,
                           boolean streamable, String visibility) {
        this(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch,
                streamable, visibility, "unspecified", Set.of(), !"private".equals(visibility), false);
    }

    public ModeDeclaration withVisibility(String newVisibility) {
        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch,
                streamable, newVisibility, typed, useAccumulators, !"private".equals(newVisibility), isImplicit);
    }

    public ModeDeclaration withVisibility(String newVisibility, boolean eligibleInitial) {
        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch,
                streamable, newVisibility, typed, useAccumulators, eligibleInitial, isImplicit);
    }

    public ModeDeclaration withStreamable(boolean newStreamable) {
        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch,
                newStreamable, visibility, typed, useAccumulators, eligibleInitialMode, isImplicit);
    }
}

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
        Set<String> useAccumulators
) {
    public static final String DEFAULT_ON_NO_MATCH = "text-only-copy";

    public ModeDeclaration(String name, String onNoMatch) {
        this(name, onNoMatch, "fail", false, true, false, "private", "unspecified", Set.of());
    }

    public ModeDeclaration(String name, String onNoMatch, String onMultipleMatch,
                           boolean warningOnNoMatch, boolean warningOnMultipleMatch,
                           boolean streamable, String visibility) {
        this(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch, streamable, visibility, "unspecified", Set.of());
    }

    public ModeDeclaration withVisibility(String newVisibility) {
        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch, streamable, newVisibility, typed, useAccumulators);
    }
}

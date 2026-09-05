package de.lyca.dagny.compiler.xslt.model;

public record ModeDeclaration(
        String name,
        String onNoMatch,
        String onMultipleMatch,
        boolean warningOnNoMatch,
        boolean warningOnMultipleMatch,
        boolean streamable,
        String visibility
) {
    public static final String DEFAULT_ON_NO_MATCH = "text-only-copy";

    public ModeDeclaration(String name, String onNoMatch) {
        this(name, onNoMatch, "fail", false, true, false, "private");
    }
}

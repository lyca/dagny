package de.lyca.dagny.compiler.xslt.loader;

import org.w3c.dom.Element;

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
        Element element
) {}

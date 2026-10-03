package de.lyca.dagny.compiler.xslt.model;

import java.util.List;

public record MergeSourceDefinition(
        String name,
        String forEachItem,
        String forEachSource,
        String select,
        String sortBeforeMerge,
        String streamable,
        String validation,
        List<MergeKeyDefinition> mergeKeys,
        String baseUri
) {
    public MergeSourceDefinition(
            String name,
            String forEachItem,
            String forEachSource,
            String select,
            String sortBeforeMerge,
            String streamable,
            String validation,
            List<MergeKeyDefinition> mergeKeys
    ) {
        this(name, forEachItem, forEachSource, select, sortBeforeMerge, streamable, validation, mergeKeys, null);
    }
}

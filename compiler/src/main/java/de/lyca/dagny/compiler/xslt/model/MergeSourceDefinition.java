// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import java.util.List;

public record MergeSourceDefinition(
        String name,
        String forEachItem,
        XPathNode forEachItemAst,
        String forEachSource,
        XPathNode forEachSourceAst,
        String select,
        XPathNode selectAst,
        String sortBeforeMerge,
        String streamable,
        String validation,
        List<MergeKeyDefinition> mergeKeys,
        String baseUri,
        String useAccumulators
) {
    public MergeSourceDefinition(
            String name,
            String forEachItem,
            XPathNode forEachItemAst,
            String forEachSource,
            XPathNode forEachSourceAst,
            String select,
            XPathNode selectAst,
            String sortBeforeMerge,
            String streamable,
            String validation,
            List<MergeKeyDefinition> mergeKeys,
            String baseUri
    ) {
        this(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst, select, selectAst, sortBeforeMerge, streamable, validation, mergeKeys, baseUri, null);
    }

    public MergeSourceDefinition(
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
        this(name, forEachItem, null, forEachSource, null, select, null, sortBeforeMerge, streamable, validation, mergeKeys, baseUri, null);
    }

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
        this(name, forEachItem, null, forEachSource, null, select, null, sortBeforeMerge, streamable, validation, mergeKeys, null, null);
    }

    public MergeSourceDefinition withStreamable(String newStreamable) {
        return new MergeSourceDefinition(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst,
                select, selectAst, sortBeforeMerge, newStreamable, validation, mergeKeys, baseUri, useAccumulators);
    }
}

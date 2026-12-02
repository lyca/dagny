// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.runtime.nodestore.NodeKind;

/**
 * Encapsulates the static classification of a template pattern AST.
 */
public record PatternClassification(
        byte targetNodeKind,
        BucketKind bucketKind,
        boolean isNameSpecific,
        String prefix,
        String localName,
        String uri,
        int fingerprint,
        int nameCode
) {
    public boolean isElement() {
        return targetNodeKind == NodeKind.ELEMENT;
    }

    public boolean isAttribute() {
        return targetNodeKind == NodeKind.ATTRIBUTE;
    }

    public boolean isDocument() {
        return targetNodeKind == NodeKind.DOCUMENT;
    }

    public boolean isText() {
        return targetNodeKind == NodeKind.TEXT;
    }

    public boolean isComment() {
        return targetNodeKind == NodeKind.COMMENT;
    }

    public boolean isProcessingInstruction() {
        return targetNodeKind == NodeKind.PROCESSING_INSTRUCTION;
    }

    public boolean isNamespace() {
        return targetNodeKind == NodeKind.NAMESPACE;
    }

    public boolean isAnyNode() {
        return targetNodeKind == NodeKind.ANY;
    }
}

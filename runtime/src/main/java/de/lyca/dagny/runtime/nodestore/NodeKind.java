// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

/**
 * Primitive node kinds in the XPath Data Model (XDM).
 * Represented as byte constants for zero-overhead checks.
 */
public final class NodeKind {

    public static final byte ANY = -1;
    public static final byte DOCUMENT = 0;
    public static final byte ELEMENT = 1;
    public static final byte ATTRIBUTE = 2;
    public static final byte TEXT = 3;
    public static final byte COMMENT = 4;
    public static final byte PROCESSING_INSTRUCTION = 5;
    public static final byte NAMESPACE = 6;

    private NodeKind() {
    }

    public static String toString(byte kind) {
        return switch (kind) {
            case ANY -> "node";
            case DOCUMENT -> "document";
            case ELEMENT -> "element";
            case ATTRIBUTE -> "attribute";
            case TEXT -> "text";
            case COMMENT -> "comment";
            case PROCESSING_INSTRUCTION -> "processing-instruction";
            case NAMESPACE -> "namespace";
            default -> "unknown(" + kind + ")";
        };
    }
}

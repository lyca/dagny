// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

/**
 * High-level bucket category for template rule classification at compile time.
 */
public enum BucketKind {
    /** Specific element with known fingerprint / nameCode, e.g. match="para". */
    ELEMENT_SPECIFIC,

    /** Generic element wildcard or partial wildcard, e.g. match="*", match="element()", match="*:item". */
    ELEMENT_WILDCARD,

    /** Specific attribute with known fingerprint / nameCode, e.g. match="@id". */
    ATTRIBUTE_SPECIFIC,

    /** Generic attribute wildcard, e.g. match="@*", match="attribute()". */
    ATTRIBUTE_WILDCARD,

    /** Text node test, e.g. match="text()". */
    TEXT,

    /** Root or document node test, e.g. match="/", match="document-node()". */
    DOCUMENT,

    /** Comment node test, e.g. match="comment()". */
    COMMENT,

    /** Processing instruction node test, e.g. match="processing-instruction()". */
    PROCESSING_INSTRUCTION,

    /** Namespace node test, e.g. match="namespace-node()". */
    NAMESPACE,

    /** Any node or universal match, e.g. match="node()", match=".", variable reference. */
    ANY_NODE
}

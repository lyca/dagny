// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.Objects;

public record VariableRefExpr(
        StructuredQName qname,
        int slotIndex,
        SourceLocation location,
        SequenceType staticType
) implements XPathNode {

    public VariableRefExpr {
        Objects.requireNonNull(qname, "qname must not be null");
        location = location != null ? location : SourceLocation.UNKNOWN;
        staticType = staticType != null ? staticType : SequenceType.ITEM_STAR;
    }

    public VariableRefExpr(StructuredQName qname, int slotIndex, SourceLocation location) {
        this(qname, slotIndex, location, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(StructuredQName qname, int slotIndex) {
        this(qname, slotIndex, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(StructuredQName qname) {
        this(qname, -1, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String prefix, String namespaceUri, String localName, SourceLocation location, SequenceType staticType) {
        this(StructuredQName.of(prefix != null ? prefix : "", namespaceUri != null ? namespaceUri : "", Objects.requireNonNull(localName, "localName must not be null")), -1, location, staticType);
    }

    public VariableRefExpr(String prefix, String namespaceUri, String localName, SourceLocation location) {
        this(prefix, namespaceUri, localName, location, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String prefix, String namespaceUri, String localName) {
        this(prefix, namespaceUri, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String prefix, String localName) {
        this(prefix, null, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public VariableRefExpr(String localName) {
        this(null, null, localName, SourceLocation.UNKNOWN, SequenceType.ITEM_STAR);
    }

    public String prefix() {
        return qname.prefix().isEmpty() ? null : qname.prefix();
    }

    public String namespaceUri() {
        return qname.uri().isEmpty() ? null : qname.uri();
    }

    public String localName() {
        return qname.localName();
    }

    public String name() {
        return qname.prefix().isEmpty() ? qname.localName() : qname.prefix() + ":" + qname.localName();
    }

    public String eqName() {
        return qname.eqName();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof VariableRefExpr that)) return false;
        return Objects.equals(qname, that.qname)
                && Objects.equals(qname.prefix(), that.qname.prefix())
                && (slotIndex < 0 || that.slotIndex < 0 || slotIndex == that.slotIndex);
    }

    @Override
    public int hashCode() {
        return Objects.hash(qname);
    }
}

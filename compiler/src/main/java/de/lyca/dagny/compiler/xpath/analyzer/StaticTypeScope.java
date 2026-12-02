// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.type.SequenceType;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Lexical scope managing static types of variables.
 */
public final class StaticTypeScope {

    private final StaticTypeScope parent;
    private final Map<Integer, SequenceType> typesBySlot = new HashMap<>();
    private final Map<StructuredQName, SequenceType> typesByQName = new HashMap<>();
    private final Map<String, SequenceType> typesByName = new HashMap<>();

    public StaticTypeScope() {
        this(null);
    }

    public StaticTypeScope(StaticTypeScope parent) {
        this.parent = parent;
    }

    public StaticTypeScope createChildScope() {
        return new StaticTypeScope(this);
    }

    public void bindVariable(int slot, SequenceType type) {
        Objects.requireNonNull(type, "type must not be null");
        typesBySlot.put(slot, type);
    }

    public void bindVariable(StructuredQName qname, SequenceType type) {
        Objects.requireNonNull(qname, "qname must not be null");
        Objects.requireNonNull(type, "type must not be null");
        typesByQName.put(qname, type);
        if (qname.uri().isEmpty()) {
            typesByName.put(qname.localName(), type);
        } else {
            typesByName.put(qname.eqName(), type);
            if (!qname.prefix().isEmpty()) {
                typesByName.put(qname.lexicalName(), type);
            }
        }
    }

    public void bindVariable(int slot, StructuredQName qname, SequenceType type) {
        bindVariable(slot, type);
        if (qname != null) {
            bindVariable(qname, type);
        }
    }

    public void bindVariable(String name, SequenceType type) {
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(type, "type must not be null");
        String n = name.startsWith("$") ? name.substring(1) : name;
        typesByName.put(n, type);
    }

    public SequenceType lookupType(int slot, StructuredQName qname) {
        if (slot >= 0) {
            SequenceType type = typesBySlot.get(slot);
            if (type != null) {
                return type;
            }
        }
        if (qname != null) {
            SequenceType type = typesByQName.get(qname);
            if (type != null) {
                return type;
            }
            if (qname.uri().isEmpty()) {
                type = typesByName.get(qname.localName());
                if (type != null) {
                    return type;
                }
            } else {
                type = typesByName.get(qname.eqName());
                if (type != null) {
                    return type;
                }
                if (!qname.prefix().isEmpty()) {
                    type = typesByName.get(qname.lexicalName());
                    if (type != null) {
                        return type;
                    }
                }
            }
        }
        if (parent != null) {
            return parent.lookupType(slot, qname);
        }
        return SequenceType.ITEM_STAR;
    }

    public SequenceType lookupType(int slot) {
        return lookupType(slot, null);
    }

    public SequenceType lookupType(StructuredQName qname) {
        return lookupType(-1, qname);
    }

    public StaticTypeScope parent() {
        return parent;
    }
}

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

    public static final StaticTypeScope EMPTY = new StaticTypeScope(null, true);

    private final StaticTypeScope parent;
    private final boolean immutable;
    private Map<Integer, SequenceType> typesBySlot;
    private Map<StructuredQName, SequenceType> typesByQName;
    private Map<String, SequenceType> typesByName;

    public StaticTypeScope() {
        this(null, false);
    }

    public StaticTypeScope(StaticTypeScope parent) {
        this(parent, false);
    }

    private StaticTypeScope(StaticTypeScope parent, boolean immutable) {
        this.parent = parent;
        this.immutable = immutable;
    }

    public StaticTypeScope createChildScope() {
        return new StaticTypeScope(this, false);
    }

    private void ensureMutable() {
        if (immutable) {
            throw new UnsupportedOperationException("Cannot bind variables on immutable StaticTypeScope");
        }
    }

    public void bindVariable(int slot, SequenceType type) {
        ensureMutable();
        Objects.requireNonNull(type, "type must not be null");
        if (typesBySlot == null) {
            typesBySlot = new HashMap<>(4);
        }
        typesBySlot.put(slot, type);
    }

    public void bindVariable(StructuredQName qname, SequenceType type) {
        ensureMutable();
        Objects.requireNonNull(qname, "qname must not be null");
        Objects.requireNonNull(type, "type must not be null");
        if (typesByQName == null) {
            typesByQName = new HashMap<>(4);
        }
        if (typesByName == null) {
            typesByName = new HashMap<>(4);
        }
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
        ensureMutable();
        Objects.requireNonNull(name, "name must not be null");
        Objects.requireNonNull(type, "type must not be null");
        if (typesByName == null) {
            typesByName = new HashMap<>(4);
        }
        String n = name.startsWith("$") ? name.substring(1) : name;
        typesByName.put(n, type);
    }

    public SequenceType lookupType(int slot, StructuredQName qname) {
        if (slot >= 0 && typesBySlot != null) {
            SequenceType type = typesBySlot.get(slot);
            if (type != null) {
                return type;
            }
        }
        if (qname != null) {
            if (typesByQName != null) {
                SequenceType type = typesByQName.get(qname);
                if (type != null) {
                    return type;
                }
            }
            if (typesByName != null) {
                SequenceType type;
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

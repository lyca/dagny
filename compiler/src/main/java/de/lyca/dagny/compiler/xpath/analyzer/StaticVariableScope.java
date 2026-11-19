package de.lyca.dagny.compiler.xpath.analyzer;

import de.lyca.dagny.runtime.error.StructuredQName;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lexical variable scope managing variable bindings and slot allocation.
 */
public final class StaticVariableScope {
    private final StaticVariableScope parent;
    private final Map<StructuredQName, Integer> variables = new HashMap<>();
    private final Map<String, Integer> variablesByName = new HashMap<>();
    private final AtomicInteger slotCounter;

    public StaticVariableScope() {
        this(null, new AtomicInteger(0));
    }

    public StaticVariableScope(int initialSlot) {
        this(null, new AtomicInteger(initialSlot));
    }

    private StaticVariableScope(StaticVariableScope parent, AtomicInteger slotCounter) {
        this.parent = parent;
        this.slotCounter = slotCounter;
    }

    public StaticVariableScope createChildScope() {
        return new StaticVariableScope(this, this.slotCounter);
    }

    /**
     * Creates a child scope that retains lexical parent lookup (e.g. globals)
     * while resetting local slot allocation to start at 0.
     */
    public StaticVariableScope createIsolatedChildScope() {
        return new StaticVariableScope(this, new AtomicInteger(0));
    }

    public int declareVariable(StructuredQName qname) {
        Objects.requireNonNull(qname, "qname must not be null");
        int slot = slotCounter.getAndIncrement();
        registerBinding(qname, slot);
        return slot;
    }

    /**
     * Reserves the next slot index while still resolving references by name ({@code -1})
     * until codegen emits runtime slot bindings for that instruction kind.
     */
    public int reserveNamedVariableSlot(StructuredQName qname) {
        Objects.requireNonNull(qname, "qname must not be null");
        int slot = slotCounter.getAndIncrement();
        registerBinding(qname, -1);
        return slot;
    }

    /**
     * Declares an XSLT-bound variable (e.g. {@code <xsl:variable>} / {@code <xsl:param>})
     * that is resolved dynamically by name at runtime rather than via a numeric frame slot.
     */
    public void declareNamedVariable(StructuredQName qname) {
        Objects.requireNonNull(qname, "qname must not be null");
        registerBinding(qname, -1);
    }

    private void registerBinding(StructuredQName qname, int slot) {
        variables.put(qname, slot);
        if (qname.uri().isEmpty()) {
            variablesByName.put(qname.localName(), slot);
        } else {
            variablesByName.put(qname.eqName(), slot);
            if (!qname.prefix().isEmpty()) {
                variablesByName.put(qname.lexicalName(), slot);
            }
        }
    }

    public int declareVariable(String name) {
        Objects.requireNonNull(name, "name must not be null");
        String n = name.startsWith("$") ? name.substring(1) : name;
        StructuredQName qname = parseQName(n);
        return declareVariable(qname);
    }

    public OptionalInt lookupSlot(StructuredQName qname) {
        if (qname == null) {
            return OptionalInt.empty();
        }
        Integer slot = variables.get(qname);
        if (slot != null) {
            return OptionalInt.of(slot);
        }
        if (qname.uri().isEmpty()) {
            slot = variablesByName.get(qname.localName());
            if (slot != null) {
                return OptionalInt.of(slot);
            }
        } else {
            slot = variablesByName.get(qname.eqName());
            if (slot != null) {
                return OptionalInt.of(slot);
            }
            if (!qname.prefix().isEmpty()) {
                slot = variablesByName.get(qname.lexicalName());
                if (slot != null) {
                    return OptionalInt.of(slot);
                }
            }
        }
        if (parent != null) {
            return parent.lookupSlot(qname);
        }
        return OptionalInt.empty();
    }

    public boolean isDeclared(StructuredQName qname) {
        return lookupSlot(qname).isPresent();
    }

    public boolean isDeclared(String name) {
        String n = name.startsWith("$") ? name.substring(1) : name;
        return isDeclared(parseQName(n));
    }

    public int nextSlot() {
        return slotCounter.get();
    }

    public int totalSlots() {
        return slotCounter.get();
    }

    public StaticVariableScope parent() {
        return parent;
    }

    public Map<StructuredQName, Integer> variables() {
        return Collections.unmodifiableMap(variables);
    }

    private static StructuredQName parseQName(String name) {
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return StructuredQName.of("", name.substring(2, close), name.substring(close + 1));
            }
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            return StructuredQName.of(name.substring(0, colon), "", name.substring(colon + 1));
        }
        return StructuredQName.of("", "", name);
    }
}

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Execution frame representing variable slots, lexical scopes, and parameter bindings.
 * Supports both fast array slot-based variables and named dynamic lookup.
 */
public final class Frame {

    private Sequence[] slots;
    private final Map<String, Sequence> namedVariables = new HashMap<>();
    private final Map<String, Sequence> parameters = new HashMap<>();
    private final Map<String, Sequence> tunnelParameters;
    private final Frame parent;

    public Frame(Frame parent, int initialSlotCapacity, Map<String, Sequence> initialParams, Map<String, Sequence> tunnelParams) {
        this.parent = parent;
        this.slots = new Sequence[Math.max(16, initialSlotCapacity)];
        if (initialParams != null && !initialParams.isEmpty()) {
            this.parameters.putAll(initialParams);
        }
        if (tunnelParams != null) {
            this.tunnelParameters = new HashMap<>(tunnelParams);
        } else if (parent != null) {
            this.tunnelParameters = parent.tunnelParameters;
        } else {
            this.tunnelParameters = new HashMap<>();
        }
    }

    public Frame(Frame parent, int initialSlotCapacity) {
        this(parent, initialSlotCapacity, null, null);
    }

    public Frame(Frame parent) {
        this(parent, 16, null, null);
    }

    public Frame() {
        this(null, 16, null, null);
    }

    /**
     * Parent (enclosing) frame in the call / scope stack.
     */
    public Frame parent() {
        return parent;
    }

    /**
     * Sets variable value at the given slot index. Dynamically expands slot array if needed.
     */
    public void setSlot(int slot, Sequence value) {
        if (slot >= slots.length) {
            slots = Arrays.copyOf(slots, Math.max(slot + 1, slots.length * 2));
        }
        slots[slot] = value;
    }

    /**
     * Looks up variable value at the given slot index.
     */
    public Sequence getSlot(int slot) {
        if (slot >= 0 && slot < slots.length) {
            return slots[slot];
        }
        return null;
    }

    /**
     * Binds a named variable into this frame. Supports Clark notation and local-name fallbacks.
     */
    public void setVariable(String name, Sequence value) {
        namedVariables.put(name, value);
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                namedVariables.putIfAbsent(local, value);
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                namedVariables.putIfAbsent(local, value);
            }
        }
    }

    /**
     * Looks up a named variable in this frame, delegating to parent frames if not present.
     */
    public Sequence getVariable(String name) {
        for (Frame curr = this; curr != null; curr = curr.parent) {
            Sequence val = curr.namedVariables.get(name);
            if (val != null) {
                return val;
            }
            if (name != null) {
                if (name.startsWith("Q{") && name.contains("}")) {
                    // explicitly qualified EQName: do not fallback to unqualified local name
                } else if (name.contains(":")) {
                    val = curr.namedVariables.get(name.substring(name.indexOf(':') + 1));
                    if (val != null) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Checks whether a variable with the given name is defined in this or enclosing frames.
     */
    public boolean hasVariable(String name) {
        return getVariable(name) != null;
    }

    /**
     * Sets a template/function parameter in this frame.
     */
    public void setParam(String name, Sequence value) {
        parameters.put(name, value);
    }

    /**
     * Gets a template/function parameter from this frame.
     */
    public Sequence getParam(String name) {
        return parameters.get(name);
    }

    /**
     * Returns an unmodifiable view of all parameters in this frame.
     */
    public Map<String, Sequence> getParameters() {
        return Map.copyOf(parameters);
    }

    /**
     * Sets a tunnel parameter into the tunnel parameter map.
     */
    public void setTunnelParam(String name, Sequence value) {
        tunnelParameters.put(name, value);
    }

    /**
     * Gets a tunnel parameter.
     */
    public Sequence getTunnelParam(String name) {
        return tunnelParameters.get(name);
    }

    /**
     * Returns an unmodifiable view of all tunnel parameters in this frame.
     */
    public Map<String, Sequence> getTunnelParameters() {
        return Map.copyOf(tunnelParameters);
    }

    /**
     * Returns a snapshot map of all visible named variables across this frame and all parent frames.
     */
    public Map<String, Sequence> allVariables() {
        Map<String, Sequence> result = new HashMap<>();
        if (parent != null) {
            result.putAll(parent.allVariables());
        }
        result.putAll(namedVariables);
        return result;
    }
}

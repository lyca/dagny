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
    private final boolean scopeFrame;

    public Frame(Frame parent, int initialSlotCapacity, Map<String, Sequence> initialParams, Map<String, Sequence> tunnelParams) {
        this(parent, initialSlotCapacity, initialParams, tunnelParams, false);
    }

    public Frame(Frame parent, int initialSlotCapacity, boolean scopeFrame) {
        this(parent, initialSlotCapacity, null, null, scopeFrame);
    }

    private Frame(Frame parent, int initialSlotCapacity, Map<String, Sequence> initialParams, Map<String, Sequence> tunnelParams, boolean scopeFrame) {
        this.parent = parent;
        this.scopeFrame = scopeFrame;
        this.slots = new Sequence[Math.max(16, initialSlotCapacity)];
        if (initialParams != null && !initialParams.isEmpty()) {
            for (Map.Entry<String, Sequence> entry : initialParams.entrySet()) {
                setParam(entry.getKey(), entry.getValue());
            }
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
        this(parent, initialSlotCapacity, null, null, false);
    }

    public Frame(Frame parent) {
        this(parent, 16, null, null, false);
    }

    public Frame() {
        this(null, 16, null, null, false);
    }

    public static Frame forClosure(Frame parent, Sequence[] capturedSlots, Map<String, Sequence> capturedVars, int minSlots) {
        int cap = Math.max(16, Math.max(minSlots, capturedSlots != null ? capturedSlots.length : 0));
        Frame f = new Frame(parent, cap);
        if (capturedSlots != null && capturedSlots.length > 0) {
            System.arraycopy(capturedSlots, 0, f.slots, 0, capturedSlots.length);
        }
        if (capturedVars != null && !capturedVars.isEmpty()) {
            f.namedVariables.putAll(capturedVars);
        }
        return f;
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
     * Looks up variable value at the given slot index, delegating to parent scope frames
     * within the same template/function invocation when unbound in the current scope frame.
     */
    public Sequence getSlot(int slot) {
        if (slot < 0) {
            return null;
        }
        if (slot < slots.length && slots[slot] != null) {
            return slots[slot];
        }
        if (scopeFrame && parent != null) {
            return parent.getSlot(slot);
        }
        return null;
    }

    /**
     * Returns a shallow snapshot copy of visible variable slots across this frame and enclosing scope frames.
     */
    public Sequence[] slotsSnapshot() {
        if (scopeFrame && parent != null) {
            Sequence[] parentSnap = parent.slotsSnapshot();
            if (parentSnap == null) {
                return slots != null ? slots.clone() : null;
            }
            int len = Math.max(parentSnap.length, slots != null ? slots.length : 0);
            Sequence[] merged = Arrays.copyOf(parentSnap, len);
            if (slots != null) {
                for (int i = 0; i < slots.length; i++) {
                    if (slots[i] != null) {
                        merged[i] = slots[i];
                    }
                }
            }
            return merged;
        }
        return slots != null ? slots.clone() : null;
    }

    /**
     * Binds a named variable into this frame. Supports Clark notation and local-name fallbacks.
     */
    public void setVariable(String name, Sequence value) {
        namedVariables.put(name, value);
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                namedVariables.putIfAbsent("*:" + local, value);
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                namedVariables.putIfAbsent("*:" + local, value);
            }
        }
    }

    /**
     * Looks up a named variable in this frame, delegating to parent frames if not present.
     */
    public Sequence getVariable(String name) {
        for (Frame curr = this; curr != null; curr = curr.parent) {
            Sequence val = curr.namedVariables.get(name);
            if (val == null) {
                val = curr.parameters.get(name);
            }
            if (val != null) {
                return val;
            }
            if (name != null) {
                if (name.startsWith("Q{") && name.contains("}")) {
                    // explicitly qualified EQName: do not fallback to unqualified local name
                } else if (name.contains(":")) {
                    String local = name.substring(name.indexOf(':') + 1);
                    val = curr.namedVariables.get("*:" + local);
                    if (val == null) {
                        val = curr.namedVariables.get(local);
                    }
                    if (val == null) {
                        val = curr.parameters.get("*:" + local);
                    }
                    if (val == null) {
                        val = curr.parameters.get(local);
                    }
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
     * Checks whether a variable is locally defined in this frame.
     */
    public boolean hasLocalVariable(String name) {
        if (namedVariables.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                if (namedVariables.containsKey(local)) return true;
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                if (namedVariables.containsKey(local)) return true;
            }
        }
        return false;
    }

    /**
     * Checks whether a parameter was passed directly to this frame.
     */
    public boolean hasLocalParam(String name) {
        if (parameters.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                if (parameters.containsKey(local)) return true;
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                if (parameters.containsKey(local)) return true;
            }
        }
        return false;
    }

    /**
     * Sets a template/function parameter in this frame.
     */
    public void setParam(String name, Sequence value) {
        parameters.put(name, value);
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                parameters.putIfAbsent(local, value);
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                parameters.putIfAbsent(local, value);
            }
        }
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
     * Returns an unmodifiable view of all named variables defined directly in this frame.
     */
    public Map<String, Sequence> getNamedVariables() {
        return Map.copyOf(namedVariables);
    }

    /**
     * Sets a tunnel parameter into the tunnel parameter map.
     */
    public void setTunnelParam(String name, Sequence value) {
        tunnelParameters.put(name, value);
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                tunnelParameters.putIfAbsent("*:" + local, value);
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                tunnelParameters.putIfAbsent("*:" + local, value);
            }
        }
    }

    /**
     * Gets a tunnel parameter.
     */
    public Sequence getTunnelParam(String name) {
        Sequence val = tunnelParameters.get(name);
        if (val == null && name != null && name.contains(":")) {
            String local = name.substring(name.indexOf(':') + 1);
            val = tunnelParameters.get("*:" + local);
        }
        return val;
    }

    /**
     * Returns an unmodifiable view of all tunnel parameters in this frame.
     */
    public Map<String, Sequence> getTunnelParameters() {
        return Map.copyOf(tunnelParameters);
    }

    /**
     * Clears slots, named variables, and parameters in this frame.
     */
    public void clear() {
        Arrays.fill(slots, null);
        namedVariables.clear();
        parameters.clear();
    }

    /**
     * Returns a snapshot map of all visible named variables across this frame and all parent frames.
     */
    public Map<String, Sequence> allVariables() {
        Map<String, Sequence> result = new HashMap<>();
        if (parent != null) {
            result.putAll(parent.allVariables());
        }
        result.putAll(parameters);
        result.putAll(namedVariables);
        return result;
    }
}

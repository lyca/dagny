// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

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

    private static final Sequence[] EMPTY_SLOTS = new Sequence[0];

    private Sequence[] slots;
    private Map<String, Sequence> namedVariables;
    private Map<String, Sequence> parameters;
    private Map<String, Sequence> tunnelParameters;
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
        this.slots = initialSlotCapacity > 0 ? new Sequence[initialSlotCapacity] : EMPTY_SLOTS;
        if (initialParams != null && !initialParams.isEmpty()) {
            for (Map.Entry<String, Sequence> entry : initialParams.entrySet()) {
                setParam(entry.getKey(), entry.getValue());
            }
        }
        if (tunnelParams != null) {
            this.tunnelParameters = tunnelParams.isEmpty() ? null : new HashMap<>(tunnelParams);
        } else if (parent != null) {
            this.tunnelParameters = parent.tunnelParameters;
        } else {
            this.tunnelParameters = null;
        }
    }

    public Frame(Frame parent, int initialSlotCapacity) {
        this(parent, initialSlotCapacity, null, null, false);
    }

    public Frame(Frame parent) {
        this(parent, 0, null, null, false);
    }

    public Frame() {
        this(null, 0, null, null, false);
    }

    public static Frame forClosure(Frame parent, Sequence[] capturedSlots, Map<String, Sequence> capturedVars, int minSlots) {
        int cap = Math.max(minSlots, capturedSlots != null ? capturedSlots.length : 0);
        Frame f = new Frame(parent, cap);
        if (capturedSlots != null && capturedSlots.length > 0) {
            System.arraycopy(capturedSlots, 0, f.slots, 0, capturedSlots.length);
        }
        if (capturedVars != null && !capturedVars.isEmpty()) {
            f.namedVariables = new HashMap<>(capturedVars);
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
            if (slots.length == 0) {
                slots = new Sequence[Math.max(4, slot + 1)];
            } else {
                slots = Arrays.copyOf(slots, Math.max(slot + 1, slots.length * 2));
            }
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
            if (parentSnap == null || parentSnap.length == 0) {
                return slots.length == 0 ? EMPTY_SLOTS : slots.clone();
            }
            if (slots.length == 0) {
                return parentSnap;
            }
            int len = Math.max(parentSnap.length, slots.length);
            Sequence[] merged = Arrays.copyOf(parentSnap, len);
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] != null) {
                    merged[i] = slots[i];
                }
            }
            return merged;
        }
        return slots.length == 0 ? EMPTY_SLOTS : slots.clone();
    }

    /**
     * Binds a named variable into this frame. Supports Clark notation and local-name fallbacks.
     */
    public void setVariable(String name, Sequence value) {
        if (namedVariables == null) {
            namedVariables = new HashMap<>(4);
        }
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
            Map<String, Sequence> vars = curr.namedVariables;
            if (vars == null) {
                continue;
            }
            Sequence val = vars.get(name);
            if (val != null) {
                return val;
            }
            if (name != null) {
                if (name.startsWith("Q{") && name.contains("}")) {
                    // explicitly qualified EQName: do not fallback to unqualified local name
                } else if (name.contains(":")) {
                    String local = name.substring(name.indexOf(':') + 1);
                    val = vars.get("*:" + local);
                    if (val == null) {
                        val = vars.get(local);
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
        Map<String, Sequence> vars = namedVariables;
        if (vars == null) {
            return false;
        }
        if (vars.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                if (vars.containsKey(local)) return true;
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                if (vars.containsKey(local)) return true;
            }
        }
        return false;
    }

    /**
     * Checks whether a parameter was passed directly to this frame.
     */
    public boolean hasLocalParam(String name) {
        Map<String, Sequence> params = parameters;
        if (params == null) {
            return false;
        }
        if (params.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                if (params.containsKey(local)) return true;
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                if (params.containsKey(local)) return true;
            }
        }
        return false;
    }

    /**
     * Sets a template/function parameter in this frame.
     */
    public void setParam(String name, Sequence value) {
        if (parameters == null) {
            parameters = new HashMap<>(4);
        }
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
        return parameters != null ? parameters.get(name) : null;
    }

    /**
     * Returns an unmodifiable view of all parameters in this frame.
     */
    public Map<String, Sequence> getParameters() {
        return parameters == null || parameters.isEmpty() ? Map.of() : Map.copyOf(parameters);
    }

    /**
     * Returns an unmodifiable view of all named variables defined directly in this frame.
     */
    public Map<String, Sequence> getNamedVariables() {
        return namedVariables == null || namedVariables.isEmpty() ? Map.of() : Map.copyOf(namedVariables);
    }

    /**
     * Sets a tunnel parameter into the tunnel parameter map.
     */
    public void setTunnelParam(String name, Sequence value) {
        if (tunnelParameters == null) {
            tunnelParameters = new HashMap<>(4);
        }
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
        Map<String, Sequence> tunnels = tunnelParameters;
        if (tunnels == null) {
            return null;
        }
        Sequence val = tunnels.get(name);
        if (val == null && name != null && name.contains(":")) {
            String local = name.substring(name.indexOf(':') + 1);
            val = tunnels.get("*:" + local);
        }
        return val;
    }

    /**
     * Returns an unmodifiable view of all tunnel parameters in this frame.
     */
    public Map<String, Sequence> getTunnelParameters() {
        return tunnelParameters == null || tunnelParameters.isEmpty() ? Map.of() : Map.copyOf(tunnelParameters);
    }

    /**
     * Clears slots, named variables, and parameters in this frame.
     */
    public void clear() {
        if (slots.length > 0) {
            Arrays.fill(slots, null);
        }
        if (namedVariables != null) {
            namedVariables.clear();
        }
        if (parameters != null) {
            parameters.clear();
        }
    }

    /**
     * Returns a snapshot map of all visible named variables across this frame and all parent frames.
     */
    public Map<String, Sequence> allVariables() {
        boolean any = false;
        for (Frame curr = this; curr != null; curr = curr.parent) {
            if ((curr.parameters != null && !curr.parameters.isEmpty())
                    || (curr.namedVariables != null && !curr.namedVariables.isEmpty())) {
                any = true;
                break;
            }
        }
        if (!any) {
            return Map.of();
        }
        Map<String, Sequence> result = new HashMap<>();
        collectVariablesInto(result);
        return result;
    }

    private void collectVariablesInto(Map<String, Sequence> target) {
        if (parent != null) {
            parent.collectVariablesInto(target);
        }
        if (parameters != null && !parameters.isEmpty()) {
            target.putAll(parameters);
        }
        if (namedVariables != null && !namedVariables.isEmpty()) {
            target.putAll(namedVariables);
        }
    }

    int slotCapacity() {
        return slots.length;
    }

    boolean hasAllocatedMaps() {
        return namedVariables != null || parameters != null || tunnelParameters != null;
    }
}

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;

/**
 * Thread-confined execution context for a single XSLT transformation.
 * Replaces global static maps and ThreadLocal variables.
 */
public final class Controller {

    /**
     * Java 25 ScopedValue for thread-safe, virtual-thread-compatible dynamic callback resolution.
     */
    public static final ScopedValue<Controller> CURRENT = ScopedValue.newInstance();

    private static final String NULL_MODE = "\0null";
    private static final TemplateRule NULL_RULE = new TemplateRule() {
        @Override public String name() { return null; }
        @Override public String mode() { return null; }
        @Override public double priority() { return 0; }
        @Override public int importPrecedence() { return 0; }
        @Override public int minImportPrecedence() { return 0; }
        @Override public int declarationId() { return 0; }
    };

    /**
     * Returns the currently active Controller bound to this execution scope, or null if none is bound.
     */
    public static Controller current() {
        return CURRENT.isBound() ? CURRENT.get() : null;
    }

    private final Executable exec;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private final IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache = new IdentityHashMap<>();
    private final TransientNodeRegistry transientNodes = new TransientNodeRegistry();
    private final List<KeyDefinition> currentKeys = new ArrayList<>();
    private final Set<String> currentlyEvaluatingKeys = new HashSet<>();
    private DynamicContext dynamicContext;

    private String currentMode;
    private TemplateRule currentRule;
    private XmlSerializer serializer;

    private final Deque<String> modeStack = new ArrayDeque<>();
    private final Deque<TemplateRule> ruleStack = new ArrayDeque<>();
    private final Deque<IterationContext> iterationStack = new ArrayDeque<>();
    private final Deque<Map<String, Sequence>> pendingParamsStack = new ArrayDeque<>();
    private final Deque<Map<String, Sequence>> pendingTunnelParamsStack = new ArrayDeque<>();

    private Runnable onPushScope;
    private Runnable onPopScope;
    private VariableBinder variableBinder;

    public interface VariableBinder {
        void bindVariable(Controller controller, NodeStore store, int contextNode, String name, String select, String asTypeStr);
        void bindVariableLiteral(Controller controller, String name, String text, String asTypeStr);
    }

    public Controller(Executable exec, DynamicContext dynamicContext) {
        this.exec = exec != null ? exec : Executable.empty();
        this.dynamicContext = dynamicContext != null ? dynamicContext : DynamicContext.standard();
        // Initialize root global frame
        this.frames.push(new Frame(null, 32));
    }

    public Controller(Executable exec) {
        this(exec, DynamicContext.standard());
    }

    public Controller() {
        this(null, DynamicContext.standard());
    }

    // --- Executable & Static/Dynamic State ---

    public Executable exec() {
        return exec;
    }

    public Executable getExecutable() {
        return exec;
    }

    public DynamicContext dynamicContext() {
        return dynamicContext;
    }

    public DynamicContext getDynamicContext() {
        return dynamicContext;
    }

    public void setDynamicContext(DynamicContext dynamicContext) {
        this.dynamicContext = Objects.requireNonNull(dynamicContext, "dynamicContext must not be null");
    }

    public XmlSerializer serializer() {
        return serializer;
    }

    public XmlSerializer getSerializer() {
        return serializer;
    }

    public void setSerializer(XmlSerializer serializer) {
        this.serializer = serializer;
    }

    public IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache() {
        return accumulatorCache;
    }

    public IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> getAccumulatorCache() {
        return accumulatorCache;
    }

    public AccumulatorValues getAccumulatorValues(NodeStore store, String qname) {
        Map<String, AccumulatorValues> storeMap = accumulatorCache.get(store);
        return storeMap != null ? storeMap.get(qname) : null;
    }

    public void putAccumulatorValues(NodeStore store, String qname, AccumulatorValues values) {
        accumulatorCache.computeIfAbsent(store, k -> new HashMap<>()).put(qname, values);
    }

    public TransientNodeRegistry transientNodes() {
        return transientNodes;
    }

    public TransientNodeRegistry getTransientNodes() {
        return transientNodes;
    }

    // --- Key Definitions & Evaluation State ---

    public List<KeyDefinition> currentKeys() {
        return currentKeys;
    }

    public List<KeyDefinition> getCurrentKeys() {
        return currentKeys;
    }

    public void setCurrentKeys(List<? extends KeyDefinition> keys) {
        this.currentKeys.clear();
        if (keys != null) {
            this.currentKeys.addAll(keys);
        }
    }

    public Set<String> currentlyEvaluatingKeys() {
        return currentlyEvaluatingKeys;
    }

    public Set<String> getCurrentlyEvaluatingKeys() {
        return currentlyEvaluatingKeys;
    }

    public boolean isKeyEvaluating(String keyName) {
        return currentlyEvaluatingKeys.contains(keyName);
    }

    public void startEvaluatingKey(String keyName) {
        currentlyEvaluatingKeys.add(keyName);
    }

    public void finishEvaluatingKey(String keyName) {
        currentlyEvaluatingKeys.remove(keyName);
    }

    // --- Frame & Variable Stack Operations ---

    public Frame currentFrame() {
        return frames.peek();
    }

    public int frameCount() {
        return frames.size();
    }

    public void setScopeHook(Runnable onPush, Runnable onPop) {
        this.onPushScope = onPush;
        this.onPopScope = onPop;
    }

    public void setVariableBinder(VariableBinder binder) {
        this.variableBinder = binder;
    }

    /**
     * Pushes a new execution frame/scope, invoking scope hooks if present.
     */
    public void pushScope() {
        pushFrame();
        if (onPushScope != null) {
            onPushScope.run();
        }
    }

    /**
     * Pops the current execution frame/scope, invoking scope hooks if present.
     */
    public void popScope() {
        popFrame();
        if (onPopScope != null) {
            onPopScope.run();
        }
    }

    /**
     * Pushes a new execution frame, transferring any pending parameters.
     */
    public Frame pushFrame(int slotCapacity) {
        Map<String, Sequence> initialParams = !pendingParamsStack.isEmpty() ? pendingParamsStack.pop() : null;
        Map<String, Sequence> tunnelParams = !pendingTunnelParamsStack.isEmpty() ? pendingTunnelParamsStack.pop() : null;
        Frame frame = new Frame(frames.peek(), slotCapacity, initialParams, tunnelParams);
        frames.push(frame);
        return frame;
    }

    /**
     * Pushes a new execution frame with default slot capacity.
     */
    public Frame pushFrame() {
        return pushFrame(16);
    }

    /**
     * Pops the current execution frame. The root global frame is preserved.
     */
    public Frame popFrame() {
        if (frames.size() > 1) {
            return frames.pop();
        }
        return frames.peek();
    }

    public void bindVariable(int slot, Sequence value) {
        currentFrame().setSlot(slot, value);
    }

    public Sequence lookupVariable(int slot) {
        return currentFrame().getSlot(slot);
    }

    public void bindVariable(String name, Sequence value) {
        currentFrame().setVariable(name, value);
    }

    public Sequence lookupVariable(String name) {
        return currentFrame().getVariable(name);
    }

    public void bindVariable(NodeStore store, int contextNode, String name, String select) {
        bindVariable(store, contextNode, name, select, null);
    }

    public void bindVariable(NodeStore store, int contextNode, String name, String select, String asTypeStr) {
        if (variableBinder != null) {
            variableBinder.bindVariable(this, store, contextNode, name, select, asTypeStr);
        }
    }

    public void bindVariableLiteral(String name, String text) {
        bindVariableLiteral(name, text, null);
    }

    public void bindVariableLiteral(String name, String text, String asTypeStr) {
        if (variableBinder != null) {
            variableBinder.bindVariableLiteral(this, name, text, asTypeStr);
        }
    }

    public void setParam(String name, Sequence value) {
        currentFrame().setParam(name, value);
    }

    public Sequence getParam(String name) {
        return currentFrame().getParam(name);
    }

    public void setTunnelParam(String name, Sequence value) {
        currentFrame().setTunnelParam(name, value);
    }

    public Sequence getTunnelParam(String name) {
        return currentFrame().getTunnelParam(name);
    }

    public void passParam(String name, Sequence value) {
        if (pendingParamsStack.isEmpty()) {
            pendingParamsStack.push(new HashMap<>());
        }
        pendingParamsStack.peek().put(name, value);
    }

    public void passTunnelParam(String name, Sequence value) {
        if (pendingTunnelParamsStack.isEmpty()) {
            pendingTunnelParamsStack.push(new HashMap<>());
        }
        pendingTunnelParamsStack.peek().put(name, value);
    }

    public void pushPendingParams() {
        pendingParamsStack.push(new HashMap<>());
        pendingTunnelParamsStack.push(new HashMap<>());
    }

    public void popPendingParams() {
        if (!pendingParamsStack.isEmpty()) {
            pendingParamsStack.pop();
        }
        if (!pendingTunnelParamsStack.isEmpty()) {
            pendingTunnelParamsStack.pop();
        }
    }

    // --- Template Rules & Mode Management ---

    public String currentMode() {
        return currentMode;
    }

    public String getCurrentMode() {
        return currentMode;
    }

    public void setCurrentMode(String mode) {
        this.currentMode = mode;
    }

    public void pushMode(String mode) {
        modeStack.push(currentMode != null ? currentMode : NULL_MODE);
        this.currentMode = mode;
    }

    public String popMode() {
        String prev = currentMode;
        if (!modeStack.isEmpty()) {
            String restored = modeStack.pop();
            this.currentMode = NULL_MODE.equals(restored) ? null : restored;
        } else {
            this.currentMode = null;
        }
        return prev;
    }

    public TemplateRule currentRule() {
        return currentRule;
    }

    public TemplateRule getCurrentRule() {
        return currentRule;
    }

    public void setCurrentRule(TemplateRule rule) {
        this.currentRule = rule;
    }

    public void pushRule(TemplateRule rule) {
        ruleStack.push(currentRule != null ? currentRule : NULL_RULE);
        this.currentRule = rule;
    }

    public TemplateRule popRule() {
        TemplateRule prev = currentRule;
        if (!ruleStack.isEmpty()) {
            TemplateRule restored = ruleStack.pop();
            this.currentRule = (restored == NULL_RULE) ? null : restored;
        } else {
            this.currentRule = null;
        }
        return prev;
    }

    // --- Focus / Iteration ---

    public record IterationContext(int position, int size) {}

    public void pushIteration(int position, int size) {
        iterationStack.push(new IterationContext(position, size));
    }

    public void popIteration() {
        if (!iterationStack.isEmpty()) {
            iterationStack.pop();
        }
    }

    public int currentPosition() {
        return !iterationStack.isEmpty() ? iterationStack.peek().position() : 0;
    }

    public int currentSize() {
        return !iterationStack.isEmpty() ? iterationStack.peek().size() : 0;
    }

    // --- Synthetic Nodes Delegation ---

    public int registerSyntheticItem(Item item) {
        return transientNodes.register(item);
    }

    public void putSyntheticItem(int id, Item item) {
        transientNodes.put(id, item);
    }

    public Item getSyntheticItem(int id) {
        return transientNodes.get(id);
    }

    public NodeStore resolveStore(NodeStore store, int contextNode) {
        return transientNodes.resolveStore(store, contextNode);
    }

    public int resolveNodeId(int contextNode) {
        return transientNodes.resolveNodeId(contextNode);
    }

    public int toContextNode(NodeStore store, Item item) {
        return transientNodes.toContextNode(store, item);
    }

    // --- Scoped Execution Helpers ---

    /**
     * Executes the given action in a ScopedValue scope where {@link #CURRENT} is bound to this Controller.
     */
    public void run(Runnable action) {
        ScopedValue.where(CURRENT, this).run(action);
    }

    /**
     * Executes the given callable in a ScopedValue scope where {@link #CURRENT} is bound to this Controller.
     */
    public <T> T call(Callable<T> action) throws Exception {
        return ScopedValue.where(CURRENT, this).call(action::call);
    }
}

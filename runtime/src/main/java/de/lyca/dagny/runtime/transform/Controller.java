package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Thread-confined execution context for a single XSLT transformation.
 * Replaces global static maps and ThreadLocal variables.
 */
public final class Controller {

    /**
     * Java 25 ScopedValue for thread-safe, virtual-thread-compatible dynamic callback resolution.
     */
    public static final ScopedValue<Controller> CURRENT = ScopedValue.newInstance();

    private static volatile Supplier<Controller> fallbackSupplier;

    public static void setFallbackSupplier(Supplier<Controller> supplier) {
        fallbackSupplier = supplier;
    }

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
        if (CURRENT.isBound()) {
            return CURRENT.get();
        }
        if (fallbackSupplier != null) {
            return fallbackSupplier.get();
        }
        return null;
    }

    private final Executable exec;
    private final Frame globalFrame;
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
    private final Deque<String> baseUriStack = new ArrayDeque<>();
    private final Deque<String[]> regexGroupStack = new ArrayDeque<>();

    public record GroupingContext(NodeStore store, int[] group, Sequence key) {}
    private final Deque<GroupingContext> groupingStack = new ArrayDeque<>();
    private Supplier<Sequence> currentGroupSupplier;
    private Supplier<Sequence> currentGroupingKeySupplier;

    public record MergeGroup(            List<Item> allItems,
            Map<String, List<Item>> sourceItems,
            Sequence compositeKey,
            Set<String> validSourceNames
    ) {
        public static final MergeGroup ABSENT = new MergeGroup(null, null, null, Set.of());
    }
    private final Deque<MergeGroup> mergeStack = new ArrayDeque<>();
    private Function<String, Sequence> currentMergeGroupResolver;
    private Supplier<Sequence> currentMergeKeySupplier;

    private Supplier<Sequence> currentOutputUriSupplier;
    private DecimalFormatResolver decimalFormatResolver;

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
        this.globalFrame = new Frame(null, 32);
        this.frames.push(this.globalFrame);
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

    public OffsetDateTime currentDateTime() {
        return dynamicContext != null ? dynamicContext.currentDateTime() : OffsetDateTime.now();
    }

    public ZoneOffset implicitTimezone() {
        return dynamicContext != null ? dynamicContext.implicitTimezone() : ZoneOffset.UTC;
    }

    public void pushBaseUri(String uri) {
        if (uri != null && !uri.isEmpty()) {
            baseUriStack.push(uri);
        }
    }

    public void popBaseUri(String uri) {
        if (uri != null && !uri.isEmpty() && !baseUriStack.isEmpty()) {
            baseUriStack.pop();
        }
    }

    public String baseUri() {
        if (!baseUriStack.isEmpty()) {
            return baseUriStack.peek();
        }
        if (dynamicContext != null && dynamicContext.baseUri() != null) {
            return dynamicContext.baseUri();
        }
        return null;
    }

    public void setCurrentOutputUriSupplier(Supplier<Sequence> supplier) {
        this.currentOutputUriSupplier = supplier;
    }

    public Sequence currentOutputUri() {
        if (currentOutputUriSupplier != null) {
            return currentOutputUriSupplier.get();
        }
        if (dynamicContext != null && dynamicContext.currentOutputUri() != null) {
            return StringValue.of(dynamicContext.currentOutputUri());
        }
        return Sequence.empty();
    }

    public DecimalFormatResolver decimalFormatResolver() {
        return decimalFormatResolver;
    }

    public DecimalFormatResolver getDecimalFormatResolver() {
        return decimalFormatResolver;
    }

    public void setDecimalFormatResolver(DecimalFormatResolver resolver) {
        this.decimalFormatResolver = resolver;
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

    // --- Regex Groups ---

    public void pushRegexGroups(String[] groups) {
        regexGroupStack.push(groups);
    }

    public void popRegexGroups() {
        if (!regexGroupStack.isEmpty()) {
            regexGroupStack.pop();
        }
    }

    public String regexGroup(int groupNumber) {
        if (regexGroupStack.isEmpty()) return "";
        String[] groups = regexGroupStack.peek();
        if (groups == null || groupNumber < 0 || groupNumber >= groups.length) return "";
        String g = groups[groupNumber];
        return g != null ? g : "";
    }

    // --- Grouping ---

    public void setCurrentGroupSupplier(Supplier<Sequence> s) {
        this.currentGroupSupplier = s;
    }

    public void setCurrentGroupingKeySupplier(Supplier<Sequence> s) {
        this.currentGroupingKeySupplier = s;
    }

    public void pushGroupingContext(NodeStore store, int[] group, Sequence key) {
        groupingStack.push(new GroupingContext(store, group, key));
    }

    public void pushGroupingContext(int[] group, Sequence key) {
        groupingStack.push(new GroupingContext(null, group, key));
    }

    public void popGroupingContext() {
        if (!groupingStack.isEmpty()) {
            groupingStack.pop();
        }
    }

    public Sequence getCurrentGroup(NodeStore store) {
        if (currentGroupSupplier != null) {
            return currentGroupSupplier.get();
        }
        if (groupingStack.isEmpty()) {
            throw new XsltDynamicError("XTDE1061", "current-group() called when no grouping context is active");
        }
        GroupingContext gc = groupingStack.peek();
        NodeStore s = store != null ? store : gc.store();
        int[] g = gc.group();
        if (g == null || g.length == 0) return Sequence.empty();
        boolean hasSynthetic = false;
        for (int n : g) {
            if (n >= 1_000_000_000) {
                hasSynthetic = true;
                break;
            }
        }
        if (!hasSynthetic && s != null) {
            return NodeSequence.of(s, g, g.length);
        }
        Item[] items = new Item[g.length];
        for (int i = 0; i < g.length; i++) {
            items[i] = g[i] >= 1_000_000_000 ? getSyntheticItem(g[i]) : NodeItem.of(s, g[i]);
        }
        return Sequence.of(items);
    }

    public Sequence getCurrentGroup() {
        return getCurrentGroup(null);
    }

    public Sequence getCurrentGroupingKey() {
        if (currentGroupingKeySupplier != null) {
            return currentGroupingKeySupplier.get();
        }
        if (groupingStack.isEmpty()) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when no grouping context is active");
        }
        Sequence key = groupingStack.peek().key();
        if (key == null) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when grouping without keys");
        }
        return key;
    }

    // --- Merge ---

    public void setCurrentMergeGroupResolver(Function<String, Sequence> r) {
        this.currentMergeGroupResolver = r;
    }

    public void setCurrentMergeKeySupplier(Supplier<Sequence> s) {
        this.currentMergeKeySupplier = s;
    }

    public void pushMergeContext(MergeGroup grp) {
        mergeStack.push(grp);
    }

    public void popMergeContext() {
        if (!mergeStack.isEmpty()) {
            mergeStack.pop();
        }
    }

    public Sequence getCurrentMergeGroup(String sourceName) {
        if (currentMergeGroupResolver != null) {
            return currentMergeGroupResolver.apply(sourceName);
        }
        if (mergeStack.isEmpty() || mergeStack.peek() == MergeGroup.ABSENT || mergeStack.peek().allItems() == null) {
            throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        MergeGroup grp = mergeStack.peek();
        if (sourceName == null) {
            return Sequence.of(grp.allItems().toArray(Item[]::new));
        }
        if (!grp.validSourceNames().contains(sourceName)) {
            throw new XsltDynamicError("XTDE3490", "No xsl:merge-source with name '" + sourceName + "' in current merge");
        }
        List<Item> items = grp.sourceItems().get(sourceName);
        if (items == null || items.isEmpty()) {
            return Sequence.empty();
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    public Sequence getCurrentMergeGroup() {
        return getCurrentMergeGroup((String) null);
    }

    public Sequence getCurrentMergeKey() {
        if (currentMergeKeySupplier != null) {
            return currentMergeKeySupplier.get();
        }
        if (mergeStack.isEmpty() || mergeStack.peek() == MergeGroup.ABSENT || mergeStack.peek().compositeKey() == null) {
            throw new XsltDynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
        }
        return mergeStack.peek().compositeKey();
    }

    // --- Frame & Variable Stack Operations ---

    public Frame globalFrame() {
        return globalFrame;
    }

    public Frame currentFrame() {
        return frames.peek();
    }

    public int frameCount() {
        return frames.size();
    }

    public Map<String, Sequence> currentVariables() {
        Frame f = currentFrame();
        return f != null ? f.allVariables() : Collections.emptyMap();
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
     * Pushes a new execution frame for a template or function, with globalFrame as its parent.
     */
    public Frame pushTemplateFrame(int slotCapacity) {
        Map<String, Sequence> initialParams = !pendingParamsStack.isEmpty() ? pendingParamsStack.pop() : null;
        Map<String, Sequence> tunnelParams = !pendingTunnelParamsStack.isEmpty() ? pendingTunnelParamsStack.pop() : null;
        Frame frame = new Frame(globalFrame, slotCapacity, initialParams, tunnelParams);
        frames.push(frame);
        return frame;
    }

    public Frame pushTemplateFrame() {
        return pushTemplateFrame(16);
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

    /**
     * Resets execution frames, mode/rule stacks, and temporary structures for a new transform.
     */
    public void reset() {
        while (frames.size() > 1) {
            frames.pop();
        }
        globalFrame.clear();
        modeStack.clear();
        ruleStack.clear();
        iterationStack.clear();
        pendingParamsStack.clear();
        pendingTunnelParamsStack.clear();
        baseUriStack.clear();
        regexGroupStack.clear();
        groupingStack.clear();
        mergeStack.clear();
        currentlyEvaluatingKeys.clear();
        currentMode = null;
        currentRule = null;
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

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Encapsulates runtime execution stacks (focus/iteration, grouping, merge, regex,
 * mode/rule, precedence, collation, base URI, result document, and streaming contexts)
 * and transactional snapshot/rollback for a single {@link Controller}.
 */
public final class ControllerExecutionStacks {

    private static final String NULL_MODE = "\0null";
    private static final Object PRINCIPAL_PACKAGE_SENTINEL = new Object();
    private static final Item ABSENT_CURRENT_SENTINEL = StringValue.of("__DAGNY_ABSENT_CURRENT__");
    private static final TemplateRule NULL_RULE = new TemplateRule() {
        @Override public String name() { return null; }
        @Override public String mode() { return null; }
        @Override public double priority() { return 0; }
        @Override public int importPrecedence() { return 0; }
        @Override public int minImportPrecedence() { return 0; }
        @Override public int declarationId() { return 0; }
    };

    private String currentMode;
    private TemplateRule currentRule;
    private String defaultCollation;

    private static final int INITIAL_ITER_CAPACITY = 16;

    private final Deque<String> modeStack = new ArrayDeque<>();
    private final Deque<TemplateRule> ruleStack = new ArrayDeque<>();
    private int[] iterPosStack = new int[INITIAL_ITER_CAPACITY];
    private int[] iterSizeStack = new int[INITIAL_ITER_CAPACITY];
    private Item[] iterItemStack = new Item[INITIAL_ITER_CAPACITY];
    private int iterDepth;
    private final Deque<Item> xsltCurrentItemStack = new ArrayDeque<>();
    private final Deque<Boolean> focusResetStack = new ArrayDeque<>();
    private final Deque<Object> iterateStack = new ArrayDeque<>();
    private boolean iterateBreak;

    private final Deque<String> baseUriStack = new ArrayDeque<>();
    private final Deque<String[]> regexGroupStack = new ArrayDeque<>();
    private final Deque<Controller.GroupingContext> groupingStack = new ArrayDeque<>();
    private Supplier<Sequence> currentGroupSupplier;
    private Supplier<Sequence> currentGroupingKeySupplier;

    private final Deque<Controller.MergeGroup> mergeStack = new ArrayDeque<>();
    private Function<String, Sequence> currentMergeGroupResolver;
    private Supplier<Sequence> currentMergeKeySupplier;

    private final Deque<Integer> precedenceStack = new ArrayDeque<>();
    private final Deque<Integer> minPrecedenceStack = new ArrayDeque<>();
    private final Deque<Integer> ruleRankStack = new ArrayDeque<>();
    private final Deque<Integer> declarationIdStack = new ArrayDeque<>();
    private final Deque<Double> priorityStack = new ArrayDeque<>();

    private final Deque<String> defaultCollationStack = new ArrayDeque<>();
    private final Deque<Boolean> backwardsCompatibleStack = new ArrayDeque<>();
    private final Deque<Object> packageStylesheetStack = new ArrayDeque<>();

    private final Deque<String> resultDocUriStack = new ArrayDeque<>();
    private final Deque<XmlSerializer> serializerStack = new ArrayDeque<>();
    private final Deque<StreamContext> streamContextStack = new ArrayDeque<>();
    private final Deque<Integer> streamContextBarrierStack = new ArrayDeque<>();
    private final Deque<Boolean> streamCopyElementStack = new ArrayDeque<>();

    // --- Accessors ---
    public Deque<String> modeStack() { return modeStack; }
    public Deque<TemplateRule> ruleStack() { return ruleStack; }
    public Deque<Controller.IterationContext> iterationStack() {
        Deque<Controller.IterationContext> snapshot = new ArrayDeque<>(iterDepth);
        for (int i = iterDepth - 1; i >= 0; i--) {
            snapshot.addLast(new Controller.IterationContext(iterPosStack[i], iterSizeStack[i], iterItemStack[i]));
        }
        return snapshot;
    }
    public Deque<Boolean> focusResetStack() { return focusResetStack; }
    public Deque<Object> iterateStack() { return iterateStack; }
    public boolean isIterateBreak() { return iterateBreak; }
    public void setIterateBreak(boolean broken) { this.iterateBreak = broken; }
    public Deque<String> baseUriStack() { return baseUriStack; }
    public Deque<Controller.GroupingContext> groupingStack() { return groupingStack; }
    public Deque<Controller.MergeGroup> mergeStack() { return mergeStack; }
    public Deque<Integer> precedenceStack() { return precedenceStack; }
    public Deque<Integer> minPrecedenceStack() { return minPrecedenceStack; }
    public Deque<Integer> ruleRankStack() { return ruleRankStack; }
    public Deque<Integer> declarationIdStack() { return declarationIdStack; }
    public Deque<Double> priorityStack() { return priorityStack; }
    public Deque<String> defaultCollationStack() { return defaultCollationStack; }
    public Deque<Boolean> backwardsCompatibleStack() { return backwardsCompatibleStack; }
    public Deque<String> resultDocUriStack() { return resultDocUriStack; }
    public Deque<XmlSerializer> serializerStack() { return serializerStack; }

    public Supplier<Sequence> currentGroupSupplier() { return currentGroupSupplier; }
    public void setCurrentGroupSupplier(Supplier<Sequence> s) { this.currentGroupSupplier = s; }
    public Supplier<Sequence> currentGroupingKeySupplier() { return currentGroupingKeySupplier; }
    public void setCurrentGroupingKeySupplier(Supplier<Sequence> s) { this.currentGroupingKeySupplier = s; }
    public Function<String, Sequence> currentMergeGroupResolver() { return currentMergeGroupResolver; }
    public void setCurrentMergeGroupResolver(Function<String, Sequence> r) { this.currentMergeGroupResolver = r; }
    public Supplier<Sequence> currentMergeKeySupplier() { return currentMergeKeySupplier; }
    public void setCurrentMergeKeySupplier(Supplier<Sequence> s) { this.currentMergeKeySupplier = s; }

    // --- Stream Context ---
    public void pushStreamContextBarrier() { streamContextBarrierStack.push(streamContextStack.size()); }
    public void popStreamContextBarrier() { if (!streamContextBarrierStack.isEmpty()) streamContextBarrierStack.pop(); }
    public StreamContext streamContext() { return hasStreamContext() ? streamContextStack.peek() : null; }
    public void pushStreamContext(StreamContext context) { if (context != null) streamContextStack.push(context); }
    public StreamContext popStreamContext() { return streamContextStack.isEmpty() ? null : streamContextStack.pop(); }

    public void setStreamContext(StreamContext context) {
        streamContextStack.clear();
        if (context != null) streamContextStack.push(context);
    }

    public boolean hasStreamContext() {
        int barrier = streamContextBarrierStack.isEmpty() ? 0 : streamContextBarrierStack.peek();
        return streamContextStack.size() > barrier;
    }

    public StreamedNodeItem currentStreamedNode() {
        StreamContext sc = streamContext();
        return sc != null ? sc.currentNode() : null;
    }

    public void pushStreamCopyElement(boolean isElement) { streamCopyElementStack.push(isElement); }
    public boolean popStreamCopyElement() { return !streamCopyElementStack.isEmpty() && streamCopyElementStack.pop(); }
    public Boolean popStreamCopyKind() { return !streamCopyElementStack.isEmpty() ? streamCopyElementStack.pop() : null; }

    // --- Focus & Pinned fn:current() ---
    public void enterFocusReset() { focusResetStack.push(true); }
    public void enterFocusEstablished() { focusResetStack.push(false); }
    public void exitFocusReset() { if (!focusResetStack.isEmpty()) focusResetStack.pop(); }
    public boolean isFocusReset() { return !focusResetStack.isEmpty() && focusResetStack.peek(); }

    public void pushIteration(int position, int size, Item item) {
        if (iterDepth == iterPosStack.length) {
            int newCap = iterPosStack.length << 1;
            iterPosStack = Arrays.copyOf(iterPosStack, newCap);
            iterSizeStack = Arrays.copyOf(iterSizeStack, newCap);
            iterItemStack = Arrays.copyOf(iterItemStack, newCap);
        }
        iterPosStack[iterDepth] = position;
        iterSizeStack[iterDepth] = size;
        iterItemStack[iterDepth] = item;
        iterDepth++;
    }

    public void popIteration() {
        if (iterDepth > 0) {
            iterDepth--;
            iterItemStack[iterDepth] = null;
        }
    }

    public int currentPosition() { return iterDepth > 0 ? iterPosStack[iterDepth - 1] : 0; }
    public int currentSize() { return iterDepth > 0 ? iterSizeStack[iterDepth - 1] : 0; }
    public Item currentIterationItem() { return iterDepth > 0 ? iterItemStack[iterDepth - 1] : null; }

    public Item pinnedCurrentItem() {
        if (xsltCurrentItemStack.isEmpty()) return null;
        Item top = xsltCurrentItemStack.peek();
        return top == ABSENT_CURRENT_SENTINEL ? null : top;
    }

    public boolean hasPinnedCurrentBarrier() {
        return !xsltCurrentItemStack.isEmpty() && xsltCurrentItemStack.peek() == ABSENT_CURRENT_SENTINEL;
    }

    public void pushPinnedCurrentIfAbsent(Controller owner, NodeStore store, int contextNode) {
        if (!xsltCurrentItemStack.isEmpty() && xsltCurrentItemStack.peek() != ABSENT_CURRENT_SENTINEL) {
            xsltCurrentItemStack.push(xsltCurrentItemStack.peek());
            return;
        }
        Item item = resolveCurrentEntryItem(owner, store, contextNode);
        xsltCurrentItemStack.push(item != null ? item : ABSENT_CURRENT_SENTINEL);
    }

    private Item resolveCurrentEntryItem(Controller owner, NodeStore store, int contextNode) {
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = owner.getSyntheticItem(contextNode);
            if (synth != null) return synth;
        }
        if (contextNode < 0) {
            Item iterItem = currentIterationItem();
            if (iterItem != null) return iterItem;
            if (hasStreamContext()) {
                StreamedNodeItem sni = currentStreamedNode();
                if (sni != null) return sni;
            }
            return null;
        }
        return store != null ? NodeItem.of(store, contextNode) : null;
    }

    public void pushCurrentItemBarrier() { xsltCurrentItemStack.push(ABSENT_CURRENT_SENTINEL); }
    public void popPinnedCurrent() { if (!xsltCurrentItemStack.isEmpty()) xsltCurrentItemStack.pop(); }

    // --- Mode, Rule, Collation, Base URI, Regex, Grouping, Merge, Packages ---
    public String currentMode() { return currentMode; }
    public void setCurrentMode(String mode) { this.currentMode = mode; }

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

    public TemplateRule currentRule() { return currentRule; }
    public void setCurrentRule(TemplateRule rule) { this.currentRule = rule; }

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

    public String defaultCollation() { return !defaultCollationStack.isEmpty() ? defaultCollationStack.peek() : defaultCollation; }
    public void setDefaultCollation(String collation) { this.defaultCollation = collation; }
    public void pushDefaultCollation(String uri) { if (uri != null) defaultCollationStack.push(uri); }
    public void popDefaultCollation() { if (!defaultCollationStack.isEmpty()) defaultCollationStack.pop(); }

    public void pushBaseUri(String uri) { if (uri != null && !uri.isEmpty()) baseUriStack.push(uri); }
    public void popBaseUri(String uri) { if (uri != null && !uri.isEmpty() && !baseUriStack.isEmpty()) baseUriStack.pop(); }

    public void pushPackageStylesheet(Object stylesheet) {
        packageStylesheetStack.push(stylesheet != null ? stylesheet : PRINCIPAL_PACKAGE_SENTINEL);
    }

    public void popPackageStylesheet() {
        if (!packageStylesheetStack.isEmpty()) packageStylesheetStack.pop();
    }

    public Object currentPackageStylesheet() {
        Object top = packageStylesheetStack.peek();
        return top == PRINCIPAL_PACKAGE_SENTINEL ? null : top;
    }

    public void pushRegexGroups(String[] groups) { regexGroupStack.push(groups); }
    public void popRegexGroups() { if (!regexGroupStack.isEmpty()) regexGroupStack.pop(); }

    public String regexGroup(int groupNumber) {
        if (regexGroupStack.isEmpty()) return "";
        String[] groups = regexGroupStack.peek();
        if (groups == null || groupNumber < 0 || groupNumber >= groups.length) return "";
        String g = groups[groupNumber];
        return g != null ? g : "";
    }

    public void pushGroupingContext(NodeStore store, int[] group, Sequence key) { groupingStack.push(new Controller.GroupingContext(store, group, key)); }
    public void pushGroupingContext(NodeStore store, int[] group, int groupSize, boolean canonical, boolean hasSynthetic, Sequence key) {
        groupingStack.push(new Controller.GroupingContext(store, group, groupSize, canonical, hasSynthetic, key));
    }
    public void pushGroupingContext(Controller.GroupingContext gc) { groupingStack.push(gc != null ? gc : Controller.GroupingContext.ABSENT); }
    public void popGroupingContext() { if (!groupingStack.isEmpty()) groupingStack.pop(); }
    public void pushMergeContext(Controller.MergeGroup grp) { mergeStack.push(grp); }
    public void popMergeContext() { if (!mergeStack.isEmpty()) mergeStack.pop(); }

    // --- Transactional Snapshots ---
    public Controller.StackSnapshot captureStackSnapshot(FrameManager fm, int temporaryOutputDepth, int messageDepth, boolean primaryWrittenByResultDoc) {
        return new Controller.StackSnapshot(
                fm.frameCount(), fm.templateFrameStack().size(), fm.templateContextNodeStack().size(),
                backwardsCompatibleStack.size(), packageStylesheetStack.size(), modeStack.size(), currentMode,
                ruleStack.size(), currentRule, fm.tunnelStack().size(), fm.pendingParamsStack().size(),
                fm.pendingTunnelParamsStack().size(), regexGroupStack.size(), groupingStack.size(), mergeStack.size(),
                iterDepth, xsltCurrentItemStack.size(), iterateStack.size(), focusResetStack.size(),
                precedenceStack.size(), minPrecedenceStack.size(), ruleRankStack.size(), declarationIdStack.size(),
                priorityStack.size(), defaultCollationStack.size(), baseUriStack.size(), serializerStack.size(),
                resultDocUriStack.size(), streamContextStack.size(), streamCopyElementStack.size(),
                temporaryOutputDepth, messageDepth, primaryWrittenByResultDoc);
    }

    public void restoreStackSnapshot(Controller.StackSnapshot s, FrameManager fm) {
        fm.rollbackTo(s.frameDepth(), s.templateFrameDepth(), s.templateContextNodeDepth(),
                s.tunnelDepth(), s.pendingParamsDepth(), s.pendingTunnelParamsDepth());
        while (backwardsCompatibleStack.size() > s.backwardsCompatibleDepth()) backwardsCompatibleStack.pop();
        while (packageStylesheetStack.size() > s.packageStylesheetDepth()) popPackageStylesheet();
        while (modeStack.size() > s.modeDepth()) popMode();
        this.currentMode = s.currentMode();
        while (ruleStack.size() > s.ruleDepth()) popRule();
        this.currentRule = s.currentRule();
        while (regexGroupStack.size() > s.regexGroupDepth()) popRegexGroups();
        while (groupingStack.size() > s.groupingDepth()) popGroupingContext();
        while (mergeStack.size() > s.mergeDepth()) popMergeContext();
        while (iterDepth > s.iterationDepth()) popIteration();
        while (xsltCurrentItemStack.size() > s.xsltCurrentItemDepth()) popPinnedCurrent();
        while (iterateStack.size() > s.iterateDepth()) iterateStack.pop();
        while (focusResetStack.size() > s.focusResetDepth()) exitFocusReset();
        while (precedenceStack.size() > s.precedenceDepth()) precedenceStack.pop();
        while (minPrecedenceStack.size() > s.minPrecedenceDepth()) minPrecedenceStack.pop();
        while (ruleRankStack.size() > s.ruleRankDepth()) ruleRankStack.pop();
        while (declarationIdStack.size() > s.declarationIdDepth()) declarationIdStack.pop();
        while (priorityStack.size() > s.priorityDepth()) priorityStack.pop();
        while (defaultCollationStack.size() > s.defaultCollationDepth()) popDefaultCollation();
        while (baseUriStack.size() > s.baseUriDepth()) baseUriStack.pop();
        while (serializerStack.size() > s.serializerDepth()) serializerStack.pop();
        while (resultDocUriStack.size() > s.resultDocUriDepth()) resultDocUriStack.pop();
        while (streamContextStack.size() > s.streamContextDepth()) popStreamContext();
        while (streamCopyElementStack.size() > s.streamCopyElementDepth()) streamCopyElementStack.pop();
    }

    public void reset() {
        modeStack.clear();
        ruleStack.clear();
        if (iterDepth > 0) {
            Arrays.fill(iterItemStack, 0, iterDepth, null);
            iterDepth = 0;
        }
        xsltCurrentItemStack.clear();
        focusResetStack.clear();
        iterateStack.clear();
        iterateBreak = false;
        baseUriStack.clear();
        regexGroupStack.clear();
        groupingStack.clear();
        mergeStack.clear();
        currentMode = null;
        currentRule = null;
        precedenceStack.clear();
        minPrecedenceStack.clear();
        ruleRankStack.clear();
        declarationIdStack.clear();
        priorityStack.clear();
        defaultCollationStack.clear();
        defaultCollation = null;
        backwardsCompatibleStack.clear();
        packageStylesheetStack.clear();
        resultDocUriStack.clear();
        serializerStack.clear();
        streamContextStack.clear();
        streamContextBarrierStack.clear();
        streamCopyElementStack.clear();
    }
}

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

    private static final int INITIAL_ITER_CAPACITY = 8;

    private Deque<String> modeStack;
    private Deque<TemplateRule> ruleStack;
    private int[] iterPosStack;
    private int[] iterSizeStack;
    private Item[] iterItemStack;
    private int iterDepth;
    private Deque<Item> xsltCurrentItemStack;
    private boolean[] focusResetStack;
    private int focusResetDepth;
    private Deque<Object> iterateStack;
    private boolean iterateBreak;

    private Deque<String> baseUriStack;
    private Deque<String[]> regexGroupStack;
    private Deque<Controller.GroupingContext> groupingStack;
    private Supplier<Sequence> currentGroupSupplier;
    private Supplier<Sequence> currentGroupingKeySupplier;

    private Deque<Controller.MergeGroup> mergeStack;
    private Function<String, Sequence> currentMergeGroupResolver;
    private Supplier<Sequence> currentMergeKeySupplier;

    private int[] precedenceStack;
    private int precedenceDepth;
    private int[] minPrecedenceStack;
    private int minPrecedenceDepth;
    private int[] ruleRankStack;
    private int ruleRankDepth;
    private int[] declarationIdStack;
    private int declarationIdDepth;
    private double[] priorityStack;
    private int priorityDepth;

    private Deque<String> defaultCollationStack;
    private Deque<Boolean> backwardsCompatibleStack;
    private Deque<Object> packageStylesheetStack;

    private Deque<String> resultDocUriStack;
    private Deque<XmlSerializer> serializerStack;
    private Deque<StreamContext> streamContextStack;
    private Deque<Integer> streamContextBarrierStack;
    private Deque<Boolean> streamCopyElementStack;

    private static int sizeOf(Deque<?> stack) { return stack != null ? stack.size() : 0; }
    private Deque<String> ensureModeStack() { return modeStack != null ? modeStack : (modeStack = new ArrayDeque<>(4)); }
    private Deque<TemplateRule> ensureRuleStack() { return ruleStack != null ? ruleStack : (ruleStack = new ArrayDeque<>(4)); }
    private Deque<Item> ensureXsltCurrentItemStack() { return xsltCurrentItemStack != null ? xsltCurrentItemStack : (xsltCurrentItemStack = new ArrayDeque<>(4)); }
    private Deque<Object> ensureIterateStack() { return iterateStack != null ? iterateStack : (iterateStack = new ArrayDeque<>(4)); }
    private Deque<String> ensureBaseUriStack() { return baseUriStack != null ? baseUriStack : (baseUriStack = new ArrayDeque<>(4)); }
    private Deque<String[]> ensureRegexGroupStack() { return regexGroupStack != null ? regexGroupStack : (regexGroupStack = new ArrayDeque<>(4)); }
    private Deque<Controller.GroupingContext> ensureGroupingStack() { return groupingStack != null ? groupingStack : (groupingStack = new ArrayDeque<>(4)); }
    private Deque<Controller.MergeGroup> ensureMergeStack() { return mergeStack != null ? mergeStack : (mergeStack = new ArrayDeque<>(4)); }
    private Deque<String> ensureDefaultCollationStack() { return defaultCollationStack != null ? defaultCollationStack : (defaultCollationStack = new ArrayDeque<>(4)); }
    private Deque<Boolean> ensureBackwardsCompatibleStack() { return backwardsCompatibleStack != null ? backwardsCompatibleStack : (backwardsCompatibleStack = new ArrayDeque<>(4)); }
    private Deque<Object> ensurePackageStylesheetStack() { return packageStylesheetStack != null ? packageStylesheetStack : (packageStylesheetStack = new ArrayDeque<>(4)); }
    private Deque<String> ensureResultDocUriStack() { return resultDocUriStack != null ? resultDocUriStack : (resultDocUriStack = new ArrayDeque<>(4)); }
    private Deque<XmlSerializer> ensureSerializerStack() { return serializerStack != null ? serializerStack : (serializerStack = new ArrayDeque<>(4)); }
    private Deque<StreamContext> ensureStreamContextStack() { return streamContextStack != null ? streamContextStack : (streamContextStack = new ArrayDeque<>(4)); }
    private Deque<Integer> ensureStreamContextBarrierStack() { return streamContextBarrierStack != null ? streamContextBarrierStack : (streamContextBarrierStack = new ArrayDeque<>(4)); }
    private Deque<Boolean> ensureStreamCopyElementStack() { return streamCopyElementStack != null ? streamCopyElementStack : (streamCopyElementStack = new ArrayDeque<>(4)); }

    // --- Accessors ---
    public Deque<String> modeStack() { return ensureModeStack(); }
    public Deque<TemplateRule> ruleStack() { return ensureRuleStack(); }
    public Deque<Controller.IterationContext> iterationStack() {
        Deque<Controller.IterationContext> snapshot = new ArrayDeque<>(iterDepth);
        for (int i = iterDepth - 1; i >= 0; i--) {
            snapshot.addLast(new Controller.IterationContext(iterPosStack[i], iterSizeStack[i], iterItemStack[i]));
        }
        return snapshot;
    }
    public int focusResetDepth() { return focusResetDepth; }
    public Deque<Object> iterateStack() { return ensureIterateStack(); }
    public boolean isIterateBreak() { return iterateBreak; }
    public void setIterateBreak(boolean broken) { this.iterateBreak = broken; }
    public Deque<String> baseUriStack() { return ensureBaseUriStack(); }
    public String peekBaseUri() { return (baseUriStack != null && !baseUriStack.isEmpty()) ? baseUriStack.peek() : null; }
    public Deque<Controller.GroupingContext> groupingStack() { return ensureGroupingStack(); }
    public Controller.GroupingContext peekGroupingContext() { return (groupingStack != null && !groupingStack.isEmpty()) ? groupingStack.peek() : null; }
    public Deque<Controller.MergeGroup> mergeStack() { return ensureMergeStack(); }
    public Controller.MergeGroup peekMergeContext() { return (mergeStack != null && !mergeStack.isEmpty()) ? mergeStack.peek() : null; }

    public void pushPrecedence(int v) {
        if (precedenceStack == null) precedenceStack = new int[INITIAL_ITER_CAPACITY];
        else if (precedenceDepth == precedenceStack.length) precedenceStack = Arrays.copyOf(precedenceStack, precedenceDepth << 1);
        precedenceStack[precedenceDepth++] = v;
    }
    public void popPrecedence() { if (precedenceDepth > 0) precedenceDepth--; }
    public int peekPrecedence(int defaultVal) { return precedenceDepth > 0 ? precedenceStack[precedenceDepth - 1] : defaultVal; }
    public int precedenceDepth() { return precedenceDepth; }

    public void pushMinPrecedence(int v) {
        if (minPrecedenceStack == null) minPrecedenceStack = new int[INITIAL_ITER_CAPACITY];
        else if (minPrecedenceDepth == minPrecedenceStack.length) minPrecedenceStack = Arrays.copyOf(minPrecedenceStack, minPrecedenceDepth << 1);
        minPrecedenceStack[minPrecedenceDepth++] = v;
    }
    public void popMinPrecedence() { if (minPrecedenceDepth > 0) minPrecedenceDepth--; }
    public int peekMinPrecedence(int defaultVal) { return minPrecedenceDepth > 0 ? minPrecedenceStack[minPrecedenceDepth - 1] : defaultVal; }
    public int minPrecedenceDepth() { return minPrecedenceDepth; }

    public void pushRuleRank(int v) {
        if (ruleRankStack == null) ruleRankStack = new int[INITIAL_ITER_CAPACITY];
        else if (ruleRankDepth == ruleRankStack.length) ruleRankStack = Arrays.copyOf(ruleRankStack, ruleRankDepth << 1);
        ruleRankStack[ruleRankDepth++] = v;
    }
    public void popRuleRank() { if (ruleRankDepth > 0) ruleRankDepth--; }
    public int peekRuleRank(int defaultVal) { return ruleRankDepth > 0 ? ruleRankStack[ruleRankDepth - 1] : defaultVal; }
    public int ruleRankDepth() { return ruleRankDepth; }

    public void pushDeclarationId(int v) {
        if (declarationIdStack == null) declarationIdStack = new int[INITIAL_ITER_CAPACITY];
        else if (declarationIdDepth == declarationIdStack.length) declarationIdStack = Arrays.copyOf(declarationIdStack, declarationIdDepth << 1);
        declarationIdStack[declarationIdDepth++] = v;
    }
    public void popDeclarationId() { if (declarationIdDepth > 0) declarationIdDepth--; }
    public int peekDeclarationId(int defaultVal) { return declarationIdDepth > 0 ? declarationIdStack[declarationIdDepth - 1] : defaultVal; }
    public int declarationIdDepth() { return declarationIdDepth; }

    public void pushPriority(double v) {
        if (priorityStack == null) priorityStack = new double[INITIAL_ITER_CAPACITY];
        else if (priorityDepth == priorityStack.length) priorityStack = Arrays.copyOf(priorityStack, priorityDepth << 1);
        priorityStack[priorityDepth++] = v;
    }
    public void popPriority() { if (priorityDepth > 0) priorityDepth--; }
    public double peekPriority(double defaultVal) { return priorityDepth > 0 ? priorityStack[priorityDepth - 1] : defaultVal; }
    public int priorityDepth() { return priorityDepth; }

    public Deque<String> defaultCollationStack() { return ensureDefaultCollationStack(); }
    public void clearDefaultCollationStack() { if (defaultCollationStack != null) defaultCollationStack.clear(); }
    public Deque<Boolean> backwardsCompatibleStack() { return ensureBackwardsCompatibleStack(); }
    public Boolean peekBackwardsCompatible() { return (backwardsCompatibleStack != null && !backwardsCompatibleStack.isEmpty()) ? backwardsCompatibleStack.peek() : null; }
    public Deque<String> resultDocUriStack() { return ensureResultDocUriStack(); }
    public String peekResultDocUri() { return (resultDocUriStack != null && !resultDocUriStack.isEmpty()) ? resultDocUriStack.peek() : null; }
    public String popResultDocUri() { return (resultDocUriStack != null && !resultDocUriStack.isEmpty()) ? resultDocUriStack.pop() : null; }
    public Deque<XmlSerializer> serializerStack() { return ensureSerializerStack(); }
    public XmlSerializer popSerializer() { return (serializerStack != null && !serializerStack.isEmpty()) ? serializerStack.pop() : null; }

    public Supplier<Sequence> currentGroupSupplier() { return currentGroupSupplier; }
    public void setCurrentGroupSupplier(Supplier<Sequence> s) { this.currentGroupSupplier = s; }
    public Supplier<Sequence> currentGroupingKeySupplier() { return currentGroupingKeySupplier; }
    public void setCurrentGroupingKeySupplier(Supplier<Sequence> s) { this.currentGroupingKeySupplier = s; }
    public Function<String, Sequence> currentMergeGroupResolver() { return currentMergeGroupResolver; }
    public void setCurrentMergeGroupResolver(Function<String, Sequence> r) { this.currentMergeGroupResolver = r; }
    public Supplier<Sequence> currentMergeKeySupplier() { return currentMergeKeySupplier; }
    public void setCurrentMergeKeySupplier(Supplier<Sequence> s) { this.currentMergeKeySupplier = s; }

    // --- Stream Context ---
    public void pushStreamContextBarrier() { ensureStreamContextBarrierStack().push(sizeOf(streamContextStack)); }
    public void popStreamContextBarrier() { if (streamContextBarrierStack != null && !streamContextBarrierStack.isEmpty()) streamContextBarrierStack.pop(); }
    public StreamContext streamContext() { return hasStreamContext() ? streamContextStack.peek() : null; }
    public void pushStreamContext(StreamContext context) { if (context != null) ensureStreamContextStack().push(context); }
    public StreamContext popStreamContext() { return (streamContextStack != null && !streamContextStack.isEmpty()) ? streamContextStack.pop() : null; }

    public void setStreamContext(StreamContext context) {
        if (streamContextStack != null) streamContextStack.clear();
        if (context != null) ensureStreamContextStack().push(context);
    }

    public boolean hasStreamContext() {
        if (streamContextStack == null || streamContextStack.isEmpty()) return false;
        int barrier = (streamContextBarrierStack == null || streamContextBarrierStack.isEmpty()) ? 0 : streamContextBarrierStack.peek();
        return streamContextStack.size() > barrier;
    }

    public StreamedNodeItem currentStreamedNode() {
        StreamContext sc = streamContext();
        return sc != null ? sc.currentNode() : null;
    }

    public void pushStreamCopyElement(boolean isElement) { ensureStreamCopyElementStack().push(isElement); }
    public boolean popStreamCopyElement() { return streamCopyElementStack != null && !streamCopyElementStack.isEmpty() && streamCopyElementStack.pop(); }
    public Boolean popStreamCopyKind() { return (streamCopyElementStack != null && !streamCopyElementStack.isEmpty()) ? streamCopyElementStack.pop() : null; }

    // --- Focus & Pinned fn:current() ---
    public void pushFocusReset(boolean reset) {
        if (focusResetStack == null) {
            focusResetStack = new boolean[INITIAL_ITER_CAPACITY];
        } else if (focusResetDepth == focusResetStack.length) {
            focusResetStack = Arrays.copyOf(focusResetStack, focusResetDepth << 1);
        }
        focusResetStack[focusResetDepth++] = reset;
    }
    public void enterFocusReset() { pushFocusReset(true); }
    public void enterFocusEstablished() { pushFocusReset(false); }
    public void exitFocusReset() { if (focusResetDepth > 0) focusResetDepth--; }
    public boolean isFocusReset() { return focusResetDepth > 0 && focusResetStack[focusResetDepth - 1]; }

    public void pushIteration(int position, int size, Item item) {
        if (iterPosStack == null) {
            iterPosStack = new int[INITIAL_ITER_CAPACITY];
            iterSizeStack = new int[INITIAL_ITER_CAPACITY];
            iterItemStack = new Item[INITIAL_ITER_CAPACITY];
        } else if (iterDepth == iterPosStack.length) {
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
        if (xsltCurrentItemStack == null || xsltCurrentItemStack.isEmpty()) return null;
        Item top = xsltCurrentItemStack.peek();
        return top == ABSENT_CURRENT_SENTINEL ? null : top;
    }

    public boolean hasPinnedCurrentBarrier() {
        return xsltCurrentItemStack != null && !xsltCurrentItemStack.isEmpty() && xsltCurrentItemStack.peek() == ABSENT_CURRENT_SENTINEL;
    }

    public void pushPinnedCurrentIfAbsent(Controller owner, NodeStore store, int contextNode) {
        Deque<Item> stack = ensureXsltCurrentItemStack();
        if (!stack.isEmpty() && stack.peek() != ABSENT_CURRENT_SENTINEL) {
            stack.push(stack.peek());
            return;
        }
        Item item = resolveCurrentEntryItem(owner, store, contextNode);
        stack.push(item != null ? item : ABSENT_CURRENT_SENTINEL);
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

    public void pushCurrentItemBarrier() { ensureXsltCurrentItemStack().push(ABSENT_CURRENT_SENTINEL); }
    public void popPinnedCurrent() { if (xsltCurrentItemStack != null && !xsltCurrentItemStack.isEmpty()) xsltCurrentItemStack.pop(); }

    // --- Mode, Rule, Collation, Base URI, Regex, Grouping, Merge, Packages ---
    public String currentMode() { return currentMode; }
    public void setCurrentMode(String mode) { this.currentMode = mode; }

    public void pushMode(String mode) {
        ensureModeStack().push(currentMode != null ? currentMode : NULL_MODE);
        this.currentMode = mode;
    }

    public String popMode() {
        String prev = currentMode;
        if (modeStack != null && !modeStack.isEmpty()) {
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
        ensureRuleStack().push(currentRule != null ? currentRule : NULL_RULE);
        this.currentRule = rule;
    }

    public TemplateRule popRule() {
        TemplateRule prev = currentRule;
        if (ruleStack != null && !ruleStack.isEmpty()) {
            TemplateRule restored = ruleStack.pop();
            this.currentRule = (restored == NULL_RULE) ? null : restored;
        } else {
            this.currentRule = null;
        }
        return prev;
    }

    public String defaultCollation() { return (defaultCollationStack != null && !defaultCollationStack.isEmpty()) ? defaultCollationStack.peek() : defaultCollation; }
    public void setDefaultCollation(String collation) { this.defaultCollation = collation; }
    public void pushDefaultCollation(String uri) { if (uri != null) ensureDefaultCollationStack().push(uri); }
    public void popDefaultCollation() { if (defaultCollationStack != null && !defaultCollationStack.isEmpty()) defaultCollationStack.pop(); }

    public void pushBaseUri(String uri) { if (uri != null && !uri.isEmpty()) ensureBaseUriStack().push(uri); }
    public void popBaseUri(String uri) { if (uri != null && !uri.isEmpty() && baseUriStack != null && !baseUriStack.isEmpty()) baseUriStack.pop(); }

    public void pushPackageStylesheet(Object stylesheet) {
        ensurePackageStylesheetStack().push(stylesheet != null ? stylesheet : PRINCIPAL_PACKAGE_SENTINEL);
    }

    public void popPackageStylesheet() {
        if (packageStylesheetStack != null && !packageStylesheetStack.isEmpty()) packageStylesheetStack.pop();
    }

    public Object currentPackageStylesheet() {
        if (packageStylesheetStack == null || packageStylesheetStack.isEmpty()) return null;
        Object top = packageStylesheetStack.peek();
        return top == PRINCIPAL_PACKAGE_SENTINEL ? null : top;
    }

    public void pushRegexGroups(String[] groups) { ensureRegexGroupStack().push(groups); }
    public void popRegexGroups() { if (regexGroupStack != null && !regexGroupStack.isEmpty()) regexGroupStack.pop(); }

    public String regexGroup(int groupNumber) {
        if (regexGroupStack == null || regexGroupStack.isEmpty()) return "";
        String[] groups = regexGroupStack.peek();
        if (groups == null || groupNumber < 0 || groupNumber >= groups.length) return "";
        String g = groups[groupNumber];
        return g != null ? g : "";
    }

    public void pushGroupingContext(NodeStore store, int[] group, Sequence key) { ensureGroupingStack().push(new Controller.GroupingContext(store, group, key)); }
    public void pushGroupingContext(NodeStore store, int[] group, int groupSize, boolean canonical, boolean hasSynthetic, Sequence key) {
        ensureGroupingStack().push(new Controller.GroupingContext(store, group, groupSize, canonical, hasSynthetic, key));
    }
    public void pushGroupingContext(Controller.GroupingContext gc) { ensureGroupingStack().push(gc != null ? gc : Controller.GroupingContext.ABSENT); }
    public void popGroupingContext() { if (groupingStack != null && !groupingStack.isEmpty()) groupingStack.pop(); }
    public void pushMergeContext(Controller.MergeGroup grp) { ensureMergeStack().push(grp); }
    public void popMergeContext() { if (mergeStack != null && !mergeStack.isEmpty()) mergeStack.pop(); }

    // --- Transactional Snapshots ---
    public Controller.StackSnapshot captureStackSnapshot(FrameManager fm, int temporaryOutputDepth, int messageDepth, boolean primaryWrittenByResultDoc) {
        return new Controller.StackSnapshot(
                fm.frameCount(), fm.templateFrameDepth(), fm.templateContextNodeDepth(),
                sizeOf(backwardsCompatibleStack), sizeOf(packageStylesheetStack), sizeOf(modeStack), currentMode,
                sizeOf(ruleStack), currentRule, fm.tunnelDepth(), fm.pendingParamsDepth(),
                fm.pendingTunnelParamsDepth(), sizeOf(regexGroupStack), sizeOf(groupingStack), sizeOf(mergeStack),
                iterDepth, sizeOf(xsltCurrentItemStack), sizeOf(iterateStack), focusResetDepth,
                precedenceDepth, minPrecedenceDepth, ruleRankDepth, declarationIdDepth,
                priorityDepth, sizeOf(defaultCollationStack), sizeOf(baseUriStack), sizeOf(serializerStack),
                sizeOf(resultDocUriStack), sizeOf(streamContextStack), sizeOf(streamCopyElementStack),
                temporaryOutputDepth, messageDepth, primaryWrittenByResultDoc);
    }

    public void restoreStackSnapshot(Controller.StackSnapshot s, FrameManager fm) {
        fm.rollbackTo(s.frameDepth(), s.templateFrameDepth(), s.templateContextNodeDepth(),
                s.tunnelDepth(), s.pendingParamsDepth(), s.pendingTunnelParamsDepth());
        if (backwardsCompatibleStack != null) while (backwardsCompatibleStack.size() > s.backwardsCompatibleDepth()) backwardsCompatibleStack.pop();
        if (packageStylesheetStack != null) while (packageStylesheetStack.size() > s.packageStylesheetDepth()) popPackageStylesheet();
        if (modeStack != null) while (modeStack.size() > s.modeDepth()) popMode();
        this.currentMode = s.currentMode();
        if (ruleStack != null) while (ruleStack.size() > s.ruleDepth()) popRule();
        this.currentRule = s.currentRule();
        if (regexGroupStack != null) while (regexGroupStack.size() > s.regexGroupDepth()) popRegexGroups();
        if (groupingStack != null) while (groupingStack.size() > s.groupingDepth()) popGroupingContext();
        if (mergeStack != null) while (mergeStack.size() > s.mergeDepth()) popMergeContext();
        while (iterDepth > s.iterationDepth()) popIteration();
        if (xsltCurrentItemStack != null) while (xsltCurrentItemStack.size() > s.xsltCurrentItemDepth()) popPinnedCurrent();
        if (iterateStack != null) while (iterateStack.size() > s.iterateDepth()) iterateStack.pop();
        if (focusResetDepth > s.focusResetDepth()) focusResetDepth = s.focusResetDepth();
        if (precedenceDepth > s.precedenceDepth()) precedenceDepth = s.precedenceDepth();
        if (minPrecedenceDepth > s.minPrecedenceDepth()) minPrecedenceDepth = s.minPrecedenceDepth();
        if (ruleRankDepth > s.ruleRankDepth()) ruleRankDepth = s.ruleRankDepth();
        if (declarationIdDepth > s.declarationIdDepth()) declarationIdDepth = s.declarationIdDepth();
        if (priorityDepth > s.priorityDepth()) priorityDepth = s.priorityDepth();
        if (defaultCollationStack != null) while (defaultCollationStack.size() > s.defaultCollationDepth()) popDefaultCollation();
        if (baseUriStack != null) while (baseUriStack.size() > s.baseUriDepth()) baseUriStack.pop();
        if (serializerStack != null) while (serializerStack.size() > s.serializerDepth()) serializerStack.pop();
        if (resultDocUriStack != null) while (resultDocUriStack.size() > s.resultDocUriDepth()) resultDocUriStack.pop();
        if (streamContextStack != null) while (streamContextStack.size() > s.streamContextDepth()) popStreamContext();
        if (streamCopyElementStack != null) while (streamCopyElementStack.size() > s.streamCopyElementDepth()) streamCopyElementStack.pop();
    }

    public void reset() {
        if (modeStack != null) modeStack.clear();
        if (ruleStack != null) ruleStack.clear();
        if (iterDepth > 0) {
            Arrays.fill(iterItemStack, 0, iterDepth, null);
            iterDepth = 0;
        }
        if (xsltCurrentItemStack != null) xsltCurrentItemStack.clear();
        focusResetDepth = 0;
        if (iterateStack != null) iterateStack.clear();
        iterateBreak = false;
        if (baseUriStack != null) baseUriStack.clear();
        if (regexGroupStack != null) regexGroupStack.clear();
        if (groupingStack != null) groupingStack.clear();
        if (mergeStack != null) mergeStack.clear();
        currentMode = null;
        currentRule = null;
        precedenceDepth = 0;
        minPrecedenceDepth = 0;
        ruleRankDepth = 0;
        declarationIdDepth = 0;
        priorityDepth = 0;
        if (defaultCollationStack != null) defaultCollationStack.clear();
        defaultCollation = null;
        if (backwardsCompatibleStack != null) backwardsCompatibleStack.clear();
        if (packageStylesheetStack != null) packageStylesheetStack.clear();
        if (resultDocUriStack != null) resultDocUriStack.clear();
        if (serializerStack != null) serializerStack.clear();
        if (streamContextStack != null) streamContextStack.clear();
        if (streamContextBarrierStack != null) streamContextBarrierStack.clear();
        if (streamCopyElementStack != null) streamCopyElementStack.clear();
    }
}

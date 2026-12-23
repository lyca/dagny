// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CollationResolver;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.fn.FunctionIntrospectionHelper.ProcessorCapabilities;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Thread-confined execution context for a single XSLT transformation.
 * Delegates stack, frame, and accumulator state to focused runtime managers.
 */
public final class Controller {

    public static final ScopedValue<Controller> CURRENT = ScopedValue.newInstance();

    @FunctionalInterface
    public interface XPathEvaluatorBridge {
        Sequence evaluate(Object ast, NodeStore store, int contextNode, int position, int last, Map<String, Sequence> variables);
        default Sequence evaluateItem(Controller controller, Object ast, Item item, int position, int last, Map<String, Sequence> variables) {
            return evaluate(ast, null, -1, position, last, variables);
        }
    }

    public interface PatternMatcherBridge {
        boolean matches(Object ast, NodeStore store, int contextNode);
        default boolean matches(Object ast, NodeStore store, int contextNode, Item current) { return matches(ast, store, contextNode); }
        default boolean matchesItem(Controller controller, Object ast, Item item) { return false; }
    }

    @FunctionalInterface
    public interface AvtEvaluator {
        String evaluate(NodeStore store, int contextNode, Object avt);
        default String evaluateItem(Controller controller, Item item, Object avt) { return evaluate(null, -1, avt); }
    }

    @FunctionalInterface
    public interface StreamingNavigatorBridge {
        void navigate(Controller controller, StreamContext sCtx, Object selectAst, StreamNodeConsumer consumer) throws Exception;
    }

    @FunctionalInterface
    public interface StreamNodeConsumer {
        void accept(StreamedNodeItem item, NodeStore store, int contextNode, int depth) throws Exception;
    }

    @FunctionalInterface
    public interface OutputPropertiesResolver {
        OutputProperties resolveOutputProperties(Controller controller, String format, Map<String, String> inScopeNs, String useCharacterMaps);
    }

    @FunctionalInterface
    public interface TransformBridge {
        Sequence transform(Controller ctrl, Item options);
    }

    public interface VariableBinder {
        void bindVariable(Controller controller, NodeStore store, int contextNode, String name, Object ast, SequenceType asType);
        void bindVariableLiteral(Controller controller, String name, String text, SequenceType asType);
        default void bindVariableLiteral(Controller controller, int slotIndex, String name, String text, SequenceType asType) {
            bindVariableLiteral(controller, name, text, asType);
        }
    }

    public record GroupingContext(NodeStore store, int[] group, int groupSize, boolean canonical, boolean hasSynthetic, Sequence key) {
        public static final GroupingContext ABSENT = new GroupingContext(null, null, 0, false, false, null);

        public GroupingContext(NodeStore store, int[] group, Sequence key) {
            this(store, group, group != null ? group.length : 0, false, true, key);
        }
    }

    public record MergeGroup(List<Item> allItems, Map<String, List<Item>> sourceItems, Sequence compositeKey, Set<String> validSourceNames) {
        public static final MergeGroup ABSENT = new MergeGroup(null, null, null, Set.of());
    }

    public record IterationContext(int position, int size, Item item) {
        public IterationContext(int position, int size) { this(position, size, null); }
    }

    public record ResourceMapping(Path filePath, String encoding, String mediaType) {}

    public record StackSnapshot(
            int frameDepth, int templateFrameDepth, int templateContextNodeDepth,
            int backwardsCompatibleDepth, int packageStylesheetDepth, int modeDepth, String currentMode,
            int ruleDepth, TemplateRule currentRule, int tunnelDepth, int pendingParamsDepth,
            int pendingTunnelParamsDepth, int regexGroupDepth, int groupingDepth, int mergeDepth,
            int iterationDepth, int xsltCurrentItemDepth, int iterateDepth, int focusResetDepth,
            int precedenceDepth, int minPrecedenceDepth, int ruleRankDepth, int declarationIdDepth,
            int priorityDepth, int defaultCollationDepth, int baseUriDepth, int serializerDepth,
            int resultDocUriDepth, int streamContextDepth, int streamCopyElementDepth,
            int temporaryOutputDepth, int messageDepth, boolean primaryWrittenByResultDoc
    ) {}

    public static Controller current() { return CURRENT.isBound() ? CURRENT.get() : null; }

    private final FrameManager frameManager;
    private final ControllerExecutionStacks stacks = new ControllerExecutionStacks();
    private ControllerAuxState aux;

    private Executable exec;
    private DynamicContext dynamicContext;
    private XmlSerializer serializer;
    private String baseOutputUri;
    private Supplier<Sequence> currentOutputUriSupplier;
    private DecimalFormatResolver decimalFormatResolver;
    private NamePool namePool;
    private Map<String, String> stylesheetNamespaces;

    private CompilerServices compilerServices;
    private PackageLocator packageLocator = PackageLocator.EMPTY;

    private NodeStore initialDocument;
    private int initialContextNode = -1;
    private boolean initialContextNodeSet;
    private NodeStore stylesheetStore;

    private boolean dynamicEvaluation;
    private ProcessorCapabilities capabilities = ProcessorCapabilities.DEFAULT;
    private boolean strictBytecodeOnly;

    private Sequence rawResultSequence;
    private Sequence lastCapturedSequence;

    private boolean assertionsEnabled = true;
    private MessageListener messageListener;
    private int messageDepth;

    private ResultDocumentHandler resultDocumentHandler;
    private CompiledStylesheet activeCompiledStylesheet;
    private boolean primaryWrittenByResultDoc;
    private int temporaryOutputDepth;
    private Object stylesheetAttachment;
    private String defaultLanguage = "en";
    private CollationResolver collationResolver;
    private Long randomSeed;
    private XmlSecurityPolicy xmlSecurityPolicy = XmlSecurityPolicy.DEFAULT;

    private ControllerAuxState ensureAux() { return aux != null ? aux : (aux = new ControllerAuxState()); }

    private Map<Object, Object> ensureAttachments() {
        ControllerAuxState a = ensureAux();
        if (a.attachments == null) {
            Map<Object, Object> map = a.ensureAttachments(stylesheetAttachment);
            stylesheetAttachment = null;
            return map;
        }
        return a.attachments;
    }

    public Controller(Executable exec, DynamicContext dynamicContext, CompilerServices compilerServices) {
        this.exec = exec;
        this.dynamicContext = dynamicContext;
        if (this.exec != null && this.exec.staticContext() != null && this.exec.staticContext().defaultCollation() != null) {
            stacks.setDefaultCollation(this.exec.staticContext().defaultCollation());
        }
        this.compilerServices = resolveCompilerServices(this.exec, compilerServices);
        this.frameManager = new FrameManager(this);
        if (this.exec != null && !this.exec.isEmpty()) {
            bindExecutableInternal(this.exec);
        }
    }

    public Controller(Executable exec, DynamicContext dynamicContext) { this(exec, dynamicContext, null); }
    public Controller(Executable exec) { this(exec, null, null); }
    public Controller(CompilerServices compilerServices) { this(null, null, compilerServices); }
    public Controller() { this(null, null, null); }

    private static CompilerServices resolveCompilerServices(Executable exec, CompilerServices explicit) {
        if (explicit != null && !explicit.isEmpty()) {
            return explicit;
        }
        if (exec != null && exec.compilerServices() != null && !exec.compilerServices().isEmpty()) {
            return exec.compilerServices();
        }
        return CompilerServices.defaults();
    }

    // --- Compiler Services & Static Configuration ---
    public CompilerServices compilerServices() { return compilerServices; }
    public PackageLocator packageLocator() { return packageLocator; }
    public void setPackageLocator(PackageLocator packageLocator) {
        this.packageLocator = packageLocator != null ? packageLocator : PackageLocator.EMPTY;
    }
    public StreamingNavigatorBridge streamingNavigatorBridge() { return compilerServices.streamingNavigatorBridge(); }
    XPathEvaluatorBridge xpathEvaluatorBridge() { return compilerServices.xpathEvaluatorBridge(); }
    PatternMatcherBridge patternMatcherBridge() { return compilerServices.patternMatcherBridge(); }
    AvtEvaluator avtEvaluator() { return compilerServices.avtEvaluator(); }

    public OutputProperties resolveOutputProperties(String format, Map<String, String> inScopeNs, String useCharacterMaps) {
        OutputPropertiesResolver resolver = compilerServices.outputPropertiesResolver();
        return resolver != null ? resolver.resolveOutputProperties(this, format, inScopeNs, useCharacterMaps) : OutputProperties.DEFAULT;
    }

    public Map<String, String> stylesheetNamespaces() {
        if (stylesheetNamespaces != null) return stylesheetNamespaces;
        if (exec != null && exec.staticContext() != null && exec.staticContext().namespaces() != null) {
            return exec.staticContext().namespaces();
        }
        return null;
    }
    public void setStylesheetNamespaces(Map<String, String> namespaces) { this.stylesheetNamespaces = namespaces; }

    public NamePool namePool() {
        if (namePool != null) return namePool;
        if (exec != null && exec.namePool() != null) {
            NamePool ep = exec.namePool();
            this.namePool = ep.isFrozen() ? ep.createTransformOverlay() : ep;
            return this.namePool;
        }
        return NamePool.getDefault();
    }

    public void setNamePool(NamePool namePool) {
        this.namePool = (namePool != null && namePool.isFrozen()) ? namePool.createTransformOverlay() : namePool;
    }

    /**
     * Returns the base compiled {@link NamePool} whose compile-time fingerprint IDs
     * are embedded in bytecode dispatch tables.
     */
    public NamePool baseNamePool() {
        if (exec != null && exec.namePool() != null) {
            return exec.namePool();
        }
        return namePool();
    }

    /**
     * Resolves a node fingerprint from an external {@link NodeStore} into the active
     * compiled {@link NamePool} without mutating frozen pools or copying the store.
     */
    public int remapFingerprint(NodeStore store, int nodeId) {
        int fp = store.getFingerprint(nodeId);
        if (fp < 0) {
            return -1;
        }
        NamePool sourcePool = store.getNamePool();
        NamePool targetPool = baseNamePool();
        if (sourcePool == null || targetPool == null || sourcePool == targetPool
                || sourcePool.getParent() == targetPool || sourcePool.isDescendantOf(targetPool)) {
            return fp;
        }
        return ensureAux().remapFingerprint(sourcePool, targetPool, fp);
    }

    // --- Transactional Snapshots & TryScope ---
    public Deque<TryScope> tryScopeStack() { return ensureAux().ensureTryScopeStack(); }
    public TryScope currentTryScope() { return (aux != null && aux.tryScopeStack != null) ? aux.tryScopeStack.peek() : null; }
    public boolean isInTryBlock() { return aux != null && aux.tryScopeStack != null && !aux.tryScopeStack.isEmpty(); }

    public StackSnapshot captureStackSnapshot() {
        return stacks.captureStackSnapshot(frameManager, temporaryOutputDepth, messageDepth, primaryWrittenByResultDoc);
    }

    public void restoreStackSnapshot(StackSnapshot snapshot) {
        if (snapshot == null) return;
        stacks.restoreStackSnapshot(snapshot, frameManager);
        this.temporaryOutputDepth = snapshot.temporaryOutputDepth();
        this.messageDepth = snapshot.messageDepth();
        this.primaryWrittenByResultDoc = snapshot.primaryWrittenByResultDoc();
    }

    public XmlSerializer enterTryScope(XmlSerializer current, boolean rollbackOutput) { return TryScopeManager.enterTryScope(this, current, rollbackOutput); }
    public XmlSerializer enterTryScope(XmlSerializer current) { return enterTryScope(current, true); }
    public XmlSerializer commitTryScope() { return TryScopeManager.commitTryScope(this); }
    public XmlSerializer rollbackTryScope(Throwable t) { return TryScopeManager.rollbackTryScope(this, t); }

    // --- Stream Context Delegation ---
    public void pushStreamContextBarrier() { stacks.pushStreamContextBarrier(); }
    public void popStreamContextBarrier() { stacks.popStreamContextBarrier(); }
    public StreamContext streamContext() { return stacks.streamContext(); }
    public StreamContext getStreamContext() { return stacks.streamContext(); }
    public void pushStreamContext(StreamContext context) { stacks.pushStreamContext(context); }
    public StreamContext popStreamContext() { return stacks.popStreamContext(); }
    public void setStreamContext(StreamContext context) { stacks.setStreamContext(context); }
    public boolean hasStreamContext() { return stacks.hasStreamContext(); }
    public boolean isStreaming() { return stacks.hasStreamContext(); }
    public StreamedNodeItem currentStreamedNode() { return stacks.currentStreamedNode(); }
    public void pushStreamCopyElement(boolean isElement) { stacks.pushStreamCopyElement(isElement); }
    public boolean popStreamCopyElement() { return stacks.popStreamCopyElement(); }
    public Boolean popStreamCopyKind() { return stacks.popStreamCopyKind(); }

    // --- Evaluation Delegation ---
    public Sequence evalSequence(NodeStore store, int contextNode, Object ast) { return ControllerEvaluationHelper.evalSequence(this, store, contextNode, ast); }
    public Sequence evalSequenceWithFocus(NodeStore store, int contextNode, int position, int last, Object ast) { return ControllerEvaluationHelper.evalSequenceWithFocus(this, store, contextNode, position, last, ast); }
    public Sequence evalSequence(Item item, Object ast) { return evalSequenceWithFocus(item, 1, 1, ast); }
    public Sequence evalSequenceWithFocus(Item item, int position, int last, Object ast) { return ControllerEvaluationHelper.evalSequenceWithFocus(this, item, position, last, ast); }
    public boolean matchesPattern(NodeStore store, int contextNode, Object patternAst) { return ControllerEvaluationHelper.matchesPattern(this, store, contextNode, patternAst); }
    public boolean matchesPattern(NodeStore store, int contextNode, Object patternAst, Item current) { return ControllerEvaluationHelper.matchesPattern(this, store, contextNode, patternAst, current); }
    public boolean matchesPattern(Item item, Object patternAst) { return ControllerEvaluationHelper.matchesPattern(this, item, patternAst); }
    public String evaluateAvt(NodeStore store, int contextNode, Object avt) { return ControllerEvaluationHelper.evaluateAvt(this, store, contextNode, avt); }
    public String evaluateAvt(Item item, Object avt) { return ControllerEvaluationHelper.evaluateAvt(this, item, avt); }

    // --- Focus Delegation ---
    public void enterFocusReset() { stacks.enterFocusReset(); }
    public void enterFocusEstablished() { stacks.enterFocusEstablished(); }
    public void exitFocusReset() { stacks.exitFocusReset(); }
    public int focusResetDepth() { return stacks.focusResetDepth(); }
    public boolean isFocusReset() { return stacks.isFocusReset(); }

    // --- Executable & Dynamic Context ---
    public Executable exec() { return exec != null ? exec : Executable.empty(); }
    public Executable getExecutable() { return exec(); }

    public void bindExecutableIfAbsent(Executable executable) {
        if (executable == null) return;
        if (this.exec == null || this.exec.isEmpty()) {
            this.exec = executable;
            bindExecutableInternal(executable);
        }
    }

    private void bindExecutableInternal(Executable executable) {
        if (executable.compilerServices() != null && !executable.compilerServices().isEmpty()
                && (this.compilerServices == null || this.compilerServices.isEmpty() || this.compilerServices == CompilerServices.defaults())) {
            this.compilerServices = executable.compilerServices();
        }
        if (executable.packageLocator() != null && executable.packageLocator() != PackageLocator.EMPTY
                && (this.packageLocator == null || this.packageLocator == PackageLocator.EMPTY)) {
            this.packageLocator = executable.packageLocator();
        }
        if (executable.staticContext() != null && executable.staticContext().defaultCollation() != null) {
            stacks.setDefaultCollation(executable.staticContext().defaultCollation());
        }
        if (executable.stylesheet() != null) setAttachment("stylesheet", executable.stylesheet());
        if (this.stylesheetStore == null && executable.stylesheetStore() != null) this.stylesheetStore = executable.stylesheetStore();
        if (this.stylesheetNamespaces == null && executable.staticContext() != null && executable.staticContext().namespaces() != null) {
            this.stylesheetNamespaces = executable.staticContext().namespaces();
        }
        if (executable.staticContext() != null && executable.staticContext().baseUri() != null) {
            pushBaseUri(executable.staticContext().baseUri());
        }
        if (executable.decimalFormatResolver() != null) setDecimalFormatResolver(executable.decimalFormatResolver());
        if (!executable.keys().isEmpty()) setCurrentKeys(new ArrayList<>(executable.keys().values()));
        if (!executable.accumulators().isEmpty()) setCurrentAccumulators(new ArrayList<>(executable.accumulators().values()));
        if (!executable.functions().isEmpty()) activeFunctions();
    }

    private DynamicContext ensureDynamicContext() {
        return dynamicContext != null ? dynamicContext : (dynamicContext = DynamicContext.standard());
    }
    public DynamicContext dynamicContext() { return ensureDynamicContext(); }
    public DynamicContext getDynamicContext() { return ensureDynamicContext(); }
    public void setDynamicContext(DynamicContext dynamicContext) { this.dynamicContext = Objects.requireNonNull(dynamicContext, "dynamicContext must not be null"); }
    public OffsetDateTime currentDateTime() { return ensureDynamicContext().currentDateTime(); }
    public ZoneOffset implicitTimezone() { return ensureDynamicContext().implicitTimezone(); }

    public Deque<String> baseUriStack() { return stacks.baseUriStack(); }
    public void pushBaseUri(String uri) { stacks.pushBaseUri(uri); }
    public void popBaseUri(String uri) { stacks.popBaseUri(uri); }

    public String baseUri() {
        String top = stacks.peekBaseUri();
        if (top != null) return top;
        return (dynamicContext != null && dynamicContext.baseUri() != null) ? dynamicContext.baseUri() : null;
    }

    public String currentBaseUri() { return baseUri(); }
    public void setBaseOutputUri(String uri) { this.baseOutputUri = uri; }
    public String baseOutputUri() { return baseOutputUri; }
    public void setCurrentOutputUriSupplier(Supplier<Sequence> supplier) { this.currentOutputUriSupplier = supplier; }

    public Sequence currentOutputUri() {
        if (currentOutputUriSupplier != null) return currentOutputUriSupplier.get();
        Sequence res = DocumentRuntime.currentResultDocument(this);
        if (res != null && !res.isEmpty()) return res;
        if (dynamicContext != null && dynamicContext.currentOutputUri() != null) {
            return StringValue.of(dynamicContext.currentOutputUri());
        }
        return Sequence.empty();
    }

    public DecimalFormatResolver decimalFormatResolver() {
        return (decimalFormatResolver == null && exec != null) ? exec.decimalFormatResolver() : decimalFormatResolver;
    }

    public DecimalFormatResolver getDecimalFormatResolver() { return decimalFormatResolver(); }
    public void setDecimalFormatResolver(DecimalFormatResolver resolver) { this.decimalFormatResolver = resolver; }
    public XmlSerializer serializer() { return serializer; }
    public XmlSerializer getSerializer() { return serializer; }
    public void setSerializer(XmlSerializer serializer) { this.serializer = serializer; }

    // --- Accumulator Delegation ---
    public IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache() { return ensureAux().ensureAccumulators().accumulatorCache(); }
    public IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> getAccumulatorCache() { return ensureAux().ensureAccumulators().accumulatorCache(); }
    public void setApplicableAccumulators(NodeStore store, Set<String> accNames) { ensureAux().ensureAccumulators().setApplicableAccumulators(store, accNames); }
    public Set<String> getApplicableAccumulators(NodeStore store) { return (aux != null && aux.accumulators != null) ? aux.accumulators.getApplicableAccumulators(store) : null; }
    public boolean hasApplicableAccumulators(NodeStore store) { return aux != null && aux.accumulators != null && aux.accumulators.hasApplicableAccumulators(store); }
    public boolean hasAccumulatorValues(NodeStore store) {
        if (store == null) return false;
        AccumulatorStateManager acc = aux != null ? aux.accumulators : null;
        if (acc != null) {
            Map<String, AccumulatorValues> cached = acc.getAllAccumulatorValues(store);
            if (cached != null && !cached.isEmpty()) return true;
        }
        List<AccumulatorDefinition> accList = currentAccumulators();
        if (accList == null || accList.isEmpty()) return false;
        if (acc != null && acc.hasApplicableAccumulators(store)) {
            Set<String> applicable = acc.getApplicableAccumulators(store);
            return applicable != null && !applicable.isEmpty();
        }
        return true;
    }
    public AccumulatorValues getAccumulatorValues(NodeStore store, String qname) { return (aux != null && aux.accumulators != null) ? aux.accumulators.getAccumulatorValues(store, qname) : null; }
    public Map<String, AccumulatorValues> getAllAccumulatorValues(NodeStore store) { return (aux != null && aux.accumulators != null) ? aux.accumulators.getAllAccumulatorValues(store) : null; }
    public void putAccumulatorValues(NodeStore store, String qname, AccumulatorValues values) { ensureAux().ensureAccumulators().putAccumulatorValues(store, qname, values); }
    public List<AccumulatorDefinition> currentAccumulators() {
        Object pkg = currentPackageStylesheet();
        if (pkg != null && exec != null && exec.hasPackageAccumulators(pkg)) return exec.getPackageAccumulators(pkg);
        if ((aux == null || aux.accumulators == null) && (exec == null || exec.accumulators().isEmpty())) return List.of();
        return ensureAux().ensureAccumulators().currentAccumulators(exec);
    }
    public void setCurrentAccumulators(List<? extends AccumulatorDefinition> accs) {
        if ((aux == null || aux.accumulators == null) && (accs == null || accs.isEmpty())) return;
        ensureAux().ensureAccumulators().setCurrentAccumulators(accs);
    }
    public Set<String> currentlyEvaluatingAccumulators() { return ensureAux().ensureAccumulators().currentlyEvaluatingAccumulators(); }
    public String currentlyEvaluatingPostDescentAccumulator() { return (aux != null && aux.accumulators != null) ? aux.accumulators.currentlyEvaluatingPostDescentAccumulator() : null; }
    public void setCurrentlyEvaluatingPostDescentAccumulator(String acc) {
        if ((aux == null || aux.accumulators == null) && acc == null) return;
        ensureAux().ensureAccumulators().setCurrentlyEvaluatingPostDescentAccumulator(acc);
    }

    // --- Document, Node & Evaluation State ---
    public TransientNodeRegistry transientNodes() { return ensureAux().ensureTransientNodes(); }
    public TransientNodeRegistry getTransientNodes() { return ensureAux().ensureTransientNodes(); }
    public Map<String, NodeStore> documentCache() { return ensureAux().ensureDocumentCache(); }
    public NodeStore getDocument(String uri) { return (uri != null && aux != null && aux.documentCache != null) ? aux.documentCache.get(uri) : null; }
    public boolean hasDocumentCache() { return aux != null && aux.documentCache != null && !aux.documentCache.isEmpty(); }
    public NodeStore initialDocument() { return initialDocument; }
    public void setInitialDocument(NodeStore doc) { this.initialDocument = doc; }
    public int initialContextNode() { return initialContextNode; }
    public boolean isInitialContextNodeSet() { return initialContextNodeSet; }
    public void setInitialContextNode(int node) { this.initialContextNode = node; this.initialContextNodeSet = true; }
    public NodeStore stylesheetStore() { return stylesheetStore; }
    public void setStylesheetStore(NodeStore store) { this.stylesheetStore = store; }

    public LinkedHashSet<String> currentlyEvaluatingVariables() { return frameManager.currentlyEvaluatingVariables(); }
    public boolean isVariableEvaluating(String name) { return frameManager.isVariableEvaluating(name); }
    void finishEvaluatingVariable(String name) { frameManager.finishEvaluatingVariable(name); }
    String currentlyEvaluatingVariable() { return frameManager.currentlyEvaluatingVariable(); }
    public boolean dynamicEvaluation() { return dynamicEvaluation; }
    public void setDynamicEvaluation(boolean dynamicEvaluation) { this.dynamicEvaluation = dynamicEvaluation; }
    public ProcessorCapabilities capabilities() { return capabilities; }
    public void setCapabilities(ProcessorCapabilities caps) { this.capabilities = Objects.requireNonNullElse(caps, ProcessorCapabilities.DEFAULT); }
    public boolean dynamicEvaluationEnabled() { return capabilities.dynamicEvaluationEnabled(); }
    public boolean isDynamicEvaluationEnabled() { return capabilities.dynamicEvaluationEnabled(); }
    public void setDynamicEvaluationEnabled(boolean enabled) { this.capabilities = capabilities.withDynamicEvaluationEnabled(enabled); }
    public boolean streamingEnabled() { return capabilities.streamingEnabled(); }
    public boolean isStreamingEnabled() { return capabilities.streamingEnabled(); }
    public void setStreamingEnabled(boolean enabled) { this.capabilities = capabilities.withStreamingEnabled(enabled); }
    public boolean backwardsCompatibilityEnabled() { return capabilities.backwardsCompatibilityEnabled(); }
    public boolean isBackwardsCompatibilityEnabled() { return capabilities.backwardsCompatibilityEnabled(); }
    public void setBackwardsCompatibilityEnabled(boolean enabled) { this.capabilities = capabilities.withBackwardsCompatibilityEnabled(enabled); }
    public boolean namespaceAxisEnabled() { return capabilities.namespaceAxisEnabled(); }
    public boolean isNamespaceAxisEnabled() { return capabilities.namespaceAxisEnabled(); }
    public void setNamespaceAxisEnabled(boolean enabled) { this.capabilities = capabilities.withNamespaceAxisEnabled(enabled); }
    public boolean strictBytecodeOnly() { return strictBytecodeOnly; }
    public boolean isStrictBytecodeOnly() { return strictBytecodeOnly; }
    public void setStrictBytecodeOnly(boolean strictBytecodeOnly) { this.strictBytecodeOnly = strictBytecodeOnly; }

    // --- Function & Result State ---
    public boolean hasActiveFunctions() {
        return (aux != null && aux.activeFunctions != null && !aux.activeFunctions.isEmpty()) || (exec != null && !exec.functions().isEmpty());
    }

    public Map<String, FunctionDefinition> activeFunctions() {
        Map<String, FunctionDefinition> map = ensureAux().ensureActiveFunctions();
        if (map.isEmpty() && exec != null && !exec.functions().isEmpty()) {
            for (FunctionDefinition f : exec.functions()) {
                map.put(f.name() + "#" + f.arity(), f);
                String local = TransformFunctionHelper.extractLocal(f.name());
                map.putIfAbsent(local + "#" + f.arity(), f);
                String uri = (f.namespaceUri() != null && !f.namespaceUri().isEmpty()) ? f.namespaceUri() : "";
                map.put("Q{" + uri + "}" + local + "#" + f.arity(), f);
            }
        }
        return map;
    }

    public Sequence rawResultSequence() { return rawResultSequence; }
    public void setRawResultSequence(Sequence seq) { this.rawResultSequence = seq; }
    public Sequence lastCapturedSequence() { return lastCapturedSequence; }
    public void setLastCapturedSequence(Sequence seq) { this.lastCapturedSequence = seq; }
    public Map<Object, Sequence> functionCache() { return ensureAux().ensureFunctionCache(); }
    public Sequence getCachedFunctionResult(Object key) { return (aux != null && aux.functionCache != null) ? aux.functionCache.get(key) : null; }
    public void putCachedFunctionResult(Object key, Sequence result) { ensureAux().ensureFunctionCache().put(key, result); }

    // --- Messages, Assertions, Collections, Precedence, Collations ---
    public boolean assertionsEnabled() { return assertionsEnabled; }
    public void setAssertionsEnabled(boolean enabled) { this.assertionsEnabled = enabled; }
    public MessageListener messageListener() { return messageListener; }
    public void setMessageListener(MessageListener listener) { this.messageListener = listener; }
    public int messageDepth() { return messageDepth; }
    public void setMessageDepth(int depth) { this.messageDepth = depth; }

    public void registerCollection(String uri, List<String> docUris) { ensureAux().ensureCollections().put(uri != null ? uri : "", new ArrayList<>(docUris)); }
    public List<String> getCollectionUris(String uri) { return (aux != null && aux.collections != null) ? aux.collections.get(uri != null ? uri : "") : null; }
    public Map<String, List<String>> collections() { return ensureAux().ensureCollections(); }
    public boolean hasCollections() { return aux != null && aux.collections != null && !aux.collections.isEmpty(); }

    public void registerResource(String uri, Path filePath, String encoding, String mediaType) {
        if (uri != null) ensureAux().registerResource(uri, filePath, encoding, mediaType);
    }
    public ResourceMapping getResource(String uri) { return (uri != null && aux != null && aux.resources != null) ? aux.resources.get(uri) : null; }
    public Map<String, ResourceMapping> resources() { return ensureAux().ensureResources(); }
    public boolean hasResources() { return aux != null && aux.resources != null && !aux.resources.isEmpty(); }

    ControllerExecutionStacks stacks() { return stacks; }
    FrameManager frameManager() { return frameManager; }

    public void pushPrecedence(int v) { stacks.pushPrecedence(v); }
    public void popPrecedence() { stacks.popPrecedence(); }
    public int peekPrecedence(int defaultVal) { return stacks.peekPrecedence(defaultVal); }
    public int precedenceDepth() { return stacks.precedenceDepth(); }
    public void pushMinPrecedence(int v) { stacks.pushMinPrecedence(v); }
    public int minPrecedenceDepth() { return stacks.minPrecedenceDepth(); }
    public void pushRuleRank(int v) { stacks.pushRuleRank(v); }
    public int ruleRankDepth() { return stacks.ruleRankDepth(); }
    public void pushDeclarationId(int v) { stacks.pushDeclarationId(v); }
    public int declarationIdDepth() { return stacks.declarationIdDepth(); }
    public void pushPriority(double v) { stacks.pushPriority(v); }
    public int priorityDepth() { return stacks.priorityDepth(); }

    public Deque<String> defaultCollationStack() { return stacks.defaultCollationStack(); }
    public void clearDefaultCollationStack() { stacks.clearDefaultCollationStack(); }
    public String defaultCollation() { return stacks.defaultCollation(); }
    public void pushDefaultCollation(String uri) { stacks.pushDefaultCollation(uri); }
    public void popDefaultCollation() { stacks.popDefaultCollation(); }
    public String currentDefaultCollation() { return stacks.defaultCollation(); }
    public void setDefaultCollation(String defaultCollation) { stacks.setDefaultCollation(defaultCollation); }
    public CollationResolver collationResolver() { return collationResolver; }
    public void setCollationResolver(CollationResolver resolver) { this.collationResolver = resolver; }
    public String defaultLanguage() { return defaultLanguage; }
    public void setDefaultLanguage(String lang) { this.defaultLanguage = (lang != null && !lang.isBlank()) ? lang : "en"; }
    public long randomSeed() { if (randomSeed == null) randomSeed = System.nanoTime(); return randomSeed; }
    public Deque<Boolean> backwardsCompatibleStack() { return stacks.backwardsCompatibleStack(); }
    public Boolean peekBackwardsCompatible() { return stacks.peekBackwardsCompatible(); }

    public boolean isBackwardsCompatible() {
        Boolean top = stacks.peekBackwardsCompatible();
        if (top != null) return top;
        return exec != null && exec.staticContext() != null && exec.staticContext().backwardsCompatible();
    }

    // --- Supplied Params, Output & Serializers ---
    public Map<String, Sequence> suppliedParameters() { return ensureAux().ensureSuppliedParameters(); }
    public boolean hasSuppliedParameters() { return aux != null && aux.suppliedParameters != null && !aux.suppliedParameters.isEmpty(); }
    public Sequence getSuppliedParameter(String name) { return (name != null && aux != null && aux.suppliedParameters != null) ? aux.suppliedParameters.get(name) : null; }

    public void setSuppliedParameters(Map<String, Sequence> params) {
        if (params == null || params.isEmpty()) {
            if (aux != null && aux.suppliedParameters != null) aux.suppliedParameters.clear();
            return;
        }
        Map<String, Sequence> map = ensureAux().ensureSuppliedParameters();
        map.clear();
        map.putAll(params);
    }

    public ResultDocumentHandler resultDocumentHandler() { return resultDocumentHandler; }
    public void setResultDocumentHandler(ResultDocumentHandler handler) { this.resultDocumentHandler = handler; }
    public CompiledStylesheet activeCompiledStylesheet() { return activeCompiledStylesheet; }
    public void setActiveCompiledStylesheet(CompiledStylesheet stylesheet) { this.activeCompiledStylesheet = stylesheet; }
    public boolean primaryWrittenByResultDoc() { return primaryWrittenByResultDoc; }
    public void setPrimaryWrittenByResultDoc(boolean written) { this.primaryWrittenByResultDoc = written; }
    public Deque<String> resultDocUriStack() { return stacks.resultDocUriStack(); }
    public Deque<XmlSerializer> serializerStack() { return stacks.serializerStack(); }
    public int temporaryOutputDepth() { return temporaryOutputDepth; }
    public void setTemporaryOutputDepth(int depth) { this.temporaryOutputDepth = depth; }

    public void enterTemporaryOutputState() { temporaryOutputDepth++; frameManager.pushTemplateFrameEntry(TemplateFrame.BARRIER); }
    public void exitTemporaryOutputState() {
        if (temporaryOutputDepth > 0) temporaryOutputDepth--;
        if (frameManager.hasTemplateFrames() && frameManager.templateFrameStack().peek().barrier()) {
            frameManager.popTemplateFrameEntry();
        }
    }

    // --- Template Frames, Packages, Attachments & Keys ---
    public Deque<TemplateFrame> templateFrameStack() { return frameManager.templateFrameStack(); }
    public void pushTemplateFrameEntry(TemplateFrame frame) { frameManager.pushTemplateFrameEntry(frame); }
    public TemplateFrame popTemplateFrameEntry() { return frameManager.popTemplateFrameEntry(); }
    public void pushTemplateContextNode(int nodeId) { frameManager.pushTemplateContextNode(nodeId); }
    public int templateContextNodeDepth() { return frameManager.templateContextNodeDepth(); }
    public void recordTemplateItems(Sequence seq) { if (frameManager.hasCapturingTemplateFrame()) RuntimeTemplateHelper.recordTemplateItems(frameManager.templateFrameStack(), seq); }
    public void recordTemplateItem(Item item) { if (frameManager.hasCapturingTemplateFrame()) RuntimeTemplateHelper.recordTemplateItem(frameManager.templateFrameStack(), item); }
    public void recordTemplateText(CharSequence text, boolean disableOutputEscaping) { if (frameManager.hasCapturingTemplateFrame()) RuntimeTemplateHelper.recordTemplateText(frameManager.templateFrameStack(), text, disableOutputEscaping); }
    public boolean isTemplateReturningSequence() { return frameManager.hasCapturingTemplateFrame() && RuntimeTemplateHelper.isTemplateReturningSequence(frameManager.templateFrameStack()); }

    public void pushPackageStylesheet(Object stylesheet) { stacks.pushPackageStylesheet(stylesheet); }
    public void popPackageStylesheet() { stacks.popPackageStylesheet(); }
    public Object currentPackageStylesheet() { return stacks.currentPackageStylesheet(); }
    public Deque<Object> iterateStack() { return stacks.iterateStack(); }
    public boolean isIterateBreak() { return stacks.isIterateBreak(); }
    public void setIterateBreak(boolean broken) { stacks.setIterateBreak(broken); }

    public Map<Object, Object> attachments() { return ensureAttachments(); }
    @SuppressWarnings("unchecked")
    public <T> T getAttachment(Object key) {
        if (aux != null && aux.attachments != null) return (T) aux.attachments.get(key);
        return "stylesheet".equals(key) ? (T) stylesheetAttachment : null;
    }
    public void setAttachment(Object key, Object value) {
        if ((aux == null || aux.attachments == null) && "stylesheet".equals(key)) { stylesheetAttachment = value; return; }
        if (value == null) { if (aux != null && aux.attachments != null) aux.attachments.remove(key); }
        else { ensureAttachments().put(key, value); }
    }

    public XmlSecurityPolicy xmlSecurityPolicy() { return xmlSecurityPolicy; }
    public void setXmlSecurityPolicy(XmlSecurityPolicy policy) { this.xmlSecurityPolicy = Objects.requireNonNullElse(policy, XmlSecurityPolicy.DEFAULT); }

    public List<KeyDefinition> currentKeys() {
        Object pkg = currentPackageStylesheet();
        if (pkg != null && exec != null && exec.hasPackageKeys(pkg)) return exec.getPackageKeys(pkg);
        List<KeyDefinition> keys = aux != null ? aux.currentKeys : null;
        if ((keys == null || keys.isEmpty()) && exec != null && !exec.keys().isEmpty()) {
            keys = ensureAux().ensureCurrentKeys();
            keys.addAll(exec.keys().values());
        }
        return keys != null ? keys : List.of();
    }

    public List<KeyDefinition> getCurrentKeys() { return currentKeys(); }
    public void setCurrentKeys(List<? extends KeyDefinition> keys) {
        if (keys == null || keys.isEmpty()) {
            if (aux != null && aux.currentKeys != null) aux.currentKeys.clear();
        } else {
            List<KeyDefinition> list = ensureAux().ensureCurrentKeys();
            list.clear();
            list.addAll(keys);
        }
        if (aux != null && aux.keyIndexCache != null) aux.keyIndexCache.clear();
    }

    public IdentityHashMap<NodeStore, Map<Object, Object>> keyIndexCache() { return ensureAux().ensureKeyIndexCache(); }
    public IdentityHashMap<NodeStore, Object> idIndexCache() { return ensureAux().ensureIdIndexCache(); }
    public Set<String> currentlyEvaluatingKeys() { return ensureAux().ensureCurrentlyEvaluatingKeys(); }
    public Set<String> getCurrentlyEvaluatingKeys() { return ensureAux().ensureCurrentlyEvaluatingKeys(); }
    public boolean isKeyEvaluating(String keyName) { return aux != null && aux.currentlyEvaluatingKeys != null && aux.currentlyEvaluatingKeys.contains(keyName); }
    public void startEvaluatingKey(String keyName) { ensureAux().ensureCurrentlyEvaluatingKeys().add(keyName); }
    public void finishEvaluatingKey(String keyName) { if (aux != null && aux.currentlyEvaluatingKeys != null) aux.currentlyEvaluatingKeys.remove(keyName); }

    // --- Regex, Grouping & Merge Delegation ---
    public void pushRegexGroups(String[] groups) { stacks.pushRegexGroups(groups); }
    public void popRegexGroups() { stacks.popRegexGroups(); }
    public String regexGroup(int groupNumber) { return stacks.regexGroup(groupNumber); }

    Supplier<Sequence> currentGroupSupplier() { return stacks.currentGroupSupplier(); }
    Supplier<Sequence> currentGroupingKeySupplier() { return stacks.currentGroupingKeySupplier(); }
    Deque<GroupingContext> groupingStack() { return stacks.groupingStack(); }
    Function<String, Sequence> currentMergeGroupResolver() { return stacks.currentMergeGroupResolver(); }
    Supplier<Sequence> currentMergeKeySupplier() { return stacks.currentMergeKeySupplier(); }
    Deque<MergeGroup> mergeStack() { return stacks.mergeStack(); }

    public void setCurrentGroupSupplier(Supplier<Sequence> s) { stacks.setCurrentGroupSupplier(s); }
    public void setCurrentGroupingKeySupplier(Supplier<Sequence> s) { stacks.setCurrentGroupingKeySupplier(s); }
    public void pushGroupingContext(NodeStore store, int[] group, Sequence key) { stacks.pushGroupingContext(store, group, key); }
    public void pushGroupingContext(NodeStore store, int[] group, int groupSize, boolean canonical, boolean hasSynthetic, Sequence key) {
        stacks.pushGroupingContext(store, group, groupSize, canonical, hasSynthetic, key);
    }
    public void pushGroupingContext(int[] group, Sequence key) { stacks.pushGroupingContext(null, group, key); }
    public void pushGroupingContext(GroupingContext gc) { stacks.pushGroupingContext(gc); }
    public void popGroupingContext() { stacks.popGroupingContext(); }
    public Sequence getCurrentGroup(NodeStore store) { return ControllerGroupingHelper.getCurrentGroup(this, store); }
    public Sequence getCurrentGroup() { return getCurrentGroup(null); }
    public Sequence getCurrentGroupingKey() { return ControllerGroupingHelper.getCurrentGroupingKey(this); }

    public void setCurrentMergeGroupResolver(Function<String, Sequence> r) { stacks.setCurrentMergeGroupResolver(r); }
    public void setCurrentMergeKeySupplier(Supplier<Sequence> s) { stacks.setCurrentMergeKeySupplier(s); }
    public void pushMergeContext(MergeGroup grp) { stacks.pushMergeContext(grp); }
    public void popMergeContext() { stacks.popMergeContext(); }
    public Sequence getCurrentMergeGroup(String sourceName) { return ControllerGroupingHelper.getCurrentMergeGroup(this, sourceName); }
    public Sequence getCurrentMergeGroup() { return getCurrentMergeGroup((String) null); }
    public Sequence getCurrentMergeKey() { return ControllerGroupingHelper.getCurrentMergeKey(this); }

    // --- Frame & Variable Delegation ---
    public Frame globalFrame() { return frameManager.globalFrame(); }
    public Frame currentFrame() { return frameManager.currentFrame(); }
    public int frameCount() { return frameManager.frameCount(); }
    public Map<String, Sequence> currentVariables() { return frameManager.currentVariables(); }
    public void setScopeHook(Runnable onPush, Runnable onPop) { frameManager.setScopeHook(onPush, onPop); }
    public Frame pushScopeFrame(int slotCapacity) { return frameManager.pushScopeFrame(slotCapacity); }
    public Frame pushScopeFrame() { return frameManager.pushScopeFrame(); }
    public void pushScope() { frameManager.pushScope(); }
    public void popScope() { frameManager.popScope(); }
    public Frame pushTemplateFrame(int slotCapacity) { return frameManager.pushTemplateFrame(slotCapacity); }
    public Frame pushTemplateFrame() { return frameManager.pushTemplateFrame(0); }
    public Frame pushClosureFrame(Sequence[] capturedSlots, Map<String, Sequence> capturedVars, int minSlots) { return frameManager.pushClosureFrame(capturedSlots, capturedVars, minSlots); }
    public void popTemplateFrame() { frameManager.popTemplateFrame(); }
    public Frame pushFrame(int slotCapacity) { return frameManager.pushFrame(slotCapacity); }
    public Frame pushFrame() { return frameManager.pushFrame(0); }
    public void pushExistingFrame(Frame frame) { frameManager.pushExistingFrame(frame); }
    public Frame popFrame() { return frameManager.popFrame(); }
    public void bindVariable(int slot, Sequence value) { frameManager.bindVariable(slot, value); }
    public Sequence lookupVariable(int slot) { return frameManager.lookupVariable(slot); }
    public Sequence getLocalVariable(int slot) { return frameManager.getLocalVariable(slot); }
    public void bindVariable(String name, Sequence value) { frameManager.bindVariable(name, value); }
    public Sequence lookupVariable(String name) { return frameManager.lookupVariable(name); }
    public void bindVariable(NodeStore store, int contextNode, String name, Object ast) { bindVariable(store, contextNode, name, ast, null); }
    public void bindVariable(NodeStore store, int contextNode, String name, Object ast, SequenceType asType) { frameManager.bindVariable(store, contextNode, name, ast, asType); }
    public void bindVariable(NodeStore store, int contextNode, String name, Sequence seq) { bindVariable(store, contextNode, name, (Object) seq, null); }
    public void bindVariable(NodeStore store, int contextNode, String name, Sequence seq, SequenceType asType) { bindVariable(store, contextNode, name, (Object) seq, asType); }
    public void bindVariableLiteral(String name, String text) { bindVariableLiteral(name, text, null); }
    public void bindVariableLiteral(String name, String text, SequenceType asType) { frameManager.bindVariableLiteral(name, text, asType); }
    public void bindVariableLiteral(int slotIndex, String name, String text) { bindVariableLiteral(slotIndex, name, text, null); }
    public void bindVariableLiteral(int slotIndex, String name, String text, SequenceType asType) { frameManager.bindVariableLiteral(slotIndex, name, text, asType); }
    public void setParam(String name, Sequence value) { frameManager.setParam(name, value); }
    public Sequence getParam(String name) { return frameManager.getParam(name); }
    public void setTunnelParam(String name, Sequence value) { frameManager.setTunnelParam(name, value); }
    public Sequence getTunnelParam(String name) { return frameManager.getTunnelParam(name); }
    public void passParam(String name, Sequence value) { frameManager.passParam(name, value); }
    public void passTunnelParam(String name, Sequence value) { frameManager.passTunnelParam(name, value); }
    public void pushPendingParams() { frameManager.pushPendingParams(); }
    public void popPendingParams() { frameManager.popPendingParams(); }
    public Deque<Map<String, Sequence>> tunnelStack() { return frameManager.tunnelStack(); }
    public Deque<Map<String, Sequence>> pendingParamsStack() { return frameManager.pendingParamsStack(); }
    public Deque<Map<String, Sequence>> pendingTunnelParamsStack() { return frameManager.pendingTunnelParamsStack(); }

    public Sequence getContextItem() {
        if (currentIterationItem() != null) return currentIterationItem();
        if (hasStreamContext()) {
            StreamedNodeItem sni = streamContext().currentNode();
            if (sni != null) return sni;
        }
        throw new DynamicError("XPDY0002", "Context item is absent");
    }

    // --- Modes, Rules, Iteration & Pinned fn:current() ---
    public String currentMode() { return stacks.currentMode(); }
    public String getCurrentMode() { return stacks.currentMode(); }
    public void setCurrentMode(String mode) { stacks.setCurrentMode(mode); }
    public void pushMode(String mode) { stacks.pushMode(mode); }
    public String popMode() { return stacks.popMode(); }
    public Deque<String> modeStack() { return stacks.modeStack(); }

    public TemplateRule currentRule() { return stacks.currentRule(); }
    public TemplateRule getCurrentRule() { return stacks.currentRule(); }
    public void setCurrentRule(TemplateRule rule) { stacks.setCurrentRule(rule); }
    public void pushRule(TemplateRule rule) { stacks.pushRule(rule); }
    public TemplateRule popRule() { return stacks.popRule(); }
    public Deque<TemplateRule> ruleStack() { return stacks.ruleStack(); }

    public void pushIteration(int position, int size) { stacks.pushIteration(position, size, null); }
    public void pushIteration(int position, int size, Item item) { stacks.pushIteration(position, size, item); }
    public void popIteration() { stacks.popIteration(); }
    public int currentPosition() { return stacks.currentPosition(); }
    public int currentSize() { return stacks.currentSize(); }
    public Item currentIterationItem() { return stacks.currentIterationItem(); }
    public Deque<IterationContext> iterationStack() { return stacks.iterationStack(); }

    public Item pinnedCurrentItem() { return stacks.pinnedCurrentItem(); }
    public boolean hasPinnedCurrentBarrier() { return stacks.hasPinnedCurrentBarrier(); }
    public void pushPinnedCurrentIfAbsent(NodeStore store, int contextNode) { stacks.pushPinnedCurrentIfAbsent(this, store, contextNode); }
    public void pushCurrentItemBarrier() { stacks.pushCurrentItemBarrier(); }
    public void popPinnedCurrent() { stacks.popPinnedCurrent(); }

    // --- Synthetic Nodes Delegation ---
    public int registerSyntheticItem(Item item) { return ensureAux().ensureTransientNodes().register(item); }
    public void putSyntheticItem(int id, Item item) { ensureAux().ensureTransientNodes().put(id, item); }
    public Item getSyntheticItem(int id) { return (aux != null && aux.transientNodes != null) ? aux.transientNodes.get(id) : null; }
    public Item removeSyntheticItem(int id) { return (aux != null && aux.transientNodes != null) ? aux.transientNodes.remove(id) : null; }
    public NodeStore resolveStore(NodeStore store, int contextNode) { return (aux != null && aux.transientNodes != null) ? aux.transientNodes.resolveStore(store, contextNode) : store; }
    public int resolveNodeId(int contextNode) { return (aux != null && aux.transientNodes != null) ? aux.transientNodes.resolveNodeId(contextNode) : contextNode; }
    public int toContextNode(NodeStore store, Item item) {
        if (item == null) return -1;
        if (item instanceof NodeItem ni && ni.nodeStore() == store) return ni.nodeId();
        return ensureAux().ensureTransientNodes().register(item);
    }

    public void checkReadUriAllowed(String uri) { if (aux != null && aux.resourceConflicts != null) aux.resourceConflicts.checkReadAllowed(uri); }
    public void recordReadUri(String uri) { ensureAux().ensureResourceConflicts().recordRead(uri); }
    public void recordWriteUri(String uri) { ensureAux().ensureResourceConflicts().recordWrite(uri); }

    public void trackResource(Object resource) { if (resource instanceof AutoCloseable) ensureAux().ensureResourceTracker().track(resource); }
    public boolean hasTrackedResources() { return aux != null && aux.resourceTracker != null && aux.resourceTracker.hasTrackedResources(); }
    public void closeTransformResources(Set<NodeStore> retained) { if (aux != null && aux.resourceTracker != null) aux.resourceTracker.closeUnretained(retained); }

    public void reset() {
        frameManager.reset();
        stacks.reset();
        if (aux != null) aux.reset();
        baseOutputUri = null;
        dynamicEvaluation = false;
        capabilities = ProcessorCapabilities.DEFAULT;
        strictBytecodeOnly = false;
        rawResultSequence = null;
        lastCapturedSequence = null;
        assertionsEnabled = true;
        messageListener = null;
        messageDepth = 0;
        resultDocumentHandler = null;
        activeCompiledStylesheet = null;
        primaryWrittenByResultDoc = false;
        temporaryOutputDepth = 0;
        stylesheetStore = null;
        stylesheetAttachment = null;
        namePool = null;
        initialDocument = null;
        initialContextNode = -1;
        initialContextNodeSet = false;
        defaultLanguage = "en";
        collationResolver = null;
        randomSeed = null;
        packageLocator = PackageLocator.EMPTY;
        xmlSecurityPolicy = XmlSecurityPolicy.DEFAULT;
        if (this.exec != null && !this.exec.isEmpty()) bindExecutableInternal(this.exec);
    }

    public void run(Runnable action) { ScopedValue.where(CURRENT, this).run(action); }
    public <T> T call(Callable<T> action) throws Exception { return ScopedValue.where(CURRENT, this).call(action::call); }
}

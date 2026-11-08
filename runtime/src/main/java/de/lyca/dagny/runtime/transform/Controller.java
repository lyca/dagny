package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.fn.DecimalFormatResolver;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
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

    private static volatile VariableBinder defaultVariableBinder;

    public static void setDefaultVariableBinder(VariableBinder binder) {
        defaultVariableBinder = binder;
    }

    @FunctionalInterface
    public interface XPathEvaluatorBridge {
        Sequence evaluate(Object ast, NodeStore store, int contextNode, int position, int last, Map<String, Sequence> variables);
        default Sequence evaluateItem(Controller controller, Object ast, Item item, int position, int last, Map<String, Sequence> variables) {
            return evaluate(ast, null, -1, position, last, variables);
        }
    }

    @FunctionalInterface
    public interface PatternMatcherBridge {
        boolean matches(Object ast, NodeStore store, int contextNode);
        default boolean matchesItem(Controller controller, Object ast, Item item) {
            return false;
        }
    }

    @FunctionalInterface
    public interface AvtEvaluator {
        String evaluate(NodeStore store, int contextNode, Object avt);
        default String evaluateItem(Controller controller, Item item, Object avt) {
            return evaluate(null, -1, avt);
        }
    }

    private static volatile XPathEvaluatorBridge defaultXPathEvaluatorBridge;
    private static volatile PatternMatcherBridge defaultPatternMatcherBridge;
    private static volatile AvtEvaluator defaultAvtEvaluator;

    public static void setDefaultXPathEvaluatorBridge(XPathEvaluatorBridge bridge) {
        defaultXPathEvaluatorBridge = bridge;
    }

    public static void setDefaultPatternMatcherBridge(PatternMatcherBridge bridge) {
        defaultPatternMatcherBridge = bridge;
    }

    public static void setDefaultAvtEvaluator(AvtEvaluator evaluator) {
        defaultAvtEvaluator = evaluator;
    }

    @FunctionalInterface
    public interface StreamingNavigatorBridge {
        void navigate(Controller controller, de.lyca.dagny.runtime.streaming.StreamContext sCtx, Object selectAst, StreamNodeConsumer consumer) throws Exception;
    }

    @FunctionalInterface
    public interface StreamNodeConsumer {
        void accept(de.lyca.dagny.runtime.streaming.StreamedNodeItem item, de.lyca.dagny.runtime.nodestore.NodeStore store, int contextNode, int depth) throws Exception;
    }

    private static volatile StreamingNavigatorBridge defaultStreamingNavigatorBridge;

    public static void setDefaultStreamingNavigatorBridge(StreamingNavigatorBridge bridge) {
        defaultStreamingNavigatorBridge = bridge;
    }

    @FunctionalInterface
    public interface OutputPropertiesResolver {
        OutputProperties resolveOutputProperties(Controller controller, String format, Map<String, String> inScopeNs, String useCharacterMaps);
    }

    private static volatile OutputPropertiesResolver defaultOutputPropertiesResolver;

    public static void setDefaultOutputPropertiesResolver(OutputPropertiesResolver resolver) {
        defaultOutputPropertiesResolver = resolver;
    }

    @FunctionalInterface
    public interface TransformBridge {
        Sequence transform(Controller ctrl, Item options);
    }

    private static volatile TransformBridge defaultTransformBridge;

    public static void setDefaultTransformBridge(TransformBridge bridge) {
        defaultTransformBridge = bridge;
    }

    public static TransformBridge getDefaultTransformBridge() {
        return defaultTransformBridge;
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

    private Executable exec;
    private final Frame globalFrame;
    private final Deque<Frame> frames = new ArrayDeque<>();
    private final IdentityHashMap<NodeStore, Map<String, AccumulatorValues>> accumulatorCache = new IdentityHashMap<>();
    private final IdentityHashMap<NodeStore, Set<String>> applicableAccumulators = new IdentityHashMap<>();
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
    private final Map<String, Sequence> nextFrameParams = new HashMap<>();
    private final Map<String, Sequence> nextFrameTunnelParams = new HashMap<>();
    private final Deque<Map<String, Sequence>> tunnelStack = new ArrayDeque<>();
    public Deque<Map<String, Sequence>> tunnelStack() { return tunnelStack; }

    private final Deque<String> baseUriStack = new ArrayDeque<>();
    private final Deque<String[]> regexGroupStack = new ArrayDeque<>();

    public record GroupingContext(NodeStore store, int[] group, Sequence key) {}
    private final Deque<GroupingContext> groupingStack = new ArrayDeque<>();
    private Supplier<Sequence> currentGroupSupplier;
    private Supplier<Sequence> currentGroupingKeySupplier;

    public record MergeGroup(
            List<Item> allItems,
            Map<String, List<Item>> sourceItems,
            Sequence compositeKey,
            Set<String> validSourceNames
    ) {
        public static final MergeGroup ABSENT = new MergeGroup(null, null, null, Set.of());
    }
    private final Deque<MergeGroup> mergeStack = new ArrayDeque<>();
    private Function<String, Sequence> currentMergeGroupResolver;
    private Supplier<Sequence> currentMergeKeySupplier;

    private String baseOutputUri;
    private Supplier<Sequence> currentOutputUriSupplier;
    private DecimalFormatResolver decimalFormatResolver;

    private Runnable onPushScope;
    private Runnable onPopScope;
    private VariableBinder variableBinder;
    private XPathEvaluatorBridge xpathEvaluatorBridge = defaultXPathEvaluatorBridge;
    private PatternMatcherBridge patternMatcherBridge = defaultPatternMatcherBridge;
    private AvtEvaluator avtEvaluator = defaultAvtEvaluator;
    private OutputPropertiesResolver outputPropertiesResolver = defaultOutputPropertiesResolver;
    private StreamingNavigatorBridge streamingNavigatorBridge = defaultStreamingNavigatorBridge;
    private Map<String, String> stylesheetNamespaces;
    private final Deque<Boolean> focusResetStack = new ArrayDeque<>();
    private final Deque<StreamContext> streamContextStack = new ArrayDeque<>();
    private NamePool namePool;
    private final Deque<Boolean> streamCopyElementStack = new ArrayDeque<>();

    // --- Document & Node State ---
    private final Map<String, NodeStore> documentCache = new HashMap<>();
    private NodeStore initialDocument;
    private int initialContextNode = -1;
    private NodeStore stylesheetStore;

    // --- Accumulator & Variable State ---
    private final List<AccumulatorDefinition> currentAccumulators = new ArrayList<>();
    private final LinkedHashSet<String> currentlyEvaluatingVariables = new LinkedHashSet<>();
    private final Set<String> currentlyEvaluatingAccumulators = new HashSet<>();
    private String currentlyEvaluatingPostDescentAccumulator;
    private boolean dynamicEvaluation;
    private boolean dynamicEvaluationEnabled = true;

    // --- Function & Result State ---
    private final Map<String, FunctionDefinition> activeFunctions = new HashMap<>();
    private Sequence rawResultSequence;
    private Sequence lastCapturedSequence;
    private final Map<Object, Sequence> functionCache = new HashMap<>();

    // --- Messages & Assertions ---
    private boolean assertionsEnabled = true;
    private final List<String> recordedMessages = new ArrayList<>();
    private int messageDepth;

    // --- Precedence, Ranking & Priorities ---
    private final Deque<Integer> precedenceStack = new ArrayDeque<>();
    private final Deque<Integer> minPrecedenceStack = new ArrayDeque<>();
    private final Deque<Integer> ruleRankStack = new ArrayDeque<>();
    private final Deque<Integer> declarationIdStack = new ArrayDeque<>();
    private final Deque<Double> priorityStack = new ArrayDeque<>();

    // --- Collations & Backwards Compatibility ---
    private final Deque<String> defaultCollationStack = new ArrayDeque<>();
    private String defaultCollation;
    private final Deque<Boolean> backwardsCompatibleStack = new ArrayDeque<>();

    // --- Parameters ---
    private final Map<String, Sequence> suppliedParameters = new HashMap<>();
    private final Map<String, List<String>> collections = new HashMap<>();

    public void registerCollection(String uri, List<String> docUris) {
        collections.put(uri != null ? uri : "", new ArrayList<>(docUris));
    }

    public List<String> getCollectionUris(String uri) {
        return collections.get(uri != null ? uri : "");
    }

    public Map<String, List<String>> collections() {
        return collections;
    }

    // --- Output & Serializers ---
    private ResultDocumentHandler resultDocumentHandler;
    private CompiledStylesheet activeCompiledStylesheet;
    private boolean primaryWrittenByResultDoc;
    private final Deque<String> resultDocUriStack = new ArrayDeque<>();
    private final Deque<XmlSerializer> serializerStack = new ArrayDeque<>();
    private int temporaryOutputDepth;
    private final Deque<TryScope> tryScopeStack = new ArrayDeque<>();
    public Deque<TryScope> tryScopeStack() { return tryScopeStack; }
    public TryScope currentTryScope() { return tryScopeStack.peek(); }

    // --- Frames & Loop Stacks ---
    private final Deque<TemplateFrame> templateFrameStack = new ArrayDeque<>();
    private final Deque<Integer> templateContextNodeStack = new ArrayDeque<>();
    public Deque<Integer> templateContextNodeStack() { return templateContextNodeStack; }
    private final Deque<Object> iterateStack = new ArrayDeque<>();

    // --- Generic Attachments ---
    private final Map<Object, Object> attachments = new HashMap<>();

    public interface VariableBinder {
        void bindVariable(Controller controller, NodeStore store, int contextNode, String name, Object ast, String asTypeStr);
        void bindVariableLiteral(Controller controller, String name, String text, String asTypeStr);
    }

    // --- TryScope Transaction Lifecycle ---

    public XmlSerializer enterTryScope(XmlSerializer current, boolean rollbackOutput) {
        java.io.StringWriter sw = null;
        XmlSerializer bufferSer = null;
        if (rollbackOutput) {
            sw = new java.io.StringWriter();
            OutputProperties p = current != null && current.getProperties() != null
                    ? current.getProperties()
                    : (serializer != null && serializer.getProperties() != null
                            ? serializer.getProperties()
                            : OutputProperties.DEFAULT);
            OutputProperties sanitized = new OutputProperties(
                    p.method(), p.byteOrderMark(), p.cdataSectionElements(), p.doctypePublic(), p.doctypeSystem(),
                    p.encoding(), p.indent(), p.mediaType(), true, p.standalone(), p.version(),
                    p.characterMaps(), p.escapeUriAttributes(), p.isMethodExplicit(), p.includeContentType(),
                    p.htmlVersion(), p.allowDuplicateNames()
            );
            if (current instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer cs) {
                bufferSer = new de.lyca.dagny.runtime.serializer.CaptureSerializer(sw, cs.hasAsType(), sanitized);
            } else {
                bufferSer = new XmlSerializer(sw, sanitized);
            }
        }

        int mutations = current != null ? current.contentMutationCount() : 0;
        TryScope scope = new TryScope(
                rollbackOutput,
                current,
                sw,
                bufferSer,
                frames.size(),
                serializerStack.size(),
                resultDocUriStack.size(),
                baseUriStack.size(),
                defaultCollationStack.size(),
                temporaryOutputDepth,
                messageDepth,
                primaryWrittenByResultDoc,
                mutations
        );
        tryScopeStack.push(scope);
        pushScope();

        return rollbackOutput ? bufferSer : current;
    }

    public XmlSerializer enterTryScope(XmlSerializer current) {
        return enterTryScope(current, true);
    }

    public XmlSerializer commitTryScope() {
        if (tryScopeStack.isEmpty()) {
            return serializer;
        }
        TryScope scope = tryScopeStack.pop();
        popScope();

        if (scope.rollbackOutput() && scope.bufferSerializer() != null && scope.origSerializer() != null) {
            if (scope.origSerializer() instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer origCs && scope.bufferSerializer() instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer bufCs) {
                for (de.lyca.dagny.runtime.xdm.Item itm : bufCs.getCapturedItems()) {
                    origCs.recordItem(itm);
                }
            } else if (scope.bufferWriter() != null) {
                String bufferedText = scope.bufferWriter().toString();
                if (!bufferedText.isEmpty()) {
                    scope.origSerializer().characters(bufferedText, true);
                }
            }
        }

        if (!tryScopeStack.isEmpty()) {
            tryScopeStack.peek().openedResultDocuments().addAll(scope.openedResultDocuments());
        }

        return scope.origSerializer();
    }

    public XmlSerializer rollbackTryScope(Throwable t) {
        if (tryScopeStack.isEmpty()) {
            return serializer;
        }
        TryScope scope = tryScopeStack.pop();

        if (!scope.rollbackOutput()
                && scope.origSerializer() != null
                && scope.origSerializer().contentMutationCount() > scope.mutationCountSnapshot()) {
            throw new XsltDynamicError("XTDE3530",
                    "Cannot recover state of result tree in xsl:try because rollback-output is disabled and output was written");
        }

        while (frames.size() > scope.frameDepth()) {
            popFrame();
        }
        while (serializerStack.size() > scope.serializerStackDepth()) {
            serializerStack.pop();
        }
        while (resultDocUriStack.size() > scope.resultDocUriStackDepth()) {
            resultDocUriStack.pop();
        }
        while (baseUriStack.size() > scope.baseUriStackDepth()) {
            baseUriStack.pop();
        }
        while (defaultCollationStack.size() > scope.defaultCollationStackDepth()) {
            defaultCollationStack.pop();
        }
        this.temporaryOutputDepth = scope.temporaryOutputDepth();
        this.messageDepth = scope.messageDepth();
        this.primaryWrittenByResultDoc = scope.primaryWrittenByResultDoc();

        if (scope.rollbackOutput()) {
            ResultDocumentHandler handler = resultDocumentHandler();
            if (handler != null) {
                for (String href : scope.openedResultDocuments()) {
                    try {
                        handler.discardResultDocument(href);
                    } catch (Exception ignored) {}
                }
            }
        } else {
            if (!tryScopeStack.isEmpty()) {
                tryScopeStack.peek().openedResultDocuments().addAll(scope.openedResultDocuments());
            }
        }

        pushScope();
        return scope.origSerializer();
    }

    public Controller(Executable exec, DynamicContext dynamicContext) {
        this.exec = exec;
        this.dynamicContext = dynamicContext != null ? dynamicContext : DynamicContext.standard();
        if (this.exec != null && this.exec.staticContext() != null && this.exec.staticContext().defaultCollation() != null) {
            this.defaultCollation = this.exec.staticContext().defaultCollation();
        }
        this.variableBinder = defaultVariableBinder;
        // Initialize root global frame
        this.globalFrame = new Frame(null, 32);
        this.frames.push(this.globalFrame);
        this.tunnelStack.push(new HashMap<>());
        pendingParamsStack.push(new HashMap<>());
        this.pendingParamsStack.push(new HashMap<>());
        if (this.exec != null && !this.exec.isEmpty()) {
            bindExecutableInternal(this.exec);
        }
    }

    public Controller(Executable exec) {
        this(exec, DynamicContext.standard());
    }

    public Controller() {
        this(null, DynamicContext.standard());
    }

    public void setXPathEvaluatorBridge(XPathEvaluatorBridge bridge) {
        this.xpathEvaluatorBridge = bridge;
    }

    public void setPatternMatcherBridge(PatternMatcherBridge bridge) {
        this.patternMatcherBridge = bridge;
    }

    public void setAvtEvaluator(AvtEvaluator evaluator) {
        this.avtEvaluator = evaluator;
    }

    public void setStreamingNavigatorBridge(StreamingNavigatorBridge bridge) {
        this.streamingNavigatorBridge = bridge;
    }

    public StreamingNavigatorBridge streamingNavigatorBridge() {
        return streamingNavigatorBridge != null ? streamingNavigatorBridge : defaultStreamingNavigatorBridge;
    }

    public void setOutputPropertiesResolver(OutputPropertiesResolver resolver) {
        this.outputPropertiesResolver = resolver;
    }

    public OutputProperties resolveOutputProperties(String format, Map<String, String> inScopeNs, String useCharacterMaps) {
        OutputPropertiesResolver resolver = outputPropertiesResolver != null ? outputPropertiesResolver : defaultOutputPropertiesResolver;
        if (resolver != null) {
            return resolver.resolveOutputProperties(this, format, inScopeNs, useCharacterMaps);
        }
        return OutputProperties.DEFAULT;
    }

    public Map<String, String> stylesheetNamespaces() {
        return stylesheetNamespaces;
    }

    public NamePool namePool() {
        if (namePool != null) {
            return namePool;
        }
        if (exec != null && exec.namePool() != null) {
            return exec.namePool();
        }
        return NamePool.getDefault();
    }

    public void setNamePool(NamePool namePool) {
        this.namePool = namePool;
    }

    public void setStylesheetNamespaces(Map<String, String> namespaces) {
        this.stylesheetNamespaces = namespaces;
    }

    public StreamContext streamContext() {
        return streamContextStack.peek();
    }

    public StreamContext getStreamContext() {
        return streamContextStack.peek();
    }

    public void pushStreamContext(StreamContext context) {
        if (context != null) {
            streamContextStack.push(context);
        }
    }

    public StreamContext popStreamContext() {
        return streamContextStack.isEmpty() ? null : streamContextStack.pop();
    }

    public void setStreamContext(StreamContext context) {
        streamContextStack.clear();
        if (context != null) {
            streamContextStack.push(context);
        }
    }

    public boolean hasStreamContext() {
        return !streamContextStack.isEmpty();
    }

    public boolean isStreaming() {
        return hasStreamContext();
    }

    public StreamedNodeItem currentStreamedNode() {
        StreamContext sc = streamContext();
        return sc != null ? sc.currentNode() : null;
    }

    public void pushStreamCopyElement(boolean isElement) {
        streamCopyElementStack.push(isElement);
    }

    public boolean popStreamCopyElement() {
        return !streamCopyElementStack.isEmpty() && streamCopyElementStack.pop();
    }

    public Boolean popStreamCopyKind() {
        return !streamCopyElementStack.isEmpty() ? streamCopyElementStack.pop() : null;
    }

    public Sequence evalSequence(NodeStore store, int contextNode, Object ast) {
        if (ast == null) return Sequence.empty();
        if (ast instanceof Sequence seq) return seq;
        int curPos = currentPosition();
        int curSz = currentSize();
        int pos = curPos > 0 ? curPos : 1;
        int sz = curSz > 0 ? curSz : 1;
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(item, pos, sz, ast);
        }
        if (contextNode == NodeStore.NULL_NODE && currentIterationItem() != null) {
            return evalSequenceWithFocus(currentIterationItem(), pos, sz, ast);
        }
        if ((store == null || contextNode < 0) && hasStreamContext()) {
            StreamedNodeItem sni = currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(sni, pos, sz, ast);
        }
        XPathEvaluatorBridge bridge = xpathEvaluatorBridge != null ? xpathEvaluatorBridge : defaultXPathEvaluatorBridge;
        if (bridge != null) {
            try {
                return bridge.evaluate(ast, store, contextNode, pos, sz, Collections.emptyMap());
            } catch (Exception e) {
                if (messageDepth() > 0) return Sequence.empty();
                throw e;
            }
        }
        return Sequence.empty();
    }

    public Sequence evalSequenceWithFocus(NodeStore store, int contextNode, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item != null) return evalSequenceWithFocus(item, position, last, ast);
        }
        if ((store == null || contextNode < 0) && hasStreamContext()) {
            StreamedNodeItem sni = currentStreamedNode();
            if (sni != null) return evalSequenceWithFocus(sni, position, last, ast);
        }
        XPathEvaluatorBridge bridge = xpathEvaluatorBridge != null ? xpathEvaluatorBridge : defaultXPathEvaluatorBridge;
        if (bridge != null) {
            try {
                return bridge.evaluate(ast, store, contextNode, position, last, Collections.emptyMap());
            } catch (Exception e) {
                if (messageDepth() > 0) return Sequence.empty();
                throw e;
            }
        }
        return Sequence.empty();
    }

    public Sequence evalSequence(Item item, Object ast) {
        return evalSequenceWithFocus(item, 1, 1, ast);
    }

    public Sequence evalSequenceWithFocus(Item item, int position, int last, Object ast) {
        if (ast == null) return Sequence.empty();
        if (item instanceof NodeItem ni) {
            return evalSequenceWithFocus(ni.nodeStore(), ni.nodeId(), position, last, ast);
        }
        XPathEvaluatorBridge bridge = xpathEvaluatorBridge != null ? xpathEvaluatorBridge : defaultXPathEvaluatorBridge;
        if (bridge != null) {
            try {
                return bridge.evaluateItem(this, ast, item, position, last, Collections.emptyMap());
            } catch (Exception e) {
                if (messageDepth() > 0) return Sequence.empty();
                throw e;
            }
        }
        return Sequence.empty();
    }

    public boolean matchesPattern(NodeStore store, int contextNode, Object patternAst) {
        if (patternAst == null) return false;
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item != null) return matchesPattern(item, patternAst);
        }
        if (contextNode == NodeStore.NULL_NODE && currentIterationItem() != null) {
            return matchesPattern(currentIterationItem(), patternAst);
        }
        if ((store == null || contextNode < 0) && hasStreamContext()) {
            StreamedNodeItem sni = currentStreamedNode();
            if (sni != null) return matchesPattern(sni, patternAst);
        }
        if (store == null || contextNode < 0) return false;
        PatternMatcherBridge bridge = patternMatcherBridge != null ? patternMatcherBridge : defaultPatternMatcherBridge;
        if (bridge != null) {
            return bridge.matches(patternAst, store, contextNode);
        }
        return false;
    }

    public boolean matchesPattern(Item item, Object patternAst) {
        if (patternAst == null || item == null) return false;
        if (item instanceof NodeItem ni) {
            return matchesPattern(ni.nodeStore(), ni.nodeId(), patternAst);
        }
        PatternMatcherBridge bridge = patternMatcherBridge != null ? patternMatcherBridge : defaultPatternMatcherBridge;
        if (bridge != null) {
            return bridge.matchesItem(this, patternAst, item);
        }
        return false;
    }

    public String evaluateAvt(NodeStore store, int contextNode, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item != null) return evaluateAvt(item, avt);
        }
        if (contextNode == NodeStore.NULL_NODE && currentIterationItem() != null) {
            return evaluateAvt(currentIterationItem(), avt);
        }
        if ((store == null || contextNode < 0) && hasStreamContext()) {
            StreamedNodeItem sni = currentStreamedNode();
            if (sni != null) return evaluateAvt(sni, avt);
        }
        AvtEvaluator eval = avtEvaluator != null ? avtEvaluator : defaultAvtEvaluator;
        if (eval != null) {
            try {
                return eval.evaluate(store, contextNode, avt);
            } catch (Exception e) {
                if (messageDepth() > 0) return "";
                throw e;
            }
        }
        return avt.toString();
    }

    public String evaluateAvt(Item item, Object avt) {
        if (avt == null) return "";
        if (avt instanceof String s && !s.contains("{")) return s;
        if (item instanceof NodeItem ni) {
            return evaluateAvt(ni.nodeStore(), ni.nodeId(), avt);
        }
        AvtEvaluator eval = avtEvaluator != null ? avtEvaluator : defaultAvtEvaluator;
        if (eval != null) {
            try {
                return eval.evaluateItem(this, item, avt);
            } catch (Exception e) {
                if (messageDepth() > 0) return "";
                throw e;
            }
        }
        return avt.toString();
    }

    public void enterFocusReset() {
        focusResetStack.push(true);
    }

    public void enterFocusEstablished() {
        focusResetStack.push(false);
    }

    public void exitFocusReset() {
        if (!focusResetStack.isEmpty()) {
            focusResetStack.pop();
        }
    }

    public Deque<Boolean> focusResetStack() {
        return focusResetStack;
    }

    public boolean isFocusReset() {
        return !focusResetStack.isEmpty() && focusResetStack.peek();
    }

    // --- Executable & Static/Dynamic State ---

    public Executable exec() {
        return exec != null ? exec : Executable.empty();
    }

    public Executable getExecutable() {
        return exec != null ? exec : Executable.empty();
    }

    public void bindExecutableIfAbsent(Executable executable) {
        if (executable == null) return;
        if (this.exec == null || this.exec.isEmpty()) {
            this.exec = executable;
            bindExecutableInternal(executable);
        }
    }

    private void bindExecutableInternal(Executable executable) {
        if (this.namePool == null && executable.namePool() != null) {
            this.namePool = executable.namePool();
        }
        if (executable.staticContext() != null && executable.staticContext().defaultCollation() != null) {
            this.defaultCollation = executable.staticContext().defaultCollation();
        }
        if (executable.stylesheet() != null) {
            setAttachment("stylesheet", executable.stylesheet());
        }
        if (this.stylesheetStore == null && executable.stylesheetStore() != null) {
            this.stylesheetStore = executable.stylesheetStore();
        }
        // Note: stylesheetNamespaces should not be set here to avoid leaking namespace declarations into output serialization
        if (executable.staticContext() != null && executable.staticContext().baseUri() != null) {
            pushBaseUri(executable.staticContext().baseUri());
        }
        if (executable.decimalFormatResolver() != null) {
            setDecimalFormatResolver(executable.decimalFormatResolver());
        }
        if (!executable.keys().isEmpty()) {
            setCurrentKeys(new java.util.ArrayList<>(executable.keys().values()));
        }
        if (!executable.accumulators().isEmpty()) {
            setCurrentAccumulators(new java.util.ArrayList<>(executable.accumulators().values()));
        }
        if (!executable.functions().isEmpty()) {
            activeFunctions();
        }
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

    public String currentBaseUri() {
        return baseUri();
    }

    public void setBaseOutputUri(String uri) {
        this.baseOutputUri = uri;
    }

    public String baseOutputUri() {
        return baseOutputUri;
    }

    public void setCurrentOutputUriSupplier(Supplier<Sequence> supplier) {
        this.currentOutputUriSupplier = supplier;
    }

    public Sequence currentOutputUri() {
        if (currentOutputUriSupplier != null) {
            return currentOutputUriSupplier.get();
        }
        Sequence res = DocumentRuntime.currentResultDocument(this);
        if (res != null && !res.isEmpty()) {
            return res;
        }
        if (dynamicContext != null && dynamicContext.currentOutputUri() != null) {
            return StringValue.of(dynamicContext.currentOutputUri());
        }
        return Sequence.empty();
    }

    public DecimalFormatResolver decimalFormatResolver() {
        if (decimalFormatResolver == null && exec != null) {
            return exec.decimalFormatResolver();
        }
        return decimalFormatResolver;
    }

    public DecimalFormatResolver getDecimalFormatResolver() {
        return decimalFormatResolver();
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

    public void setApplicableAccumulators(NodeStore store, Set<String> accNames) {
        if (store != null) {
            applicableAccumulators.put(store, accNames != null ? new HashSet<>(accNames) : Set.of());
        }
    }

    public Set<String> getApplicableAccumulators(NodeStore store) {
        return applicableAccumulators.get(store);
    }

    public boolean hasApplicableAccumulators(NodeStore store) {
        return applicableAccumulators.containsKey(store);
    }

    public AccumulatorValues getAccumulatorValues(NodeStore store, String qname) {
        Map<String, AccumulatorValues> storeMap = accumulatorCache.get(store);
        return storeMap != null ? storeMap.get(qname) : null;
    }

    public Map<String, AccumulatorValues> getAllAccumulatorValues(NodeStore store) {
        return accumulatorCache.get(store);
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

    // --- Document & Node State ---

    public Map<String, NodeStore> documentCache() {
        return documentCache;
    }

    public NodeStore initialDocument() {
        return initialDocument;
    }

    public void setInitialDocument(NodeStore doc) {
        this.initialDocument = doc;
    }

    public int initialContextNode() {
        return initialContextNode;
    }

    public void setInitialContextNode(int node) {
        this.initialContextNode = node;
    }

    public NodeStore stylesheetStore() {
        return stylesheetStore;
    }

    public void setStylesheetStore(NodeStore store) {
        this.stylesheetStore = store;
    }

    // --- Accumulator & Variable State ---

    public List<AccumulatorDefinition> currentAccumulators() {
        if (currentAccumulators.isEmpty() && exec != null && !exec.accumulators().isEmpty()) {
            currentAccumulators.addAll(exec.accumulators().values());
        }
        return currentAccumulators;
    }

    public void setCurrentAccumulators(List<? extends AccumulatorDefinition> accs) {
        this.currentAccumulators.clear();
        if (accs != null) {
            this.currentAccumulators.addAll(accs);
        }
    }

    public LinkedHashSet<String> currentlyEvaluatingVariables() {
        return currentlyEvaluatingVariables;
    }

    public Set<String> currentlyEvaluatingAccumulators() {
        return currentlyEvaluatingAccumulators;
    }

    public String currentlyEvaluatingPostDescentAccumulator() {
        return currentlyEvaluatingPostDescentAccumulator;
    }

    public void setCurrentlyEvaluatingPostDescentAccumulator(String acc) {
        this.currentlyEvaluatingPostDescentAccumulator = acc;
    }

    public boolean dynamicEvaluation() {
        return dynamicEvaluation;
    }

    public void setDynamicEvaluation(boolean dynamicEvaluation) {
        this.dynamicEvaluation = dynamicEvaluation;
    }

    public boolean dynamicEvaluationEnabled() {
        return dynamicEvaluationEnabled;
    }

    public boolean isDynamicEvaluationEnabled() {
        return dynamicEvaluationEnabled;
    }

    public void setDynamicEvaluationEnabled(boolean enabled) {
        this.dynamicEvaluationEnabled = enabled;
    }

    // --- Function & Result State ---

    public Map<String, FunctionDefinition> activeFunctions() {
        if (activeFunctions.isEmpty() && exec != null && !exec.functions().isEmpty()) {
            for (FunctionDefinition f : exec.functions()) {
                activeFunctions.put(f.name() + "#" + f.arity(), f);
                String name = f.name();
                String local = name.contains(":") ? name.substring(name.indexOf(":") + 1) : name;
                activeFunctions.putIfAbsent(local + "#" + f.arity(), f);
                if (f.namespaceUri() != null && !f.namespaceUri().isEmpty()) {
                    activeFunctions.put("Q{" + f.namespaceUri() + "}" + local + "#" + f.arity(), f);
                } else {
                    activeFunctions.put("Q{}" + local + "#" + f.arity(), f);
                }
            }
        }
        return activeFunctions;
    }

    public Sequence rawResultSequence() {
        return rawResultSequence;
    }

    public void setRawResultSequence(Sequence seq) {
        this.rawResultSequence = seq;
    }

    public Sequence lastCapturedSequence() {
        return lastCapturedSequence;
    }

    public void setLastCapturedSequence(Sequence seq) {
        this.lastCapturedSequence = seq;
    }

    public Map<Object, Sequence> functionCache() {
        return functionCache;
    }

    // --- Messages & Assertions ---

    public boolean assertionsEnabled() {
        return assertionsEnabled;
    }

    public void setAssertionsEnabled(boolean enabled) {
        this.assertionsEnabled = enabled;
    }

    public List<String> recordedMessages() {
        return recordedMessages;
    }

    public int messageDepth() {
        return messageDepth;
    }

    public void setMessageDepth(int depth) {
        this.messageDepth = depth;
    }

    // --- Precedence, Ranking & Priorities ---

    public Deque<Integer> precedenceStack() {
        return precedenceStack;
    }

    public Deque<Integer> minPrecedenceStack() {
        return minPrecedenceStack;
    }

    public Deque<Integer> ruleRankStack() {
        return ruleRankStack;
    }

    public Deque<Integer> declarationIdStack() {
        return declarationIdStack;
    }

    public Deque<Double> priorityStack() {
        return priorityStack;
    }

    // --- Collations & Backwards Compatibility ---

    public Deque<String> defaultCollationStack() {
        return defaultCollationStack;
    }

    public String defaultCollation() {
        if (!defaultCollationStack.isEmpty()) {
            return defaultCollationStack.peek();
        }
        return defaultCollation;
    }

    public void setDefaultCollation(String defaultCollation) {
        this.defaultCollation = defaultCollation;
    }

    public Deque<Boolean> backwardsCompatibleStack() {
        return backwardsCompatibleStack;
    }

    public boolean isBackwardsCompatible() {
        if (!backwardsCompatibleStack.isEmpty()) {
            return backwardsCompatibleStack.peek();
        }
        if (exec != null && exec.staticContext() != null) {
            return exec.staticContext().backwardsCompatible();
        }
        return false;
    }

    // --- Parameters ---

    public Map<String, Sequence> suppliedParameters() {
        return suppliedParameters;
    }

    public void setSuppliedParameters(Map<String, Sequence> params) {
        this.suppliedParameters.clear();
        if (params != null) {
            this.suppliedParameters.putAll(params);
        }
    }

    // --- Output & Serializers ---

    public ResultDocumentHandler resultDocumentHandler() {
        return resultDocumentHandler;
    }

    public void setResultDocumentHandler(ResultDocumentHandler handler) {
        this.resultDocumentHandler = handler;
    }

    public CompiledStylesheet activeCompiledStylesheet() {
        return activeCompiledStylesheet;
    }

    public void setActiveCompiledStylesheet(CompiledStylesheet stylesheet) {
        this.activeCompiledStylesheet = stylesheet;
    }

    public boolean primaryWrittenByResultDoc() {
        return primaryWrittenByResultDoc;
    }

    public void setPrimaryWrittenByResultDoc(boolean written) {
        this.primaryWrittenByResultDoc = written;
    }

    public Deque<String> resultDocUriStack() {
        return resultDocUriStack;
    }

    public Deque<XmlSerializer> serializerStack() {
        return serializerStack;
    }

    public int temporaryOutputDepth() {
        return temporaryOutputDepth;
    }

    public void setTemporaryOutputDepth(int depth) {
        this.temporaryOutputDepth = depth;
    }

    // --- Frames & Loop Stacks ---

    public Deque<TemplateFrame> templateFrameStack() {
        return templateFrameStack;
    }

    public void recordTemplateItems(Sequence seq) {
        if (seq == null || seq.isEmpty()) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) {
                    break;
                }
                if (frame.outputItems() != null) {
                    SequenceIterator it = seq.iterate();
                    while (it.hasNext()) {
                        frame.outputItems().add(it.next());
                    }
                    break;
                }
            }
        }
    }

    public void recordTemplateItem(Item item) {
        if (item == null) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) {
                    break;
                }
                if (frame.outputItems() != null) {
                    frame.outputItems().add(item);
                    break;
                }
            }
        }
    }

    public void recordTemplateText(CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) {
                    break;
                }
                if (frame.outputItems() != null) {
                    if (disableOutputEscaping) {
                        frame.setHasDoe(true);
                        if (!frame.outputItems().isEmpty()) {
                            Item last = frame.outputItems().get(frame.outputItems().size() - 1);
                            if (last instanceof DoeStringValue dsv) {
                                frame.outputItems().set(frame.outputItems().size() - 1, DoeStringValue.of(dsv.stringValue() + text.toString()));
                                break;
                            }
                        }
                        frame.outputItems().add(DoeStringValue.of(text.toString()));
                    } else {
                        if (!frame.outputItems().isEmpty()) {
                            Item last = frame.outputItems().get(frame.outputItems().size() - 1);
                            if (last instanceof StringValue sv && !(last instanceof DoeStringValue)) {
                                frame.outputItems().set(frame.outputItems().size() - 1, StringValue.of(sv.stringValue() + text.toString()));
                                break;
                            }
                        }
                        frame.outputItems().add(StringValue.of(text.toString()));
                    }
                    break;
                }
            }
        }
    }

    public boolean isTemplateReturningSequence() {
        if (!templateFrameStack.isEmpty()) {
            TemplateFrame frame = templateFrameStack.peek();
            return frame != null && frame.asType() != null;
        }
        return false;
    }

    private final Deque<Object> packageStylesheetStack = new ArrayDeque<>();

    public void pushPackageStylesheet(Object stylesheet) {
        if (stylesheet != null) {
            packageStylesheetStack.push(stylesheet);
        }
    }

    public void popPackageStylesheet() {
        if (!packageStylesheetStack.isEmpty()) {
            packageStylesheetStack.pop();
        }
    }

    public Object currentPackageStylesheet() {
        return packageStylesheetStack.peek();
    }

    public Deque<Object> iterateStack() {
        return iterateStack;
    }

    // --- Generic Attachments ---

    public Map<Object, Object> attachments() {
        return attachments;
    }

    @SuppressWarnings("unchecked")
    public <T> T getAttachment(Object key) {
        return (T) attachments.get(key);
    }

    public void setAttachment(Object key, Object value) {
        if (value == null) {
            attachments.remove(key);
        } else {
            attachments.put(key, value);
        }
    }

    // --- Key Definitions & Evaluation State ---

    public List<KeyDefinition> currentKeys() {
        if (currentKeys.isEmpty() && exec != null && !exec.keys().isEmpty()) {
            currentKeys.addAll(exec.keys().values());
        }
        return currentKeys;
    }

    public List<KeyDefinition> getCurrentKeys() {
        return currentKeys();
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
    public Frame pushScopeFrame(int slotCapacity) {
        Frame frame = new Frame(frames.peek(), slotCapacity);
        frames.push(frame);
        return frame;
    }

    public Frame pushScopeFrame() {
        return pushScopeFrame(16);
    }

    public void pushScope() {
        pushScopeFrame();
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
        Map<String, Sequence> initialParams = !nextFrameParams.isEmpty() ? new HashMap<>(nextFrameParams) : null;
        nextFrameParams.clear();
        Map<String, Sequence> tunnelParams = !nextFrameTunnelParams.isEmpty() ? new HashMap<>(nextFrameTunnelParams) : null;
        nextFrameTunnelParams.clear();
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
        Map<String, Sequence> initialParams = !nextFrameParams.isEmpty() ? new HashMap<>(nextFrameParams) : null;
        nextFrameParams.clear();
        Map<String, Sequence> tunnelParams = !nextFrameTunnelParams.isEmpty() ? new HashMap<>(nextFrameTunnelParams) : null;
        nextFrameTunnelParams.clear();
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
        Frame f = currentFrame();
        return f != null ? f.getSlot(slot) : null;
    }

    public Sequence getLocalVariable(int slot) {
        Sequence val = lookupVariable(slot);
        if (val == null) {
            return Sequence.empty();
        }
        if (val instanceof TransformRuntime.ErrorSequence es) {
            throw es.error();
        }
        if (val instanceof TransformRuntime.AbstractVariableSequence avs) {
            throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + avs.name());
        }
        return val;
    }

    public Sequence getContextItem() {
        if (currentIterationItem() != null) return currentIterationItem();
        if (hasStreamContext()) {
            StreamedNodeItem sni = streamContext().currentNode();
            if (sni != null) return sni;
        }
        throw new XsltDynamicError("XPDY0002", "Context item is absent");
    }

    public void bindVariable(String name, Sequence value) {
        currentFrame().setVariable(name, value);
    }

    public Sequence lookupVariable(String name) {
        Frame f = currentFrame();
        return f != null ? f.getVariable(name) : null;
    }

    public void bindVariable(NodeStore store, int contextNode, String name, Object ast) {
        bindVariable(store, contextNode, name, ast, null);
    }

    public void bindVariable(NodeStore store, int contextNode, String name, Object ast, String asTypeStr) {
        if (variableBinder != null) {
            variableBinder.bindVariable(this, store, contextNode, name, ast, asTypeStr);
        }
    }

    public void bindVariable(NodeStore store, int contextNode, String name, Sequence seq) {
        bindVariable(store, contextNode, name, (Object) seq, null);
    }

    public void bindVariable(NodeStore store, int contextNode, String name, Sequence seq, String asTypeStr) {
        bindVariable(store, contextNode, name, (Object) seq, asTypeStr);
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
        nextFrameParams.put(name, value);
    }

    public void passTunnelParam(String name, Sequence value) {
        nextFrameTunnelParams.put(name, value);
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

    public Deque<Map<String, Sequence>> pendingParamsStack() {
        return pendingParamsStack;
    }

    public Deque<Map<String, Sequence>> pendingTunnelParamsStack() {
        return pendingTunnelParamsStack;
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

    public Deque<String> modeStack() {
        return modeStack;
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

    public Deque<TemplateRule> ruleStack() {
        return ruleStack;
    }

    // --- Focus / Iteration ---

    public record IterationContext(int position, int size, Item item) {
        public IterationContext(int position, int size) {
            this(position, size, null);
        }
    }

    public void pushIteration(int position, int size) {
        iterationStack.push(new IterationContext(position, size, null));
    }

    public void pushIteration(int position, int size, Item item) {
        iterationStack.push(new IterationContext(position, size, item));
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

    public Item currentIterationItem() {
        return !iterationStack.isEmpty() ? iterationStack.peek().item() : null;
    }

    public Deque<IterationContext> iterationStack() {
        return iterationStack;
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

    public Item removeSyntheticItem(int id) {
        return transientNodes.remove(id);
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
        nextFrameParams.clear();
        nextFrameTunnelParams.clear();
        tunnelStack.clear();
        tunnelStack.push(new HashMap<>());
        pendingParamsStack.push(new HashMap<>());
        baseUriStack.clear();
        baseOutputUri = null;
        regexGroupStack.clear();
        groupingStack.clear();
        mergeStack.clear();
        currentlyEvaluatingKeys.clear();
        currentMode = null;
        currentRule = null;
        documentCache.clear();
        currentAccumulators.clear();
        applicableAccumulators.clear();
        accumulatorCache.clear();
        currentlyEvaluatingVariables.clear();
        currentlyEvaluatingAccumulators.clear();
        currentlyEvaluatingPostDescentAccumulator = null;
        dynamicEvaluation = false;
        dynamicEvaluationEnabled = true;
        activeFunctions.clear();
        rawResultSequence = null;
        lastCapturedSequence = null;
        functionCache.clear();
        assertionsEnabled = true;
        recordedMessages.clear();
        messageDepth = 0;
        precedenceStack.clear();
        minPrecedenceStack.clear();
        ruleRankStack.clear();
        declarationIdStack.clear();
        priorityStack.clear();
        defaultCollationStack.clear();
        defaultCollation = null;
        backwardsCompatibleStack.clear();
        suppliedParameters.clear();
        resultDocumentHandler = null;
        activeCompiledStylesheet = null;
        primaryWrittenByResultDoc = false;
        resultDocUriStack.clear();
        serializerStack.clear();
        temporaryOutputDepth = 0;
        tryScopeStack.clear();
        stylesheetStore = null;
        templateFrameStack.clear();
        templateContextNodeStack.clear();
        iterateStack.clear();
        attachments.clear();
        streamCopyElementStack.clear();
        if (this.exec != null && !this.exec.isEmpty()) {
            bindExecutableInternal(this.exec);
        }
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

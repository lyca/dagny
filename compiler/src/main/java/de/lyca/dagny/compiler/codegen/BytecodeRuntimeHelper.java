package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;

import de.lyca.dagny.runtime.error.*;
import de.lyca.dagny.compiler.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.Occurrence;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import java.util.LinkedHashSet;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.AccumulatorValues;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.collation.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.*;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime support helper providing high-speed evaluation primitives for compiled bytecode stylesheets.
 */
public final class BytecodeRuntimeHelper {

    private static final Map<String, XPathNode> COMPILED_XPATHS = new ConcurrentHashMap<>();
    private static XPathNode getCompiledXPath(String expr) {
        if (expr == null || expr.isEmpty()) return null;
        return COMPILED_XPATHS.computeIfAbsent(expr, e -> {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
            if (sheet != null && sheet.namespaces() != null && !sheet.namespaces().isEmpty()) {
                return XPathParser.parse(e, null, sheet.namespaces());
            }
            return XPathParser.parse(e);
        });
    }
    private static XPathNode getCompiledPattern(String pattern) {
        if (pattern == null || pattern.isBlank()) return null;
        return COMPILED_PATTERNS.computeIfAbsent(pattern, p -> {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
            if (sheet != null && sheet.namespaces() != null && !sheet.namespaces().isEmpty()) {
                return XPathParser.parse(p, null, sheet.namespaces());
            }
            return XPathParser.parse(p);
        });
    }

    private static final Map<String, XPathNode> COMPILED_PATTERNS = new ConcurrentHashMap<>();

    private static final Map<String, List<FunctionDefinition>> STYLESHEET_FUNCTIONS = new ConcurrentHashMap<>();
    private static final Map<String, List<AttributeSetDefinition>> STYLESHEET_ATTRIBUTE_SETS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Controller> THREAD_CONTROLLER = ThreadLocal.withInitial(Controller::new);

    public static void setupControllerHooks(Controller controller) {
        if (controller == null) return;
        controller.setScopeHook(
                BytecodeRuntimeHelper::pushScope,
                BytecodeRuntimeHelper::popScope
        );
        controller.setVariableBinder(new Controller.VariableBinder() {
            @Override
            public void bindVariable(Controller ctrl, NodeStore store, int contextNode, String name, String select, String asTypeStr) {
                BytecodeRuntimeHelper.bindVariable(ctrl, store, contextNode, name, select, asTypeStr);
            }

            @Override
            public void bindVariableLiteral(Controller ctrl, String name, String text, String asTypeStr) {
                BytecodeRuntimeHelper.bindVariableLiteral(ctrl, name, text, asTypeStr);
            }
        });
    }

    public static Controller getController() {
        Controller c = Controller.current();
        if (c != null) {
            setupControllerHooks(c);
            return c;
        }
        c = THREAD_CONTROLLER.get();
        setupControllerHooks(c);
        return c;
    }

    private static final Map<String, List<KeyDefinition>> STYLESHEET_KEYS = new ConcurrentHashMap<>();
    private static final Map<String, List<AccumulatorDefinition>> STYLESHEET_ACCUMULATORS = new ConcurrentHashMap<>();
    private static final ThreadLocal<List<AccumulatorDefinition>> CURRENT_ACCUMULATORS = ThreadLocal.withInitial(ArrayList::new);
    private static final ThreadLocal<Set<String>> CURRENTLY_EVALUATING_VARIABLES = ThreadLocal.withInitial(HashSet::new);
    private static final ThreadLocal<Set<String>> CURRENTLY_EVALUATING_ACCUMULATORS = ThreadLocal.withInitial(HashSet::new);
    private static final ThreadLocal<String> CURRENTLY_EVALUATING_POST_DESCENT_ACCUMULATOR = new ThreadLocal<>();
    private static final ThreadLocal<Map<String, NodeStore>> DOCUMENT_CACHE = ThreadLocal.withInitial(HashMap::new);

    private static final ThreadLocal<Integer> INITIAL_CONTEXT_NODE = ThreadLocal.withInitial(() -> -1);

    public static void setInitialContextNode(int nodeId) {
        INITIAL_CONTEXT_NODE.set(nodeId);
    }

    public static int getInitialContextNode(NodeStore store) {
        int node = INITIAL_CONTEXT_NODE.get();
        if (node >= 0) return node;
        return store != null ? store.getDocumentNode() : -1;
    }

    private static final ThreadLocal<NodeStore> INITIAL_DOCUMENT = new ThreadLocal<>();

    public static void setInitialDocument(NodeStore store) {
        INITIAL_DOCUMENT.set(store);
        if (store != null && store.getDocumentUri() != null) {
            registerDocument(store.getDocumentUri(), store);
        }
    }

    public static void registerDocument(String uri, NodeStore store) {
        if (uri != null && store != null) {
            DOCUMENT_CACHE.get().put(uri, store);
            try {
                java.net.URI u = new java.net.URI(uri);
                DOCUMENT_CACHE.get().put(u.toString(), store);
                DOCUMENT_CACHE.get().put(u.toASCIIString(), store);
            } catch (Exception ignored) {}
        }
    }

    public static void startEvaluatingVariable(String name) {
        if (name != null) {
            if (isVariableEvaluating(name)) {
                throw new XsltDynamicError("XTDE0640", "Circular dependency detected for variable: " + name);
            }
            CURRENTLY_EVALUATING_VARIABLES.get().add(name);
            int colon = name.indexOf(':');
            if (colon > 0) {
                CURRENTLY_EVALUATING_VARIABLES.get().add(name.substring(colon + 1));
            }
        }
    }

    public static void pushValueOfCaptureFrame() {
        TEMPLATE_FRAME_STACK.get().push(new TemplateFrame(null, new ArrayList<>(), false));
    }

    public static String popValueOfCapture(String separator, String recordedText) {
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        List<Item> items = null;
        if (!stack.isEmpty()) {
            TemplateFrame frame = stack.pop();
            items = frame.outputItems();
        }
        if (items == null || items.isEmpty()) {
            return recordedText != null ? recordedText : "";
        }
        String sep = separator != null ? separator : " ";
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Item item : items) {
            if (!first) sb.append(sep);
            sb.append(item.stringValue());
            first = false;
        }
        return sb.toString();
    }

    public static void finishEvaluatingVariable(String name) {
        if (name != null) {
            CURRENTLY_EVALUATING_VARIABLES.get().remove(name);
            int colon = name.indexOf(':');
            if (colon > 0) {
                CURRENTLY_EVALUATING_VARIABLES.get().remove(name.substring(colon + 1));
            }
        }
    }

    public static boolean isVariableEvaluating(String name) {
        if (name == null) return false;
        Set<String> set = CURRENTLY_EVALUATING_VARIABLES.get();
        if (set.contains(name)) return true;
        int colon = name.indexOf(':');
        if (colon > 0 && set.contains(name.substring(colon + 1))) return true;
        return false;
    }

    public static void registerStylesheetAccumulators(String className, List<AccumulatorDefinition> accumulators) {
        if (accumulators != null) {
            STYLESHEET_ACCUMULATORS.put(className, accumulators);
        }
    }

    public static void initStylesheetAccumulators(String className) {
        List<AccumulatorDefinition> accs = STYLESHEET_ACCUMULATORS.get(className);
        if (accs != null) {
            CURRENT_ACCUMULATORS.get().clear();
            CURRENT_ACCUMULATORS.get().addAll(accs);
        }
    }
    private static final Map<Integer, EvaluateInstruction> EVALUATE_INSTRUCTIONS = new ConcurrentHashMap<>();
    private static final ThreadLocal<Boolean> DYNAMIC_EVALUATION = ThreadLocal.withInitial(() -> false);

    public static void registerEvaluateInstruction(int id, EvaluateInstruction inst) {
        EVALUATE_INSTRUCTIONS.put(id, inst);
    }

    public static void registerStylesheetKeys(String className, List<KeyDefinition> keys) {
        if (keys != null) {
            STYLESHEET_KEYS.put(className, keys);
        }
    }

    public static void passParamValue(String name, Sequence val, String asTypeStr) {
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void initStylesheetKeys(String className) {
        List<KeyDefinition> keys = STYLESHEET_KEYS.get(className);
        if (keys != null) {
            getController().setCurrentKeys(keys);
        }
    }

    public static void passTunnelParamValue(String name, Sequence val, String asTypeStr) {
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void setCurrentKeys(List<KeyDefinition> keys) {
        if (keys != null) {
            getController().setCurrentKeys(keys);
        }
    }

    public static Sequence lookupKey(NodeStore store, int contextNode, Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq) {
        if (keyNameSeq == null || keyNameSeq.isEmpty()) {
            return Sequence.empty();
        }
        String rawKeyName = keyNameSeq.head().stringValue().trim();
        if (!isValidQName(rawKeyName)) {
            throw new XsltDynamicError("XTDE1260", "Invalid QName in key() function: " + rawKeyName);
        }
        de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
        Map<String, String> nsMap = (sheet != null && sheet.namespaces() != null) ? sheet.namespaces() : Map.of();
        String resolvedKeyName;
        if (rawKeyName.startsWith("Q{")) {
            resolvedKeyName = rawKeyName;
        } else if (rawKeyName.contains(":")) {
            String prefix = rawKeyName.substring(0, rawKeyName.indexOf(':'));
            String local = rawKeyName.substring(rawKeyName.indexOf(':') + 1);
            String uri = nsMap.get(prefix);
            if (uri == null) {
                throw new XsltDynamicError("XTDE1260", "Undeclared prefix in key() function: " + prefix);
            }
            resolvedKeyName = "Q{" + uri + "}" + local;
        } else {
            resolvedKeyName = rawKeyName;
        }

        List<KeyDefinition> matchingDefs = new ArrayList<>();
        for (de.lyca.dagny.runtime.transform.KeyDefinition kd : getController().currentKeys()) {
            if (kd instanceof KeyDefinition def) {
                String defName = def.name();
                if (defName.equals(resolvedKeyName) || defName.equals(rawKeyName)) {
                    matchingDefs.add(def);
                }
            }
        }
        if (matchingDefs.isEmpty()) {
            throw new XsltDynamicError("XTDE1260", "Key '" + rawKeyName + "' has not been declared in xsl:key");
        }
        if (keyValSeq == null || keyValSeq.isEmpty()) {
            return Sequence.empty();
        }

        NodeStore targetStore = resolveStore(store, contextNode);
        int targetNode = resolveNodeId(contextNode);
        int rootNode = targetStore.getDocumentNode();
        if (topSeq != null && !topSeq.isEmpty() && topSeq.head() instanceof NodeItem ni) {
            targetStore = ni.nodeStore();
            rootNode = ni.nodeId();
        }

        if (getController().isKeyEvaluating(resolvedKeyName)) {
            throw new XsltDynamicError("XTDE0640", "Circular dependency detected for key: " + rawKeyName);
        }
        getController().startEvaluatingKey(resolvedKeyName);
        try {
            boolean isComposite = matchingDefs.stream().anyMatch(KeyDefinition::composite);
        Set<Object> searchKeys = new LinkedHashSet<>();
        Set<List<Object>> compositeSearchKeys = new LinkedHashSet<>();
        Collation collation = CollationRegistry.getCollation(matchingDefs.get(0).collation());

        if (isComposite) {
            List<Object> compKey = new ArrayList<>();
            SequenceIterator valIt = XdmCoercion.atomize(keyValSeq).iterate();
            while (valIt.hasNext()) {
                compKey.add(toKeyItem(valIt.next(), collation));
            }
            compositeSearchKeys.add(compKey);
        } else {
            SequenceIterator valIt = XdmCoercion.atomize(keyValSeq).iterate();
            while (valIt.hasNext()) {
                searchKeys.add(toKeyItem(valIt.next(), collation));
            }
        }

        List<Integer> matchedNodes = new ArrayList<>();
        collectKeyMatches(targetStore, rootNode, matchingDefs, searchKeys, compositeSearchKeys, matchedNodes);

        int[] nodeArray = matchedNodes.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(targetStore, nodeArray, nodeArray.length);
        } finally {
            getController().finishEvaluatingKey(resolvedKeyName);
        }
    }

    private static Object toKeyItem(Item itm, Collation collation) {
        if (itm instanceof StringValue || itm instanceof UntypedAtomic || itm instanceof AnyUriValue) {
            return CollationKeyWrapper.of(itm.stringValue(), collation);
        }
        return new MapItem.ItemKey(itm);
    }

    private static void collectKeyMatches(NodeStore store, int currentNode, List<KeyDefinition> keyDefs,
                                          Set<Object> searchKeys, Set<List<Object>> compositeSearchKeys,
                                          List<Integer> matchedNodes) {
        // Check attributes if current node is an element
        if (store.getNodeKind(currentNode) == NodeKind.ELEMENT) {
            for (int a = store.getFirstAttribute(currentNode); a != -1; a = store.getNextAttribute(a)) {
                checkKeyMatchOnNode(store, a, keyDefs, searchKeys, compositeSearchKeys, matchedNodes);
            }
        }
        checkKeyMatchOnNode(store, currentNode, keyDefs, searchKeys, compositeSearchKeys, matchedNodes);

        for (int child = store.getFirstChild(currentNode); child != -1; child = store.getNextSibling(child)) {
            collectKeyMatches(store, child, keyDefs, searchKeys, compositeSearchKeys, matchedNodes);
        }
    }

    private static void checkKeyMatchOnNode(NodeStore store, int node, List<KeyDefinition> keyDefs,
                                            Set<Object> searchKeys, Set<List<Object>> compositeSearchKeys,
                                            List<Integer> matchedNodes) {
        for (KeyDefinition def : keyDefs) {
            if (PatternMatcher.matches(def.matchAst(), store, node, currentVariables())) {
                if (def.hasSequenceConstructor()) {
                    continue;
                }
                Collation collation = CollationRegistry.getCollation(def.collation());
                Sequence useSeq = XPathEvaluator.eval(def.useAst(), store, node, currentVariables());
                if (useSeq != null && !useSeq.isEmpty()) {
                    if (def.composite()) {
                        List<Object> nodeCompKey = new ArrayList<>();
                        SequenceIterator it = XdmCoercion.atomize(useSeq).iterate();
                        while (it.hasNext()) {
                            nodeCompKey.add(toKeyItem(it.next(), collation));
                        }
                        if (compositeSearchKeys.contains(nodeCompKey)) {
                            if (!matchedNodes.contains(node)) {
                                matchedNodes.add(node);
                            }
                        }
                    } else {
                        SequenceIterator it = XdmCoercion.atomize(useSeq).iterate();
                        while (it.hasNext()) {
                            Object k = toKeyItem(it.next(), collation);
                            if (searchKeys.contains(k)) {
                                if (!matchedNodes.contains(node)) {
                                    matchedNodes.add(node);
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }
    }

    private static boolean matchesPattern(NodeStore store, int nodeId, XPathNode matchAst) {
        if (nodeId == store.getDocumentNode()) return false;
        byte kind = store.getNodeKind(nodeId);
        if (kind != NodeKind.ELEMENT) return false;

        if (matchAst instanceof StepExpr step) {
            return matchesStep(store, nodeId, step);
        } else if (matchAst instanceof PathExpr path) {
            if (!path.steps().isEmpty()) {
                StepExpr last = path.steps().get(path.steps().size() - 1);
                return matchesStep(store, nodeId, last);
            }
        }
        return false;
    }

    private static boolean matchesStep(NodeStore store, int nodeId, StepExpr step) {
        NodeTest test = step.nodeTest();
        if (test instanceof NameTest nt) {
            int code = store.getNameCode(nodeId);
            if (code == -1) return false;
            String local = store.getNamePool().getLocalName(code);
            if (!nt.localName().equals(local) && !nt.localName().equals("*")) {
                return false;
            }
            String actualUri = store.getNamePool().getUri(code);
            if (nt.uri() != null) {
                if (!Objects.equals(nt.uri(), actualUri)) {
                    return false;
                }
            } else if (step.axis() != Axis.ATTRIBUTE) {
                if (actualUri != null && !actualUri.isEmpty()) {
                    return false;
                }
            }
        }
        if (!step.predicates().isEmpty()) {
            for (XPathNode pred : step.predicates()) {
                Sequence res = XPathEvaluator.eval(pred, store, nodeId, currentVariables());
                if (!XdmCoercion.effectiveBooleanValue(res)) {
                    return false;
                }
            }
        }
        return true;
    }

    public static Sequence lookupId(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        if (idRefsSeq == null || idRefsSeq.isEmpty()) {
            return Sequence.empty();
        }

        Set<String> ids = new LinkedHashSet<>();
        SequenceIterator it = idRefsSeq.iterate();
        while (it.hasNext()) {
            String tokenStr = it.next().stringValue();
            String[] tokens = tokenStr.trim().split("\\s+");
            for (String t : tokens) {
                if (!t.isEmpty()) {
                    ids.add(t);
                }
            }
        }
        if (ids.isEmpty()) {
            return Sequence.empty();
        }

        NodeStore targetStore = resolveStore(store, contextNode);
        int rootNode;
        if (topSeq != null && !topSeq.isEmpty() && topSeq.head() instanceof NodeItem ni) {
            targetStore = ni.nodeStore();
            rootNode = ni.nodeId();
        } else {
            int rawNode = resolveNodeId(contextNode);
            int curr = rawNode;
            while (curr != NodeStore.NULL_NODE && targetStore.getParent(curr) != NodeStore.NULL_NODE) {
                curr = targetStore.getParent(curr);
            }
            rootNode = curr != NodeStore.NULL_NODE ? curr : targetStore.getDocumentNode();
        }

        List<Integer> matchedNodes = new ArrayList<>();
        collectIdMatches(targetStore, rootNode, ids, matchedNodes);

        int[] nodeArray = matchedNodes.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(targetStore, nodeArray, nodeArray.length);
    }

    private static void collectIdMatches(NodeStore store, int currentNode, Set<String> targetIds, List<Integer> matchedNodes) {
        byte kind = store.getNodeKind(currentNode);
        if (kind == NodeKind.ELEMENT) {
            for (int a = store.getFirstAttribute(currentNode); a != -1; a = store.getNextAttribute(a)) {
                int aCode = store.getNameCode(a);
                String aName = store.getNamePool().getLocalName(aCode);
                if ("id".equalsIgnoreCase(aName) || "xml:id".equalsIgnoreCase(aName)) {
                    String attrVal = store.getRawValue(a).toString().trim();
                    if (targetIds.contains(attrVal)) {
                        matchedNodes.add(currentNode);
                        break;
                    }
                }
            }
        }

        for (int child = store.getFirstChild(currentNode); child != -1; child = store.getNextSibling(child)) {
            collectIdMatches(store, child, targetIds, matchedNodes);
        }
    }

    public static Sequence lookupIdref(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        if (idRefsSeq == null || idRefsSeq.isEmpty()) {
            return Sequence.empty();
        }

        Set<String> ids = new LinkedHashSet<>();
        SequenceIterator it = idRefsSeq.iterate();
        while (it.hasNext()) {
            String tokenStr = it.next().stringValue();
            String[] tokens = tokenStr.trim().split("\\s+");
            for (String t : tokens) {
                if (!t.isEmpty()) {
                    ids.add(t);
                }
            }
        }
        if (ids.isEmpty()) {
            return Sequence.empty();
        }

        NodeStore targetStore = resolveStore(store, contextNode);
        int rootNode;
        if (topSeq != null && !topSeq.isEmpty() && topSeq.head() instanceof NodeItem ni) {
            targetStore = ni.nodeStore();
            rootNode = ni.nodeId();
        } else {
            int rawNode = resolveNodeId(contextNode);
            int curr = rawNode;
            while (curr != NodeStore.NULL_NODE && targetStore.getParent(curr) != NodeStore.NULL_NODE) {
                curr = targetStore.getParent(curr);
            }
            rootNode = curr != NodeStore.NULL_NODE ? curr : targetStore.getDocumentNode();
        }

        List<Integer> matchedNodes = new ArrayList<>();
        collectIdrefMatches(targetStore, rootNode, ids, matchedNodes);

        int[] nodeArray = matchedNodes.stream().mapToInt(Integer::intValue).toArray();
        return NodeSequence.of(targetStore, nodeArray, nodeArray.length);
    }

    private static void collectIdrefMatches(NodeStore store, int currentNode, Set<String> targetIds, List<Integer> matchedNodes) {
        byte kind = store.getNodeKind(currentNode);
        if (kind == NodeKind.ELEMENT) {
            for (int a = store.getFirstAttribute(currentNode); a != -1; a = store.getNextAttribute(a)) {
                int aCode = store.getNameCode(a);
                String aName = store.getNamePool().getLocalName(aCode);
                if (!"id".equalsIgnoreCase(aName) && !"xml:id".equalsIgnoreCase(aName)) {
                    String attrVal = store.getRawValue(a).toString().trim();
                    for (String token : attrVal.split("\\s+")) {
                        if (targetIds.contains(token)) {
                            matchedNodes.add(a);
                            break;
                        }
                    }
                }
            }
        }

        for (int child = store.getFirstChild(currentNode); child != -1; child = store.getNextSibling(child)) {
            collectIdrefMatches(store, child, targetIds, matchedNodes);
        }
    }

    public static Sequence lookupElementWithId(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) {
        return lookupId(store, contextNode, idRefsSeq, topSeq);
    }

    public static void emitNamespace(NodeStore store, int contextNode, String prefixAvt, String select, String defaultText, XmlSerializer serializer) {
        String prefix = evaluateAvt(store, contextNode, prefixAvt).trim();
        String uri = (select != null && !select.isEmpty()) ? evaluateString(store, contextNode, select) : (defaultText != null ? defaultText : "");
        if (prefix.isEmpty()) {
            if (serializer.isCurrentElementInNoNamespace()) {
                throw new XsltDynamicError("XTDE0440", "Cannot define a default namespace when the element is in no namespace");
            }
        }
        if (!prefix.isEmpty() && (!isValidNCName(prefix) || "xmlns".equals(prefix))) {
            throw new XsltDynamicError("XTDE0920", "Invalid namespace prefix: '" + prefix + "'");
        }
        if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
            throw new XsltDynamicError("XTDE0925", "Prefix 'xml' must be bound to XML namespace URI");
        }
        if ("http://www.w3.org/XML/1998/namespace".equals(uri) && !"xml".equals(prefix)) {
            throw new XsltDynamicError("XTDE0925", "Namespace URI 'http://www.w3.org/XML/1998/namespace' can only be bound to prefix 'xml'");
        }
        if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
            throw new XsltDynamicError("XTDE0905", "Namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
        }
        if (uri.isEmpty()) {
            throw new XsltDynamicError("XTDE0930", "Namespace URI in xsl:namespace cannot be empty");
        }
        serializer.namespace(prefix, uri);
    }

    private static boolean attributeSetNameMatches(String defName, String requestedName) {
        if (defName == null || requestedName == null) return false;
        if (defName.equals(requestedName)) return true;
        if (defName.startsWith("##pkg_") != requestedName.startsWith("##pkg_")) return false;
        String defLocal = defName.contains("}") ? defName.substring(defName.indexOf('}') + 1) : (defName.contains(":") ? defName.substring(defName.indexOf(':') + 1) : defName);
        String reqLocal = requestedName.contains("}") ? requestedName.substring(requestedName.indexOf('}') + 1) : (requestedName.contains(":") ? requestedName.substring(requestedName.indexOf(':') + 1) : requestedName);
        return defLocal.equals(reqLocal);
    }

    public static void registerStylesheetAttributeSets(String className, List<AttributeSetDefinition> attrSets) {
        if (attrSets != null) {
            STYLESHEET_ATTRIBUTE_SETS.put(className, attrSets);
        }
    }

    public static void applyAttributeSets(String className, NodeStore store, int contextNode, String[] setNames, XmlSerializer serializer) {
        if (setNames == null || setNames.length == 0) return;
        List<AttributeSetDefinition> allSets = STYLESHEET_ATTRIBUTE_SETS.get(className);
        if (allSets == null || allSets.isEmpty()) return;

        for (String setName : setNames) {
            if (setName != null && !setName.isBlank()) {
                applyAttributeSetRecursive(allSets, setName.trim(), store, contextNode, serializer);
            }
        }
    }

    private static void applyAttributeSetRecursive(List<AttributeSetDefinition> allSets, String setName, NodeStore store, int contextNode, XmlSerializer serializer) {
        List<AttributeSetDefinition> matching = new ArrayList<>();
        for (AttributeSetDefinition def : allSets) {
            if (def.name().equals(setName) || attributeSetNameMatches(def.name(), setName)) {
                matching.add(def);
            }
        }
        matching.sort(Comparator.comparingInt(AttributeSetDefinition::importPrecedence));

        for (AttributeSetDefinition def : matching) {
            if ("abstract".equals(def.visibility())) {
                throw new XsltDynamicError("XTDE3052", "Cannot evaluate abstract attribute-set: " + setName);
            }
            if (def.useAttributeSets() != null) {
                for (String used : def.useAttributeSets()) {
                    applyAttributeSetRecursive(allSets, used, store, contextNode, serializer);
                }
            }
            for (AttributeInstruction attr : def.attributes()) {
                String name = evaluateAvt(store, contextNode, attr.nameAvt());
                String val;
                if (attr.select() != null && !attr.select().isEmpty()) {
                    val = evaluateString(store, contextNode, attr.select());
                } else if (attr.children() != null && !attr.children().isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (XsltInstruction child : attr.children()) {
                        if (child instanceof LiteralText lt) {
                            sb.append(lt.text());
                        } else if (child instanceof TextInstruction ti) {
                            sb.append(ti.text());
                        } else if (child instanceof ValueOfInstruction voi) {
                            sb.append(evaluateString(store, contextNode, voi.select()));
                        } else if (child instanceof NextMatchInstruction) {
                            CompiledStylesheet ss = ACTIVE_COMPILED_STYLESHEET.get();
                            if (ss != null) {
                                RecordingXmlSerializer rec = new RecordingXmlSerializer();
                                ss.nextMatch(store, contextNode, getCurrentMode(), rec);
                                sb.append(rec.recordedText());
                            }
                        } else if (child instanceof ApplyImportsInstruction) {
                            CompiledStylesheet ss = ACTIVE_COMPILED_STYLESHEET.get();
                            if (ss != null) {
                                RecordingXmlSerializer rec = new RecordingXmlSerializer();
                                ss.applyImports(store, contextNode, getCurrentMode(), rec);
                                sb.append(rec.recordedText());
                            }
                        } else {
                            List<Item> temp = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, List.of(child), temp);
                            for (Item it : temp) {
                                sb.append(it.stringValue());
                            }
                        }
                    }
                    val = sb.toString();
                } else {
                    val = "";
                }
                serializer.attribute(name, val);
            }
        }
    }
    private static final ThreadLocal<Map<String, FunctionDefinition>> ACTIVE_FUNCTIONS = ThreadLocal.withInitial(HashMap::new);
    private static final ThreadLocal<Sequence> RAW_RESULT_SEQUENCE = new ThreadLocal<>();

    public static void setRawResultSequence(Sequence seq) {
        RAW_RESULT_SEQUENCE.set(seq);
    }

    public static Sequence getRawResultSequence() {
        return RAW_RESULT_SEQUENCE.get();
    }

    public static void registerStylesheetFunctions(String className, List<FunctionDefinition> functions) {
        if (functions != null) {
            STYLESHEET_FUNCTIONS.put(className, functions);
        }
    }

    public static void initStylesheetFunctions(String className) {
        List<FunctionDefinition> funcs = STYLESHEET_FUNCTIONS.get(className);
        if (funcs != null) {
            for (FunctionDefinition f : funcs) {
                registerFunction(f);
            }
        }
    }

    public static void registerFunction(FunctionDefinition func) {
        ACTIVE_FUNCTIONS.get().put(func.name() + "#" + func.arity(), func);
        String local;
        if (func.name().startsWith("Q{")) {
            int close = func.name().indexOf('}');
            local = close != -1 ? func.name().substring(close + 1) : func.name();
        } else {
            int colon = func.name().indexOf(':');
            local = colon > 0 ? func.name().substring(colon + 1) : func.name();
        }
        ACTIVE_FUNCTIONS.get().putIfAbsent(local + "#" + func.arity(), func);
        if (func.namespaceUri() != null && !func.namespaceUri().isEmpty()) {
            ACTIVE_FUNCTIONS.get().put("Q{" + func.namespaceUri() + "}" + local + "#" + func.arity(), func);
        } else {
            ACTIVE_FUNCTIONS.get().put("Q{}" + local + "#" + func.arity(), func);
        }
    }

    public static boolean hasFunction(String name, int arity) {
        if (ACTIVE_FUNCTIONS.get().containsKey(name + "#" + arity)) return true;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return ACTIVE_FUNCTIONS.get().containsKey(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return ACTIVE_FUNCTIONS.get().containsKey(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return false;
    }

    public static FunctionDefinition getFunction(String name, int arity) {
        FunctionDefinition f = ACTIVE_FUNCTIONS.get().get(name + "#" + arity);
        if (f != null) return f;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close != -1) {
                return ACTIVE_FUNCTIONS.get().get(name.substring(close + 1) + "#" + arity);
            }
        } else if (name.contains(":")) {
            return ACTIVE_FUNCTIONS.get().get(name.substring(name.indexOf(':') + 1) + "#" + arity);
        }
        return null;
    }

    public static de.lyca.dagny.compiler.xslt.model.Stylesheet getCurrentStylesheet() {
        return CURRENT_STYLESHEET.get();
    }

    public static FunctionDefinition getFunctionByQName(String uri, String local, int arity) {
        if (uri != null && !uri.isEmpty()) {
            FunctionDefinition f = ACTIVE_FUNCTIONS.get().get("Q{" + uri + "}" + local + "#" + arity);
            if (f != null) {
                return f;
            }
        } else {
            FunctionDefinition f = ACTIVE_FUNCTIONS.get().get("Q{}" + local + "#" + arity);
            if (f != null) {
                return f;
            }
        }
        FunctionDefinition f = ACTIVE_FUNCTIONS.get().get(local + "#" + arity);
        if (f != null) {
            String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
            String targetUri = uri != null ? uri : "";
            if (!fUri.equals(targetUri)) {
                return null;
            }
            if ("abstract".equals(f.visibility())) return null;
            return f;
        }
        return null;
    }


    public static void throwAbstractTemplateError(String name) {
        throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract template: " + name);
    }


    public static final class ErrorSequence implements Sequence {
        private final String name;
        private final XsltDynamicError error;

        public ErrorSequence(String name, XsltDynamicError error) {
            this.name = name;
            this.error = error;
        }

        public String name() { return name; }
        public XsltDynamicError error() { return error; }

        @Override public int size() { throw error; }
        @Override public Item head() { throw error; }
        @Override public Item itemAt(int index) { throw error; }
        @Override public SequenceIterator iterate() { throw error; }
    }

    public static final class AbstractVariableSequence implements Sequence {
        private final String name;

        public AbstractVariableSequence(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        private XsltDynamicError error() {
            return new XsltDynamicError("XTDE3052", "Cannot evaluate abstract variable: " + name);
        }

        @Override public int size() { throw error(); }
        @Override public Item head() { throw error(); }
        @Override public Item itemAt(int index) { throw error(); }
        @Override public SequenceIterator iterate() { throw error(); }
    }

    public static void bindAbstractVariable(String name) {
        AbstractVariableSequence seq = new AbstractVariableSequence(name);
        CURRENT_SCOPE.get().set(name, seq);
    }

    public static final class VariableScope {
        final VariableScope parent;
        final Map<String, Sequence> variables = new HashMap<>();

        public VariableScope(VariableScope parent) {
            this.parent = parent;
        }

        public void set(String name, Sequence value) {
            variables.put(name, value);
            if (name != null) {
                if (name.startsWith("Q{") && name.contains("}")) {
                    String local = name.substring(name.indexOf('}') + 1);
                    variables.putIfAbsent(local, value);
                } else if (name.contains(":")) {
                    String local = name.substring(name.indexOf(':') + 1);
                    variables.putIfAbsent(local, value);
                }
            }
        }

        public Sequence get(String name) {
            for (VariableScope curr = this; curr != null; curr = curr.parent) {
                Sequence val = curr.variables.get(name);
                if (val != null) return val;
                if (name != null) {
                    if (name.startsWith("Q{") && name.contains("}")) {
                        // explicitly qualified EQName: do not fallback to unqualified local name
                    } else if (name.contains(":")) {
                        val = curr.variables.get(name.substring(name.indexOf(':') + 1));
                        if (val != null) return val;
                    }
                }
            }
            return null;
        }

        public boolean isDefined(String name) {
            for (VariableScope curr = this; curr != null; curr = curr.parent) {
                if (curr.variables.containsKey(name)) return true;
                if (name != null) {
                    if (name.startsWith("Q{") && name.contains("}")) {
                        String local = name.substring(name.indexOf('}') + 1);
                        if (curr.variables.containsKey(local)) return true;
                    } else if (name.contains(":")) {
                        String local = name.substring(name.indexOf(':') + 1);
                        if (curr.variables.containsKey(local)) return true;
                    }
                }
            }
            return false;
        }

        public Map<String, Sequence> asMap() {
            Map<String, Sequence> map = new HashMap<>();
            List<VariableScope> chain = new ArrayList<>();
            for (VariableScope curr = this; curr != null; curr = curr.parent) {
                chain.add(curr);
            }
            for (int i = chain.size() - 1; i >= 0; i--) {
                map.putAll(chain.get(i).variables);
            }
            return map;
        }
    }

    private static final ThreadLocal<VariableScope> GLOBAL_SCOPE = ThreadLocal.withInitial(() -> new VariableScope(null));
    private static final ThreadLocal<VariableScope> CURRENT_SCOPE = ThreadLocal.withInitial(() -> new VariableScope(null));
    private static final ThreadLocal<Boolean> ASSERTIONS_ENABLED = ThreadLocal.withInitial(() -> Boolean.TRUE);
    private static final ThreadLocal<List<String>> RECORDED_MESSAGES = ThreadLocal.withInitial(ArrayList::new);
    private static final ThreadLocal<Integer> MESSAGE_DEPTH = ThreadLocal.withInitial(() -> 0);

    public static void enterMessage() {
        MESSAGE_DEPTH.set(MESSAGE_DEPTH.get() + 1);
    }

    public static void exitMessage() {
        MESSAGE_DEPTH.set(Math.max(0, MESSAGE_DEPTH.get() - 1));
    }

    public static boolean isInMessage() {
        return MESSAGE_DEPTH.get() > 0;
    }

    public static void setAssertionsEnabled(boolean enabled) {
        ASSERTIONS_ENABLED.set(enabled);
    }

    public static boolean areAssertionsEnabled() {
        return ASSERTIONS_ENABLED.get();
    }

    public static void clearRecordedMessages() {
        RECORDED_MESSAGES.get().clear();
    }

    public static List<String> getRecordedMessages() {
        return new ArrayList<>(RECORDED_MESSAGES.get());
    }
    private static final ThreadLocal<Deque<VariableScope>> PREV_SCOPE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<VariableScope>> TEMPLATE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Map<String, Sequence>>> PENDING_PARAMS_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Map<String, Sequence>>> TUNNEL_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<String>> MODE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Integer>> PRECEDENCE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Integer>> MIN_PRECEDENCE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Integer>> RULE_RANK_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Integer>> DECLARATION_ID_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Double>> PRIORITY_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static Item getSyntheticItem(int id) {
        return getController().getSyntheticItem(id);
    }

    public static int registerSyntheticItem(Item item) {
        return getController().registerSyntheticItem(item);
    }

    public static NodeStore resolveStore(NodeStore store, int contextNode) {
        return getController().resolveStore(store, contextNode);
    }

    public static int resolveNodeId(int contextNode) {
        return getController().resolveNodeId(contextNode);
    }

    public record IterationContext(int position, int size) {}
    private static final ThreadLocal<Deque<IterationContext>> ITERATION_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushIteration(int position, int size) {
        ITERATION_STACK.get().push(new IterationContext(position, size));
    }

    public static void popIteration() {
        if (!ITERATION_STACK.get().isEmpty()) {
            ITERATION_STACK.get().pop();
        }
    }

    public static int currentPosition() {
        Deque<IterationContext> stack = ITERATION_STACK.get();
        return stack.isEmpty() ? 0 : stack.peek().position();
    }

    public static int currentSize() {
        Deque<IterationContext> stack = ITERATION_STACK.get();
        return stack.isEmpty() ? 0 : stack.peek().size();
    }

    public record GroupingContext(NodeStore store, int[] group, Sequence key) {}
    private static final ThreadLocal<Deque<GroupingContext>> GROUPING_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushGroupingContext(NodeStore store, int[] group, Sequence key) {
        GROUPING_STACK.get().push(new GroupingContext(store, group, key));
    }

    public static void pushGroupingContext(int[] group, Sequence key) {
        GROUPING_STACK.get().push(new GroupingContext(null, group, key));
    }

    public static void popGroupingContext() {
        if (!GROUPING_STACK.get().isEmpty()) {
            GROUPING_STACK.get().pop();
        }
    }

    public static Sequence getCurrentGroup() {
        return getCurrentGroup(null);
    }

    public static Sequence getCurrentGroup(NodeStore store) {
        Deque<GroupingContext> stack = GROUPING_STACK.get();
        if (stack.isEmpty()) {
            throw new XsltDynamicError("XTDE1061", "current-group() called when no grouping context is active");
        }
        GroupingContext gc = stack.peek();
        NodeStore s = store != null ? store : gc.store();
        int[] nodes = gc.group();
        if (nodes == null || nodes.length == 0) return Sequence.empty();
        boolean hasSynthetic = false;
        for (int n : nodes) {
            if (n >= 1_000_000_000) {
                hasSynthetic = true;
                break;
            }
        }
        if (!hasSynthetic) {
            return NodeSequence.of(s, nodes, nodes.length);
        }
        Item[] items = new Item[nodes.length];
        for (int i = 0; i < nodes.length; i++) {
            items[i] = nodes[i] >= 1_000_000_000 ? getSyntheticItem(nodes[i]) : NodeItem.of(s, nodes[i]);
        }
        return Sequence.of(items);
    }

    private static final ThreadLocal<Deque<String[]>> REGEX_GROUP_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushRegexGroups(String[] groups) {
        REGEX_GROUP_STACK.get().push(groups);
    }

    public static void popRegexGroups() {
        if (!REGEX_GROUP_STACK.get().isEmpty()) {
            REGEX_GROUP_STACK.get().pop();
        }
    }

    public static String regexGroup(int groupNumber) {
        Deque<String[]> stack = REGEX_GROUP_STACK.get();
        if (stack.isEmpty()) return "";
        String[] groups = stack.peek();
        if (groups == null || groupNumber < 0 || groupNumber >= groups.length) return "";
        String g = groups[groupNumber];
        return g != null ? g : "";
    }

    public static Sequence getCurrentGroupingKey() {
        Deque<GroupingContext> stack = GROUPING_STACK.get();
        if (stack.isEmpty()) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when no grouping context is active");
        }
        Sequence key = stack.peek().key();
        if (key == null) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when grouping without keys");
        }
        return key;
    }

    public record MergeGroup(
            List<Item> allItems,
            Map<String, List<Item>> sourceItems,
            Sequence compositeKey,
            Set<String> validSourceNames
    ) {
        public static final MergeGroup ABSENT = new MergeGroup(null, null, null, Set.of());
    }

    private static final ThreadLocal<Deque<MergeGroup>> MERGE_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushMergeContext(MergeGroup grp) {
        MERGE_STACK.get().push(grp);
    }

    public static void popMergeContext() {
        if (!MERGE_STACK.get().isEmpty()) {
            MERGE_STACK.get().pop();
        }
    }

    public static Sequence getCurrentMergeGroup(String sourceName) {
        Deque<MergeGroup> stack = MERGE_STACK.get();
        if (stack.isEmpty() || stack.peek() == MergeGroup.ABSENT || stack.peek().allItems() == null) {
            throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        MergeGroup grp = stack.peek();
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

    public static Sequence getCurrentMergeKey() {
        Deque<MergeGroup> stack = MERGE_STACK.get();
        if (stack.isEmpty() || stack.peek() == MergeGroup.ABSENT || stack.peek().compositeKey() == null) {
            throw new XsltDynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
        }
        return stack.peek().compositeKey();
    }

    public static int toContextNode(NodeStore store, Item item) {
        return getController().toContextNode(store, item);
    }

    public static final class MergeExecutionState {
        private final NodeStore fallbackStore;
        private final List<MergeGroup> groups;

        public MergeExecutionState(NodeStore fallbackStore, List<MergeGroup> groups) {
            this.fallbackStore = fallbackStore;
            this.groups = groups != null ? groups : List.of();
        }

        public int groupCount() {
            return groups.size();
        }

        public int getGroupInitialNode(int index) {
            if (index < 0 || index >= groups.size()) return -1;
            List<Item> items = groups.get(index).allItems();
            if (items == null || items.isEmpty()) return -1;
            Item first = items.get(0);
            if (first instanceof NodeItem ni) {
                return ni.nodeId();
            }
            return toContextNode(fallbackStore, first);
        }

        public NodeStore getGroupInitialStore(int index) {
            if (index < 0 || index >= groups.size()) return fallbackStore;
            List<Item> items = groups.get(index).allItems();
            if (items == null || items.isEmpty()) return fallbackStore;
            Item first = items.get(0);
            if (first instanceof NodeItem ni) {
                return ni.nodeStore();
            }
            return fallbackStore;
        }

        public void enterGroup(int index) {
            MergeGroup grp = groups.get(index);
            pushMergeContext(grp);
            pushIteration(index + 1, groups.size());
            pushScope();
        }

        public void exitGroup() {
            popScope();
            popIteration();
            popMergeContext();
        }
    }

    private static final Map<Integer, MergeInstruction> REGISTERED_MERGE_INSTRUCTIONS = new ConcurrentHashMap<>();

    public static void registerMergeInstruction(int id, MergeInstruction inst) {
        if (inst != null) {
            REGISTERED_MERGE_INSTRUCTIONS.put(id, inst);
        }
    }

    public static MergeExecutionState prepareMerge(NodeStore store, int contextNode, int mergeId) {
        MergeInstruction mi = REGISTERED_MERGE_INSTRUCTIONS.get(mergeId);
        if (mi == null) {
            throw new IllegalStateException("Merge instruction not found for id: " + mergeId);
        }
        return prepareMerge(store, contextNode, mi);
    }

    private record MergeKeyProperty(
            boolean descending,
            boolean isNumber,
            Collation collation,
            String order,
            String lang,
            String caseOrder,
            String dataType,
            String resolvedCollationUri
    ) {}

    private record MergeItem(
            Item item,
            Sequence[] keys
    ) {}

    private static final class MergeInputSequence {
        final int sourceIndex;
        final String sourceName;
        final int anchorIndex;
        final List<MergeItem> items;
        int cursor = 0;

        MergeInputSequence(int sourceIndex, String sourceName, int anchorIndex, List<MergeItem> items) {
            this.sourceIndex = sourceIndex;
            this.sourceName = sourceName;
            this.anchorIndex = anchorIndex;
            this.items = items;
        }
    }

    public static MergeExecutionState prepareMerge(NodeStore store, int contextNode, MergeInstruction mi) {
        List<MergeSourceDefinition> sources = mi.sources();
        if (sources == null || sources.isEmpty()) {
            return new MergeExecutionState(store, List.of());
        }

        int numSources = sources.size();
        int numKeys = sources.get(0).mergeKeys().size();
        Stylesheet currentSheet = CURRENT_STYLESHEET.get();
        String defaultCollation = currentSheet != null ? currentSheet.defaultCollation() : CollationRegistry.CODEPOINT_URI;

        // 1. Verify merge-key attribute consistency across sources (XTDE2210)
        MergeKeyProperty[] keyProps = new MergeKeyProperty[numKeys];
        for (int k = 0; k < numKeys; k++) {
            for (int s = 0; s < numSources; s++) {
                MergeSourceDefinition src = sources.get(s);
                MergeKeyDefinition mk = src.mergeKeys().get(k);

                String order = mk.order() != null ? evaluateAvt(store, contextNode, mk.order()).trim() : "ascending";
                if (!"ascending".equalsIgnoreCase(order) && !"descending".equalsIgnoreCase(order)) {
                    throw new XsltDynamicError("XTDE0030", "Invalid order on xsl:merge-key: " + order);
                }
                order = order.toLowerCase();

                String lang = mk.lang() != null ? evaluateAvt(store, contextNode, mk.lang()).trim() : "";
                String caseOrder = mk.caseOrder() != null ? evaluateAvt(store, contextNode, mk.caseOrder()).trim() : "";
                if (!caseOrder.isEmpty() && !"lower-first".equalsIgnoreCase(caseOrder) && !"upper-first".equalsIgnoreCase(caseOrder)) {
                    throw new XsltDynamicError("XTDE0030", "Invalid case-order on xsl:merge-key: " + caseOrder);
                }
                caseOrder = caseOrder.toLowerCase();

                String dataType = mk.dataType() != null ? evaluateAvt(store, contextNode, mk.dataType()).trim() : "text";
                String rawCollation = mk.collation() != null ? evaluateAvt(store, contextNode, mk.collation()).trim() : null;
                String baseUri = src.baseUri() != null ? src.baseUri() : currentBaseUri();
                String resolvedCollationUri = rawCollation != null ? resolveCollationUri(rawCollation, baseUri, defaultCollation) : null;

                if (s == 0) {
                    boolean descending = "descending".equals(order);
                    boolean isNumber = "number".equalsIgnoreCase(dataType);
                    Collation collation = CollationRegistry.createSortCollation(resolvedCollationUri, lang, caseOrder, defaultCollation);
                    keyProps[k] = new MergeKeyProperty(descending, isNumber, collation, order, lang, caseOrder, dataType, resolvedCollationUri);
                } else {
                    MergeKeyProperty first = keyProps[k];
                    if (!first.order().equals(order) || !first.lang().equals(lang) || !first.caseOrder().equals(caseOrder)
                            || !first.dataType().equalsIgnoreCase(dataType) || !Objects.equals(first.resolvedCollationUri(), resolvedCollationUri)) {
                        throw new XsltDynamicError("XTDE2210", "Inconsistent merge-key attributes at key index " + (k + 1) + " between merge sources");
                    }
                }
            }
        }

        // 2. Collect valid source names
        Set<String> validSourceNames = new HashSet<>();
        for (MergeSourceDefinition src : sources) {
            if (src.name() != null && !src.name().isEmpty()) {
                validSourceNames.add(src.name());
            }
        }

        // 3. Extract input sequences
        List<MergeInputSequence> inputSequences = new ArrayList<>();
        for (int s = 0; s < numSources; s++) {
            MergeSourceDefinition src = sources.get(s);
            String srcName = src.name();
            boolean sortBeforeMerge = "yes".equalsIgnoreCase(src.sortBeforeMerge())
                    || "true".equalsIgnoreCase(src.sortBeforeMerge())
                    || "1".equals(src.sortBeforeMerge());

            if (src.forEachItem() != null) {
                Sequence anchors = evalSequence(store, contextNode, src.forEachItem());
                int numAnchors = anchors.size();
                for (int a = 0; a < numAnchors; a++) {
                    Item anchor = anchors.itemAt(a);
                    Sequence rawItems = evalSequenceWithFocus(store, anchor, a + 1, numAnchors, src.select());
                    List<MergeItem> mItems = buildMergeItems(store, rawItems, src, numKeys);
                    MergeInputSequence inSeq = new MergeInputSequence(s, srcName, a, mItems);
                    processInputSequence(inSeq, sortBeforeMerge, keyProps);
                    inputSequences.add(inSeq);
                }
            } else if (src.forEachSource() != null) {
                Sequence uriSeq = evalSequence(store, contextNode, src.forEachSource());
                int numUris = uriSeq.size();
                for (int a = 0; a < numUris; a++) {
                    Item itm = uriSeq.itemAt(a);
                    if (!(itm instanceof StringValue || itm instanceof AnyUriValue || itm instanceof UntypedAtomic)) {
                        throw new XsltTypeError("XPTY0004", "for-each-source items must be xs:string or xs:anyURI, but got " + itm.getClass().getSimpleName());
                    }
                    String uriStr = itm.stringValue();
                    NodeStore docStore = loadSourceDocument(store, contextNode, uriStr, src.baseUri());
                    NodeItem docNode = NodeItem.of(docStore, docStore.getDocumentNode());
                    Sequence rawItems = evalSequenceWithFocus(docStore, docNode, a + 1, numUris, src.select());
                    List<MergeItem> mItems = buildMergeItems(docStore, rawItems, src, numKeys);
                    MergeInputSequence inSeq = new MergeInputSequence(s, srcName, a, mItems);
                    processInputSequence(inSeq, sortBeforeMerge, keyProps);
                    inputSequences.add(inSeq);
                }
            } else {
                Sequence rawItems = evalSequence(store, contextNode, src.select());
                List<MergeItem> mItems = buildMergeItems(store, rawItems, src, numKeys);
                MergeInputSequence inSeq = new MergeInputSequence(s, srcName, 0, mItems);
                processInputSequence(inSeq, sortBeforeMerge, keyProps);
                inputSequences.add(inSeq);
            }
        }

        // 4. K-way merge algorithm
        List<MergeGroup> groups = new ArrayList<>();
        while (true) {
            MergeItem minItem = null;
            for (MergeInputSequence seq : inputSequences) {
                if (seq.cursor < seq.items.size()) {
                    MergeItem candidate = seq.items.get(seq.cursor);
                    if (minItem == null || compareCompositeKeys(candidate.keys(), minItem.keys(), keyProps) < 0) {
                        minItem = candidate;
                    }
                }
            }
            if (minItem == null) {
                break;
            }

            List<Item> groupAllItems = new ArrayList<>();
            Map<String, List<Item>> groupSourceItems = new HashMap<>();
            for (String sn : validSourceNames) {
                groupSourceItems.put(sn, new ArrayList<>());
            }

            for (MergeInputSequence seq : inputSequences) {
                while (seq.cursor < seq.items.size() && compareCompositeKeys(seq.items.get(seq.cursor).keys(), minItem.keys(), keyProps) == 0) {
                    Item itm = seq.items.get(seq.cursor).item();
                    groupAllItems.add(itm);
                    if (seq.sourceName != null) {
                        groupSourceItems.get(seq.sourceName).add(itm);
                    }
                    seq.cursor++;
                }
            }

            Sequence compKey;
            if (numKeys == 1) {
                compKey = minItem.keys()[0];
            } else {
                List<Item> nonNullKeys = new ArrayList<>(numKeys);
                for (int k = 0; k < numKeys; k++) {
                    if (!minItem.keys()[k].isEmpty()) {
                        nonNullKeys.add(minItem.keys()[k].head());
                    }
                }
                compKey = Sequence.of(nonNullKeys.toArray(Item[]::new));
            }

            groups.add(new MergeGroup(groupAllItems, groupSourceItems, compKey, validSourceNames));
        }

        return new MergeExecutionState(store, groups);
    }

    private static List<MergeItem> buildMergeItems(NodeStore defaultStore, Sequence rawItems, MergeSourceDefinition src, int numKeys) {
        if (rawItems == null || rawItems.isEmpty()) {
            return new ArrayList<>();
        }
        int n = rawItems.size();
        List<MergeItem> result = new ArrayList<>(n);
        for (int j = 0; j < n; j++) {
            Item itm = rawItems.itemAt(j);
            Sequence[] keys = new Sequence[numKeys];
            for (int k = 0; k < numKeys; k++) {
                MergeKeyDefinition mk = src.mergeKeys().get(k);
                Sequence kSeq;
                if (mk.select() != null) {
                    kSeq = evalSequenceWithFocus(defaultStore, itm, 1, 1, mk.select());
                } else if (mk.children() != null && !mk.children().isEmpty()) {
                    kSeq = evalInstructionsWithFocus(defaultStore, itm, 1, 1, mk.children());
                } else {
                    kSeq = evalSequenceWithFocus(defaultStore, itm, 1, 1, ".");
                }
                kSeq = XdmCoercion.atomize(kSeq);
                if (kSeq.size() > 1) {
                    throw new XsltDynamicError("XTTE1020", "xsl:merge-key evaluated to more than one atomic value");
                }
                keys[k] = kSeq;
            }
            result.add(new MergeItem(itm, keys));
        }
        return result;
    }

    private static void processInputSequence(MergeInputSequence inSeq, boolean sortBeforeMerge, MergeKeyProperty[] keyProps) {
        if (inSeq.items.size() <= 1) {
            return;
        }
        if (sortBeforeMerge) {
            inSeq.items.sort((m1, m2) -> compareCompositeKeys(m1.keys(), m2.keys(), keyProps));
        } else {
            int n = inSeq.items.size();
            for (int j = 0; j < n - 1; j++) {
                int cmp = compareCompositeKeys(inSeq.items.get(j).keys(), inSeq.items.get(j + 1).keys(), keyProps);
                if (cmp > 0) {
                    throw new XsltDynamicError("XTDE2220", "Input sequence for xsl:merge-source "
                            + (inSeq.sourceName != null ? "'" + inSeq.sourceName + "'" : "")
                            + " is not sorted according to the merge keys");
                }
            }
        }
    }

    private static int compareCompositeKeys(Sequence[] keys1, Sequence[] keys2, MergeKeyProperty[] props) {
        for (int k = 0; k < props.length; k++) {
            int cmp = compareSingleKey(keys1[k], keys2[k], props[k]);
            if (cmp != 0) {
                return props[k].descending() ? -cmp : cmp;
            }
        }
        return 0;
    }

    private static int compareSingleKey(Sequence k1, Sequence k2, MergeKeyProperty prop) {
        boolean empty1 = k1 == null || k1.isEmpty();
        boolean empty2 = k2 == null || k2.isEmpty();
        if (empty1 && empty2) return 0;
        if (empty1) return -1;
        if (empty2) return 1;

        Item it1 = k1.head();
        Item it2 = k2.head();

        if (prop.isNumber()) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (isNumeric(it1) && isNumeric(it2)) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (isNumeric(it1) && it2 instanceof UntypedAtomic ua2) {
            double d1 = toDouble(it1);
            double d2 = toDouble(ua2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (it1 instanceof UntypedAtomic ua1 && isNumeric(it2)) {
            double d1 = toDouble(ua1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return 0;
            if (Double.isNaN(d1)) return -1;
            if (Double.isNaN(d2)) return 1;
            return Double.compare(d1, d2);
        }

        if (it1 instanceof DateTimeValue dt1 && it2 instanceof DateTimeValue dt2) {
            return compareDateTimeValues(dt1, dt2);
        }
        if (it1 instanceof DateTimeValue dt1 && it2 instanceof UntypedAtomic ua2) {
            try {
                return compareDateTimeValues(dt1, DateTimeValue.of(ua2.stringValue()));
            } catch (Exception ignored) {}
        }
        if (it1 instanceof UntypedAtomic ua1 && it2 instanceof DateTimeValue dt2) {
            try {
                return compareDateTimeValues(DateTimeValue.of(ua1.stringValue()), dt2);
            } catch (Exception ignored) {}
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof UntypedAtomic ua2) {
            try {
                return dv1.asLocalDate().compareTo(DateValue.of(ua2.stringValue()).asLocalDate());
            } catch (Exception ignored) {}
        }
        if (it1 instanceof UntypedAtomic ua1 && it2 instanceof DateValue dv2) {
            try {
                return DateValue.of(ua1.stringValue()).asLocalDate().compareTo(dv2.asLocalDate());
            } catch (Exception ignored) {}
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof DateValue dv2) {
            return dv1.asLocalDate().compareTo(dv2.asLocalDate());
        }
        if (it1 instanceof TimeValue tv1 && it2 instanceof TimeValue tv2) {
            return tv1.asLocalTime().compareTo(tv2.asLocalTime());
        }
        if (it1 instanceof BooleanValue bv1 && it2 instanceof BooleanValue bv2) {
            return Boolean.compare(bv1.asBoolean(), bv2.asBoolean());
        }
        if (it1 instanceof DurationValue dur1 && it2 instanceof DurationValue dur2) {
            return compareDurations(dur1, dur2, "XTTE2230");
        }

        if (isStringLike(it1) && isStringLike(it2)) {
            return prop.collation().compare(it1.stringValue(), it2.stringValue());
        }

        throw new XsltDynamicError("XTTE2230", "Cannot compare merge keys of different types: " + it1 + " and " + it2);
    }

    private static int compareDateTimeValues(DateTimeValue dt1, DateTimeValue dt2) {
        java.time.ZoneOffset off1 = dt1.offset();
        java.time.ZoneOffset off2 = dt2.offset();
        if (off1 != null && off2 != null) {
            return dt1.asLocalDateTime().atOffset(off1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(off2).toInstant());
        } else if (off1 == null && off2 == null) {
            return dt1.asLocalDateTime().compareTo(dt2.asLocalDateTime());
        } else {
            java.time.ZoneOffset defaultTz = BuiltInFunctions.IMPLICIT_TIMEZONE.get();
            java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
            java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
            return dt1.asLocalDateTime().atOffset(eff1).toInstant()
                    .compareTo(dt2.asLocalDateTime().atOffset(eff2).toInstant());
        }
    }

    private static int compareDateValues(DateValue d1, DateValue d2) {
        java.time.ZoneOffset off1 = d1.offset();
        java.time.ZoneOffset off2 = d2.offset();
        if (off1 == null && off2 == null) {
            return d1.asLocalDate().compareTo(d2.asLocalDate());
        }
        java.time.ZoneOffset defaultTz = BuiltInFunctions.IMPLICIT_TIMEZONE.get();
        java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
        java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
        return d1.asLocalDate().atStartOfDay().atOffset(eff1).toInstant()
                .compareTo(d2.asLocalDate().atStartOfDay().atOffset(eff2).toInstant());
    }

    private static int compareTimeValues(TimeValue t1, TimeValue t2) {
        java.time.ZoneOffset off1 = t1.offset();
        java.time.ZoneOffset off2 = t2.offset();
        if (off1 == null && off2 == null) {
            return t1.asLocalTime().compareTo(t2.asLocalTime());
        }
        java.time.ZoneOffset defaultTz = BuiltInFunctions.IMPLICIT_TIMEZONE.get();
        java.time.ZoneOffset eff1 = off1 != null ? off1 : defaultTz;
        java.time.ZoneOffset eff2 = off2 != null ? off2 : defaultTz;
        java.time.LocalDate epoch = java.time.LocalDate.of(1972, 1, 1);
        return epoch.atTime(t1.asLocalTime()).atOffset(eff1).toInstant()
                .compareTo(epoch.atTime(t2.asLocalTime()).atOffset(eff2).toInstant());
    }

    private static int compareDurations(DurationValue d1, DurationValue d2, String errorCode) {
        if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
            int m1 = d1.sign() * (d1.years() * 12 + d1.months());
            int m2 = d2.sign() * (d2.years() * 12 + d2.months());
            return Integer.compare(m1, m2);
        }
        if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
            double s1 = d1.sign() * (d1.days() * 86400.0 + d1.hours() * 3600.0 + d1.minutes() * 60.0 + d1.seconds());
            double s2 = d2.sign() * (d2.days() * 86400.0 + d2.hours() * 3600.0 + d2.minutes() * 60.0 + d2.seconds());
            return Double.compare(s1, s2);
        }
        throw new XsltDynamicError(errorCode != null ? errorCode : "XTDE1030", "Cannot compare duration types: " + d1.durationType() + " vs " + d2.durationType());
    }

    private static String resolveCollationUri(String collation, String baseUri, String defaultCollation) {
        if (collation == null || collation.isBlank()) {
            return defaultCollation != null ? defaultCollation : CollationRegistry.CODEPOINT_URI;
        }
        collation = collation.trim();
        if (baseUri != null && !baseUri.isBlank()) {
            try {
                java.net.URI base = new java.net.URI(baseUri);
                java.net.URI rel = new java.net.URI(collation);
                return base.resolve(rel).toString();
            } catch (Exception ignored) {}
        }
        return collation;
    }

    private static boolean isNumeric(Item it) {
        return it instanceof DoubleValue || it instanceof FloatValue
                || it instanceof IntegerItem || it instanceof DecimalValue;
    }

    private static double toDouble(Item it) {
        if (it instanceof DoubleValue dv) return dv.value();
        if (it instanceof FloatValue fv) return fv.value();
        if (it instanceof IntegerItem iv) return iv.asDouble();
        if (it instanceof DecimalValue dec) return dec.asDouble();
        try {
            return Double.parseDouble(it.stringValue().trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private static boolean isStringLike(Item it) {
        return it instanceof StringValue || it instanceof UntypedAtomic || it instanceof AnyUriValue;
    }

    public static Sequence evalSequenceWithFocus(NodeStore defaultStore, Item contextItem, int position, int size, String expr) {
        if (expr == null || expr.isEmpty()) return Sequence.empty();
        XPathNode ast = getCompiledXPath(expr);
        NodeStore store = (contextItem instanceof NodeItem ni) ? ni.nodeStore() : defaultStore;
        int nodeId = (contextItem instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
        XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                store,
                nodeId,
                position,
                size,
                currentVariables(),
                contextItem
        );
        return XPathEvaluator.eval(ast, ctx);
    }

    public static Sequence evalInstructionsWithFocus(NodeStore defaultStore, Item contextItem, int position, int size, List<XsltInstruction> instructions) {
        NodeStore store = (contextItem instanceof NodeItem ni) ? ni.nodeStore() : defaultStore;
        int contextNode = toContextNode(store, contextItem);
        pushIteration(position, size);
        pushScope();
        enterTemporaryOutputState();
        try {
            List<Item> items = new ArrayList<>();
            evaluateFunctionInstructions(store, contextNode, instructions, items);
            return Sequence.of(items.toArray(Item[]::new));
        } finally {
            exitTemporaryOutputState();
            popScope();
            popIteration();
        }
    }

    private BytecodeRuntimeHelper() {}

    private static final ThreadLocal<Deque<String>> DEFAULT_COLLATION_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushDefaultCollation(String collationUri) {
        String eff = collationUri != null ? collationUri : CollationRegistry.CODEPOINT_URI;
        DEFAULT_COLLATION_STACK.get().push(eff);
        CollationContext.setDefaultCollation(eff);
    }

    public static void popDefaultCollation() {
        Deque<String> stack = DEFAULT_COLLATION_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        CollationContext.setDefaultCollation(!stack.isEmpty() ? stack.peek() : CollationRegistry.CODEPOINT_URI);
    }

    private static final ThreadLocal<Map<String, Sequence>> SUPPLIED_PARAMS =
            ThreadLocal.withInitial(HashMap::new);

    public static void setSuppliedParameters(Map<String, Sequence> params) {
        SUPPLIED_PARAMS.get().clear();
        if (params != null) {
            SUPPLIED_PARAMS.get().putAll(params);
        }
    }

    public static Controller initTransform(Controller controller) {
        if (controller == null) {
            if (!Controller.CURRENT.isBound()) {
                controller = new Controller();
                THREAD_CONTROLLER.set(controller);
            } else {
                controller = getController();
            }
        } else {
            THREAD_CONTROLLER.set(controller);
        }
        controller.currentlyEvaluatingKeys().clear();
        setupControllerHooks(controller);
        FUNCTION_CACHE.get().clear();
        DEFAULT_COLLATION_STACK.get().clear();
        CollationContext.setDefaultCollation(CollationRegistry.CODEPOINT_URI);
        VariableScope global = new VariableScope(null);
        GLOBAL_SCOPE.set(global);
        CURRENT_SCOPE.set(global);
        for (Map.Entry<String, Sequence> entry : SUPPLIED_PARAMS.get().entrySet()) {
            global.set(entry.getKey(), entry.getValue());
        }
        PREV_SCOPE_STACK.get().clear();
        TEMPLATE_STACK.get().clear();
        PENDING_PARAMS_STACK.get().clear();
        TUNNEL_STACK.get().clear();
        TUNNEL_STACK.get().push(new HashMap<>());
        MODE_STACK.get().clear();
        MODE_STACK.get().push("#default");
        PRECEDENCE_STACK.get().clear();
        MIN_PRECEDENCE_STACK.get().clear();
        RULE_RANK_STACK.get().clear();
        DECLARATION_ID_STACK.get().clear();
        PRIORITY_STACK.get().clear();
        ITERATION_STACK.get().clear();
        GROUPING_STACK.get().clear();
        REGEX_GROUP_STACK.get().clear();
        ACTIVE_FUNCTIONS.get().clear();
        CURRENTLY_EVALUATING_VARIABLES.get().clear();
        CURRENTLY_EVALUATING_ACCUMULATORS.get().clear();
        CURRENTLY_EVALUATING_POST_DESCENT_ACCUMULATOR.remove();
        DOCUMENT_CACHE.get().clear();
        NodeStore initDoc = INITIAL_DOCUMENT.get();
        if (initDoc != null && initDoc.getDocumentUri() != null) {
            registerDocument(initDoc.getDocumentUri(), initDoc);
        }
        return controller;
    }

    public static void initTransform() {
        initTransform(null);
    }

    private static final class TemplateFrame {
        private final SequenceType asType;
        private final List<Item> outputItems;
        private final boolean barrier;
        private boolean hasDoe;

        TemplateFrame(SequenceType asType, List<Item> outputItems, boolean barrier) {
            this.asType = asType;
            this.outputItems = outputItems;
            this.barrier = barrier;
            this.hasDoe = false;
        }

        TemplateFrame(SequenceType asType, List<Item> outputItems) {
            this(asType, outputItems, false);
        }

        public SequenceType asType() { return asType; }
        public List<Item> outputItems() { return outputItems; }
        public boolean barrier() { return barrier; }
        public boolean hasDoe() { return hasDoe; }
        public void setHasDoe(boolean hasDoe) { this.hasDoe = hasDoe; }
    }

    private static final ThreadLocal<Deque<TemplateFrame>> TEMPLATE_FRAME_STACK =
            ThreadLocal.withInitial(ArrayDeque::new);

    public static void enterTemplate() {
        enterTemplate(0, null);
    }

    public static void enterTemplate(int precedence) {
        enterTemplate(precedence, null);
    }

    public static void enterTemplate(Controller controller, int precedence, int minPrecedence, int ruleRank, int declId, double priority, String asTypeStr) {
        if (controller != null) {
            controller.pushFrame();
        }
        enterTemplate(precedence, minPrecedence, ruleRank, declId, priority, asTypeStr);
    }

    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, int declId, double priority, String asTypeStr) {
        if (TEMPLATE_STACK.get().size() > 500) {
            throw new XsltDynamicError("XTDE0640", "Exceeded maximum template recursion depth (circular dependency detected)");
        }
        PREV_SCOPE_STACK.get().push(CURRENT_SCOPE.get());
        VariableScope scope = new VariableScope(GLOBAL_SCOPE.get());
        Deque<Map<String, Sequence>> pendingStack = PENDING_PARAMS_STACK.get();
        if (!pendingStack.isEmpty()) {
            for (Map.Entry<String, Sequence> e : pendingStack.peek().entrySet()) {
                scope.set(e.getKey(), e.getValue());
            }
        }
        pendingStack.push(new HashMap<>());
        TEMPLATE_STACK.get().push(scope);
        CURRENT_SCOPE.set(scope);
        int effPrec = !PRECEDENCE_STACK.get().isEmpty() ? PRECEDENCE_STACK.get().peek() : precedence;
        int effMinPrec = !MIN_PRECEDENCE_STACK.get().isEmpty() ? MIN_PRECEDENCE_STACK.get().peek() : minPrecedence;
        int effRank = !RULE_RANK_STACK.get().isEmpty() ? RULE_RANK_STACK.get().peek() : -1;
        int effDeclId = !DECLARATION_ID_STACK.get().isEmpty() ? DECLARATION_ID_STACK.get().peek() : declId;
        double effPriority = !PRIORITY_STACK.get().isEmpty() ? PRIORITY_STACK.get().peek() : priority;
        PRECEDENCE_STACK.get().push(ruleRank >= 0 ? precedence : effPrec);
        MIN_PRECEDENCE_STACK.get().push(ruleRank >= 0 ? minPrecedence : effMinPrec);
        RULE_RANK_STACK.get().push(ruleRank >= 0 ? ruleRank : effRank);
        DECLARATION_ID_STACK.get().push(ruleRank >= 0 ? declId : effDeclId);
        PRIORITY_STACK.get().push(ruleRank >= 0 ? priority : effPriority);
        MERGE_STACK.get().push(MergeGroup.ABSENT);

        SequenceType asType = (asTypeStr != null && !asTypeStr.isBlank())
                ? SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr.trim(), SequenceTypeParser::parse)
                : null;
        TEMPLATE_FRAME_STACK.get().push(new TemplateFrame(asType, asType != null ? new ArrayList<>() : null));
    }

    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, double priority, String asTypeStr) {
        enterTemplate(precedence, minPrecedence, ruleRank, -1, priority, asTypeStr);
    }

    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, int declId, String asTypeStr) {
        enterTemplate(precedence, minPrecedence, ruleRank, declId, 0.0, asTypeStr);
    }

    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, String asTypeStr) {
        enterTemplate(precedence, minPrecedence, ruleRank, -1, asTypeStr);
    }

    public static void enterTemplate(int precedence, int ruleRank, String asTypeStr) {
        enterTemplate(precedence, precedence, ruleRank, -1, asTypeStr);
    }

    public static void enterTemplate(int precedence, String asTypeStr) {
        enterTemplate(precedence, precedence, -1, -1, asTypeStr);
    }

    public static double getCurrentPriority() {
        Deque<Double> stack = PRIORITY_STACK.get();
        return stack.isEmpty() ? Double.NEGATIVE_INFINITY : stack.peek();
    }

    public static boolean isNextMatchCandidate(int ruleRank, int ruleDeclId, double rulePriority) {
        int currentRank = getCurrentRuleRank();
        if (currentRank < 0) return false;
        if (ruleRank <= currentRank) return false;
        int currentDeclId = getCurrentDeclarationId();
        double currentPriority = getCurrentPriority();
        if (ruleDeclId >= 0 && ruleDeclId == currentDeclId && Double.compare(rulePriority, currentPriority) == 0) {
            return false;
        }
        return true;
    }

    public static int getCurrentDeclarationId() {
        Deque<Integer> stack = DECLARATION_ID_STACK.get();
        return stack.isEmpty() ? -1 : stack.peek();
    }

    public static int getCurrentMinPrecedence() {
        Deque<Integer> stack = MIN_PRECEDENCE_STACK.get();
        return stack.isEmpty() ? 0 : stack.peek();
    }

    public static int getCurrentRuleRank() {
        Deque<Integer> stack = RULE_RANK_STACK.get();
        return stack.isEmpty() ? -1 : stack.peek();
    }

    public static boolean isTemplateReturningSequence() {
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        if (!stack.isEmpty()) {
            TemplateFrame frame = stack.peek();
            return frame != null && frame.asType() != null;
        }
        return false;
    }

    public static void exitTemplate() {
        exitTemplate(null);
    }

    public static void exitTemplate(Controller controller, XmlSerializer serializer) {
        if (controller != null) {
            controller.popFrame();
        }
        exitTemplate(serializer);
    }

    public static void exitTemplate(XmlSerializer serializer) {
        Deque<Map<String, Sequence>> pendingStack = PENDING_PARAMS_STACK.get();
        if (!pendingStack.isEmpty()) {
            pendingStack.pop();
        }
        Deque<VariableScope> stack = TEMPLATE_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        Deque<Integer> precStack = PRECEDENCE_STACK.get();
        if (!precStack.isEmpty()) {
            precStack.pop();
        }
        Deque<Integer> minStack = MIN_PRECEDENCE_STACK.get();
        if (!minStack.isEmpty()) {
            minStack.pop();
        }
        Deque<Integer> rankStack = RULE_RANK_STACK.get();
        if (!rankStack.isEmpty()) {
            rankStack.pop();
        }
        Deque<Integer> declStack = DECLARATION_ID_STACK.get();
        if (!declStack.isEmpty()) {
            declStack.pop();
        }
        Deque<Double> prioStack = PRIORITY_STACK.get();
        if (!prioStack.isEmpty()) {
            prioStack.pop();
        }
        if (!MERGE_STACK.get().isEmpty()) {
            MERGE_STACK.get().pop();
        }
        Deque<VariableScope> prevScopes = PREV_SCOPE_STACK.get();
        CURRENT_SCOPE.set(!prevScopes.isEmpty() ? prevScopes.pop() : (stack.isEmpty() ? GLOBAL_SCOPE.get() : stack.peek()));

        Deque<TemplateFrame> frameStack = TEMPLATE_FRAME_STACK.get();
        TemplateFrame frame = !frameStack.isEmpty() ? frameStack.pop() : null;

        if (frame != null && frame.asType() != null && frame.outputItems() != null) {
            Sequence result = Sequence.of(frame.outputItems().toArray(Item[]::new));
            Sequence coerced = validateAndCoerceTemplateReturn(null, result, frame.asType());
            List<Item> itemsToPropagate = new ArrayList<>();
            SequenceIterator it = coerced.iterate();
            while (it.hasNext()) {
                itemsToPropagate.add(it.next());
            }
            boolean propagated = false;
            if (!frameStack.isEmpty()) {
                for (TemplateFrame parentFrame : frameStack) {
                    if (parentFrame != null) {
                        if (parentFrame.barrier()) {
                            break;
                        }
                        if (parentFrame.outputItems() != null) {
                            parentFrame.outputItems().addAll(itemsToPropagate);
                            if (frame.hasDoe()) {
                                parentFrame.setHasDoe(true);
                            }
                            propagated = true;
                            break;
                        }
                    }
                }
            }
            if (!propagated && serializer != null) {
                if (serializer instanceof CaptureSerializer cs && cs.hasAsType()) {
                    cs.recordSequence(coerced);
                } else if (frame != null && frame.asType() != null) {
                    boolean first = true;
                    for (Item itm : itemsToPropagate) {
                        if (itm instanceof NodeItem ni) {
                            serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), serializer);
                            first = true;
                        } else {
                            if (!first) {
                                serializer.characters(" ", false);
                            }
                            boolean doe = (itm instanceof DoeStringValue) || (frame != null && frame.hasDoe());
                            serializer.characters(itm.stringValue(), doe);
                            first = false;
                        }
                    }
                }
            }
        }
    }

    public static Sequence validateAndCoerceTemplateReturn(String templateName, Sequence result, SequenceType expectedType) {
        if (expectedType == null) {
            return result != null ? result : Sequence.empty();
        }
        Sequence seq = result != null ? result : Sequence.empty();
        boolean allowsEmpty = expectedType.allowsEmpty() || isAllowsEmpty(expectedType.toString(), expectedType);
        if (seq.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            throw new XsltDynamicError("XTTE0505",
                    "Template " + (templateName != null ? "'" + templateName + "'" : "") +
                    " result does not match required type " + expectedType);
        }
        if (expectedType.matches(seq)) {
            return seq;
        }
        if (expectedType.itemType() instanceof TextTest || expectedType.toString().contains("text()")) {
            boolean allTextOrStrings = true;
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (!(item instanceof StringValue || item instanceof DoeStringValue || item instanceof UntypedAtomic || (item instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT))) {
                    allTextOrStrings = false;
                    break;
                }
            }
            if (allTextOrStrings) {
                return seq;
            }
        }
        try {
            Sequence coerced = coerceToType(seq, expectedType.toString());
            if (coerced.isEmpty()) {
                if (allowsEmpty) {
                    return Sequence.empty();
                }
            } else if (expectedType.matches(coerced)) {
                return coerced;
            }
        } catch (Exception ignored) {
        }
        throw new XsltDynamicError("XTTE0505",
                "Template " + (templateName != null ? "'" + templateName + "'" : "") +
                " result does not match required type " + expectedType);
    }

    public static void pushCaptureFrame() {
        TEMPLATE_FRAME_STACK.get().push(new TemplateFrame(null, null, true));
    }

    public static void popCaptureFrame() {
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void emitText(XmlSerializer serializer, CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        recordTemplateText(text, disableOutputEscaping);
        if (isTemplateReturningSequence()) {
            return;
        }
        if (serializer != null) {
            serializer.characters(text, disableOutputEscaping);
        }
    }

    public static void recordTemplateText(CharSequence text) {
        recordTemplateText(text, false);
    }

    public static void recordTemplateText(CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        for (TemplateFrame frame : stack) {
            if (frame != null) {
                if (frame.barrier()) {
                    break;
                }
                if (frame.outputItems() != null) {
                    if (disableOutputEscaping) {
                        frame.setHasDoe(true);
                        frame.outputItems().add(DoeStringValue.of(text.toString()));
                    } else {
                        frame.outputItems().add(StringValue.of(text.toString()));
                    }
                    break;
                }
            }
        }
    }

    public static void recordTemplateItem(Item item) {
        if (item == null) return;
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        for (TemplateFrame frame : stack) {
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

    public static void recordTemplateItems(Sequence seq) {
        if (seq == null || seq.isEmpty()) return;
        Deque<TemplateFrame> stack = TEMPLATE_FRAME_STACK.get();
        for (TemplateFrame frame : stack) {
            if (frame != null) {
                if (frame.barrier()) {
                    break;
                }
                if (frame.outputItems() != null) {
                    for (int i = 0; i < seq.size(); i++) {
                        frame.outputItems().add(seq.itemAt(i));
                    }
                    break;
                }
            }
        }
    }

    public static int getCurrentPrecedence() {
        Deque<Integer> stack = PRECEDENCE_STACK.get();
        return stack.isEmpty() ? Integer.MAX_VALUE : stack.peek();
    }



    public static void pushScope() {
        VariableScope child = new VariableScope(CURRENT_SCOPE.get());
        CURRENT_SCOPE.set(child);
    }

    public static void popScope() {
        VariableScope curr = CURRENT_SCOPE.get();
        if (curr.parent != null) {
            CURRENT_SCOPE.set(curr.parent);
        }
    }

    public static void pushMode(String mode) {
        MODE_STACK.get().push(mode != null && !mode.isEmpty() ? mode : "#default");
    }

    public static void popMode() {
        Deque<String> stack = MODE_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static String getCurrentMode() {
        Deque<String> stack = MODE_STACK.get();
        return stack.isEmpty() ? "#default" : stack.peek();
    }

    public static void pushPendingParams() {
        PENDING_PARAMS_STACK.get().push(new HashMap<>());
    }

    public static void popPendingParams() {
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    private static final ConcurrentHashMap<String, SequenceType> SEQUENCE_TYPE_CACHE = new ConcurrentHashMap<>();

    public static boolean isAllowsEmpty(String asTypeStr, SequenceType st) {
        if (asTypeStr == null || asTypeStr.isBlank()) {
            return true;
        }
        String t = asTypeStr.trim();
        while (t.startsWith("(") && t.endsWith(")")) {
            int matching = SequenceTypeParser.findMatchingParen(t, 0);
            if (matching == t.length() - 1) {
                t = t.substring(1, t.length() - 1).trim();
            } else {
                break;
            }
        }
        if (t.endsWith("?") || t.endsWith("*")) {
            return true;
        }
        if (t.equals("empty-sequence()") || t.contains("empty-sequence") || t.equals("()")) {
            return true;
        }
        if (t.contains("|")) {
            for (String part : t.split("\\|")) {
                String p = part.trim();
                if (isAllowsEmpty(p, null)) {
                    return true;
                }
            }
        }
        if (st != null && st.allowsEmpty()) {
            return true;
        }
        try {
            SequenceType parsed = SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr, SequenceTypeParser::parse);
            if (parsed != null && parsed.allowsEmpty()) {
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    public static Sequence validateAndCoerce(String name, Sequence val, String asTypeStr) {
        return validateAndCoerce(name, val, asTypeStr, "XTTE0570");
    }

    public static Sequence validateAndCoerce(String name, Sequence val, String asTypeStr, String errorCode) {
        if (asTypeStr == null || asTypeStr.isBlank()) {
            return val;
        }
        boolean allowsEmpty = isAllowsEmpty(asTypeStr, null);
        if (val == null || val.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            SequenceType st = SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr, SequenceTypeParser::parse);
            if (st.allowsEmpty()) {
                return Sequence.empty();
            }
            throw new XsltTypeError(errorCode != null ? errorCode : "XTTE0570",
                    "Value for $" + name + " () does not match declared type " + asTypeStr);
        }
        SequenceType st = SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr, SequenceTypeParser::parse);

        if (st.matches(val)) {
            return val;
        }

        if (st.itemType() instanceof TextTest || asTypeStr.contains("text()")) {
            boolean allTextOrStrings = true;
            SequenceIterator it = val.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (!(item instanceof StringValue || item instanceof DoeStringValue || item instanceof UntypedAtomic || (item instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT))) {
                    allTextOrStrings = false;
                    break;
                }
            }
            if (allTextOrStrings) {
                return val;
            }
        }

        Sequence coerced = coerceToType(val, asTypeStr);
        if (coerced.isEmpty()) {
            if (allowsEmpty || st.allowsEmpty()) {
                return Sequence.empty();
            }
            throw new XsltTypeError(errorCode != null ? errorCode : "XTTE0570",
                    "Value for $" + name + " () does not match declared type " + asTypeStr);
        }
        if (!st.matches(coerced)) {
            throw new XsltTypeError(errorCode != null ? errorCode : "XTTE0570",
                    "Value for $" + name + " (" + val + ") does not match declared type " + asTypeStr);
        }
        return coerced;
    }

    public static void passParam(NodeStore store, int contextNode, String name, String select) {
        passParam(store, contextNode, name, select, null);
    }

    public static void passParam(NodeStore store, int contextNode, String name, String select, String asTypeStr) {
        Sequence val = evalSequence(store, contextNode, select);
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void passParamLiteral(String name, String text) {
        passParamLiteral(name, text, null);
    }

    public static void passParamLiteral(String name, String text, String asTypeStr) {
        Sequence val;
        if ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)) {
            val = Sequence.empty();
        } else if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            String bu = currentBaseUri();
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addText(text);
            }
            b.endDocument();
            val = Sequence.of(NodeItem.of(b.build(), 0));
        } else {
            val = StringValue.of(text != null ? text : "");
        }
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static boolean isTunnelParamBound(String name) {
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (stack.isEmpty()) return false;
        Map<String, Sequence> active = stack.peek();
        if (active.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                return active.containsKey(name.substring(name.indexOf('}') + 1));
            } else if (name.contains(":")) {
                return active.containsKey(name.substring(name.indexOf(':') + 1));
            }
        }
        return false;
    }

    public static boolean isParamBound(String name) {
        VariableScope curr = CURRENT_SCOPE.get();
        if (curr.variables.containsKey(name)) return true;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                String local = name.substring(name.indexOf('}') + 1);
                if (curr.variables.containsKey(local)) return true;
            } else if (name.contains(":")) {
                String local = name.substring(name.indexOf(':') + 1);
                if (curr.variables.containsKey(local)) return true;
            }
        }
        return false;
    }

    public static void checkRequiredParam(String name) {
        if (!isParamBound(name)) {
            throw new XsltDynamicError("XTDE0700", "Required parameter not supplied: " + name);
        }
    }

    public static void checkRequiredTunnelParam(String name) {
        if (!isTunnelParamBound(name)) {
            throw new XsltDynamicError("XTDE0700", "Required tunnel parameter not supplied: " + name);
        }
    }

    public static void enterFocusReset() {
        RULE_RANK_STACK.get().push(-1);
        PRECEDENCE_STACK.get().push(-1);
        MIN_PRECEDENCE_STACK.get().push(-1);
        DECLARATION_ID_STACK.get().push(-1);
        PRIORITY_STACK.get().push(Double.NEGATIVE_INFINITY);
    }

    public static void exitFocusReset() {
        if (!RULE_RANK_STACK.get().isEmpty()) {
            RULE_RANK_STACK.get().pop();
        }
        if (!PRECEDENCE_STACK.get().isEmpty()) {
            PRECEDENCE_STACK.get().pop();
        }
        if (!MIN_PRECEDENCE_STACK.get().isEmpty()) {
            MIN_PRECEDENCE_STACK.get().pop();
        }
        if (!DECLARATION_ID_STACK.get().isEmpty()) {
            DECLARATION_ID_STACK.get().pop();
        }
        if (!PRIORITY_STACK.get().isEmpty()) {
            PRIORITY_STACK.get().pop();
        }
    }

    public static void raiseNoCurrentTemplateRuleError() {
        throw new XsltDynamicError("XTDE0560", "xsl:next-match or xsl:apply-imports evaluated when the current template rule is null");
    }


    public static void passCapturedParam(String name, XmlSerializer capturedSerializer, String asTypeStr) {
        Sequence seq = null;
        if (asTypeStr != null && capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedSequence() != null) {
            seq = cs.getCapturedSequence();
        } else {
            String text = capturedSerializer.toString();
            if ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)) {
                seq = Sequence.empty();
            } else {
                passParamLiteral(name, text, asTypeStr);
                return;
            }
        }
        if (asTypeStr != null) {
            seq = validateAndCoerce(name, seq, asTypeStr, "XTTE0590");
        }
        PENDING_PARAMS_STACK.get().peek().put(name, seq);
    }

    public static void passCapturedTunnelParam(String name, XmlSerializer capturedSerializer, String asTypeStr) {
        Sequence seq = null;
        if (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedSequence() != null) {
            seq = cs.getCapturedSequence();
        } else {
            String text = capturedSerializer.toString();
            if ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)) {
                seq = Sequence.empty();
            } else {
                passTunnelParamLiteral(name, text, asTypeStr);
                return;
            }
        }
        if (asTypeStr != null) {
            seq = validateAndCoerce(name, seq, asTypeStr, "XTTE0590");
        }
        TUNNEL_STACK.get().peek().put(name, seq);
    }

    public static de.lyca.dagny.runtime.serializer.OutputProperties resolveCurrentOutputProperties() {
        XmlSerializer primary = PRIMARY_SERIALIZER.get();
        if (primary != null && primary.getProperties() != null) {
            return primary.getProperties();
        }
        de.lyca.dagny.compiler.xslt.model.Stylesheet ss = CURRENT_STYLESHEET.get();
        if (ss != null) {
            return ss.effectiveOutputProperties();
        }
        return de.lyca.dagny.runtime.serializer.OutputProperties.DEFAULT;
    }

    public static XmlSerializer createCaptureSerializer() {
        return createCaptureSerializer(false);
    }

    public static XmlSerializer createCaptureSerializer(boolean hasAsType) {
        return new CaptureSerializer(new java.io.StringWriter(), hasAsType);
    }

    private static final ThreadLocal<Sequence> LAST_CAPTURED_SEQUENCE = new ThreadLocal<>();

    public static String finishCaptureSerializer(XmlSerializer serializer) {
        if (serializer instanceof CaptureSerializer cs && cs.getCapturedSequence() != null) {
            LAST_CAPTURED_SEQUENCE.set(cs.getCapturedSequence());
        } else {
            LAST_CAPTURED_SEQUENCE.remove();
        }
        return serializer.toString();
    }

    public static void bindCapturedVariable(String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            if (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedSequence() != null) {
                Sequence seq = cs.getCapturedSequence();
                if (asTypeStr != null) {
                    seq = validateAndCoerce(name, seq, asTypeStr);
                }
                CURRENT_SCOPE.get().set(name, seq);
                GLOBAL_SCOPE.get().set(name, seq);
                int colon = name.indexOf(':');
                if (colon > 0) {
                    CURRENT_SCOPE.get().set(name.substring(colon + 1), seq);
                    GLOBAL_SCOPE.get().set(name.substring(colon + 1), seq);
                }
                return;
            }
            String text = capturedSerializer.toString();
            if ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)) {
                Sequence seq = Sequence.empty();
                CURRENT_SCOPE.get().set(name, seq);
                GLOBAL_SCOPE.get().set(name, seq);
                int colon = name.indexOf(':');
                if (colon > 0) {
                    CURRENT_SCOPE.get().set(name.substring(colon + 1), seq);
                    GLOBAL_SCOPE.get().set(name.substring(colon + 1), seq);
                }
                return;
            }
            if (asTypeStr == null && text != null) {
                try {
                    NodeStore ns = loadXmlFragment(text);
                    Sequence seq = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                    CURRENT_SCOPE.get().set(name, seq);
                    GLOBAL_SCOPE.get().set(name, seq);
                    int colon = name.indexOf(':');
                    if (colon > 0) {
                        CURRENT_SCOPE.get().set(name.substring(colon + 1), seq);
                        GLOBAL_SCOPE.get().set(name.substring(colon + 1), seq);
                    }
                    return;
                } catch (Exception ignored) {
                }
            }
            bindVariableLiteral(name, text, asTypeStr);
        } finally {
            finishEvaluatingVariable(name);
        }
    }

    public static void bindParam(NodeStore store, int contextNode, String name, String defaultSelect) {
        bindParam(store, contextNode, name, defaultSelect, null);
    }

    public static void bindParam(NodeStore store, int contextNode, String name, String defaultSelect, String asTypeStr) {
        VariableScope curr = CURRENT_SCOPE.get();
        String altKey = null;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                altKey = name.substring(name.indexOf('}') + 1);
            } else if (name.contains(":")) {
                altKey = name.substring(name.indexOf(':') + 1);
            }
        }
        if (curr.variables.containsKey(name)) {
            Sequence val = curr.variables.get(name);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
        } else if (altKey != null && curr.variables.containsKey(altKey)) {
            Sequence val = curr.variables.get(altKey);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
        } else {
            Sequence val = (defaultSelect != null && !defaultSelect.isEmpty())
                    ? evalSequence(store, contextNode, defaultSelect)
                    : (asTypeStr != null ? Sequence.empty() : StringValue.EMPTY);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
        }
    }

    public static void bindParamLiteral(String name, String text) {
        bindParamLiteral(name, text, null);
    }

    public static void bindParamLiteral(String name, String text, String asTypeStr) {
        VariableScope curr = CURRENT_SCOPE.get();
        if (curr.variables.containsKey(name)) {
            Sequence val = curr.variables.get(name);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
            return;
        }
        String altKey = null;
        if (name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                altKey = name.substring(name.indexOf('}') + 1);
            } else if (name.contains(":")) {
                altKey = name.substring(name.indexOf(':') + 1);
            }
        }
        if (altKey != null && curr.variables.containsKey(altKey)) {
            Sequence val = curr.variables.get(altKey);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
            return;
        }
        Sequence captured = LAST_CAPTURED_SEQUENCE.get();
        LAST_CAPTURED_SEQUENCE.remove();
        boolean allowsEmpty = isAllowsEmpty(asTypeStr, null);
        Sequence val;
        if (captured != null) {
            val = captured;
        } else if ((text == null || text.isEmpty()) && asTypeStr != null && allowsEmpty) {
            val = Sequence.empty();
        } else if (text != null && asTypeStr != null && asTypeStr.contains("text")) {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            b.startDocument();
            int textId = b.addRootText(text != null ? text : "");
            b.endDocument();
            FlatNodeStore ns = b.build();
            val = Sequence.of(NodeItem.of(ns, textId));
        } else if (text != null && asTypeStr != null && (asTypeStr.contains("anyURI") || asTypeStr.endsWith(":anyURI"))) {
            val = Sequence.of(AnyUriValue.of(text));
        } else if (text != null && asTypeStr != null && (asTypeStr.contains("element") || asTypeStr.contains("node") || asTypeStr.contains("document") || asTypeStr.contains("processing-instruction") || asTypeStr.contains("comment") || asTypeStr.contains("attribute") || asTypeStr.contains("namespace"))) {
            try {
                String trimmed = text.trim();
                if (trimmed.isEmpty()) {
                    if (asTypeStr.endsWith("*") || asTypeStr.endsWith("?")) {
                        val = Sequence.empty();
                    } else if (asTypeStr.contains("document")) {
                        NodeStore ns = loadXmlFragment("");
                        val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                    } else {
                        val = Sequence.empty();
                    }
                } else if (asTypeStr.contains("document")) {
                    NodeStore ns = loadXmlFragment(trimmed);
                    val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else {
                    String xml = "<_root_>" + trimmed + "</_root_>";
                    Stylesheet sheet = CURRENT_STYLESHEET.get();
                    de.lyca.dagny.runtime.loader.WhitespaceFilter filter = sheet != null ? sheet.createWhitespaceFilter() : null;
                    NodeStore ns = new de.lyca.dagny.runtime.loader.XmlTreeLoader().load(new java.io.StringReader(xml), filter);
                    int root = ns.getDocumentNode();
                    int syntheticElem = ns.getFirstChild(root);
                    java.util.List<NodeItem> items = new java.util.ArrayList<>();
                    for (int child = ns.getFirstChild(syntheticElem); child != NodeStore.NULL_NODE; child = ns.getNextSibling(child)) {
                        byte kind = ns.getNodeKind(child);
                        if (asTypeStr.contains("element") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT) {
                            items.add(NodeItem.of(createRootlessElementStore(ns, child), 0));
                        } else if (asTypeStr.contains("processing-instruction") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION) {
                            items.add(NodeItem.of(ns, child));
                        } else if (asTypeStr.contains("comment") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT) {
                            items.add(NodeItem.of(ns, child));
                        } else if (asTypeStr.contains("node")) {
                            items.add(NodeItem.of(ns, child));
                        }
                    }
                    if (!items.isEmpty()) {
                    if (asTypeStr.endsWith("*") || asTypeStr.endsWith("+") || items.size() > 1) {
                        val = Sequence.of(items.toArray(Item[]::new));
                    } else {
                        val = Sequence.of(items.get(0));
                    }
                } else if (asTypeStr.endsWith("*") || asTypeStr.endsWith("?")) {
                    val = Sequence.empty();
                } else {
                    val = Sequence.empty();
                }
                }
            } catch (Exception e) {
                val = StringValue.of(text);
            }
        } else if (text != null && (asTypeStr == null || asTypeStr.contains("node") || asTypeStr.contains("element")) && text.trim().startsWith("<")) {
            try {
                String trimmed = text.trim();
                NodeStore ns = loadXmlFragment(trimmed);
                if (asTypeStr != null && asTypeStr.contains("element")) {
                    int elem = ns.getFirstChild(ns.getDocumentNode());
                    while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                        elem = ns.getNextSibling(elem);
                    }
                    val = elem != -1 ? Sequence.of(NodeItem.of(createRootlessElementStore(ns, elem), 0)) : Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else {
                    val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                }
            } catch (Exception e) {
                val = StringValue.of(text);
            }

        } else if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            String bu = currentBaseUri();
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addText(text);
            }
            b.endDocument();
            val = Sequence.of(NodeItem.of(b.build(), 0));
        } else {
            val = (text == null || text.isEmpty()) && asTypeStr != null
                    ? Sequence.empty()
                    : StringValue.of(text);
        }
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        curr.set(name, val);
    }

    public static void pushTunnelParams() {
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        Map<String, Sequence> current = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        stack.push(new HashMap<>(current));
    }

    public static void popTunnelParams() {
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void passTunnelParam(NodeStore store, int contextNode, String name, String select) {
        passTunnelParam(store, contextNode, name, select, null);
    }

    public static void passTunnelParam(NodeStore store, int contextNode, String name, String select, String asTypeStr) {
        Sequence val = evalSequence(store, contextNode, select);
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
            if (name != null) {
                if (name.startsWith("Q{") && name.contains("}")) {
                    stack.peek().putIfAbsent(name.substring(name.indexOf('}') + 1), val);
                } else if (name.contains(":")) {
                    stack.peek().putIfAbsent(name.substring(name.indexOf(':') + 1), val);
                }
            }
        }
    }

    public static void passTunnelParamLiteral(String name, String text) {
        passTunnelParamLiteral(name, text, null);
    }

    public static void passTunnelParamLiteral(String name, String text, String asTypeStr) {
        Sequence val;
        if ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)) {
            val = Sequence.empty();
        } else if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            String bu = currentBaseUri();
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addText(text);
            }
            b.endDocument();
            val = Sequence.of(NodeItem.of(b.build(), 0));
        } else {
            val = StringValue.of(text != null ? text : "");
        }
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void bindTunnelParam(NodeStore store, int contextNode, String name, String defaultSelect) {
        bindTunnelParam(store, contextNode, name, defaultSelect, null);
    }

    public static void bindTunnelParam(NodeStore store, int contextNode, String name, String defaultSelect, String asTypeStr) {
        VariableScope curr = CURRENT_SCOPE.get();
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        Map<String, Sequence> active = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        Sequence val = active.get(name);
        if (val == null && name != null) {
            if (name.startsWith("Q{") && name.contains("}")) {
                val = active.get(name.substring(name.indexOf('}') + 1));
            } else if (name.contains(":")) {
                val = active.get(name.substring(name.indexOf(':') + 1));
            }
        }
        if (val != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
        } else {
            Sequence defVal = (defaultSelect != null && !defaultSelect.isEmpty())
                    ? evalSequence(store, contextNode, defaultSelect)
                    : (asTypeStr != null ? Sequence.empty() : StringValue.EMPTY);
            defVal = validateAndCoerce(name, defVal, asTypeStr, "XTTE0590");
            curr.set(name, defVal);
        }
    }

    public static void bindTunnelParamLiteral(String name, String text) {
        bindTunnelParamLiteral(name, text, null);
    }

    public static void bindTunnelParamLiteral(String name, String text, String asTypeStr) {
        VariableScope curr = CURRENT_SCOPE.get();
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        Map<String, Sequence> active = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        Sequence val = active.get(name);
        Sequence captured = LAST_CAPTURED_SEQUENCE.get();
        LAST_CAPTURED_SEQUENCE.remove();
        if (val != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            curr.set(name, val);
        } else {
            Sequence defVal = captured != null ? captured
                    : ((text == null || text.isEmpty()) && asTypeStr != null && isAllowsEmpty(asTypeStr, null)
                            ? Sequence.empty()
                            : StringValue.of(text != null ? text : ""));
            defVal = validateAndCoerce(name, defVal, asTypeStr, "XTTE0590");
            curr.set(name, defVal);
        }
    }

    public static void bindVariable(NodeStore store, int contextNode, String name, String select) {
        bindVariable(getController(), store, contextNode, name, select, null);
    }

    public static void bindVariable(NodeStore store, int contextNode, String name, String select, String asTypeStr) {
        bindVariable(getController(), store, contextNode, name, select, asTypeStr);
    }

    public static void bindVariable(Controller controller, NodeStore store, int contextNode, String name, String select) {
        bindVariable(controller, store, contextNode, name, select, null);
    }

    public static void bindVariable(Controller controller, NodeStore store, int contextNode, String name, String select, String asTypeStr) {
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get() && CURRENT_SCOPE.get().get(name) != null) {
            return;
        }
        boolean isGlobal = CURRENT_SCOPE.get() == GLOBAL_SCOPE.get();
        if (isGlobal) {
            startEvaluatingVariable(name);
        }
        Sequence val;
        try {
            val = (select != null && !select.isEmpty())
                    ? evalSequence(store, contextNode, select)
                    : (asTypeStr != null ? Sequence.empty() : StringValue.EMPTY);
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        } catch (XsltDynamicError e) {
            ErrorSequence errSeq = new ErrorSequence(name, e);
            CURRENT_SCOPE.get().set(name, errSeq);
            if (controller != null) {
                controller.bindVariable(name, errSeq);
            }
            return;
        } finally {
            if (isGlobal) {
                finishEvaluatingVariable(name);
            }
        }
        CURRENT_SCOPE.get().set(name, val);
        if (controller != null) {
            controller.bindVariable(name, val);
        }
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get()) {
            int colon = name.indexOf(':');
            if (colon > 0) {
                CURRENT_SCOPE.get().set(name.substring(colon + 1), val);
                if (controller != null) {
                    controller.bindVariable(name.substring(colon + 1), val);
                }
            }
        }
    }

    public static void bindVariableLiteral(String name, String text) {
        bindVariableLiteral(getController(), name, text, null);
    }

    public static void bindVariableLiteral(String name, String text, String asTypeStr) {
        bindVariableLiteral(getController(), name, text, asTypeStr);
    }

    public static void bindVariableLiteral(Controller controller, String name, String text) {
        bindVariableLiteral(controller, name, text, null);
    }

    public static void bindVariableLiteral(Controller controller, String name, String text, String asTypeStr) {
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get() && CURRENT_SCOPE.get().get(name) != null) {
            return;
        }
        Sequence captured = LAST_CAPTURED_SEQUENCE.get();
        LAST_CAPTURED_SEQUENCE.remove();
        Sequence val;
        boolean allowsEmpty = isAllowsEmpty(asTypeStr, null);
        if (captured != null) {
            val = captured;
        } else if ((text == null || text.isEmpty()) && asTypeStr != null && allowsEmpty) {
            val = Sequence.empty();
        } else if (text != null && asTypeStr != null && asTypeStr.contains("text")) {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            b.startDocument();
            int textId = b.addRootText(text != null ? text : "");
            b.endDocument();
            FlatNodeStore ns = b.build();
            val = Sequence.of(NodeItem.of(ns, textId));
        } else if (text != null && asTypeStr != null && (asTypeStr.contains("anyURI") || asTypeStr.endsWith(":anyURI"))) {
            val = Sequence.of(AnyUriValue.of(text));
        } else if (text != null && asTypeStr != null && (asTypeStr.contains("element") || asTypeStr.contains("node") || asTypeStr.contains("document") || asTypeStr.contains("processing-instruction") || asTypeStr.contains("comment") || asTypeStr.contains("attribute") || asTypeStr.contains("namespace"))) {
            try {
                String trimmed = text.trim();
                if (trimmed.isEmpty()) {
                    if (asTypeStr.endsWith("*") || asTypeStr.endsWith("?")) {
                        val = Sequence.empty();
                    } else if (asTypeStr.contains("document")) {
                        NodeStore ns = loadXmlFragment("");
                        val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                    } else {
                        val = Sequence.empty();
                    }
                } else if (asTypeStr.contains("document")) {
                    NodeStore ns = loadXmlFragment(trimmed);
                    val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else {
                    String xml = "<_root_>" + trimmed + "</_root_>";
                    Stylesheet sheet = CURRENT_STYLESHEET.get();
                    de.lyca.dagny.runtime.loader.WhitespaceFilter filter = sheet != null ? sheet.createWhitespaceFilter() : null;
                    NodeStore ns = new de.lyca.dagny.runtime.loader.XmlTreeLoader().load(new java.io.StringReader(xml), filter);
                    int root = ns.getDocumentNode();
                    int syntheticElem = ns.getFirstChild(root);
                    java.util.List<NodeItem> items = new java.util.ArrayList<>();
                    for (int child = ns.getFirstChild(syntheticElem); child != NodeStore.NULL_NODE; child = ns.getNextSibling(child)) {
                        byte kind = ns.getNodeKind(child);
                        if (asTypeStr.contains("element") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT) {
                            items.add(NodeItem.of(createRootlessElementStore(ns, child), 0));
                        } else if (asTypeStr.contains("processing-instruction") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION) {
                            items.add(NodeItem.of(ns, child));
                        } else if (asTypeStr.contains("comment") && kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT) {
                            items.add(NodeItem.of(ns, child));
                        } else if (asTypeStr.contains("node")) {
                            items.add(NodeItem.of(ns, child));
                        }
                    }
                    if (!items.isEmpty()) {
                    if (asTypeStr.endsWith("*") || asTypeStr.endsWith("+") || items.size() > 1) {
                        val = Sequence.of(items.toArray(Item[]::new));
                    } else {
                        val = Sequence.of(items.get(0));
                    }
                } else if (asTypeStr.endsWith("*") || asTypeStr.endsWith("?")) {
                    val = Sequence.empty();
                } else {
                    val = Sequence.empty();
                }
                }
            } catch (Exception e) {
                val = StringValue.of(text);
            }
        } else if (text != null && text.trim().startsWith("<") && text.trim().endsWith(">")) {
            try {
                String trimmed = text.trim();
                NodeStore ns = loadXmlFragment(trimmed);
                if (asTypeStr == null || asTypeStr.contains("document") || asTypeStr.contains("node") || asTypeStr.contains("item")) {
                    val = Sequence.of(NodeItem.of(ns, ns.getDocumentNode()));
                } else if (asTypeStr.contains("element")) {
                    int root = ns.getDocumentNode();
                    int child = ns.getFirstChild(root);
                    List<Item> elements = new ArrayList<>();
                    while (child != NodeStore.NULL_NODE) {
                        if (ns.getNodeKind(child) == NodeKind.ELEMENT) {
                            elements.add(NodeItem.of(ns, child));
                        }
                        child = ns.getNextSibling(child);
                    }
                    if (!elements.isEmpty()) {
                        val = Sequence.of(elements.toArray(Item[]::new));
                    } else {
                        val = Sequence.of(NodeItem.of(ns, root));
                    }
                } else {
                    String strVal = ns.getStringValue(ns.getDocumentNode());
                    val = StringValue.of(strVal);
                }
            } catch (Exception e) {
                val = StringValue.of(text);
            }
        } else if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            String bu = currentBaseUri();
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addRootText(text);
            }
            b.endDocument();
            val = Sequence.of(NodeItem.of(b.build(), 0));
        } else {
            val = StringValue.of(text);
        }
        val = validateAndCoerce(name, val, asTypeStr);
        CURRENT_SCOPE.get().set(name, val);
        if (controller != null) {
            controller.bindVariable(name, val);
        }
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get()) {
            int colon = name.indexOf(':');
            if (colon > 0) {
                CURRENT_SCOPE.get().set(name.substring(colon + 1), val);
                if (controller != null) {
                    controller.bindVariable(name.substring(colon + 1), val);
                }
            }
        }
    }

    public static void bindVariableValue(String name, Sequence val, String asTypeStr) {
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get() && CURRENT_SCOPE.get().get(name) != null) {
            return;
        }
        val = validateAndCoerce(name, val, asTypeStr, "XTTE0570");
        CURRENT_SCOPE.get().set(name, val);
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get()) {
            int colon = name.indexOf(':');
            if (colon > 0) {
                CURRENT_SCOPE.get().set(name.substring(colon + 1), val);
            }
        }
    }

    public static Sequence evalSequence(NodeStore store, int contextNode, String expr) {


        if (expr == null || expr.isEmpty()) return Sequence.empty();
        XPathNode ast = getCompiledXPath(expr);
        return XPathEvaluator.eval(ast, store, contextNode, currentVariables());
    }

    public static Map<String, Sequence> currentVariables() {
        return CURRENT_SCOPE.get().asMap();
    }

    private static Sequence coerceFunctionSequence(Sequence val, SequenceType asType, String desc, boolean isReturn) {
        if (asType == null || !(asType.itemType() instanceof TypedFunctionTest tft)) {
            return val;
        }
        if (val == null || val.isEmpty()) {
            if (asType.occurrence() == Occurrence.ZERO_OR_ONE || asType.occurrence() == Occurrence.ZERO_OR_MORE) {
                return val;
            }
            throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " is empty sequence, expected " + asType);
        }
        if (asType.occurrence() == Occurrence.EXACTLY_ONE || asType.occurrence() == Occurrence.ZERO_OR_ONE) {
            if (val.size() > 1) {
                throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " has " + val.size() + " items, expected at most one");
            }
        }
        List<Item> coercedItems = new ArrayList<>();
        SequenceIterator it = val.iterate();
        while (it.hasNext()) {
            Item itm = it.next();
            if (!(itm instanceof FunctionItem fn)) {
                throw new XsltTypeError("XPTY0004", (isReturn ? "Result of " : "Argument for ") + desc + " item " + itm + " is not a function item");
            }
            if (fn.arity() != -1 && fn.arity() != tft.paramTypes().size()) {
                throw new XsltTypeError("XPTY0004", "Function arity " + fn.arity() + " does not match expected arity " + tft.paramTypes().size());
            }

            FunctionItem coercedFn = new FunctionItem() {
                @Override
                public int arity() {
                    return tft.paramTypes().size();
                }

                @Override
                public QNameValue functionName() {
                    return fn.functionName();
                }

                @Override
                public List<SequenceType> parameterTypes() {
                    return tft.paramTypes();
                }

                @Override
                public SequenceType returnType() {
                    return tft.returnType();
                }

                @Override
                public Sequence invoke(List<Sequence> args) {
                    List<Sequence> fnArgs = new ArrayList<>();
                    List<SequenceType> expectedArgTypes = (fn.parameterTypes() != null && fn.parameterTypes().size() == tft.paramTypes().size())
                            ? fn.parameterTypes()
                            : tft.paramTypes();

                    for (int i = 0; i < args.size(); i++) {
                        Sequence a = args.get(i);
                        if (i < tft.paramTypes().size()) {
                            SequenceType wrapperType = tft.paramTypes().get(i);
                            if (wrapperType != null && !wrapperType.matches(a)) {
                                Sequence coercedArg = coerceToType(a, wrapperType.toString());
                                if (!wrapperType.matches(coercedArg)) {
                                    throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to wrapper type " + wrapperType);
                                }
                                a = coercedArg;
                            }
                        }
                        if (i < expectedArgTypes.size()) {
                            SequenceType fnType = expectedArgTypes.get(i);
                            if (fnType != null && !fnType.matches(a)) {
                                Sequence coercedArg = coerceToType(a, fnType.toString());
                                if (!fnType.matches(coercedArg)) {
                                    throw new XsltTypeError("XPTY0004", "Argument " + (i + 1) + " (" + a + ") cannot be converted to function parameter type " + fnType);
                                }
                                a = coercedArg;
                            }
                        }
                        fnArgs.add(a);
                    }

                    Sequence res = fn.invoke(fnArgs);

                    if (tft.returnType() != null && !tft.returnType().matches(res)) {
                        Sequence coercedRes = coerceToType(res, tft.returnType().toString());
                        if (!tft.returnType().matches(coercedRes)) {
                            throw new XsltTypeError("XPTY0004", "Return value (" + res + ") cannot be converted to " + tft.returnType());
                        }
                        res = coercedRes;
                    }
                    return res;
                }
            };
            coercedItems.add(coercedFn);
        }
        return Sequence.of(coercedItems.toArray(Item[]::new));
    }
    public static Sequence validateAndCoerceFunctionParam(String desc, Sequence val, SequenceType asType) {
        if (asType == null) {
            return val;
        }
        boolean allowsEmpty = asType.allowsEmpty() || isAllowsEmpty(asType.toString(), asType);
        if (val == null || val.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("with-param") ? "XTTE0590" : "XTTE0790";
            throw new XsltTypeError(code,
                    "Argument for " + desc + " () does not match declared type " + asType);
        }
        if (asType.itemType() instanceof TypedFunctionTest) {
            return coerceFunctionSequence(val, asType, desc, false);
        }
        if (asType.matches(val)) {
            return val;
        }
        Sequence coerced = coerceToType(val, asType.toString());
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("with-param") ? "XTTE0590" : "XTTE0790";
            throw new XsltTypeError(code,
                    "Argument for " + desc + " () does not match declared type " + asType);
        }

        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new XsltTypeError("XPTY0004", "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
            }
            String code = desc.startsWith("with-param") ? "XTTE0590" : "XTTE0790";
            throw new XsltTypeError(code,
                    "Argument for " + desc + " (" + val + ") does not match declared type " + asType);
        }
        return coerced;
    }

    public static Sequence validateAndCoerceFunctionReturn(String desc, Sequence val, SequenceType asType) {
        if (asType == null) {
            return val;
        }
        boolean allowsEmpty = asType.allowsEmpty() || isAllowsEmpty(asType.toString(), asType);
        if (val == null || val.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("xsl:evaluate") ? "XPTY0004" : "XTTE0780";
            throw new XsltTypeError(code,
                    "Result of " + desc + " () does not match declared return type " + asType);
        }
        if (asType.itemType() instanceof TypedFunctionTest) {
            return coerceFunctionSequence(val, asType, desc, true);
        }
        if (asType.matches(val)) {
            return val;
        }
        Sequence coerced = coerceToType(val, asType.toString());
        if (coerced.isEmpty()) {
            if (allowsEmpty) {
                return Sequence.empty();
            }
            String code = desc.startsWith("xsl:evaluate") ? "XPTY0004" : "XTTE0780";
            throw new XsltTypeError(code,
                    "Result of " + desc + " () does not match declared return type " + asType);
        }
        if (!asType.matches(coerced)) {
            if (asType.itemType() instanceof FunctionTest || (val != null && !val.isEmpty() && val.head() instanceof FunctionItem)) {
                throw new XsltTypeError("XPTY0004", "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
            }
            String code = desc.startsWith("xsl:evaluate") ? "XPTY0004" : "XTTE0780";
            throw new XsltTypeError(code,
                    "Result of " + desc + " (" + val + ") does not match declared return type " + asType);
        }
        return coerced;
    }

    public record FunctionCacheKey(String name, int arity, List<List<Item>> args) {}
    private static final ThreadLocal<Map<FunctionCacheKey, Sequence>> FUNCTION_CACHE =
            ThreadLocal.withInitial(HashMap::new);

    public static NodeItem createSyntheticTextNode(String text) {
        if (text == null || text.isEmpty()) return null;
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder();
        builder.startDocument();
        int id = builder.addText(text);
        builder.endDocument();
        NodeStore ns = builder.build();
        return NodeItem.of(ns, id);
    }

    public static Sequence executeFunction(NodeStore store, int contextNode, String name, List<Sequence> args) {
        int arity = args != null ? args.size() : 0;
        FunctionDefinition func = getFunction(name, arity);
        if (func == null && name.contains(":")) {
            func = getFunction(name.substring(name.indexOf(':') + 1), arity);
        }
        if (func == null) {
            throw new IllegalArgumentException("Function not found: " + name + "#" + arity);
        }
        if ("abstract".equals(func.visibility())) {
            throw new XsltDynamicError("XTDE3052", "Cannot invoke abstract function: " + name + "#" + arity);
        }
        FunctionCacheKey cacheKey = null;
        if (func.cached()) {
            List<List<Item>> argItems = new ArrayList<>();
            if (args != null) {
                for (Sequence arg : args) {
                    List<Item> items = new ArrayList<>(arg.size());
                    for (int j = 0; j < arg.size(); j++) {
                        items.add(arg.itemAt(j));
                    }
                    argItems.add(items);
                }
            }
            cacheKey = new FunctionCacheKey(func.name(), arity, argItems);
            Sequence cached = FUNCTION_CACHE.get().get(cacheKey);
            if (cached != null) {
                return cached;
            }
        }
        if (Boolean.TRUE.equals(DYNAMIC_EVALUATION.get())) {
            boolean allowed = "public".equals(func.declaredVisibility()) || "final".equals(func.declaredVisibility());
            if (!allowed) {
                throw new XsltDynamicError("XTDE3160", "Function cannot be called from xsl:evaluate because its visibility is not explicitly public or final: " + name);
            }
        }

        VariableScope prevScope = CURRENT_SCOPE.get();
        CURRENT_SCOPE.set(new VariableScope(GLOBAL_SCOPE.get()));
        pushTunnelParams();
        pushMode("#default");
        TUNNEL_STACK.get().peek().clear();
        try {
            for (int i = 0; i < func.params().size(); i++) {
                ParamInstruction param = func.params().get(i);
                Sequence val = (args != null && i < args.size()) ? args.get(i) : Sequence.empty();
                if (param.asType() != null) {
                    val = validateAndCoerceFunctionParam("function " + name + " parameter $" + param.name(), val, param.asType());
                }
                CURRENT_SCOPE.get().set(param.name(), val);
                int colon = param.name().indexOf(':');
                if (colon > 0) {
                    CURRENT_SCOPE.get().set(param.name().substring(colon + 1), val);
                }
            }

            List<Item> resultItems = new ArrayList<>();
            MERGE_STACK.get().push(MergeGroup.ABSENT);
            try {
                enterTemporaryOutputState();
                try {
                    evaluateFunctionInstructions(store, -1, func.body(), resultItems);
                } finally {
                    exitTemporaryOutputState();
                }
            } finally {
                if (!MERGE_STACK.get().isEmpty()) {
                    MERGE_STACK.get().pop();
                }
            }

            List<Item> mergedItems = new ArrayList<>();
            StringBuilder pendingText = null;
            for (Item itm : resultItems) {
                if (itm instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT) {
                    if (pendingText == null) pendingText = new StringBuilder();
                    pendingText.append(ni.stringValue());
                } else {
                    if (pendingText != null) {
                        if (!pendingText.isEmpty()) {
                            NodeItem mergedNode = createSyntheticTextNode(pendingText.toString());
                            if (mergedNode != null) mergedItems.add(mergedNode);
                            else mergedItems.add(StringValue.of(""));
                        } else {
                            mergedItems.add(StringValue.of(""));
                        }
                        pendingText = null;
                    }
                    mergedItems.add(itm);
                }
            }
            if (pendingText != null) {
                if (!pendingText.isEmpty()) {
                    NodeItem mergedNode = createSyntheticTextNode(pendingText.toString());
                    if (mergedNode != null) mergedItems.add(mergedNode);
                    else mergedItems.add(StringValue.of(""));
                } else {
                    mergedItems.add(StringValue.of(""));
                }
            }

            Sequence result = Sequence.of(mergedItems.toArray(Item[]::new));
            SequenceType returnType = func.asSequenceType();
            if (returnType == null && func.asType() != null && !func.asType().isBlank()) {
                returnType = SEQUENCE_TYPE_CACHE.computeIfAbsent(func.asType().trim(), SequenceTypeParser::parse);
            }
            if (returnType != null) {
                result = validateAndCoerceFunctionReturn("function " + name, result, returnType);
            }
            if (cacheKey != null) {
                FUNCTION_CACHE.get().put(cacheKey, result);
            }
            return result;
        } finally {
            popMode();
            popTunnelParams();
            CURRENT_SCOPE.set(prevScope);
        }
    }

        private static final Map<Integer, List<XsltInstruction>> WITH_PARAM_BODIES = new ConcurrentHashMap<>();

    public static void registerWithParamBody(int id, List<XsltInstruction> body) {
        WITH_PARAM_BODIES.put(id, body);
    }

    public static void passParamBody(NodeStore store, int contextNode, String name, int id, String asTypeStr) {
        List<XsltInstruction> body = WITH_PARAM_BODIES.get(id);
        Sequence val = Sequence.empty();
        if (body != null) {
            List<Item> items = new ArrayList<>();
            enterTemporaryOutputState();
            try {
                evaluateFunctionInstructions(store, contextNode, body, items);
            } finally {
                exitTemporaryOutputState();
            }
            val = Sequence.of(items.toArray(Item[]::new));
        }
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        PENDING_PARAMS_STACK.get().peek().put(name, val);
    }

    public static void passTunnelParamBody(NodeStore store, int contextNode, String name, int id, String asTypeStr) {
        List<XsltInstruction> body = WITH_PARAM_BODIES.get(id);
        Sequence val = Sequence.empty();
        if (body != null) {
            List<Item> items = new ArrayList<>();
            enterTemporaryOutputState();
            try {
                evaluateFunctionInstructions(store, contextNode, body, items);
            } finally {
                exitTemporaryOutputState();
            }
            val = Sequence.of(items.toArray(Item[]::new));
        }
        if (asTypeStr != null) {
            val = validateAndCoerce(name, val, asTypeStr, "XTTE0590");
        }
        TUNNEL_STACK.get().peek().put(name, val);
    }

    private static final Map<Integer, MapInstruction> MAP_INSTRUCTIONS = new ConcurrentHashMap<>();

    private static final Map<Integer, MapEntryInstruction> MAP_ENTRY_INSTRUCTIONS = new ConcurrentHashMap<>();

    public static void registerMapEntryInstruction(int id, MapEntryInstruction inst) {
        MAP_ENTRY_INSTRUCTIONS.put(id, inst);
    }

    public static MapItem evaluateMapEntryInstruction(NodeStore store, int contextNode, MapEntryInstruction entry) {
        MapItem.Builder builder = MapItem.builder();
        collectMapEntries(store, contextNode, List.of(entry), builder);
        return builder.build();
    }

    public static String serializeJson(Item item) {
        return serializeJson(item, false);
    }

    public static String serializeJson(Item item, boolean allowDuplicateNames) {
        if (item instanceof MapItem map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            Set<String> seenKeys = new HashSet<>();
            for (var entry : map.asMap().entrySet()) {
                String keyStr = entry.getKey().stringValue();
                if (!allowDuplicateNames && !seenKeys.add(keyStr)) {
                    throw new XsltDynamicError("SERE0022", "Duplicate key in JSON map serialization: " + keyStr);
                }
                if (!first) sb.append(",");
                first = false;
                sb.append('"').append(escapeJson(keyStr)).append('"').append(":");
                Sequence val = entry.getValue();
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    sb.append(serializeJsonItem(val.head(), allowDuplicateNames));
                } else {
                    sb.append("[");
                    SequenceIterator itSeq = val.iterate();
                    boolean firstItem = true;
                    while (itSeq.hasNext()) {
                        if (!firstItem) sb.append(",");
                        firstItem = false;
                        sb.append(serializeJsonItem(itSeq.next(), allowDuplicateNames));
                    }
                    sb.append("]");
                }
            }
            sb.append("}");
            return sb.toString();
        } else if (item instanceof ArrayItem arr) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 1; i <= arr.arrayLength(); i++) {
                if (i > 1) sb.append(",");
                Sequence val = arr.get(i);
                if (val == null || val.isEmpty()) {
                    sb.append("null");
                } else if (val.size() == 1) {
                    sb.append(serializeJsonItem(val.head(), allowDuplicateNames));
                } else {
                    sb.append("[");
                    SequenceIterator itSeq = val.iterate();
                    boolean firstItem = true;
                    while (itSeq.hasNext()) {
                        if (!firstItem) sb.append(",");
                        firstItem = false;
                        sb.append(serializeJsonItem(itSeq.next(), allowDuplicateNames));
                    }
                    sb.append("]");
                }
            }
            sb.append("]");
            return sb.toString();
        } else {
            return serializeJsonItem(item, allowDuplicateNames);
        }
    }

    private static String serializeJsonItem(Item it, boolean allowDuplicateNames) {
        if (it == null) return "null";
        if (it instanceof MapItem m) return serializeJson(m, allowDuplicateNames);
        if (it instanceof ArrayItem a) return serializeJson(a, allowDuplicateNames);
        if (it instanceof BooleanValue bv) return bv.asBoolean() ? "true" : "false";
        if (it instanceof IntegerItem iv) return iv.stringValue();
        if (it instanceof DoubleValue dv) return dv.stringValue();
        if (it instanceof DecimalValue dec) return dec.stringValue();
        if (it instanceof FloatValue fv) return fv.stringValue();
        return '"' + escapeJson(it.stringValue()) + '"';
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\b') sb.append("\\b");
            else if (c == '\f') sb.append("\\f");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else if (c < 0x20) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static void emitMapEntry(NodeStore store, int contextNode, int id, XmlSerializer serializer) {
        MapEntryInstruction entry = MAP_ENTRY_INSTRUCTIONS.get(id);
        if (entry == null) return;
        MapItem mapItem = evaluateMapEntryInstruction(store, contextNode, entry);
        recordTemplateItem(mapItem);
        if (serializer instanceof CaptureSerializer cs) {
            cs.recordItem(mapItem);
        } else if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                   "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
            serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
        } else {
            throw new XsltDynamicError("XTDE0450", "Cannot output a map item in an element or document sequence constructor");
        }
    }

    public static void registerMapInstruction(int id, MapInstruction inst) {
        MAP_INSTRUCTIONS.put(id, inst);
    }

    public static void emitMap(NodeStore store, int contextNode, int id, XmlSerializer serializer) {
        MapInstruction mapInst = MAP_INSTRUCTIONS.get(id);
        if (mapInst == null) return;
        MapItem mapItem = evaluateMapInstruction(store, contextNode, mapInst);
        recordTemplateItem(mapItem);
        if (serializer instanceof RecordingXmlSerializer rxs) {
            rxs.recordItem(mapItem);
        } else if (serializer instanceof CaptureSerializer cs) {
            cs.recordItem(mapItem);
        } else if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                   "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
            serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
        } else {
            throw new XsltDynamicError("XTDE0450", "Cannot output a map item in an element or document sequence constructor");
        }
    }

    public static MapItem evaluateMapInstruction(NodeStore store, int contextNode, MapInstruction mapInst) {
        MapItem.Builder builder = MapItem.builder();
        if (mapInst.children() != null) {
            collectMapEntries(store, contextNode, mapInst.children(), builder);
        }
        return builder.build();
    }

    private static void collectMapEntries(
            NodeStore store,
            int contextNode,
            List<XsltInstruction> instructions,
            MapItem.Builder builder
    ) {
        if (instructions == null) return;
        for (XsltInstruction child : instructions) {
            if (child instanceof MapEntryInstruction entry) {
                Sequence keySeq = entry.keyAst() != null
                        ? XPathEvaluator.eval(entry.keyAst(), store, contextNode, currentVariables())
                        : (entry.key() != null ? evalSequence(store, contextNode, entry.key()) : Sequence.empty());
                if (keySeq == null || keySeq.isEmpty()) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be empty in xsl:map-entry");
                }
                if (keySeq.size() > 1) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot contain multiple items in xsl:map-entry");
                }
                if (keySeq.head() instanceof FunctionItem) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be a function item in xsl:map-entry");
                }
                Sequence atomKey = XdmCoercion.atomize(keySeq);
                if (atomKey.size() != 1) {
                    throw new XsltTypeError("XPTY0004", "Map key must atomize to a single atomic value in xsl:map-entry");
                }
                Item keyItem = atomKey.head();
                if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
                    throw new XsltTypeError("XPTY0004", "Map key cannot be a function or non-atomic item in xsl:map-entry");
                }
                MapItem.ItemKey ik = new MapItem.ItemKey(keyItem);
                if (builder.containsKey(ik)) {
                    throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + keyItem);
                }
                Sequence valSeq;
                if (entry.selectAst() != null) {
                    valSeq = XPathEvaluator.eval(entry.selectAst(), store, contextNode, currentVariables());
                } else if (entry.select() != null) {
                    valSeq = evalSequence(store, contextNode, entry.select());
                } else if (entry.children() != null && !entry.children().isEmpty()) {
                    List<Item> valItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, entry.children(), valItems);
                    valSeq = Sequence.of(valItems.toArray(Item[]::new));
                } else {
                    valSeq = Sequence.empty();
                }
                builder.put(ik, valSeq);
            } else if (child instanceof ForEachInstruction fe) {
                Sequence seq;
                if (fe.selectAst() != null) {
                    seq = XPathEvaluator.eval(fe.selectAst(), store, contextNode, currentVariables());
                } else if (fe.select() != null) {
                    seq = evalSequence(store, contextNode, fe.select());
                } else {
                    seq = Sequence.empty();
                }
                int count = seq.size();
                for (int j = 0; j < count; j++) {
                    Item item = seq.itemAt(j);
                    NodeStore currStore = store;
                    int currNode = contextNode;
                    if (item instanceof NodeItem ni) {
                        currStore = ni.nodeStore();
                        currNode = ni.nodeId();
                    } else if (item != null) {
                        currNode = registerSyntheticItem(item);
                    }
                    pushIteration(j + 1, count);
                    pushScope();
                    try {
                        collectMapEntries(currStore, currNode, fe.body(), builder);
                    } finally {
                        popScope();
                        popIteration();
                    }
                }
            } else if (child instanceof IfInstruction ifInst) {
                if (evalEffectiveBooleanValue(store, contextNode, ifInst.test())) {
                    collectMapEntries(store, contextNode, ifInst.body(), builder);
                }
            } else if (child instanceof ChooseInstruction choose) {
                boolean matched = false;
                for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                    if (evalEffectiveBooleanValue(store, contextNode, wc.test())) {
                        collectMapEntries(store, contextNode, wc.body(), builder);
                        matched = true;
                        break;
                    }
                }
                if (!matched && choose.otherwise() != null && !choose.otherwise().isEmpty()) {
                    collectMapEntries(store, contextNode, choose.otherwise(), builder);
                }
            } else if (child instanceof MapInstruction nestedMap) {
                MapItem nested = evaluateMapInstruction(store, contextNode, nestedMap);
                for (var e : nested.getEntries().entrySet()) {
                    if (builder.containsKey(e.getKey())) {
                        throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + e.getKey().item());
                    }
                    builder.put(e.getKey(), e.getValue());
                }
            } else if (child instanceof SequenceInstruction seq) {
                Sequence s = seq.selectAst() != null
                        ? XPathEvaluator.eval(seq.selectAst(), store, contextNode, currentVariables())
                        : (seq.select() != null ? evalSequence(store, contextNode, seq.select()) : Sequence.empty());
                SequenceIterator it = s.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof MapItem m) {
                        for (var e : m.getEntries().entrySet()) {
                            if (builder.containsKey(e.getKey())) {
                                throw new XsltDynamicError("XTDE3365", "Duplicate key in xsl:map: " + e.getKey().item());
                            }
                            builder.put(e.getKey(), e.getValue());
                        }
                    } else {
                        throw new XsltTypeError("XTTE3375", "Item in xsl:map sequence constructor is not a map: " + item);
                    }
                }
            } else if (child instanceof VariableInstruction var) {
                bindVariable(store, contextNode, var.name(), var.select(), var.asType() != null ? var.asType().toString() : null);
            } else if (child instanceof LiteralText lt) {
                if (!lt.text().isBlank()) {
                    throw new XsltTypeError("XTTE3375", "Text in xsl:map sequence constructor is not allowed: " + lt.text());
                }
            } else {
                throw new XsltTypeError("XTTE3375", "Instruction in xsl:map sequence constructor is not a map: " + child);
            }
        }
    }

    private static void evaluateFunctionInstructions(
            NodeStore store,
            int contextNode,
            List<XsltInstruction> instructions,
            List<Item> resultItems
    ) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof ParamInstruction param) {
                if (param.tunnel()) {
                    if (param.select() != null) {
                        bindTunnelParam(store, contextNode, param.name(), param.select(), param.asType() != null ? param.asType().toString() : null);
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        bindTunnelParamLiteral(param.name(), sb.toString(), param.asType() != null ? param.asType().toString() : null);
                    }
                } else {
                    if (param.select() != null) {
                        bindParam(store, contextNode, param.name(), param.select(), param.asType() != null ? param.asType().toString() : null);
                    } else {
                        StringBuilder sb = new StringBuilder();
                        for (XsltInstruction child : param.body()) {
                            if (child instanceof LiteralText lt) sb.append(lt.text());
                            else if (child instanceof TextInstruction ti) sb.append(ti.text());
                        }
                        bindParamLiteral(param.name(), sb.toString(), param.asType() != null ? param.asType().toString() : null);
                    }
                }
            } else if (inst instanceof CallTemplateInstruction call) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet ss = CURRENT_STYLESHEET.get();
                de.lyca.dagny.compiler.xslt.model.TemplateRule target = null;
                if (ss != null) {
                    for (de.lyca.dagny.compiler.xslt.model.TemplateRule tr : ss.templates()) {
                        if (call.name().equals(tr.name())) {
                            if (target == null || tr.importPrecedence() > target.importPrecedence()) {
                                target = tr;
                            }
                        }
                    }
                }
                if (target != null) {
                    List<WithParamInstruction> nonTunnel = call.withParams() != null
                            ? call.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                            : List.of();
                    List<WithParamInstruction> tunnel = call.withParams() != null
                            ? call.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                            : List.of();

                    if (!nonTunnel.isEmpty()) {
                        pushPendingParams();
                        for (WithParamInstruction wp : nonTunnel) {
                            if (wp.select() != null) {
                                passParam(store, contextNode, wp.name(), wp.select(), wp.asType() != null ? wp.asType().toString() : null);
                            } else {
                                List<Item> pItems = new ArrayList<>();
                                evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                                passParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                            }
                        }
                    }

                    if (!tunnel.isEmpty()) {
                        pushTunnelParams();
                        for (WithParamInstruction wp : tunnel) {
                            if (wp.select() != null) {
                                passTunnelParam(store, contextNode, wp.name(), wp.select(), wp.asType() != null ? wp.asType().toString() : null);
                            } else {
                                List<Item> pItems = new ArrayList<>();
                                evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                                passTunnelParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                            }
                        }
                    }

                    enterTemplate(target.importPrecedence(), target.asType() != null ? target.asType().toString() : null);
                    try {
                        evaluateFunctionInstructions(store, contextNode, target.body(), resultItems);
                    } finally {
                        exitTemplate();
                        if (!tunnel.isEmpty()) {
                            popTunnelParams();
                        }
                        if (!nonTunnel.isEmpty()) {
                            popPendingParams();
                        }
                    }
                }
            } else if (inst instanceof ApplyTemplatesInstruction apply) {
                de.lyca.dagny.compiler.xslt.model.Stylesheet ss = CURRENT_STYLESHEET.get();
                int[] nodes;
                if (apply.select() != null) {
                    nodes = selectNodes(store, contextNode, apply.select());
                } else {
                    List<Integer> chList = new ArrayList<>();
                    int ch = store != null ? store.getFirstChild(contextNode) : -1;
                    while (ch != -1) {
                        chList.add(ch);
                        ch = store.getNextSibling(ch);
                    }
                    nodes = chList.stream().mapToInt(Integer::intValue).toArray();
                }

                String targetMode;
                if ("#current".equals(apply.mode())) {
                    targetMode = getCurrentMode();
                } else if ("#unnamed".equals(apply.mode())) {
                    targetMode = "#default";
                } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                    targetMode = apply.mode();
                } else {
                    targetMode = ss != null && ss.defaultMode() != null ? ss.defaultMode() : "#default";
                }

                pushMode(targetMode);

                List<WithParamInstruction> nonTunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(wp -> !wp.tunnel()).toList()
                        : List.of();
                List<WithParamInstruction> tunnel = apply.withParams() != null
                        ? apply.withParams().stream().filter(WithParamInstruction::tunnel).toList()
                        : List.of();

                if (!nonTunnel.isEmpty()) {
                    pushPendingParams();
                    for (WithParamInstruction wp : nonTunnel) {
                        if (wp.select() != null) {
                            passParam(store, contextNode, wp.name(), wp.select(), wp.asType() != null ? wp.asType().toString() : null);
                        } else {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                            passParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                        }
                    }
                }

                if (!tunnel.isEmpty()) {
                    pushTunnelParams();
                    for (WithParamInstruction wp : tunnel) {
                        if (wp.select() != null) {
                            passTunnelParam(store, contextNode, wp.name(), wp.select(), wp.asType() != null ? wp.asType().toString() : null);
                        } else {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, wp.body(), pItems);
                            passTunnelParamValue(wp.name(), Sequence.of(pItems.toArray(Item[]::new)), wp.asType() != null ? wp.asType().toString() : null);
                        }
                    }
                }

                try {
                    for (int node : nodes) {
                        evaluateFunctionApplyNode(store, node, targetMode, ss, resultItems);
                    }
                } finally {
                    popMode();
                    if (!tunnel.isEmpty()) {
                        popTunnelParams();
                    }
                    if (!nonTunnel.isEmpty()) {
                        popPendingParams();
                    }
                }
            } else if (inst instanceof CopyInstruction copyInst) {
                int targetNode = contextNode;
                NodeStore targetStore = store;
                if (copyInst.select() != null) {
                    Sequence targetSeq = evalSequence(store, contextNode, copyInst.select());
                    if (targetSeq.isEmpty()) {
                        continue;
                    }
                    Item head = targetSeq.head();
                    if (head instanceof NodeItem ni) {
                        targetNode = ni.nodeId();
                        targetStore = ni.nodeStore();
                    } else {
                        resultItems.add(head);
                        continue;
                    }
                }
                byte kind = targetStore != null && targetNode >= 0 ? targetStore.getNodeKind(targetNode) : -1;
                if (kind == NodeKind.DOCUMENT) {
                    NodeItem docItem = constructDocumentFromInstruction(targetStore, targetNode, new DocumentInstruction(null, null, copyInst.children()));
                    if (docItem != null) {
                        resultItems.add(docItem);
                    }
                } else if (kind == NodeKind.ATTRIBUTE) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int aCode = targetStore.getNameCode(targetNode);
                    String aPrefix = targetStore.getNamePool().getPrefix(aCode);
                    String aLocal = targetStore.getNamePool().getLocalName(aCode);
                    String aUri = targetStore.getNamePool().getUri(aCode);
                    int aid = b.addRootAttribute(aPrefix, aUri != null ? aUri : "", aLocal, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore attrStore = b.build();
                    resultItems.add(NodeItem.of(attrStore, aid));
                } else if (kind == NodeKind.TEXT) {
                    NodeItem txt = createSyntheticTextNode(targetStore.getRawValue(targetNode).toString());
                    if (txt != null) resultItems.add(txt);
                } else if (kind == NodeKind.COMMENT) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int cid = b.addComment(targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore cStore = b.build();
                    resultItems.add(NodeItem.of(cStore, cid));
                } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int piCode = targetStore.getNameCode(targetNode);
                    String piTarget = targetStore.getNamePool().getLocalName(piCode);
                    int piId = b.addProcessingInstruction(piTarget, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore piStore = b.build();
                    resultItems.add(NodeItem.of(piStore, piId));
                } else if (kind == NodeKind.NAMESPACE) {
                    FlatNodeStoreBuilder b = FlatNodeStore.builder();
                    b.startDocument();
                    int nsCode = targetStore.getNameCode(targetNode);
                    String nsPrefix = targetStore.getNamePool().getLocalName(nsCode);
                    int nsId = b.addRootNamespace(nsPrefix, targetStore.getRawValue(targetNode).toString());
                    b.endDocument();
                    FlatNodeStore nsStore = b.build();
                    resultItems.add(NodeItem.of(nsStore, nsId));
                } else {
                    NodeItem elemItem = constructElementFromInstruction(targetStore, targetNode, copyInst);
                    if (elemItem != null) {
                        resultItems.add(elemItem);
                    } else if (copyInst.children() != null) {
                        evaluateFunctionInstructions(targetStore, targetNode, copyInst.children(), resultItems);
                    }
                }
            } else if (inst instanceof CopyOfInstruction copy) {
                if (copy.select() != null) {
                    Sequence val = evalSequence(store, contextNode, copy.select());
                    SequenceIterator it = val.iterate();
                    while (it.hasNext()) {
                        resultItems.add(it.next());
                    }
                }
            } else if (inst instanceof SequenceInstruction seq) {
                if (seq.select() != null) {
                    Sequence val = evalSequence(store, contextNode, seq.select());
                    for (int i = 0; i < val.size(); i++) {
                        resultItems.add(val.itemAt(i));
                    }
                } else if (seq.children() != null) {
                    evaluateFunctionInstructions(store, contextNode, seq.children(), resultItems);
                }
            } else if (inst instanceof DocumentInstruction docInst) {
                NodeItem docItem = constructDocumentFromInstruction(store, contextNode, docInst);
                if (docItem != null) {
                    resultItems.add(docItem);
                } else if (docInst.children() != null && !docInst.children().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, docInst.children(), resultItems);
                }
            } else if (inst instanceof MapInstruction mapInst) {
                resultItems.add(evaluateMapInstruction(store, contextNode, mapInst));
            } else if (inst instanceof AnalyzeStringInstruction asi) {
                executeAnalyzeString(store, contextNode, asi.select(), asi.regexAvt(), asi.flagsAvt(),
                        asi.matchingSubstring(), asi.nonMatchingSubstring(), null, resultItems);
            } else if (inst instanceof MapEntryInstruction mapEntry) {
                resultItems.add(evaluateMapEntryInstruction(store, contextNode, mapEntry));
            } else if (inst instanceof ValueOfInstruction valOf) {
                String str;
                if (valOf.select() != null) {
                    Sequence val = evalSequence(store, contextNode, valOf.select());
                    if (val.isEmpty()) {
                        str = "";
                    } else if (val.size() == 1) {
                        str = val.head().stringValue();
                    } else {
                        String sep = valOf.separator() != null ? valOf.separator() : " ";
                        StringBuilder sb = new StringBuilder();
                        for (int i = 0; i < val.size(); i++) {
                            if (i > 0) sb.append(sep);
                            sb.append(val.itemAt(i).stringValue());
                        }
                        str = sb.toString();
                    }
                } else if (valOf.body() != null) {
                    List<Item> bodyItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, valOf.body(), bodyItems);
                    StringBuilder sb = new StringBuilder();
                    for (Item item : bodyItems) {
                        sb.append(item.stringValue());
                    }
                    str = sb.toString();
                } else {
                    str = "";
                }
                NodeItem txt = createSyntheticTextNode(str);
                if (txt != null) {
                    resultItems.add(txt);
                } else {
                    resultItems.add(StringValue.of(""));
                }
            } else if (inst instanceof AttributeInstruction attr) {
                String aname = evaluateAvt(store, contextNode, attr.nameAvt());
                String aval = "";
                if (attr.select() != null) {
                    aval = evaluateString(store, contextNode, attr.select());
                } else if (attr.children() != null) {
                    StringBuilder sb = new StringBuilder();
                    List<Item> temp = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, attr.children(), temp);
                    for (Item itm : temp) {
                        sb.append(itm.stringValue());
                    }
                    aval = sb.toString();
                }
                FlatNodeStoreBuilder b = FlatNodeStore.builder();
                b.startDocument();
                b.startElement("", "_root_", "_root_");
                int attrId;
                if (aname != null && aname.contains(":")) {
                    String prefix = aname.substring(0, aname.indexOf(':'));
                    String local = aname.substring(aname.indexOf(':') + 1);
                    attrId = b.addAttribute(prefix, "", local, aval);
                } else {
                    attrId = b.addAttribute("", "", aname != null ? aname : "", aval);
                }
                b.endElement();
                b.endDocument();
                FlatNodeStore ans = b.build();
                resultItems.add(NodeItem.of(ans, attrId));
            } else if (inst instanceof TextInstruction ti) {
                NodeItem txt = createSyntheticTextNode(ti.text());
                if (txt != null) {
                    resultItems.add(txt);
                }
            } else if (inst instanceof LiteralText lt) {
                NodeItem txt = createSyntheticTextNode(lt.text());
                if (txt != null) {
                    resultItems.add(txt);
                }
            } else if (inst instanceof VariableInstruction var) {
                if (var.select() != null) {
                    bindVariable(store, contextNode, var.name(), var.select(), var.asType() != null ? var.asType().toString() : null);
                } else {
                    List<Item> vItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, var.body(), vItems);
                    bindVariableValue(var.name(), Sequence.of(vItems.toArray(Item[]::new)), var.asType() != null ? var.asType().toString() : null);
                }
            } else if (inst instanceof IfInstruction ifInst) {
                if (evalEffectiveBooleanValue(store, contextNode, ifInst.test())) {
                    evaluateFunctionInstructions(store, contextNode, ifInst.body(), resultItems);
                }
            } else if (inst instanceof ChooseInstruction choose) {
                boolean matched = false;
                for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                    if (evalEffectiveBooleanValue(store, contextNode, wc.test())) {
                        evaluateFunctionInstructions(store, contextNode, wc.body(), resultItems);
                        matched = true;
                        break;
                    }
                }
                if (!matched && choose.otherwise() != null && !choose.otherwise().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, choose.otherwise(), resultItems);
                }
            } else if (inst instanceof ForEachInstruction fe) {
                int[] nodes = selectNodes(store, contextNode, fe.select());
                if (fe.sorts() != null && !fe.sorts().isEmpty()) {
                    nodes = sortNodes(store, contextNode, nodes,
                            fe.sorts().stream().map(SortInstruction::select).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::order).toArray(String[]::new),
                            fe.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new));
                }
                for (int j = 0; j < nodes.length; j++) {
                    pushIteration(j + 1, nodes.length);
                    pushScope();
                    try {
                        evaluateFunctionInstructions(store, nodes[j], fe.body(), resultItems);
                    } finally {
                        popScope();
                        popIteration();
                    }
                }
            } else if (inst instanceof MergeInstruction mi) {
                MergeExecutionState state = prepareMerge(store, contextNode, mi);
                for (int g = 0; g < state.groupCount(); g++) {
                    state.enterGroup(g);
                    try {
                        evaluateFunctionInstructions(state.getGroupInitialStore(g), state.getGroupInitialNode(g), mi.actionChildren(), resultItems);
                    } finally {
                        state.exitGroup();
                    }
                }
            } else if (inst instanceof ForEachGroupInstruction feg) {
                GroupExecutionState state = prepareForEachGroup(
                        store, contextNode, feg.select(), feg.groupBy(), feg.groupAdjacent(),
                        feg.groupStartingWith(), feg.groupEndingWith(),
                        feg.collation(), feg.defaultCollation(), feg.composite(),
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::select).toArray(String[]::new) : null,
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::order).toArray(String[]::new) : null,
                        feg.sorts() != null ? feg.sorts().stream().map(SortInstruction::dataType).toArray(String[]::new) : null
                );
                for (int g = 0; g < state.groupCount(); g++) {
                    state.enterGroup(g, feg.bindGroup(), feg.bindGroupingKey());
                    try {
                        evaluateFunctionInstructions(store, state.getGroupInitialNode(g), feg.body(), resultItems);
                    } finally {
                        state.exitGroup();
                    }
                }
            } else if (inst instanceof IterateInstruction iter) {
                pushIterateScope();
                try {
                    for (ParamInstruction p : iter.params()) {
                        if (p.select() != null) {
                            bindIterateParam(store, contextNode, p.name(), p.select());
                        } else if (p.body() != null && !p.body().isEmpty()) {
                            List<Item> pItems = new ArrayList<>();
                            evaluateFunctionInstructions(store, contextNode, p.body(), pItems);
                            Sequence pSeq = Sequence.of(pItems.toArray(Item[]::new));
                            IterateScope scope = ITERATE_STACK.get().peek();
                            if (scope != null) {
                                scope.currentParams.put(p.name(), pSeq);
                                scope.nextParams.put(p.name(), pSeq);
                            }
                        } else {
                            bindIterateParamLiteral(p.name(), "");
                        }
                    }
                    int[] nodes = selectNodes(store, contextNode, iter.select());
                    boolean broken = false;
                    for (int j = 0; j < nodes.length; j++) {
                        pushIteration(j + 1, nodes.length);
                        enterIterateBody();
                        try {
                            evaluateFunctionInstructions(store, nodes[j], iter.body(), resultItems);
                        } finally {
                            exitIterateBody();
                            popIteration();
                        }
                        if (isIterateBreak()) {
                            broken = true;
                            clearIterateBreak();
                            break;
                        }
                        advanceIterateParams();
                    }
                    if (!broken && iter.onCompletion() != null) {
                        enterIterateBody();
                        try {
                            if (iter.onCompletion().select() != null) {
                                Sequence s = evalSequence(store, contextNode, iter.onCompletion().select());
                                SequenceIterator sit = s.iterate();
                                while (sit.hasNext()) {
                                    resultItems.add(sit.next());
                                }
                            }
                            if (iter.onCompletion().body() != null && !iter.onCompletion().body().isEmpty()) {
                                evaluateFunctionInstructions(store, contextNode, iter.onCompletion().body(), resultItems);
                            }
                        } finally {
                            exitIterateBody();
                        }
                    }
                } finally {
                    popIterateScope();
                }
            } else if (inst instanceof NextIterationInstruction nextIter) {
                for (WithParamInstruction wp : nextIter.withParams()) {
                    if (wp.select() != null) {
                        setNextIterateParam(store, contextNode, wp.name(), wp.select());
                    } else if (wp.body() != null && !wp.body().isEmpty()) {
                        List<Item> wpItems = new ArrayList<>();
                        evaluateFunctionInstructions(store, contextNode, wp.body(), wpItems);
                        Sequence wpSeq = Sequence.of(wpItems.toArray(Item[]::new));
                        IterateScope scope = ITERATE_STACK.get().peek();
                        if (scope != null) {
                            scope.nextParams.put(wp.name(), wpSeq);
                        }
                    }
                }
            } else if (inst instanceof VariableInstruction var) {
                if (var.select() != null) {
                    bindVariable(store, contextNode, var.name(), var.select(), var.asType() != null ? var.asType().toString() : null);
                } else if (var.body() != null && !var.body().isEmpty()) {
                    List<Item> vItems = new ArrayList<>();
                    evaluateFunctionInstructions(store, contextNode, var.body(), vItems);
                    Sequence vSeq = Sequence.of(vItems.toArray(Item[]::new));
                    if (var.asType() != null) {
                        vSeq = validateAndCoerce(var.name(), vSeq, var.asType().toString());
                    }
                    CURRENT_SCOPE.get().set(var.name(), vSeq);
                    int colon = var.name().indexOf(':');
                    if (colon > 0) {
                        CURRENT_SCOPE.get().set(var.name().substring(colon + 1), vSeq);
                    }
                } else {
                    bindVariableLiteral(var.name(), "", var.asType() != null ? var.asType().toString() : null);
                }
            } else if (inst instanceof BreakInstruction brk) {
                if (brk.select() != null) {
                    Sequence s = evalSequence(store, contextNode, brk.select());
                    SequenceIterator sit = s.iterate();
                    while (sit.hasNext()) {
                        resultItems.add(sit.next());
                    }
                }
                if (brk.body() != null && !brk.body().isEmpty()) {
                    evaluateFunctionInstructions(store, contextNode, brk.body(), resultItems);
                }
                triggerIterateBreak();
            } else if (inst instanceof LiteralResultElement lre) {
                NodeItem elemItem = constructElementFromInstruction(store, contextNode, lre);
                if (elemItem != null) {
                    resultItems.add(elemItem);
                } else {
                    evaluateFunctionInstructions(store, contextNode, lre.children(), resultItems);
                }
            } else if (inst instanceof ElementInstruction elem) {
                NodeItem elemItem = constructElementFromInstruction(store, contextNode, elem);
                if (elemItem != null) {
                    resultItems.add(elemItem);
                } else {
                    evaluateFunctionInstructions(store, contextNode, elem.children(), resultItems);
                }
            } else if (inst instanceof ForkInstruction fork) {
                evaluateFunctionInstructions(store, contextNode, fork.children(), resultItems);
            } else if (inst instanceof NumberInstruction num) {
                java.io.StringWriter sw = new java.io.StringWriter();
                XmlSerializer xs = new XmlSerializer(sw);
                executeNumber(xs, store, contextNode, num.value(), num.select(),
                        num.level() != null ? num.level() : "single",
                        num.count(), num.from(),
                        num.formatAvt() != null ? num.formatAvt() : "1",
                        num.langAvt(), num.letterValueAvt(), num.ordinalAvt(), num.startAtAvt(),
                        num.groupingSeparatorAvt(), num.groupingSizeAvt(), num.backwardsCompatible());
                resultItems.add(StringValue.of(sw.toString()));
            } else if (inst instanceof NextMatchInstruction) {
                CompiledStylesheet ss = ACTIVE_COMPILED_STYLESHEET.get();
                if (ss != null) {
                    RecordingXmlSerializer rec = new RecordingXmlSerializer();
                    ss.nextMatch(store, contextNode, getCurrentMode(), rec);
                    resultItems.add(StringValue.of(rec.recordedText()));
                }
            } else if (inst instanceof ApplyImportsInstruction) {
                CompiledStylesheet ss = ACTIVE_COMPILED_STYLESHEET.get();
                if (ss != null) {
                    RecordingXmlSerializer rec = new RecordingXmlSerializer();
                    ss.applyImports(store, contextNode, getCurrentMode(), rec);
                    resultItems.add(StringValue.of(rec.recordedText()));
                }
            } else if (inst instanceof EvaluateInstruction evalInst) {
                Map<String, Sequence> localVars = new HashMap<>(currentVariables());
                for (WithParamInstruction wp : evalInst.withParams()) {
                    Sequence val = wp.selectAst() != null
                            ? XPathEvaluator.eval(wp.selectAst(), store, contextNode, localVars)
                            : Sequence.empty();
                    localVars.put(wp.name(), val);
                }
                int targetContext = contextNode;
                if (evalInst.contextItemAst() != null) {
                    Sequence targetSeq = XPathEvaluator.eval(evalInst.contextItemAst(), store, contextNode, localVars);
                    if (targetSeq.head() instanceof NodeItem ni) {
                        targetContext = ni.nodeId();
                    }
                }
                String dynamicQuery = evalInst.xpath();
                if (evalInst.xpathAst() != null) {
                    Sequence querySeq = XPathEvaluator.eval(evalInst.xpathAst(), store, contextNode, localVars);
                    if (!querySeq.isEmpty()) {
                        dynamicQuery = querySeq.head().stringValue();
                    }
                }
                if (dynamicQuery != null && !dynamicQuery.isEmpty()) {
                    XPathNode dynamicAst = XPathParser.parse(dynamicQuery);
                    Sequence res = XPathEvaluator.eval(dynamicAst, store, targetContext, localVars);
                    if (res != null && !res.isEmpty()) {
                        SequenceIterator it = res.iterate();
                        while (it.hasNext()) {
                            resultItems.add(it.next());
                        }
                    }
                }
            }
        }
    }

    private static boolean modeMatches(String ruleMode, String targetMode) {
        if ("#all".equals(ruleMode)) {
            return true;
        }
        String effectiveRuleMode = (ruleMode == null || ruleMode.isEmpty() || "#default".equals(ruleMode) || "#unnamed".equals(ruleMode)) ? "#default" : ruleMode;
        String effectiveTargetMode = (targetMode == null || targetMode.isEmpty() || "#default".equals(targetMode) || "#unnamed".equals(targetMode)) ? "#default" : targetMode;
        return effectiveRuleMode.equals(effectiveTargetMode);
    }

    private static void evaluateFunctionApplyNode(
            NodeStore store,
            int node,
            String targetMode,
            de.lyca.dagny.compiler.xslt.model.Stylesheet ss,
            List<Item> resultItems
    ) {
        TemplateRule target = null;
        if (ss != null) {
            for (TemplateRule tr : ss.templates()) {
                if (!modeMatches(tr.mode(), targetMode)) {
                    continue;
                }
                if (tr.matchPattern() != null && matchesPattern(store, node, tr.matchPattern())) {
                    if (target == null || tr.importPrecedence() > target.importPrecedence() ||
                            (tr.importPrecedence() == target.importPrecedence() && tr.priority() > target.priority())) {
                        target = tr;
                    }
                }
            }
        }

        if (target != null) {
            enterTemplate(target.importPrecedence(), target.asType() != null ? target.asType().toString() : null);
            try {
                evaluateFunctionInstructions(store, node, target.body(), resultItems);
            } finally {
                exitTemplate();
            }
        } else {
            String onNoMatch = "text-only-copy";
            if (ss != null && ss.modes() != null) {
                for (de.lyca.dagny.compiler.xslt.model.ModeDeclaration md : ss.modes()) {
                    if (modeMatches(md.name(), targetMode)) {
                        if (md.onNoMatch() != null) {
                            onNoMatch = md.onNoMatch();
                        }
                        break;
                    }
                }
            }

            if ("shallow-copy".equals(onNoMatch)) {
                if (node >= 1_000_000_000) {
                    Item itm = getSyntheticItem(node);
                    if (itm != null) {
                        resultItems.add(itm);
                    }
                } else if (store != null) {
                    byte kind = store.getNodeKind(node);
                    if (kind == NodeKind.DOCUMENT) {
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, resultItems);
                            ch = store.getNextSibling(ch);
                        }
                    } else if (kind == NodeKind.ELEMENT) {
                        java.io.StringWriter sw = new java.io.StringWriter();
                        XmlSerializer s = new XmlSerializer(sw);
                        String pfx = store.getPrefix(node);
                        String loc = store.getLocalName(node);
                        s.startElement(pfx != null ? pfx : "", loc);
                        int attr = store.getFirstAttribute(node);
                        while (attr != -1) {
                            s.attribute(store.getLocalName(attr), store.getStringValue(attr));
                            attr = store.getNextAttribute(attr);
                        }
                        List<Item> chItems = new ArrayList<>();
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, chItems);
                            ch = store.getNextSibling(ch);
                        }
                        for (Item it : chItems) {
                            if (it instanceof NodeItem ni) {
                                serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                            } else {
                                s.characters(it.stringValue(), false);
                            }
                        }
                        s.endElement();
                        NodeStore ns;
                        try {
                            ns = loadXmlFragment(sw.toString());
                        } catch (Exception e) {
                            throw new XsltDynamicError("XTDE0000", "Failed to construct XML fragment: " + e.getMessage(), e);
                        }
                        int elem = ns.getFirstChild(ns.getDocumentNode());
                        while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                            elem = ns.getNextSibling(elem);
                        }
                        resultItems.add(NodeItem.of(ns, elem != -1 ? elem : ns.getDocumentNode()));
                    } else {
                        resultItems.add(NodeItem.of(store, node));
                    }
                }
            } else {
                if (node >= 1_000_000_000) {
                    Item itm = getSyntheticItem(node);
                    if (itm != null) {
                        resultItems.add(itm);
                    }
                } else if (store != null) {
                    byte kind = store.getNodeKind(node);
                    if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
                        int ch = store.getFirstChild(node);
                        while (ch != -1) {
                            evaluateFunctionApplyNode(store, ch, targetMode, ss, resultItems);
                            ch = store.getNextSibling(ch);
                        }
                    } else if (kind == 3 /* TEXT */ || kind == 2 /* ATTRIBUTE */) {
                        resultItems.add(NodeItem.of(store, node));
                    }
                }
            }
        }
    }

        private static void serializeInstructionToXml(NodeStore store, int contextNode, XsltInstruction inst, XmlSerializer s) {
        if (inst instanceof LiteralResultElement lre) {
            s.startElement(lre.prefix(), lre.localName(), lre.uri());
            if (lre.uri() != null && !lre.uri().isEmpty()) {
                s.namespace(lre.prefix(), lre.uri());
            }
            else if (lre.prefix() != null && !lre.prefix().isEmpty() && lre.inScopeNamespaces() != null && lre.inScopeNamespaces().containsKey(lre.prefix())) {
                s.namespace(lre.prefix(), lre.inScopeNamespaces().get(lre.prefix()));
            }
            if (lre.inScopeNamespaces() != null && lre.attributes() != null) {
                for (String attrKey : lre.attributes().keySet()) {
                    int colon = attrKey.indexOf(':');
                    if (colon > 0) {
                        String p = attrKey.substring(0, colon);
                        if (!"xml".equals(p) && !"xmlns".equals(p) && lre.inScopeNamespaces().containsKey(p)) {
                            s.namespace(p, lre.inScopeNamespaces().get(p));
                        }
                    }
                }
            }
            if (lre.backwardsCompatible() != null) {
                pushBackwardsCompatible(lre.backwardsCompatible());
            }
            try {
                if (lre.attributes() != null) {
                    for (Map.Entry<String, AttributeValueTemplate> attr : lre.attributes().entrySet()) {
                        String val = evaluateAvt(store, contextNode, attr.getValue().toPattern());
                        s.attribute(attr.getKey(), val);
                    }
                }
                if (lre.children() != null) {
                    for (XsltInstruction child : lre.children()) {
                        serializeInstructionToXml(store, contextNode, child, s);
                    }
                }
            } finally {
                if (lre.backwardsCompatible() != null) {
                    popBackwardsCompatible();
                }
            }
            s.endElement(lre.prefix(), lre.localName());
        } else if (inst instanceof ElementInstruction elem) {
            String qname = evaluateAvt(store, contextNode, elem.nameAvt());
            String nsUri = elem.namespaceAvt() != null ? evaluateAvt(store, contextNode, elem.namespaceAvt()) : "";
            int colon = qname.indexOf(":");
            String prefix = colon > 0 ? qname.substring(0, colon) : "";
            String local = colon > 0 ? qname.substring(colon + 1) : qname;
            if (nsUri.isEmpty() && !prefix.isEmpty()) {
                if (elem.inScopeNamespaces() != null && elem.inScopeNamespaces().containsKey(prefix)) {
                    nsUri = elem.inScopeNamespaces().get(prefix);
                } else if (getCurrentStylesheet() != null && getCurrentStylesheet().namespaces() != null && getCurrentStylesheet().namespaces().containsKey(prefix)) {
                    nsUri = getCurrentStylesheet().namespaces().get(prefix);
                }
            }
            s.startElement(prefix, local, nsUri);
            if (!nsUri.isEmpty()) {
                s.namespace(prefix, nsUri);
            }
            if (elem.inScopeNamespaces() != null) {
                for (Map.Entry<String, String> nse : elem.inScopeNamespaces().entrySet()) {
                    if (!"xml".equals(nse.getKey()) && !"xmlns".equals(nse.getKey()) && !nse.getKey().equals(prefix)) {
                        s.namespace(nse.getKey(), nse.getValue());
                    }
                }
            }
            if (elem.children() != null) {
                for (XsltInstruction child : elem.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
            s.endElement(prefix, local);
        } else if (inst instanceof AttributeInstruction attr) {
            String aname = evaluateAvt(store, contextNode, attr.nameAvt());
            String aval = "";
            if (attr.select() != null) {
                aval = evaluateString(store, contextNode, attr.select());
            } else if (attr.children() != null) {
                StringBuilder sb = new StringBuilder();
                List<Item> temp = new ArrayList<>();
                evaluateFunctionInstructions(store, contextNode, attr.children(), temp);
                for (Item itm : temp) {
                    sb.append(itm.stringValue());
                }
                aval = sb.toString();
            }
            s.attribute(aname, aval);
        } else if (inst instanceof ValueOfInstruction voi) {
            Sequence val;
            if (voi.selectAst() != null) {
                val = XPathEvaluator.eval(voi.selectAst(), store, contextNode, currentVariables());
            } else if (voi.select() != null) {
                XPathNode ast = getCompiledXPath(voi.select());
                val = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
            } else {
                val = Sequence.empty();
            }
            if (!val.isEmpty()) {
                StringBuilder sb = new StringBuilder();
                SequenceIterator it = val.iterate();
                boolean first = true;
                while (it.hasNext()) {
                    if (!first) sb.append(' ');
                    sb.append(it.next().stringValue());
                    first = false;
                }
                s.characters(sb.toString(), false);
            }
        } else if (inst instanceof TextInstruction ti) {
            s.characters(ti.text(), false);
        } else if (inst instanceof LiteralText lt) {
            s.characters(lt.text(), false);
        } else if (inst instanceof ForkInstruction fork) {
            if (fork.children() != null) {
                for (XsltInstruction child : fork.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
        } else if (inst instanceof CopyInstruction copyInst) {
            int targetNode = contextNode;
            NodeStore targetStore = store;
            if (copyInst.select() != null) {
                Sequence targetSeq = evalSequence(store, contextNode, copyInst.select());
                if (targetSeq.isEmpty()) {
                    return;
                }
                Item head = targetSeq.head();
                if (head instanceof NodeItem ni) {
                    targetNode = ni.nodeId();
                    targetStore = ni.nodeStore();
                } else {
                    s.characters(head.stringValue(), false);
                    return;
                }
            }
            boolean copyChildren = copyStart(targetStore, targetNode, copyInst.copyNamespaces(), s);
            if (copyChildren) {
                if (copyInst.children() != null) {
                    for (XsltInstruction child : copyInst.children()) {
                        serializeInstructionToXml(targetStore, targetNode, child, s);
                    }
                }
                copyEnd(targetStore, targetNode, s);
            }
        } else if (inst instanceof SequenceInstruction seq) {
            Sequence val;
            if (seq.selectAst() != null) {
                val = XPathEvaluator.eval(seq.selectAst(), store, contextNode, currentVariables());
            } else if (seq.select() != null) {
                XPathNode ast = getCompiledXPath(seq.select());
                val = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
            } else {
                val = Sequence.empty();
            }
            SequenceIterator it = val.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                } else {
                    s.characters(item.stringValue(), false);
                }
            }
        } else {
            List<Item> temp = new ArrayList<>();
            evaluateFunctionInstructions(store, contextNode, List.of(inst), temp);
            for (Item it : temp) {
                if (it instanceof NodeItem ni) {
                    serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), s);
                } else {
                    s.characters(it.stringValue(), false);
                }
            }
        }
    }

    private static final Map<Integer, DocumentInstruction> REGISTERED_DOCUMENT_INSTRUCTIONS = new ConcurrentHashMap<>();

    public static void registerDocumentInstruction(int id, DocumentInstruction inst) {
        REGISTERED_DOCUMENT_INSTRUCTIONS.put(id, inst);
    }

    public static void emitDocument(NodeStore store, int contextNode, int id, XmlSerializer serializer) {
        DocumentInstruction docInst = REGISTERED_DOCUMENT_INSTRUCTIONS.get(id);
        if (docInst == null) return;
        NodeItem docItem = constructDocumentFromInstruction(store, contextNode, docInst);
        if (docItem != null) {
            if (serializer instanceof CaptureSerializer cs) {
                cs.recordItem(docItem);
            } else {
                serializeNodeSubtree(docItem.nodeStore(), docItem.nodeId(), serializer);
            }
        }
    }

    private static NodeItem constructDocumentFromInstruction(NodeStore store, int contextNode, DocumentInstruction inst) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            XmlSerializer s = new XmlSerializer(sw);
            if (inst.children() != null) {
                for (XsltInstruction child : inst.children()) {
                    serializeInstructionToXml(store, contextNode, child, s);
                }
            }
            NodeStore ns = loadXmlFragment(sw.toString());
            return NodeItem.of(ns, ns.getDocumentNode());
        } catch (de.lyca.dagny.runtime.error.XsltDynamicError | de.lyca.dagny.runtime.error.XsltTypeError | de.lyca.dagny.runtime.error.XsltStaticError e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    private static NodeItem constructElementFromInstruction(NodeStore store, int contextNode, XsltInstruction inst) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            XmlSerializer s = new XmlSerializer(sw);
            serializeInstructionToXml(store, contextNode, inst, s);
            NodeStore ns = loadXmlFragment(sw.toString());
            int elem = ns.getFirstChild(ns.getDocumentNode());
            while (elem != -1 && ns.getNodeKind(elem) != NodeKind.ELEMENT) {
                elem = ns.getNextSibling(elem);
            }
            return NodeItem.of(ns, elem != -1 ? elem : ns.getDocumentNode());
        } catch (de.lyca.dagny.runtime.error.XsltDynamicError | de.lyca.dagny.runtime.error.XsltTypeError | de.lyca.dagny.runtime.error.XsltStaticError e) {
            throw e;
        } catch (Exception e) {
            return null;
        }
    }

    private static Sequence coerceToType(Sequence seq, String asType) {
        if (asType == null || asType.isEmpty() || seq == null || seq.isEmpty()) {
            return seq != null ? seq : Sequence.empty();
        }
        String type = asType.trim();
        String baseType = type;
        if (baseType.endsWith("?") || baseType.endsWith("*") || baseType.endsWith("+")) {
            baseType = baseType.substring(0, baseType.length() - 1).trim();
        }
        if (baseType.equals("item()") || baseType.equals("node()")) {
            return seq;
        }
        if (seq instanceof NodeSequence ns) {
            return ns.atomize(baseType);
        }
        if (seq.size() == 1) {
            Item coerced = coerceItemToType(seq.head(), baseType);
            return coerced != null ? coerced : seq;
        }
        Sequence.Builder b = Sequence.builder();
        boolean changed = false;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Item coerced = coerceItemToType(item, baseType);
            if (coerced != null && coerced != item) {
                b.add(coerced);
                changed = true;
            } else {
                b.add(item);
            }
        }
        return changed ? b.build() : seq;
    }

    private static Item coerceItemToType(Item item, String baseType) {
        if (item == null) return null;
        if (baseType.equals("item()") || baseType.startsWith("node") || baseType.startsWith("element")
                || baseType.startsWith("document-node") || baseType.startsWith("attribute") || baseType.startsWith("text") || baseType.startsWith("comment")) {
            return item;
        }
        if (item instanceof NodeItem ni) {
            return NodeSequence.castStringToTargetType(ni.stringValue(), baseType);
        }
        if (item instanceof UntypedAtomic ua) {
            return NodeSequence.castStringToTargetType(ua.stringValue(), baseType);
        }
        if (item instanceof StringValue sv) {
            String cleanType = baseType;
            if (cleanType.startsWith("xs:") || cleanType.startsWith("xsd:")) {
                cleanType = cleanType.substring(cleanType.indexOf(":") + 1);
            }
            if ("untypedAtomic".equals(cleanType)) {
                return UntypedAtomic.of(sv.value());
            }
            if (!"string".equals(cleanType) && !"normalizedString".equals(cleanType) && !"token".equals(cleanType)) {
                Item casted = NodeSequence.castStringToTargetType(sv.value(), baseType);
                if (casted != null && !(casted instanceof UntypedAtomic)) {
                    return casted;
                }
            }
            return item;
        }
        if (item instanceof IntegerItem iv) {
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of(iv.asDouble());
            }
            if (baseType.equals("xs:float") || baseType.endsWith(":float")) {
                return FloatValue.of((float) iv.asDouble());
            }
            if (baseType.equals("xs:decimal") || baseType.endsWith(":decimal")) {
                return DecimalValue.of(iv.asBigDecimal());
            }
            return item;
        }
        if (item instanceof DoubleValue dv) {
            if (baseType.equals("xs:integer") || baseType.endsWith(":integer")) {
                if (!Double.isNaN(dv.value()) && !Double.isInfinite(dv.value()) && dv.value() == (long) dv.value()) {
                    return IntegerValue.of((long) dv.value());
                }
            }
            return item;
        }
        if (item instanceof DecimalValue dv) {
            if (baseType.equals("xs:integer") || baseType.endsWith(":integer")) {
                try {
                    return NumericOperations.toIntegerItem(dv.asBigDecimal().toBigIntegerExact());
                } catch (ArithmeticException e) {
                    return item;
                }
            }
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of(dv.asDouble());
            }
            if (baseType.equals("xs:float") || baseType.endsWith(":float")) {
                return FloatValue.of((float) dv.asDouble());
            }
            return item;
        }
        if (item instanceof FloatValue fv) {
            if (baseType.equals("xs:double") || baseType.endsWith(":double")) {
                return DoubleValue.of((double) fv.value());
            }
            return item;
        }
        if (item instanceof AnyUriValue au) {
            if (baseType.equals("xs:string") || baseType.endsWith(":string")) {
                return StringValue.of(au.stringValue());
            }
            return item;
        }
        return item;
    }

    public static boolean isArrayItem(int contextNode) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof ArrayItem;
        }
        return false;
    }

    public static boolean isMapItem(int contextNode) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth instanceof MapItem;
        }
        return false;
    }

    public static boolean isAtomicItem(int contextNode) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            return synth != null && !(synth instanceof NodeItem) && !(synth instanceof ArrayItem) && !(synth instanceof MapItem) && !(synth instanceof FunctionItem);
        }
        return false;
    }

    public static void outputAtomicItem(int contextNode, XmlSerializer serializer) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            if (synth != null) {
                serializer.characters(synth.stringValue(), false);
            }
        }
    }

    public static byte getNodeKind(NodeStore store, int contextNode) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) {
                return ni.nodeStore().getNodeKind(ni.nodeId());
            }
            return (byte) -1;
        }
        return store.getNodeKind(contextNode);
    }

    public static boolean matchesPattern(NodeStore store, int nodeId, String pattern) {
        if (pattern == null || pattern.isEmpty()) return false;
        return matchesPattern(store, nodeId, pattern, null);
    }

    public static boolean matchesPattern(NodeStore store, int nodeId, String pattern, String defaultNamespace) {
        if (pattern == null || pattern.isEmpty()) return false;
        if (nodeId >= 1_000_000_000) {
            Item synth = getSyntheticItem(nodeId);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                nodeId = ni.nodeId();
            } else {
                String key = (defaultNamespace != null ? defaultNamespace + "#" : "") + pattern;
                XPathNode ast = COMPILED_PATTERNS.computeIfAbsent(key, k -> {
                    de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
                    if (sheet != null && sheet.namespaces() != null && !sheet.namespaces().isEmpty()) {
                        return XPathParser.parse(pattern, defaultNamespace, sheet.namespaces());
                    }
                    return XPathParser.parse(pattern, defaultNamespace);
                });
                return PatternMatcher.matches(ast, store, nodeId, currentVariables());
            }
        }
        byte kind = store.getNodeKind(nodeId);

        if (pattern.equals("/")) return kind == NodeKind.DOCUMENT;
        if (pattern.equals("*")) return kind == NodeKind.ELEMENT;
        if (pattern.equals("node()")) return kind != NodeKind.DOCUMENT && kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE;
        if (pattern.equals("text()")) return kind == NodeKind.TEXT;
        if (pattern.equals("@*")) return kind == NodeKind.ATTRIBUTE;
        if (pattern.equals("attribute()")) return kind == NodeKind.ATTRIBUTE;

        // Fast-path: single element name "book"
        if (isSimpleNCName(pattern)) {
            return matchesElement(store, nodeId, defaultNamespace, pattern);
        }

        // Fast-path: single attribute name "@id" without wildcards or prefixes
        if (pattern.startsWith("@") && pattern.length() > 1 && pattern.indexOf('/') == -1 && !pattern.contains("[") && !pattern.contains("*") && !pattern.contains(":")) {
            if (kind != NodeKind.ATTRIBUTE) return false;
            int code = store.getNameCode(nodeId);
            if (code == -1) return false;
            String uri = store.getNamePool().getUri(code);
            return (uri == null || uri.isEmpty()) && store.getNamePool().getLocalName(code).equals(pattern.substring(1));
        }

        // General pattern matcher
        String key = (defaultNamespace != null ? defaultNamespace + "#" : "") + pattern;
        XPathNode ast = COMPILED_PATTERNS.computeIfAbsent(key, k -> {
            de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
            if (sheet != null && sheet.namespaces() != null && !sheet.namespaces().isEmpty()) {
                return XPathParser.parse(pattern, defaultNamespace, sheet.namespaces());
            }
            return XPathParser.parse(pattern, defaultNamespace);
        });
        return PatternMatcher.matches(ast, store, nodeId, currentVariables());
    }

    public static boolean copyStart(NodeStore store, int contextNode, XmlSerializer serializer) {
        return copyStart(store, contextNode, true, serializer);
    }

    public static boolean copyStart(NodeStore store, int contextNode, boolean copyNamespaces, XmlSerializer serializer) {
        if (store == null || contextNode < 0) {
            throw new XsltTypeError("XTTE0945", "Context item is absent in xsl:copy");
        }
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            } else if (item instanceof AtomicItem ai) {
                serializer.characters(ai.stringValue(), false);
                return false;
            }
        }
        if (store == null || contextNode < 0) {
            throw new XsltTypeError("XTTE0945", "Context item is absent in xsl:copy");
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ELEMENT) {
            int code = store.getNameCode(contextNode);
            String local = store.getNamePool().getLocalName(code);
            String prefix = store.getNamePool().getPrefix(code);
            String elemUri = store.getNamePool().getUri(code);
            serializer.startElement(prefix, local, elemUri);

            if (serializer instanceof CaptureSerializer cs && cs.hasAsType() && serializer.getElementDepth() == 1) {
                String base = store.getBaseUri(contextNode);
                if (base != null && !base.isEmpty()) {
                    serializer.attribute("xml:base", base);
                }
            }

            Map<String, String> inScope = store.getInScopeNamespaces(contextNode);
            if (copyNamespaces) {
                if (inScope != null) {
                    for (Map.Entry<String, String> entry : inScope.entrySet()) {
                        String p = entry.getKey();
                        if (!"xml".equals(p)) {
                            serializer.namespace(p, entry.getValue());
                        }
                    }
                }
            } else {
                if (inScope != null && inScope.containsKey(prefix)) {
                    serializer.namespace(prefix, inScope.get(prefix));
                } else if (elemUri != null && !elemUri.isEmpty()) {
                    serializer.namespace(prefix, elemUri);
                }
            }
            return true;
        } else if (kind == NodeKind.DOCUMENT) {
            return true;
        } else if (kind == NodeKind.TEXT) {
            serializer.characters(store.getRawValue(contextNode), false);
            return false;
        } else if (kind == NodeKind.ATTRIBUTE) {
            int aCode = store.getNameCode(contextNode);
            String aPrefix = store.getNamePool().getPrefix(aCode);
            String aLocal = store.getNamePool().getLocalName(aCode);
            String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
            serializer.attribute(aName, store.getRawValue(contextNode).toString());
            return false;
        } else if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            int code = store.getNameCode(contextNode);
            String target = store.getNamePool().getLocalName(code);
            String data = store.getRawValue(contextNode).toString();
            serializer.processingInstruction(target, data);
            return false;
        } else if (kind == NodeKind.COMMENT) {
            serializer.comment(store.getRawValue(contextNode));
            return false;
        } else if (kind == NodeKind.NAMESPACE) {
            int code = store.getNameCode(contextNode);
            String prefix = store.getNamePool().getLocalName(code);
            String uri = store.getRawValue(contextNode).toString();
            serializer.namespace(prefix, uri);
            return false;
        }
        return false;
    }

    public static void copyEnd(NodeStore store, int contextNode, XmlSerializer serializer) {
        if (contextNode >= 1_000_000_000) {
            Item item = getSyntheticItem(contextNode);
            if (item instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            }
        }
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ELEMENT) {
            serializer.endElement();
        }
    }

    public static void copyOf(NodeStore store, int contextNode, String select, XmlSerializer serializer) {
        copyOf(store, contextNode, select, true, serializer);
    }

    public static void copyOf(NodeStore store, int contextNode, String select, boolean copyNamespaces, XmlSerializer serializer) {
        Sequence s = evalSequence(store, contextNode, select);
        if (s == null || s.isEmpty()) return;
        recordTemplateItems(s);
        if (isTemplateReturningSequence()) {
            return;
        }
        if (serializer instanceof CaptureSerializer cs) {
            if (cs.hasAsType()) {
                if (!cs.isInsideElement()) {
                    List<Item> copiedItems = new ArrayList<>();
                    SequenceIterator it = s.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        if (item instanceof NodeItem ni) {
                            byte kind = ni.nodeStore().getNodeKind(ni.nodeId());
                            if (kind == NodeKind.ELEMENT) {
                                copiedItems.add(NodeItem.of(createRootlessElementStore(ni.nodeStore(), ni.nodeId()), 0));
                            } else if (kind == NodeKind.DOCUMENT) {
                                copiedItems.add(NodeItem.of(createDocumentCopyStore(ni.nodeStore(), ni.nodeId()), 0));
                            } else {
                                copiedItems.add(item);
                            }
                        } else {
                            copiedItems.add(item);
                        }
                    }
                    cs.recordSequence(Sequence.of(copiedItems.toArray(Item[]::new)));
                    return;
                }
                if (s.head() instanceof NodeItem ni) {
                    byte k = ni.nodeStore().getNodeKind(ni.nodeId());
                    if (k == NodeKind.ATTRIBUTE) {
                        cs.recordSequence(s);
                        return;
                    }
                }
            }
        }
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitCopyOfItem(it.next(), copyNamespaces, serializer);
        }
    }

    private static void emitCopyOfItem(Item item, boolean copyNamespaces, XmlSerializer serializer) {
        if (item instanceof NodeItem ni) {
            serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), copyNamespaces, serializer);
            serializer.resetAtomicState();
        } else if (item instanceof ArrayItem arr) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(arr, serializer.getProperties().allowDuplicateNames()), false);
            } else {
                Sequence flat = arr.flatten();
                SequenceIterator fit = flat.iterate();
                while (fit.hasNext()) {
                    emitCopyOfItem(fit.next(), copyNamespaces, serializer);
                }
            }
        } else if (item instanceof MapItem mapItem) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
            } else if (serializer instanceof RecordingXmlSerializer rxs) {
                rxs.recordItem(mapItem);
            } else if (serializer instanceof CaptureSerializer cs && cs.hasAsType()) {
                cs.recordItem(mapItem);
            } else {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            }
        } else if (item instanceof FunctionItem fi) {
            if (serializer instanceof RecordingXmlSerializer rxs) {
                rxs.recordItem(fi);
            } else if (serializer instanceof CaptureSerializer cs && cs.hasAsType()) {
                cs.recordItem(fi);
            } else {
                throw new XsltDynamicError("XTDE0450", "Cannot copy a function or map item to serializer");
            }
        } else {
            serializer.atomicValue(item.stringValue());
        }
    }

    public static void emitSequence(Sequence s, XmlSerializer serializer) {
        if (s == null || s.isEmpty()) return;
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitSequenceItem(it.next(), serializer);
        }
    }

    public static void emitSequenceItem(Item item, XmlSerializer serializer) {
        if (item instanceof NodeItem ni) {
            serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), serializer);
            serializer.resetAtomicState();
        } else if (item instanceof ArrayItem arr) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(arr, serializer.getProperties().allowDuplicateNames()), false);
            } else {
                Sequence flat = arr.flatten();
                SequenceIterator it = flat.iterate();
                while (it.hasNext()) {
                    emitSequenceItem(it.next(), serializer);
                }
            }
        } else if (item instanceof MapItem mapItem) {
            if ("json".equalsIgnoreCase(serializer.getProperties().method()) ||
                "adaptive".equalsIgnoreCase(serializer.getProperties().method())) {
                serializer.characters(serializeJson(mapItem, serializer.getProperties().allowDuplicateNames()), false);
            } else if (serializer instanceof RecordingXmlSerializer rxs) {
                rxs.recordItem(mapItem);
            } else if (serializer instanceof CaptureSerializer cs && cs.hasAsType()) {
                cs.recordItem(mapItem);
            } else {
                throw new XsltDynamicError("XTDE0450", "Cannot output a function or map item in an element or document sequence constructor");
            }
        } else if (item instanceof FunctionItem fi) {
            if (serializer instanceof RecordingXmlSerializer rxs) {
                rxs.recordItem(fi);
            } else if (serializer instanceof CaptureSerializer cs && cs.hasAsType()) {
                cs.recordItem(fi);
            } else {
                throw new XsltDynamicError("XTDE0450", "Cannot output a function or map item in an element or document sequence constructor");
            }
        } else {
            serializer.atomicValue(item.stringValue());
        }
    }

    public static void sequence(NodeStore store, int contextNode, String select, XmlSerializer serializer) {
        if (select == null || select.isEmpty()) return;
        Sequence s = evalSequence(store, contextNode, select);
        if (s == null || s.isEmpty()) return;
        recordTemplateItems(s);
        if (isTemplateReturningSequence()) {
            return;
        }
        if (serializer instanceof CaptureSerializer cs) {
            if (cs.hasAsType()) {
                cs.recordSequence(s);
                return;
            }
        }
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            emitSequenceItem(it.next(), serializer);
        }
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, XmlSerializer serializer) {
        serializeNodeSubtree(store, nodeId, true, serializer);
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, boolean copyNamespaces, XmlSerializer serializer) {
        byte kind = store.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, copyNamespaces, serializer);
                }
            }
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String prefix = store.getNamePool().getPrefix(code);
                String elemUri = store.getNamePool().getUri(code);
                serializer.startElement(prefix, local, elemUri);

                Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
                if (copyNamespaces) {
                    for (Map.Entry<String, String> entry : inScope.entrySet()) {
                        String p = entry.getKey();
                        if (!"xml".equals(p)) {
                            serializer.namespace(p, entry.getValue());
                        }
                    }
                } else {
                    String uri = store.getNamePool().getUri(code);
                    if (uri != null && !uri.isEmpty()) {
                        serializer.namespace(prefix, uri);
                    } else if (prefix != null && inScope.containsKey(prefix)) {
                        serializer.namespace(prefix, inScope.get(prefix));
                    } else if ((prefix == null || prefix.isEmpty()) && (uri == null || uri.isEmpty())) {
                        if (serializer.hasActiveDefaultNamespace()) {
                            serializer.namespace("", "");
                        }
                    }
                }

                for (int a = store.getFirstAttribute(nodeId); a != -1; a = store.getNextAttribute(a)) {
                    int aCode = store.getNameCode(a);
                    String aLocal = store.getNamePool().getLocalName(aCode);
                    String aPrefix = store.getNamePool().getPrefix(aCode);
                    String aUri = store.getNamePool().getUri(aCode);
                    if (!copyNamespaces && aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix)) {
                        if (aUri != null && !aUri.isEmpty()) {
                            serializer.namespace(aPrefix, aUri);
                        }
                    }
                    String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                    serializer.attribute(aName, store.getRawValue(a).toString());
                }

                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, copyNamespaces, serializer);
                }

                serializer.endElement(prefix, local);
            }
            case NodeKind.ATTRIBUTE -> {
                int aCode = store.getNameCode(nodeId);
                String aLocal = store.getNamePool().getLocalName(aCode);
                String aPrefix = store.getNamePool().getPrefix(aCode);
                String aName = (aPrefix != null && !aPrefix.isEmpty()) ? aPrefix + ":" + aLocal : aLocal;
                serializer.attribute(aName, store.getRawValue(nodeId).toString());
            }
            case NodeKind.TEXT -> {
                serializer.characters(store.getRawValue(nodeId), false);
            }
            case NodeKind.COMMENT -> {
                serializer.comment(store.getRawValue(nodeId));
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = store.getNameCode(nodeId);
                String target = store.getNamePool().getLocalName(code);
                serializer.processingInstruction(target, store.getRawValue(nodeId));
            }
            case NodeKind.NAMESPACE -> {
                int code = store.getNameCode(nodeId);
                String prefix = store.getNamePool().getLocalName(code);
                String uri = store.getRawValue(nodeId).toString();
                serializer.namespace(prefix, uri);
            }
            default -> {
            }
        }
    }

    public static class DynamicElementContext {
        public final Map<String, String> inScopeNamespaces;
        public final String defaultNamespace;

        public DynamicElementContext(Map<String, String> inScopeNamespaces, String defaultNamespace) {
            this.inScopeNamespaces = inScopeNamespaces != null ? Map.copyOf(inScopeNamespaces) : Map.of();
            this.defaultNamespace = defaultNamespace;
        }
    }

    private static final Map<String, Map<Integer, DynamicElementContext>> ELEMENT_CONTEXTS = new ConcurrentHashMap<>();
    private static final Map<String, Map<Integer, Map<String, String>>> ATTRIBUTE_CONTEXTS = new ConcurrentHashMap<>();

    public static void registerElementContext(String className, int id, Map<String, String> inScopeNs, String defaultNs) {
        ELEMENT_CONTEXTS.computeIfAbsent(className, k -> new ConcurrentHashMap<>())
                .put(id, new DynamicElementContext(inScopeNs, defaultNs));
    }

    public static void registerAttributeContext(String className, int id, Map<String, String> inScopeNs) {
        ATTRIBUTE_CONTEXTS.computeIfAbsent(className, k -> new ConcurrentHashMap<>())
                .put(id, inScopeNs != null ? Map.copyOf(inScopeNs) : Map.of());
    }

    public static boolean isValidQNameOrEQName(String name) {
        if (name == null || name.isBlank()) return false;
        String s = name.trim();
        if (s.startsWith("Q{")) {
            int close = s.indexOf('}');
            if (close < 0) return false;
            String local = s.substring(close + 1);
            return isValidNCName(local);
        }
        return isValidQName(s);
    }

    public static boolean isValidQName(String name) {
        if (name == null || name.isEmpty()) return false;
        String[] parts = name.split(":", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (part.isEmpty() || !isValidNCName(part)) return false;
        }
        return true;
    }

    public static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    public static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, String nameAvt, String namespaceAvt) {
        String name = evaluateAvt(store, contextNode, nameAvt).trim();
        if (!isValidQName(name)) {
            throw new XsltDynamicError("XTDE0820", "The evaluated name of xsl:element is not a valid QName: '" + name + "'");
        }
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0830", "The name of xsl:element cannot be 'xmlns' or start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(':');
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        DynamicElementContext ctx = null;
        Map<Integer, DynamicElementContext> classCtxs = ELEMENT_CONTEXTS.get(className);
        if (classCtxs != null) {
            ctx = classCtxs.get(elementId);
        }
        Map<String, String> inScopeNs = ctx != null ? ctx.inScopeNamespaces : null;
        if ((inScopeNs == null || !inScopeNs.containsKey(prefix)) && getCurrentStylesheet() != null && getCurrentStylesheet().namespaces() != null) {
            if (inScopeNs == null) {
                inScopeNs = getCurrentStylesheet().namespaces();
            } else {
                Map<String, String> merged = new HashMap<>(getCurrentStylesheet().namespaces());
                merged.putAll(inScopeNs);
                inScopeNs = merged;
            }
        }
        if (inScopeNs == null) inScopeNs = Map.of();
        String defaultNs = ctx != null ? ctx.defaultNamespace : null;

        String uri = null;
        if (namespaceAvt != null && !namespaceAvt.isEmpty()) {
            uri = evaluateAvt(store, contextNode, namespaceAvt).trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0835", "Namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0830", "Prefix 'xml' must be bound to XML namespace URI");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
        } else {
            if (!prefix.isEmpty()) {
                uri = inScopeNs.get(prefix);
                if (uri == null) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            } else {
                uri = defaultNs != null ? defaultNs : inScopeNs.get("");
            }
        }

        serializer.startElement(prefix, local, uri);
        if (uri != null && !uri.isEmpty()) {
            serializer.namespace(prefix, uri);
        } else if (namespaceAvt != null && !namespaceAvt.isEmpty() && uri != null && uri.isEmpty() && prefix.isEmpty()) {
            serializer.namespace("", "");
        }
    }

    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, String nameAvt, String namespaceAvt, String value) {
        String name = evaluateAvt(store, contextNode, nameAvt).trim();
        if (!isValidQName(name)) {
            throw new XsltDynamicError("XTDE0850", "The evaluated name of xsl:attribute is not a valid QName: '" + name + "'");
        }
        if ("xmlns".equals(name) || name.startsWith("xmlns:")) {
            throw new XsltDynamicError("XTDE0850", "Attribute name cannot be 'xmlns' or start with 'xmlns:'");
        }

        String prefix = "";
        String local = name;
        int colon = name.indexOf(':');
        if (colon > 0) {
            prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
        }

        Map<Integer, Map<String, String>> classCtxs = ATTRIBUTE_CONTEXTS.get(className);
        Map<String, String> inScopeNs = classCtxs != null ? classCtxs.get(attrId) : null;
        if ((inScopeNs == null || !inScopeNs.containsKey(prefix)) && getCurrentStylesheet() != null && getCurrentStylesheet().namespaces() != null) {
            if (inScopeNs == null) {
                inScopeNs = getCurrentStylesheet().namespaces();
            } else {
                Map<String, String> merged = new HashMap<>(getCurrentStylesheet().namespaces());
                merged.putAll(inScopeNs);
                inScopeNs = merged;
            }
        }
        if (inScopeNs == null) inScopeNs = Map.of();

        String uri = null;
        if (namespaceAvt != null && !namespaceAvt.isEmpty()) {
            uri = evaluateAvt(store, contextNode, namespaceAvt).trim();
            if ("http://www.w3.org/2000/xmlns/".equals(uri)) {
                throw new XsltDynamicError("XTDE0865", "Attribute namespace URI cannot be 'http://www.w3.org/2000/xmlns/'");
            }
            if ("xml".equals(prefix) && !"http://www.w3.org/XML/1998/namespace".equals(uri)) {
                throw new XsltDynamicError("XTDE0850", "Prefix 'xml' must be bound to XML namespace");
            }
            if ("http://www.w3.org/XML/1998/namespace".equals(uri) && prefix.isEmpty()) {
                prefix = "xml";
            }
            if (!uri.isEmpty() && prefix.isEmpty()) {
                for (var e : inScopeNs.entrySet()) {
                    if (uri.equals(e.getValue()) && !e.getKey().isEmpty() && !"xmlns".equals(e.getKey())) {
                        prefix = e.getKey();
                        break;
                    }
                }
                if (prefix.isEmpty()) {
                    prefix = "ns" + Math.abs(uri.hashCode() % 1000);
                }
            }
        } else {
            if (!prefix.isEmpty()) {
                if ("xml".equals(prefix)) {
                    uri = "http://www.w3.org/XML/1998/namespace";
                } else {
                    uri = inScopeNs.get(prefix);
                    if (uri == null) {
                        throw new XsltDynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                    }
                }
            }
        }

        if (serializer instanceof CaptureSerializer cs && !cs.isInsideTag()) {
            if (cs.isInsideElement()) {
                throw new XsltDynamicError("XTDE0410", "Cannot write attribute outside of start tag or after child nodes have been written");
            }
            if (!cs.hasAsType()) {
                throw new XsltDynamicError("XTDE0420", "Cannot create attribute node as child of a document node");
            }
            try {
                FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
                int aid = b.addRootAttribute(prefix, uri != null ? uri : "", local, value);
                FlatNodeStore attrStore = b.build();
                cs.recordItem(NodeItem.of(attrStore, aid));
                return;
            } catch (Exception ignored) {
            }
        }

        if (uri != null && !uri.isEmpty() && !prefix.isEmpty()) {
            serializer.namespace(prefix, uri);
        }
        serializer.attribute(prefix.isEmpty() ? local : prefix + ":" + local, value);
    }

    public static void executeAssert(NodeStore store, int contextNode, String testExpr, String errorCodeAvt, String staticMsg, String selectExpr) {
        if (!ASSERTIONS_ENABLED.get()) {
            return;
        }
        boolean passed = test(store, contextNode, testExpr);
        if (!passed) {
            String code = "XTMM9001";
            if (errorCodeAvt != null && !errorCodeAvt.isBlank()) {
                code = evaluateAvt(store, contextNode, errorCodeAvt);
            }
            String message = "Assertion failed";
            if (selectExpr != null && !selectExpr.isBlank()) {
                try {
                    message = evaluateString(store, contextNode, selectExpr);
                } catch (Exception ignored) {
                    message = "Assertion failed: " + selectExpr;
                }
            } else if (staticMsg != null && !staticMsg.isBlank()) {
                message = staticMsg;
            }
            throw new XsltDynamicError(code, message);
        }
    }

    public static void comment(XmlSerializer serializer, NodeStore store, int contextNode, String staticText, String selectExpr) {
        String text;
        if (selectExpr != null && !selectExpr.isEmpty()) {
            text = evaluateString(store, contextNode, selectExpr);
        } else {
            text = staticText != null ? staticText : "";
        }

        if (text.contains("--")) {
            while (text.contains("--")) {
                text = text.replace("--", "- -");
            }
        }
        if (text.endsWith("-")) {
            text = text + " ";
        }

        try {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder();
            int cid = b.addComment(text);
            b.endDocument();
            FlatNodeStore commentStore = b.build();
            recordTemplateItem(NodeItem.of(commentStore, cid));
        } catch (Exception ignored) {
        }

        if (isTemplateReturningSequence()) {
            return;
        }

        serializer.comment(text);
    }

    public static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode, String nameAvt, String staticData, String selectExpr) {
        String target = evaluateAvt(store, contextNode, nameAvt).trim();
        if (!isValidNCName(target) || "xml".equalsIgnoreCase(target)) {
            throw new XsltDynamicError("XTDE0890", "Invalid processing instruction target: '" + target + "'");
        }

        String data;
        if (selectExpr != null && !selectExpr.isEmpty()) {
            data = evaluateString(store, contextNode, selectExpr);
        } else {
            data = staticData != null ? staticData : "";
        }

        if (data.contains("?>")) {
            throw new XsltDynamicError("XTDE0890", "Processing instruction content cannot contain '?>'");
        }

        if (!data.isEmpty() && Character.isWhitespace(data.charAt(0))) {
            data = data.stripLeading();
        }

        serializer.processingInstruction(target, data);
    }

    public static void startElementDynamic(XmlSerializer serializer, String qname) {
        if (qname == null || qname.isEmpty()) {
            qname = "element";
        }
        int colon = qname.indexOf(":");
        if (colon > 0) {
            serializer.startElement(qname.substring(0, colon), qname.substring(colon + 1));
        } else {
            serializer.startElement("", qname);
        }
    }

    public static void endElementDynamic(XmlSerializer serializer, String qname) {
        if (qname == null || qname.isEmpty()) {
            qname = "element";
        }
        int colon = qname.indexOf(":");
        if (colon > 0) {
            serializer.endElement(qname.substring(0, colon), qname.substring(colon + 1));
        } else {
            serializer.endElement("", qname);
        }
    }

    public static String evaluateString(NodeStore store, int contextNode, String expr) {
        if (expr == null || expr.isEmpty() || expr.equals(".")) {
            return store.getRawValue(contextNode).toString();
        }
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1) {
            String attrName = expr.substring(1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return store.getRawValue(a).toString();
                }
            }
            return "";
        }
        de.lyca.dagny.compiler.xslt.model.Stylesheet sheet = CURRENT_STYLESHEET.get();
        XPathNode ast;
        if (sheet != null && sheet.namespaces() != null && !sheet.namespaces().isEmpty()) {
            ast = XPathParser.parse(expr, null, sheet.namespaces());
        } else {
            ast = getCompiledXPath(expr);
        }
        Sequence res = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        Item h = res.head();
        return h != null ? h.stringValue() : "";
    }

    public static boolean test(NodeStore store, int contextNode, String expr) {
        if (expr == null || expr.isBlank()) {
            return false;
        }

        if (expr.equals("true()")) return true;
        if (expr.equals("false()")) return false;

        // Fast-path: attribute equality test, e.g. "@status = 'active'" or "@status='active'"
        if (expr.startsWith("@") && expr.contains("=") && !expr.contains("$")) {
            int eqIdx = expr.indexOf('=');
            String attrName = expr.substring(1, eqIdx).trim();
            String val = expr.substring(eqIdx + 1).trim();
            if ((val.startsWith("'") && val.endsWith("'")) || (val.startsWith("\"") && val.endsWith("\""))) {
                val = val.substring(1, val.length() - 1);
            }
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return store.getRawValue(a).toString().equals(val);
                }
            }
            return false;
        }

        // Fast-path: single attribute existence, e.g. "@status"
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1 && !expr.contains("(") && !expr.contains(" ") && !expr.contains("$")) {
            String attrName = expr.substring(1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return !store.getRawValue(a).isEmpty();
                }
            }
            return false;
        }

        // Fast-path: single child element existence, e.g. "item"
        if (isSimpleNCName(expr)) {
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && matchesElement(store, c, expr)) {
                    return true;
                }
            }
            return false;
        }

        // Full XPath 3.1 fallback
        XPathNode ast = getCompiledXPath(expr);
        if ("$B:v2".equals(expr)) {
            System.err.println("DEBUG accept-022 expr=" + expr + " ast=" + ast + " vars=" + currentVariables().keySet());
            System.err.println("DEBUG B:v2 value=" + XPathEvaluator.eval(ast, store, contextNode, currentVariables()));
        }
        Sequence result = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        return XdmCoercion.effectiveBooleanValue(result);
    }

    public static boolean evalEffectiveBooleanValue(NodeStore store, int contextNode, String expr) {
        return test(store, contextNode, expr);
    }

    public static void valueOf(NodeStore store, int contextNode, String expr, XmlSerializer serializer) {
        valueOf(store, contextNode, expr, false, serializer);
    }

    public static void valueOf(NodeStore store, int contextNode, String expr, boolean disableOutputEscaping, XmlSerializer serializer) {
        valueOf(store, contextNode, expr, disableOutputEscaping, " ", serializer);
    }

    public static void valueOf(NodeStore store, int contextNode, String expr, boolean disableOutputEscaping, String separator, XmlSerializer serializer) {
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            } else if (synth != null) {
                if (expr == null || expr.isEmpty() || expr.equals(".")) {
                    String val = synth.stringValue();
                    emitText(serializer, val, disableOutputEscaping);
                    return;
                }
            }
        }
        if (expr == null || expr.isEmpty() || expr.equals(".")) {
            String val = store.getStringValue(contextNode);
            recordTemplateText(val, disableOutputEscaping);
            serializer.characters(val, disableOutputEscaping);
            return;
        }

        // Fast-path: single attribute name "@attr"
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1 && !expr.contains("$")) {
            String attrName = expr.substring(1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    String val = store.getRawValue(a).toString();
                    emitText(serializer, val, disableOutputEscaping);
                    return;
                }
            }
            return;
        }

        // Fast-path: single child element name "childName" (only when single match and default separator)
        if (contextNode < 1_000_000_000 && isSimpleNCName(expr) && (separator == null || separator.equals(" "))) {
            int firstMatch = -1;
            boolean multiple = false;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                    int code = store.getNameCode(c);
                    if (code != -1 && store.getNamePool().getLocalName(code).equals(expr)) {
                        if (firstMatch == -1) {
                            firstMatch = c;
                        } else {
                            multiple = true;
                            break;
                        }
                    }
                }
            }
            if (firstMatch != -1 && !multiple) {
                String val = store.getRawValue(firstMatch).toString();
                recordTemplateText(val, disableOutputEscaping);
                serializer.characters(val, disableOutputEscaping);
                return;
            }
            if (firstMatch == -1) {
                return;
            }
        }

        // Fallback to XPathEvaluator
        XPathNode ast = getCompiledXPath(expr);
        Sequence result;
        try {
            result = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        } catch (Exception e) {
            if (isInMessage()) {
                return;
            }
            throw e;
        }
        if (result != null && !result.isEmpty()) {
            // XSLT 3.0 §11.4.1: Discard zero-length text nodes and merge adjacent text nodes
            List<Item> merged = new ArrayList<>();
            StringBuilder pendingText = null;
            SequenceIterator it = result.iterate();
            while (it.hasNext()) {
                Item itm = it.next();
                if (itm instanceof NodeItem ni && ni.nodeKind() == NodeKind.TEXT) {
                    String str = ni.stringValue();
                    if (!str.isEmpty()) {
                        if (pendingText == null) {
                            pendingText = new StringBuilder(str);
                        } else {
                            pendingText.append(str);
                        }
                    }
                } else {
                    if (pendingText != null) {
                        merged.add(StringValue.of(pendingText.toString()));
                        pendingText = null;
                    }
                    merged.add(itm);
                }
            }
            if (pendingText != null) {
                merged.add(StringValue.of(pendingText.toString()));
            }
            if (merged.isEmpty()) return;
            Sequence.Builder mb = Sequence.builder();
            for (Item item : merged) mb.add(item);
            result = XdmCoercion.atomize(mb.build());
            if (result.size() == 1) {
                String str = result.head().stringValue();
                emitText(serializer, str, disableOutputEscaping);
            } else {
                String sep = separator != null ? (separator.contains("{") ? evaluateAvt(store, contextNode, separator) : separator) : " ";
                StringBuilder sb = new StringBuilder();
                SequenceIterator iter = result.iterate();
                boolean first = true;
                while (iter.hasNext()) {
                    if (!first) sb.append(sep);
                    sb.append(iter.next().stringValue());
                    first = false;
                }
                String str = sb.toString();
                emitText(serializer, str, disableOutputEscaping);
            }
        }
    }

    private static boolean isSimpleNCName(String s) {
        if (s == null || s.isEmpty()) return false;
        char first = s.charAt(0);
        if (!Character.isLetter(first) && first != '_') return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '-' && c != '.') return false;
        }
        return true;
    }

    public static void evaluateDynamic(NodeStore store, int contextNode, int evalId, XmlSerializer serializer) {
        EvaluateInstruction inst = EVALUATE_INSTRUCTIONS.get(evalId);
        if (inst == null) {
            return;
        }

        Map<String, Sequence> targetVars = new HashMap<>();
        if (inst.withParams() != null && !inst.withParams().isEmpty()) {
            for (WithParamInstruction wp : inst.withParams()) {
                Sequence val = Sequence.empty();
                if (wp.select() != null) {
                    XPathNode wpAst = getCompiledXPath(wp.select());
                    val = XPathEvaluator.eval(wpAst, store, contextNode, currentVariables());
                } else if (wp.body() != null && !wp.body().isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (XsltInstruction child : wp.body()) {
                        if (child instanceof LiteralText lt) sb.append(lt.text());
                        else if (child instanceof TextInstruction ti) sb.append(ti.text());
                    }
                    val = StringValue.of(sb.toString());
                }
                if (wp.asType() != null) {
                    val = validateAndCoerceFunctionParam("with-param " + wp.name(), val, wp.asType());
                }
                targetVars.put(wp.name(), val);
                int colon = wp.name().indexOf(':');
                if (colon > 0) {
                    targetVars.put(wp.name().substring(colon + 1), val);
                }
            }
        }
        if (inst.withParamsAst() != null) {
            Sequence wpSeq = XPathEvaluator.eval(inst.withParamsAst(), store, contextNode, currentVariables());
            if (!wpSeq.isEmpty()) {
                Item head = wpSeq.head();
                if (head instanceof MapItem mapItem) {
                    for (Map.Entry<Item, Sequence> entry : mapItem.asMap().entrySet()) {
                        Item key = entry.getKey();
                        if (!(key instanceof QNameValue qn)) {
                            throw new XsltTypeError("XTTE3165", "Keys in with-params map must be xs:QName, found: " + key.toString());
                        }
                        String paramName = qn.localName();
                        if (qn.prefix() != null && !qn.prefix().isEmpty()) {
                            paramName = qn.prefix() + ":" + paramName;
                        }
                        targetVars.put(paramName, entry.getValue());
                        targetVars.put(qn.localName(), entry.getValue());
                    }
                } else {
                    throw new XsltTypeError("XTTE3165", "with-params must evaluate to a map");
                }
            }
        }

        Item targetContextItem = null;
        boolean isFocusAbsent = false;
        if (inst.contextItemAst() != null) {
            Sequence ciSeq = XPathEvaluator.eval(inst.contextItemAst(), store, contextNode, currentVariables());
            if (ciSeq.isEmpty()) {
                isFocusAbsent = true;
            } else if (ciSeq.size() > 1) {
                throw new XsltTypeError("XTTE3210", "context-item expression evaluated to sequence of length > 1: " + ciSeq.size());
            } else {
                targetContextItem = ciSeq.head();
            }
        } else {
            isFocusAbsent = true;
        }

        Map<String, String> dynamicNamespaces = new HashMap<>(inst.staticNamespaces());
        if (inst.namespaceContextAst() != null) {
            Sequence ncSeq = XPathEvaluator.eval(inst.namespaceContextAst(), store, contextNode, currentVariables());
            if (ncSeq.size() != 1 || !(ncSeq.head() instanceof NodeItem ni && ni.nodeStore().getNodeKind(ni.nodeId()) == NodeKind.ELEMENT)) {
                throw new XsltTypeError("XTTE3170", "namespace-context must evaluate to a single element node");
            }
            NodeItem elemNode = (NodeItem) ncSeq.head();
            Map<String, String> inScope = elemNode.nodeStore().getInScopeNamespaces(elemNode.nodeId());
            dynamicNamespaces.putAll(inScope);
        }

        String baseUri = inst.baseUriAvt() != null ? evaluateAvt(store, contextNode, inst.baseUriAvt()) : null;
        boolean isSchemaAware = false;
        if (inst.schemaAwareAvt() != null) {
            String saVal = evaluateAvt(store, contextNode, inst.schemaAwareAvt()).trim();
            isSchemaAware = "yes".equalsIgnoreCase(saVal) || "true".equalsIgnoreCase(saVal);
        }

        String dynamicQuery = null;
        if (inst.xpathAst() != null) {
            Sequence qSeq = XPathEvaluator.eval(inst.xpathAst(), store, contextNode, currentVariables());
            if (!qSeq.isEmpty()) {
                dynamicQuery = qSeq.head().stringValue();
            }
        } else if (inst.xpath() != null) {
            dynamicQuery = inst.xpath();
        }

        if (dynamicQuery == null) {
            return;
        }
        
        XPathNode dynamicAst;
        try {
            String defaultElemNs = inst.xpathDefaultNamespace();
            if (inst.namespaceContextAst() != null && dynamicNamespaces.containsKey("")) {
                defaultElemNs = dynamicNamespaces.get("");
            }
            dynamicAst = XPathParser.parse(dynamicQuery, defaultElemNs, dynamicNamespaces);
        } catch (Exception e) {
            throw new XsltDynamicError("XTDE3160", "Syntax error in dynamic XPath expression [" + dynamicQuery + "]: " + e.getMessage(), e);
        }

        int targetNodeId = (targetContextItem instanceof NodeItem ni) ? ni.nodeId() : NodeStore.NULL_NODE;
        NodeStore targetStore = (targetContextItem instanceof NodeItem ni) ? ni.nodeStore() : store;

        XPathEvaluator.DynamicContext dynCtx = new XPathEvaluator.DynamicContext(
                targetStore,
                targetNodeId,
                1, 1,
                targetVars,
                targetContextItem,
                targetNodeId,
                targetContextItem,
                false,
                isFocusAbsent,
                true,
                baseUri,
                isSchemaAware,
                inst.defaultCollation()
        );

        DYNAMIC_EVALUATION.set(Boolean.TRUE);
        Sequence result;
        try {
            result = XPathEvaluator.eval(dynamicAst, dynCtx);
        } finally {
            DYNAMIC_EVALUATION.remove();
        }

        if (inst.asType() != null) {
            result = validateAndCoerceFunctionReturn("xsl:evaluate as", result, inst.asType());
        }

        if (serializer instanceof CaptureSerializer cs) {
            cs.setCapturedSequence(result);
        }

        recordTemplateItems(result);

        if (result != null && !result.isEmpty()) {
            SequenceIterator it = result.iterate();
            boolean first = true;
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    serializeNodeSubtree(ni.nodeStore(), ni.nodeId(), serializer);
                } else if (item instanceof de.lyca.dagny.runtime.xdm.FunctionItem) {
                    // Function items cannot be serialized as characters
                } else {
                    if (!first && result.size() > 1) {
                        serializer.characters(" ", false);
                    }
                    serializer.characters(item.stringValue(), false);
                }
                first = false;
            }
        }
    }

    public static String evaluateAvt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }

        // Fast-path for simple "{@attr}"
        if (avtPattern.startsWith("{@") && avtPattern.endsWith("}") && avtPattern.indexOf('{', 1) == -1 && !avtPattern.contains("$")) {
            String attrName = avtPattern.substring(2, avtPattern.length() - 1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    return store.getRawValue(a).toString();
                }
            }
            return "";
        }

        AttributeValueTemplate avt = AttributeValueTemplate.parse(avtPattern);
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null || exp.expr().isEmpty()) {
                    continue;
                }
                XPathNode ast = getCompiledXPath(exp.expr());
                Sequence res = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
                res = XdmCoercion.atomize(res);
                var it = res.iterate();
                boolean first = true;
                while (it.hasNext()) {
                    if (!first) sb.append(' ');
                    sb.append(it.next().stringValue());
                    first = false;
                }
            }
        }
        return sb.toString();
    }

    
    public static String evaluateStaticAvt(String avtPattern, Map<String, Sequence> staticVars, NodeStore dummyStore, String defaultNamespace) {
        if (avtPattern == null || !avtPattern.contains("{")) {
            return avtPattern != null ? avtPattern : "";
        }
        AttributeValueTemplate avt = AttributeValueTemplate.parse(avtPattern, defaultNamespace);
        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart exp) {
                if (exp.ast() == null || exp.expr().isEmpty()) {
                    continue;
                }
                try {
                    Sequence res = XPathEvaluator.evalStatic(exp.ast(), staticVars);
                    res = XdmCoercion.atomize(res);
                    var it = res.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(' ');
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                } catch (Exception e) {
                    if (e instanceof XsltException xe) throw xe;
                    throw new XsltStaticError("XTSE0350", "Error evaluating shadow attribute AVT '{" + exp.expr() + "}': " + e.getMessage(), e);
                }
            }
        }
        return sb.toString();
    }

    public static void throwInitialTemplateNotFound(String name) {
        throw new XsltDynamicError("XTDE0040", "Initial template not found: " + name);
    }

    public static void throwInitialTemplatePrivate(String name) {
        throw new XsltDynamicError("XTDE0040", "Initial template '" + name + "' is private in package");
    }

    public static void throwInitialModePrivateOrNotFound(String name) {
        throw new XsltDynamicError("XTDE0045", "Initial mode '" + name + "' is not declared or is private");
    }

    public static void throwAbsentContextItem() {
        throw new XsltDynamicError("XPDY0002", "Context item is absent");
    }

    public static int[] selectNodes(NodeStore store, int contextNode, String select) {
        return selectNodes(store, contextNode, select, null);
    }

    public static int[] selectNodes(NodeStore store, int contextNode, String select, String defaultNamespace) {
        NodeStore origStore = store;
        store = resolveStore(store, contextNode);
        contextNode = resolveNodeId(contextNode);
        if (select == null || select.isEmpty()) {
            if (contextNode < 0) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            List<Integer> list = new ArrayList<>();
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store != origStore) {
                    int synthId = registerSyntheticItem(NodeItem.of(store, c));
                    list.add(synthId);
                } else {
                    list.add(c);
                }
            }
            return toIntArray(list);
        }

        if ("@*".equals(select)) {
            if (contextNode < 0) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            List<Integer> list = new ArrayList<>();
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                if (store != origStore) {
                    int synthId = registerSyntheticItem(NodeItem.of(store, a));
                    list.add(synthId);
                } else {
                    list.add(a);
                }
            }
            return toIntArray(list);
        }

        // Fast-path: element path without predicates/functions/variables, e.g. "catalog/dept/item"
        if (isValidElementPath(select)) {
            if (contextNode < 0) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent");
            }
            String[] steps = select.split("/");
            List<Integer> currentNodes = List.of(contextNode);
            for (String step : steps) {
                List<Integer> nextNodes = new ArrayList<>();
                for (int parent : currentNodes) {
                    for (int c = store.getFirstChild(parent); c != -1; c = store.getNextSibling(c)) {
                        if (store.getNodeKind(c) == NodeKind.ELEMENT && matchesElement(store, c, defaultNamespace, step)) {
                            nextNodes.add(c);
                        }
                    }
                }
                currentNodes = nextNodes;
            }
            if (store != origStore) {
                List<Integer> list = new ArrayList<>();
                for (int nid : currentNodes) {
                    int synthId = registerSyntheticItem(NodeItem.of(store, nid));
                    list.add(synthId);
                }
                return toIntArray(list);
            }
            return toIntArray(currentNodes);
        }

        // Fallback to XPathEvaluator
        String key = (defaultNamespace != null ? defaultNamespace + "#" : "") + select;

        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(key, k -> XPathParser.parse(select, defaultNamespace));
        Sequence seq = XPathEvaluator.eval(ast, store, contextNode, currentVariables());

        List<Integer> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() != origStore) {
                ns.forEachNodeId(nid -> {
                    int id = registerSyntheticItem(NodeItem.of(ns.nodeStore(), nid));
                    list.add(id);
                });
            } else {
                ns.forEachNodeId(list::add);
            }
        } else {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    if (ni.nodeStore() != origStore) {
                        int id = registerSyntheticItem(ni);
                        list.add(id);
                    } else {
                        list.add(ni.nodeId());
                    }
                } else if (item != null) {
                    int id = registerSyntheticItem(item);
                    list.add(id);
                }
            }
        }
        return toIntArray(list);
    }

    private static boolean isValidElementPath(String select) {
        if (select.isEmpty() || select.startsWith("/") || select.endsWith("/")) return false;
        String[] steps = select.split("/");
        for (String step : steps) {
            if (step.isEmpty() || step.contains(" ") || step.contains("(") || step.contains(")")
                    || step.contains("[") || step.contains("]") || step.contains("@")
                    || step.contains("$") || step.contains(":") || step.contains("*")
                    || step.contains("+") || step.contains("-") || step.contains(",")
                    || step.contains("=") || step.contains("<") || step.contains(">")
                    || !Character.isJavaIdentifierStart(step.charAt(0))) {
                return false;
            }
            for (int i = 1; i < step.length(); i++) {
                char ch = step.charAt(i);
                if (!Character.isJavaIdentifierPart(ch) && ch != '-' && ch != '.') {
                    return false;
                }
            }
        }
        return true;
    }

    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes,
                                  String[] selects, String[] orders, String[] dataTypes) {
        return sortNodes(store, contextNode, nodes, selects, orders, dataTypes, null, null, null, null);
    }

    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes,
                                  String[] selects, String[] orders, String[] dataTypes,
                                  String[] langs, String[] caseOrders, String[] collations,
                                  String defaultCollation) {
        if (nodes == null || nodes.length <= 1 || selects == null || selects.length == 0) {
            return nodes != null ? nodes : new int[0];
        }
        enterTemporaryOutputState();
        try {
            return doSortNodes(store, contextNode, nodes, selects, orders, dataTypes, langs, caseOrders, collations, defaultCollation);
        } finally {
            exitTemporaryOutputState();
        }
    }

    private static int[] doSortNodes(NodeStore store, int contextNode, int[] nodes,
                                     String[] selects, String[] orders, String[] dataTypes,
                                     String[] langs, String[] caseOrders, String[] collations,
                                     String defaultCollation) {

        int numKeys = selects.length;
        int n = nodes.length;

        Collation[] collators = new Collation[numKeys];
        for (int k = 0; k < numKeys; k++) {
            String lang = (langs != null && k < langs.length && langs[k] != null) ? langs[k] : null;
            if (lang != null && lang.contains("{")) {
                lang = evaluateAvt(store, contextNode, lang);
            }
            String caseOrder = (caseOrders != null && k < caseOrders.length && caseOrders[k] != null) ? caseOrders[k] : null;
            if (caseOrder != null && caseOrder.contains("{")) {
                caseOrder = evaluateAvt(store, contextNode, caseOrder);
            }
            String collationUri = (collations != null && k < collations.length && collations[k] != null) ? collations[k] : null;
            if (collationUri != null && collationUri.contains("{")) {
                collationUri = evaluateAvt(store, contextNode, collationUri);
            }

            collators[k] = CollationRegistry.createSortCollation(collationUri, lang, caseOrder, defaultCollation);
        }

        // Precompute sort keys for each node: keys[i][k]
        Object[][] keys = new Object[n][numKeys];
        Map<String, Sequence> vars = currentVariables();

        for (int i = 0; i < n; i++) {
            int nodeId = nodes[i];
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, i + 1, n, vars);
            for (int k = 0; k < numKeys; k++) {
                String select = selects[k];
                XPathNode ast = getCompiledXPath(select);
                Sequence seq = XPathEvaluator.eval(ast, ctx);
                Item head = seq.head();
                String rawStr = head != null ? head.stringValue() : "";

                String dataType = (dataTypes != null && k < dataTypes.length && dataTypes[k] != null) ? dataTypes[k] : "text";
                if (dataType.contains("{")) {
                    dataType = evaluateAvt(store, contextNode, dataType);
                }

                if ("number".equalsIgnoreCase(dataType)) {
                    try {
                        keys[i][k] = Double.parseDouble(rawStr.trim());
                    } catch (Exception e) {
                        keys[i][k] = Double.NaN;
                    }
                } else if (head instanceof DateTimeValue || head instanceof DateValue || head instanceof TimeValue || head instanceof DurationValue) {
                    keys[i][k] = head;
                } else {
                    keys[i][k] = rawStr;
                }
            }
        }

        Integer[] indices = new Integer[n];
        for (int i = 0; i < n; i++) {
            indices[i] = i;
        }

        Arrays.sort(indices, (i1, i2) -> {
            for (int k = 0; k < numKeys; k++) {
                String order = orders != null && k < orders.length ? orders[k] : "ascending";
                if (order.contains("{")) {
                    order = evaluateAvt(store, contextNode, order);
                }
                boolean descending = "descending".equalsIgnoreCase(order);

                Object v1 = keys[i1][k];
                Object v2 = keys[i2][k];
                int cmp = 0;
                if (v1 instanceof Double d1 && v2 instanceof Double d2) {
                    if (Double.isNaN(d1) && Double.isNaN(d2)) {
                        cmp = 0;
                    } else if (Double.isNaN(d1)) {
                        cmp = -1; // In XSLT, NaN is treated as less than any number
                    } else if (Double.isNaN(d2)) {
                        cmp = 1;
                    } else {
                        cmp = Double.compare(d1, d2);
                    }
                } else if (v1 instanceof DateTimeValue dt1 && v2 instanceof DateTimeValue dt2) {
                    cmp = compareDateTimeValues(dt1, dt2);
                } else if (v1 instanceof DateValue dv1 && v2 instanceof DateValue dv2) {
                    cmp = compareDateValues(dv1, dv2);
                } else if (v1 instanceof TimeValue tv1 && v2 instanceof TimeValue tv2) {
                    cmp = compareTimeValues(tv1, tv2);
                } else if (v1 instanceof DurationValue dur1 && v2 instanceof DurationValue dur2) {
                    cmp = compareDurations(dur1, dur2, "XTDE1030");
                } else {
                    String s1 = v1 != null ? v1.toString() : "";
                    String s2 = v2 != null ? v2.toString() : "";
                    cmp = collators[k].compare(s1, s2);
                }

                if (cmp != 0) {
                    return descending ? -cmp : cmp;
                }
            }
            // Stable sort: keep original document order if all sort keys are equal
            return Integer.compare(i1, i2);
        });

        int[] result = new int[n];
        for (int i = 0; i < n; i++) {
            result[i] = nodes[indices[i]];
        }
        return result;
    }

    public static boolean matchesElement(NodeStore store, int nodeId, String expectedLocalName) {
        return matchesElement(store, nodeId, null, expectedLocalName);
    }

    public static boolean matchesElement(NodeStore store, int nodeId, String expectedUri, String expectedLocalName) {
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) return false;
        if (expectedLocalName.equals("*")) return true;
        int code = store.getNameCode(nodeId);
        if (code == -1) return false;
        if (!store.getNamePool().getLocalName(code).equals(expectedLocalName)) {
            return false;
        }
        String actualUri = store.getNamePool().getUri(code);
        if (expectedUri != null && !expectedUri.isEmpty()) {
            return Objects.equals(expectedUri, actualUri);
        } else {
            return actualUri == null || actualUri.isEmpty();
        }
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }

    public record GroupRecord(Sequence keySeq, List<Integer> nodes) {}

    public static final class GroupExecutionState {
        private final NodeStore store;
        private final List<GroupRecord> groups;

        public GroupExecutionState(NodeStore store, List<GroupRecord> groups) {
            this.store = store;
            this.groups = groups != null ? groups : List.of();
        }

        public int groupCount() {
            return groups.size();
        }

        public int getGroupInitialNode(int index) {
            if (index < 0 || index >= groups.size()) return -1;
            List<Integer> list = groups.get(index).nodes();
            return list.isEmpty() ? -1 : list.get(0);
        }

        public void enterGroup(int index, String bindGroup, String bindGroupingKey) {
            GroupRecord grp = groups.get(index);
            int[] nodeArr = grp.nodes().stream().mapToInt(Integer::intValue).toArray();
            pushGroupingContext(store, nodeArr, grp.keySeq());
            pushIteration(index + 1, groups.size());
            pushScope();
            if (bindGroup != null && !bindGroup.isEmpty()) {
                setVariable(bindGroup, NodeSequence.of(store, nodeArr, nodeArr.length));
            }
            if (bindGroupingKey != null && !bindGroupingKey.isEmpty()) {
                setVariable(bindGroupingKey, grp.keySeq() != null ? grp.keySeq() : Sequence.empty());
            }
        }

        public void exitGroup() {
            popScope();
            popIteration();
            popGroupingContext();
        }
    }

    private static void setVariable(String name, Sequence value) {
        CURRENT_SCOPE.get().set(name, value);
    }

    public static GroupExecutionState prepareForEachGroup(NodeStore store, int contextNode, String select,
                                                         String groupBy, String groupAdjacent,
                                                         String groupStartingWith, String groupEndingWith,
                                                         String[] sortSelects, String[] sortOrders, String[] sortDataTypes) {
        return prepareForEachGroup(store, contextNode, select, groupBy, groupAdjacent, groupStartingWith, groupEndingWith, null, null, false, sortSelects, sortOrders, sortDataTypes);
    }

    public static GroupExecutionState prepareForEachGroup(NodeStore store, int contextNode, String select,
                                                         String groupBy, String groupAdjacent,
                                                         String groupStartingWith, String groupEndingWith,
                                                         String collationUri, String defaultCollation,
                                                         String[] sortSelects, String[] sortOrders, String[] sortDataTypes) {
        return prepareForEachGroup(store, contextNode, select, groupBy, groupAdjacent, groupStartingWith, groupEndingWith, collationUri, defaultCollation, false, sortSelects, sortOrders, sortDataTypes);
    }

    public static GroupExecutionState prepareForEachGroup(NodeStore store, int contextNode, String select,
                                                         String groupBy, String groupAdjacent,
                                                         String groupStartingWith, String groupEndingWith,
                                                         String collationUri, String defaultCollation,
                                                         boolean composite,
                                                         String[] sortSelects, String[] sortOrders, String[] sortDataTypes) {
        int[] nodes = selectNodes(store, contextNode, select);
        if (nodes == null || nodes.length == 0) {
            return new GroupExecutionState(store, List.of());
        }


        String[] resolvedOrders = null;
        String[] resolvedDataTypes = null;
        if (sortSelects != null && sortSelects.length > 0) {
            resolvedOrders = new String[sortSelects.length];
            resolvedDataTypes = new String[sortSelects.length];
            for (int k = 0; k < sortSelects.length; k++) {
                String ord = (sortOrders != null && k < sortOrders.length && sortOrders[k] != null) ? sortOrders[k] : "ascending";
                if (ord.contains("{")) {
                    ord = evaluateAvt(store, contextNode, ord);
                }
                resolvedOrders[k] = ord;

                String dt = (sortDataTypes != null && k < sortDataTypes.length && sortDataTypes[k] != null) ? sortDataTypes[k] : "text";
                if (dt.contains("{")) {
                    dt = evaluateAvt(store, contextNode, dt);
                }
                resolvedDataTypes[k] = dt;
            }
        }

        if (collationUri != null && collationUri.contains("{")) {
            collationUri = evaluateAvt(store, contextNode, collationUri);
        }
        Collation collation = CollationRegistry.getCollation(collationUri != null ? collationUri : defaultCollation);

        List<GroupRecord> groupList = new ArrayList<>();
        Map<String, Sequence> vars = currentVariables();

        if (groupBy != null && !groupBy.isEmpty()) {
            XPathNode ast = getCompiledXPath(groupBy);
            for (int i = 0; i < nodes.length; i++) {
                int nodeId = nodes[i];
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, i + 1, nodes.length, vars);
                Sequence keySeq = XPathEvaluator.eval(ast, ctx);
                keySeq = XdmCoercion.atomize(keySeq);
                if (composite) {
                    GroupRecord target = null;
                    for (GroupRecord grp : groupList) {
                        if (groupingKeysMatch(grp.keySeq(), keySeq, collation)) {
                            target = grp;
                            break;
                        }
                    }
                    if (target == null) {
                        target = new GroupRecord(keySeq, new ArrayList<>());
                        groupList.add(target);
                    }
                    target.nodes().add(nodeId);
                } else {
                    if (keySeq.isEmpty()) {
                        continue;
                    }
                    SequenceIterator it = keySeq.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        Sequence singleKey = Sequence.of(item);
                        GroupRecord target = null;
                        for (GroupRecord grp : groupList) {
                            if (groupingKeysMatch(grp.keySeq(), singleKey, collation)) {
                                target = grp;
                                break;
                            }
                        }
                        if (target == null) {
                            target = new GroupRecord(singleKey, new ArrayList<>());
                            groupList.add(target);
                        }
                        target.nodes().add(nodeId);
                    }
                }
            }
        } else if (groupAdjacent != null && !groupAdjacent.isEmpty()) {
            XPathNode ast = getCompiledXPath(groupAdjacent);
            GroupRecord currentGroup = null;
            for (int i = 0; i < nodes.length; i++) {
                int nodeId = nodes[i];
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, i + 1, nodes.length, vars);
                Sequence keySeq = XPathEvaluator.eval(ast, ctx);
                keySeq = XdmCoercion.atomize(keySeq);
                if (!composite) {
                    if (keySeq.isEmpty() || keySeq.size() > 1) {
                        throw new XsltDynamicError("XTTE1100", "Result of evaluating group-adjacent expression must be exactly one item when composite=no, got " + keySeq.size());
                    }
                }
                if (currentGroup == null || !groupingKeysMatch(currentGroup.keySeq(), keySeq, collation)) {
                    currentGroup = new GroupRecord(keySeq, new ArrayList<>());
                    groupList.add(currentGroup);
                }
                currentGroup.nodes().add(nodeId);
            }
        } else if (groupStartingWith != null && !groupStartingWith.isEmpty()) {
            GroupRecord currentGroup = null;
            for (int nodeId : nodes) {
                if (matchesPattern(store, nodeId, groupStartingWith) || currentGroup == null) {
                    currentGroup = new GroupRecord(null, new ArrayList<>());
                    groupList.add(currentGroup);
                }
                currentGroup.nodes().add(nodeId);
            }
        } else if (groupEndingWith != null && !groupEndingWith.isEmpty()) {
            GroupRecord currentGroup = new GroupRecord(null, new ArrayList<>());
            groupList.add(currentGroup);
            for (int nodeId : nodes) {
                currentGroup.nodes().add(nodeId);
                if (matchesPattern(store, nodeId, groupEndingWith)) {
                    currentGroup = new GroupRecord(null, new ArrayList<>());
                    groupList.add(currentGroup);
                }
            }
            if (currentGroup.nodes().isEmpty()) {
                groupList.remove(groupList.size() - 1);
            }
        } else {
            List<Integer> all = new ArrayList<>(nodes.length);
            for (int n : nodes) all.add(n);
            groupList.add(new GroupRecord(null, all));
        }

        // Sorting groups if xsl:sort was supplied
        if (sortSelects != null && sortSelects.length > 0 && groupList.size() > 1) {
            int numKeys = sortSelects.length;
            int n = groupList.size();
            Object[][] keys = new Object[n][numKeys];

            for (int i = 0; i < n; i++) {
                GroupRecord grp = groupList.get(i);
                int initNode = grp.nodes().get(0);
                int[] nodeArr = grp.nodes().stream().mapToInt(Integer::intValue).toArray();
                pushGroupingContext(store, nodeArr, grp.keySeq());
                pushIteration(i + 1, n);
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, initNode, i + 1, n, vars);
                for (int k = 0; k < numKeys; k++) {
                    String sortSelect = sortSelects[k];
                    XPathNode sortAst = getCompiledXPath(sortSelect);
                    Sequence sortSeq = XPathEvaluator.eval(sortAst, ctx);
                    Item head = sortSeq.head();
                    String rawStr = head != null ? head.stringValue() : "";
                    String dataType = (resolvedDataTypes != null && k < resolvedDataTypes.length) ? resolvedDataTypes[k] : "text";
                    if ("number".equalsIgnoreCase(dataType)) {
                        try {
                            keys[i][k] = Double.parseDouble(rawStr.trim());
                        } catch (Exception e) {
                            keys[i][k] = Double.NaN;
                        }
                    } else if (head instanceof DateTimeValue || head instanceof DateValue || head instanceof TimeValue || head instanceof DurationValue) {
                        keys[i][k] = head;
                    } else {
                        keys[i][k] = rawStr;
                    }
                }
                popIteration();
                popGroupingContext();
            }

            Integer[] indices = new Integer[n];
            for (int i = 0; i < n; i++) indices[i] = i;

            final String[] finalOrders = resolvedOrders;
            Arrays.sort(indices, (i1, i2) -> {
                for (int k = 0; k < numKeys; k++) {
                    String order = finalOrders != null && k < finalOrders.length ? finalOrders[k] : "ascending";
                    boolean descending = "descending".equalsIgnoreCase(order);
                    Object v1 = keys[i1][k];
                    Object v2 = keys[i2][k];
                    int cmp = 0;
                    if (v1 instanceof Double d1 && v2 instanceof Double d2) {
                        if (Double.isNaN(d1) && Double.isNaN(d2)) cmp = 0;
                        else if (Double.isNaN(d1)) cmp = -1;
                        else if (Double.isNaN(d2)) cmp = 1;
                        else cmp = Double.compare(d1, d2);
                    } else if (v1 instanceof DateTimeValue dt1 && v2 instanceof DateTimeValue dt2) {
                        cmp = compareDateTimeValues(dt1, dt2);
                    } else if (v1 instanceof DateValue dv1 && v2 instanceof DateValue dv2) {
                        cmp = compareDateValues(dv1, dv2);
                    } else if (v1 instanceof TimeValue tv1 && v2 instanceof TimeValue tv2) {
                        cmp = compareTimeValues(tv1, tv2);
                    } else if (v1 instanceof DurationValue dur1 && v2 instanceof DurationValue dur2) {
                        cmp = compareDurations(dur1, dur2, "XTDE1030");
                    } else {
                        String s1 = v1 != null ? v1.toString() : "";
                        String s2 = v2 != null ? v2.toString() : "";
                        cmp = s1.compareTo(s2);
                    }
                    if (cmp != 0) {
                        return descending ? -cmp : cmp;
                    }
                }
                return Integer.compare(i1, i2);
            });

            List<GroupRecord> sortedList = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                sortedList.add(groupList.get(indices[i]));
            }
            groupList = sortedList;
        }

        return new GroupExecutionState(store, groupList);
    }

    private static boolean groupingKeysMatch(Sequence k1, Sequence k2, Collation collation) {
        if (k1 == null || k2 == null) return false;
        if (k1.size() != k2.size()) return false;
        for (int i = 0; i < k1.size(); i++) {
            if (!groupingItemsMatch(k1.itemAt(i), k2.itemAt(i), collation)) {
                return false;
            }
        }
        return true;
    }

    private static boolean groupingItemsMatch(Item it1, Item it2, Collation collation) {
        if (it1 == it2) return true;
        if (it1 == null || it2 == null) return false;

        // Double / Float
        if ((it1 instanceof DoubleValue || it1 instanceof FloatValue) && (it2 instanceof DoubleValue || it2 instanceof FloatValue)) {
            double d1 = toDouble(it1);
            double d2 = toDouble(it2);
            if (Double.isNaN(d1) && Double.isNaN(d2)) return true;
            if (Double.isNaN(d1) || Double.isNaN(d2)) return false;
            if (d1 == 0.0 && d2 == 0.0) return true;
            return Double.compare(d1, d2) == 0;
        }

        // Numeric
        if (isNumeric(it1) && isNumeric(it2)) {
            if (it1 instanceof DoubleValue || it1 instanceof FloatValue || it2 instanceof DoubleValue || it2 instanceof FloatValue) {
                if (it1 instanceof FloatValue && !(it2 instanceof DoubleValue)) {
                    float f1 = (float) toDouble(it1);
                    float f2 = (float) toDouble(it2);
                    if (Float.isNaN(f1) && Float.isNaN(f2)) return true;
                    if (Float.isNaN(f1) || Float.isNaN(f2)) return false;
                    if (f1 == 0.0f && f2 == 0.0f) return true;
                    return Float.compare(f1, f2) == 0;
                } else if (it2 instanceof FloatValue && !(it1 instanceof DoubleValue)) {
                    float f1 = (float) toDouble(it1);
                    float f2 = (float) toDouble(it2);
                    if (Float.isNaN(f1) && Float.isNaN(f2)) return true;
                    if (Float.isNaN(f1) || Float.isNaN(f2)) return false;
                    if (f1 == 0.0f && f2 == 0.0f) return true;
                    return Float.compare(f1, f2) == 0;
                }
                double d1 = toDouble(it1);
                double d2 = toDouble(it2);
                if (Double.isNaN(d1) && Double.isNaN(d2)) return true;
                if (Double.isNaN(d1) || Double.isNaN(d2)) return false;
                if (d1 == 0.0 && d2 == 0.0) return true;
                return Double.compare(d1, d2) == 0;
            }
            if (it1 instanceof IntegerItem iv1 && it2 instanceof IntegerItem iv2) {
                return NumericOperations.compare(iv1, iv2) == 0;
            }
            BigDecimal bd1 = toBigDecimal(it1);
            BigDecimal bd2 = toBigDecimal(it2);
            return bd1 != null && bd2 != null && bd1.compareTo(bd2) == 0;
        }

        // Strings / UntypedAtomic
        if (isStringOrUntyped(it1) && isStringOrUntyped(it2)) {
            String s1 = it1.stringValue();
            String s2 = it2.stringValue();
            if (collation != null) {
                return collation.compare(s1, s2) == 0;
            }
            return s1.equals(s2);
        }

        // Booleans
        if (it1 instanceof BooleanValue bv1 && it2 instanceof BooleanValue bv2) {
            return bv1.asBoolean() == bv2.asBoolean();
        }

        // Temporal
        if (it1 instanceof DateTimeValue dt1 && it2 instanceof DateTimeValue dt2) {
            return compareDateTimeValues(dt1, dt2) == 0;
        }
        if (it1 instanceof DateValue dv1 && it2 instanceof DateValue dv2) {
            return compareDateValues(dv1, dv2) == 0;
        }
        if (it1 instanceof TimeValue tv1 && it2 instanceof TimeValue tv2) {
            return compareTimeValues(tv1, tv2) == 0;
        }
        if (it1 instanceof DurationValue dur1 && it2 instanceof DurationValue dur2) {
            return compareDurations(dur1, dur2, "XTDE1030") == 0;
        }

        // QNames
        if (it1 instanceof QNameValue qn1 && it2 instanceof QNameValue qn2) {
            return Objects.equals(qn1.namespaceUri(), qn2.namespaceUri()) && Objects.equals(qn1.localName(), qn2.localName());
        }

        return false;
    }

    private static boolean isStringOrUntyped(Item it) {
        return it instanceof StringValue || it instanceof UntypedAtomic;
    }

    private static BigDecimal toBigDecimal(Item it) {
        if (it instanceof DecimalValue dv) {
            return dv.asBigDecimal();
        }
        if (it instanceof IntegerItem iv) {
            return new BigDecimal(iv.asBigInteger());
        }
        try {
            return new BigDecimal(it.stringValue().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static final ConcurrentHashMap<String, Map<String, String>> STYLESHEET_MODE_ON_NO_MATCH = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Map<String, String>> STYLESHEET_MODE_ON_MULTIPLE_MATCH = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> STYLESHEET_BACKWARDS_COMPATIBLE = new ConcurrentHashMap<>();

    private static final ThreadLocal<Deque<Boolean>> BACKWARDS_COMPATIBLE_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushBackwardsCompatible(boolean bc) {
        BACKWARDS_COMPATIBLE_STACK.get().push(bc);
    }

    public static void popBackwardsCompatible() {
        Deque<Boolean> stack = BACKWARDS_COMPATIBLE_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static void setInstructionBackwardsCompatible(boolean bc) {
        pushBackwardsCompatible(bc);
    }

    public static void clearInstructionBackwardsCompatible() {
        popBackwardsCompatible();
    }

    public static boolean isCurrentBackwardsCompatible() {
        Deque<Boolean> stack = BACKWARDS_COMPATIBLE_STACK.get();
        if (!stack.isEmpty()) {
            return stack.peek();
        }
        Stylesheet s = CURRENT_STYLESHEET.get();
        return s != null && s.isBackwardsCompatible();
    }

    public static void initStylesheetModes(String className, String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible) {
        STYLESHEET_BACKWARDS_COMPATIBLE.put(className, backwardsCompatible);
        Map<String, String> noMatchMap = new HashMap<>();
        Map<String, String> multipleMatchMap = new HashMap<>();
        if (modeNames != null) {
            for (int i = 0; i < modeNames.length; i++) {
                if (onNoMatches != null && i < onNoMatches.length) {
                    noMatchMap.put(modeNames[i], onNoMatches[i]);
                }
                if (onMultipleMatches != null && i < onMultipleMatches.length) {
                    multipleMatchMap.put(modeNames[i], onMultipleMatches[i]);
                }
            }
        }
        STYLESHEET_MODE_ON_NO_MATCH.put(className, noMatchMap);
        STYLESHEET_MODE_ON_MULTIPLE_MATCH.put(className, multipleMatchMap);
    }

    public static String normalizeMode(String mode) {
        return (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
    }

    public static String getModeOnMultipleMatch(String className, String mode) {
        if (Boolean.TRUE.equals(STYLESHEET_BACKWARDS_COMPATIBLE.get(className))) return "use-last";
        Map<String, String> map = STYLESHEET_MODE_ON_MULTIPLE_MATCH.get(className);
        if (map != null) {
            String effMode = (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
            String val = map.get(effMode);
            if (val != null) return val;
            if ("#default".equals(effMode)) {
                val = map.get("#unnamed");
                if (val != null) return val;
            }
        }
        return "use-last";
    }

    public static void raiseMultipleMatchError(String mode, int contextNode) {
        throw new XsltDynamicError("XTDE0540", "More than one template rule matches node " + contextNode + " in mode " + mode + " with the same highest priority");
    }

    public static String getModeOnNoMatch(String className, String mode) {
        Map<String, String> map = STYLESHEET_MODE_ON_NO_MATCH.get(className);
        if (map != null) {
            String effMode = (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode;
            String val = map.get(effMode);
            if (val != null) return val;
            if ("#default".equals(effMode)) {
                val = map.get("#unnamed");
                if (val != null) return val;
            }
        }
        return "text-only-copy";
    }

    public static void startElementShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        String uri = store.getNamePool().getUri(code);
        serializer.startElement(prefix, local, uri);
        if (uri != null && !uri.isEmpty()) {
            serializer.namespace(prefix, uri);
        }
    }

    public static void endElementShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        serializer.endElement(prefix, local);
    }

    public static void attributeShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        int code = store.getNameCode(contextNode);
        String local = store.getNamePool().getLocalName(code);
        String prefix = store.getNamePool().getPrefix(code);
        String fullName = (prefix != null && !prefix.isEmpty()) ? prefix + ":" + local : local;
        serializer.attribute(fullName, store.getRawValue(contextNode).toString());
    }

    public static void namespaceShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        int code = store.getNameCode(contextNode);
        String prefix = store.getNamePool().getLocalName(code);
        String uri = store.getRawValue(contextNode).toString();
        serializer.namespace(prefix, uri);
    }

    public static void commentShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        serializer.comment(store.getRawValue(contextNode));
    }

    public static void piShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        int code = store.getNameCode(contextNode);
        String target = store.getNamePool().getLocalName(code);
        serializer.processingInstruction(target, store.getRawValue(contextNode).toString());
    }

    public static void raiseNoMatchError(String mode, int contextNode) {
        throw new XsltDynamicError("XTDE0555", "No template rule matches node " + contextNode + " in mode " + mode);
    }

    public static String combineMessage(String selectMsg, String bodyMsg) {
        if (selectMsg == null || selectMsg.isEmpty()) {
            return bodyMsg != null ? bodyMsg : "";
        }
        if (bodyMsg == null || bodyMsg.isEmpty()) {
            return selectMsg;
        }
        return selectMsg + " " + bodyMsg;
    }

    public record AnalyzeStringSegment(boolean isMatch, String text, String[] groups, int synthId) {}

    public static List<AnalyzeStringSegment> prepareAnalyzeStringSegments(
            NodeStore store,
            int contextNode,
            String selectExpr,
            String regexAvt,
            String flagsAvt
    ) {
        if (selectExpr == null || selectExpr.isEmpty()) {
            return Collections.emptyList();
        }
        Sequence seq = evalSequence(store, contextNode, selectExpr);
        if (seq == null || seq.isEmpty()) {
            return Collections.emptyList();
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "select expression in xsl:analyze-string evaluated to a sequence of more than one item");
        }
        String inputStr = seq.head().stringValue();

        String regexStr = evaluateAvt(store, contextNode, regexAvt != null ? regexAvt : "");
        String flagsStr = (flagsAvt != null && !flagsAvt.isEmpty()) ? evaluateAvt(store, contextNode, flagsAvt) : "";

        if (regexStr.isEmpty()) {
            throw new XsltDynamicError("XTDE1150", "xsl:analyze-string regex must not be zero-length");
        }

        int patternFlags = 0;
        boolean quote = false;
        for (int i = 0; i < flagsStr.length(); i++) {
            char f = flagsStr.charAt(i);
            switch (f) {
                case 's' -> patternFlags |= Pattern.DOTALL;
                case 'm' -> patternFlags |= Pattern.MULTILINE;
                case 'i' -> {
                    patternFlags |= Pattern.CASE_INSENSITIVE;
                    patternFlags |= Pattern.UNICODE_CASE;
                }
                case 'x' -> patternFlags |= Pattern.COMMENTS;
                case 'q' -> quote = true;
                default -> throw new XsltDynamicError("XTDE1145", "Invalid regex flag: '" + f + "'");
            }
        }

        Pattern pattern;
        try {
            String translated = de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator.translate(regexStr, patternFlags);
            if (quote) {
                pattern = Pattern.compile(Pattern.quote(translated), patternFlags | Pattern.UNIX_LINES);
            } else {
                pattern = Pattern.compile(translated, patternFlags | Pattern.UNIX_LINES);
            }
        } catch (Exception e) {
            throw new XsltDynamicError("FORX0002", "Invalid regular expression: " + regexStr, e);
        }

        Matcher m = pattern.matcher(inputStr);

        List<AnalyzeStringSegment> segments = new ArrayList<>();
        int lastEnd = 0;

        while (m.find()) {
            if (m.start() > lastEnd) {
                String nonMatchText = inputStr.substring(lastEnd, m.start());
                int synthId = registerSyntheticItem(StringValue.of(nonMatchText));
                segments.add(new AnalyzeStringSegment(false, nonMatchText, new String[0], synthId));
            }
            int groupCount = m.groupCount();
            String[] groups = new String[groupCount + 1];
            for (int g = 0; g <= groupCount; g++) {
                groups[g] = m.group(g);
            }
            String matchText = m.group(0);
            int synthId = registerSyntheticItem(StringValue.of(matchText));
            segments.add(new AnalyzeStringSegment(true, matchText, groups, synthId));
            lastEnd = m.end();
        }

        if (lastEnd < inputStr.length()) {
            String nonMatchText = inputStr.substring(lastEnd);
            int synthId = registerSyntheticItem(StringValue.of(nonMatchText));
            segments.add(new AnalyzeStringSegment(false, nonMatchText, new String[0], synthId));
        }

        return segments;
    }

    public static void executeAnalyzeString(
            NodeStore store,
            int contextNode,
            String selectExpr,
            String regexAvt,
            String flagsAvt,
            List<XsltInstruction> matching,
            List<XsltInstruction> nonMatching,
            XmlSerializer serializer,
            List<Item> resultItems
    ) {
        List<AnalyzeStringSegment> segments = prepareAnalyzeStringSegments(store, contextNode, selectExpr, regexAvt, flagsAvt);
        int totalSegments = segments.size();
        for (int i = 0; i < totalSegments; i++) {
            AnalyzeStringSegment seg = segments.get(i);
            pushIteration(i + 1, totalSegments);
            pushScope();
            pushRegexGroups(seg.groups());
            try {
                List<XsltInstruction> branch = seg.isMatch() ? matching : nonMatching;
                if (branch != null && !branch.isEmpty()) {
                    if (resultItems != null) {
                        evaluateFunctionInstructions(store, seg.synthId(), branch, resultItems);
                    }
                }
            } finally {
                popRegexGroups();
                popScope();
                popIteration();
            }
        }
    }

    public static final class IterateScope {
        final Map<String, Sequence> currentParams = new HashMap<>();
        final Map<String, Sequence> nextParams = new HashMap<>();
        boolean breakTriggered = false;
    }

    private static final ThreadLocal<Deque<IterateScope>> ITERATE_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushIterateScope() {
        ITERATE_STACK.get().push(new IterateScope());
    }

    public static void popIterateScope() {
        ITERATE_STACK.get().pop();
    }

    public static void bindIterateParam(NodeStore store, int contextNode, String name, String select) {
        Sequence val = evalSequence(store, contextNode, select);
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.currentParams.put(name, val);
            scope.nextParams.put(name, val);
        }
    }

    public static void bindIterateParamLiteral(String name, String value) {
        Sequence val = (value == null || value.isEmpty()) ? Sequence.empty() : StringValue.of(value);
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.currentParams.put(name, val);
            scope.nextParams.put(name, val);
        }
    }

    public static void setNextIterateParam(NodeStore store, int contextNode, String name, String select) {
        Sequence val = evalSequence(store, contextNode, select);
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.nextParams.put(name, val);
        }
    }

    public static void setNextIterateParamLiteral(String name, String value) {
        Sequence val = (value == null || value.isEmpty()) ? Sequence.empty() : StringValue.of(value);
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.nextParams.put(name, val);
        }
    }

    public static void advanceIterateParams() {
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.currentParams.putAll(scope.nextParams);
        }
    }

    public static void enterIterateBody() {
        enterFocusReset();
        pushScope();
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            for (Map.Entry<String, Sequence> entry : scope.currentParams.entrySet()) {
                bindVariableValue(entry.getKey(), entry.getValue());
            }
        }
    }

    public static void bindVariableValue(String name, Sequence val) {
        if (CURRENT_SCOPE.get() == GLOBAL_SCOPE.get() && CURRENT_SCOPE.get().get(name) != null) {
            return;
        }
        CURRENT_SCOPE.get().set(name, val);
        int colon = name.indexOf(':');
        if (colon > 0) {
            CURRENT_SCOPE.get().set(name.substring(colon + 1), val);
        }
    }

    public static void exitIterateBody() {
        popScope();
        exitFocusReset();
    }

    public static void triggerIterateBreak() {
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.breakTriggered = true;
        }
    }

    public static boolean isIterateBreak() {
        IterateScope scope = ITERATE_STACK.get().peek();
        return scope != null && scope.breakTriggered;
    }

    public static void clearIterateBreak() {
        IterateScope scope = ITERATE_STACK.get().peek();
        if (scope != null) {
            scope.breakTriggered = false;
        }
    }

    public static String bindErrorVariables(Throwable t) {
        String msg = t != null ? t.getMessage() : "";
        if (msg == null) msg = "";
        String code = "Q{http://www.w3.org/2005/xqt-errors}FOER0000";
        String desc = msg;
        Sequence errVal = Sequence.empty();
        Sequence errMod = Sequence.empty();
        Sequence errLine = Sequence.empty();
        Sequence errCol = Sequence.empty();

        if (t instanceof XsltException xe) {
            String rawCode = xe.errorCode();
            if (rawCode == null && xe.code() != null) rawCode = xe.code().localName();
            if (rawCode != null) {
                code = rawCode;
            }
            if (xe.errorObject() != null && !xe.errorObject().isEmpty()) {
                errVal = xe.errorObject();
            }
            if (xe.location() != null && xe.location().isKnown()) {
                if (xe.location().moduleUri() != null && !xe.location().moduleUri().isEmpty()) {
                    errMod = Sequence.of(StringValue.of(xe.location().moduleUri()));
                }
                if (xe.location().line() >= 0) {
                    errLine = Sequence.of(IntegerValue.of(xe.location().line()));
                }
                if (xe.location().column() >= 0) {
                    errCol = Sequence.of(IntegerValue.of(xe.location().column()));
                }
            }
            desc = t.getMessage();
            if (desc != null && rawCode != null) {
                if (desc.startsWith("[" + rawCode + "] ")) {
                    desc = desc.substring(rawCode.length() + 3).trim();
                } else if (desc.startsWith(rawCode + ": ")) {
                    desc = desc.substring(rawCode.length() + 2).trim();
                } else if (desc.contains("[" + rawCode + "] ")) {
                    int idx = desc.indexOf("[" + rawCode + "] ");
                    desc = desc.substring(idx + rawCode.length() + 3).trim();
                }
            }
        } else {
            int colonIdx = msg.indexOf(':');
            if (colonIdx > 0) {
                String candidateCode = msg.substring(0, colonIdx).trim();
                if (!candidateCode.contains(" ") && candidateCode.length() < 50) {
                    code = candidateCode;
                    desc = msg.substring(colonIdx + 1).trim();
                }
            }
        }
        QNameValue qname;
        if (code.startsWith("Q{") && code.contains("}")) {
            int closeIdx = code.indexOf('}');
            String uri = code.substring(2, closeIdx);
            String local = code.substring(closeIdx + 1);
            qname = QNameValue.of("", uri, local);
        } else if (code.contains(":")) {
            int idx = code.indexOf(':');
            String pfx = code.substring(0, idx);
            String local = code.substring(idx + 1);
            qname = QNameValue.of(pfx, "err".equals(pfx) ? "http://www.w3.org/2005/xqt-errors" : "", local);
        } else {
            qname = QNameValue.of("", "", code);
        }
        Sequence qnameSeq = Sequence.of(qname);
        Sequence descSeq = Sequence.of(StringValue.of(desc));
        for (String pfx : new String[]{"err:", "Q{http://www.w3.org/2005/xqt-errors}", ""}) {
            CURRENT_SCOPE.get().set(pfx + "code", qnameSeq);
            CURRENT_SCOPE.get().set(pfx + "description", descSeq);
            CURRENT_SCOPE.get().set(pfx + "value", errVal);
            CURRENT_SCOPE.get().set(pfx + "module", errMod);
            CURRENT_SCOPE.get().set(pfx + "line-number", errLine);
            CURRENT_SCOPE.get().set(pfx + "column-number", errCol);
            CURRENT_SCOPE.get().set(pfx + "additional", Sequence.empty());
        }
        return code;
    }

    public static boolean matchesErrorCode(String errorCode, String errorsPattern) {
        if (errorsPattern == null || errorsPattern.isEmpty() || "*".equals(errorsPattern.trim())) {
            return true;
        }
        String[] tokens = errorsPattern.split("\s+");
        for (String token : tokens) {
            if ("*".equals(token)) return true;
            if (token.equals(errorCode)) return true;
            if (errorCode != null) {
                if (errorCode.endsWith("}" + token) || errorCode.endsWith(":" + token) || errorCode.equals(token)) {
                    return true;
                }
                if (token.endsWith("}" + errorCode) || token.endsWith(":" + errorCode)) {
                    return true;
                }
                if (token.startsWith("*:") && (errorCode.endsWith("}" + token.substring(2)) || errorCode.endsWith(":" + token.substring(2)) || errorCode.equals(token.substring(2)))) {
                    return true;
                }
                if (token.endsWith(":*")) {
                    return true;
                }
            }
        }
        return false;
    }

    public static java.io.StringWriter createBufferingWriter() {
        return new java.io.StringWriter();
    }

    public static XmlSerializer createBufferingSerializer(java.io.StringWriter sw) {
        de.lyca.dagny.runtime.serializer.OutputProperties p = resolveCurrentOutputProperties();
        de.lyca.dagny.runtime.serializer.OutputProperties sanitized = new de.lyca.dagny.runtime.serializer.OutputProperties(
                p.method(),
                p.byteOrderMark(),
                p.cdataSectionElements(),
                p.doctypePublic(),
                p.doctypeSystem(),
                p.encoding(),
                p.indent(),
                p.mediaType(),
                true,
                p.standalone(),
                p.version(),
                p.characterMaps(),
                p.escapeUriAttributes(),
                p.isMethodExplicit(),
                p.includeContentType()
        );
        return new XmlSerializer(sw, sanitized);
    }

    public static void flushBufferingSerializer(XmlSerializer target, java.io.StringWriter sw) {
        if (target != null && sw != null) {
            target.characters(sw.toString(), true);
        }
    }

    public static void raiseUnsupportedInstruction(String name) {
        throw new XsltDynamicError("XTDE1450", "Unknown instruction executed without fallback: " + name);
    }

    public static String evaluateMessage(NodeStore store, int contextNode, String expr) {
        Sequence seq = evalSequence(store, contextNode, expr);
        if (seq == null || seq.isEmpty()) {
            return "";
        }
        return formatSequenceForMessage(seq);
    }

    public static String formatItemForMessage(Item item) {
        if (item == null) return "";
        if (item instanceof MapItem map) {
            StringBuilder sb = new StringBuilder("map{");
            boolean first = true;
            for (var entry : map.asMap().entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(formatItemForMessage(entry.getKey())).append(": ");
                sb.append(formatSequenceForMessage(entry.getValue()));
            }
            sb.append("}");
            return sb.toString();
        }
        if (item instanceof ArrayItem arr) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Sequence mem : arr.members()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(formatSequenceForMessage(mem));
            }
            sb.append("]");
            return sb.toString();
        }
        if (item instanceof FunctionItem fn) {
            return "(function#" + fn.arity() + ")";
        }
        try {
            return item.stringValue();
        } catch (XsltTypeError e) {
            return item.toString();
        }
    }

    public static String formatSequenceForMessage(Sequence seq) {
        if (seq == null || seq.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (!first) sb.append(" ");
            first = false;
            sb.append(formatItemForMessage(it.next()));
        }
        return sb.toString();
    }

    public static void emitMessage(String message, String terminate, String errorCode) {
        RECORDED_MESSAGES.get().add(message != null ? message : "");
        String t = terminate != null ? terminate.trim() : "no";
        boolean isTerminate;
        if ("yes".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "1".equals(t)) {
            isTerminate = true;
        } else if ("no".equalsIgnoreCase(t) || "false".equalsIgnoreCase(t) || "0".equals(t)) {
            isTerminate = false;
        } else {
            throw new XsltDynamicError("XTDE0030", "Invalid terminate value for xsl:message: " + terminate);
        }
        if (isTerminate) {
            String code = "Q{http://www.w3.org/2005/xqt-errors}XTMM9000";
            if (errorCode != null && !errorCode.isBlank() && isValidQNameOrEQName(errorCode)) {
                code = errorCode.trim();
            }
            throw new XsltDynamicError(code, message);
        } else {
            System.err.println("[xsl:message] " + (message != null ? message : ""));
        }
    }


    private static final ThreadLocal<de.lyca.dagny.runtime.serializer.ResultDocumentHandler> CURRENT_RESULT_DOCUMENT_HANDLER = new ThreadLocal<>();
    private static final Map<String, de.lyca.dagny.compiler.xslt.model.Stylesheet> REGISTERED_STYLESHEETS = new java.util.concurrent.ConcurrentHashMap<>();

    private static final Map<String, de.lyca.dagny.runtime.loader.WhitespaceFilter> STYLESHEET_WHITESPACE_FILTERS = new ConcurrentHashMap<>();

    public static void registerWhitespaceFilter(String className, de.lyca.dagny.runtime.loader.WhitespaceFilter filter) {
        if (filter != null) {
            STYLESHEET_WHITESPACE_FILTERS.put(className, filter);
        }
    }

    public static de.lyca.dagny.runtime.loader.WhitespaceFilter getWhitespaceFilter(String className) {
        return STYLESHEET_WHITESPACE_FILTERS.get(className);
    }

    public static void registerStylesheet(String className, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet) {
        if (stylesheet != null) {
            REGISTERED_STYLESHEETS.put(className, stylesheet);
            for (var tr : stylesheet.templates()) {
                if (tr.patternAst() != null) {
                    String key = (tr.xpathDefaultNamespace() != null ? tr.xpathDefaultNamespace() + "#" : "") + tr.matchPattern();
                    COMPILED_PATTERNS.put(key, tr.patternAst());
                }
            }
        }
    }

    public static void initStylesheet(String className) {
        Stylesheet sheet = REGISTERED_STYLESHEETS.get(className);
        CURRENT_STYLESHEET.set(sheet);
        if (sheet != null) {
            de.lyca.dagny.runtime.fn.BuiltInFunctions.DEFAULT_BASE_URI.set(sheet.baseUri());
            if (sheet.stylesheetStore() != null) {
                CURRENT_STYLESHEET_STORE.set(sheet.stylesheetStore());
            }
            BuiltInFunctions.DECIMAL_FORMAT_RESOLVER.set(name -> {
                var df = sheet.findDecimalFormat(name, sheet.namespaces());
                return df != null ? df.toSymbolsDefinition() : null;
            });
        }
    }

    private static final ThreadLocal<CompiledStylesheet> ACTIVE_COMPILED_STYLESHEET = new ThreadLocal<>();

    public static void setActiveStylesheet(CompiledStylesheet stylesheet) {
        ACTIVE_COMPILED_STYLESHEET.set(stylesheet);
    }

    public static CompiledStylesheet getActiveStylesheet() {
        return ACTIVE_COMPILED_STYLESHEET.get();
    }

    private static final ThreadLocal<de.lyca.dagny.compiler.xslt.model.Stylesheet> CURRENT_STYLESHEET = new ThreadLocal<>();
    private static final ThreadLocal<XmlSerializer> PRIMARY_SERIALIZER = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> PRIMARY_WRITTEN_BY_RESULT_DOC = ThreadLocal.withInitial(() -> false);
    private static final ThreadLocal<Deque<String>> CURRENT_RESULT_DOC_URI = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<XmlSerializer>> SERIALIZER_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Integer> TEMPORARY_OUTPUT_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<String> BASE_OUTPUT_URI = new ThreadLocal<>();

    public static void setBaseOutputUri(String uri) {
        BASE_OUTPUT_URI.set(uri);
    }

    public static String getBaseOutputUri() {
        return BASE_OUTPUT_URI.get();
    }

    public static void setCurrentResultDocumentHandler(de.lyca.dagny.runtime.serializer.ResultDocumentHandler handler) {
        CURRENT_RESULT_DOCUMENT_HANDLER.set(handler);
    }

    public static void setCurrentStylesheet(de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet) {
        CURRENT_STYLESHEET.set(stylesheet);
        BACKWARDS_COMPATIBLE_STACK.remove();
        if (stylesheet != null) {
            de.lyca.dagny.runtime.fn.BuiltInFunctions.DEFAULT_BASE_URI.set(stylesheet.baseUri());
            BuiltInFunctions.DECIMAL_FORMAT_RESOLVER.set(name -> {
                var df = stylesheet.findDecimalFormat(name, stylesheet.namespaces());
                return df != null ? df.toSymbolsDefinition() : null;
            });
            BuiltInFunctions.CURRENT_OUTPUT_URI_SUPPLIER.set(BytecodeRuntimeHelper::currentResultDocument);
            BuiltInFunctions.CURRENT_MERGE_GROUP_RESOLVER.set(BytecodeRuntimeHelper::getCurrentMergeGroup);
            BuiltInFunctions.CURRENT_MERGE_KEY_SUPPLIER.set(BytecodeRuntimeHelper::getCurrentMergeKey);
            BuiltInFunctions.CURRENT_GROUP_SUPPLIER.set(BytecodeRuntimeHelper::getCurrentGroup);
            BuiltInFunctions.CURRENT_GROUPING_KEY_SUPPLIER.set(BytecodeRuntimeHelper::getCurrentGroupingKey);
        }
    }

    public static void setPrimarySerializer(XmlSerializer serializer) {
        PRIMARY_SERIALIZER.set(serializer);
        PRIMARY_WRITTEN_BY_RESULT_DOC.set(false);
    }

    public static XmlSerializer getPrimarySerializer() {
        return PRIMARY_SERIALIZER.get();
    }

    public static void setPrimaryWrittenByResultDoc(boolean b) {
        PRIMARY_WRITTEN_BY_RESULT_DOC.set(b);
    }

    public static void enterTemporaryOutputState() {
        TEMPORARY_OUTPUT_DEPTH.set(TEMPORARY_OUTPUT_DEPTH.get() + 1);
    }

    public static void exitTemporaryOutputState() {
        TEMPORARY_OUTPUT_DEPTH.set(Math.max(0, TEMPORARY_OUTPUT_DEPTH.get() - 1));
    }

    public static boolean isTemporaryOutputState() {
        return TEMPORARY_OUTPUT_DEPTH.get() > 0;
    }

    public static Sequence currentResultDocument() {
        if (isTemporaryOutputState()) {
            return Sequence.empty();
        }
        if (CURRENT_RESULT_DOC_URI.get().isEmpty()) {
            String base = BASE_OUTPUT_URI.get();
            return base != null && !base.isEmpty() ? StringValue.of(base) : Sequence.empty();
        }
        String uri = CURRENT_RESULT_DOC_URI.get().peek();
        if (uri == null || uri.isEmpty()) {
            return Sequence.empty();
        }
        return StringValue.of(uri);
    }

        private static String evalAvtOpt(NodeStore store, int contextNode, String avtPattern) {
        if (avtPattern == null) return null;
        return evaluateAvt(store, contextNode, avtPattern);
    }

    private static Map<String, String> resolveMergedCharMaps(Map<String, String> baseMaps, String useCharacterMaps, de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet) {
        if (useCharacterMaps == null || useCharacterMaps.isBlank() || stylesheet == null) {
            return baseMaps;
        }
        Map<String, String> extra = stylesheet.resolveCharacterMaps(Arrays.asList(useCharacterMaps.trim().split("\s+")));
        if (extra == null || extra.isEmpty()) {
            return baseMaps;
        }
        Map<String, String> merged = new HashMap<>(baseMaps != null ? baseMaps : Map.of());
        merged.putAll(extra);
        return merged;
    }

    private static String normalizeStandalone(String s) {
        if (s == null) return null;
        String t = s.trim();
        if ("yes".equals(t) || "true".equals(t) || "1".equals(t)) return "yes";
        if ("no".equals(t) || "false".equals(t) || "0".equals(t)) return "no";
        if ("omit".equals(t)) return "omit";
        throw new XsltDynamicError("SEPM0016", "Invalid standalone value: " + s);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            String hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr
    ) {
        return pushResultDocument(currentSerializer, store, contextNode, hrefAvt, formatAvt, methodAvt, indentAvt,
                omitXmlDeclAvt, encodingAvt, byteOrderMarkAvt, cdataSectionElementsAvt, doctypePublicAvt, doctypeSystemAvt,
                mediaTypeAvt, standaloneAvt, outputVersionAvt, useCharacterMaps, inScopeNsStr, null, null);
    }

    private static boolean isValidBoolean(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "yes".equalsIgnoreCase(t) || "no".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "false".equalsIgnoreCase(t) || "1".equals(t) || "0".equals(t);
    }

    public static XmlSerializer pushResultDocument(
            XmlSerializer currentSerializer,
            NodeStore store,
            int contextNode,
            String hrefAvt,
            String formatAvt,
            String methodAvt,
            String indentAvt,
            String omitXmlDeclAvt,
            String encodingAvt,
            String byteOrderMarkAvt,
            String cdataSectionElementsAvt,
            String doctypePublicAvt,
            String doctypeSystemAvt,
            String mediaTypeAvt,
            String standaloneAvt,
            String outputVersionAvt,
            String useCharacterMaps,
            String inScopeNsStr,
            String htmlVersionAvt,
            String allowDuplicateNamesAvt
    ) {
        if (currentSerializer instanceof CaptureSerializer || isTemporaryOutputState()) {
            throw new XsltDynamicError("XTDE1480", "Cannot evaluate xsl:result-document in temporary output state");
        }

        String href = evalAvtOpt(store, contextNode, hrefAvt);
        if (href != null) href = href.trim();

        String format = evalAvtOpt(store, contextNode, formatAvt);
        if (format != null) format = format.trim();

        Map<String, String> inScopeNs = new HashMap<>();
        if (inScopeNsStr != null && !inScopeNsStr.isBlank()) {
            for (String pair : inScopeNsStr.split(" ")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    inScopeNs.put(pair.substring(0, eq), pair.substring(eq + 1));
                }
            }
        }

        de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet = CURRENT_STYLESHEET.get();
        if (format != null && !format.isEmpty() && stylesheet != null) {
            String resolvedFormat = stylesheet.resolveNamedOutputFormat(format, inScopeNs);
            if (resolvedFormat == null) {
                throw new XsltDynamicError("XTSE1460", "Unknown output format: " + format);
            }
            format = resolvedFormat;
        }

        de.lyca.dagny.runtime.serializer.OutputProperties baseProps = stylesheet != null ? stylesheet.effectiveOutputProperties(format) : de.lyca.dagny.runtime.serializer.OutputProperties.DEFAULT;

        String method = evalAvtOpt(store, contextNode, methodAvt);
        String indent = evalAvtOpt(store, contextNode, indentAvt);
        String omitXmlDecl = evalAvtOpt(store, contextNode, omitXmlDeclAvt);
        String encoding = evalAvtOpt(store, contextNode, encodingAvt);
        String byteOrderMark = evalAvtOpt(store, contextNode, byteOrderMarkAvt);
        String cdataElementsStr = evalAvtOpt(store, contextNode, cdataSectionElementsAvt);
        String doctypePublic = evalAvtOpt(store, contextNode, doctypePublicAvt);
        String doctypeSystem = evalAvtOpt(store, contextNode, doctypeSystemAvt);
        String mediaType = evalAvtOpt(store, contextNode, mediaTypeAvt);
        String standalone = evalAvtOpt(store, contextNode, standaloneAvt);
        String outputVersion = evalAvtOpt(store, contextNode, outputVersionAvt);

        Set<String> cdataElements = baseProps.cdataSectionElements();
        if (cdataElementsStr != null && !cdataElementsStr.isBlank()) {
            cdataElements = new HashSet<>(cdataElements);
            for (String qn : cdataElementsStr.trim().split("\s+")) {
                if (!qn.isEmpty()) cdataElements.add(qn);
            }
        }

        if (indent != null && !isValidBoolean(indent)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for indent: " + indent);
        }
        if (omitXmlDecl != null && !isValidBoolean(omitXmlDecl)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for omit-xml-declaration: " + omitXmlDecl);
        }
        if (byteOrderMark != null && !isValidBoolean(byteOrderMark)) {
            throw new XsltDynamicError("SEPM0016", "Invalid boolean value for byte-order-mark: " + byteOrderMark);
        }
        if (doctypePublic != null && !de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
            throw new XsltDynamicError("SEPM0016", "Invalid doctype-public in result-document: " + doctypePublic);
        }

        String htmlVersion = evalAvtOpt(store, contextNode, htmlVersionAvt);
        if (htmlVersion != null) {
            htmlVersion = htmlVersion.trim();
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        } else {
            htmlVersion = baseProps.htmlVersion();
        }

        String allowDuplicateNames = evalAvtOpt(store, contextNode, allowDuplicateNamesAvt);
        boolean allowDup;
        if (allowDuplicateNames != null) {
            if (!isValidBoolean(allowDuplicateNames)) {
                throw new XsltDynamicError("SEPM0016", "Invalid boolean value for allow-duplicate-names: " + allowDuplicateNames);
            }
            allowDup = isTruthy(allowDuplicateNames);
        } else {
            allowDup = baseProps.allowDuplicateNames();
        }

        de.lyca.dagny.runtime.serializer.OutputProperties effectiveProps = new de.lyca.dagny.runtime.serializer.OutputProperties(
                method != null && !method.isBlank() ? method.trim() : baseProps.method(),
                byteOrderMark != null ? isTruthy(byteOrderMark) : baseProps.byteOrderMark(),
                cdataElements,
                doctypePublic != null ? doctypePublic : baseProps.doctypePublic(),
                doctypeSystem != null ? doctypeSystem : baseProps.doctypeSystem(),
                encoding != null && !encoding.isBlank() ? encoding.trim() : baseProps.encoding(),
                indent != null ? isTruthy(indent) : baseProps.indent(),
                mediaType != null ? mediaType.trim() : baseProps.mediaType(),
                omitXmlDecl != null ? isTruthy(omitXmlDecl) : (format != null ? baseProps.omitXmlDeclaration() : false),
                standalone != null ? normalizeStandalone(standalone.trim()) : baseProps.standalone(),
                outputVersion != null ? outputVersion.trim() : baseProps.version(),
                resolveMergedCharMaps(baseProps.characterMaps(), useCharacterMaps, stylesheet),
                baseProps.escapeUriAttributes(),
                method != null || baseProps.isMethodExplicit(),
                baseProps.includeContentType(),
                htmlVersion,
                allowDup
        );

        SERIALIZER_STACK.get().push(currentSerializer);

        if (href == null || href.isEmpty()) {
            XmlSerializer primary = PRIMARY_SERIALIZER.get();
            if (primary == null) {
                primary = currentSerializer;
            }
            if (Boolean.TRUE.equals(PRIMARY_WRITTEN_BY_RESULT_DOC.get()) || (primary != null && primary.hasWrittenContent())) {
                throw new XsltDynamicError("XTDE1490", "Primary result destination has already received output or an xsl:result-document instruction has already written to it");
            }
            PRIMARY_WRITTEN_BY_RESULT_DOC.set(true);
            if (primary != null) {
                primary.setProperties(effectiveProps);
            }
            CURRENT_RESULT_DOC_URI.get().push("");
            return primary;
        } else {
            de.lyca.dagny.runtime.serializer.ResultDocumentHandler handler = CURRENT_RESULT_DOCUMENT_HANDLER.get();
            if (handler == null) {
                handler = new de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler();
                CURRENT_RESULT_DOCUMENT_HANDLER.set(handler);
            }
            try {
                String effectiveUri = href;
                if (href != null && !href.isEmpty()) {
                    try {
                        java.net.URI u = java.net.URI.create(href);
                        if (!u.isAbsolute()) {
                            String base = BASE_OUTPUT_URI.get();
                            if (base != null && !base.isEmpty()) {
                                effectiveUri = java.net.URI.create(base).resolve(u).toString();
                            }
                        }
                    } catch (Exception ignored) {}
                }
                XmlSerializer secondary = handler.openResultDocument(effectiveUri, effectiveProps);
                CURRENT_RESULT_DOC_URI.get().push(effectiveUri);
                return secondary;
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    private static boolean isTruthy(String s) {
        if (s == null) return false;
        String t = s.trim();
        return "yes".equalsIgnoreCase(t) || "true".equalsIgnoreCase(t) || "1".equals(t);
    }

    public static XmlSerializer popResultDocument(XmlSerializer currentSerializer, NodeStore store, int contextNode, String hrefAvt) {
        String uri = !CURRENT_RESULT_DOC_URI.get().isEmpty() ? CURRENT_RESULT_DOC_URI.get().pop() : "";
        if (uri != null && !uri.isEmpty()) {
            de.lyca.dagny.runtime.serializer.ResultDocumentHandler handler = CURRENT_RESULT_DOCUMENT_HANDLER.get();
            if (handler != null) {
                try {
                    handler.closeResultDocument(uri, currentSerializer);
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        } else {
            if (currentSerializer != null) {
                currentSerializer.ensureDocumentEnded();
            }
        }
        return !SERIALIZER_STACK.get().isEmpty() ? SERIALIZER_STACK.get().pop() : currentSerializer;
    }

    public static XmlSerializer openResultDocument(NodeStore store, int contextNode, String hrefAvt, String format, String method, String indent, String omitXmlDecl, String encoding) {
        String href = evaluateAvt(store, contextNode, hrefAvt);
        de.lyca.dagny.compiler.xslt.model.Stylesheet stylesheet = CURRENT_STYLESHEET.get();
        de.lyca.dagny.runtime.serializer.OutputProperties baseProps = stylesheet != null ? stylesheet.effectiveOutputProperties(format) : de.lyca.dagny.runtime.serializer.OutputProperties.DEFAULT;

        de.lyca.dagny.runtime.serializer.OutputProperties effectiveProps = new de.lyca.dagny.runtime.serializer.OutputProperties(
                method != null ? method : baseProps.method(),
                baseProps.byteOrderMark(),
                baseProps.cdataSectionElements(),
                baseProps.doctypePublic(),
                baseProps.doctypeSystem(),
                encoding != null ? encoding : baseProps.encoding(),
                indent != null ? "yes".equalsIgnoreCase(indent) : baseProps.indent(),
                baseProps.mediaType(),
                omitXmlDecl != null ? "yes".equalsIgnoreCase(omitXmlDecl) : (format != null ? baseProps.omitXmlDeclaration() : false),
                baseProps.standalone(),
                baseProps.version(),
                baseProps.characterMaps(),
                baseProps.escapeUriAttributes(),
                method != null || baseProps.isMethodExplicit()
        );

        de.lyca.dagny.runtime.serializer.ResultDocumentHandler handler = CURRENT_RESULT_DOCUMENT_HANDLER.get();
        if (handler == null) {
            handler = new de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler();
            CURRENT_RESULT_DOCUMENT_HANDLER.set(handler);
        }
        try {
            return handler.openResultDocument(href, effectiveProps);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    public static void closeResultDocument(NodeStore store, int contextNode, String hrefAvt, XmlSerializer serializer) {
        String href = evaluateAvt(store, contextNode, hrefAvt);
        de.lyca.dagny.runtime.serializer.ResultDocumentHandler handler = CURRENT_RESULT_DOCUMENT_HANDLER.get();
        if (handler != null) {
            try {
                handler.closeResultDocument(href, serializer);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     String valueExpr, String selectExpr, String level,
                                     String countPattern, String fromPattern,
                                     String formatAvt, String langAvt, String letterValueAvt,
                                     String ordinalAvt, String startAtAvt,
                                     String groupingSeparatorAvt, String groupingSizeAvt) {
        executeNumber(serializer, store, contextNode, valueExpr, selectExpr, level, countPattern, fromPattern,
                formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, false);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     String valueExpr, String selectExpr, String level,
                                     String countPattern, String fromPattern,
                                     String formatAvt, String langAvt, String letterValueAvt,
                                     String ordinalAvt, String startAtAvt,
                                     String groupingSeparatorAvt, String groupingSizeAvt,
                                     boolean backwardsCompatible) {
        String lang = (langAvt != null && !langAvt.isBlank()) ? evaluateAvt(store, contextNode, langAvt) : null;
        if (lang != null && !lang.isEmpty() && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
            throw new XsltDynamicError("XTDE0030", "Attribute 'lang' on <xsl:number> must be a valid language code: " + lang);
        }

        String startAt = (startAtAvt != null && !startAtAvt.isBlank()) ? evaluateAvt(store, contextNode, startAtAvt) : null;
        if (startAt != null && !startAt.isBlank()) {
            String[] tokens = startAt.trim().split("\\s+");
            for (String tok : tokens) {
                if (!tok.matches("^[+-]?\\d+$")) {
                    throw new XsltDynamicError("XTDE0030", "Attribute 'start-at' on <xsl:number> must be a whitespace-separated list of integers: " + startAt);
                }
            }
        }

        String letterValue = (letterValueAvt != null && !letterValueAvt.isBlank()) ? evaluateAvt(store, contextNode, letterValueAvt) : null;
        String ordinal = (ordinalAvt != null && !ordinalAvt.isBlank()) ? evaluateAvt(store, contextNode, ordinalAvt) : null;
        String format = (formatAvt != null && !formatAvt.isBlank()) ? evaluateAvt(store, contextNode, formatAvt) : "1";
        String groupingSep = (groupingSeparatorAvt != null && !groupingSeparatorAvt.isBlank()) ? evaluateAvt(store, contextNode, groupingSeparatorAvt) : null;
        String groupingSize = (groupingSizeAvt != null && !groupingSizeAvt.isBlank()) ? evaluateAvt(store, contextNode, groupingSizeAvt) : null;

        List<BigInteger> numbers = new ArrayList<>();
        Map<String, Sequence> vars = currentVariables();

        if (valueExpr != null && !valueExpr.isBlank()) {
            XPathNode ast = COMPILED_XPATHS.computeIfAbsent(valueExpr, XPathParser::parse);
            Sequence seq = XPathEvaluator.eval(ast, store, contextNode, vars);
            if (backwardsCompatible) {
                if (seq.isEmpty()) {
                    serializer.characters("NaN", false);
                    recordTemplateText("NaN");
                    return;
                }
                for (int i = 0; i < seq.size(); i++) {
                    Item item = seq.itemAt(i);
                    double d = Double.NaN;
                    try {
                        d = Double.parseDouble(item.stringValue().trim());
                    } catch (Exception ignored) {}
                    if (Double.isNaN(d) || Double.isInfinite(d) || Math.round(d) < 0) {
                        serializer.characters("NaN", false);
                        recordTemplateText("NaN");
                        return;
                    }
                    numbers.add(BigInteger.valueOf(Math.round(d)));
                }
            } else {
                for (int i = 0; i < seq.size(); i++) {
                    Item item = seq.itemAt(i);
                    String s = item.stringValue().trim();
                    try {
                        BigDecimal bd = new BigDecimal(s);
                        BigInteger bi = bd.setScale(0, RoundingMode.HALF_UP).toBigInteger();
                        if (bi.compareTo(BigInteger.ZERO) < 0) {
                            throw new XsltDynamicError("XTDE0980", "Number in xsl:number value must not be negative, found: " + s);
                        }
                        numbers.add(bi);
                    } catch (NumberFormatException e) {
                        throw new XsltDynamicError("XTDE0980", "Cannot convert value to number in xsl:number: " + s);
                    }
                }
            }
        } else {
            int targetNode = contextNode;
            if (selectExpr != null && !selectExpr.isBlank()) {
                XPathNode ast = COMPILED_XPATHS.computeIfAbsent(selectExpr, XPathParser::parse);
                Sequence seq = XPathEvaluator.eval(ast, store, contextNode, vars);
                if (seq.size() != 1 || !(seq.head() instanceof NodeItem ni)) {
                    throw new XsltDynamicError("XTTE1000", "Select expression in xsl:number must evaluate to a single node, found: " + (seq.isEmpty() ? "empty" : seq.size() + " items"));
                }
                store = ni.nodeStore();
                targetNode = ni.nodeId();
            } else {
                if (contextNode < 0 || store == null) {
                    throw new XsltDynamicError("XTTE0990", "Context item is absent or not a node for xsl:number");
                }
                if (contextNode >= 1_000_000_000) {
                    Item synth = getSyntheticItem(contextNode);
                    if (!(synth instanceof NodeItem ni)) {
                        throw new XsltDynamicError("XTTE0990", "Context item is not a node for xsl:number: " + synth);
                    }
                    store = ni.nodeStore();
                    targetNode = ni.nodeId();
                } else {
                    NodeStore resStore = resolveStore(store, targetNode);
                    targetNode = resolveNodeId(targetNode);
                    store = resStore;
                }
            }
            if (targetNode == NodeStore.NULL_NODE || targetNode < 0 || targetNode >= 1_000_000_000) {
                throw new XsltDynamicError("XTTE0990", "Context item is not a node for xsl:number");
            }

            String lvl = (level != null && !level.isBlank()) ? level : "single";
            XPathNode countAst = getCompiledPattern(countPattern);
            XPathNode fromAst = getCompiledPattern(fromPattern);

            if ("single".equals(lvl)) {
                int fromNode = NodeStore.NULL_NODE;
                if (fromAst != null) {
                    for (int p = store.getParent(targetNode); p != NodeStore.NULL_NODE; p = store.getParent(p)) {
                        if (PatternMatcher.matches(fromAst, store, p, vars)) {
                            fromNode = p;
                            break;
                        }
                    }
                }
                int c = NodeStore.NULL_NODE;
                for (int curr = targetNode; curr != NodeStore.NULL_NODE && curr != fromNode; curr = store.getParent(curr)) {
                    if (matchesCountPattern(countAst, targetNode, curr, store, vars)) {
                        c = curr;
                        break;
                    }
                }
                if (c != NodeStore.NULL_NODE) {
                    long count = 1;
                    for (int sib = store.getPrevSibling(c); sib != NodeStore.NULL_NODE; sib = store.getPrevSibling(sib)) {
                        if (matchesCountPattern(countAst, targetNode, sib, store, vars)) {
                            count++;
                        }
                    }
                    numbers.add(BigInteger.valueOf(count));
                }
            } else if ("multiple".equals(lvl)) {
                int fromNode = NodeStore.NULL_NODE;
                if (fromAst != null) {
                    for (int p = store.getParent(targetNode); p != NodeStore.NULL_NODE; p = store.getParent(p)) {
                        if (PatternMatcher.matches(fromAst, store, p, vars)) {
                            fromNode = p;
                            break;
                        }
                    }
                }
                List<Integer> matched = new ArrayList<>();
                for (int curr = targetNode; curr != NodeStore.NULL_NODE && curr != fromNode; curr = store.getParent(curr)) {
                    if (matchesCountPattern(countAst, targetNode, curr, store, vars)) {
                        matched.add(curr);
                    }
                }
                java.util.Collections.reverse(matched);
                for (int m : matched) {
                    long count = 1;
                    for (int sib = store.getPrevSibling(m); sib != NodeStore.NULL_NODE; sib = store.getPrevSibling(sib)) {
                        if (matchesCountPattern(countAst, targetNode, sib, store, vars)) {
                            count++;
                        }
                    }
                    numbers.add(BigInteger.valueOf(count));
                }
            } else if ("any".equals(lvl)) {
                int effectiveTarget = targetNode;
                if (store.getNodeKind(targetNode) == NodeKind.ATTRIBUTE) {
                    int p = store.getParent(targetNode);
                    if (p != NodeStore.NULL_NODE) {
                        effectiveTarget = p;
                    }
                }
                int fromNode = NodeStore.NULL_NODE;
                if (fromAst != null) {
                    for (int node = effectiveTarget; node >= 0; node--) {
                        if (PatternMatcher.matches(fromAst, store, node, vars)) {
                            fromNode = node;
                            break;
                        }
                    }
                }
                int start = fromNode != NodeStore.NULL_NODE ? fromNode + 1 : 0;
                long count = 0;
                for (int node = start; node <= effectiveTarget; node++) {
                    byte kind = store.getNodeKind(node);
                    if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                        if (matchesCountPattern(countAst, targetNode, node, store, vars)) {
                            count++;
                        }
                    }
                }
                if (effectiveTarget != targetNode && matchesCountPattern(countAst, targetNode, targetNode, store, vars)) {
                    count++;
                }
                if (count > 0) {
                    numbers.add(BigInteger.valueOf(count));
                }
            }
        }

        String formatted = NumberFormatter.formatNumbers(numbers, format, startAt, lang, letterValue, ordinal, groupingSep, groupingSize);
        if (!formatted.isEmpty()) {
            serializer.characters(formatted, false);
            recordTemplateText(formatted);
        }
    }

    private static boolean matchesCountPattern(XPathNode countAst, int targetNode, int candidateNode, NodeStore store, Map<String, Sequence> vars) {
        if (countAst != null) {
            return PatternMatcher.matches(countAst, store, candidateNode, vars);
        }
        int refNode = targetNode;
        if (store.getNodeKind(refNode) == NodeKind.ATTRIBUTE) {
            int p = store.getParent(refNode);
            if (p != NodeStore.NULL_NODE) {
                refNode = p;
            }
        }
        if (store.getNodeKind(candidateNode) != store.getNodeKind(refNode)) {
            return false;
        }
        return store.getNameCode(refNode) == store.getNameCode(candidateNode);
    }

    public static Sequence unparsedText(String href, String encoding) {
        if (href == null) return Sequence.empty();
        String content = readUnparsedText(href, encoding);
        return StringValue.of(content);
    }

    public static Sequence unparsedTextLines(String href, String encoding) {
        if (href == null) return Sequence.empty();
        String content = readUnparsedText(href, encoding);
        if (content.isEmpty()) {
            return Sequence.empty();
        }
        // Split on \r\n | \r | \n
        String[] lines = content.split("\\r\\n|\\r|\\n", -1);
        // Per W3C spec: If the input ends with a newline, the trailing empty string is omitted
        if (lines.length > 0 && lines[lines.length - 1].isEmpty() && (content.endsWith("\n") || content.endsWith("\r"))) {
            lines = java.util.Arrays.copyOf(lines, lines.length - 1);
        }
        Item[] items = new Item[lines.length];
        for (int i = 0; i < lines.length; i++) {
            items[i] = StringValue.of(lines[i]);
        }
        return Sequence.of(items);
    }

    public static Sequence unparsedTextAvailable(String href, String encoding) {
        if (href == null) return BooleanValue.FALSE;
        try {
            readUnparsedText(href, encoding);
            return BooleanValue.TRUE;
        } catch (Throwable t) {
            return BooleanValue.FALSE;
        }
    }

    private static String readUnparsedText(String href, String encoding) {
        if (href.contains("#")) {
            throw new XsltDynamicError("FOUT1170", "href contains fragment identifier: " + href);
        }
        java.net.URI uri;
        try {
            java.net.URI rawUri = java.net.URI.create(href);
            if (!rawUri.isAbsolute()) {
                String base = null;
                Stylesheet sheet = CURRENT_STYLESHEET.get();
                if (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) {
                    base = sheet.baseUri();
                }
                if (base != null) {
                    uri = java.net.URI.create(base).resolve(rawUri);
                } else {
                    uri = rawUri;
                }
            } else {
                uri = rawUri;
            }
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Invalid URI: " + href, e);
        }

        java.nio.charset.Charset charset = java.nio.charset.StandardCharsets.UTF_8;
        if (encoding != null && !encoding.isBlank()) {
            try {
                charset = java.nio.charset.Charset.forName(encoding);
            } catch (Exception e) {
                throw new XsltDynamicError("FOUT1190", "Unsupported encoding: " + encoding, e);
            }
        }

        byte[] rawBytes;
        try {
            if (uri.getScheme() != null && (uri.getScheme().equalsIgnoreCase("http") || uri.getScheme().equalsIgnoreCase("https"))) {
                // Return empty dummy if network unreachable
                try (java.io.InputStream in = uri.toURL().openStream()) {
                    rawBytes = in.readAllBytes();
                } catch (Exception e) {
                    throw new XsltDynamicError("FOUT1170", "Cannot read resource from URL: " + uri, e);
                }
            } else {
                java.io.File file;
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    file = new java.io.File(uri);
                } else {
                    file = new java.io.File(uri.getPath() != null ? uri.getPath() : uri.toString());
                }
                if (!file.exists() || !file.canRead()) {
                    throw new XsltDynamicError("FOUT1170", "File not found or cannot be read: " + file.getAbsolutePath());
                }
                rawBytes = java.nio.file.Files.readAllBytes(file.toPath());
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FOUT1170", "Error reading resource: " + href, e);
        }

        // Determine charset if not specified, check BOM or XML declaration
        if (encoding == null || encoding.isBlank()) {
            if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFE && rawBytes[1] == (byte) 0xFF) {
                charset = java.nio.charset.StandardCharsets.UTF_16BE;
            } else if (rawBytes.length >= 2 && rawBytes[0] == (byte) 0xFF && rawBytes[1] == (byte) 0xFE) {
                charset = java.nio.charset.StandardCharsets.UTF_16LE;
            } else if (rawBytes.length >= 3 && rawBytes[0] == (byte) 0xEF && rawBytes[1] == (byte) 0xBB && rawBytes[2] == (byte) 0xBF) {
                charset = java.nio.charset.StandardCharsets.UTF_8;
            } else {
                String prefix = new String(rawBytes, 0, Math.min(rawBytes.length, 200), java.nio.charset.StandardCharsets.ISO_8859_1);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<\\?xml[^>]+encoding=[\"\']([^\"\']+)[\"\']").matcher(prefix);
                if (m.find()) {
                    try {
                        charset = java.nio.charset.Charset.forName(m.group(1));
                    } catch (Exception ignored) {
                        charset = java.nio.charset.StandardCharsets.UTF_8;
                    }
                } else {
                    charset = java.nio.charset.StandardCharsets.UTF_8;
                }
            }
        }

        java.nio.charset.CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);

        String text;
        try {
            text = decoder.decode(java.nio.ByteBuffer.wrap(rawBytes)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new XsltDynamicError("FOUT1190", "Character decoding error with charset " + charset.name(), e);
        }

        // Strip BOM if present
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }

                // Check for XML 1.0 illegal characters, including NUL (\u0000)
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == 0) {
                throw new XsltDynamicError("FOUT1190", "String contains NUL character");
            }
            if (ch < 0x20 && ch != 0x9 && ch != 0xA && ch != 0xD) {
                throw new XsltDynamicError("FOUT1190", "Illegal XML character: code point " + (int) ch);
            }
        }

        return text;
    }


    public static NodeStore loadSourceDocument(String href) {
        return loadSourceDocument(null, -1, href, null);
    }

    public static NodeStore loadSourceDocument(NodeStore currentStore, int currentContextNode, String hrefAvt, String baseUri) {
        String href = evaluateAvt(currentStore, currentContextNode, hrefAvt);
        if (href == null || href.isEmpty()) {
            throw new XsltDynamicError("FODC0002", "Empty href for xsl:source-document");
        }
        if (href.contains("\\")) {
            throw new XsltDynamicError("FODC0005", "Invalid URI containing backslashes: " + href);
        }
        if (href.contains("#")) {
            throw new XsltDynamicError("FODC0005", "URI must not contain fragment identifier: " + href);
        }
        java.net.URI uri;
        try {
            java.net.URI rawUri = new java.net.URI(href);
            if (!rawUri.isAbsolute()) {
                if (baseUri != null && !baseUri.isEmpty()) {
                    java.net.URI base = new java.net.URI(baseUri);
                    uri = base.resolve(rawUri);
                } else {
                    Stylesheet sheet = CURRENT_STYLESHEET.get();
                    if (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) {
                        uri = new java.net.URI(sheet.baseUri()).resolve(rawUri);
                    } else {
                        uri = rawUri;
                    }
                }
            } else {
                uri = rawUri;
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0005", "Invalid URI: " + href, e);
        }

        String earlyUriKey = uri.toString();
        NodeStore earlyCachedDoc = DOCUMENT_CACHE.get().get(earlyUriKey);
        if (earlyCachedDoc == null) {
            earlyCachedDoc = DOCUMENT_CACHE.get().get(uri.toASCIIString());
        }
        if (earlyCachedDoc == null) {
            for (Map.Entry<String, NodeStore> entry : DOCUMENT_CACHE.get().entrySet()) {
                try {
                    if (java.nio.file.Paths.get(uri).equals(java.nio.file.Paths.get(new java.net.URI(entry.getKey())))) {
                        earlyCachedDoc = entry.getValue();
                        break;
                    }
                } catch (Exception ignored) {}
            }
        }
        if (earlyCachedDoc != null) {
            return earlyCachedDoc;
        }

        java.nio.file.Path filePath = null;
        java.io.InputStream in = null;
        String systemId = uri.toString();
        try {
            if (uri.getScheme() == null || "file".equalsIgnoreCase(uri.getScheme())) {
                java.io.File file;
                if ("file".equalsIgnoreCase(uri.getScheme())) {
                    file = new java.io.File(uri);
                } else {
                    file = new java.io.File(uri.getPath() != null ? uri.getPath() : uri.toString());
                }
                if (!file.exists() || !file.canRead() || file.isDirectory()) {
                    throw new XsltDynamicError("FODC0002", "Resource not found or cannot be read: " + file.getAbsolutePath());
                }
                filePath = file.toPath();
                systemId = file.toURI().toASCIIString();
            } else if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) {
                in = uri.toURL().openStream();
            } else {
                throw new XsltDynamicError("FODC0002", "Unsupported URI scheme: " + uri.getScheme());
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Error retrieving resource: " + href, e);
        }

        String uriKey = uri.toString();
        NodeStore cachedDoc = DOCUMENT_CACHE.get().get(uriKey);
        if (cachedDoc != null) {
            return cachedDoc;
        }

        Stylesheet sheet = CURRENT_STYLESHEET.get();
        de.lyca.dagny.runtime.loader.WhitespaceFilter filter = sheet != null ? sheet.createWhitespaceFilter() : null;
        XmlTreeLoader loader = new XmlTreeLoader();
        try {
            NodeStore loadedDoc;
            if (filePath != null) {
                loadedDoc = loader.load(filePath, filter);
            } else {
                try (java.io.InputStream stream = in) {
                    loadedDoc = loader.load(stream, filter, systemId);
                }
            }
            DOCUMENT_CACHE.get().put(uriKey, loadedDoc);
            return loadedDoc;
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Failed to parse document: " + href, e);
        }
    }

    private static final ThreadLocal<FlatNodeStore> CURRENT_STYLESHEET_STORE = new ThreadLocal<>();

    public static void setCurrentStylesheetStore(FlatNodeStore store) {
        CURRENT_STYLESHEET_STORE.set(store);
    }

    public static FlatNodeStore getCurrentStylesheetStore() {
        return CURRENT_STYLESHEET_STORE.get();
    }

    private static final ThreadLocal<Deque<String>> BASE_URI_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushBaseUri(String uri) {
        if (uri != null && !uri.isEmpty()) {
            BASE_URI_STACK.get().push(uri);
            BuiltInFunctions.DEFAULT_BASE_URI.set(uri);
        }
    }

    public static void popBaseUri(String uri) {
        if (uri != null && !uri.isEmpty()) {
            Deque<String> stack = BASE_URI_STACK.get();
            if (!stack.isEmpty()) {
                stack.pop();
            }
            BuiltInFunctions.DEFAULT_BASE_URI.set(stack.isEmpty() ? currentStylesheetBaseUri() : stack.peek());
        }
    }

    private static String currentStylesheetBaseUri() {
        Stylesheet sheet = CURRENT_STYLESHEET.get();
        return (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) ? sheet.baseUri() : null;
    }

    public static String currentBaseUri() {
        Deque<String> stack = BASE_URI_STACK.get();
        if (!stack.isEmpty()) {
            return stack.peek();
        }
        return currentStylesheetBaseUri();
    }

    public static Sequence doc(String uri, NodeStore currentStore) {
        if (uri == null) return Sequence.empty();
        try {
            java.net.URI baseUri = null;
            String curBase = currentBaseUri();
            if (curBase != null && !curBase.isEmpty()) {
                baseUri = new java.net.URI(curBase);
            } else {
                Stylesheet sheet = CURRENT_STYLESHEET.get();
                if (sheet != null && sheet.baseUri() != null && !sheet.baseUri().isEmpty()) {
                    baseUri = new java.net.URI(sheet.baseUri());
                }
            }
            java.net.URI targetUri;
            if (uri.isEmpty()) {
                if (baseUri != null) {
                    targetUri = baseUri;
                } else {
                    FlatNodeStore sheetStore = CURRENT_STYLESHEET_STORE.get();
                    if (sheetStore != null) {
                        return NodeItem.of(sheetStore, sheetStore.getDocumentNode());
                    }
                    if (currentStore instanceof FlatNodeStore fns) {
                        return NodeItem.of(fns, fns.getDocumentNode());
                    }
                    return Sequence.empty();
                }
            } else {
                targetUri = baseUri != null ? baseUri.resolve(uri) : new java.net.URI(uri);
            }
            if (currentStore instanceof FlatNodeStore fns && fns.getDocumentUri() != null) {
                if (targetUri.toString().equals(fns.getDocumentUri()) || targetUri.toASCIIString().equals(fns.getDocumentUri())) {
                    return NodeItem.of(fns, fns.getDocumentNode());
                }
                try {
                    if (java.nio.file.Paths.get(targetUri).equals(java.nio.file.Paths.get(new java.net.URI(fns.getDocumentUri())))) {
                        return NodeItem.of(fns, fns.getDocumentNode());
                    }
                } catch (Exception ignored) {}
            }
            String cacheKey = targetUri.toString();
            NodeStore cached = DOCUMENT_CACHE.get().get(cacheKey);
            if (cached == null) {
                cached = DOCUMENT_CACHE.get().get(targetUri.toASCIIString());
            }
            if (cached == null) {
                for (Map.Entry<String, NodeStore> entry : DOCUMENT_CACHE.get().entrySet()) {
                    try {
                        if (java.nio.file.Paths.get(targetUri).equals(java.nio.file.Paths.get(new java.net.URI(entry.getKey())))) {
                            cached = entry.getValue();
                            break;
                        }
                    } catch (Exception ignored) {}
                }
            }
            if (cached instanceof FlatNodeStore fns) {
                return NodeItem.of(fns, fns.getDocumentNode());
            }
            java.nio.file.Path path;
            FlatNodeStore loaded;
            Stylesheet sheet = CURRENT_STYLESHEET.get();
            de.lyca.dagny.runtime.loader.WhitespaceFilter filter = sheet != null ? sheet.createWhitespaceFilter() : null;
            if ("file".equalsIgnoreCase(targetUri.getScheme())) {
                path = java.nio.file.Path.of(targetUri);
                loaded = new XmlTreeLoader().load(path, filter);
            } else if (targetUri.getScheme() == null) {
                path = java.nio.file.Path.of(targetUri.getPath());
                loaded = new XmlTreeLoader().load(path, filter);
            } else {
                loaded = new XmlTreeLoader().load(targetUri.toURL().openStream(), filter, targetUri.toString());
            }
            DOCUMENT_CACHE.get().put(cacheKey, loaded);
            return NodeItem.of(loaded, loaded.getDocumentNode());
        } catch (Exception e) {
            return Sequence.empty();
        }
    }

    public static NodeStore loadXmlFragment(String xmlFragment) throws Exception {
        Stylesheet sheet = CURRENT_STYLESHEET.get();
        de.lyca.dagny.runtime.loader.WhitespaceFilter filter = sheet != null ? sheet.createWhitespaceFilter() : null;
        String xml = xmlFragment.startsWith("<?xml") ? xmlFragment : "<?xml version=\"1.1\" encoding=\"UTF-8\"?>\n" + xmlFragment;
        try {
            return new de.lyca.dagny.runtime.loader.XmlTreeLoader().load(new java.io.StringReader(xml), filter, null, currentBaseUri());
        } catch (Exception e) {
            String wrapped = "<?xml version=\"1.1\" encoding=\"UTF-8\"?>\n<_dagny_wrap>" + xmlFragment + "</_dagny_wrap>";
            NodeStore wrapStore = new de.lyca.dagny.runtime.loader.XmlTreeLoader().load(new java.io.StringReader(wrapped), filter, null, currentBaseUri());
            int wrapElem = wrapStore.getFirstChild(wrapStore.getDocumentNode());
            while (wrapElem != -1 && wrapStore.getNodeKind(wrapElem) != NodeKind.ELEMENT) {
                wrapElem = wrapStore.getNextSibling(wrapElem);
            }
            if (wrapElem == -1) return wrapStore;

            FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(wrapStore.getNamePool());
            if (currentBaseUri() != null) {
                builder.setBaseUri(currentBaseUri());
            }
            builder.startDocument();
            for (int child = wrapStore.getFirstChild(wrapElem); child != -1; child = wrapStore.getNextSibling(child)) {
                copyNodeToBuilder(wrapStore, child, builder);
            }
            builder.endDocument();
            return builder.build();
        }
    }

    public static NodeStore createRootlessElementStore(NodeStore src, int elemNodeId) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String baseUri = currentBaseUri();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = src.getBaseUri(elemNodeId);
        }
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        int code = src.getNameCode(elemNodeId);
        int rootElem = builder.startRootElement(code);
        Map<String, String> ns = src.getInScopeNamespaces(elemNodeId);
        if (ns != null && !ns.isEmpty()) {
            builder.setElementNamespaces(rootElem, ns);
        }
        for (int a = src.getFirstAttribute(elemNodeId); a != -1; a = src.getNextAttribute(a)) {
            builder.addAttribute(src.getNameCode(a), src.getRawValue(a));
        }
        for (int c = src.getFirstChild(elemNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder);
        }
        builder.endElement();
        return builder.build();
    }

    public static NodeStore createDocumentCopyStore(NodeStore src, int docNodeId) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String baseUri = currentBaseUri();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = src.getBaseUri(docNodeId);
        }
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        builder.startDocument();
        for (int c = src.getFirstChild(docNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder);
        }
        builder.endDocument();
        return builder.build();
    }

    private static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst) {
        byte kind = src.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = src.getNameCode(nodeId);
                int elemId = dst.startElement(code);
                Map<String, String> ns = src.getInScopeNamespaces(nodeId);
                if (ns != null && !ns.isEmpty()) {
                    dst.setElementNamespaces(elemId, ns);
                }
                for (int a = src.getFirstAttribute(nodeId); a != -1; a = src.getNextAttribute(a)) {
                    dst.addAttribute(src.getNameCode(a), src.getRawValue(a));
                }
                for (int c = src.getFirstChild(nodeId); c != -1; c = src.getNextSibling(c)) {
                    copyNodeToBuilder(src, c, dst);
                }
                dst.endElement();
            }
            case NodeKind.TEXT -> dst.addText(src.getRawValue(nodeId));
            case NodeKind.COMMENT -> dst.addComment(src.getRawValue(nodeId));
            case NodeKind.PROCESSING_INSTRUCTION -> dst.addProcessingInstruction(src.getNameCode(nodeId), src.getRawValue(nodeId));
        }
    }

    public static void unregisterStylesheet(String className) {
        if (className == null) return;
        STYLESHEET_FUNCTIONS.remove(className);
        STYLESHEET_ATTRIBUTE_SETS.remove(className);
        STYLESHEET_KEYS.remove(className);
        REGISTERED_STYLESHEETS.remove(className);
        STYLESHEET_WHITESPACE_FILTERS.remove(className);
        ELEMENT_CONTEXTS.remove(className);
        ATTRIBUTE_CONTEXTS.remove(className);
        STYLESHEET_MODE_ON_NO_MATCH.remove(className);
        STYLESHEET_MODE_ON_MULTIPLE_MATCH.remove(className);
        STYLESHEET_BACKWARDS_COMPATIBLE.remove(className);
    }

    public static void clearAllStylesheetRegistrations() {
        STYLESHEET_FUNCTIONS.clear();
        STYLESHEET_ATTRIBUTE_SETS.clear();
        STYLESHEET_KEYS.clear();
        REGISTERED_STYLESHEETS.clear();
        STYLESHEET_WHITESPACE_FILTERS.clear();
        ELEMENT_CONTEXTS.clear();
        ATTRIBUTE_CONTEXTS.clear();
        STYLESHEET_MODE_ON_NO_MATCH.clear();
        STYLESHEET_MODE_ON_MULTIPLE_MATCH.clear();
        STYLESHEET_BACKWARDS_COMPATIBLE.clear();
        COMPILED_XPATHS.clear();
        COMPILED_PATTERNS.clear();
        EVALUATE_INSTRUCTIONS.clear();
        REGISTERED_MERGE_INSTRUCTIONS.clear();
    }

    public static void cleanupTransform() {
        THREAD_CONTROLLER.remove();
        ACTIVE_COMPILED_STYLESHEET.remove();
        CURRENT_STYLESHEET.remove();
        de.lyca.dagny.runtime.fn.BuiltInFunctions.DEFAULT_BASE_URI.remove();
        BASE_URI_STACK.remove();
        BuiltInFunctions.DECIMAL_FORMAT_RESOLVER.remove();
        CURRENT_STYLESHEET_STORE.remove();
        CURRENT_RESULT_DOCUMENT_HANDLER.remove();
        GLOBAL_SCOPE.remove();
        CURRENT_SCOPE.remove();
        TEMPLATE_STACK.remove();
        PENDING_PARAMS_STACK.remove();
        TUNNEL_STACK.remove();
        MODE_STACK.remove();
        PRECEDENCE_STACK.remove();
        MIN_PRECEDENCE_STACK.remove();
        FUNCTION_CACHE.get().clear();
        RULE_RANK_STACK.remove();
        INITIAL_DOCUMENT.remove();
        INITIAL_CONTEXT_NODE.remove();
        DECLARATION_ID_STACK.remove();
        PRIORITY_STACK.remove();
        ITERATION_STACK.remove();
        GROUPING_STACK.remove();
        REGEX_GROUP_STACK.remove();
        ACTIVE_FUNCTIONS.remove();
        RAW_RESULT_SEQUENCE.remove();
        SUPPLIED_PARAMS.remove();
        TEMPLATE_FRAME_STACK.remove();
        DYNAMIC_EVALUATION.remove();
        PRIMARY_SERIALIZER.remove();
        PRIMARY_WRITTEN_BY_RESULT_DOC.remove();
        CURRENT_RESULT_DOC_URI.remove();
        SERIALIZER_STACK.remove();
        TEMPORARY_OUTPUT_DEPTH.remove();
        MESSAGE_DEPTH.remove();
        BASE_OUTPUT_URI.remove();
        BuiltInFunctions.CURRENT_OUTPUT_URI_SUPPLIER.remove();
        MERGE_STACK.remove();
        BuiltInFunctions.CURRENT_MERGE_GROUP_RESOLVER.remove();
        BuiltInFunctions.CURRENT_MERGE_KEY_SUPPLIER.remove();
        GROUPING_STACK.remove();
        BuiltInFunctions.CURRENT_GROUP_SUPPLIER.remove();
        BuiltInFunctions.CURRENT_GROUPING_KEY_SUPPLIER.remove();
        BACKWARDS_COMPATIBLE_STACK.remove();
    }

    public static Sequence getAccumulatorValue(NodeStore store, int contextNode, String accName, boolean isAfter) {
        if (store == null) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for accumulator lookup");
        }
        if (contextNode >= 1_000_000_000) {
            Item synth = getSyntheticItem(contextNode);
            if (synth instanceof NodeItem ni) {
                store = ni.nodeStore();
                contextNode = ni.nodeId();
            }
        }
        if (contextNode < 0) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for accumulator lookup");
        }

        List<AccumulatorDefinition> accList = CURRENT_ACCUMULATORS.get();
        if (accList.isEmpty()) {
            throw new XsltDynamicError("XTDE3340", "No accumulators declared in stylesheet");
        }

        AccumulatorDefinition matchedDef = null;
        int maxPrec = -1;
        for (AccumulatorDefinition def : accList) {
            boolean matches = def.name().equals(accName) || def.qnameKey().equals(accName);
            if (!matches) {
                if (accName.contains(":")) {
                    String local = accName.substring(accName.indexOf(':') + 1);
                    if (def.name().equals(local) || def.qnameKey().endsWith("}" + local)) {
                        matches = true;
                    }
                } else if (def.name().contains(":")) {
                    String local = def.name().substring(def.name().indexOf(':') + 1);
                    if (local.equals(accName)) {
                        matches = true;
                    }
                }
            }
            if (matches) {
                if (matchedDef == null || def.importPrecedence() > maxPrec) {
                    matchedDef = def;
                    maxPrec = def.importPrecedence();
                }
            }
        }

        if (matchedDef == null) {
            throw new XsltDynamicError("XTDE3340", "Accumulator '" + accName + "' not found");
        }

        String postDescentAcc = CURRENTLY_EVALUATING_POST_DESCENT_ACCUMULATOR.get();
        if (isAfter && postDescentAcc != null && (postDescentAcc.equals(matchedDef.name()) || postDescentAcc.equals(matchedDef.qnameKey()))) {
            throw new XsltDynamicError("XTDE3400", "Accumulator cannot invoke accumulator-after for itself during its own post-descent evaluation: " + accName);
        }



        if (CURRENTLY_EVALUATING_ACCUMULATORS.get().contains(matchedDef.qnameKey())) {
            throw new XsltDynamicError("XTDE0640", "Circular dependency detected for accumulator: " + accName);
        }

        Controller controller = getController();
        AccumulatorValues cached = controller.getAccumulatorValues(store, matchedDef.qnameKey());
        if (cached != null) {
            Sequence res = isAfter ? cached.after().get(contextNode) : cached.before().get(contextNode);
            return res != null ? res : Sequence.empty();
        }

        CURRENTLY_EVALUATING_ACCUMULATORS.get().add(matchedDef.qnameKey());
        try {
            Map<Integer, Sequence> before = new HashMap<>();
            Map<Integer, Sequence> after = new HashMap<>();

            int docNode = store.getDocumentNode();
            int root = docNode >= 0 ? docNode : contextNode;
            while (store.getParent(root) >= 0) {
                root = store.getParent(root);
            }

            Sequence initialVal;
            if (matchedDef.initialValueAst() != null) {
                XPathEvaluator.DynamicContext initCtx = new XPathEvaluator.DynamicContext(store, root, 1, 1, currentVariables());
                initialVal = XPathEvaluator.eval(matchedDef.initialValueAst(), initCtx);
            } else if (matchedDef.initialValue() != null) {
                initialVal = evalSequence(store, root, matchedDef.initialValue());
            } else {
                initialVal = Sequence.empty();
            }
            if (matchedDef.asSequenceType() != null) {
                initialVal = validateAndCoerce(matchedDef.name(), initialVal, matchedDef.asType(), "XPTY0004");
            }

            List<AccumulatorRule> sortedRules = new ArrayList<>(matchedDef.rules());
            sortedRules.sort((r1, r2) -> Double.compare(r2.priority(), r1.priority()));

            Sequence[] currentHolder = new Sequence[]{initialVal};
            traverseAccumulator(store, root, sortedRules, matchedDef, currentHolder, before, after);

            AccumulatorValues av = new AccumulatorValues(before, after);
            controller.putAccumulatorValues(store, matchedDef.qnameKey(), av);

            Sequence res = isAfter ? after.get(contextNode) : before.get(contextNode);
            return res != null ? res : Sequence.empty();
        } finally {
            CURRENTLY_EVALUATING_ACCUMULATORS.get().remove(matchedDef.qnameKey());
        }
    }

    private static void traverseAccumulator(NodeStore store, int node, List<AccumulatorRule> sortedRules,
                                            AccumulatorDefinition def, Sequence[] currentHolder,
                                            Map<Integer, Sequence> before, Map<Integer, Sequence> after) {
        if (node < 0) return;

        // 1. Start-tag phase
        AccumulatorRule startRule = findMatchingAccumulatorRule(store, node, "start-tag", sortedRules);
        if (startRule != null) {
            currentHolder[0] = evaluateAccumulatorRule(store, node, startRule, currentHolder[0], def);
        }
        before.put(node, currentHolder[0]);

        // Per XSLT 3.0 §19.1: Attribute and namespace nodes are not visited during accumulator traversal.

        // 2. Children
        int child = store.getFirstChild(node);
        while (child != -1) {
            traverseAccumulator(store, child, sortedRules, def, currentHolder, before, after);
            child = store.getNextSibling(child);
        }

        // 3. End-tag phase
        AccumulatorRule endRule = findMatchingAccumulatorRule(store, node, "end-tag", sortedRules);
        if (endRule != null) {
            CURRENTLY_EVALUATING_POST_DESCENT_ACCUMULATOR.set(def.name());
            try {
                currentHolder[0] = evaluateAccumulatorRule(store, node, endRule, currentHolder[0], def);
            } finally {
                CURRENTLY_EVALUATING_POST_DESCENT_ACCUMULATOR.remove();
            }
        }
        after.put(node, currentHolder[0]);
    }

    private static AccumulatorRule findMatchingAccumulatorRule(NodeStore store, int nodeId, String phase, List<AccumulatorRule> rules) {
        AccumulatorRule bestRule = null;
        double bestPriority = Double.NEGATIVE_INFINITY;
        Map<String, Sequence> vars = currentVariables();
        for (AccumulatorRule rule : rules) {
            if (phase.equals(rule.phase())) {
                boolean matches = rule.matchAst() != null
                        ? PatternMatcher.matches(rule.matchAst(), store, nodeId, vars)
                        : matchesPattern(store, nodeId, rule.match());
                if (matches) {
                    if (bestRule == null || rule.priority() >= bestPriority) {
                        bestRule = rule;
                        bestPriority = rule.priority();
                    }
                }
            }
        }
        return bestRule;
    }

    private static Sequence evaluateAccumulatorRule(NodeStore store, int nodeId, AccumulatorRule rule, Sequence currentVal, AccumulatorDefinition def) {
        Map<String, Sequence> vars = new HashMap<>(currentVariables());
        vars.put("value", currentVal);
        Sequence res;
        if (rule.selectAst() != null) {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, 1, 1, vars);
            res = XPathEvaluator.eval(rule.selectAst(), ctx);
        } else if (rule.select() != null) {
            VariableScope prev = CURRENT_SCOPE.get();
            VariableScope ruleScope = new VariableScope(prev);
            ruleScope.set("value", currentVal);
            CURRENT_SCOPE.set(ruleScope);
            try {
                res = evalSequence(store, nodeId, rule.select());
            } finally {
                CURRENT_SCOPE.set(prev);
            }
        } else if (rule.body() != null && !rule.body().isEmpty()) {
            List<Item> items = new ArrayList<>();
            VariableScope prev = CURRENT_SCOPE.get();
            VariableScope ruleScope = new VariableScope(prev);
            ruleScope.set("value", currentVal);
            CURRENT_SCOPE.set(ruleScope);
            try {
                evaluateFunctionInstructions(store, nodeId, rule.body(), items);
                res = Sequence.of(items.toArray(new Item[0]));
            } finally {
                CURRENT_SCOPE.set(prev);
            }
        } else {
            res = Sequence.empty();
        }

        if (def.asSequenceType() != null) {
            res = validateAndCoerce(def.name(), res, def.asType(), "XPTY0004");
        }
        return res;
    }

}

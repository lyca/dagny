package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.PatternMatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime support helper providing high-speed evaluation primitives for compiled bytecode stylesheets.
 */
public final class BytecodeRuntimeHelper {

    private static final Map<String, XPathNode> COMPILED_XPATHS = new ConcurrentHashMap<>();
    private static final Map<String, XPathNode> COMPILED_PATTERNS = new ConcurrentHashMap<>();

    public static final class VariableScope {
        final VariableScope parent;
        final Map<String, Sequence> variables = new HashMap<>();

        public VariableScope(VariableScope parent) {
            this.parent = parent;
        }

        public void set(String name, Sequence value) {
            variables.put(name, value);
        }

        public Sequence get(String name) {
            Sequence val = variables.get(name);
            if (val != null) return val;
            return parent != null ? parent.get(name) : null;
        }

        public Map<String, Sequence> asMap() {
            Map<String, Sequence> map = parent != null ? new HashMap<>(parent.asMap()) : new HashMap<>();
            map.putAll(variables);
            return map;
        }
    }

    private static final ThreadLocal<VariableScope> GLOBAL_SCOPE = ThreadLocal.withInitial(() -> new VariableScope(null));
    private static final ThreadLocal<VariableScope> CURRENT_SCOPE = ThreadLocal.withInitial(() -> new VariableScope(null));
    private static final ThreadLocal<Deque<VariableScope>> TEMPLATE_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Map<String, Sequence>>> PENDING_PARAMS_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Map<String, Sequence>>> TUNNEL_STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<String>> MODE_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    private BytecodeRuntimeHelper() {}

    public static void initTransform() {
        VariableScope global = new VariableScope(null);
        GLOBAL_SCOPE.set(global);
        CURRENT_SCOPE.set(global);
        TEMPLATE_STACK.get().clear();
        PENDING_PARAMS_STACK.get().clear();
        TUNNEL_STACK.get().clear();
        TUNNEL_STACK.get().push(new HashMap<>());
        MODE_STACK.get().clear();
        MODE_STACK.get().push("#default");
    }

    public static void enterTemplate() {
        VariableScope scope = new VariableScope(GLOBAL_SCOPE.get());
        Deque<Map<String, Sequence>> pendingStack = PENDING_PARAMS_STACK.get();
        if (!pendingStack.isEmpty()) {
            scope.variables.putAll(pendingStack.peek());
        }
        pendingStack.push(new HashMap<>());
        TEMPLATE_STACK.get().push(scope);
        CURRENT_SCOPE.set(scope);
    }

    public static void exitTemplate() {
        Deque<Map<String, Sequence>> pendingStack = PENDING_PARAMS_STACK.get();
        if (!pendingStack.isEmpty()) {
            pendingStack.pop();
        }
        Deque<VariableScope> stack = TEMPLATE_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        CURRENT_SCOPE.set(stack.isEmpty() ? GLOBAL_SCOPE.get() : stack.peek());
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

    public static void passParam(NodeStore store, int contextNode, String name, String select) {
        Sequence val = evalSequence(store, contextNode, select);
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void passParamLiteral(String name, String text) {
        Deque<Map<String, Sequence>> stack = PENDING_PARAMS_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, StringValue.of(text));
        }
    }

    public static void bindParam(NodeStore store, int contextNode, String name, String defaultSelect) {
        VariableScope curr = CURRENT_SCOPE.get();
        if (!curr.variables.containsKey(name)) {
            Sequence val = (defaultSelect != null && !defaultSelect.isEmpty())
                    ? evalSequence(store, contextNode, defaultSelect)
                    : StringValue.EMPTY;
            curr.set(name, val);
        }
    }

    public static void bindParamLiteral(String name, String text) {
        VariableScope curr = CURRENT_SCOPE.get();
        if (!curr.variables.containsKey(name)) {
            curr.set(name, StringValue.of(text));
        }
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
        Sequence val = evalSequence(store, contextNode, select);
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, val);
        }
    }

    public static void passTunnelParamLiteral(String name, String text) {
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        if (!stack.isEmpty()) {
            stack.peek().put(name, StringValue.of(text));
        }
    }

    public static void bindTunnelParam(NodeStore store, int contextNode, String name, String defaultSelect) {
        VariableScope curr = CURRENT_SCOPE.get();
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        Map<String, Sequence> active = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        Sequence val = active.get(name);
        if (val != null) {
            curr.set(name, val);
        } else {
            Sequence defVal = (defaultSelect != null && !defaultSelect.isEmpty())
                    ? evalSequence(store, contextNode, defaultSelect)
                    : StringValue.EMPTY;
            curr.set(name, defVal);
        }
    }

    public static void bindTunnelParamLiteral(String name, String text) {
        VariableScope curr = CURRENT_SCOPE.get();
        Deque<Map<String, Sequence>> stack = TUNNEL_STACK.get();
        Map<String, Sequence> active = stack.isEmpty() ? Collections.emptyMap() : stack.peek();
        Sequence val = active.get(name);
        if (val != null) {
            curr.set(name, val);
        } else {
            curr.set(name, StringValue.of(text));
        }
    }

    public static void bindVariable(NodeStore store, int contextNode, String name, String select) {
        Sequence val = (select != null && !select.isEmpty())
                ? evalSequence(store, contextNode, select)
                : StringValue.EMPTY;
        CURRENT_SCOPE.get().set(name, val);
    }

    public static void bindVariableLiteral(String name, String text) {
        CURRENT_SCOPE.get().set(name, StringValue.of(text));
    }

    public static Sequence evalSequence(NodeStore store, int contextNode, String expr) {
        if (expr == null || expr.isEmpty()) return Sequence.empty();
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(expr, XPathParser::parse);
        return XPathEvaluator.eval(ast, store, contextNode, currentVariables());
    }

    public static Map<String, Sequence> currentVariables() {
        return CURRENT_SCOPE.get().asMap();
    }

    public static boolean matchesPattern(NodeStore store, int nodeId, String pattern) {
        if (pattern == null || pattern.isEmpty()) return false;
        byte kind = store.getNodeKind(nodeId);

        if (pattern.equals("/")) return kind == NodeKind.DOCUMENT;
        if (pattern.equals("*")) return kind == NodeKind.ELEMENT;
        if (pattern.equals("node()")) return true;
        if (pattern.equals("text()")) return kind == NodeKind.TEXT;
        if (pattern.equals("@*")) return kind == NodeKind.ATTRIBUTE;

        // Fast-path: single element name "book"
        if (pattern.indexOf('/') == -1 && !pattern.contains("@") && !pattern.contains("(") && !pattern.contains("[")) {
            return matchesElement(store, nodeId, pattern);
        }

        // Fast-path: single attribute name "@id"
        if (pattern.startsWith("@") && pattern.length() > 1 && pattern.indexOf('/') == -1 && !pattern.contains("[")) {
            if (kind != NodeKind.ATTRIBUTE) return false;
            int code = store.getNameCode(nodeId);
            return code != -1 && store.getNamePool().getLocalName(code).equals(pattern.substring(1));
        }

        // General pattern matcher
        XPathNode ast = COMPILED_PATTERNS.computeIfAbsent(pattern, XPathParser::parse);
        return PatternMatcher.matches(ast, store, nodeId, currentVariables());
    }

    public static void copyStart(NodeStore store, int contextNode, XmlSerializer serializer) {
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ELEMENT) {
            int code = store.getNameCode(contextNode);
            String local = store.getNamePool().getLocalName(code);
            String prefix = store.getNamePool().getPrefix(code);
            serializer.startElement(prefix, local);

            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int aCode = store.getNameCode(a);
                String aName = store.getNamePool().getLocalName(aCode);
                serializer.attribute(aName, store.getRawValue(a).toString());
            }
        } else if (kind == NodeKind.TEXT) {
            serializer.characters(store.getRawValue(contextNode), false);
        } else if (kind == NodeKind.ATTRIBUTE) {
            int aCode = store.getNameCode(contextNode);
            String aName = store.getNamePool().getLocalName(aCode);
            serializer.attribute(aName, store.getRawValue(contextNode).toString());
        }
    }

    public static void copyEnd(NodeStore store, int contextNode, XmlSerializer serializer) {
        byte kind = store.getNodeKind(contextNode);
        if (kind == NodeKind.ELEMENT) {
            int code = store.getNameCode(contextNode);
            String local = store.getNamePool().getLocalName(code);
            String prefix = store.getNamePool().getPrefix(code);
            serializer.endElement(prefix, local);
        }
    }

    public static void copyOf(NodeStore store, int contextNode, String select, XmlSerializer serializer) {
        int[] nodes = selectNodes(store, contextNode, select);
        for (int node : nodes) {
            serializeNodeSubtree(store, node, serializer);
        }
    }

    public static void sequence(NodeStore store, int contextNode, String select, XmlSerializer serializer) {
        if (select == null || select.isEmpty()) return;
        Sequence s = evalSequence(store, contextNode, select);
        SequenceIterator it = s.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                serializeNodeSubtree(store, ni.nodeId(), serializer);
            } else {
                serializer.characters(item.stringValue(), false);
            }
        }
    }

    public static void serializeNodeSubtree(NodeStore store, int nodeId, XmlSerializer serializer) {
        byte kind = store.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, serializer);
                }
            }
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String prefix = store.getNamePool().getPrefix(code);
                serializer.startElement(prefix, local);

                for (int a = store.getFirstAttribute(nodeId); a != -1; a = store.getNextAttribute(a)) {
                    int aCode = store.getNameCode(a);
                    String aName = store.getNamePool().getLocalName(aCode);
                    serializer.attribute(aName, store.getRawValue(a).toString());
                }

                for (int c = store.getFirstChild(nodeId); c != -1; c = store.getNextSibling(c)) {
                    serializeNodeSubtree(store, c, serializer);
                }

                serializer.endElement(prefix, local);
            }
            case NodeKind.TEXT -> {
                serializer.characters(store.getRawValue(nodeId), false);
            }
            case NodeKind.ATTRIBUTE -> {
                int aCode = store.getNameCode(nodeId);
                String aName = store.getNamePool().getLocalName(aCode);
                serializer.attribute(aName, store.getRawValue(nodeId).toString());
            }
            default -> {
            }
        }
    }

    public static void startElementDynamic(XmlSerializer serializer, String qname) {
        if (qname == null || qname.isEmpty()) {
            qname = "element";
        }
        int colon = qname.indexOf(':');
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
        int colon = qname.indexOf(':');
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
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(expr, XPathParser::parse);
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
        if (expr.indexOf('/') == -1 && !expr.contains("@") && !expr.contains("(") && !expr.contains(" ") && !expr.contains("$")) {
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && matchesElement(store, c, expr)) {
                    return true;
                }
            }
            return false;
        }

        // Full XPath 3.1 fallback
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(expr, XPathParser::parse);
        Sequence result = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        return XdmCoercion.effectiveBooleanValue(result);
    }

    public static void valueOf(NodeStore store, int contextNode, String expr, XmlSerializer serializer) {
        if (expr == null || expr.isEmpty() || expr.equals(".")) {
            try {
                store.writeStringValue(contextNode, new Appendable() {
                    @Override
                    public Appendable append(CharSequence csq) {
                        serializer.characters(csq, false);
                        return this;
                    }

                    @Override
                    public Appendable append(CharSequence csq, int start, int end) {
                        serializer.characters(csq.subSequence(start, end), false);
                        return this;
                    }

                    @Override
                    public Appendable append(char c) {
                        serializer.characters(String.valueOf(c), false);
                        return this;
                    }
                });
            } catch (IOException e) {
                serializer.characters(store.getRawValue(contextNode), false);
            }
            return;
        }

        // Fast-path: single attribute name "@attr"
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1 && !expr.contains("$")) {
            String attrName = expr.substring(1);
            for (int a = store.getFirstAttribute(contextNode); a != -1; a = store.getNextAttribute(a)) {
                int code = store.getNameCode(a);
                if (code != -1 && store.getNamePool().getLocalName(code).equals(attrName)) {
                    serializer.characters(store.getRawValue(a), false);
                    return;
                }
            }
            return;
        }

        // Fast-path: single child element name "childName"
        if (expr.indexOf('/') == -1 && !expr.contains("(") && !expr.contains("@") && !expr.contains("$")) {
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                    int code = store.getNameCode(c);
                    if (code != -1 && store.getNamePool().getLocalName(code).equals(expr)) {
                        serializer.characters(store.getRawValue(c), false);
                        return;
                    }
                }
            }
            return;
        }

        // Fallback to XPathEvaluator
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(expr, XPathParser::parse);
        Sequence result = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        Item head = result.head();
        if (head != null) {
            serializer.characters(head.stringValue(), false);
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
                XPathNode ast = COMPILED_XPATHS.computeIfAbsent(exp.expr(), XPathParser::parse);
                Sequence res = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
                Item h = res.head();
                if (h != null) {
                    sb.append(h.stringValue());
                }
            }
        }
        return sb.toString();
    }

    public static int[] selectNodes(NodeStore store, int contextNode, String select) {
        if (select == null || select.isEmpty()) {
            List<Integer> list = new ArrayList<>();
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                list.add(c);
            }
            return toIntArray(list);
        }

        // Fast-path: element path without predicates/functions/variables, e.g. "catalog/dept/item"
        if (!select.contains("@") && !select.contains("(") && !select.contains("[") && !select.startsWith("/") && !select.contains("$")) {
            String[] steps = select.split("/");
            List<Integer> currentNodes = List.of(contextNode);
            for (String step : steps) {
                List<Integer> nextNodes = new ArrayList<>();
                for (int parent : currentNodes) {
                    for (int c = store.getFirstChild(parent); c != -1; c = store.getNextSibling(c)) {
                        if (store.getNodeKind(c) == NodeKind.ELEMENT && matchesElement(store, c, step)) {
                            nextNodes.add(c);
                        }
                    }
                }
                currentNodes = nextNodes;
            }
            return toIntArray(currentNodes);
        }

        // Fallback to XPathEvaluator
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(select, XPathParser::parse);
        Sequence seq = XPathEvaluator.eval(ast, store, contextNode, currentVariables());
        List<Integer> list = new ArrayList<>();
        if (seq instanceof NodeSequence ns) {
            ns.forEachNodeId(list::add);
        } else {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item instanceof NodeItem ni) {
                    list.add(ni.nodeId());
                }
            }
        }
        return toIntArray(list);
    }

    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes,
                                  String[] selects, String[] orders, String[] dataTypes) {
        if (nodes == null || nodes.length <= 1 || selects == null || selects.length == 0) {
            return nodes;
        }

        int numKeys = selects.length;
        int n = nodes.length;

        // Precompute sort keys for each node: keys[i][k]
        Object[][] keys = new Object[n][numKeys];
        Map<String, Sequence> vars = currentVariables();

        for (int i = 0; i < n; i++) {
            int nodeId = nodes[i];
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(store, nodeId, i + 1, n, vars);
            for (int k = 0; k < numKeys; k++) {
                String select = selects[k];
                XPathNode ast = COMPILED_XPATHS.computeIfAbsent(select, XPathParser::parse);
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
                } else {
                    String s1 = v1 != null ? v1.toString() : "";
                    String s2 = v2 != null ? v2.toString() : "";
                    cmp = s1.compareTo(s2);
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
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) return false;
        if (expectedLocalName.equals("*")) return true;
        int code = store.getNameCode(nodeId);
        if (code == -1) return false;
        return store.getNamePool().getLocalName(code).equals(expectedLocalName);
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] arr = new int[list.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = list.get(i);
        }
        return arr;
    }
}

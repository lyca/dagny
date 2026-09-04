package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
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
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime support helper providing high-speed evaluation primitives for compiled bytecode stylesheets.
 */
public final class BytecodeRuntimeHelper {

    private static final Map<String, XPathNode> COMPILED_XPATHS = new ConcurrentHashMap<>();

    private BytecodeRuntimeHelper() {}

    public static boolean test(NodeStore store, int contextNode, String expr) {
        if (expr == null || expr.isBlank()) {
            return false;
        }

        if (expr.equals("true()")) return true;
        if (expr.equals("false()")) return false;

        // Fast-path: attribute equality test, e.g. "@status = 'active'" or "@status='active'"
        if (expr.startsWith("@") && expr.contains("=")) {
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
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1 && !expr.contains("(") && !expr.contains(" ")) {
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
        if (expr.indexOf('/') == -1 && !expr.contains("@") && !expr.contains("(") && !expr.contains(" ")) {
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && matchesElement(store, c, expr)) {
                    return true;
                }
            }
            return false;
        }

        // Full XPath 3.1 fallback
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(expr, XPathParser::parse);
        Sequence result = XPathEvaluator.eval(ast, store, contextNode, Collections.emptyMap());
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
        if (expr.startsWith("@") && expr.length() > 1 && expr.indexOf('/') == -1) {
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
        if (expr.indexOf('/') == -1 && !expr.contains("(") && !expr.contains("@")) {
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
        Sequence result = XPathEvaluator.eval(ast, store, contextNode, Collections.emptyMap());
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
        if (avtPattern.startsWith("{@") && avtPattern.endsWith("}") && avtPattern.indexOf('{', 1) == -1) {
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
                Sequence res = XPathEvaluator.eval(ast, store, contextNode, Collections.emptyMap());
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

        // Fast-path: two-step path like "catalog/book"
        int slash = select.indexOf('/');
        if (slash > 0 && select.indexOf('/', slash + 1) == -1 && !select.contains("@") && !select.contains("(")) {
            String step1 = select.substring(0, slash);
            String step2 = select.substring(slash + 1);
            List<Integer> list = new ArrayList<>();

            for (int c1 = store.getFirstChild(contextNode); c1 != -1; c1 = store.getNextSibling(c1)) {
                if (store.getNodeKind(c1) == NodeKind.ELEMENT) {
                    int code1 = store.getNameCode(c1);
                    if (code1 != -1 && store.getNamePool().getLocalName(code1).equals(step1)) {
                        for (int c2 = store.getFirstChild(c1); c2 != -1; c2 = store.getNextSibling(c2)) {
                            if (store.getNodeKind(c2) == NodeKind.ELEMENT) {
                                int code2 = store.getNameCode(c2);
                                if (code2 != -1 && store.getNamePool().getLocalName(code2).equals(step2)) {
                                    list.add(c2);
                                }
                            }
                        }
                    }
                }
            }
            return toIntArray(list);
        }

        // Fast-path: single element name "childName"
        if (select.indexOf('/') == -1 && !select.contains("@") && !select.contains("(")) {
            List<Integer> list = new ArrayList<>();
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                    int code = store.getNameCode(c);
                    if (code != -1 && store.getNamePool().getLocalName(code).equals(select)) {
                        list.add(c);
                    }
                }
            }
            return toIntArray(list);
        }

        // Fallback to XPathEvaluator
        XPathNode ast = COMPILED_XPATHS.computeIfAbsent(select, XPathParser::parse);
        Sequence seq = XPathEvaluator.eval(ast, store, contextNode, Collections.emptyMap());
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

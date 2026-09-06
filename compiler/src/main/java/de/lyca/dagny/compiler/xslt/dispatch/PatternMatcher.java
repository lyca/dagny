package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Evaluates whether an XPath 3.1 pattern matches an XDM node in a {@link NodeStore}.
 */
public final class PatternMatcher {

    private PatternMatcher() {}

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId) {
        return matches(patternAst, store, nodeId, Collections.emptyMap());
    }

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        if (patternAst == null || nodeId == NodeStore.NULL_NODE) {
            return false;
        }

        if (patternAst instanceof BinaryExpr bin && bin.op() == BinaryOp.UNION) {
            return matches(bin.left(), store, nodeId, vars) || matches(bin.right(), store, nodeId, vars);
        }

        if (patternAst instanceof VariableRefExpr varRef) {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                    store, nodeId, 1, 1, vars, NodeItem.of(store, nodeId), nodeId, NodeItem.of(store, nodeId), true
            );
            Sequence seq = XPathEvaluator.eval(varRef, ctx);
            if (seq != null) {
                SequenceIterator it = seq.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                        return true;
                    }
                }
            }
            return false;
        }

        if (patternAst instanceof FilterExpr filter) {
            XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                    store, nodeId, 1, 1, vars, NodeItem.of(store, nodeId), nodeId, NodeItem.of(store, nodeId), true
            );
            Sequence seq = XPathEvaluator.eval(filter, ctx);
            if (seq != null) {
                SequenceIterator it = seq.iterate();
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                        return true;
                    }
                }
            }
            return false;
        }

        if (patternAst instanceof PathExpr path) {
            // Root document match: "/"
            if (path.isAbsolute() && path.steps().isEmpty()) {
                return store.getNodeKind(nodeId) == NodeKind.DOCUMENT;
            }

            if (path.initialExpr() != null && path.steps().isEmpty()) {
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                        store, nodeId, 1, 1, vars, NodeItem.of(store, nodeId), nodeId, NodeItem.of(store, nodeId), true
                );
                Sequence seq = XPathEvaluator.eval(path.initialExpr(), ctx);
                if (seq != null) {
                    SequenceIterator it = seq.iterate();
                    while (it.hasNext()) {
                        Item item = it.next();
                        if (item instanceof NodeItem ni && ni.nodeStore() == store && ni.nodeId() == nodeId) {
                            return true;
                        }
                    }
                }
                return false;
            }

            if (path.steps().isEmpty()) {
                return false;
            }

            int stepCount = path.steps().size();
            StepExpr lastStep = path.steps().get(stepCount - 1);
            if (!matchesStep(lastStep, store, nodeId, vars)) {
                return false;
            }

            // Single absolute step, e.g. "/book": parent must be document node
            if (path.isAbsolute() && stepCount == 1) {
                int parent = store.getParent(nodeId);
                return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
            }

            // Multi-step pattern, e.g. "chapter/section" or "doc//item"
            return matchPathSteps(path.steps(), stepCount - 2, store, nodeId, path.isAbsolute(), vars);
        }

        if (patternAst instanceof WildcardExpr) {
            return store.getNodeKind(nodeId) == NodeKind.ELEMENT;
        }

        if (patternAst instanceof StepExpr step) {
            return matchesStep(step, store, nodeId, vars);
        }

        return false;
    }

    private static boolean matchPathSteps(java.util.List<StepExpr> steps, int stepIdx, NodeStore store, int currentNode, boolean isAbsolute, Map<String, Sequence> vars) {
        if (stepIdx < 0) {
            if (isAbsolute) {
                int parent = store.getParent(currentNode);
                return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
            }
            return true;
        }

        StepExpr step = steps.get(stepIdx);

        if (step.axis() == Axis.DESCENDANT || step.axis() == Axis.DESCENDANT_OR_SELF) {
            if (stepIdx == 0) {
                return true;
            }
            int ancestor = store.getParent(currentNode);
            while (ancestor != NodeStore.NULL_NODE) {
                if (matchesStep(steps.get(stepIdx - 1), store, ancestor, vars)) {
                    if (matchPathSteps(steps, stepIdx - 2, store, ancestor, isAbsolute, vars)) {
                        return true;
                    }
                }
                ancestor = store.getParent(ancestor);
            }
            return false;
        } else {
            int parent = store.getParent(currentNode);
            if (parent == NodeStore.NULL_NODE || !matchesStep(step, store, parent, vars)) {
                return false;
            }
            return matchPathSteps(steps, stepIdx - 1, store, parent, isAbsolute, vars);
        }
    }

    private static boolean matchesStep(StepExpr step, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        byte kind = store.getNodeKind(nodeId);

        if (step.axis() == Axis.ATTRIBUTE) {
            if (kind != NodeKind.ATTRIBUTE) {
                return false;
            }
        } else {
            // child axis patterns cannot match attributes or document directly
            if (kind == NodeKind.ATTRIBUTE) {
                return false;
            }
            if (kind == NodeKind.DOCUMENT && !(step.nodeTest() instanceof KindTest kt && kt.kind() == NodeKind.DOCUMENT)) {
                return false;
            }
        }

        if (!matchesNodeTest(step.nodeTest(), store, nodeId, step.axis())) {
            return false;
        }

        // Evaluate predicates if present
        if (!step.predicates().isEmpty()) {
            int parent = store.getParent(nodeId);
            int pos = 1;
            int total = 1;
            if (parent != NodeStore.NULL_NODE) {
                int matchedPos = 0;
                int count = 0;
                if (step.axis() == Axis.ATTRIBUTE) {
                    for (int a = store.getFirstAttribute(parent); a != -1; a = store.getNextAttribute(a)) {
                        if (matchesNodeTest(step.nodeTest(), store, a, step.axis())) {
                            count++;
                            if (a == nodeId) matchedPos = count;
                        }
                    }
                } else {
                    for (int c = store.getFirstChild(parent); c != -1; c = store.getNextSibling(c)) {
                        if (matchesNodeTest(step.nodeTest(), store, c, step.axis())) {
                            count++;
                            if (c == nodeId) matchedPos = count;
                        }
                    }
                }
                pos = matchedPos > 0 ? matchedPos : 1;
                total = count > 0 ? count : 1;
            }

            for (XPathNode pred : step.predicates()) {
                Item ctxItem = nodeId != NodeStore.NULL_NODE && store != null ? NodeItem.of(store, nodeId) : null;
                XPathEvaluator.DynamicContext ctx = new XPathEvaluator.DynamicContext(
                        store, nodeId, pos, total, vars, ctxItem, nodeId, ctxItem, true
                );
                Sequence res = XPathEvaluator.eval(pred, ctx);
                Item head = res.head();
                if (head instanceof AtomicItem ai && isNumeric(ai.atomicType())) {
                    long targetPos = Math.round(ai.asDouble());
                    if (targetPos != pos) {
                        return false;
                    }
                } else if (!XdmCoercion.effectiveBooleanValue(res)) {
                    return false;
                }
            }
        }

        return true;
    }

    private static boolean matchesNodeTest(NodeTest test, NodeStore store, int nodeId, Axis axis) {
        byte kind = store.getNodeKind(nodeId);
        if (test instanceof NameTest nt) {
            String local = store.getLocalName(nodeId);
            if (!Objects.equals(nt.localName(), local)) {
                return false;
            }
            String nodeUri = store.getUri(nodeId);
            if (nt.uri() != null) {
                return Objects.equals(nt.uri(), nodeUri);
            } else {
                return nodeUri == null || nodeUri.isEmpty();
            }
        } else if (test instanceof KindTest kt) {
            return kt.kind() == NodeKind.ANY || kt.kind() == kind;
        } else if (test instanceof WildcardTest wt) {
            int code = store.getNameCode(nodeId);
            if (wt.localName() != null) {
                if (code == -1) return false;
                String local = store.getNamePool().getLocalName(code);
                return Objects.equals(wt.localName(), local);
            }
            if (wt.uri() != null) {
                if (code == -1) return false;
                String uri = store.getNamePool().getUri(code);
                return Objects.equals(wt.uri(), uri);
            }
            if (wt.prefix() != null) {
                if (code == -1) return false;
                String p = store.getNamePool().getPrefix(code);
                return Objects.equals(wt.prefix(), p);
            }
            return true;
        }
        return false;
    }

    private static boolean isNumeric(AtomicType type) {
        return type == AtomicType.INTEGER || type == AtomicType.DECIMAL ||
               type == AtomicType.DOUBLE || type == AtomicType.FLOAT;
    }
}

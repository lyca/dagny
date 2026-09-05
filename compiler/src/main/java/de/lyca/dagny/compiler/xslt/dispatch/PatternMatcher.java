package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Sequence;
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
        if (patternAst == null) {
            return false;
        }

        if (patternAst instanceof PathExpr path) {
            // Root document match: "/"
            if (path.isAbsolute() && path.steps().isEmpty()) {
                return store.getNodeKind(nodeId) == NodeKind.DOCUMENT;
            }

            if (path.steps().isEmpty()) {
                return false;
            }

            // Path with steps
            int stepCount = path.steps().size();
            StepExpr lastStep = path.steps().get(stepCount - 1);
            if (!matchesStep(lastStep, store, nodeId, vars)) {
                return false;
            }

            // If absolute single step, e.g. "/book": parent must be document node
            if (path.isAbsolute() && stepCount == 1) {
                int parent = store.getParent(nodeId);
                return parent != NodeStore.NULL_NODE && store.getNodeKind(parent) == NodeKind.DOCUMENT;
            }

            // Multi-step pattern, e.g. "chapter/section"
            int current = nodeId;
            for (int i = stepCount - 2; i >= 0; i--) {
                StepExpr prevStep = path.steps().get(i);
                current = store.getParent(current);
                if (current == NodeStore.NULL_NODE || !matchesStep(prevStep, store, current, vars)) {
                    return false;
                }
            }
            return true;
        }

        if (patternAst instanceof StepExpr step) {
            return matchesStep(step, store, nodeId, vars);
        }

        return false;
    }

    private static boolean matchesStep(StepExpr step, NodeStore store, int nodeId, Map<String, Sequence> vars) {
        byte kind = store.getNodeKind(nodeId);

        if (step.axis() == Axis.ATTRIBUTE) {
            if (kind != NodeKind.ATTRIBUTE) {
                return false;
            }
        } else {
            // child axis patterns cannot match attributes or the document node directly
            if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.DOCUMENT) {
                return false;
            }
        }

        NodeTest test = step.nodeTest();
        if (test instanceof NameTest nt) {
            String local = store.getLocalName(nodeId);
            if (!Objects.equals(nt.localName(), local)) {
                return false;
            }
        } else if (test instanceof KindTest kt) {
            if (kt.kind() != NodeKind.ANY && kt.kind() != kind) {
                return false;
            }
        } else if (test instanceof WildcardTest wt) {
            if (wt.prefix() != null) {
                int code = store.getNameCode(nodeId);
                if (code != -1) {
                    String p = store.getNamePool().getPrefix(code);
                    if (!Objects.equals(wt.prefix(), p)) {
                        return false;
                    }
                }
            }
        } else {
            return false;
        }

        // Evaluate predicates if present
        if (!step.predicates().isEmpty()) {
            for (XPathNode pred : step.predicates()) {
                Sequence res = XPathEvaluator.eval(pred, store, nodeId, vars);
                if (!XdmCoercion.effectiveBooleanValue(res)) {
                    return false;
                }
            }
        }

        return true;
    }
}

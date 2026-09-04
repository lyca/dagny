package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.util.Objects;

/**
 * Evaluates whether an XPath 3.1 pattern matches an XDM node in a {@link NodeStore}.
 */
public final class PatternMatcher {

    private PatternMatcher() {}

    public static boolean matches(XPathNode patternAst, NodeStore store, int nodeId) {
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
            if (!matchesStep(lastStep, store, nodeId)) {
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
                if (current == NodeStore.NULL_NODE || !matchesStep(prevStep, store, current)) {
                    return false;
                }
            }
            return true;
        }

        if (patternAst instanceof StepExpr step) {
            return matchesStep(step, store, nodeId);
        }

        return false;
    }

    private static boolean matchesStep(StepExpr step, NodeStore store, int nodeId) {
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
        } else if (test instanceof WildcardTest) {
            // Matches any element or attribute depending on axis
        } else {
            return false;
        }

        return true;
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.IfExpr;
import de.lyca.dagny.compiler.xpath.ast.KindTest;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.LookupExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.NodeTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SequenceConstructorExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.TreatExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;

import java.util.Objects;

/**
 * Static analyzer for XSLT template match patterns.
 * Inspects pattern ASTs to determine target node kind, specific name fingerprint,
 * and bucket category for indexed template dispatch.
 */
public final class PatternClassifier {

    private PatternClassifier() {}

    public static PatternClassification classify(XPathNode patternAst) {
        return classify(patternAst, NamePool.getDefault());
    }

    public static PatternClassification classify(TemplateRule rule) {
        return classify(rule, NamePool.getDefault());
    }

    public static PatternClassification classify(TemplateRule rule, NamePool namePool) {
        Objects.requireNonNull(rule, "rule must not be null");
        return classify(rule.patternAst(), namePool);
    }

    public static PatternClassification classify(XPathNode patternAst, NamePool namePool) {
        if (patternAst == null) {
            return new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
        }

        XPathNode target = unwrap(patternAst);

        if (target instanceof PathExpr path) {
            if (path.isAbsolute() && path.steps().isEmpty() && path.initialExpr() == null) {
                return new PatternClassification(NodeKind.DOCUMENT, BucketKind.DOCUMENT, false, "", null, null, -1, -1);
            }
            if (!path.steps().isEmpty()) {
                StepExpr lastStep = path.steps().get(path.steps().size() - 1);
                return classifyStep(lastStep, namePool);
            }
            if (path.initialExpr() != null) {
                return classify(path.initialExpr(), namePool);
            }
        }

        if (target instanceof StepExpr step) {
            return classifyStep(step, namePool);
        }

        if (target instanceof WildcardExpr) {
            return new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_WILDCARD, false, "", null, null, -1, -1);
        }

        if (target instanceof BinaryExpr bin) {
            if (bin.op() == BinaryOp.UNION) {
                PatternClassification left = classify(bin.left(), namePool);
                PatternClassification right = classify(bin.right(), namePool);
                if (left.targetNodeKind() == right.targetNodeKind()) {
                    if (left.isNameSpecific() && right.isNameSpecific()
                            && Objects.equals(left.localName(), right.localName())
                            && Objects.equals(left.uri(), right.uri())) {
                        return left;
                    }
                    if (left.targetNodeKind() == NodeKind.ELEMENT) {
                        return new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_WILDCARD, false, "", null, null, -1, -1);
                    }
                    if (left.targetNodeKind() == NodeKind.ATTRIBUTE) {
                        return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_WILDCARD, false, "", null, null, -1, -1);
                    }
                    return new PatternClassification(left.targetNodeKind(), left.bucketKind(), false, "", null, null, -1, -1);
                }
                return new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
            }
            if (bin.op() == BinaryOp.INTERSECT || bin.op() == BinaryOp.EXCEPT) {
                return classify(bin.left(), namePool);
            }
        }

        return new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
    }

    /**
     * Returns {@code true} if the given pattern AST may match namespace nodes according to XSLT 3.0 §5.5.2.
     */
    public static boolean mayMatchNamespaceNode(XPathNode patternAst) {
        if (patternAst == null) {
            return false;
        }
        return switch (patternAst) {
            case ContextItemExpr _ -> true;
            case FilterExpr filter -> mayMatchNamespaceNode(filter.expr());
            case BinaryExpr bin -> switch (bin.op()) {
                case UNION -> mayMatchNamespaceNode(bin.left()) || mayMatchNamespaceNode(bin.right());
                case INTERSECT -> mayMatchNamespaceNode(bin.left()) && mayMatchNamespaceNode(bin.right());
                case EXCEPT -> mayMatchNamespaceNode(bin.left());
                default -> false;
            };
            case StepExpr step -> mayStepMatchNamespaceNode(step);
            case PathExpr path -> {
                if (path.steps().isEmpty()) {
                    yield !path.isAbsolute() && mayMatchNamespaceNode(path.initialExpr());
                }
                yield mayStepMatchNamespaceNode(path.steps().getLast());
            }
            case SimpleMapExpr sme -> sme.isSlash() && sme.right() instanceof ContextItemExpr
                    ? mayMatchNamespaceNode(sme.left())
                    : mayMatchNamespaceNode(sme.right());
            case SequenceConstructorExpr seq -> {
                for (XPathNode item : seq.items()) {
                    if (mayMatchNamespaceNode(item)) {
                        yield true;
                    }
                }
                yield false;
            }
            case VariableRefExpr _, FunctionCallExpr _, DynamicFunctionCallExpr _, LookupExpr _ -> true;
            case IfExpr ifExpr -> mayMatchNamespaceNode(ifExpr.thenExpr()) || mayMatchNamespaceNode(ifExpr.elseExpr());
            case LetExpr letExpr -> mayMatchNamespaceNode(letExpr.returnExpr());
            case TreatExpr treat -> mayMatchNamespaceNode(treat.expr());
            case CastExpr cast -> mayMatchNamespaceNode(cast.expr());
            default -> false;
        };
    }

    private static boolean mayStepMatchNamespaceNode(StepExpr step) {
        Axis axis = step.axis();
        if (axis == Axis.NAMESPACE) {
            return true;
        }
        if (axis == Axis.SELF) {
            NodeTest test = step.nodeTest();
            return test instanceof KindTest kt
                    && (kt.kind() == NodeKind.NAMESPACE || kt.kind() == NodeKind.ANY);
        }
        if (axis == Axis.CHILD) {
            NodeTest test = step.nodeTest();
            return test instanceof KindTest kt && kt.kind() == NodeKind.NAMESPACE;
        }
        return false;
    }

    private static XPathNode unwrap(XPathNode node) {
        while (node instanceof FilterExpr filter) {
            node = filter.expr();
        }
        return node;
    }

    private static PatternClassification classifyStep(StepExpr step, NamePool namePool) {
        Axis axis = step.axis();
        NodeTest test = step.nodeTest();

        if (axis == Axis.ATTRIBUTE) {
            return classifyAttributeTest(test, namePool);
        }
        if (axis == Axis.NAMESPACE) {
            return classifyNamespaceTest(test, namePool);
        }

        return classifyElementOrGeneralTest(axis, test, namePool);
    }

    private static PatternClassification classifyNamespaceTest(NodeTest test, NamePool namePool) {
        return new PatternClassification(NodeKind.NAMESPACE, BucketKind.NAMESPACE, false, "", null, null, -1, -1);
    }

    private static PatternClassification classifyAttributeTest(NodeTest test, NamePool namePool) {
        if (test instanceof NameTest nt) {
            String p = nt.prefix() != null ? nt.prefix() : "";
            String u = nt.uri() != null ? nt.uri() : "";
            String l = nt.localName();
            int fp = namePool != null ? namePool.getFingerprint(u, l) : -1;
            int nc = namePool != null ? namePool.allocate(p, u, l) : -1;
            return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_SPECIFIC, true, p, l, u, fp, nc);
        }

        if (test instanceof WildcardTest) {
            return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_WILDCARD, false, "", null, null, -1, -1);
        }

        if (test instanceof KindTest kt) {
            String[] qn = extractKindTestQName(kt.name());
            if (qn != null) {
                String u = qn[0];
                String l = qn[1];
                int fp = namePool != null ? namePool.getFingerprint(u, l) : -1;
                int nc = namePool != null ? namePool.allocate("", u, l) : -1;
                return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_SPECIFIC, true, "", l, u, fp, nc);
            }
            return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_WILDCARD, false, "", null, null, -1, -1);
        }

        return new PatternClassification(NodeKind.ATTRIBUTE, BucketKind.ATTRIBUTE_WILDCARD, false, "", null, null, -1, -1);
    }

    private static PatternClassification classifyElementOrGeneralTest(Axis axis, NodeTest test, NamePool namePool) {
        if (test instanceof NameTest nt) {
            String p = nt.prefix() != null ? nt.prefix() : "";
            String u = nt.uri() != null ? nt.uri() : "";
            String l = nt.localName();
            int fp = namePool != null ? namePool.getFingerprint(u, l) : -1;
            int nc = namePool != null ? namePool.allocate(p, u, l) : -1;
            return new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_SPECIFIC, true, p, l, u, fp, nc);
        }

        if (test instanceof WildcardTest) {
            return new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_WILDCARD, false, "", null, null, -1, -1);
        }

        if (test instanceof KindTest kt) {
            return switch (kt.kind()) {
                case NodeKind.ELEMENT -> {
                    String[] qn = extractKindTestQName(kt.name());
                    if (qn != null) {
                        String u = qn[0];
                        String l = qn[1];
                        int fp = namePool != null ? namePool.getFingerprint(u, l) : -1;
                        int nc = namePool != null ? namePool.allocate("", u, l) : -1;
                        yield new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_SPECIFIC, true, "", l, u, fp, nc);
                    }
                    yield new PatternClassification(NodeKind.ELEMENT, BucketKind.ELEMENT_WILDCARD, false, "", null, null, -1, -1);
                }
                case NodeKind.TEXT ->
                        new PatternClassification(NodeKind.TEXT, BucketKind.TEXT, false, "", null, null, -1, -1);
                case NodeKind.DOCUMENT ->
                        new PatternClassification(NodeKind.DOCUMENT, BucketKind.DOCUMENT, false, "", null, null, -1, -1);
                case NodeKind.COMMENT ->
                        new PatternClassification(NodeKind.COMMENT, BucketKind.COMMENT, false, "", null, null, -1, -1);
                case NodeKind.PROCESSING_INSTRUCTION ->
                        new PatternClassification(NodeKind.PROCESSING_INSTRUCTION, BucketKind.PROCESSING_INSTRUCTION, false, "", null, null, -1, -1);
                case NodeKind.NAMESPACE ->
                        new PatternClassification(NodeKind.NAMESPACE, BucketKind.NAMESPACE, false, "", null, null, -1, -1);
                case NodeKind.ANY ->
                        new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
                default ->
                        new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
            };
        }

        return new PatternClassification(NodeKind.ANY, BucketKind.ANY_NODE, false, "", null, null, -1, -1);
    }

    private static String[] extractKindTestQName(String name) {
        if (name == null || name.isEmpty() || name.equals("*")) {
            return null;
        }
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close > 1) {
                return new String[] { name.substring(2, close), name.substring(close + 1) };
            }
            return null;
        }
        if (name.startsWith("xml:")) {
            return new String[] { NamePool.NS_XML, name.substring(4) };
        }
        if (name.indexOf(':') >= 0) {
            return null;
        }
        return new String[] { "", name };
    }
}

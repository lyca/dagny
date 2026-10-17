package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class XPathNodePathEvaluator {
    private XPathNodePathEvaluator() {}

    static Sequence evalPathFunction(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() > 1) {
            throw new XsltStaticError("XPST0017", "fn:path() takes at most 1 argument, but " + fn.arguments().size() + " provided");
        }
        NodeItem targetNodeItem;
        if (fn.arguments().isEmpty()) {
            if (ctx.contextItem() != null) {
                if (ctx.contextItem() instanceof NodeItem ni) {
                    targetNodeItem = ni;
                } else {
                    throw new XsltDynamicError("XPTY0004", "Context item for fn:path() is not a node: " + ctx.contextItem());
                }
            } else if (ctx.contextNode() != NodeStore.NULL_NODE && ctx.store() != null) {
                targetNodeItem = NodeItem.of(ctx.store(), ctx.contextNode());
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:path()");
            }
        } else {
            Sequence arg = XPathEvaluator.eval(fn.arguments().get(0), ctx);
            if (arg == null || arg.isEmpty()) {
                return Sequence.empty();
            }
            Item item = arg.head();
            if (item instanceof NodeItem ni) {
                targetNodeItem = ni;
            } else {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:path() is not a node: " + item);
            }
        }

        return evalPathForNode(targetNodeItem);
    }

    static Sequence evalPathForNode(NodeItem nodeItem) {
        if (nodeItem.parentItem() != null && nodeItem.nodeKind() == NodeKind.NAMESPACE) {
            String parentPath = evalPathForNode(nodeItem.parentItem()).head().stringValue();
            String step = computePathStep(nodeItem.nodeStore(), nodeItem.nodeId());
            return StringValue.of(parentPath.equals("/") ? "/" + step : parentPath + "/" + step);
        }
        return evalPathForNode(nodeItem.nodeStore(), nodeItem.nodeId());
    }

    static Sequence evalPathForNode(NodeStore targetStore, int targetNode) {
        byte targetKind = targetStore.getNodeKind(targetNode);
        if (targetKind == NodeKind.DOCUMENT) {
            return StringValue.of("/");
        }

        List<Integer> chain = new ArrayList<>();
        int curr = targetNode;
        while (curr != NodeStore.NULL_NODE && curr >= 0) {
            chain.add(curr);
            int parent = targetStore.getParent(curr);
            if (parent == curr || parent == NodeStore.NULL_NODE || parent < 0) {
                break;
            }
            curr = parent;
        }
        Collections.reverse(chain);

        int rootNode = chain.get(0);
        byte rootKind = targetStore.getNodeKind(rootNode);

        StringBuilder sb = new StringBuilder();
        if (rootKind == NodeKind.DOCUMENT) {
            if (chain.size() == 1) {
                return StringValue.of("/");
            }
        } else {
            sb.append("Q{http://www.w3.org/2005/xpath-functions}root()");
        }

        for (int i = (rootKind == NodeKind.DOCUMENT ? 1 : 0); i < chain.size(); i++) {
            if (rootKind != NodeKind.DOCUMENT && i == 0) {
                continue;
            }
            int node = chain.get(i);
            sb.append("/").append(computePathStep(targetStore, node));
        }
        return StringValue.of(sb.toString());
    }

    static String computePathStep(NodeStore store, int nodeId) {
        byte kind = store.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                String name = "Q{" + (uri != null ? uri : "") + "}" + local;
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.ELEMENT) {
                        int pCode = store.getNameCode(prev);
                        String pLocal = store.getNamePool().getLocalName(pCode);
                        String pUri = store.getNamePool().getUri(pCode);
                        boolean uriMatches = (uri == null || uri.isEmpty())
                                ? (pUri == null || pUri.isEmpty())
                                : uri.equals(pUri);
                        if (local.equals(pLocal) && uriMatches) {
                            index++;
                        }
                    }
                    prev = store.getPrevSibling(prev);
                }
                return name + "[" + index + "]";
            }
            case NodeKind.ATTRIBUTE -> {
                int code = store.getNameCode(nodeId);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                if (uri == null || uri.isEmpty()) {
                    return "@" + local;
                }
                return "@Q{" + uri + "}" + local;
            }
            case NodeKind.TEXT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.TEXT) {
                        index++;
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "text()[" + index + "]";
            }
            case NodeKind.COMMENT -> {
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.COMMENT) {
                        index++;
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "comment()[" + index + "]";
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = store.getNameCode(nodeId);
                String target = store.getNamePool().getLocalName(code);
                int index = 1;
                int prev = store.getPrevSibling(nodeId);
                while (prev != NodeStore.NULL_NODE && prev >= 0) {
                    if (store.getNodeKind(prev) == NodeKind.PROCESSING_INSTRUCTION) {
                        int pCode = store.getNameCode(prev);
                        String pTarget = store.getNamePool().getLocalName(pCode);
                        if (target.equals(pTarget)) {
                            index++;
                        }
                    }
                    prev = store.getPrevSibling(prev);
                }
                return "processing-instruction(" + target + ")[" + index + "]";
            }
            case NodeKind.NAMESPACE -> {
                int code = store.getNameCode(nodeId);
                String prefix = store.getNamePool().getLocalName(code);
                return "namespace::" + (prefix != null && !prefix.isEmpty() ? prefix : "Q{}");
            }
            default -> {
                return "node()[1]";
            }
        }
    }



}

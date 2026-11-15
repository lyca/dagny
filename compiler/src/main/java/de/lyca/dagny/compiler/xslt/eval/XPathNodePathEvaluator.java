package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

final class XPathNodePathEvaluator {
    private XPathNodePathEvaluator() {}

    static Sequence evalPathFunction(FunctionCallExpr fn, DynamicContext ctx) {
        if (fn.arguments().size() > 1) {
            throw new XsltStaticError("XPST0017", "fn:path() takes at most 1 argument, but " + fn.arguments().size() + " provided");
        }
        NodeItem targetNodeItem;
        if (fn.arguments().isEmpty()) {
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:path()");
            }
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
        return evalPathForNode(nodeItem.nodeStore(), nodeItem.nodeId());
    }

    static Sequence evalPathForNode(NodeStore targetStore, int targetNode) {
        return NodePathFunctions.pathForNode(targetStore, targetNode);
    }
}

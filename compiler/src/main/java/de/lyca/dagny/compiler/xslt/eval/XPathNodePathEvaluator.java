// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator.DynamicContext;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.ArrayList;
import java.util.List;

final class XPathNodePathEvaluator {
    private XPathNodePathEvaluator() {}

    static Sequence evalStepExpr(StepExpr step, DynamicContext ctx) {
        if (ctx.isFocusAbsent()) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        if (ctx.contextItem() != null && !(ctx.contextItem() instanceof XdmNode)) {
            throw new XsltDynamicError("XPTY0019", "Context item is not a node for axis step: " + ctx.contextItem());
        }
        if (ctx.contextItem() instanceof StreamedNodeItem sni) {
            return XPathEvaluator.evalStreamedPath(sni, List.of(step), ctx);
        }
        NodeStore store;
        int nodeId;
        if (ctx.contextItem() instanceof NodeItem ni) {
            store = ni.nodeStore();
            nodeId = ni.nodeId();
        } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
            store = ctx.store();
            nodeId = ctx.contextNode();
        } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
            return XPathEvaluator.evalStreamedPath(ctx.controller().currentStreamedNode(), List.of(step), ctx);
        } else {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for axis step");
        }
        NodeSequence current = NodeSequence.of(store, new int[]{nodeId}, 1);
        NodeSequence items = XPathEvaluator.evalStep(current, step, ctx);
        return items.isEmpty() ? Sequence.empty() : items;
    }

    static Sequence evalPath(boolean isAbsolute, XPathNode initialExpr, List<StepExpr> steps, DynamicContext ctx) {
        if (initialExpr != null && steps.isEmpty()) {
            return XPathEvaluator.eval(initialExpr, ctx);
        }
        NodeSequence currentNs = null;
        List<NodeItem> currentMulti = null;

        if (initialExpr != null) {
            Sequence initSeq = XPathEvaluator.eval(initialExpr, ctx);
            if (initSeq instanceof StreamedNodeItem sni) {
                return XPathEvaluator.evalStreamedPath(sni, steps, ctx);
            }
            if (initSeq == null || initSeq.isEmpty()) {
                return Sequence.empty();
            }
            if (initSeq instanceof NodeSequence ns) {
                currentNs = ns;
            } else {
                List<NodeItem> list = new ArrayList<>(initSeq.size());
                SequenceIterator it = initSeq.iterate();
                NodeStore firstStore = null;
                boolean sameStore = true;
                while (it.hasNext()) {
                    Item item = it.next();
                    if (item instanceof NodeItem ni) {
                        list.add(ni);
                        if (firstStore == null) {
                            firstStore = ni.nodeStore();
                        } else if (firstStore != ni.nodeStore()) {
                            sameStore = false;
                        }
                    } else if (item != null && !steps.isEmpty()) {
                        throw new XsltDynamicError("XPTY0019", "Path step requires node, found: " + item);
                    }
                }
                if (list.isEmpty()) {
                    return Sequence.empty();
                }
                if (sameStore && firstStore != null) {
                    int sz = list.size();
                    int[] ids = new int[sz];
                    for (int i = 0; i < sz; i++) {
                        ids[i] = list.get(i).nodeId();
                    }
                    currentNs = NodeSequence.of(firstStore, ids, sz);
                } else {
                    currentMulti = list;
                }
            }
        } else if (isAbsolute) {
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for absolute path expression");
            }
            if (ctx.contextItem() != null && !(ctx.contextItem() instanceof NodeItem) && !(ctx.contextItem() instanceof StreamedNodeItem)) {
                throw new XsltDynamicError("XPTY0020", "Context item is not a node for path expression");
            }
            if (ctx.contextItem() instanceof NodeItem ni) {
                currentNs = NodeSequence.of(ni.nodeStore(), new int[]{findDocumentRoot(ni.nodeStore(), ni.nodeId())}, 1);
            } else if (ctx.contextItem() instanceof StreamedNodeItem sni) {
                return XPathEvaluator.evalStreamedPath(new StreamedNodeItem(sni.streamContext(), NodeKind.DOCUMENT, 0, "", "", "", ""), steps, ctx);
            } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                currentNs = NodeSequence.of(ctx.store(), new int[]{findDocumentRoot(ctx.store(), ctx.contextNode())}, 1);
            } else if (ctx.controller() != null && ctx.controller().hasStreamContext()) {
                StreamContext sc = ctx.controller().streamContext();
                if (sc != null) {
                    return XPathEvaluator.evalStreamedPath(new StreamedNodeItem(sc, NodeKind.DOCUMENT, 0, "", "", "", ""), steps, ctx);
                }
                throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item / root document is absent");
            }
        } else {
            if (ctx.isFocusAbsent()) {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
            }
            if (ctx.contextItem() != null) {
                if (ctx.contextItem() instanceof NodeItem ni) {
                    currentNs = NodeSequence.of(ni.nodeStore(), new int[]{ni.nodeId()}, 1);
                } else if (ctx.contextItem() instanceof StreamedNodeItem sni) {
                    return XPathEvaluator.evalStreamedPath(sni, steps, ctx);
                } else {
                    throw new XsltDynamicError("XPTY0020", "Context item is not a node");
                }
            } else if (ctx.contextNode() >= 0 && ctx.store() != null) {
                currentNs = NodeSequence.of(ctx.store(), new int[]{ctx.contextNode()}, 1);
            } else if (ctx.controller() != null && ctx.controller().hasStreamContext() && ctx.controller().currentStreamedNode() != null) {
                return XPathEvaluator.evalStreamedPath(ctx.controller().currentStreamedNode(), steps, ctx);
            } else {
                throw new XsltDynamicError("XPDY0002", "Context item is absent for relative path expression");
            }
        }

        if (currentNs != null) {
            for (StepExpr step : steps) {
                if (currentNs.isEmpty()) {
                    return Sequence.empty();
                }
                currentNs = XPathEvaluator.evalStep(currentNs, step, ctx);
            }
            return currentNs.isEmpty() ? Sequence.empty() : currentNs;
        }

        List<NodeItem> current = currentMulti;
        for (StepExpr step : steps) {
            current = XPathEvaluator.evalStep(current, step, ctx);
            if (current.isEmpty()) {
                return Sequence.empty();
            }
        }
        return XPathEvaluator.toDocumentOrderedNodeSequence(current);
    }

    private static int findDocumentRoot(NodeStore s, int startNode) {
        int docNode = s.getDocumentNode();
        if (docNode >= 0 && s.getNodeKind(docNode) == NodeKind.DOCUMENT) {
            return docNode;
        }
        int curr = startNode;
        while (true) {
            int p = s.getParent(curr);
            if (p < 0) break;
            curr = p;
        }
        if (curr < 0 || s.getNodeKind(curr) != NodeKind.DOCUMENT) {
            throw new XsltDynamicError("XPDY0050", "The root of the tree containing the context node is not a document node");
        }
        return curr;
    }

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

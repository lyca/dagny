package de.lyca.dagny.runtime.streaming;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.IterateRuntime;
import de.lyca.dagny.runtime.transform.TransformRuntime;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;

/**
 * Dispatcher helper that executes apply-templates, for-each, and iterate instructions
 * over an active unbuffered {@link StreamContext}.
 */
public final class StreamingTemplateDispatcher {

    private StreamingTemplateDispatcher() {}

    /**
     * Determines whether execution is currently active on an unbuffered streaming cursor.
     */
    public static boolean isStreaming(Controller controller, NodeStore store, int contextNode) {
        if (contextNode >= 1_000_000_000) {
            if (controller != null && controller.hasStreamContext()) {
                Item item = controller.getSyntheticItem(contextNode);
                return item instanceof StreamedNodeItem;
            }
            return false;
        }
        return (store == null || contextNode < 0) && controller != null && controller.hasStreamContext();
    }

    /**
     * Dispatches xsl:apply-templates forward over the active stream.
     * Evaluates templates against each StreamedNodeItem; templates in non-streamable modes
     * automatically switch to burst-mode via {@link StaxStreamCursor#materializeSubtree()}.
     */
    public static void dispatchApplyTemplates(CompiledStylesheet stylesheet, Controller controller,
                                             Object selectAst, String mode, XmlSerializer serializer) {
        if (controller == null || !controller.hasStreamContext()) {
            return;
        }
        StreamContext sCtx = controller.streamContext();
        String effMode = mode != null ? mode : "#default";
        Controller.StreamingNavigatorBridge bridge = controller.streamingNavigatorBridge();

        try {
            int[] pos = new int[] { 0 };
            if (selectAst != null) {
                bridge.navigate(controller, sCtx, selectAst, (item, store, contextNode, depth) -> {
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    boolean sliceMaterialized = false;
                    try {
                        if (store != null || contextNode >= 0) {
                            stylesheet.applyTemplates(controller, store, contextNode, effMode, serializer);
                        } else {
                            boolean isStreamable = stylesheet.isModeStreamable(effMode);
                            if (!isStreamable) {
                                NodeItem slice = sCtx.cursor().materializeSubtree();
                                sliceMaterialized = true;
                                stylesheet.applyTemplates(controller, slice.nodeStore(), slice.nodeId(), effMode, serializer);
                            } else {
                                StreamedNodeItem prevNode = sCtx.currentNode();
                                if (item != null) sCtx.setCurrentNode(item);
                                int cNode = contextNode;
                                boolean synthRegistered = false;
                                if (cNode < 0 && item != null) {
                                    cNode = controller.registerSyntheticItem(item);
                                    synthRegistered = true;
                                }
                                try {
                                    stylesheet.applyTemplates(controller, null, cNode, effMode, serializer);
                                } finally {
                                    if (synthRegistered) {
                                        controller.removeSyntheticItem(cNode);
                                    }
                                    sCtx.setCurrentNode(prevNode);
                                }
                            }
                        }
                    } finally {
                        TransformRuntime.popIteration();
                    }
                    if (!sliceMaterialized && item != null && item.nodeKind() == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT && sCtx.depth() >= depth) {
                        sCtx.cursor().skipSubtree(depth);
                    }
                });
            } else {
                int parentDepth = sCtx.depth();
                while (sCtx.nextChildNode(parentDepth)) {
                    int chDepth = sCtx.depth();
                    StreamedNodeItem item = sCtx.currentNode();
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    boolean sliceMaterialized = false;
                    try {
                        boolean isStreamable = stylesheet.isModeStreamable(effMode);
                        if (!isStreamable) {
                            NodeItem slice = sCtx.cursor().materializeSubtree();
                            sliceMaterialized = true;
                            stylesheet.applyTemplates(controller, slice.nodeStore(), slice.nodeId(), effMode, serializer);
                        } else {
                            int cNode = controller.registerSyntheticItem(item);
                            try {
                                stylesheet.applyTemplates(controller, null, cNode, effMode, serializer);
                            } finally {
                                controller.removeSyntheticItem(cNode);
                            }
                        }
                    } finally {
                        TransformRuntime.popIteration();
                    }
                    if (!sliceMaterialized && item != null && item.nodeKind() == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT && sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
            }
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new RuntimeException("Error during streaming apply-templates", e);
        }
    }

    /**
     * Runs forward streaming xsl:for-each loop over matching nodes.
     */
    public static void runStreamingForEach(CompiledStylesheet stylesheet, Controller controller,
                                           int feIdx, Object selectAst, XmlSerializer serializer) {
        if (controller == null || !controller.hasStreamContext()) {
            return;
        }
        StreamContext sCtx = controller.streamContext();
        Controller.StreamingNavigatorBridge bridge = controller.streamingNavigatorBridge();
        int[] pos = new int[] { 0 };

        try {
            if (bridge != null) {
                bridge.navigate(controller, sCtx, selectAst, (item, store, contextNode, depth) -> {
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    StreamedNodeItem prevNode = sCtx.currentNode();
                    if (item != null) sCtx.setCurrentNode(item);
                    int cNode = contextNode;
                    boolean synthRegistered = false;
                    if (cNode < 0 && item != null) {
                        cNode = controller.registerSyntheticItem(item);
                        synthRegistered = true;
                    }
                    try {
                        stylesheet.invokeForEachBody(feIdx, controller, store, cNode, serializer);
                    } finally {
                        if (synthRegistered) {
                            controller.removeSyntheticItem(cNode);
                        }
                        sCtx.setCurrentNode(prevNode);
                        TransformRuntime.popIteration();
                    }
                    if (item != null && item.nodeKind() == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT && sCtx.depth() >= depth) {
                        sCtx.cursor().skipSubtree(depth);
                    }
                });
            } else {
                int parentDepth = sCtx.depth();
                while (sCtx.nextChildElement(parentDepth)) {
                    int chDepth = sCtx.depth();
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    StreamedNodeItem item = sCtx.currentNode();
                    int cNode = controller.registerSyntheticItem(item);
                    try {
                        stylesheet.invokeForEachBody(feIdx, controller, null, cNode, serializer);
                    } finally {
                        controller.removeSyntheticItem(cNode);
                        TransformRuntime.popIteration();
                    }
                    if (sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
            }
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new RuntimeException("Error during streaming for-each", e);
        }
    }

    /**
     * Runs forward streaming xsl:iterate loop over matching nodes with parameter propagation
     * (xsl:next-iteration), break support (xsl:break), and on-completion invocation.
     */
    public static void runStreamingIterate(CompiledStylesheet stylesheet, Controller controller,
                                          int iterIdx, Object selectAst, XmlSerializer serializer,
                                          boolean hasOnCompletion) {
        if (controller == null || !controller.hasStreamContext()) {
            return;
        }
        StreamContext sCtx = controller.streamContext();
        Controller.StreamingNavigatorBridge bridge = controller.streamingNavigatorBridge();
        int[] pos = new int[] { 0 };
        boolean[] broken = new boolean[] { false };

        try {
            if (bridge != null) {
                bridge.navigate(controller, sCtx, selectAst, (item, store, contextNode, depth) -> {
                    if (broken[0]) return;
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    StreamedNodeItem prevNode = sCtx.currentNode();
                    if (item != null) sCtx.setCurrentNode(item);
                    int cNode = contextNode;
                    boolean synthRegistered = false;
                    if (cNode < 0 && item != null) {
                        cNode = controller.registerSyntheticItem(item);
                        synthRegistered = true;
                    }
                    try {
                        stylesheet.invokeIterateBody(iterIdx, controller, store, cNode, serializer);
                    } finally {
                        if (synthRegistered) {
                            controller.removeSyntheticItem(cNode);
                        }
                        sCtx.setCurrentNode(prevNode);
                        TransformRuntime.popIteration();
                    }
                    if (IterateRuntime.isIterateBreak(controller)) {
                        IterateRuntime.clearIterateBreak(controller);
                        broken[0] = true;
                        return;
                    }
                    IterateRuntime.advanceIterateParams(controller);
                    if (item != null && item.nodeKind() == de.lyca.dagny.runtime.nodestore.NodeKind.ELEMENT && sCtx.depth() >= depth) {
                        sCtx.cursor().skipSubtree(depth);
                    }
                });
                if (!broken[0] && hasOnCompletion) {
                    stylesheet.invokeIterateOnCompletion(iterIdx, controller, null, -1, serializer);
                }
            } else {
                int parentDepth = sCtx.depth();
                while (sCtx.nextChildElement(parentDepth)) {
                    if (broken[0]) break;
                    int chDepth = sCtx.depth();
                    pos[0]++;
                    TransformRuntime.pushIteration(pos[0], -1);
                    StreamedNodeItem item = sCtx.currentNode();
                    int cNode = controller.registerSyntheticItem(item);
                    try {
                        stylesheet.invokeIterateBody(iterIdx, controller, null, cNode, serializer);
                    } finally {
                        controller.removeSyntheticItem(cNode);
                        TransformRuntime.popIteration();
                    }
                    if (IterateRuntime.isIterateBreak(controller)) {
                        IterateRuntime.clearIterateBreak(controller);
                        broken[0] = true;
                        if (sCtx.depth() >= chDepth) {
                            sCtx.cursor().skipSubtree(chDepth);
                        }
                        break;
                    }
                    IterateRuntime.advanceIterateParams(controller);
                    if (sCtx.depth() >= chDepth) {
                        sCtx.cursor().skipSubtree(chDepth);
                    }
                }
                if (!broken[0] && hasOnCompletion) {
                    stylesheet.invokeIterateOnCompletion(iterIdx, controller, null, -1, serializer);
                }
            }
        } catch (Exception e) {
            if (e instanceof RuntimeException re) throw re;
            throw new RuntimeException("Error during streaming iterate", e);
        }
    }
}

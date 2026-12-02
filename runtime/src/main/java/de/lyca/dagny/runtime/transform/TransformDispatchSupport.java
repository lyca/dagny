// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static de.lyca.dagny.runtime.transform.TransformRuntime.getController;

/**
 * Runtime dispatch support for {@link TransformRuntime} covering focus resolution,
 * node selection, capture serializers, mode config lookup, and compiled function lookup.
 */
final class TransformDispatchSupport {

    private static final int[] EMPTY_INT_ARRAY = new int[0];

    private TransformDispatchSupport() {}

    static Sequence contextItem(Controller controller, NodeStore store, int contextNode) {
        if (contextNode < 0) {
            if (controller != null && controller.currentIterationItem() != null) {
                return controller.currentIterationItem();
            }
            if (controller != null && controller.hasStreamContext()) {
                StreamedNodeItem sni = controller.streamContext().currentNode();
                if (sni != null) return sni;
            }
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item synth = TransformRuntime.getSyntheticItem(contextNode);
            if (synth != null) return synth;
        }
        if (store == null) {
            throw new XsltDynamicError("XPDY0002", "Context item is absent");
        }
        return NodeItem.of(store, contextNode);
    }

    static Controller initTransform(Controller controller) {
        if (controller == null) controller = getController();
        TransformRuntime.setupControllerHooks(controller);
        while (controller.frameCount() > 1) controller.popFrame();
        controller.setTemporaryOutputDepth(0);
        for (Map.Entry<String, Sequence> entry : controller.suppliedParameters().entrySet()) {
            controller.globalFrame().setVariable(entry.getKey(), entry.getValue());
        }
        if (controller.tunnelStack().isEmpty()) controller.tunnelStack().push(new HashMap<>());
        if (controller.modeStack().isEmpty()) controller.modeStack().push("#default");
        NodeStore initDoc = controller.initialDocument();
        if (initDoc != null && initDoc.getDocumentUri() != null) {
            controller.documentCache().put(initDoc.getDocumentUri(), initDoc);
        }
        return controller;
    }

    static void runCompiledStylesheet(CompiledStylesheet stylesheet, NodeStore store, String mode, String template, XmlSerializer serializer) {
        if (Controller.CURRENT.isBound()) {
            Controller ctrl = Controller.CURRENT.get();
            ctrl.setActiveCompiledStylesheet(stylesheet);
            if (stylesheet != null) ctrl.bindExecutableIfAbsent(stylesheet.getExecutable());
            stylesheet.transform(ctrl, store, mode, template, serializer);
        } else {
            Controller fresh = new Controller();
            fresh.setActiveCompiledStylesheet(stylesheet);
            if (stylesheet != null) fresh.bindExecutableIfAbsent(stylesheet.getExecutable());
            ScopedValue.where(Controller.CURRENT, fresh).run(() ->
                    stylesheet.transform(fresh, store, mode, template, serializer));
        }
    }

    static Integer getFunctionIndex(String name, int arity) {
        Controller ctrl = getController();
        return (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().getFunctionIndex(name, arity) : null;
    }

    static void initStylesheetKeys() {
        Controller ctrl = getController();
        if (ctrl != null && ctrl.getExecutable() != null && !ctrl.getExecutable().keys().isEmpty()) {
            ctrl.setCurrentKeys(new ArrayList<>(ctrl.getExecutable().keys().values()));
        }
    }

    static void initStylesheetAccumulators() {
        Controller ctrl = getController();
        if (ctrl != null && ctrl.getExecutable() != null && !ctrl.getExecutable().accumulators().isEmpty()) {
            ctrl.setCurrentAccumulators(new ArrayList<>(ctrl.getExecutable().accumulators().values()));
        }
    }

    static String getModeOnMultipleMatch(String mode) {
        Controller ctrl = getController();
        TransformRuntime.ModeConfig cfg = (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().modeConfig() : null;
        if (cfg != null && cfg.backwardsCompatible()) return "use-last";
        if (cfg == null || cfg.modeNames() == null) return "use-last";
        String norm = TransformRuntime.normalizeMode(mode);
        for (int i = 0; i < cfg.modeNames().length; i++) {
            if (Objects.equals(norm, TransformRuntime.normalizeMode(cfg.modeNames()[i]))) {
                return (cfg.onMultipleMatches() != null && i < cfg.onMultipleMatches().length && cfg.onMultipleMatches()[i] != null)
                        ? cfg.onMultipleMatches()[i] : "use-last";
            }
        }
        return "use-last";
    }

    static String getModeOnNoMatch(String mode) {
        Controller ctrl = getController();
        TransformRuntime.ModeConfig cfg = (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().modeConfig() : null;
        if (cfg == null || cfg.modeNames() == null) return "text-only-copy";
        String norm = TransformRuntime.normalizeMode(mode);
        for (int i = 0; i < cfg.modeNames().length; i++) {
            if (Objects.equals(norm, TransformRuntime.normalizeMode(cfg.modeNames()[i]))) {
                return (cfg.onNoMatches() != null && i < cfg.onNoMatches().length && cfg.onNoMatches()[i] != null)
                        ? cfg.onNoMatches()[i] : "text-only-copy";
            }
        }
        return "text-only-copy";
    }

    static int[] selectNodes(NodeStore store, int contextNode, Object ast) {
        Controller ctrl = getController();
        NodeStore origStore = store;
        store = ctrl.resolveStore(store, contextNode);
        contextNode = ctrl.resolveNodeId(contextNode);
        if (ast == null) {
            if (ctrl != null && TransientNodeRegistry.isSyntheticId(contextNode)) {
                Item synth = ctrl.getSyntheticItem(contextNode);
                if (synth != null && !(synth instanceof NodeItem)) {
                    throw new XsltDynamicError("XTTE0510", "Context item is not a node for xsl:apply-templates: " + synth);
                }
            }
            if (ctrl != null && contextNode == NodeStore.NULL_NODE && ctrl.currentIterationItem() != null) {
                if (!(ctrl.currentIterationItem() instanceof NodeItem)) {
                    throw new XsltDynamicError("XTTE0510", "Context item is not a node for xsl:apply-templates: " + ctrl.currentIterationItem());
                }
            }
            if (contextNode < 0) throw new XsltDynamicError("XPDY0002", "Context item is absent");
            if (store == null) return EMPTY_INT_ARRAY;
            int[] buf = new int[16];
            int count = 0;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                if (count == buf.length) buf = Arrays.copyOf(buf, buf.length << 1);
                buf[count++] = (store != origStore) ? ctrl.registerSyntheticItem(NodeItem.of(store, c)) : c;
            }
            return count == 0 ? EMPTY_INT_ARRAY : (count == buf.length ? buf : Arrays.copyOf(buf, count));
        }
        Sequence seq = ctrl.evalSequence(store, contextNode, ast);
        int size = seq.size();
        if (size == 0) return EMPTY_INT_ARRAY;
        int[] result = new int[size];
        if (seq instanceof NodeSequence ns) {
            if (ns.nodeStore() == origStore) {
                System.arraycopy(ns.nodeIds(), 0, result, 0, size);
            } else {
                int[] ids = ns.nodeIds();
                NodeStore s = ns.nodeStore();
                for (int i = 0; i < size; i++) result[i] = ctrl.registerSyntheticItem(NodeItem.of(s, ids[i]));
            }
            return result;
        }
        int idx = 0;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (idx >= result.length) result = Arrays.copyOf(result, Math.max(result.length * 2, idx + 1));
            if (item instanceof NodeItem ni) {
                result[idx++] = (ni.nodeStore() != origStore) ? ctrl.registerSyntheticItem(ni) : ni.nodeId();
            } else if (item != null) {
                result[idx++] = ctrl.registerSyntheticItem(item);
            }
        }
        return idx == result.length ? result : Arrays.copyOf(result, idx);
    }

    static void setCurrentLocation(String moduleUri, int line, int col) {
        Controller c = getController();
        if (c != null) {
            String mod = moduleUri != null ? moduleUri : (c.activeCompiledStylesheet() != null ? c.activeCompiledStylesheet().baseUri() : null);
            c.setCurrentLocation(SourceLocation.of(mod, line, col));
        }
    }

    static XmlSerializer createCaptureSerializer(boolean hasAsType) {
        enterTemporaryOutputState();
        return new CaptureSerializer(hasAsType);
    }

    static XmlSerializer createTemplateCaptureSerializer() {
        CaptureSerializer cs = new CaptureSerializer(true);
        cs.setTemporaryOutputState(false);
        return cs;
    }

    static String finishCaptureSerializer(XmlSerializer serializer) {
        exitTemporaryOutputState();
        if (serializer instanceof CaptureSerializer cs) {
            if (cs.hasAsType() && cs.getCapturedSequence() != null) {
                return MessageRuntime.formatSequence(cs.getCapturedSequence(), " ");
            }
            return cs.toString();
        }
        return serializer != null ? serializer.toString() : "";
    }

    static void enterTemporaryOutputState() {
        Controller ctrl = getController();
        ctrl.setTemporaryOutputDepth(ctrl.temporaryOutputDepth() + 1);
        ctrl.templateFrameStack().push(new TemplateFrame(null, null, true));
    }

    static void exitTemporaryOutputState() {
        Controller ctrl = getController();
        if (ctrl.temporaryOutputDepth() > 0) ctrl.setTemporaryOutputDepth(ctrl.temporaryOutputDepth() - 1);
        if (!ctrl.templateFrameStack().isEmpty() && ctrl.templateFrameStack().peek().barrier()) {
            ctrl.templateFrameStack().pop();
        }
    }

    static String popValueOfCapture(String separator, String recordedText) {
        TemplateFrame frame = !getController().templateFrameStack().isEmpty() ? getController().templateFrameStack().pop() : null;
        if (frame != null && frame.outputItems() != null && !frame.outputItems().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            String sep = separator != null ? separator : " ";
            boolean first = true;
            for (Item it : frame.outputItems()) {
                if (!first) sb.append(sep);
                first = false;
                sb.append(it.stringValue());
            }
            return sb.toString();
        }
        return recordedText != null ? recordedText : "";
    }

    static void emitText(XmlSerializer serializer, CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        if (serializer instanceof RecordingXmlSerializer rec && !rec.isValueOfCapture()) {
            rec.characters(text, disableOutputEscaping);
            return;
        }
        getController().recordTemplateText(text, disableOutputEscaping);
        if (getController().isTemplateReturningSequence() && !(serializer instanceof CaptureSerializer || serializer instanceof RecordingXmlSerializer)) return;
        if (serializer != null) serializer.characters(text, disableOutputEscaping);
    }

    static void comment(XmlSerializer serializer, String text) {
        if (serializer != null && (!getController().isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof RecordingXmlSerializer)) {
            serializer.comment(text != null ? text : "");
        }
    }

    static void processingInstruction(XmlSerializer serializer, String target, String text) {
        if (serializer != null && (!getController().isTemplateReturningSequence() || serializer instanceof CaptureSerializer || serializer instanceof RecordingXmlSerializer)) {
            serializer.processingInstruction(target != null ? target : "", text != null ? text : "");
        }
    }

    static boolean matchesPattern(NodeStore store, int contextNode, Object patternAst) {
        if (TransientNodeRegistry.isSyntheticId(contextNode)) {
            Item item = TransformRuntime.getSyntheticItem(contextNode);
            if (item != null) return getController().matchesPattern(item, patternAst);
        }
        return getController().matchesPattern(store, contextNode, patternAst);
    }

    static FunctionDefinition getFunction(String name, int arity) {
        Controller ctrl = Controller.current();
        return ctrl != null ? ctrl.activeFunctions().get(name + "#" + arity) : null;
    }

    static boolean hasFunction(String name, int arity) {
        Controller ctrl = Controller.current();
        return ctrl != null && ctrl.activeFunctions().containsKey(name + "#" + arity);
    }

    static FunctionDefinition getFunctionByQName(String uri, String local, int arity) {
        Controller ctrl = Controller.current();
        if (ctrl == null || local == null) return null;
        String effUri = uri != null ? uri : "";
        FunctionDefinition f = ctrl.activeFunctions().get("Q{" + effUri + "}" + local + "#" + arity);
        if (f != null) return f;
        f = ctrl.activeFunctions().get(local + "#" + arity);
        if (f != null) {
            String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
            if (effUri.equals(fUri)) return f;
        }
        return null;
    }

    static int getInitialContextNode(NodeStore store) {
        Controller ctrl = getController();
        if (ctrl.isInitialContextNodeSet()) return ctrl.initialContextNode();
        return store != null ? store.getDocumentNode() : -1;
    }

    static int validateGlobalContextItem(Controller ctrl, NodeStore store, int initNode, String use, String asTypeStr, boolean libraryRequired) {
        if (libraryRequired) {
            throw new XsltDynamicError("XTTE0590", "Used library package specifies xsl:global-context-item use='required'");
        }
        Item contextItem = null;
        if (ctrl != null && ctrl.isFocusReset()) {
            contextItem = null;
        } else if (TransientNodeRegistry.isSyntheticId(initNode) && ctrl != null) {
            contextItem = ctrl.getSyntheticItem(initNode);
        } else if (initNode >= 0 && store != null) {
            contextItem = NodeItem.of(store, initNode);
        } else if (initNode == NodeStore.NULL_NODE && ctrl != null && ctrl.currentIterationItem() != null) {
            contextItem = ctrl.currentIterationItem();
        }
        if ("absent".equals(use)) {
            return -1;
        }
        if (contextItem == null) {
            if ("required".equals(use)) {
                throw new XsltDynamicError("XTDE3086", "Global context item is required but absent");
            }
            return initNode;
        }
        if (asTypeStr != null && !asTypeStr.isEmpty()) {
            Sequence seq = Sequence.of(contextItem);
            SequenceType st = SequenceTypeParser.parse(asTypeStr);
            if (!st.matches(seq)) {
                throw new XsltDynamicError("XTTE0590", "Global context item does not match required type " + asTypeStr + ": " + contextItem);
            }
        }
        return initNode;
    }

    static void applyAttributeSets(NodeStore store, int contextNode, String[] setNames, XmlSerializer serializer) {
        Controller ctrl = getController();
        List<AttributeSetDefinition> sets = (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().attributeSets() : List.of();
        TransformInstructionHelper.applyAttributeSets(sets, store, contextNode, setNames, serializer, ctrl);
    }
}

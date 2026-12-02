// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

/**
 * Helper handling captured parameter, variable, and literal value binding for TransformRuntime.
 */
final class TransformCaptureParamHelper {

    private TransformCaptureParamHelper() {}

    static Sequence createLiteralValue(Controller ctrl, String text, String asTypeStr) {
        if (text == null && asTypeStr != null && (asTypeStr.endsWith("*") || asTypeStr.endsWith("?"))) {
            return Sequence.empty();
        }
        NamePool pool = (ctrl != null && ctrl.initialDocument() != null && ctrl.initialDocument().getNamePool() != null)
                ? ctrl.initialDocument().getNamePool()
                : NamePool.getDefault();
        if (asTypeStr != null && asTypeStr.contains("text()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int tid = b.addRootText(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), tid));
        }
        if (asTypeStr != null && asTypeStr.contains("comment()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int cid = b.addRootComment(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), cid));
        }
        if (asTypeStr != null && asTypeStr.contains("attribute()")) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int aid = b.addRootAttribute("", "", "attr", text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), aid));
        }
        if (asTypeStr == null && text != null) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            String bu = DocumentRuntime.currentBaseUri(ctrl);
            if (bu != null) {
                b.setBaseUri(bu);
            }
            b.startDocument();
            if (!text.isEmpty()) {
                b.addText(text);
            }
            b.endDocument();
            return Sequence.of(NodeItem.of(b.build(), 0));
        }
        return (text == null || text.isEmpty()) && asTypeStr != null && (asTypeStr.endsWith("*") || asTypeStr.endsWith("?"))
                ? Sequence.empty()
                : StringValue.of(text != null ? text : "");
    }

    static void captureTemplateSequence(Controller controller, XmlSerializer captureSerializer) {
        Controller ctrl = controller != null ? controller : TransformRuntime.getController();
        if (ctrl != null && !ctrl.templateFrameStack().isEmpty()) {
            TemplateFrame frame = ctrl.templateFrameStack().peek();
            if (frame != null && captureSerializer instanceof CaptureSerializer cs) {
                Sequence seq = cs.getCapturedSequence();
                if (seq != null && !seq.isEmpty()) {
                    if (frame.outputItems() != null) {
                        frame.outputItems().clear();
                        SequenceIterator it = seq.iterate();
                        while (it.hasNext()) {
                            frame.outputItems().add(it.next());
                        }
                    }
                }
            }
        }
    }

    static void passCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = extractCapturedSequence(capturedSerializer, asTypeStr, false);
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            }
            ctrl.pendingParamsStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void passCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = extractCapturedSequence(capturedSerializer, asTypeStr, false);
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, "XTTE0590");
            }
            ctrl.tunnelStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        bindCapturedParam(ctrl, -1, name, capturedSerializer, asTypeStr);
    }

    static void bindCapturedParam(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = ctrl.currentFrame().getParam(name);
            boolean supplied = val != null;
            if (!supplied) {
                val = extractBoundCapturedSequence(ctrl, capturedSerializer, asTypeStr);
            }
            if (asTypeStr != null) {
                String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, errCode);
            }
            if (slotIndex >= 0) {
                ctrl.currentFrame().setSlot(slotIndex, val);
            } else {
                ctrl.currentFrame().setVariable(name, val);
            }
        } finally {
            if (capturedSerializer != null) TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            Sequence val = ctrl.tunnelStack().peek().get(name);
            boolean supplied = val != null;
            if (!supplied) {
                val = extractBoundCapturedSequence(ctrl, capturedSerializer, asTypeStr);
            }
            if (asTypeStr != null) {
                String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr, errCode);
            }
            ctrl.currentFrame().setVariable(name, val);
        } finally {
            if (capturedSerializer != null) TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedVariable(Controller ctrl, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        bindCapturedVariable(ctrl, -1, name, capturedSerializer, asTypeStr);
    }

    static void bindCapturedVariable(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, String asTypeStr) {
        try {
            if (slotIndex < 0 && ctrl != null && ctrl.currentFrame() == ctrl.globalFrame() && ctrl.globalFrame().getVariable(name) != null) {
                return;
            }
            Sequence val = extractBoundCapturedSequence(ctrl, capturedSerializer, asTypeStr);
            if (asTypeStr != null) {
                val = TypeValidator.validateAndCoerce(name, val, asTypeStr);
            }
            if (slotIndex >= 0) {
                ctrl.bindVariable(slotIndex, val);
            } else {
                ctrl.bindVariable(name, val);
                ctrl.globalFrame().setVariable(name, val);
            }
        } finally {
            TransformRuntime.exitTemporaryOutputState();
            if (slotIndex < 0) {
                TransformRuntime.finishEvaluatingVariable(name);
            }
        }
    }

    static void bindParam(de.lyca.dagny.runtime.nodestore.NodeStore store, int contextNode, String name, Object defaultSelectAst, String asTypeStr) {
        bindParam(store, contextNode, -1, name, defaultSelectAst, asTypeStr);
    }

    static void bindParam(de.lyca.dagny.runtime.nodestore.NodeStore store, int contextNode, int slotIndex, String name, Object defaultSelectAst, String asTypeStr) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            val = defaultSelectAst != null ? ctrl.evalSequence(store, contextNode, defaultSelectAst) : Sequence.empty();
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && defaultSelectAst == null) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
    }

    static void bindParamLiteral(String name, String text, String asTypeStr) {
        bindParamLiteral(-1, name, text, asTypeStr);
    }

    static void bindParamLiteral(int slotIndex, String name, String text, String asTypeStr) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            Sequence captured = ctrl.lastCapturedSequence();
            ctrl.setLastCapturedSequence(null);
            val = captured != null ? captured : createLiteralValue(ctrl, text, asTypeStr);
        }
        if (asTypeStr != null) {
            String errCode = (!supplied && (text == null || text.isEmpty())) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asTypeStr, errCode);
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
    }

    static Sequence extractCapturedSequence(XmlSerializer capturedSerializer, String asTypeStr, boolean allowLiteralFallback) {
        if (capturedSerializer instanceof CaptureSerializer cs) {
            if (cs.hasCapturedSequence()) {
                return cs.getCapturedSequence();
            } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                return cs.toMergedSequence();
            } else {
                return Sequence.of(cs.constructComplexContentDocument());
            }
        } else if (capturedSerializer != null) {
            return StringValue.of(capturedSerializer.toString());
        }
        return Sequence.empty();
    }

    private static Sequence extractBoundCapturedSequence(Controller ctrl, XmlSerializer capturedSerializer, String asTypeStr) {
        if (capturedSerializer instanceof CaptureSerializer cs) {
            if (cs.getCapturedSequence() != null) {
                return cs.getCapturedSequence();
            } else if (asTypeStr != null && !asTypeStr.isBlank()) {
                return cs.toMergedSequence();
            } else {
                return Sequence.of(cs.constructComplexContentDocument());
            }
        } else if (capturedSerializer != null) {
            return createLiteralValue(ctrl, capturedSerializer.toString(), asTypeStr);
        }
        return Sequence.empty();
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.AttributeTest;
import de.lyca.dagny.runtime.type.CommentTest;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

/**
 * Helper handling captured parameter, variable, and literal value binding for TransformRuntime.
 */
final class TransformCaptureParamHelper {

    private TransformCaptureParamHelper() {}

    static Sequence createLiteralValue(Controller ctrl, String text, SequenceType asType) {
        if (text == null && asType != null && asType.allowsEmpty()) {
            return Sequence.empty();
        }
        NamePool pool = (ctrl != null && ctrl.initialDocument() != null && ctrl.initialDocument().getNamePool() != null)
                ? ctrl.initialDocument().getNamePool()
                : NamePool.getDefault();
        if (asType != null && asType.itemType() instanceof TextTest) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int tid = b.addRootText(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), tid));
        }
        if (asType != null && asType.itemType() instanceof CommentTest) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int cid = b.addRootComment(text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), cid));
        }
        if (asType != null && asType.itemType() instanceof AttributeTest) {
            FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
            int aid = b.addRootAttribute("", "", "attr", text != null ? text : "");
            return Sequence.of(NodeItem.of(b.build(), aid));
        }
        if (asType == null && text != null) {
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
        return (text == null || text.isEmpty()) && asType != null && asType.allowsEmpty()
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

    static void passCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            Sequence val = extractCapturedSequence(capturedSerializer, asType, false);
            if (asType != null) {
                val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
            }
            ctrl.pendingParamsStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void passCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            Sequence val = extractCapturedSequence(capturedSerializer, asType, false);
            if (asType != null) {
                val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
            }
            ctrl.tunnelStack().peek().put(name, val);
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedParam(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        bindCapturedParam(ctrl, -1, name, capturedSerializer, asType);
    }

    static void bindCapturedParam(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            Sequence val = ctrl.currentFrame().getParam(name);
            boolean supplied = val != null;
            if (!supplied) {
                val = extractBoundCapturedSequence(ctrl, capturedSerializer, asType);
            }
            if (asType != null) {
                String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
                val = TypeValidator.validateAndCoerce(name, val, asType, errCode);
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

    static void bindCapturedTunnelParam(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            Sequence val = ctrl.tunnelStack().peek().get(name);
            boolean supplied = val != null;
            if (!supplied) {
                val = extractBoundCapturedSequence(ctrl, capturedSerializer, asType);
            }
            if (asType != null) {
                String errCode = (!supplied && (capturedSerializer == null || (capturedSerializer instanceof CaptureSerializer cs && cs.getCapturedItems().isEmpty()))) ? "XTDE0700" : "XTTE0590";
                val = TypeValidator.validateAndCoerce(name, val, asType, errCode);
            }
            ctrl.currentFrame().setVariable(name, val);
        } finally {
            if (capturedSerializer != null) TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void bindCapturedVariable(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        bindCapturedVariable(ctrl, -1, name, capturedSerializer, asType);
    }

    static void bindCapturedVariable(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            if (slotIndex < 0 && ctrl != null && ctrl.currentFrame() == ctrl.globalFrame() && ctrl.globalFrame().getVariable(name) != null) {
                return;
            }
            Sequence val = extractBoundCapturedSequence(ctrl, capturedSerializer, asType);
            if (asType != null) {
                val = TypeValidator.validateAndCoerce(name, val, asType);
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

    static void bindParam(de.lyca.dagny.runtime.nodestore.NodeStore store, int contextNode, String name, Object defaultSelectAst, SequenceType asType) {
        bindParam(store, contextNode, -1, name, defaultSelectAst, asType);
    }

    static void bindParam(de.lyca.dagny.runtime.nodestore.NodeStore store, int contextNode, int slotIndex, String name, Object defaultSelectAst, SequenceType asType) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            val = defaultSelectAst != null ? ctrl.evalSequence(store, contextNode, defaultSelectAst) : Sequence.empty();
        }
        if (asType != null) {
            String errCode = (!supplied && defaultSelectAst == null) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asType, errCode);
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
    }

    static void bindParamLiteral(String name, String text, SequenceType asType) {
        bindParamLiteral(-1, name, text, asType);
    }

    static void bindParamLiteral(int slotIndex, String name, String text, SequenceType asType) {
        Controller ctrl = TransformRuntime.getController();
        Sequence val = ctrl.currentFrame().getParam(name);
        boolean supplied = val != null;
        if (!supplied) {
            Sequence captured = ctrl.lastCapturedSequence();
            ctrl.setLastCapturedSequence(null);
            val = captured != null ? captured : createLiteralValue(ctrl, text, asType);
        }
        if (asType != null) {
            String errCode = (!supplied && (text == null || text.isEmpty())) ? "XTDE0700" : "XTTE0590";
            val = TransformRuntime.validateAndCoerce(name, val, asType, errCode);
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
    }

    static Sequence extractCapturedSequence(XmlSerializer capturedSerializer, SequenceType asType, boolean allowLiteralFallback) {
        if (capturedSerializer instanceof CaptureSerializer cs) {
            if (cs.hasCapturedSequence()) {
                return cs.getCapturedSequence();
            } else if (asType != null) {
                return cs.toMergedSequence();
            } else {
                return Sequence.of(cs.constructComplexContentDocument());
            }
        } else if (capturedSerializer != null) {
            return StringValue.of(capturedSerializer.toString());
        }
        return Sequence.empty();
    }

    private static Sequence extractBoundCapturedSequence(Controller ctrl, XmlSerializer capturedSerializer, SequenceType asType) {
        if (capturedSerializer instanceof CaptureSerializer cs) {
            if (cs.getCapturedSequence() != null) {
                return cs.getCapturedSequence();
            } else if (asType != null) {
                return cs.toMergedSequence();
            } else {
                return Sequence.of(cs.constructComplexContentDocument());
            }
        } else if (capturedSerializer != null) {
            return createLiteralValue(ctrl, capturedSerializer.toString(), asType);
        }
        return Sequence.empty();
    }
}

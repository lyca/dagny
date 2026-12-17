// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class IterateRuntime {
    private IterateRuntime() {}

    static final class IterateScope {
        private static final int[] EMPTY_INDICES = new int[0];
        private static final Sequence[] EMPTY_VALUES = new Sequence[0];

        private int[] slotIndices = EMPTY_INDICES;
        private Sequence[] slotValues = EMPTY_VALUES;
        private int slotCount;
        private Map<String, Sequence> namedParams;

        void put(int slotIndex, String name, Sequence val) {
            if (slotIndex >= 0) {
                for (int i = 0; i < slotCount; i++) {
                    if (slotIndices[i] == slotIndex) {
                        slotValues[i] = val;
                        return;
                    }
                }
                if (slotCount == slotIndices.length) {
                    int newCap = slotIndices.length == 0 ? 4 : slotIndices.length * 2;
                    slotIndices = slotIndices.length == 0 ? new int[newCap] : Arrays.copyOf(slotIndices, newCap);
                    slotValues = slotValues.length == 0 ? new Sequence[newCap] : Arrays.copyOf(slotValues, newCap);
                }
                slotIndices[slotCount] = slotIndex;
                slotValues[slotCount] = val;
                slotCount++;
            } else if (name != null) {
                if (namedParams == null) {
                    namedParams = new HashMap<>(4);
                }
                namedParams.put(name, val);
            }
        }

        void applyTo(Frame frame) {
            for (int i = 0; i < slotCount; i++) {
                frame.setSlot(slotIndices[i], slotValues[i]);
            }
            if (namedParams != null && !namedParams.isEmpty()) {
                for (var e : namedParams.entrySet()) {
                    frame.setVariable(e.getKey(), e.getValue());
                }
            }
        }

        void reset() {
            Arrays.fill(slotValues, 0, slotCount, null);
            slotCount = 0;
            if (namedParams != null) {
                namedParams.clear();
            }
        }

        int slotCount() {
            return slotCount;
        }

        boolean hasNamedParamsMap() {
            return namedParams != null;
        }
    }

    /**
     * Execution state for iterating sequences formed by {@code xsl:iterate}.
     * Consumes items lazily via {@link SequenceIterator} and cleans up scoped synthetic handles.
     */
    public static final class IterateExecutionState {
        private final Controller ctrl;
        private final SequenceIterator iterator;
        private final int[] directNodeIds;
        private final int singleNodeId;
        private final boolean directMode;
        private final int size;
        private final NodeStore primaryStore;
        private int position;
        private int currentContextNode = -1;
        private int activeSyntheticId = -1;

        public IterateExecutionState(Controller ctrl, SequenceIterator iterator, int size, NodeStore primaryStore) {
            this.ctrl = ctrl;
            this.iterator = iterator != null ? iterator : SequenceIterator.empty();
            this.directNodeIds = null;
            this.singleNodeId = -1;
            this.directMode = false;
            this.size = size;
            this.primaryStore = primaryStore;
            this.position = 0;
            this.currentContextNode = -1;
            this.activeSyntheticId = -1;
        }

        private IterateExecutionState(Controller ctrl, int[] directNodeIds, int singleNodeId, int size, NodeStore primaryStore) {
            this.ctrl = ctrl;
            this.iterator = null;
            this.directNodeIds = directNodeIds;
            this.singleNodeId = singleNodeId;
            this.directMode = true;
            this.size = size;
            this.primaryStore = primaryStore;
            this.position = 0;
            this.currentContextNode = -1;
            this.activeSyntheticId = -1;
        }

        public IterateExecutionState(SequenceIterator iterator, int size, NodeStore primaryStore) {
            this(Controller.current(), iterator, size, primaryStore);
        }

        public boolean advance(Controller ctrl) {
            if (directMode) {
                if (position >= size) {
                    currentContextNode = -1;
                    return false;
                }
                currentContextNode = directNodeIds != null ? directNodeIds[position] : singleNodeId;
                position++;
                return true;
            }
            if (ctrl == null) {
                ctrl = this.ctrl != null ? this.ctrl : Controller.current();
            }
            if (activeSyntheticId >= TransientNodeRegistry.SYNTHETIC_ID_START) {
                if (ctrl != null) {
                    ctrl.removeSyntheticItem(activeSyntheticId);
                }
                activeSyntheticId = -1;
            }
            if (!iterator.hasNext()) {
                currentContextNode = -1;
                return false;
            }
            Item next = iterator.next();
            position++;
            if (next == null) {
                currentContextNode = -1;
                activeSyntheticId = -1;
            } else if (next instanceof NodeItem ni && ni.nodeStore() == primaryStore) {
                currentContextNode = ni.nodeId();
                activeSyntheticId = -1;
            } else {
                if (ctrl != null) {
                    activeSyntheticId = ctrl.registerSyntheticItem(next);
                    currentContextNode = activeSyntheticId;
                } else {
                    currentContextNode = -1;
                    activeSyntheticId = -1;
                }
            }
            return true;
        }

        public boolean advance() {
            return advance(this.ctrl);
        }

        public void close(Controller ctrl) {
            if (ctrl == null) {
                ctrl = this.ctrl != null ? this.ctrl : Controller.current();
            }
            if (activeSyntheticId >= TransientNodeRegistry.SYNTHETIC_ID_START) {
                if (ctrl != null) {
                    ctrl.removeSyntheticItem(activeSyntheticId);
                }
                activeSyntheticId = -1;
            }
            currentContextNode = -1;
        }

        public void close() {
            close(this.ctrl);
        }

        public int position() {
            return position;
        }

        public int size() {
            return size;
        }

        public int currentContextNode() {
            return currentContextNode;
        }

        public int activeSyntheticId() {
            return activeSyntheticId;
        }
    }

    public static IterateExecutionState prepareIterate(Controller ctrl, NodeStore store, int contextNode, Object selectAst) {
        ctrl = ctrl != null ? ctrl : Controller.current();
        NodeStore origStore = store;
        if (ctrl != null) {
            store = ctrl.resolveStore(store, contextNode);
            contextNode = ctrl.resolveNodeId(contextNode);
        }
        Sequence seq;
        if (selectAst == null) {
            if (contextNode < 0) {
                throw new DynamicError("XPDY0002", "Context item is absent");
            }
            int count = 0;
            for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                count++;
            }
            if (count == 0) {
                seq = Sequence.empty();
            } else {
                int[] nodeIds = new int[count];
                int idx = 0;
                for (int c = store.getFirstChild(contextNode); c != -1; c = store.getNextSibling(c)) {
                    nodeIds[idx++] = c;
                }
                seq = NodeSequence.of(store, nodeIds, count);
            }
        } else {
            seq = ctrl != null ? ctrl.evalSequence(store, contextNode, selectAst) : Sequence.empty();
        }
        if (seq instanceof NodeSequence ns && ns.nodeStore() == origStore) {
            int sz = ns.size();
            if (sz == 0) {
                return new IterateExecutionState(ctrl, (int[]) null, -1, 0, origStore);
            }
            if (sz == 1) {
                int[] ids = ns.nodeIds();
                return new IterateExecutionState(ctrl, (int[]) null, ids[0], 1, origStore);
            }
            return new IterateExecutionState(ctrl, ns.nodeIds(), -1, sz, origStore);
        }
        return new IterateExecutionState(ctrl, seq.iterate(), seq.size(), origStore);
    }

    public static IterateExecutionState prepareIterate(NodeStore store, int contextNode, Object selectAst) {
        return prepareIterate(Controller.current(), store, contextNode, selectAst);
    }

    public static void pushIterateScope(Controller ctrl) {
        ctrl.iterateStack().push(new IterateScope());
    }

    public static void popIterateScope(Controller ctrl) {
        if (!ctrl.iterateStack().isEmpty()) {
            ctrl.iterateStack().pop();
        }
    }

    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, SequenceType asType) {
        bindIterateParam(ctrl, store, contextNode, -1, name, ast, asType);
    }

    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) {
        Sequence val = ast instanceof Sequence s ? s : (ast != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty());
        if (asType != null) {
            val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
        IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
        if (scope != null) {
            scope.put(slotIndex, name, val);
        }
    }

    public static void bindIterateParamLiteral(Controller ctrl, String name, String value, SequenceType asType) {
        bindIterateParamLiteral(ctrl, -1, name, value, asType);
    }

    public static void bindIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value, SequenceType asType) {
        Sequence val;
        if (value == null && asType != null) {
            val = Sequence.empty();
        } else {
            val = TransformCaptureParamHelper.createLiteralValue(ctrl, value, asType);
        }
        if (asType != null) {
            val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
        }
        if (slotIndex >= 0) {
            ctrl.currentFrame().setSlot(slotIndex, val);
        } else {
            ctrl.currentFrame().setVariable(name, val);
        }
        IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
        if (scope != null) {
            scope.put(slotIndex, name, val);
        }
    }

    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, SequenceType asType) {
        setNextIterateParam(ctrl, store, contextNode, -1, name, ast, asType);
    }

    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) {
        Sequence val = ast instanceof Sequence s ? s : (ast != null ? ctrl.evalSequence(store, contextNode, ast) : Sequence.empty());
        if (asType != null) {
            val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
        }
        IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
        if (scope != null) {
            scope.put(slotIndex, name, val);
        }
    }

    public static void setNextIterateParamLiteral(Controller ctrl, String name, String value, SequenceType asType) {
        setNextIterateParamLiteral(ctrl, -1, name, value, asType);
    }

    public static void setNextIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value, SequenceType asType) {
        Sequence val;
        if (value == null && asType != null) {
            val = Sequence.empty();
        } else {
            val = TransformCaptureParamHelper.createLiteralValue(ctrl, value, asType);
        }
        if (asType != null) {
            val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
        }
        IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
        if (scope != null) {
            scope.put(slotIndex, name, val);
        }
    }

    public static void setNextIterateParamCaptured(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        setNextIterateParamCaptured(ctrl, -1, name, capturedSerializer, asType);
    }

    public static void setNextIterateParamCaptured(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) {
        try {
            Sequence val = TransformCaptureParamHelper.extractCapturedSequence(capturedSerializer, asType, false);
            if (asType != null) {
                val = TypeValidator.validateAndCoerce(name, val, asType, "XTTE0590");
            }
            IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
            if (scope != null) {
                scope.put(slotIndex, name, val);
            }
        } finally {
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    public static void advanceIterateParams(Controller ctrl) {
        IterateScope scope = (IterateScope) ctrl.iterateStack().peek();
        if (scope != null) {
            scope.applyTo(ctrl.currentFrame());
        }
    }

    public static void triggerIterateBreak(Controller ctrl) {
        ctrl.setIterateBreak(true);
    }

    public static boolean isIterateBreak(Controller ctrl) {
        return ctrl.isIterateBreak();
    }

    public static void clearIterateBreak(Controller ctrl) {
        ctrl.setIterateBreak(false);
    }
}

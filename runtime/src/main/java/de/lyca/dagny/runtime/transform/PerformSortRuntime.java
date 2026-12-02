// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Runtime support for {@code xsl:perform-sort} without {@code @select}.
 */
final class PerformSortRuntime {

    private PerformSortRuntime() {}

    static XmlSerializer beginPerformSortCapture() {
        XmlSerializer ser = TransformRuntime.createCaptureSerializer(true);
        TransformRuntime.getController().templateFrameStack().push(new TemplateFrame(null, null, true));
        return ser;
    }

    static int[] finishPerformSortCapture(XmlSerializer capSer, NodeStore store) {
        Controller ctrl = TransformRuntime.getController();
        try {
            if (!(capSer instanceof CaptureSerializer cs)) {
                return new int[0];
            }
            Sequence seq = cs.getCapturedSequence();
            if (seq == null || seq.isEmpty()) {
                return new int[0];
            }
            int[] result = new int[Math.max(seq.size(), 4)];
            int idx = 0;
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                Item item = it.next();
                if (item == null) continue;
                if (idx >= result.length) {
                    result = Arrays.copyOf(result, result.length * 2);
                }
                if (item instanceof NodeItem ni) {
                    result[idx++] = (ni.nodeStore() != store) ? ctrl.registerSyntheticItem(ni) : ni.nodeId();
                } else {
                    result[idx++] = ctrl.registerSyntheticItem(item);
                }
            }
            return idx == result.length ? result : Arrays.copyOf(result, idx);
        } finally {
            if (!ctrl.templateFrameStack().isEmpty() && ctrl.templateFrameStack().peek().barrier()) {
                ctrl.templateFrameStack().pop();
            }
            TransformRuntime.exitTemporaryOutputState();
        }
    }

    static void emitSortedItems(int[] nodes, NodeStore store, XmlSerializer serializer) {
        if (nodes == null || nodes.length == 0) {
            return;
        }
        Controller ctrl = TransformRuntime.getController();
        List<Item> items = new ArrayList<>(nodes.length);
        for (int nodeId : nodes) {
            Item item;
            if (nodeId >= TransientNodeRegistry.SYNTHETIC_ID_START) {
                item = ctrl.removeSyntheticItem(nodeId);
            } else if (store != null && nodeId >= 0) {
                item = NodeItem.of(store, nodeId);
            } else {
                item = null;
            }
            if (item != null) {
                items.add(item);
            }
        }
        if (items.isEmpty()) {
            return;
        }
        Sequence seq = Sequence.of(items.toArray(Item[]::new));
        if (ctrl != null) {
            ctrl.recordTemplateItems(seq);
            if (ctrl.isTemplateReturningSequence()
                    && !(serializer instanceof CaptureSerializer || serializer instanceof RecordingXmlSerializer)) {
                return;
            }
        }
        if (serializer != null) {
            if (serializer.hasAsType()) {
                serializer.recordSequence(seq);
            } else {
                CopyRuntime.emitSequence(seq, serializer);
            }
        }
    }
}

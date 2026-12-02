// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Attribute Value Template (AVT) formatting helpers for compiled and interpreted expressions.
 */
public final class TransformAvtFormattingHelper {

    private TransformAvtFormattingHelper() {}

    public static String avtPartToString(Controller ctrl, Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return "";
        }
        if (seq instanceof AtomicItem ai) {
            String s = ai.stringValue();
            return s != null ? s : "";
        }
        if (seq instanceof XdmNode xn) {
            String s = xn.stringValue();
            return s != null ? s : "";
        }
        if (seq.size() == 1) {
            Item head = seq.head();
            if (head instanceof AtomicItem || head instanceof XdmNode) {
                String s = head.stringValue();
                return s != null ? s : "";
            }
        }
        Sequence effective = mergeAdjacentTextNodes(seq);
        if (effective.isEmpty()) {
            return "";
        }
        Sequence atomized = XdmCoercion.atomize(effective);
        if (atomized == null || atomized.isEmpty()) {
            return "";
        }
        if (atomized.size() == 1) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            return s != null ? s : "";
        }
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            return s != null ? s : "";
        }
        StringBuilder sb = new StringBuilder();
        appendAtomizedItems(sb, atomized);
        return sb.toString();
    }

    public static void appendAvtPart(Controller ctrl, StringBuilder sb, Sequence seq) {
        if (sb == null || seq == null || seq.isEmpty()) {
            return;
        }
        if (seq instanceof AtomicItem ai) {
            String s = ai.stringValue();
            if (s != null) sb.append(s);
            return;
        }
        if (seq instanceof XdmNode xn) {
            String s = xn.stringValue();
            if (s != null) sb.append(s);
            return;
        }
        if (seq.size() == 1) {
            Item head = seq.head();
            if (head instanceof AtomicItem || head instanceof XdmNode) {
                String s = head.stringValue();
                if (s != null) sb.append(s);
                return;
            }
        }
        Sequence effective = mergeAdjacentTextNodes(seq);
        if (effective.isEmpty()) {
            return;
        }
        Sequence atomized = XdmCoercion.atomize(effective);
        if (atomized == null || atomized.isEmpty()) {
            return;
        }
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
            Item head = atomized.head();
            String s = head != null ? head.stringValue() : null;
            if (s != null) sb.append(s);
            return;
        }
        appendAtomizedItems(sb, atomized);
    }

    private static Sequence mergeAdjacentTextNodes(Sequence seq) {
        if (seq instanceof RangeSequence || seq instanceof ArrayItem || seq instanceof FunctionItem) {
            return seq;
        }
        boolean hasTextNode = false;
        SequenceIterator scanIt = seq.iterate();
        while (scanIt.hasNext()) {
            Item itm = scanIt.next();
            if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                hasTextNode = true;
                break;
            }
        }
        if (!hasTextNode) {
            return seq;
        }
        List<Item> merged = new ArrayList<>(seq.size());
        StringBuilder pendingText = null;
        SequenceIterator rawIt = seq.iterate();
        while (rawIt.hasNext()) {
            Item itm = rawIt.next();
            if (itm instanceof XdmNode xn && xn.nodeKind() == NodeKind.TEXT) {
                String s = xn.stringValue();
                if (s != null && !s.isEmpty()) {
                    if (pendingText == null) {
                        pendingText = new StringBuilder(s);
                    } else {
                        pendingText.append(s);
                    }
                }
            } else {
                if (pendingText != null) {
                    merged.add(StringValue.of(pendingText.toString()));
                    pendingText = null;
                }
                merged.add(itm);
            }
        }
        if (pendingText != null) {
            merged.add(StringValue.of(pendingText.toString()));
        }
        return merged.isEmpty() ? Sequence.empty() : Sequence.of(merged.toArray(Item[]::new));
    }

    private static void appendAtomizedItems(StringBuilder sb, Sequence atomized) {
        SequenceIterator it = atomized.iterate();
        boolean first = true;
        while (it.hasNext()) {
            if (!first) {
                sb.append(' ');
            }
            String s = it.next().stringValue();
            if (s != null) {
                sb.append(s);
            }
            first = false;
        }
    }
}

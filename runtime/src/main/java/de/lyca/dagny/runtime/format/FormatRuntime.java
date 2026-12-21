// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.format;

import de.lyca.dagny.runtime.transform.TransientNodeRegistry;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Runtime execution logic for number formatting ({@code <xsl:number>}).
 */
public final class FormatRuntime {

    private FormatRuntime() {}

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     Object valueAst, Object selectAst, String level,
                                     Object countAst, Object fromAst,
                                     Object formatAvt, Object langAvt, Object letterValueAvt,
                                     Object ordinalAvt, Object startAtAvt,
                                     Object groupingSeparatorAvt, Object groupingSizeAvt) {
        executeNumber(serializer, store, contextNode, valueAst, selectAst, level, countAst, fromAst,
                formatAvt, langAvt, letterValueAvt, ordinalAvt, startAtAvt, groupingSeparatorAvt, groupingSizeAvt, false);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     Object valueAst, Object selectAst, String level,
                                     Object countAst, Object fromAst,
                                     String formatAvt, String langAvt, String letterValueAvt,
                                     String ordinalAvt, String startAtAvt,
                                     String groupingSeparatorAvt, String groupingSizeAvt) {
        executeNumber(serializer, store, contextNode, valueAst, selectAst, level, countAst, fromAst,
                (Object) formatAvt, (Object) langAvt, (Object) letterValueAvt, (Object) ordinalAvt, (Object) startAtAvt, (Object) groupingSeparatorAvt, (Object) groupingSizeAvt, false);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     Object valueAst, Object selectAst, String level,
                                     Object countAst, Object fromAst,
                                     String formatAvt, String langAvt, String letterValueAvt,
                                     String ordinalAvt, String startAtAvt,
                                     String groupingSeparatorAvt, String groupingSizeAvt,
                                     boolean backwardsCompatible) {
        executeNumber(serializer, store, contextNode, valueAst, selectAst, level, countAst, fromAst,
                (Object) formatAvt, (Object) langAvt, (Object) letterValueAvt, (Object) ordinalAvt, (Object) startAtAvt, (Object) groupingSeparatorAvt, (Object) groupingSizeAvt, backwardsCompatible);
    }

    public static void executeNumber(XmlSerializer serializer, NodeStore store, int contextNode,
                                     Object valueAst, Object selectAst, String level,
                                     Object countAst, Object fromAst,
                                     Object formatAvt, Object langAvt, Object letterValueAvt,
                                     Object ordinalAvt, Object startAtAvt,
                                     Object groupingSeparatorAvt, Object groupingSizeAvt,
                                     boolean backwardsCompatible) {
        Controller ctrl = Controller.current();
        String lang = langAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, langAvt) : langAvt.toString()) : null;
        String startAt = startAtAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, startAtAvt) : startAtAvt.toString()) : null;
        String letterValue = letterValueAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, letterValueAvt) : letterValueAvt.toString()) : null;
        String ordinal = ordinalAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, ordinalAvt) : ordinalAvt.toString()) : null;
        String format = formatAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, formatAvt) : formatAvt.toString()) : "1";
        String groupingSep = groupingSeparatorAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, groupingSeparatorAvt) : groupingSeparatorAvt.toString()) : null;
        String groupingSize = groupingSizeAvt != null
                ? (ctrl != null ? ctrl.evaluateAvt(store, contextNode, groupingSizeAvt) : groupingSizeAvt.toString()) : null;
        doExecuteNumber(ctrl, serializer, store, contextNode, valueAst, selectAst, level, countAst, fromAst,
                format, lang, letterValue, ordinal, startAt, groupingSep, groupingSize, backwardsCompatible);
    }

    public static void executeNumberResolved(XmlSerializer serializer, NodeStore store, int contextNode,
                                             Object valueAst, Object selectAst, String level,
                                             Object countAst, Object fromAst,
                                             String format, String lang, String letterValue,
                                             String ordinal, String startAt,
                                             String groupingSeparator, String groupingSize,
                                             boolean backwardsCompatible) {
        doExecuteNumber(Controller.current(), serializer, store, contextNode, valueAst, selectAst, level, countAst, fromAst,
                format, lang, letterValue, ordinal, startAt, groupingSeparator, groupingSize, backwardsCompatible);
    }

    private static void doExecuteNumber(Controller ctrl, XmlSerializer serializer, NodeStore store, int contextNode,
                                        Object valueAst, Object selectAst, String level,
                                        Object countAst, Object fromAst,
                                        String format, String lang, String letterValue,
                                        String ordinal, String startAt,
                                        String groupingSep, String groupingSize,
                                        boolean backwardsCompatible) {
        if (lang != null && lang.isBlank()) lang = null;
        if (lang != null && !lang.isEmpty() && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
            throw new DynamicError("XTDE0030", "Attribute 'lang' on <xsl:number> must be a valid language code: " + lang);
        }
        if (startAt != null && startAt.isBlank()) startAt = null;
        if (startAt != null) {
            String[] tokens = startAt.trim().split("\\s+");
            for (String tok : tokens) {
                if (!tok.matches("^[+-]?\\d+$")) {
                    throw new DynamicError("XTDE0030", "Attribute 'start-at' on <xsl:number> must be a whitespace-separated list of integers: " + startAt);
                }
            }
        }
        if (letterValue != null && letterValue.isBlank()) letterValue = null;
        if (ordinal != null && ordinal.isBlank()) ordinal = null;
        if (format == null || format.isBlank()) format = "1";
        if (groupingSep != null && groupingSep.isEmpty()) groupingSep = null;
        if (groupingSize != null && groupingSize.isBlank()) groupingSize = null;

        List<BigInteger> numbers = new ArrayList<>();

        if (valueAst != null) {
            Sequence seq = ctrl != null ? ctrl.evalSequence(store, contextNode, valueAst) : Sequence.empty();
            if (backwardsCompatible) {
                if (seq.isEmpty()) {
                    serializer.characters("NaN", false);
                    return;
                }
                Item item = seq.head();
                double d = Double.NaN;
                try {
                    d = Double.parseDouble(item.stringValue().trim());
                } catch (Exception ignored) {}
                if (Double.isNaN(d) || Double.isInfinite(d) || Math.round(d) < 0) {
                    serializer.characters("NaN", false);
                    return;
                }
                numbers.add(BigInteger.valueOf(Math.round(d)));
            } else {
                for (int i = 0; i < seq.size(); i++) {
                    Item item = seq.itemAt(i);
                    String s = item.stringValue().trim();
                    try {
                        BigDecimal bd = new BigDecimal(s);
                        BigInteger bi = bd.setScale(0, RoundingMode.HALF_UP).toBigInteger();
                        if (bi.compareTo(BigInteger.ZERO) < 0) {
                            throw new DynamicError("XTDE0980", "Number in xsl:number value must not be negative, found: " + s);
                        }
                        numbers.add(bi);
                    } catch (NumberFormatException e) {
                        throw new DynamicError("XTDE0980", "Cannot convert value to number in xsl:number: " + s);
                    }
                }
            }
        } else {
            int targetNode = contextNode;
            if (selectAst != null) {
                Sequence seq = ctrl != null ? ctrl.evalSequence(store, contextNode, selectAst) : Sequence.empty();
                if (seq.size() != 1 || !(seq.head() instanceof NodeItem ni)) {
                    throw new TypeError("XTTE1000", "Select expression in xsl:number must evaluate to a single node, found: " + (seq.isEmpty() ? "empty" : seq.size() + " items"));
                }
                store = ni.nodeStore();
                targetNode = ni.nodeId();
            } else {
                if (contextNode < 0 || store == null) {
                    throw new TypeError("XTTE0990", "Context item is absent or not a node for xsl:number");
                }
                if (ctrl != null && TransientNodeRegistry.isSyntheticId(contextNode)) {
                    Item synth = ctrl.getSyntheticItem(contextNode);
                    if (!(synth instanceof NodeItem ni)) {
                        throw new TypeError("XTTE0990", "Context item is not a node for xsl:number: " + synth);
                    }
                    store = ni.nodeStore();
                    targetNode = ni.nodeId();
                } else if (ctrl != null) {
                    NodeStore resStore = ctrl.resolveStore(store, targetNode);
                    targetNode = ctrl.resolveNodeId(targetNode);
                    store = resStore;
                }
            }
            if (targetNode == NodeStore.NULL_NODE || targetNode < 0 || TransientNodeRegistry.isSyntheticId(targetNode)) {
                throw new TypeError("XTTE0990", "Context item is not a node for xsl:number");
            }

            String lvl = (level != null && !level.isBlank()) ? level : "single";

            if ("single".equals(lvl)) {
                                int fromNode = NodeStore.NULL_NODE;
                if (fromAst != null && ctrl != null) {
                    for (int p = store.getParent(targetNode); p != NodeStore.NULL_NODE; p = store.getParent(p)) {
                        if (ctrl.matchesPattern(store, p, fromAst)) {
                            fromNode = p;
                            break;
                        }
                    }
                }
                int c = NodeStore.NULL_NODE;
                for (int curr = targetNode; curr != NodeStore.NULL_NODE; curr = store.getParent(curr)) {
                    if (matchesCountPattern(ctrl, countAst, targetNode, curr, store)) {
                        c = curr;
                        break;
                    }
                    if (curr == fromNode) {
                        break;
                    }
                }
                if (c != NodeStore.NULL_NODE) {
                    long count = 1;
                    for (int sib = store.getPrevSibling(c); sib != NodeStore.NULL_NODE; sib = store.getPrevSibling(sib)) {
                        if (matchesCountPattern(ctrl, countAst, targetNode, sib, store)) {
                            count++;
                        }
                    }
                    numbers.add(BigInteger.valueOf(count));
                }
            } else if ("multiple".equals(lvl)) {
                                int fromNode = NodeStore.NULL_NODE;
                if (fromAst != null && ctrl != null) {
                    for (int p = store.getParent(targetNode); p != NodeStore.NULL_NODE; p = store.getParent(p)) {
                        if (ctrl.matchesPattern(store, p, fromAst)) {
                            fromNode = p;
                            break;
                        }
                    }
                }
                List<Integer> matched = new ArrayList<>();
                for (int curr = targetNode; curr != NodeStore.NULL_NODE; curr = store.getParent(curr)) {
                    if (matchesCountPattern(ctrl, countAst, targetNode, curr, store)) {
                        matched.add(curr);
                    }
                    if (curr == fromNode) {
                        break;
                    }
                }
                Collections.reverse(matched);
                for (int m : matched) {
                    long count = 1;
                    for (int sib = store.getPrevSibling(m); sib != NodeStore.NULL_NODE; sib = store.getPrevSibling(sib)) {
                        if (matchesCountPattern(ctrl, countAst, targetNode, sib, store)) {
                            count++;
                        }
                    }
                    numbers.add(BigInteger.valueOf(count));
                }
            } else if ("any".equals(lvl)) {
                                int effectiveTarget = targetNode;
                boolean isAttr = store.getNodeKind(targetNode) == NodeKind.ATTRIBUTE;
                if (isAttr) {
                    int p = store.getParent(targetNode);
                    if (p != NodeStore.NULL_NODE) {
                        effectiveTarget = p;
                    }
                }
                int fromNode = NodeStore.NULL_NODE;
                boolean fromMatchesTargetAttr = false;
                if (fromAst != null && ctrl != null) {
                    if (isAttr && ctrl.matchesPattern(store, targetNode, fromAst)) {
                        fromMatchesTargetAttr = true;
                    } else {
                        for (int node = effectiveTarget; node >= 0; node--) {
                            if (ctrl.matchesPattern(store, node, fromAst)) {
                                fromNode = node;
                                break;
                            }
                        }
                    }
                }
                if (fromMatchesTargetAttr) {
                    if (matchesCountPattern(ctrl, countAst, targetNode, targetNode, store)) {
                        numbers.add(BigInteger.ONE);
                    }
                } else {
                    int start = fromNode != NodeStore.NULL_NODE ? fromNode : 0;
                    long count = 0;
                    for (int node = start; node <= effectiveTarget; node++) {
                        byte kind = store.getNodeKind(node);
                        if (kind != NodeKind.ATTRIBUTE && kind != NodeKind.NAMESPACE) {
                            if (matchesCountPattern(ctrl, countAst, targetNode, node, store)) {
                                count++;
                            }
                        }
                    }
                    if (isAttr && matchesCountPattern(ctrl, countAst, targetNode, targetNode, store)) {
                        count++;
                    }
                    if (count > 0) {
                        numbers.add(BigInteger.valueOf(count));
                    }
                }
            }
        }

        String formatted = NumberFormatter.formatNumbers(numbers, format, startAt, lang, letterValue, ordinal, groupingSep, groupingSize);
        if (!formatted.isEmpty()) {
            serializer.characters(formatted, false);
        }
    }

    private static boolean matchesCountPattern(Controller ctrl, Object countAst, int targetNode, int candidateNode, NodeStore store) {
        if (countAst != null && ctrl != null) {
            return ctrl.matchesPattern(store, candidateNode, countAst);
        }
        int refNode = targetNode;
        if (store.getNodeKind(refNode) == NodeKind.ATTRIBUTE) {
            int p = store.getParent(refNode);
            if (p != NodeStore.NULL_NODE) {
                refNode = p;
            }
        }
        if (store.getNodeKind(candidateNode) != store.getNodeKind(refNode)) {
            return false;
        }
        return store.getNameCode(refNode) == store.getNameCode(candidateNode);
    }
}

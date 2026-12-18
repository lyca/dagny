// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Zero-sequence and zero-String fast-path helpers for simple {@code xsl:value-of}
 * and Attribute Value Template (AVT) expressions.
 */
public final class TransformFastPathHelper {

    private TransformFastPathHelper() {}

    /**
     * Extracts a node's string value as a {@link CharSequence} without allocating a {@link String}
     * for leaf nodes or elements with zero or one text child.
     */
    public static CharSequence nodeRawCharSequence(NodeStore store, int nodeId) {
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.TEXT || kind == NodeKind.ATTRIBUTE || kind == NodeKind.COMMENT
                || kind == NodeKind.PROCESSING_INSTRUCTION || kind == NodeKind.NAMESPACE) {
            return store.getRawValue(nodeId);
        }
        if (kind == NodeKind.ELEMENT) {
            int first = store.getFirstChild(nodeId);
            if (first == NodeStore.NULL_NODE) {
                return "";
            }
            if (store.getNextSibling(first) == NodeStore.NULL_NODE && store.getNodeKind(first) == NodeKind.TEXT) {
                return store.getRawValue(first);
            }
        }
        return store.getStringValue(nodeId);
    }

    public static int resolveFingerprint(Controller ctrl, NodeStore store, String uri, String local, int preResolvedFp) {
        if (preResolvedFp >= 0) {
            NamePool storePool = store.getNamePool();
            NamePool basePool = ctrl != null ? ctrl.baseNamePool() : null;
            if (storePool == basePool || (storePool != null && basePool != null
                    && (storePool.getParent() == basePool || storePool.isDescendantOf(basePool)))) {
                return preResolvedFp;
            }
        }
        return store.getNamePool().findFingerprint(uri != null ? uri : "", local);
    }

    static boolean isDirectNode(NodeStore store, int contextNode) {
        return store != null && contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode);
    }

    public static int findAttributeByFingerprint(NodeStore store, int elemId, int fp) {
        for (int a = store.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = store.getNextAttribute(a)) {
            if (store.getFingerprint(a) == fp) {
                return a;
            }
        }
        return NodeStore.NULL_NODE;
    }

    // --- Fast-Path xsl:value-of ---

    public static void valueOfContext(Controller ctrl, NodeStore store, int contextNode, boolean doe, XmlSerializer serializer) {
        if (isDirectNode(store, contextNode)) {
            byte kind = store.getNodeKind(contextNode);
            if (kind == NodeKind.TEXT) {
                CharSequence raw = store.getRawValue(contextNode);
                if (raw.length() > 0) {
                    TransformDispatchSupport.emitText(ctrl, serializer, raw, doe);
                }
                return;
            }
            TransformDispatchSupport.emitText(ctrl, serializer, nodeRawCharSequence(store, contextNode), doe);
            return;
        }
        Sequence seq = TransformDispatchSupport.contextItem(ctrl, store, contextNode);
        RuntimeCopyAndAttributeHelper.valueOfResolved(store, contextNode, seq, doe, null, serializer);
    }

    public static void valueOfAttribute(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp, boolean doe, XmlSerializer serializer) {
        if (isDirectNode(store, contextNode)) {
            if (store.getNodeKind(contextNode) != NodeKind.ELEMENT) {
                return;
            }
            int fp = resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
            if (fp < 0) {
                return;
            }
            int attr = findAttributeByFingerprint(store, contextNode, fp);
            if (attr != NodeStore.NULL_NODE) {
                TransformDispatchSupport.emitText(ctrl, serializer, store.getRawValue(attr), doe);
            }
            return;
        }
        Sequence seq = (uri != null && !uri.isEmpty())
                ? TransformExpressionHelper.selectAttributeByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                : TransformExpressionHelper.selectAttribute(ctrl, store, contextNode, local, preResolvedFp);
        RuntimeCopyAndAttributeHelper.valueOfResolved(store, contextNode, seq, doe, null, serializer);
    }

    public static void valueOfChildName(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp, boolean doe, String separator, XmlSerializer serializer) {
        if (isDirectNode(store, contextNode)) {
            byte kind = store.getNodeKind(contextNode);
            if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
                return;
            }
            int fp = resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
            if (fp < 0) {
                return;
            }
            int firstMatch = NodeStore.NULL_NODE;
            StringBuilder multi = null;
            String effSep = null;
            for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == fp) {
                    if (firstMatch == NodeStore.NULL_NODE) {
                        firstMatch = c;
                    } else {
                        if (multi == null) {
                            Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
                            if (effCtrl.isBackwardsCompatible() && separator == null) {
                                break;
                            }
                            effSep = separator != null ? separator : " ";
                            multi = new StringBuilder();
                            multi.append(nodeRawCharSequence(store, firstMatch));
                        }
                        multi.append(effSep).append(nodeRawCharSequence(store, c));
                    }
                }
            }
            if (firstMatch == NodeStore.NULL_NODE) {
                return;
            }
            TransformDispatchSupport.emitText(ctrl, serializer,
                    multi != null ? multi.toString() : nodeRawCharSequence(store, firstMatch), doe);
            return;
        }
        Sequence seq = (uri != null && !uri.isEmpty())
                ? TransformExpressionHelper.selectChildByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                : TransformExpressionHelper.selectChildByName(ctrl, store, contextNode, local, preResolvedFp);
        RuntimeCopyAndAttributeHelper.valueOfResolved(store, contextNode, seq, doe, separator, serializer);
    }

    public static void valueOfChildAttribute(
            Controller ctrl, NodeStore store, int contextNode,
            String childUri, String childLocal, int childPreFp,
            String attrUri, String attrLocal, int attrPreFp,
            boolean doe, String separator, XmlSerializer serializer) {
        if (isDirectNode(store, contextNode)) {
            byte kind = store.getNodeKind(contextNode);
            if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
                return;
            }
            int childFp = resolveFingerprint(ctrl, store, childUri, childLocal, childPreFp);
            int attrFp = resolveFingerprint(ctrl, store, attrUri, attrLocal, attrPreFp);
            if (childFp < 0 || attrFp < 0) {
                return;
            }
            int firstAttr = NodeStore.NULL_NODE;
            StringBuilder multi = null;
            String effSep = null;
            for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == childFp) {
                    int attr = findAttributeByFingerprint(store, c, attrFp);
                    if (attr != NodeStore.NULL_NODE) {
                        if (firstAttr == NodeStore.NULL_NODE) {
                            firstAttr = attr;
                        } else {
                            if (multi == null) {
                                Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
                                if (effCtrl.isBackwardsCompatible() && separator == null) {
                                    break;
                                }
                                effSep = separator != null ? separator : " ";
                                multi = new StringBuilder();
                                multi.append(store.getRawValue(firstAttr));
                            }
                            multi.append(effSep).append(store.getRawValue(attr));
                        }
                    }
                }
            }
            if (firstAttr == NodeStore.NULL_NODE) {
                return;
            }
            TransformDispatchSupport.emitText(ctrl, serializer,
                    multi != null ? multi.toString() : store.getRawValue(firstAttr), doe);
            return;
        }
        Sequence children = (childUri != null && !childUri.isEmpty())
                ? TransformExpressionHelper.selectChildByUriAndLocalName(ctrl, store, contextNode, childUri, childLocal, childPreFp)
                : TransformExpressionHelper.selectChildByName(ctrl, store, contextNode, childLocal, childPreFp);
        Sequence attrs = PathRuntimeHelper.stepName(children, AxisKind.ATTRIBUTE.ordinal(), attrUri != null ? attrUri : "", attrLocal, attrUri != null && !attrUri.isEmpty());
        RuntimeCopyAndAttributeHelper.valueOfResolved(store, contextNode, attrs, doe, separator, serializer);
    }

    // --- Fast-Path AVT Evaluation returning CharSequence ---

    public static CharSequence avtContext(Controller ctrl, NodeStore store, int contextNode) {
        if (isDirectNode(store, contextNode)) {
            return nodeRawCharSequence(store, contextNode);
        }
        return TransformAvtFormattingHelper.avtPartToString(ctrl, TransformDispatchSupport.contextItem(ctrl, store, contextNode));
    }

    public static CharSequence avtLocalName(Controller ctrl, NodeStore store, int contextNode) {
        if (isDirectNode(store, contextNode)) {
            String local = store.getLocalName(contextNode);
            return local != null ? local : "";
        }
        Sequence seq = TransformDispatchSupport.contextItem(ctrl, store, contextNode);
        if (seq instanceof NodeItem ni) {
            String local = ni.localName();
            return local != null ? local : "";
        }
        return TransformAvtFormattingHelper.avtPartToString(ctrl,
                TransformExpressionHelper.callBuiltInFunction(ctrl, "http://www.w3.org/2005/xpath-functions", "local-name", new Sequence[] { seq }));
    }

    public static CharSequence avtAttribute(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp) {
        if (isDirectNode(store, contextNode)) {
            if (store.getNodeKind(contextNode) != NodeKind.ELEMENT) {
                return "";
            }
            int fp = resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
            if (fp < 0) {
                return "";
            }
            int attr = findAttributeByFingerprint(store, contextNode, fp);
            return attr != NodeStore.NULL_NODE ? store.getRawValue(attr) : "";
        }
        Sequence seq = (uri != null && !uri.isEmpty())
                ? TransformExpressionHelper.selectAttributeByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                : TransformExpressionHelper.selectAttribute(ctrl, store, contextNode, local, preResolvedFp);
        return TransformAvtFormattingHelper.avtPartToString(ctrl, seq);
    }

    public static CharSequence avtChildName(
            Controller ctrl, NodeStore store, int contextNode,
            String uri, String local, int preResolvedFp) {
        if (isDirectNode(store, contextNode)) {
            byte kind = store.getNodeKind(contextNode);
            if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
                return "";
            }
            int fp = resolveFingerprint(ctrl, store, uri, local, preResolvedFp);
            if (fp < 0) {
                return "";
            }
            int firstMatch = NodeStore.NULL_NODE;
            StringBuilder multi = null;
            for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == fp) {
                    if (firstMatch == NodeStore.NULL_NODE) {
                        firstMatch = c;
                    } else {
                        if (multi == null) {
                            Controller effCtrl = ctrl != null ? ctrl : Controller.current();
                            if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
                                break;
                            }
                            multi = new StringBuilder();
                            multi.append(nodeRawCharSequence(store, firstMatch));
                        }
                        multi.append(' ').append(nodeRawCharSequence(store, c));
                    }
                }
            }
            if (firstMatch == NodeStore.NULL_NODE) {
                return "";
            }
            return multi != null ? multi.toString() : nodeRawCharSequence(store, firstMatch);
        }
        Sequence seq = (uri != null && !uri.isEmpty())
                ? TransformExpressionHelper.selectChildByUriAndLocalName(ctrl, store, contextNode, uri, local, preResolvedFp)
                : TransformExpressionHelper.selectChildByName(ctrl, store, contextNode, local, preResolvedFp);
        return TransformAvtFormattingHelper.avtPartToString(ctrl, seq);
    }

    public static CharSequence avtChildAttribute(
            Controller ctrl, NodeStore store, int contextNode,
            String childUri, String childLocal, int childPreFp,
            String attrUri, String attrLocal, int attrPreFp) {
        if (isDirectNode(store, contextNode)) {
            byte kind = store.getNodeKind(contextNode);
            if (kind != NodeKind.ELEMENT && kind != NodeKind.DOCUMENT) {
                return "";
            }
            int childFp = resolveFingerprint(ctrl, store, childUri, childLocal, childPreFp);
            int attrFp = resolveFingerprint(ctrl, store, attrUri, attrLocal, attrPreFp);
            if (childFp < 0 || attrFp < 0) {
                return "";
            }
            int firstAttr = NodeStore.NULL_NODE;
            StringBuilder multi = null;
            for (int c = store.getFirstChild(contextNode); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT && store.getFingerprint(c) == childFp) {
                    int attr = findAttributeByFingerprint(store, c, attrFp);
                    if (attr != NodeStore.NULL_NODE) {
                        if (firstAttr == NodeStore.NULL_NODE) {
                            firstAttr = attr;
                        } else {
                            if (multi == null) {
                                Controller effCtrl = ctrl != null ? ctrl : Controller.current();
                                if (effCtrl != null && effCtrl.isBackwardsCompatible()) {
                                    break;
                                }
                                multi = new StringBuilder();
                                multi.append(store.getRawValue(firstAttr));
                            }
                            multi.append(' ').append(store.getRawValue(attr));
                        }
                    }
                }
            }
            if (firstAttr == NodeStore.NULL_NODE) {
                return "";
            }
            return multi != null ? multi.toString() : store.getRawValue(firstAttr);
        }
        Sequence children = (childUri != null && !childUri.isEmpty())
                ? TransformExpressionHelper.selectChildByUriAndLocalName(ctrl, store, contextNode, childUri, childLocal, childPreFp)
                : TransformExpressionHelper.selectChildByName(ctrl, store, contextNode, childLocal, childPreFp);
        Sequence attrs = PathRuntimeHelper.stepName(children, AxisKind.ATTRIBUTE.ordinal(), attrUri != null ? attrUri : "", attrLocal, attrUri != null && !attrUri.isEmpty());
        return TransformAvtFormattingHelper.avtPartToString(ctrl, attrs);
    }
}

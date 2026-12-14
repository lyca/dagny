// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.util.Arrays;
import java.util.Map;

/**
 * Helper methods for building copied {@link NodeStore} trees during {@code xsl:copy},
 * {@code xsl:copy-of}, {@code fn:copy-of}, {@code fn:snapshot}, and built-in shallow-copy rules.
 */
public final class CopyNodeStoreHelper {

    private CopyNodeStoreHelper() {}

    public static void startDocumentShallowCopy(NodeStore store, int contextNode, XmlSerializer serializer) {
        serializer.startDocument();
        if (store != null) {
            serializer.propagateUnparsedEntities(store.getDtdMetadata());
            if (contextNode >= 0) {
                String base = store.getBaseUri(contextNode);
                if (base != null && !base.isEmpty()) {
                    serializer.setBaseUri(base);
                }
            }
        }
    }

    public static NodeStore createRootlessElementStore(Controller ctrl, NodeStore src, int elemNodeId, Map<Integer, Integer> nodeMap) {
        return createRootlessElementStore(ctrl, src, elemNodeId, nodeMap, true);
    }

    public static NodeStore createRootlessElementStore(Controller ctrl, NodeStore src, int elemNodeId,
                                                        Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String xmlBase = findXmlBaseAttribute(src, elemNodeId);
        String srcBase = src.getBaseUri(elemNodeId);
        String instrBase = ctrl != null ? ctrl.currentBaseUri() : null;
        String baseUri = xmlBase != null
                ? (instrBase != null ? instrBase : srcBase)
                : ((srcBase != null && !srcBase.isEmpty()) ? srcBase : instrBase);
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        copyRootElementToBuilder(src, elemNodeId, builder, nodeMap, copyNamespaces);
        return builder.build();
    }

    public static NodeStore createDocumentCopyStore(Controller ctrl, NodeStore src, int docNodeId, Map<Integer, Integer> nodeMap) {
        return createDocumentCopyStore(ctrl, src, docNodeId, nodeMap, true);
    }

    public static NodeStore createDocumentCopyStore(Controller ctrl, NodeStore src, int docNodeId,
                                                    Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(src.getNamePool());
        String srcBase = src.getBaseUri(docNodeId);
        String baseUri = (srcBase != null && !srcBase.isEmpty()) ? srcBase : (ctrl != null ? ctrl.currentBaseUri() : null);
        if (baseUri != null) {
            builder.setBaseUri(baseUri);
        }
        builder.startDocument();
        if (nodeMap != null) {
            nodeMap.put(docNodeId, 0);
        }
        copyChildrenToBuilder(src, docNodeId, builder, nodeMap, copyNamespaces);
        builder.endDocument();
        if (src.getDtdMetadata() != null) {
            builder.setDtdMetadata(src.getDtdMetadata().copyEntitiesOnly());
        }
        return builder.build();
    }

    public static int copyRootElementToBuilder(NodeStore src, int elemNodeId, FlatNodeStoreBuilder dst,
                                               Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        int elemId = startCopiedElement(src, elemNodeId, dst, nodeMap, copyNamespaces, true, true);
        copyChildrenToBuilder(src, elemNodeId, dst, nodeMap, copyNamespaces);
        dst.endElement();
        return elemId;
    }

    public static void copyChildrenToBuilder(NodeStore src, int parentNodeId, FlatNodeStoreBuilder dst,
                                             Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        int firstChild = src.getFirstChild(parentNodeId);
        if (firstChild == NodeStore.NULL_NODE) {
            return;
        }
        for (int c = firstChild; c != NodeStore.NULL_NODE; c = src.getNextSibling(c)) {
            byte kind = src.getNodeKind(c);
            if (kind == NodeKind.ELEMENT) {
                copyElementSubtreeIterative(src, c, dst, nodeMap, copyNamespaces, false);
            } else {
                copyLeafNode(src, c, kind, dst, nodeMap);
            }
        }
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst, Map<Integer, Integer> nodeMap) {
        copyNodeToBuilder(src, nodeId, dst, nodeMap, true);
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst,
                                         Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        byte kind = src.getNodeKind(nodeId);
        if (kind == NodeKind.DOCUMENT) {
            if (nodeMap != null) {
                nodeMap.put(nodeId, 0);
            }
            copyChildrenToBuilder(src, nodeId, dst, nodeMap, copyNamespaces);
        } else if (kind == NodeKind.ELEMENT) {
            copyElementSubtreeIterative(src, nodeId, dst, nodeMap, copyNamespaces, true);
        } else {
            copyLeafNode(src, nodeId, kind, dst, nodeMap);
        }
    }

    private static void copyElementSubtreeIterative(NodeStore src, int rootElemId, FlatNodeStoreBuilder dst,
                                                    Map<Integer, Integer> nodeMap, boolean copyNamespaces,
                                                    boolean includeInScopeAtRoot) {
        startCopiedElement(src, rootElemId, dst, nodeMap, copyNamespaces, false, includeInScopeAtRoot);
        int firstChild = src.getFirstChild(rootElemId);
        if (firstChild == NodeStore.NULL_NODE) {
            dst.endElement();
            return;
        }
        int[] nextStack = new int[32];
        int top = 0;
        nextStack[0] = firstChild;
        while (top >= 0) {
            int curr = nextStack[top];
            if (curr == NodeStore.NULL_NODE) {
                top--;
                dst.endElement();
                continue;
            }
            nextStack[top] = src.getNextSibling(curr);
            byte ck = src.getNodeKind(curr);
            if (ck == NodeKind.ELEMENT) {
                startCopiedElement(src, curr, dst, nodeMap, copyNamespaces, false, false);
                int child = src.getFirstChild(curr);
                if (child == NodeStore.NULL_NODE) {
                    dst.endElement();
                } else {
                    top++;
                    if (top == nextStack.length) {
                        nextStack = Arrays.copyOf(nextStack, nextStack.length * 2);
                    }
                    nextStack[top] = child;
                }
            } else {
                copyLeafNode(src, curr, ck, dst, nodeMap);
            }
        }
    }

    private static int startCopiedElement(NodeStore src, int srcNodeId, FlatNodeStoreBuilder dst,
                                          Map<Integer, Integer> nodeMap, boolean copyNamespaces,
                                          boolean isRootElement, boolean includeInScope) {
        int srcCode = src.getNameCode(srcNodeId);
        int dstCode = allocateCodeInDst(src, srcCode, dst);
        int elemId = isRootElement ? dst.startRootElement(dstCode) : dst.startElement(dstCode);
        if (nodeMap != null) {
            nodeMap.put(srcNodeId, elemId);
        }
        if (copyNamespaces) {
            if (includeInScope && hasElementAncestor(src, srcNodeId)) {
                Map<String, String> ns = src.getInScopeNamespaces(srcNodeId);
                if (ns != null && !ns.isEmpty()) {
                    for (Map.Entry<String, String> entry : ns.entrySet()) {
                        dst.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
                    }
                }
            } else {
                copyDeclaredNamespaces(src, srcNodeId, dst, elemId);
            }
        } else {
            NamePool pool = src.getNamePool();
            String elemPrefix = pool.getPrefix(srcCode);
            String elemUri = pool.getUri(srcCode);
            String pfx = elemPrefix != null ? elemPrefix : "";
            if (elemUri != null && !elemUri.isEmpty()) {
                dst.addNamespaceDeclaration(elemId, pfx, elemUri);
            } else if (!pfx.isEmpty()) {
                String nsUri = src.lookupNamespaceUri(srcNodeId, pfx);
                if (nsUri != null && !nsUri.isEmpty()) {
                    dst.addNamespaceDeclaration(elemId, pfx, nsUri);
                }
            } else if (src.hasDeclaredNamespaces(srcNodeId)) {
                src.forEachDeclaredNamespace(srcNodeId, (p, u) -> {
                    if (p.isEmpty() && u.isEmpty()) {
                        dst.addNamespaceDeclaration(elemId, "", "");
                    }
                });
            }
        }
        for (int a = src.getFirstAttribute(srcNodeId); a != NodeStore.NULL_NODE; a = src.getNextAttribute(a)) {
            int srcAttrCode = src.getNameCode(a);
            int dstAttrCode = allocateCodeInDst(src, srcAttrCode, dst);
            if (!copyNamespaces) {
                NamePool pool = src.getNamePool();
                String aPrefix = pool.getPrefix(srcAttrCode);
                String aUri = pool.getUri(srcAttrCode);
                if (aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix) && aUri != null && !aUri.isEmpty()) {
                    dst.addNamespaceDeclaration(elemId, aPrefix, aUri);
                }
            }
            int aId = dst.addAttribute(dstAttrCode, src.getRawValue(a));
            if (nodeMap != null) {
                nodeMap.put(a, aId);
            }
        }
        return elemId;
    }

    public static void copyDeclaredNamespaces(NodeStore src, int srcElemId, FlatNodeStoreBuilder dst, int dstElemId) {
        if (!src.hasDeclaredNamespaces(srcElemId)) {
            return;
        }
        if (src instanceof FlatNodeStore fns && fns.getNamePool() == dst.getNamePool()) {
            int count = fns.getNsDeclCount(srcElemId);
            if (count <= 0) {
                return;
            }
            int start = fns.getNsDeclStart(srcElemId);
            int[] pCodes = fns.getNsPrefixCodes();
            int[] uCodes = fns.getNsUriCodes();
            for (int i = start, end = start + count; i < end; i++) {
                int pCode = pCodes[i];
                boolean dup = false;
                for (int j = start; j < i; j++) {
                    if (pCodes[j] == pCode) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    dst.addNamespaceDeclaration(dstElemId, pCode, uCodes[i]);
                }
            }
            return;
        }
        src.forEachDeclaredNamespace(srcElemId, (p, u) -> dst.addNamespaceDeclaration(dstElemId, p, u));
    }

    private static boolean hasElementAncestor(NodeStore src, int nodeId) {
        int p = src.getParent(nodeId);
        return p != NodeStore.NULL_NODE && src.getNodeKind(p) == NodeKind.ELEMENT;
    }

    private static void copyLeafNode(NodeStore src, int nodeId, byte kind, FlatNodeStoreBuilder dst, Map<Integer, Integer> nodeMap) {
        switch (kind) {
            case NodeKind.TEXT -> {
                int tId = dst.addText(src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, tId);
                }
            }
            case NodeKind.COMMENT -> {
                int cId = dst.addComment(src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, cId);
                }
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int piCode = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int piId = dst.addProcessingInstruction(piCode, src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, piId);
                }
            }
            case NodeKind.ATTRIBUTE -> {
                int aCode = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int aId = dst.addAttribute(aCode, src.getRawValue(nodeId));
                if (nodeMap != null) {
                    nodeMap.put(nodeId, aId);
                }
            }
            case NodeKind.NAMESPACE -> dst.addNamespaceDeclaration(-1, src.getPrefix(nodeId), src.getUri(nodeId));
            default -> {}
        }
    }

    private static int allocateCodeInDst(NodeStore src, int nameCode, FlatNodeStoreBuilder dst) {
        if (dst.getNamePool() == src.getNamePool() || nameCode < 0) {
            return nameCode;
        }
        String local = src.getNamePool().getLocalName(nameCode);
        String prefix = src.getNamePool().getPrefix(nameCode);
        String uri = src.getNamePool().getUri(nameCode);
        return dst.getNamePool().allocate(prefix != null ? prefix : "", uri != null ? uri : "", local != null ? local : "");
    }

    static String findXmlBaseAttribute(NodeStore src, int elemId) {
        for (int a = src.getFirstAttribute(elemId); a != NodeStore.NULL_NODE; a = src.getNextAttribute(a)) {
            int code = src.getNameCode(a);
            String local = src.getNamePool().getLocalName(code);
            String uri = src.getNamePool().getUri(code);
            if ("base".equals(local) && ("http://www.w3.org/XML/1998/namespace".equals(uri)
                    || "xml:base".equals(src.getNamePool().getQName(code)))) {
                CharSequence val = src.getRawValue(a);
                return val != null ? val.toString().trim() : "";
            }
        }
        return null;
    }
}

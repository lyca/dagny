// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.util.Map;

/**
 * Helper methods for building copied {@link NodeStore} trees during {@code xsl:copy},
 * {@code xsl:copy-of}, and built-in shallow-copy template rules.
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
        int code = src.getNameCode(elemNodeId);
        int rootElem = builder.startRootElement(code);
        if (nodeMap != null) {
            nodeMap.put(elemNodeId, rootElem);
        }
        Map<String, String> ns = src.getInScopeNamespaces(elemNodeId);
        if (copyNamespaces) {
            if (ns != null && !ns.isEmpty()) {
                for (Map.Entry<String, String> entry : ns.entrySet()) {
                    builder.addNamespaceDeclaration(rootElem, entry.getKey(), entry.getValue());
                }
            }
        } else {
            String elemPrefix = src.getNamePool().getPrefix(code);
            String elemUri = src.getNamePool().getUri(code);
            String pfx = elemPrefix != null ? elemPrefix : "";
            if (elemUri != null && !elemUri.isEmpty()) {
                builder.addNamespaceDeclaration(rootElem, pfx, elemUri);
            } else if (ns != null && ns.containsKey(pfx) && !ns.get(pfx).isEmpty()) {
                builder.addNamespaceDeclaration(rootElem, pfx, ns.get(pfx));
            }
        }
        for (int a = src.getFirstAttribute(elemNodeId); a != -1; a = src.getNextAttribute(a)) {
            int aCode = src.getNameCode(a);
            if (!copyNamespaces) {
                String aPrefix = src.getNamePool().getPrefix(aCode);
                String aUri = src.getNamePool().getUri(aCode);
                if (aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix) && aUri != null && !aUri.isEmpty()) {
                    builder.addNamespaceDeclaration(rootElem, aPrefix, aUri);
                }
            }
            int aId = builder.addAttribute(aCode, src.getRawValue(a));
            if (nodeMap != null) {
                nodeMap.put(a, aId);
            }
        }
        for (int c = src.getFirstChild(elemNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder, nodeMap, copyNamespaces);
        }
        builder.endElement();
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
        for (int c = src.getFirstChild(docNodeId); c != -1; c = src.getNextSibling(c)) {
            copyNodeToBuilder(src, c, builder, nodeMap, copyNamespaces);
        }
        builder.endDocument();
        if (src.getDtdMetadata() != null) {
            builder.setDtdMetadata(src.getDtdMetadata().copyEntitiesOnly());
        }
        var store = builder.build();
        return store;
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst, Map<Integer, Integer> nodeMap) {
        copyNodeToBuilder(src, nodeId, dst, nodeMap, true);
    }

    public static void copyNodeToBuilder(NodeStore src, int nodeId, FlatNodeStoreBuilder dst,
                                         Map<Integer, Integer> nodeMap, boolean copyNamespaces) {
        byte kind = src.getNodeKind(nodeId);
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                if (nodeMap != null) {
                    nodeMap.put(nodeId, 0);
                }
                for (int c = src.getFirstChild(nodeId); c != -1; c = src.getNextSibling(c)) {
                    copyNodeToBuilder(src, c, dst, nodeMap, copyNamespaces);
                }
            }
            case NodeKind.ELEMENT -> {
                int code = allocateCodeInDst(src, src.getNameCode(nodeId), dst);
                int elemId = dst.startElement(code);
                if (nodeMap != null) {
                    nodeMap.put(nodeId, elemId);
                }
                Map<String, String> ns = src.getInScopeNamespaces(nodeId);
                if (copyNamespaces) {
                    if (ns != null && !ns.isEmpty()) {
                        for (Map.Entry<String, String> entry : ns.entrySet()) {
                            dst.addNamespaceDeclaration(elemId, entry.getKey(), entry.getValue());
                        }
                    }
                } else {
                    String elemPrefix = src.getNamePool().getPrefix(src.getNameCode(nodeId));
                    String elemUri = src.getNamePool().getUri(src.getNameCode(nodeId));
                    String pfx = elemPrefix != null ? elemPrefix : "";
                    if (elemUri != null && !elemUri.isEmpty()) {
                        dst.addNamespaceDeclaration(elemId, pfx, elemUri);
                    } else if (ns != null && ns.containsKey(pfx) && !ns.get(pfx).isEmpty()) {
                        dst.addNamespaceDeclaration(elemId, pfx, ns.get(pfx));
                    }
                }
                for (int a = src.getFirstAttribute(nodeId); a != -1; a = src.getNextAttribute(a)) {
                    int aCode = allocateCodeInDst(src, src.getNameCode(a), dst);
                    if (!copyNamespaces) {
                        String aPrefix = src.getNamePool().getPrefix(src.getNameCode(a));
                        String aUri = src.getNamePool().getUri(src.getNameCode(a));
                        if (aPrefix != null && !aPrefix.isEmpty() && !"xml".equals(aPrefix) && aUri != null && !aUri.isEmpty()) {
                            dst.addNamespaceDeclaration(elemId, aPrefix, aUri);
                        }
                    }
                    int aId = dst.addAttribute(aCode, src.getRawValue(a));
                    if (nodeMap != null) {
                        nodeMap.put(a, aId);
                    }
                }
                for (int c = src.getFirstChild(nodeId); c != -1; c = src.getNextSibling(c)) {
                    copyNodeToBuilder(src, c, dst, nodeMap, copyNamespaces);
                }
                dst.endElement();
            }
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
        for (int a = src.getFirstAttribute(elemId); a != -1; a = src.getNextAttribute(a)) {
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

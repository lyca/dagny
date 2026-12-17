// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Map;

/**
 * Common document-order builder contract for constructing {@link NodeStore} instances
 * regardless of the backing storage strategy (JVM heap arrays or off-heap {@code MemorySegment}).
 */
public interface NodeStoreBuilder extends AutoCloseable {

    NamePool getNamePool();

    NodeStoreBuilder setDocumentUri(String documentUri);

    NodeStoreBuilder setBaseUri(String baseUri);

    NodeStoreBuilder setEntityBaseUris(Map<Integer, String> entityBaseUris);

    NodeStoreBuilder setDtdMetadata(DtdMetadata dtdMetadata);

    NodeStoreBuilder trackSourceLocations(boolean track);

    int startDocument();

    void endDocument();

    int startElement(String prefix, String uri, String localName, int line, int column);

    int startElement(String localName);

    void endElement();

    int addAttribute(String prefix, String uri, String localName, CharSequence value, int line, int column);

    int addAttribute(String localName, CharSequence value);

    int addText(CharSequence text);

    int addText(CharSequence text, int line, int column, boolean isCdata);

    int addText(char[] ch, int start, int length, int line, int column, boolean isCdata);

    int addComment(CharSequence text, int line, int column);

    int addProcessingInstruction(String target, CharSequence data, int line, int column);

    void addNamespaceDeclaration(int elemId, int prefixCode, int uriCode);

    void addNamespaceDeclaration(int elemId, String prefix, String uri);

    NodeStore buildNodeStore();

    default NodeStore buildNodeStore(boolean sharedOffheapArena) {
        return buildNodeStore();
    }

    @Override
    default void close() {}
}

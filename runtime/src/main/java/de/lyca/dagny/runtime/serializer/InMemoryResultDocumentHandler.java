// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class InMemoryResultDocumentHandler implements ResultDocumentHandler {

    private final Map<String, StringWriter> writers = new HashMap<>();
    private final Set<String> openedHrefs = new HashSet<>();

    @Override
    public synchronized XmlSerializer openResultDocument(String href, OutputProperties properties) throws IOException {
        if (!openedHrefs.add(href)) {
            throw new XsltDynamicError("XTDE1490", "Cannot write more than one result document to the same URI: " + href);
        }
        StringWriter writer = new StringWriter();
        writers.put(href, writer);
        return new XmlSerializer(writer, properties);
    }

    @Override
    public synchronized void closeResultDocument(String href, XmlSerializer serializer) throws IOException {
        if (serializer != null) {
            serializer.ensureDocumentEnded();
        }
    }

    @Override
    public synchronized void discardResultDocument(String href) throws IOException {
        openedHrefs.remove(href);
        writers.remove(href);
    }

    public synchronized Map<String, String> getResults() {
        Map<String, String> res = new HashMap<>();
        for (var entry : writers.entrySet()) {
            res.put(entry.getKey(), entry.getValue().toString());
        }
        return Collections.unmodifiableMap(res);
    }
}

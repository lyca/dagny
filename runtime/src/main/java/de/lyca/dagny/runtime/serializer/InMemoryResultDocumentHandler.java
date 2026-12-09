// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;

import java.io.IOException;
import java.io.StringWriter;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

public class InMemoryResultDocumentHandler implements ResultDocumentHandler {

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, StringWriter> writers = new HashMap<>();
    private final Set<String> openedHrefs = new HashSet<>();

    @Override
    public XmlSerializer openResultDocument(String href, OutputProperties properties) throws IOException {
        lock.lock();
        try {
            if (!openedHrefs.add(href)) {
                throw new DynamicError("XTDE1490", "Cannot write more than one result document to the same URI: " + href);
            }
            StringWriter writer = new StringWriter();
            writers.put(href, writer);
            return new XmlSerializer(writer, properties);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void closeResultDocument(String href, XmlSerializer serializer) throws IOException {
        lock.lock();
        try {
            if (serializer != null) {
                serializer.ensureDocumentEnded();
            }
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void discardResultDocument(String href) throws IOException {
        lock.lock();
        try {
            openedHrefs.remove(href);
            writers.remove(href);
        } finally {
            lock.unlock();
        }
    }

    public Map<String, String> getResults() {
        lock.lock();
        try {
            Map<String, String> res = new HashMap<>();
            for (var entry : writers.entrySet()) {
                res.put(entry.getKey(), entry.getValue().toString());
            }
            return Collections.unmodifiableMap(res);
        } finally {
            lock.unlock();
        }
    }
}

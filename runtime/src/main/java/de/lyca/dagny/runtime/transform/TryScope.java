// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

public final class TryScope {
    private final boolean rollbackOutput;
    private final XmlSerializer origSerializer;
    private final StringWriter bufferWriter;
    private final XmlSerializer bufferSerializer;
    private final Controller.StackSnapshot stackSnapshot;
    private final int mutationCountSnapshot;

    private final List<String> openedResultDocuments = new ArrayList<>();

    public TryScope(
            boolean rollbackOutput,
            XmlSerializer origSerializer,
            StringWriter bufferWriter,
            XmlSerializer bufferSerializer,
            Controller.StackSnapshot stackSnapshot,
            int mutationCountSnapshot
    ) {
        this.rollbackOutput = rollbackOutput;
        this.origSerializer = origSerializer;
        this.bufferWriter = bufferWriter;
        this.bufferSerializer = bufferSerializer;
        this.stackSnapshot = stackSnapshot;
        this.mutationCountSnapshot = mutationCountSnapshot;
    }

    public boolean rollbackOutput() {
        return rollbackOutput;
    }

    public XmlSerializer origSerializer() {
        return origSerializer;
    }

    public StringWriter bufferWriter() {
        return bufferWriter;
    }

    public XmlSerializer bufferSerializer() {
        return bufferSerializer;
    }

    public Controller.StackSnapshot stackSnapshot() {
        return stackSnapshot;
    }

    public int frameDepth() {
        return stackSnapshot.frameDepth();
    }

    public int serializerStackDepth() {
        return stackSnapshot.serializerDepth();
    }

    public int resultDocUriStackDepth() {
        return stackSnapshot.resultDocUriDepth();
    }

    public int baseUriStackDepth() {
        return stackSnapshot.baseUriDepth();
    }

    public int defaultCollationStackDepth() {
        return stackSnapshot.defaultCollationDepth();
    }

    public int temporaryOutputDepth() {
        return stackSnapshot.temporaryOutputDepth();
    }

    public int messageDepth() {
        return stackSnapshot.messageDepth();
    }

    public boolean primaryWrittenByResultDoc() {
        return stackSnapshot.primaryWrittenByResultDoc();
    }

    public int mutationCountSnapshot() {
        return mutationCountSnapshot;
    }

    public List<String> openedResultDocuments() {
        return openedResultDocuments;
    }

    public void recordOpenedResultDocument(String href) {
        if (href != null && !href.isEmpty()) {
            openedResultDocuments.add(href);
        }
    }
}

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

    private final int frameDepth;
    private final int serializerStackDepth;
    private final int resultDocUriStackDepth;
    private final int baseUriStackDepth;
    private final int defaultCollationStackDepth;
    private final int temporaryOutputDepth;
    private final int messageDepth;
    private final boolean primaryWrittenByResultDoc;
    private final int mutationCountSnapshot;

    private final List<String> openedResultDocuments = new ArrayList<>();

    public TryScope(
            boolean rollbackOutput,
            XmlSerializer origSerializer,
            StringWriter bufferWriter,
            XmlSerializer bufferSerializer,
            int frameDepth,
            int serializerStackDepth,
            int resultDocUriStackDepth,
            int baseUriStackDepth,
            int defaultCollationStackDepth,
            int temporaryOutputDepth,
            int messageDepth,
            boolean primaryWrittenByResultDoc,
            int mutationCountSnapshot
    ) {
        this.rollbackOutput = rollbackOutput;
        this.origSerializer = origSerializer;
        this.bufferWriter = bufferWriter;
        this.bufferSerializer = bufferSerializer;
        this.frameDepth = frameDepth;
        this.serializerStackDepth = serializerStackDepth;
        this.resultDocUriStackDepth = resultDocUriStackDepth;
        this.baseUriStackDepth = baseUriStackDepth;
        this.defaultCollationStackDepth = defaultCollationStackDepth;
        this.temporaryOutputDepth = temporaryOutputDepth;
        this.messageDepth = messageDepth;
        this.primaryWrittenByResultDoc = primaryWrittenByResultDoc;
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

    public int frameDepth() {
        return frameDepth;
    }

    public int serializerStackDepth() {
        return serializerStackDepth;
    }

    public int resultDocUriStackDepth() {
        return resultDocUriStackDepth;
    }

    public int baseUriStackDepth() {
        return baseUriStackDepth;
    }

    public int defaultCollationStackDepth() {
        return defaultCollationStackDepth;
    }

    public int temporaryOutputDepth() {
        return temporaryOutputDepth;
    }

    public int messageDepth() {
        return messageDepth;
    }

    public boolean primaryWrittenByResultDoc() {
        return primaryWrittenByResultDoc;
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

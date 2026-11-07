package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import java.util.ArrayList;
import java.util.List;

final class ChunkManager {
    record ChunkMethod(String name, List<XsltInstruction> instructions) {}

    private final List<ChunkMethod> chunks = new ArrayList<>();
    private final BytecodeSizeEstimator sizeEstimator = new BytecodeSizeEstimator();
    private int counter = 0;
    private int processedIndex = 0;

    BytecodeSizeEstimator sizeEstimator() {
        return sizeEstimator;
    }

    String registerChunk(List<XsltInstruction> instructions) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, instructions));
        return name;
    }

    boolean hasPendingChunks() {
        return processedIndex < chunks.size();
    }

    ChunkMethod pollNextChunk() {
        if (!hasPendingChunks()) return null;
        return chunks.get(processedIndex++);
    }

    List<ChunkMethod> getAllChunks() {
        return List.copyOf(chunks);
    }
}

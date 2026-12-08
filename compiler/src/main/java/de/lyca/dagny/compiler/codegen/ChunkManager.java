// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.SourceLocation;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

final class ChunkManager {
    @FunctionalInterface
    interface ChunkEmitter {
        void emit(CodeBuilder cob);
    }

    record ChunkMethod(String name, List<XsltInstruction> instructions, ChunkEmitter emitter, MethodTypeDesc methodType, SourceLocation triggerLocation) {}

    private final List<ChunkMethod> chunks = new ArrayList<>();
    private final BytecodeSizeEstimator sizeEstimator = new BytecodeSizeEstimator();
    private final SourceLocationTableCompiler locationTable;
    private int counter = 0;
    private int processedIndex = 0;

    ChunkManager() {
        this(null);
    }

    ChunkManager(SourceLocationTableCompiler locationTable) {
        this.locationTable = locationTable;
    }

    BytecodeSizeEstimator sizeEstimator() {
        return sizeEstimator;
    }

    String registerChunk(List<XsltInstruction> instructions) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, instructions, null, null, currentTriggerLocation()));
        return name;
    }

    String registerChunk(ChunkEmitter emitter) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, List.of(), emitter, null, currentTriggerLocation()));
        return name;
    }

    String registerChunk(MethodTypeDesc methodType, ChunkEmitter emitter) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, List.of(), emitter, methodType, currentTriggerLocation()));
        return name;
    }

    private SourceLocation currentTriggerLocation() {
        return locationTable != null ? locationTable.currentLocation() : null;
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

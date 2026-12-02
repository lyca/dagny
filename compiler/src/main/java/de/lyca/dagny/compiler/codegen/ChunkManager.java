// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.List;

final class ChunkManager {
    @FunctionalInterface
    interface ChunkEmitter {
        void emit(CodeBuilder cob);
    }

    record ChunkMethod(String name, List<XsltInstruction> instructions, ChunkEmitter emitter, MethodTypeDesc methodType) {
        ChunkMethod(String name, List<XsltInstruction> instructions) {
            this(name, instructions, null, null);
        }

        ChunkMethod(String name, ChunkEmitter emitter) {
            this(name, List.of(), emitter, null);
        }

        ChunkMethod(String name, ChunkEmitter emitter, MethodTypeDesc methodType) {
            this(name, List.of(), emitter, methodType);
        }
    }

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

    String registerChunk(ChunkEmitter emitter) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, emitter));
        return name;
    }

    String registerChunk(MethodTypeDesc methodType, ChunkEmitter emitter) {
        String name = "chunk_" + (counter++);
        chunks.add(new ChunkMethod(name, emitter, methodType));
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

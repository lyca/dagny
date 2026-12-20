// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.MergeInstruction;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Per-compilation mutable state for a single stylesheet bytecode generation pass.
 */
final class CompilationContext {

    private Map<MergeInstruction, Integer> mergeIndexMap;
    private InstructionBytecodeCompiler.InstructionContext cachedInstructionContext;

    Map<MergeInstruction, Integer> mergeIndexMap() {
        return mergeIndexMap != null ? mergeIndexMap : Map.of();
    }

    void putMergeIndex(MergeInstruction merge, int index) {
        if (mergeIndexMap == null) {
            mergeIndexMap = new IdentityHashMap<>(4);
        }
        mergeIndexMap.put(merge, index);
    }

    InstructionBytecodeCompiler.InstructionContext instructionContext() {
        return cachedInstructionContext;
    }

    void setInstructionContext(InstructionBytecodeCompiler.InstructionContext instructionContext) {
        this.cachedInstructionContext = instructionContext;
    }
}

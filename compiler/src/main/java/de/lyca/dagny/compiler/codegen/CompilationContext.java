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

    private final Map<MergeInstruction, Integer> mergeIndexMap = new IdentityHashMap<>();

    Map<MergeInstruction, Integer> mergeIndexMap() {
        return mergeIndexMap;
    }
}

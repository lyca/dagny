// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Reference to a bytecode-compiled auxiliary XSLT pattern method on {@link CompiledStylesheet},
 * carrying the resolved pattern AST as a fallback for streaming, synthetic-item, or non-null current contexts.
 */
public record CompiledPatternRef(int index, Object fallbackAst) {
}

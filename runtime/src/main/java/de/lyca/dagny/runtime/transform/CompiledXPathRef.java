// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Reference to a bytecode-compiled auxiliary XPath expression method on {@link CompiledStylesheet},
 * carrying the resolved AST as a fallback for streaming or atomic-item contexts.
 */
public record CompiledXPathRef(int index, Object fallbackAst) {
}

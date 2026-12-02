// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Runtime token referencing a bytecode-compiled auxiliary instruction body
 * via {@link CompiledStylesheet#invokeCompiledBody(int, Controller, de.lyca.dagny.runtime.nodestore.NodeStore, int)}.
 */
public record CompiledBodyRef(int index) {
}

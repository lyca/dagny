// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Identifies how a compiled stylesheet's primary {@code transform} entry point is invoked.
 */
public enum ExecutionEntry {
    /** Execute via template matching in the initial mode (or default {@code xsl:initial-template}). */
    MATCH,
    /** Execute a named initial template explicitly. */
    NAMED_TEMPLATE,
    /** Initialize global state prior to invoking an initial XSLT function externally. */
    INITIAL_FUNCTION,
    /** Initialize global variables, parameters, and context metadata only, without template dispatch. */
    INIT_GLOBALS_ONLY
}

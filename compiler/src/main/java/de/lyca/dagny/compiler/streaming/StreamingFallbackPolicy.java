// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

/**
 * Policy governing how streamability violations ({@code XTSE3430}) are handled
 * during static analysis (XSLT 3.0 §19.10).
 */
public enum StreamingFallbackPolicy {
    /** Reject any streamability error with {@code XTSE3430}. */
    STRICT,
    /** Downgrade non-streamable constructs to non-streaming execution while still enforcing syntax and structural rules. */
    FALLBACK_TO_NON_STREAMING
}

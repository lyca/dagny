// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

/**
 * Segment produced by regex matching in xsl:analyze-string.
 *
 * @param isMatch Whether this segment matches the regex pattern
 * @param text    The substring text
 * @param groups  Captured regex groups (group 0 is full match, groups 1..N are sub-groups)
 * @param synthId Synthetic node ID for context node binding
 */
public record AnalyzeStringSegment(boolean isMatch, String text, String[] groups, int synthId) {}

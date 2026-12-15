// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.collation.UcaCollationUnits.ZeroL1Items;
import de.lyca.dagny.runtime.collation.UcaNumericRunMatcher.Mode;

import java.util.Arrays;

/**
 * Linear-time ($O(N + M)$) UCA substring matcher using KMP over {@link UcaCollationUnits}
 * with exact sort-key verification against a once-precomputed target key.
 */
final class UcaSubstringMatcher {
    record Match(int start, int end) {}

    private final UcaCollationKeyBuilder keyBuilder;
    private final UcaCollationParams params;

    UcaSubstringMatcher(UcaCollationKeyBuilder keyBuilder) {
        this.keyBuilder = keyBuilder;
        this.params = keyBuilder.params;
    }

    Match findMatch(String source, String substring) {
        if (source == null || substring == null) return null;
        if (substring.isEmpty()) return new Match(0, 0);
        if (params.strength >= 5) {
            return UcaCollationUnits.findIdenticalMatch(source, substring, params.normalization);
        }
        byte[] targetKey = keyBuilder.buildKey(substring);
        if (Arrays.equals(targetKey, keyBuilder.emptyKey())) {
            return new Match(0, 0);
        }
        if (source.isEmpty()) return null;

        UcaCollationUnits p = UcaCollationUnits.extract(keyBuilder, substring, Integer.MAX_VALUE);
        UcaCollationUnits s = UcaCollationUnits.extract(keyBuilder, source, Integer.MAX_VALUE);
        if (p.count == 0) {
            return findZeroL1Match(source, substring, s, targetKey, 0);
        }
        if (s.count < p.count) return null;

        if (params.numeric && (p.isNumeric[0] || p.isNumeric[p.count - 1])) {
            return findNumericBoundaryMatch(source, s, p, targetKey);
        }
        return findPrimaryMatch(source, s, p, targetKey);
    }

    boolean startsWith(String source, String prefix) {
        if (source == null || prefix == null) return false;
        if (prefix.isEmpty()) return true;
        if (params.strength >= 5) {
            return UcaCollationUnits.startsWithIdentical(source, prefix, params.normalization);
        }
        byte[] targetKey = keyBuilder.buildKey(prefix);
        if (Arrays.equals(targetKey, keyBuilder.emptyKey())) {
            return true;
        }
        if (source.isEmpty()) return false;

        UcaCollationUnits p = UcaCollationUnits.extract(keyBuilder, prefix, Integer.MAX_VALUE);
        UcaCollationUnits s = UcaCollationUnits.extract(keyBuilder, source, p.count + 1);
        if (p.count == 0) {
            return findZeroL1Match(source, prefix, s, targetKey, 1) != null;
        }
        if (s.count < p.count) return false;
        if (s.count > p.count && s.rawEnd[p.count - 1] > s.rawStart[p.count]) {
            return false;
        }

        if (params.numeric && (p.isNumeric[0] || p.isNumeric[p.count - 1])) {
            return matchNumericAt(source, s, 0, p, targetKey, true, false) != null;
        }
        for (int j = 0; j < p.count - 1; j++) {
            if (!unitsMatchInterior(s, j, p, j)) return false;
        }
        if (!lastUnitCompatible(s, p.count - 1, p, p.count - 1)) return false;
        int start = resolveStart(source, s, 0, p);
        if (start != 0) return false;
        int end = resolveEnd(source, s, p.count - 1, p);
        return end >= 0 && matchesTarget(source, 0, end, targetKey);
    }

    boolean endsWith(String source, String suffix) {
        if (source == null || suffix == null) return false;
        if (suffix.isEmpty()) return true;
        if (params.strength >= 5) {
            return UcaCollationUnits.endsWithIdentical(source, suffix, params.normalization);
        }
        byte[] targetKey = keyBuilder.buildKey(suffix);
        if (Arrays.equals(targetKey, keyBuilder.emptyKey())) {
            return true;
        }
        if (source.isEmpty()) return false;

        UcaCollationUnits p = UcaCollationUnits.extract(keyBuilder, suffix, Integer.MAX_VALUE);
        UcaCollationUnits s = UcaCollationUnits.extract(keyBuilder, source, Integer.MAX_VALUE);
        if (p.count == 0) {
            return findZeroL1Match(source, suffix, s, targetKey, 2) != null;
        }
        if (s.count < p.count) return false;
        int k = s.count - p.count;
        if (k > 0 && s.rawStart[k] < s.rawEnd[k - 1]) {
            return false;
        }

        if (params.numeric && (p.isNumeric[0] || p.isNumeric[p.count - 1])) {
            return matchNumericAt(source, s, k, p, targetKey, false, true) != null;
        }
        for (int j = 0; j < p.count - 1; j++) {
            if (!unitsMatchInterior(s, k + j, p, j)) return false;
        }
        if (!lastUnitCompatible(s, s.count - 1, p, p.count - 1)) return false;
        int start = resolveStart(source, s, k, p);
        return start >= 0 && matchesTarget(source, start, source.length(), targetKey);
    }

    // --- Core KMP primary-unit matching ---

    private Match findPrimaryMatch(String source, UcaCollationUnits s, UcaCollationUnits p, byte[] targetKey) {
        int m = p.count;
        if (m == 1) {
            for (int k = 0; k < s.count; k++) {
                if (lastUnitCompatible(s, k, p, 0) && validBoundaries(s, k, 1)) {
                    Match hit = tryResolveAndVerify(source, s, k, p, targetKey);
                    if (hit != null) return hit;
                }
            }
            return null;
        }

        int patLen = m - 1;
        int[] lps = buildInteriorLps(p, 0, patLen);
        int limit = s.count - 1;
        for (int i = 0, j = 0; i < limit; ) {
            if (unitsMatchInterior(s, i, p, j)) {
                i++;
                j++;
                if (j == patLen) {
                    int k = i - patLen;
                    if (lastUnitCompatible(s, k + m - 1, p, m - 1) && validBoundaries(s, k, m)) {
                        Match hit = tryResolveAndVerify(source, s, k, p, targetKey);
                        if (hit != null) return hit;
                    }
                    j = lps[j - 1];
                }
            } else if (j > 0) {
                j = lps[j - 1];
            } else {
                i++;
            }
        }
        return null;
    }

    // --- Numeric-boundary matching (numeric=yes when P[0] or P[m-1] is numeric) ---

    private Match findNumericBoundaryMatch(String source, UcaCollationUnits s, UcaCollationUnits p, byte[] targetKey) {
        int m = p.count;
        if (m == 1) {
            for (int k = 0; k < s.count; k++) {
                if (!s.isNumeric[k]) continue;
                Match hit = matchNumericAt(source, s, k, p, targetKey, false, false);
                if (hit != null) return hit;
            }
            return null;
        }
        if (m == 2) {
            for (int k = 0; k <= s.count - 2; k++) {
                Match hit = matchNumericAt(source, s, k, p, targetKey, false, false);
                if (hit != null) return hit;
            }
            return null;
        }
        int midLen = m - 2;
        int[] lps = buildInteriorLps(p, 1, midLen);
        int limit = s.count - 1;
        for (int i = 1, j = 0; i < limit; ) {
            if (unitsMatchInterior(s, i, p, 1 + j)) {
                i++;
                j++;
                if (j == midLen) {
                    Match hit = matchNumericAt(source, s, i - midLen - 1, p, targetKey, false, false);
                    if (hit != null) return hit;
                    j = lps[j - 1];
                }
            } else if (j > 0) {
                j = lps[j - 1];
            } else {
                i++;
            }
        }
        return null;
    }

    private Match matchNumericAt(
            String source, UcaCollationUnits s, int k, UcaCollationUnits p,
            byte[] targetKey, boolean anchorStart, boolean anchorEnd) {
        int m = p.count;
        if (!validBoundaries(s, k, m)) return null;
        if (m == 1) {
            if (!s.isNumeric[k]) return null;
            int rStart = s.rawStart[k];
            int rEnd = s.rawEnd[k];
            Mode mode = anchorStart ? Mode.PREFIX : (anchorEnd ? Mode.SUFFIX : Mode.ANY);
            Match sub = UcaNumericRunMatcher.findSubRun(source, rStart, rEnd, p.numSig[0], mode);
            if (sub == null) return null;
            int start = (sub.start == rStart) ? resolveStart(source, s, k, p) : sub.start;
            if (start < 0 || (sub.start != rStart
                    && ((params.strength >= 2 && p.hasLeadingL2) || (params.strength >= 4 && p.leadingL4Count > 0)))) {
                return null;
            }
            if (anchorStart && start != 0) return null;
            int end = anchorEnd ? source.length() : sub.end;
            if (!anchorEnd && end == rEnd) {
                end = resolveEnd(source, s, k, p);
                if (end < 0) return null;
            } else if (!anchorEnd && ((params.strength >= 2 && p.fullL2[0] != 0)
                    || (params.strength >= 3 && p.fullL3[0] != 0)
                    || (params.strength >= 4 && p.l4GapCount[0] > 0))) {
                Match suf = UcaNumericRunMatcher.findSubRun(source, rStart, rEnd, p.numSig[0], Mode.SUFFIX);
                if (suf == null) return null;
                start = (suf.start == rStart) ? resolveStart(source, s, k, p) : suf.start;
                if (start < 0 || (anchorStart && start != 0)) return null;
                end = resolveEnd(source, s, k, p);
                if (end < 0) return null;
            }
            return matchesTarget(source, start, end, targetKey) ? new Match(start, end) : null;
        }

        for (int j = 1; j < m - 1; j++) {
            if (!unitsMatchInterior(s, k + j, p, j)) return null;
        }
        int start;
        if (p.isNumeric[0]) {
            if (!s.isNumeric[k]) return null;
            if (params.strength >= 2 && s.fullL2[k] != p.fullL2[0]) return null;
            if (params.strength >= 3 && s.fullL3[k] != p.fullL3[0]) return null;
            if (params.strength >= 4 && (s.l4GapCount[k] != p.l4GapCount[0] || s.l4GapHash[k] != p.l4GapHash[0])) {
                return null;
            }
            Match lead = UcaNumericRunMatcher.findSubRun(source, s.rawStart[k], s.rawEnd[k], p.numSig[0], Mode.SUFFIX);
            if (lead == null) return null;
            start = (lead.start == s.rawStart[k]) ? resolveStart(source, s, k, p) : lead.start;
            if (start < 0) return null;
        } else {
            if (!unitsMatchInterior(s, k, p, 0)) return null;
            start = resolveStart(source, s, k, p);
            if (start < 0) return null;
        }
        if (anchorStart && start != 0) return null;

        int end;
        int lastIdx = k + m - 1;
        if (p.isNumeric[m - 1]) {
            if (!s.isNumeric[lastIdx]) return null;
            if (anchorEnd) {
                if (!s.numSig[lastIdx].equals(p.numSig[m - 1])) return null;
                end = source.length();
            } else {
                Match trail = UcaNumericRunMatcher.findSubRun(source, s.rawStart[lastIdx], s.rawEnd[lastIdx], p.numSig[m - 1], Mode.PREFIX);
                if (trail == null) return null;
                end = (trail.end == s.rawEnd[lastIdx]) ? resolveEnd(source, s, lastIdx, p) : trail.end;
                if (end < 0) return null;
            }
        } else {
            if (!lastUnitCompatible(s, lastIdx, p, m - 1)) return null;
            end = anchorEnd ? source.length() : resolveEnd(source, s, lastIdx, p);
            if (end < 0) return null;
        }
        return matchesTarget(source, start, end, targetKey) ? new Match(start, end) : null;
    }

    // --- Zero-L1 substring matching (shifted punct at strength=4 or combining mark at strength=2) ---

    private Match findZeroL1Match(
            String source, String substring, UcaCollationUnits s, byte[] targetKey, int mode) {
        ZeroL1Items pat = UcaCollationUnits.extractZeroL1(keyBuilder, substring, 0, substring.length());
        if (pat.count() == 0) return new Match(0, 0);

        int[] lps = buildLongLps(pat.weights(), pat.count());
        int firstGap = (mode == 2) ? s.count : 0;
        int lastGap = (mode == 1) ? 0 : s.count;

        for (int g = firstGap; g <= lastGap; g++) {
            int gapStart = (g == 0) ? 0 : s.rawEnd[g - 1];
            int gapEnd = (g == s.count) ? source.length() : s.rawStart[g];
            if (gapEnd <= gapStart) continue;

            ZeroL1Items gap = UcaCollationUnits.extractZeroL1(keyBuilder, source, gapStart, gapEnd);
            if (gap.count() < pat.count()) continue;

            if (mode == 1) {
                if (matchZeroL1Slice(gap, 0, pat)) {
                    int end = gap.rawEnd()[pat.count() - 1];
                    if (matchesTarget(source, 0, end, targetKey)) return new Match(0, end);
                }
                return null;
            }
            if (mode == 2) {
                int pos = gap.count() - pat.count();
                if (matchZeroL1Slice(gap, pos, pat)) {
                    int start = (pos == 0) ? gapStart : gap.rawEnd()[pos - 1];
                    if (matchesTarget(source, start, source.length(), targetKey)) {
                        return new Match(start, source.length());
                    }
                }
                return null;
            }
            for (int i = 0, j = 0; i < gap.count(); ) {
                if (gap.weights()[i] == pat.weights()[j]) {
                    i++;
                    j++;
                    if (j == pat.count()) {
                        int pos = i - pat.count();
                        int start = (pos == 0) ? gapStart : gap.rawEnd()[pos - 1];
                        int end = gap.rawEnd()[pos + pat.count() - 1];
                        if (matchesTarget(source, start, end, targetKey)) return new Match(start, end);
                        j = lps[j - 1];
                    }
                } else if (j > 0) j = lps[j - 1];
                else i++;
            }
        }
        return null;
    }

    private static boolean matchZeroL1Slice(ZeroL1Items gap, int pos, ZeroL1Items pat) {
        for (int i = 0; i < pat.count(); i++) {
            if (gap.weights()[pos + i] != pat.weights()[i]) return false;
        }
        return true;
    }

    // --- Gap boundary resolution & verification ---

    private Match tryResolveAndVerify(
            String source, UcaCollationUnits s, int k, UcaCollationUnits p, byte[] targetKey) {
        int start = resolveStart(source, s, k, p);
        if (start < 0) return null;
        int end = resolveEnd(source, s, k + p.count - 1, p);
        if (end < 0) return null;
        return matchesTarget(source, start, end, targetKey) ? new Match(start, end) : null;
    }

    private int resolveStart(String source, UcaCollationUnits s, int k, UcaCollationUnits p) {
        int minStart = (k == 0) ? 0 : s.rawEnd[k - 1];
        int tightStart = s.rawStart[k];
        if (params.strength == 1 && !params.caseLevel) return minStart;
        boolean needL2 = (params.strength >= 2 || params.caseLevel) && p.hasLeadingL2;
        int needL4 = (params.strength >= 4) ? p.leadingL4Count : 0;
        if (minStart == tightStart) return (needL2 || needL4 > 0) ? -1 : tightStart;

        ZeroL1Items gap = UcaCollationUnits.extractZeroL1(keyBuilder, source, minStart, tightStart);
        if (!needL2 && needL4 == 0) {
            return (gap.count() == 0) ? minStart : gap.rawEnd()[gap.count() - 1];
        }
        int patLeadCount = (p.rawStart[0] > 0)
                ? UcaCollationUnits.extractZeroL1(keyBuilder, p.raw, 0, p.rawStart[0]).count()
                : 0;
        if (gap.count() < patLeadCount) return -1;
        int pos = gap.count() - patLeadCount;
        return (pos == 0) ? minStart : gap.rawEnd()[pos - 1];
    }

    private int resolveEnd(String source, UcaCollationUnits s, int lastSourceIdx, UcaCollationUnits p) {
        int tightEnd = s.rawEnd[lastSourceIdx];
        int maxEnd = (lastSourceIdx + 1 == s.count) ? source.length() : s.rawStart[lastSourceIdx + 1];
        int targetL2 = p.fullL2[p.count - 1];
        int targetL3 = p.fullL3[p.count - 1];
        int targetL4 = (params.strength >= 4) ? p.l4GapCount[p.count - 1] : 0;

        int curL2 = s.baseL2[lastSourceIdx];
        int curL3 = s.baseL3[lastSourceIdx];
        int curL4 = 0;
        if (endSatisfied(curL2, curL3, curL4, targetL2, targetL3, targetL4)) return tightEnd;
        if (tightEnd == maxEnd) return -1;

        ZeroL1Items gap = UcaCollationUnits.extractZeroL1(keyBuilder, source, tightEnd, maxEnd);
        for (int i = 0; i < gap.count(); i++) {
            long w = gap.weights()[i];
            if ((w & UcaCollationUnits.ZERO_L1_L4_TAG) != 0) {
                curL4++;
                if (curL4 > targetL4) return -1;
            } else {
                int sec = (int) (w >>> 32);
                int tert = (int) w;
                if (sec != 0) {
                    curL2 = (int) Math.min((long) curL2 * 257L + sec, UcaCollationKeyBuilder.MAX_BASE255_3 - 1);
                }
                if (tert != 0) curL3 = Math.min(curL3 * 64 + tert, 65024);
                if (params.strength >= 2 && curL2 > targetL2) return -1;
                if (params.strength >= 3 && curL2 == targetL2 && curL3 > targetL3) return -1;
            }
            if (endSatisfied(curL2, curL3, curL4, targetL2, targetL3, targetL4)) {
                return gap.rawEnd()[i];
            }
        }
        return -1;
    }

    private boolean endSatisfied(int curL2, int curL3, int curL4, int targetL2, int targetL3, int targetL4) {
        if (params.strength >= 2 && curL2 != targetL2) return false;
        if (params.strength >= 3 && curL3 != targetL3) return false;
        return params.strength < 4 || curL4 == targetL4;
    }

    private boolean matchesTarget(String source, int start, int end, byte[] targetKey) {
        return Arrays.equals(keyBuilder.buildKey(source.substring(start, end)), targetKey);
    }

    // --- Unit comparison & KMP prefix functions ---

    private boolean unitsMatchInterior(UcaCollationUnits a, int ai, UcaCollationUnits b, int bi) {
        if (a.l1Key[ai] != b.l1Key[bi]) return false;
        if (params.strength >= 2 && a.fullL2[ai] != b.fullL2[bi]) return false;
        if ((params.caseLevel || params.strength >= 3) && a.caseW[ai] != b.caseW[bi]) return false;
        if (params.strength >= 3 && a.fullL3[ai] != b.fullL3[bi]) return false;
        if (params.strength >= 4
                && (a.l4GapCount[ai] != b.l4GapCount[bi] || a.l4GapHash[ai] != b.l4GapHash[bi])) {
            return false;
        }
        if (params.numeric && b.isNumeric[bi]) {
            return a.isNumeric[ai] && a.numSig[ai].equals(b.numSig[bi]);
        }
        return true;
    }

    private boolean lastUnitCompatible(UcaCollationUnits s, int si, UcaCollationUnits p, int pi) {
        if (s.l1Key[si] != p.l1Key[pi]) return false;
        if ((params.caseLevel || params.strength >= 3) && s.caseW[si] != p.caseW[pi]) return false;
        if (params.strength >= 2) {
            int targetL2 = p.fullL2[pi];
            if (targetL2 < s.baseL2[si] || targetL2 > s.fullL2[si]) return false;
        }
        if (params.strength >= 3) {
            int targetL3 = p.fullL3[pi];
            if (targetL3 < s.baseL3[si] || targetL3 > s.fullL3[si]) return false;
        }
        if (params.strength >= 4 && s.l4GapCount[si] < p.l4GapCount[pi]) return false;
        if (params.numeric && p.isNumeric[pi]) {
            return s.isNumeric[si] && s.numSig[si].equals(p.numSig[pi]);
        }
        return true;
    }

    private static boolean validBoundaries(UcaCollationUnits s, int k, int m) {
        if (k > 0 && s.rawStart[k] < s.rawEnd[k - 1]) return false;
        return k + m == s.count || s.rawEnd[k + m - 1] <= s.rawStart[k + m];
    }

    private int[] buildInteriorLps(UcaCollationUnits p, int offset, int len) {
        int[] lps = new int[len];
        for (int i = 1, cur = 0; i < len; ) {
            if (unitsMatchInterior(p, offset + i, p, offset + cur)) lps[i++] = ++cur;
            else if (cur > 0) cur = lps[cur - 1];
            else lps[i++] = 0;
        }
        return lps;
    }

    private static int[] buildLongLps(long[] pat, int len) {
        int[] lps = new int[len];
        for (int i = 1, cur = 0; i < len; ) {
            if (pat[i] == pat[cur]) lps[i++] = ++cur;
            else if (cur > 0) cur = lps[cur - 1];
            else lps[i++] = 0;
        }
        return lps;
    }
}

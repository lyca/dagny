// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.collation.UcaCollationParams.Alternate;
import de.lyca.dagny.runtime.collation.UcaSubstringMatcher.Match;

import java.lang.Character.UnicodeScript;
import java.text.CollationElementIterator;
import java.text.Normalizer;
import java.util.Arrays;

/**
 * Struct-of-Arrays (SoA) decomposition of a string into UCA primary collation units,
 * zero-L1 gap items, and NFD-to-raw character offset mappings in a single linear pass.
 */
final class UcaCollationUnits {
    static final long NUMERIC_TAG = 1L << 63;
    static final long ZERO_L1_L4_TAG = 1L << 63;

    final String raw;
    final int count;
    final long[] l1Key;
    final int[] baseL2;
    final int[] fullL2;
    final int[] caseW;
    final int[] baseL3;
    final int[] fullL3;
    final int[] l4GapHash;
    final int[] l4GapCount;
    final int[] rawStart;
    final int[] rawEnd;
    final boolean[] isNumeric;
    final String[] numSig;
    final boolean hasLeadingL2;
    final int leadingL4Count;

    private UcaCollationUnits(
            String raw, int count,
            long[] l1Key, int[] baseL2, int[] fullL2, int[] caseW, int[] baseL3, int[] fullL3,
            int[] l4GapHash, int[] l4GapCount, int[] rawStart, int[] rawEnd,
            boolean[] isNumeric, String[] numSig,
            boolean hasLeadingL2, int leadingL4Count) {
        this.raw = raw;
        this.count = count;
        this.l1Key = l1Key;
        this.baseL2 = baseL2;
        this.fullL2 = fullL2;
        this.caseW = caseW;
        this.baseL3 = baseL3;
        this.fullL3 = fullL3;
        this.l4GapHash = l4GapHash;
        this.l4GapCount = l4GapCount;
        this.rawStart = rawStart;
        this.rawEnd = rawEnd;
        this.isNumeric = isNumeric;
        this.numSig = numSig;
        this.hasLeadingL2 = hasLeadingL2;
        this.leadingL4Count = leadingL4Count;
    }

    record ZeroL1Items(long[] weights, int[] rawStart, int[] rawEnd, int count) {}

    record NormalizedText(String text, int[] nfdToRawStart, int[] nfdToRawEnd) {
        int mapStart(int nfdIdx) {
            return nfdToRawStart == null ? nfdIdx : nfdToRawStart[nfdIdx];
        }

        int mapEnd(int nfdEnd) {
            if (nfdToRawEnd == null) return nfdEnd;
            return (nfdEnd <= 0) ? 0 : nfdToRawEnd[nfdEnd - 1];
        }

        boolean isRawBoundary(int nfdIdx) {
            if (nfdToRawStart == null || nfdIdx == 0 || nfdIdx == text.length()) return true;
            return nfdToRawStart[nfdIdx] != nfdToRawStart[nfdIdx - 1];
        }
    }

    static UcaCollationUnits extract(UcaCollationKeyBuilder keyBuilder, String raw, int maxUnits) {
        UcaCollationParams params = keyBuilder.params;
        NormalizedText nt = normalizeWithMap(raw, params.normalization);
        String text = nt.text;
        int len = text.length();
        int cap = Math.max(8, Math.min(len, maxUnits == Integer.MAX_VALUE ? len : maxUnits + 2));
        Builder buf = new Builder(cap, params.numeric);

        boolean hasLeadingL2 = false;
        int leadingL4Count = 0;

        int i = 0;
        outer:
        while (i < len) {
            int cp = text.codePointAt(i);
            int varGroup = UcaCollationKeyBuilder.variableGroup(cp);
            if (varGroup >= 0) {
                int step = Character.charCount(cp);
                boolean isVariable = varGroup <= params.maxVariableRank;
                if (isVariable && params.alternate == Alternate.SHIFTED) {
                    if (params.strength >= 4) {
                        int w4 = shiftedL4Weight(keyBuilder, cp, varGroup);
                        if (buf.count == 0) {
                            leadingL4Count++;
                        } else {
                            int last = buf.count - 1;
                            buf.l4GapCount[last]++;
                            buf.l4GapHash[last] = buf.l4GapHash[last] * 31 + w4;
                        }
                    }
                } else if (!(isVariable && params.alternate == Alternate.BLANKED)) {
                    if (buf.count >= maxUnits) break;
                    CollationElementIterator it = keyBuilder.forwardCollator.getCollationElementIterator(Character.toString(cp));
                    int ce = it.next();
                    int p = (ce != CollationElementIterator.NULLORDER) ? CollationElementIterator.primaryOrder(ce) : 0;
                    int sec = (ce != CollationElementIterator.NULLORDER) ? CollationElementIterator.secondaryOrder(ce) : 0;
                    int tert = (ce != CollationElementIterator.NULLORDER) ? CollationElementIterator.tertiaryOrder(ce) : 0;
                    int subPrimary = (p != 0) ? (0x110000 + p) : cp;
                    int rank = params.effectiveGroupRank(varGroup);
                    buf.add(((long) rank << 32) | (subPrimary & 0xFFFFFFFFL), sec, keyBuilder.caseWeight(false), tert,
                            nt.mapStart(i), nt.mapEnd(i + step), false, null);
                }
                i += step;
            } else if (params.numeric && Character.isDigit(cp)) {
                if (buf.count >= maxUnits) break;
                int end = i + Character.charCount(cp);
                while (end < len && Character.isDigit(text.codePointAt(end))) {
                    end += Character.charCount(text.codePointAt(end));
                }
                String sigStr = extractSignificantDigits(text, i, end);
                buf.add(NUMERIC_TAG | (sigStr.hashCode() & 0x7FFFFFFFL), 0, keyBuilder.caseWeight(false), 0,
                        nt.mapStart(i), nt.mapEnd(end), true, sigStr);
                i = end;
            } else {
                UnicodeScript runScript = UcaCollationKeyBuilder.effectiveRunScript(cp);
                int end = i + Character.charCount(cp);
                while (end < len) {
                    int nextCp = text.codePointAt(end);
                    if (UcaCollationKeyBuilder.variableGroup(nextCp) >= 0) break;
                    if (params.numeric && Character.isDigit(nextCp)) break;
                    UnicodeScript nextScript = UcaCollationKeyBuilder.effectiveRunScript(nextCp);
                    if (nextScript != UnicodeScript.INHERITED && nextScript != runScript) break;
                    end += Character.charCount(nextCp);
                }
                String run = text.substring(i, end);
                CollationElementIterator it = keyBuilder.forwardCollator.getCollationElementIterator(run);
                int lastStart = 0;
                int lastEnd = 0;
                while (true) {
                    int before = it.getOffset();
                    int ce = it.next();
                    if (ce == CollationElementIterator.NULLORDER) break;
                    int after = it.getOffset();
                    int cs = (after > before) ? before : lastStart;
                    int ceEnd = (after > before) ? after : lastEnd;
                    if (after > before) {
                        lastStart = before;
                        lastEnd = after;
                    }
                    int p = CollationElementIterator.primaryOrder(ce);
                    int sec = CollationElementIterator.secondaryOrder(ce);
                    int tert = CollationElementIterator.tertiaryOrder(ce);
                    if (p == 0 && sec == 0 && tert == 0) continue;

                    if (p != 0) {
                        if (buf.count >= maxUnits) break outer;
                        int rcp = (cs < run.length()) ? run.codePointAt(cs) : 0;
                        int groupId = Character.isDigit(rcp)
                                ? UcaCollationParams.GROUP_DIGIT
                                : UcaCollationParams.scriptGroup(UnicodeScript.of(rcp));
                        int rank = params.effectiveGroupRank(groupId);
                        boolean upper = Character.isUpperCase(rcp) || Character.isTitleCase(rcp);
                        buf.add(((long) rank << 32) | (p & 0xFFFFFFFFL), sec, keyBuilder.caseWeight(upper), tert,
                                nt.mapStart(i + cs), nt.mapEnd(i + ceEnd), false, null);
                    } else if (buf.count == 0) {
                        hasLeadingL2 = true;
                    } else {
                        int last = buf.count - 1;
                        buf.combineMark(last, sec, tert, nt.mapEnd(i + ceEnd) <= buf.rawEnd[last]);
                    }
                }
                i = end;
            }
        }
        return buf.build(raw, hasLeadingL2, leadingL4Count);
    }

    static ZeroL1Items extractZeroL1(UcaCollationKeyBuilder keyBuilder, String raw, int from, int to) {
        UcaCollationParams params = keyBuilder.params;
        NormalizedText nt = normalizeWithMap(raw.substring(from, to), params.normalization);
        String text = nt.text;
        int len = text.length();
        long[] weights = new long[Math.max(4, len)];
        int[] rStarts = new int[Math.max(4, len)];
        int[] rEnds = new int[Math.max(4, len)];
        int count = 0;

        for (int i = 0; i < len; ) {
            int cp = text.codePointAt(i);
            int step = Character.charCount(cp);
            int varGroup = UcaCollationKeyBuilder.variableGroup(cp);
            if (varGroup >= 0) {
                if (varGroup <= params.maxVariableRank && params.alternate == Alternate.SHIFTED
                        && params.strength >= 4) {
                    int w4 = shiftedL4Weight(keyBuilder, cp, varGroup);
                    if (count == weights.length) {
                        weights = Arrays.copyOf(weights, weights.length * 2);
                        rStarts = Arrays.copyOf(rStarts, rStarts.length * 2);
                        rEnds = Arrays.copyOf(rEnds, rEnds.length * 2);
                    }
                    weights[count] = ZERO_L1_L4_TAG | (w4 & 0xFFFFFFFFL);
                    rStarts[count] = from + nt.mapStart(i);
                    rEnds[count] = from + nt.mapEnd(i + step);
                    count++;
                }
                i += step;
            } else {
                int end = i + step;
                while (end < len && UcaCollationKeyBuilder.variableGroup(text.codePointAt(end)) < 0) {
                    end += Character.charCount(text.codePointAt(end));
                }
                String run = text.substring(i, end);
                CollationElementIterator it = keyBuilder.forwardCollator.getCollationElementIterator(run);
                int lastStart = 0;
                int lastEnd = 0;
                while (true) {
                    int before = it.getOffset();
                    int ce = it.next();
                    if (ce == CollationElementIterator.NULLORDER) break;
                    int after = it.getOffset();
                    int cs = (after > before) ? before : lastStart;
                    int ceEnd = (after > before) ? after : lastEnd;
                    if (after > before) {
                        lastStart = before;
                        lastEnd = after;
                    }
                    int sec = CollationElementIterator.secondaryOrder(ce);
                    int tert = CollationElementIterator.tertiaryOrder(ce);
                    if (sec == 0 && tert == 0) continue;
                    boolean significant = (params.strength >= 2 && sec != 0)
                            || (params.strength >= 3 && tert != 0)
                            || params.caseLevel;
                    if (significant) {
                        if (count == weights.length) {
                            weights = Arrays.copyOf(weights, weights.length * 2);
                            rStarts = Arrays.copyOf(rStarts, rStarts.length * 2);
                            rEnds = Arrays.copyOf(rEnds, rEnds.length * 2);
                        }
                        long w = (params.strength >= 3)
                                ? (((long) sec << 32) | (tert & 0xFFFFFFFFL))
                                : (params.strength >= 2 ? ((long) sec << 32) : 1L);
                        weights[count] = w;
                        rStarts[count] = from + nt.mapStart(i + cs);
                        rEnds[count] = from + nt.mapEnd(i + ceEnd);
                        count++;
                    }
                }
                i = end;
            }
        }
        return new ZeroL1Items(weights, rStarts, rEnds, count);
    }

    static Match findIdenticalMatch(String source, String substring, boolean normalization) {
        if (source.isEmpty()) return null;
        if (!normalization) {
            int idx = source.indexOf(substring);
            return idx >= 0 ? new Match(idx, idx + substring.length()) : null;
        }
        NormalizedText src = normalizeWithMap(source, true);
        String targetNfd = Normalizer.normalize(substring, Normalizer.Form.NFD);
        if (targetNfd.isEmpty()) return new Match(0, 0);
        if (src.nfdToRawStart == null) {
            int idx = source.indexOf(targetNfd);
            return idx >= 0 ? new Match(idx, idx + targetNfd.length()) : null;
        }
        for (int from = 0; from <= src.text.length() - targetNfd.length(); ) {
            int idx = src.text.indexOf(targetNfd, from);
            if (idx < 0) return null;
            int endIdx = idx + targetNfd.length();
            if (src.isRawBoundary(idx) && src.isRawBoundary(endIdx)) {
                int rawStart = src.mapStart(idx);
                int rawEnd = src.mapEnd(endIdx);
                if (Normalizer.normalize(source.substring(rawStart, rawEnd), Normalizer.Form.NFD).equals(targetNfd)) {
                    return new Match(rawStart, rawEnd);
                }
            }
            from = idx + 1;
        }
        return null;
    }

    static boolean startsWithIdentical(String source, String prefix, boolean normalization) {
        if (source.isEmpty()) return false;
        if (!normalization) return source.startsWith(prefix);
        NormalizedText src = normalizeWithMap(source, true);
        String targetNfd = Normalizer.normalize(prefix, Normalizer.Form.NFD);
        if (targetNfd.isEmpty()) return true;
        if (!src.text.startsWith(targetNfd)) return false;
        if (src.nfdToRawStart == null) return true;
        int endIdx = targetNfd.length();
        return src.isRawBoundary(endIdx)
                && Normalizer.normalize(source.substring(0, src.mapEnd(endIdx)), Normalizer.Form.NFD).equals(targetNfd);
    }

    static boolean endsWithIdentical(String source, String suffix, boolean normalization) {
        if (source.isEmpty()) return false;
        if (!normalization) return source.endsWith(suffix);
        NormalizedText src = normalizeWithMap(source, true);
        String targetNfd = Normalizer.normalize(suffix, Normalizer.Form.NFD);
        if (targetNfd.isEmpty()) return true;
        if (!src.text.endsWith(targetNfd)) return false;
        if (src.nfdToRawStart == null) return true;
        int startIdx = src.text.length() - targetNfd.length();
        return src.isRawBoundary(startIdx)
                && Normalizer.normalize(source.substring(src.mapStart(startIdx)), Normalizer.Form.NFD).equals(targetNfd);
    }

    static NormalizedText normalizeWithMap(String raw, boolean normalize) {
        if (!normalize) return new NormalizedText(raw, null, null);
        String nfd = Normalizer.normalize(raw, Normalizer.Form.NFD);
        if (nfd.equals(raw)) return new NormalizedText(raw, null, null);

        int nfdLen = nfd.length();
        int rawLen = raw.length();
        int[] starts = new int[nfdLen + 1];
        int[] ends = new int[nfdLen + 1];
        int r = 0;
        int n = 0;
        while (r < rawLen) {
            int rStart = r;
            int cp = raw.codePointAt(r);
            int firstStep = Character.charCount(cp);
            r += firstStep;
            while (r < rawLen && isCombiningMark(raw.codePointAt(r))) {
                r += Character.charCount(raw.codePointAt(r));
            }
            String chunk = raw.substring(rStart, r);
            String chunkNfd = Normalizer.normalize(chunk, Normalizer.Form.NFD);
            int cLen = chunkNfd.length();
            if (n + cLen > nfdLen) {
                Arrays.fill(starts, 0, nfdLen, 0);
                Arrays.fill(ends, 0, nfdLen, rawLen);
                starts[nfdLen] = rawLen;
                ends[nfdLen] = rawLen;
                return new NormalizedText(nfd, starts, ends);
            }
            if (chunkNfd.equals(chunk)) {
                for (int k = 0; k < cLen; k++, n++) {
                    starts[n] = rStart + k;
                    ends[n] = rStart + k + 1;
                }
            } else {
                String firstStr = raw.substring(rStart, rStart + firstStep);
                if (firstStep < chunk.length() && Normalizer.normalize(firstStr, Normalizer.Form.NFD).equals(firstStr)
                        && chunkNfd.startsWith(firstStr)) {
                    for (int k = 0; k < firstStep; k++, n++) {
                        starts[n] = rStart + k;
                        ends[n] = rStart + k + 1;
                    }
                    int markStart = rStart + firstStep;
                    for (int k = firstStep; k < cLen; k++, n++) {
                        starts[n] = markStart;
                        ends[n] = r;
                    }
                } else {
                    for (int k = 0; k < cLen; k++, n++) {
                        starts[n] = rStart;
                        ends[n] = r;
                    }
                }
            }
        }
        starts[nfdLen] = rawLen;
        ends[nfdLen] = rawLen;
        return new NormalizedText(nfd, starts, ends);
    }

    private static String extractSignificantDigits(String text, int start, int end) {
        StringBuilder sig = new StringBuilder(end - start);
        boolean seenNonZero = false;
        for (int idx = start; idx < end; ) {
            int dcp = text.codePointAt(idx);
            int d = Character.digit(dcp, 10);
            if (d > 0 || seenNonZero) {
                seenNonZero = true;
                sig.append((char) ('0' + d));
            }
            idx += Character.charCount(dcp);
        }
        return sig.toString();
    }

    private static int shiftedL4Weight(UcaCollationKeyBuilder keyBuilder, int cp, int groupId) {
        CollationElementIterator it = keyBuilder.forwardCollator.getCollationElementIterator(Character.toString(cp));
        int ce = it.next();
        int p = (ce != CollationElementIterator.NULLORDER) ? CollationElementIterator.primaryOrder(ce) : 0;
        int subPrimary = (p != 0) ? (0x110000 + p) : cp;
        return (groupId << 21) | subPrimary;
    }

    private static boolean isCombiningMark(int cp) {
        int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static final class Builder {
        long[] l1Key;
        int[] baseL2;
        int[] fullL2;
        int[] caseW;
        int[] baseL3;
        int[] fullL3;
        int[] l4GapHash;
        int[] l4GapCount;
        int[] rawStart;
        int[] rawEnd;
        boolean[] isNumeric;
        String[] numSig;
        int count;

        Builder(int cap, boolean numeric) {
            this.l1Key = new long[cap];
            this.baseL2 = new int[cap];
            this.fullL2 = new int[cap];
            this.caseW = new int[cap];
            this.baseL3 = new int[cap];
            this.fullL3 = new int[cap];
            this.l4GapHash = new int[cap];
            this.l4GapCount = new int[cap];
            this.rawStart = new int[cap];
            this.rawEnd = new int[cap];
            this.isNumeric = numeric ? new boolean[cap] : null;
            this.numSig = numeric ? new String[cap] : null;
        }

        void add(long key, int sec, int cw, int tert, int rStart, int rEnd, boolean numeric, String sig) {
            if (count == l1Key.length) grow();
            l1Key[count] = key;
            baseL2[count] = sec;
            fullL2[count] = sec;
            caseW[count] = cw;
            baseL3[count] = tert;
            fullL3[count] = tert;
            rawStart[count] = rStart;
            rawEnd[count] = rEnd;
            if (isNumeric != null) {
                isNumeric[count] = numeric;
                numSig[count] = sig;
            }
            count++;
        }

        void combineMark(int idx, int sec, int tert, boolean sameRawCluster) {
            if (sec != 0) {
                fullL2[idx] = (int) Math.min((long) fullL2[idx] * 257L + sec,
                        UcaCollationKeyBuilder.MAX_BASE255_3 - 1);
            }
            if (tert != 0) {
                fullL3[idx] = Math.min(fullL3[idx] * 64 + tert, 65024);
            }
            if (sameRawCluster) {
                if (sec != 0) {
                    baseL2[idx] = (int) Math.min((long) baseL2[idx] * 257L + sec,
                            UcaCollationKeyBuilder.MAX_BASE255_3 - 1);
                }
                if (tert != 0) {
                    baseL3[idx] = Math.min(baseL3[idx] * 64 + tert, 65024);
                }
            }
        }

        private void grow() {
            int newCap = l1Key.length * 2;
            l1Key = Arrays.copyOf(l1Key, newCap);
            baseL2 = Arrays.copyOf(baseL2, newCap);
            fullL2 = Arrays.copyOf(fullL2, newCap);
            caseW = Arrays.copyOf(caseW, newCap);
            baseL3 = Arrays.copyOf(baseL3, newCap);
            fullL3 = Arrays.copyOf(fullL3, newCap);
            l4GapHash = Arrays.copyOf(l4GapHash, newCap);
            l4GapCount = Arrays.copyOf(l4GapCount, newCap);
            rawStart = Arrays.copyOf(rawStart, newCap);
            rawEnd = Arrays.copyOf(rawEnd, newCap);
            if (isNumeric != null) {
                isNumeric = Arrays.copyOf(isNumeric, newCap);
                numSig = Arrays.copyOf(numSig, newCap);
            }
        }

        UcaCollationUnits build(String raw, boolean hasLeadingL2, int leadingL4Count) {
            return new UcaCollationUnits(raw, count, l1Key, baseL2, fullL2, caseW, baseL3, fullL3,
                    l4GapHash, l4GapCount, rawStart, rawEnd, isNumeric, numSig,
                    hasLeadingL2, leadingL4Count);
        }
    }
}

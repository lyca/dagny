// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.collation.UcaSubstringMatcher.Match;

/**
 * Linear-time digit-run sub-matcher for UCA {@code numeric=yes} collations, handling
 * leading-zero equivalence and prefix/suffix/interior digit-run boundaries.
 */
final class UcaNumericRunMatcher {
    enum Mode { ANY, PREFIX, SUFFIX }

    private UcaNumericRunMatcher() {}

    static Match findSubRun(String raw, int rStart, int rEnd, String targetSig, Mode mode) {
        int maxDigits = rEnd - rStart;
        char[] digits = new char[maxDigits];
        int[] offsets = new int[maxDigits + 1];
        int n = 0;
        for (int idx = rStart; idx < rEnd; ) {
            int cp = raw.codePointAt(idx);
            offsets[n] = idx;
            digits[n++] = (char) ('0' + Math.max(0, Character.digit(cp, 10)));
            idx += Character.charCount(cp);
        }
        offsets[n] = rEnd;
        int tLen = targetSig.length();

        if (mode == Mode.PREFIX) {
            if (tLen == 0) return digits[0] == '0' ? new Match(offsets[0], offsets[1]) : null;
            int sigStart = 0;
            while (sigStart < n && digits[sigStart] == '0') sigStart++;
            if (n - sigStart < tLen) return null;
            for (int i = 0; i < tLen; i++) {
                if (digits[sigStart + i] != targetSig.charAt(i)) return null;
            }
            return new Match(offsets[0], offsets[sigStart + tLen]);
        }
        if (mode == Mode.SUFFIX) {
            if (tLen == 0) {
                if (digits[n - 1] != '0') return null;
                int sIdx = n - 1;
                while (sIdx > 0 && digits[sIdx - 1] == '0') sIdx--;
                return new Match(offsets[sIdx], offsets[n]);
            }
            if (n < tLen) return null;
            int pos = n - tLen;
            for (int i = 0; i < tLen; i++) {
                if (digits[pos + i] != targetSig.charAt(i)) return null;
            }
            int sIdx = pos;
            while (sIdx > 0 && digits[sIdx - 1] == '0') sIdx--;
            return new Match(offsets[sIdx], offsets[n]);
        }
        if (tLen == 0) {
            for (int i = 0; i < n; i++) {
                if (digits[i] == '0') return new Match(offsets[i], offsets[i + 1]);
            }
            return null;
        }
        int pos = kmpCharSearch(digits, n, targetSig);
        if (pos < 0) return null;
        int sIdx = pos;
        while (sIdx > 0 && digits[sIdx - 1] == '0') sIdx--;
        return new Match(offsets[sIdx], offsets[pos + tLen]);
    }

    private static int kmpCharSearch(char[] text, int n, String pat) {
        int m = pat.length();
        if (m > n) return -1;
        int[] lps = new int[m];
        for (int i = 1, len = 0; i < m; ) {
            if (pat.charAt(i) == pat.charAt(len)) lps[i++] = ++len;
            else if (len > 0) len = lps[len - 1];
            else lps[i++] = 0;
        }
        for (int i = 0, j = 0; i < n; ) {
            if (text[i] == pat.charAt(j)) {
                i++;
                j++;
                if (j == m) return i - m;
            } else if (j > 0) j = lps[j - 1];
            else i++;
        }
        return -1;
    }
}

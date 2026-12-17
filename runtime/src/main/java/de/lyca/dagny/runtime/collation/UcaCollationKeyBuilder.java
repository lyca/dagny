// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.collation.UcaCollationParams.Alternate;
import de.lyca.dagny.runtime.collation.UcaCollationParams.CaseFirst;

import java.lang.Character.UnicodeScript;
import java.text.CollationElementIterator;
import java.text.Collator;
import java.text.Normalizer;
import java.text.RuleBasedCollator;
import java.util.Arrays;
import java.util.Locale;

/**
 * Builds deterministic unsigned-byte collation sort keys implementing UCA parameters
 * (strength 1..5, variable weighting/maxVariable, backwards L2, caseLevel, caseFirst,
 * numeric sorting, and script/group reordering).
 */
final class UcaCollationKeyBuilder {
    static final int L4_NON_VARIABLE_SENTINEL = 0xF00000;
    static final int MAX_BASE255_3 = 255 * 255 * 255;

    final UcaCollationParams params;
    final RuleBasedCollator forwardCollator;
    private final boolean needL2;
    private final boolean needCases;
    private final boolean needL3;
    private final boolean needL4;
    private final byte[] emptyKey;
    private final int[] asciiVarCe = new int[128];

    UcaCollationKeyBuilder(UcaCollationParams params) {
        this.params = params;
        this.needL2 = params.strength >= 2;
        this.needCases = params.caseLevel || params.strength >= 3;
        this.needL3 = params.strength >= 3;
        this.needL4 = params.strength >= 4;
        this.forwardCollator = createForwardCollator(params.locale);
        for (int cp = 0; cp < 128; cp++) {
            if (variableGroup(cp) >= 0) {
                CollationElementIterator it = forwardCollator.getCollationElementIterator(Character.toString(cp));
                int ce = it.next();
                asciiVarCe[cp] = (ce != CollationElementIterator.NULLORDER) ? ce : 0;
            }
        }
        this.emptyKey = buildKey("");
    }

    int variableCe(int cp) {
        if (cp >= 0 && cp < 128) {
            return asciiVarCe[cp];
        }
        CollationElementIterator it = forwardCollator.getCollationElementIterator(Character.toString(cp));
        int ce = it.next();
        return (ce != CollationElementIterator.NULLORDER) ? ce : 0;
    }

    int shiftedL4Weight(int cp, int groupId) {
        int ce = variableCe(cp);
        int p = (ce != 0) ? CollationElementIterator.primaryOrder(ce) : 0;
        int subPrimary = (p != 0) ? (0x110000 + p) : cp;
        return (groupId << 21) | subPrimary;
    }

    byte[] emptyKey() {
        return emptyKey;
    }

    private static RuleBasedCollator createForwardCollator(Locale locale) {
        Collator base = Collator.getInstance(locale);
        if (base instanceof RuleBasedCollator rbc) {
            String rules = rbc.getRules();
            if (rules.endsWith("@")) {
                try {
                    rbc = new RuleBasedCollator(rules.substring(0, rules.length() - 1));
                } catch (Exception ignored) {
                    // keep base collator if rule trimming fails
                }
            }
            rbc.setDecomposition(Collator.NO_DECOMPOSITION);
            return rbc;
        }
        RuleBasedCollator fallback = (RuleBasedCollator) Collator.getInstance(Locale.ROOT);
        fallback.setDecomposition(Collator.NO_DECOMPOSITION);
        return fallback;
    }

    byte[] buildKey(String raw) {
        if (raw == null) return new byte[0];
        String text = params.normalization ? normalizeNfdIfNeeded(raw) : raw;

        int len = text.length();
        ByteList l1 = new ByteList(len * 5 + 8);
        IntList l2 = needL2 ? new IntList(len + 4) : null;
        IntList cases = needCases ? new IntList(len + 4) : null;
        IntList l3 = needL3 ? new IntList(len + 4) : null;
        IntList l4 = needL4 ? new IntList(len + 4) : null;

        int i = 0;
        while (i < len) {
            int cp = text.codePointAt(i);
            int varGroup = variableGroup(cp);
            if (varGroup >= 0) {
                i += Character.charCount(cp);
                processVariableChar(cp, varGroup, l1, l2, cases, l3, l4);
            } else if (params.numeric && Character.isDigit(cp)) {
                int end = i + Character.charCount(cp);
                while (end < len) {
                    int nextCp = text.codePointAt(end);
                    if (!Character.isDigit(nextCp)) break;
                    end += Character.charCount(nextCp);
                }
                processNumericRun(text, i, end, l1, l2, cases, l3, l4);
                i = end;
            } else {
                UnicodeScript runScript = effectiveRunScript(cp);
                int end = i + Character.charCount(cp);
                while (end < len) {
                    int nextCp = text.codePointAt(end);
                    if (variableGroup(nextCp) >= 0) break;
                    if (params.numeric && Character.isDigit(nextCp)) break;
                    UnicodeScript nextScript = effectiveRunScript(nextCp);
                    if (nextScript != UnicodeScript.INHERITED && nextScript != runScript) {
                        break;
                    }
                    end += Character.charCount(nextCp);
                }
                String run = (i == 0 && end == len) ? text : text.substring(i, end);
                processCollatorRun(run, l1, l2, cases, l3, l4);
                i = end;
            }
        }

        if (params.strength == 1 && !params.caseLevel) {
            return l1.toByteArray();
        }

        int exactSize = l1.size();
        if (needL2) {
            exactSize += 1 + l2.size() * 3;
        }
        if (params.caseLevel) {
            exactSize += 1 + cases.size();
        }
        if (needL3) {
            exactSize += 1 + l3.size() * 3;
        }
        if (needL4) {
            exactSize += 1 + l4.size() * 3;
        }
        if (params.strength >= 5) {
            exactSize += 1 + text.codePointCount(0, len) * 3;
        }

        byte[] out = new byte[exactSize];
        l1.copyTo(out, 0);
        int pos = l1.size();

        if (needL2) {
            out[pos++] = 0;
            if (params.backwards) {
                for (int idx = l2.size() - 1; idx >= 0; idx--) {
                    pos = writeBase255_3(out, pos, l2.get(idx));
                }
            } else {
                for (int idx = 0; idx < l2.size(); idx++) {
                    pos = writeBase255_3(out, pos, l2.get(idx));
                }
            }
        }

        if (params.caseLevel) {
            out[pos++] = 0;
            for (int idx = 0; idx < cases.size(); idx++) {
                out[pos++] = (byte) (cases.get(idx) + 1);
            }
        }

        if (needL3) {
            out[pos++] = 0;
            for (int idx = 0; idx < l3.size(); idx++) {
                out[pos++] = (byte) (cases.get(idx) + 1);
                pos = writeBase255_2(out, pos, l3.get(idx));
            }
        }

        if (needL4) {
            out[pos++] = 0;
            for (int idx = 0; idx < l4.size(); idx++) {
                pos = writeBase255_3(out, pos, l4.get(idx));
            }
        }

        if (params.strength >= 5) {
            out[pos++] = 0;
            for (int idx = 0; idx < len; ) {
                int cp = text.codePointAt(idx);
                pos = writeBase255_3(out, pos, cp);
                idx += Character.charCount(cp);
            }
        }

        return out;
    }

    private static String normalizeNfdIfNeeded(String raw) {
        if (isAscii(raw) || Normalizer.isNormalized(raw, Normalizer.Form.NFD)) {
            return raw;
        }
        return Normalizer.normalize(raw, Normalizer.Form.NFD);
    }

    private static boolean isAscii(String s) {
        int len = s.length();
        for (int i = 0; i < len; i++) {
            if (s.charAt(i) >= 0x80) {
                return false;
            }
        }
        return true;
    }

    private void processVariableChar(
            int cp, int groupId,
            ByteList l1, IntList l2, IntList cases, IntList l3, IntList l4) {
        boolean isVariable = groupId <= params.maxVariableRank;
        if (isVariable && params.alternate == Alternate.BLANKED) {
            return;
        }
        if (isVariable && params.alternate == Alternate.SHIFTED && params.strength < 4) {
            return;
        }
        int ce = variableCe(cp);
        int p = (ce != 0) ? CollationElementIterator.primaryOrder(ce) : 0;
        int sec = (ce != 0) ? CollationElementIterator.secondaryOrder(ce) : 0;
        int tert = (ce != 0) ? CollationElementIterator.tertiaryOrder(ce) : 0;
        int subPrimary = (p != 0) ? (0x110000 + p) : cp;

        if (isVariable && params.alternate == Alternate.SHIFTED) {
            if (l4 != null) {
                l4.add((groupId << 21) | subPrimary);
            }
        } else {
            int rank = params.effectiveGroupRank(groupId);
            writeBase255_2(l1, rank);
            writeBase255_3(l1, subPrimary);
            if (l2 != null) {
                l2.add(sec);
            }
            if (cases != null) {
                cases.add(caseWeight(false));
            }
            if (l3 != null) {
                l3.add(tert);
            }
            if (l4 != null) {
                l4.add(L4_NON_VARIABLE_SENTINEL);
            }
        }
    }

    private void processNumericRun(
            String text, int start, int end,
            ByteList l1, IntList l2, IntList cases, IntList l3, IntList l4) {
        StringBuilder digits = new StringBuilder(end - start);
        boolean seenNonZero = false;
        for (int idx = start; idx < end; ) {
            int cp = text.codePointAt(idx);
            int d = Character.digit(cp, 10);
            if (d > 0 || seenNonZero) {
                seenNonZero = true;
                digits.append((char) ('0' + d));
            }
            idx += Character.charCount(cp);
        }
        int rank = params.effectiveGroupRank(UcaCollationParams.GROUP_DIGIT);
        writeBase255_2(l1, rank);
        writeBase255_3(l1, digits.length());
        for (int k = 0; k < digits.length(); k++) {
            l1.write((digits.charAt(k) - '0') + 1);
        }
        if (l2 != null) {
            l2.add(0);
        }
        if (cases != null) {
            cases.add(caseWeight(false));
        }
        if (l3 != null) {
            l3.add(0);
        }
        if (l4 != null) {
            l4.add(L4_NON_VARIABLE_SENTINEL);
        }
    }

    private void processCollatorRun(
            String run,
            ByteList l1, IntList l2, IntList cases, IntList l3, IntList l4) {
        CollationElementIterator it = forwardCollator.getCollationElementIterator(run);
        int lastStart = 0;
        while (true) {
            int before = it.getOffset();
            int ce = it.next();
            if (ce == CollationElementIterator.NULLORDER) break;
            int after = it.getOffset();
            int charOff = (after > before) ? before : lastStart;
            if (after > before) {
                lastStart = before;
            }
            int p = CollationElementIterator.primaryOrder(ce);
            int sec = CollationElementIterator.secondaryOrder(ce);
            int tert = CollationElementIterator.tertiaryOrder(ce);
            if (p == 0 && sec == 0 && tert == 0) continue;

            if (p != 0) {
                int cp = (charOff < run.length()) ? run.codePointAt(charOff) : 0;
                int groupId = Character.isDigit(cp)
                        ? UcaCollationParams.GROUP_DIGIT
                        : UcaCollationParams.scriptGroup(UnicodeScript.of(cp));
                int rank = params.effectiveGroupRank(groupId);
                writeBase255_2(l1, rank);
                writeBase255_3(l1, p);
                if (l2 != null) {
                    l2.add(sec);
                }
                if (cases != null) {
                    boolean upper = Character.isUpperCase(cp) || Character.isTitleCase(cp);
                    cases.add(caseWeight(upper));
                }
                if (l3 != null) {
                    l3.add(tert);
                }
                if (l4 != null) {
                    l4.add(L4_NON_VARIABLE_SENTINEL);
                }
            } else if (l2 != null || cases != null) {
                boolean empty = (l2 != null) ? l2.size() == 0 : cases.size() == 0;
                if (empty) {
                    if (l2 != null) {
                        l2.add(sec);
                    }
                    if (cases != null) {
                        cases.add(caseWeight(false));
                    }
                    if (l3 != null) {
                        l3.add(tert);
                    }
                } else {
                    if (l2 != null && sec != 0) {
                        int lastIdx = l2.size() - 1;
                        long combined = (long) l2.get(lastIdx) * 257L + sec;
                        l2.set(lastIdx, (int) Math.min(combined, MAX_BASE255_3 - 1));
                    }
                    if (l3 != null && tert != 0) {
                        int lastIdx = l3.size() - 1;
                        int combined = l3.get(lastIdx) * 64 + tert;
                        l3.set(lastIdx, Math.min(combined, 65024));
                    }
                }
            }
        }
    }

    int caseWeight(boolean isUpper) {
        if (params.caseFirst == CaseFirst.UPPER) {
            return isUpper ? 0 : 1;
        }
        return isUpper ? 1 : 0;
    }

    static UnicodeScript effectiveRunScript(int cp) {
        UnicodeScript script = UnicodeScript.of(cp);
        if (script == UnicodeScript.INHERITED) {
            return UnicodeScript.INHERITED;
        }
        return script;
    }

    static int variableGroup(int cp) {
        if (cp == '\t' || cp == '\n' || cp == '\r' || cp == 0x0B || cp == 0x0C || cp == 0x85) {
            return UcaCollationParams.GROUP_SPACE;
        }
        int type = Character.getType(cp);
        return switch (type) {
            case Character.SPACE_SEPARATOR,
                 Character.LINE_SEPARATOR,
                 Character.PARAGRAPH_SEPARATOR -> UcaCollationParams.GROUP_SPACE;
            case Character.DASH_PUNCTUATION,
                 Character.START_PUNCTUATION,
                 Character.END_PUNCTUATION,
                 Character.CONNECTOR_PUNCTUATION,
                 Character.OTHER_PUNCTUATION,
                 Character.INITIAL_QUOTE_PUNCTUATION,
                 Character.FINAL_QUOTE_PUNCTUATION -> UcaCollationParams.GROUP_PUNCT;
            case Character.CURRENCY_SYMBOL -> UcaCollationParams.GROUP_CURRENCY;
            case Character.MATH_SYMBOL,
                 Character.MODIFIER_SYMBOL,
                 Character.OTHER_SYMBOL -> UcaCollationParams.GROUP_SYMBOL;
            default -> -1;
        };
    }

    private static int writeBase255_2(byte[] out, int pos, int v) {
        int clamped = Math.max(0, Math.min(v, 65024));
        out[pos] = (byte) ((clamped / 255) + 1);
        out[pos + 1] = (byte) ((clamped % 255) + 1);
        return pos + 2;
    }

    private static int writeBase255_3(byte[] out, int pos, int v) {
        int clamped = Math.max(0, Math.min(v, MAX_BASE255_3 - 1));
        int b2 = clamped % 255;
        clamped /= 255;
        int b1 = clamped % 255;
        int b0 = clamped / 255;
        out[pos] = (byte) (b0 + 1);
        out[pos + 1] = (byte) (b1 + 1);
        out[pos + 2] = (byte) (b2 + 1);
        return pos + 3;
    }

    private static void writeBase255_2(ByteList out, int v) {
        int clamped = Math.max(0, Math.min(v, 65024));
        out.write((clamped / 255) + 1);
        out.write((clamped % 255) + 1);
    }

    private static void writeBase255_3(ByteList out, int v) {
        int clamped = Math.max(0, Math.min(v, MAX_BASE255_3 - 1));
        int b2 = clamped % 255;
        clamped /= 255;
        int b1 = clamped % 255;
        int b0 = clamped / 255;
        out.write(b0 + 1);
        out.write(b1 + 1);
        out.write(b2 + 1);
    }

    static final class ByteList {
        private byte[] data;
        private int size;

        ByteList(int initialCapacity) {
            this.data = new byte[Math.max(8, initialCapacity)];
        }

        void write(int b) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = (byte) b;
        }

        void copyTo(byte[] dest, int offset) {
            System.arraycopy(data, 0, dest, offset, size);
        }

        int size() {
            return size;
        }

        byte[] toByteArray() {
            return Arrays.copyOf(data, size);
        }
    }

    private static final class IntList {
        private int[] data;
        private int size;

        IntList(int initialCapacity) {
            this.data = new int[Math.max(4, initialCapacity)];
        }

        void add(int v) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = v;
        }

        int size() {
            return size;
        }

        int get(int idx) {
            return data[idx];
        }

        void set(int idx, int v) {
            data[idx] = v;
        }
    }
}

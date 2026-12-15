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
    private final byte[] emptyKey;
    private final int[] asciiVarCe = new int[128];

    UcaCollationKeyBuilder(UcaCollationParams params) {
        this.params = params;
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
        String text = params.normalization ? Normalizer.normalize(raw, Normalizer.Form.NFD) : raw;

        ByteList l1 = new ByteList(text.length() * 5 + 8);
        IntList l2 = new IntList(text.length() + 4);
        IntList cases = new IntList(text.length() + 4);
        IntList l3 = new IntList(text.length() + 4);
        IntList l4 = new IntList(text.length() + 4);

        int len = text.length();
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
                processCollatorRun(text.substring(i, end), l1, l2, cases, l3, l4);
                i = end;
            }
        }

        ByteList out = new ByteList(l1.size() + text.length() * 8 + 16);
        out.writeFrom(l1);

        if (params.strength >= 2) {
            out.write(0);
            if (params.backwards) {
                for (int idx = l2.size() - 1; idx >= 0; idx--) {
                    writeBase255_3(out, l2.get(idx));
                }
            } else {
                for (int idx = 0; idx < l2.size(); idx++) {
                    writeBase255_3(out, l2.get(idx));
                }
            }
        }

        if (params.caseLevel) {
            out.write(0);
            for (int idx = 0; idx < cases.size(); idx++) {
                out.write(cases.get(idx) + 1);
            }
        }

        if (params.strength >= 3) {
            out.write(0);
            for (int idx = 0; idx < l3.size(); idx++) {
                out.write(cases.get(idx) + 1);
                writeBase255_2(out, l3.get(idx));
            }
        }

        if (params.strength >= 4) {
            out.write(0);
            for (int idx = 0; idx < l4.size(); idx++) {
                writeBase255_3(out, l4.get(idx));
            }
        }

        if (params.strength >= 5) {
            out.write(0);
            for (int idx = 0; idx < len; ) {
                int cp = text.codePointAt(idx);
                writeBase255_3(out, cp);
                idx += Character.charCount(cp);
            }
        }

        return out.toByteArray();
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
            l4.add((groupId << 21) | subPrimary);
        } else {
            int rank = params.effectiveGroupRank(groupId);
            writeBase255_2(l1, rank);
            writeBase255_3(l1, subPrimary);
            l2.add(sec);
            cases.add(caseWeight(false));
            l3.add(tert);
            l4.add(L4_NON_VARIABLE_SENTINEL);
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
        l2.add(0);
        cases.add(caseWeight(false));
        l3.add(0);
        l4.add(L4_NON_VARIABLE_SENTINEL);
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
                l2.add(sec);
                boolean upper = Character.isUpperCase(cp) || Character.isTitleCase(cp);
                cases.add(caseWeight(upper));
                l3.add(tert);
                l4.add(L4_NON_VARIABLE_SENTINEL);
            } else {
                if (l2.size() == 0) {
                    l2.add(sec);
                    cases.add(caseWeight(false));
                    l3.add(tert);
                } else {
                    if (sec != 0) {
                        int lastIdx = l2.size() - 1;
                        long combined = (long) l2.get(lastIdx) * 257L + sec;
                        l2.set(lastIdx, (int) Math.min(combined, MAX_BASE255_3 - 1));
                    }
                    if (tert != 0) {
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

        void writeBytes(byte[] src, int off, int len) {
            if (len <= 0) return;
            int required = size + len;
            if (required > data.length) {
                data = Arrays.copyOf(data, Math.max(data.length * 2, required));
            }
            System.arraycopy(src, off, data, size, len);
            size = required;
        }

        void writeFrom(ByteList other) {
            writeBytes(other.data, 0, other.size);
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

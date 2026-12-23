// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;

import java.text.Normalizer;
import java.util.BitSet;
import java.util.Locale;

/**
 * JDK-native Unicode normalization helper implementing W3C CharMod-Norm {@code FULLY-NORMALIZED}
 * semantics for {@code fn:normalize-unicode} (F&amp;O 3.1 &sect;7.4.6) and XSLT 3.0 serialization
 * ({@code normalization-form="fully-normalized"} with {@code SERE0012} validation).
 *
 * <p>A Unicode <em>composing character</em> is defined by W3C CharMod-Norm as any code point that
 * either (a) has a non-zero {@code Canonical_Combining_Class} or (b) is the second character in the
 * canonical decomposition mapping of a non-excluded composite character (including starter vowel
 * signs such as {@code U+09BE} and Hangul V/T-Jamo {@code U+1161..U+1175}, {@code U+11A8..U+11C2}).
 */
public final class UnicodeNormalizer {

    private static final int MIN_COMPOSING_CP = 0x0300;
    private static final int MAX_COMPOSING_CP = 0x1E94A;

    /**
     * Inclusive {@code [start, end]} code point ranges of all Unicode 16.0 (JDK 25) composing
     * characters: all {@code ccc != 0} code points plus all non-excluded canonical composition
     * second characters (including starter vowel signs and Hangul V/T-Jamo).
     */
    private static final int[] COMPOSING_RANGES = {
        0x0300, 0x034E, 0x0350, 0x036F, 0x0483, 0x0487, 0x0591, 0x05BD,
        0x05BF, 0x05BF, 0x05C1, 0x05C2, 0x05C4, 0x05C5, 0x05C7, 0x05C7,
        0x0610, 0x061A, 0x064B, 0x065F, 0x0670, 0x0670, 0x06D6, 0x06DC,
        0x06DF, 0x06E4, 0x06E7, 0x06E8, 0x06EA, 0x06ED, 0x0711, 0x0711,
        0x0730, 0x074A, 0x07EB, 0x07F3, 0x07FD, 0x07FD, 0x0816, 0x0819,
        0x081B, 0x0823, 0x0825, 0x0827, 0x0829, 0x082D, 0x0859, 0x085B,
        0x0897, 0x089F, 0x08CA, 0x08E1, 0x08E3, 0x08FF, 0x093C, 0x093C,
        0x094D, 0x094D, 0x0951, 0x0954, 0x09BC, 0x09BC, 0x09BE, 0x09BE,
        0x09CD, 0x09CD, 0x09D7, 0x09D7, 0x09FE, 0x09FE, 0x0A3C, 0x0A3C,
        0x0A4D, 0x0A4D, 0x0ABC, 0x0ABC, 0x0ACD, 0x0ACD, 0x0B3C, 0x0B3C,
        0x0B3E, 0x0B3E, 0x0B4D, 0x0B4D, 0x0B56, 0x0B57, 0x0BBE, 0x0BBE,
        0x0BCD, 0x0BCD, 0x0BD7, 0x0BD7, 0x0C3C, 0x0C3C, 0x0C4D, 0x0C4D,
        0x0C55, 0x0C56, 0x0CBC, 0x0CBC, 0x0CC2, 0x0CC2, 0x0CCD, 0x0CCD,
        0x0CD5, 0x0CD6, 0x0D3B, 0x0D3C, 0x0D3E, 0x0D3E, 0x0D4D, 0x0D4D,
        0x0D57, 0x0D57, 0x0DCA, 0x0DCA, 0x0DCF, 0x0DCF, 0x0DDF, 0x0DDF,
        0x0E38, 0x0E3A, 0x0E48, 0x0E4B, 0x0EB8, 0x0EBA, 0x0EC8, 0x0ECB,
        0x0F18, 0x0F19, 0x0F35, 0x0F35, 0x0F37, 0x0F37, 0x0F39, 0x0F39,
        0x0F71, 0x0F72, 0x0F74, 0x0F74, 0x0F7A, 0x0F7D, 0x0F80, 0x0F80,
        0x0F82, 0x0F84, 0x0F86, 0x0F87, 0x0FC6, 0x0FC6, 0x102E, 0x102E,
        0x1037, 0x1037, 0x1039, 0x103A, 0x108D, 0x108D, 0x1161, 0x1175,
        0x11A8, 0x11C2, 0x135D, 0x135F, 0x1714, 0x1715, 0x1734, 0x1734,
        0x17D2, 0x17D2, 0x17DD, 0x17DD, 0x18A9, 0x18A9, 0x1939, 0x193B,
        0x1A17, 0x1A18, 0x1A60, 0x1A60, 0x1A75, 0x1A7C, 0x1A7F, 0x1A7F,
        0x1AB0, 0x1ABD, 0x1ABF, 0x1ACE, 0x1B34, 0x1B35, 0x1B44, 0x1B44,
        0x1B6B, 0x1B73, 0x1BAA, 0x1BAB, 0x1BE6, 0x1BE6, 0x1BF2, 0x1BF3,
        0x1C37, 0x1C37, 0x1CD0, 0x1CD2, 0x1CD4, 0x1CE0, 0x1CE2, 0x1CE8,
        0x1CED, 0x1CED, 0x1CF4, 0x1CF4, 0x1CF8, 0x1CF9, 0x1DC0, 0x1DFF,
        0x20D0, 0x20DC, 0x20E1, 0x20E1, 0x20E5, 0x20F0, 0x2CEF, 0x2CF1,
        0x2D7F, 0x2D7F, 0x2DE0, 0x2DFF, 0x302A, 0x302F, 0x3099, 0x309A,
        0xA66F, 0xA66F, 0xA674, 0xA67D, 0xA69E, 0xA69F, 0xA6F0, 0xA6F1,
        0xA806, 0xA806, 0xA82C, 0xA82C, 0xA8C4, 0xA8C4, 0xA8E0, 0xA8F1,
        0xA92B, 0xA92D, 0xA953, 0xA953, 0xA9B3, 0xA9B3, 0xA9C0, 0xA9C0,
        0xAAB0, 0xAAB0, 0xAAB2, 0xAAB4, 0xAAB7, 0xAAB8, 0xAABE, 0xAABF,
        0xAAC1, 0xAAC1, 0xAAF6, 0xAAF6, 0xABED, 0xABED, 0xFB1E, 0xFB1E,
        0xFE20, 0xFE2F, 0x101FD, 0x101FD, 0x102E0, 0x102E0, 0x10376, 0x1037A,
        0x10A0D, 0x10A0D, 0x10A0F, 0x10A0F, 0x10A38, 0x10A3A, 0x10A3F, 0x10A3F,
        0x10AE5, 0x10AE6, 0x10D24, 0x10D27, 0x10D69, 0x10D6D, 0x10EAB, 0x10EAC,
        0x10EFD, 0x10EFF, 0x10F46, 0x10F50, 0x10F82, 0x10F85, 0x11046, 0x11046,
        0x11070, 0x11070, 0x1107F, 0x1107F, 0x110B9, 0x110BA, 0x11100, 0x11102,
        0x11127, 0x11127, 0x11133, 0x11134, 0x11173, 0x11173, 0x111C0, 0x111C0,
        0x111CA, 0x111CA, 0x11235, 0x11236, 0x112E9, 0x112EA, 0x1133B, 0x1133C,
        0x1133E, 0x1133E, 0x1134D, 0x1134D, 0x11357, 0x11357, 0x11366, 0x1136C,
        0x11370, 0x11374, 0x113B8, 0x113B8, 0x113BB, 0x113BB, 0x113C2, 0x113C2,
        0x113C9, 0x113C9, 0x113CE, 0x113D0, 0x11442, 0x11442, 0x11446, 0x11446,
        0x1145E, 0x1145E, 0x114B0, 0x114B0, 0x114BA, 0x114BA, 0x114BD, 0x114BD,
        0x114C2, 0x114C3, 0x115AF, 0x115AF, 0x115BF, 0x115C0, 0x1163F, 0x1163F,
        0x116B6, 0x116B7, 0x1172B, 0x1172B, 0x11839, 0x1183A, 0x11930, 0x11930,
        0x1193D, 0x1193E, 0x11943, 0x11943, 0x119E0, 0x119E0, 0x11A34, 0x11A34,
        0x11A47, 0x11A47, 0x11A99, 0x11A99, 0x11C3F, 0x11C3F, 0x11D42, 0x11D42,
        0x11D44, 0x11D45, 0x11D97, 0x11D97, 0x11F41, 0x11F42, 0x1611E, 0x16120,
        0x16129, 0x16129, 0x1612F, 0x1612F, 0x16AF0, 0x16AF4, 0x16B30, 0x16B36,
        0x16D67, 0x16D67, 0x16FF0, 0x16FF1, 0x1BC9E, 0x1BC9E, 0x1D165, 0x1D169,
        0x1D16D, 0x1D172, 0x1D17B, 0x1D182, 0x1D185, 0x1D18B, 0x1D1AA, 0x1D1AD,
        0x1D242, 0x1D244, 0x1E000, 0x1E006, 0x1E008, 0x1E018, 0x1E01B, 0x1E021,
        0x1E023, 0x1E024, 0x1E026, 0x1E02A, 0x1E08F, 0x1E08F, 0x1E130, 0x1E136,
        0x1E2AE, 0x1E2AE, 0x1E2EC, 0x1E2EF, 0x1E4EC, 0x1E4EF, 0x1E5EE, 0x1E5EF,
        0x1E8D0, 0x1E8D6, 0x1E944, 0x1E94A
    };

    /** Read-only after class initialization; safely published via static final. */
    private static final BitSet COMPOSING_CHARS = buildComposingChars();

    private UnicodeNormalizer() {}

    private static BitSet buildComposingChars() {
        BitSet bs = new BitSet(MAX_COMPOSING_CP + 1);
        for (int i = 0; i < COMPOSING_RANGES.length; i += 2) {
            bs.set(COMPOSING_RANGES[i], COMPOSING_RANGES[i + 1] + 1);
        }
        return bs;
    }

    /**
     * Returns {@code true} if the given Unicode code point is a composing character according to
     * W3C CharMod-Norm (non-zero {@code Canonical_Combining_Class} or second character of a
     * non-excluded canonical composition).
     */
    public static boolean isComposingCharacter(int codePoint) {
        if (codePoint < MIN_COMPOSING_CP || codePoint > MAX_COMPOSING_CP) {
            return false;
        }
        return COMPOSING_CHARS.get(codePoint);
    }

    /**
     * Converts {@code input} to W3C {@code FULLY-NORMALIZED} form for {@code fn:normalize-unicode}:
     * returns {@code ""} for empty input, normalizes to NFC, and prepends a single space
     * ({@code U+0020}) if the normalized result begins with a composing character.
     */
    public static String normalizeFullyNormalized(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String nfc = Normalizer.isNormalized(input, Normalizer.Form.NFC)
                ? input
                : Normalizer.normalize(input, Normalizer.Form.NFC);
        if (!nfc.isEmpty() && isComposingCharacter(nfc.codePointAt(0))) {
            return " " + nfc;
        }
        return nfc;
    }

    /**
     * Normalizes a serialized construct to NFC and enforces W3C Serialization 3.1
     * {@code normalization-form="fully-normalized"} by raising {@code SERE0012} if the normalized
     * construct begins with a composing character.
     */
    public static String serializeFullyNormalized(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String nfc = Normalizer.isNormalized(input, Normalizer.Form.NFC)
                ? input
                : Normalizer.normalize(input, Normalizer.Form.NFC);
        if (!nfc.isEmpty() && isComposingCharacter(nfc.codePointAt(0))) {
            throw leadingComposingError(nfc.codePointAt(0));
        }
        return nfc;
    }

    /**
     * Validates and NFC-normalizes a QName ({@code local} or {@code prefix:local}) under
     * {@code normalization-form="fully-normalized"}, checking both prefix and local name for
     * leading composing characters.
     */
    public static String serializeFullyNormalizedQName(String qName) {
        if (qName == null || qName.isEmpty()) {
            return "";
        }
        int colon = qName.indexOf(':');
        if (colon < 0) {
            return serializeFullyNormalized(qName);
        }
        String prefix = serializeFullyNormalized(qName.substring(0, colon));
        String local = serializeFullyNormalized(qName.substring(colon + 1));
        return (prefix.equals(qName.substring(0, colon)) && local.equals(qName.substring(colon + 1)))
                ? qName
                : prefix + ":" + local;
    }

    /**
     * Returns {@code true} if the given serialization {@code normalization-form} parameter value is
     * supported ({@code NFC}, {@code NFD}, {@code NFKC}, {@code NFKD}, {@code fully-normalized},
     * or {@code none}, case-insensitive).
     */
    public static boolean isSupportedSerializationForm(String normalizationForm) {
        if (normalizationForm == null || normalizationForm.isEmpty()) {
            return false;
        }
        String nf = normalizationForm.trim();
        return "NFC".equalsIgnoreCase(nf)
                || "NFD".equalsIgnoreCase(nf)
                || "NFKC".equalsIgnoreCase(nf)
                || "NFKD".equalsIgnoreCase(nf)
                || "fully-normalized".equalsIgnoreCase(nf)
                || "none".equalsIgnoreCase(nf);
    }

    /**
     * Returns {@code true} if {@code normalizationForm} selects {@code fully-normalized}.
     */
    public static boolean isFullyNormalizedForm(String normalizationForm) {
        return normalizationForm != null && "fully-normalized".equalsIgnoreCase(normalizationForm.trim());
    }

    /**
     * Normalizes a character slice for serialization according to {@code normalizationForm},
     * returning {@code null} when the input slice can be emitted unchanged without allocation.
     * Under {@code fully-normalized}, throws {@code SERE0012} when {@code checkLeadingComposing}
     * is {@code true} and the NFC-normalized slice begins with a composing character.
     */
    public static CharSequence normalizeForSerialization(CharSequence text, int start, int end,
                                                         String normalizationForm,
                                                         boolean checkLeadingComposing) {
        if (normalizationForm == null || normalizationForm.isEmpty() || "none".equalsIgnoreCase(normalizationForm)) {
            return null;
        }
        boolean fullyNorm = "fully-normalized".equalsIgnoreCase(normalizationForm);
        Normalizer.Form form = fullyNorm ? Normalizer.Form.NFC : resolveNormalizerForm(normalizationForm);
        if (form == null) {
            return null;
        }
        CharSequence slice = (start == 0 && end == text.length()) ? text : text.subSequence(start, end);
        if (Normalizer.isNormalized(slice, form)) {
            if (fullyNorm && checkLeadingComposing && slice.length() > 0) {
                int first = Character.codePointAt(slice, 0);
                if (isComposingCharacter(first)) {
                    throw leadingComposingError(first);
                }
            }
            return null;
        }
        String normalized = Normalizer.normalize(slice, form);
        if (fullyNorm && checkLeadingComposing && !normalized.isEmpty()) {
            int first = normalized.codePointAt(0);
            if (isComposingCharacter(first)) {
                throw leadingComposingError(first);
            }
        }
        return normalized;
    }

    private static Normalizer.Form resolveNormalizerForm(String normalizationForm) {
        return switch (normalizationForm.toUpperCase(Locale.ROOT)) {
            case "NFC" -> Normalizer.Form.NFC;
            case "NFD" -> Normalizer.Form.NFD;
            case "NFKC" -> Normalizer.Form.NFKC;
            case "NFKD" -> Normalizer.Form.NFKD;
            default -> null;
        };
    }

    private static DynamicError leadingComposingError(int codePoint) {
        return new DynamicError("SERE0012",
                "Serialized construct begins with a composing character under normalization-form='fully-normalized': U+"
                        + String.format(Locale.ROOT, "%04X", codePoint));
    }
}

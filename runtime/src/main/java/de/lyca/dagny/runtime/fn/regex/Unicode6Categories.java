// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn.regex;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Provides Unicode 6.0 / XSD 1.1 General Category regex fragments for {@link XPathRegexTranslator}
 * and {@link XPathRegexProperties}.
 *
 * <p>Delegates unchanged codepoints to JVM {@code \p{cat}} while applying precomputed delta
 * exclusions and additions so character classes match Unicode 6.0 / XSD 1.1 semantics.
 */
public final class Unicode6Categories {

    private static final String RESOURCE_PATH =
            "/de/lyca/dagny/runtime/fn/regex/unicode-6.0-categories.txt";
    private static final int MAX_CODEPOINT = 0x10FFFF;

    private static final String[] SUBCAT_NAMES = {
        "", // 0 = noncharacter / unassigned in XSD 1.1
        "Cc", "Cf", "Cn", "Co",
        "Ll", "Lm", "Lo", "Lt", "Lu",
        "Mc", "Me", "Mn",
        "Nd", "Nl", "No",
        "Pc", "Pd", "Pe", "Pf", "Pi", "Po", "Ps",
        "Sc", "Sk", "Sm", "So",
        "Zl", "Zp", "Zs"
    };

    private static final String[] MAJOR_NAMES = { "C", "L", "M", "N", "P", "S", "Z" };

    private static final Map<String, Integer> SUBCAT_INDEX = new HashMap<>();
    private static final Map<String, Integer> MAJOR_INDEX = new HashMap<>();
    private static final int[] SUBCAT_TO_MAJOR = new int[SUBCAT_NAMES.length];
    private static final int[] JVM_TYPE_TO_SUBCAT = new int[32];

    private static final Map<String, String> POSITIVE_EXPR = new HashMap<>();
    private static final Map<String, String> NEGATIVE_EXPR = new HashMap<>();

    static {
        for (int i = 0; i < MAJOR_NAMES.length; i++) {
            MAJOR_INDEX.put(MAJOR_NAMES[i], i);
        }
        SUBCAT_TO_MAJOR[0] = -1;
        for (int i = 1; i < SUBCAT_NAMES.length; i++) {
            String name = SUBCAT_NAMES[i];
            SUBCAT_INDEX.put(name, i);
            SUBCAT_TO_MAJOR[i] = MAJOR_INDEX.get(name.substring(0, 1));
        }

        JVM_TYPE_TO_SUBCAT[Character.UNASSIGNED] = SUBCAT_INDEX.get("Cn");
        JVM_TYPE_TO_SUBCAT[Character.UPPERCASE_LETTER] = SUBCAT_INDEX.get("Lu");
        JVM_TYPE_TO_SUBCAT[Character.LOWERCASE_LETTER] = SUBCAT_INDEX.get("Ll");
        JVM_TYPE_TO_SUBCAT[Character.TITLECASE_LETTER] = SUBCAT_INDEX.get("Lt");
        JVM_TYPE_TO_SUBCAT[Character.MODIFIER_LETTER] = SUBCAT_INDEX.get("Lm");
        JVM_TYPE_TO_SUBCAT[Character.OTHER_LETTER] = SUBCAT_INDEX.get("Lo");
        JVM_TYPE_TO_SUBCAT[Character.NON_SPACING_MARK] = SUBCAT_INDEX.get("Mn");
        JVM_TYPE_TO_SUBCAT[Character.ENCLOSING_MARK] = SUBCAT_INDEX.get("Me");
        JVM_TYPE_TO_SUBCAT[Character.COMBINING_SPACING_MARK] = SUBCAT_INDEX.get("Mc");
        JVM_TYPE_TO_SUBCAT[Character.DECIMAL_DIGIT_NUMBER] = SUBCAT_INDEX.get("Nd");
        JVM_TYPE_TO_SUBCAT[Character.LETTER_NUMBER] = SUBCAT_INDEX.get("Nl");
        JVM_TYPE_TO_SUBCAT[Character.OTHER_NUMBER] = SUBCAT_INDEX.get("No");
        JVM_TYPE_TO_SUBCAT[Character.SPACE_SEPARATOR] = SUBCAT_INDEX.get("Zs");
        JVM_TYPE_TO_SUBCAT[Character.LINE_SEPARATOR] = SUBCAT_INDEX.get("Zl");
        JVM_TYPE_TO_SUBCAT[Character.PARAGRAPH_SEPARATOR] = SUBCAT_INDEX.get("Zp");
        JVM_TYPE_TO_SUBCAT[Character.CONTROL] = SUBCAT_INDEX.get("Cc");
        JVM_TYPE_TO_SUBCAT[Character.FORMAT] = SUBCAT_INDEX.get("Cf");
        JVM_TYPE_TO_SUBCAT[Character.PRIVATE_USE] = SUBCAT_INDEX.get("Co");
        JVM_TYPE_TO_SUBCAT[Character.DASH_PUNCTUATION] = SUBCAT_INDEX.get("Pd");
        JVM_TYPE_TO_SUBCAT[Character.START_PUNCTUATION] = SUBCAT_INDEX.get("Ps");
        JVM_TYPE_TO_SUBCAT[Character.END_PUNCTUATION] = SUBCAT_INDEX.get("Pe");
        JVM_TYPE_TO_SUBCAT[Character.CONNECTOR_PUNCTUATION] = SUBCAT_INDEX.get("Pc");
        JVM_TYPE_TO_SUBCAT[Character.OTHER_PUNCTUATION] = SUBCAT_INDEX.get("Po");
        JVM_TYPE_TO_SUBCAT[Character.MATH_SYMBOL] = SUBCAT_INDEX.get("Sm");
        JVM_TYPE_TO_SUBCAT[Character.CURRENCY_SYMBOL] = SUBCAT_INDEX.get("Sc");
        JVM_TYPE_TO_SUBCAT[Character.MODIFIER_SYMBOL] = SUBCAT_INDEX.get("Sk");
        JVM_TYPE_TO_SUBCAT[Character.OTHER_SYMBOL] = SUBCAT_INDEX.get("So");
        JVM_TYPE_TO_SUBCAT[Character.INITIAL_QUOTE_PUNCTUATION] = SUBCAT_INDEX.get("Pi");
        JVM_TYPE_TO_SUBCAT[Character.FINAL_QUOTE_PUNCTUATION] = SUBCAT_INDEX.get("Pf");

        byte[] u6Table = loadCategories();
        buildExpressions(u6Table);
    }

    private Unicode6Categories() {}

    public static String translateCategory(
            String category, boolean negated, boolean insideCharClass, boolean caseInsensitive
    ) {
        String expr = negated ? NEGATIVE_EXPR.get(category) : POSITIVE_EXPR.get(category);
        if (expr == null) {
            expr = "\\" + (negated ? 'P' : 'p') + "{" + category + "}";
        }
        if (!insideCharClass && caseInsensitive) {
            return "(?-i:" + expr + ")";
        }
        return expr;
    }

    public static String wordCharClass() {
        return "[^" + POSITIVE_EXPR.get("P") + POSITIVE_EXPR.get("Z") + POSITIVE_EXPR.get("C") + "]";
    }

    public static String nonWordCharClass(boolean insideCharClass) {
        String union = POSITIVE_EXPR.get("P") + POSITIVE_EXPR.get("Z") + POSITIVE_EXPR.get("C");
        return insideCharClass ? union : "[" + union + "]";
    }

    private static byte[] loadCategories() {
        byte[] table = new byte[MAX_CODEPOINT + 1];
        try (InputStream is = Unicode6Categories.class.getResourceAsStream(RESOURCE_PATH)) {
            if (is == null) {
                throw new IllegalStateException("Missing resource: " + RESOURCE_PATH);
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    String[] parts = line.split(" ");
                    Integer idxObj = SUBCAT_INDEX.get(parts[0]);
                    if (idxObj == null) {
                        continue;
                    }
                    byte catIdx = idxObj.byteValue();
                    for (int i = 1; i < parts.length; i++) {
                        String tok = parts[i];
                        int dash = tok.indexOf('-');
                        if (dash == -1) {
                            table[Integer.parseInt(tok, 16)] = catIdx;
                        } else {
                            int start = Integer.parseInt(tok.substring(0, dash), 16);
                            int end = Integer.parseInt(tok.substring(dash + 1), 16);
                            for (int cp = start; cp <= end; cp++) {
                                table[cp] = catIdx;
                            }
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load Unicode 6.0 categories", e);
        }
        return table;
    }

    private static void buildExpressions(byte[] u6Table) {
        RangeBuilder[] subAdded = new RangeBuilder[SUBCAT_NAMES.length];
        RangeBuilder[] subMissing = new RangeBuilder[SUBCAT_NAMES.length];
        for (int i = 1; i < SUBCAT_NAMES.length; i++) {
            subAdded[i] = new RangeBuilder();
            subMissing[i] = new RangeBuilder();
        }
        RangeBuilder[] majAdded = new RangeBuilder[MAJOR_NAMES.length];
        RangeBuilder[] majMissing = new RangeBuilder[MAJOR_NAMES.length];
        for (int i = 0; i < MAJOR_NAMES.length; i++) {
            majAdded[i] = new RangeBuilder();
            majMissing[i] = new RangeBuilder();
        }

        for (int cp = 0; cp <= MAX_CODEPOINT; cp++) {
            if (cp >= 0xD800 && cp <= 0xDFFF) {
                continue;
            }
            int u6 = u6Table[cp] & 0xFF;
            int jvmType = Character.getType(cp);
            int jvm = jvmType < JVM_TYPE_TO_SUBCAT.length ? JVM_TYPE_TO_SUBCAT[jvmType] : 0;
            if (u6 != jvm) {
                if (jvm > 0) {
                    subAdded[jvm].add(cp);
                }
                if (u6 > 0) {
                    subMissing[u6].add(cp);
                }
                int u6Maj = SUBCAT_TO_MAJOR[u6];
                int jvmMaj = SUBCAT_TO_MAJOR[jvm];
                if (u6Maj != jvmMaj) {
                    if (jvmMaj >= 0) {
                        majAdded[jvmMaj].add(cp);
                    }
                    if (u6Maj >= 0) {
                        majMissing[u6Maj].add(cp);
                    }
                }
            }
        }

        for (int i = 1; i < SUBCAT_NAMES.length; i++) {
            registerCategory(SUBCAT_NAMES[i], subAdded[i].finish(), subMissing[i].finish());
        }
        for (int i = 0; i < MAJOR_NAMES.length; i++) {
            registerCategory(MAJOR_NAMES[i], majAdded[i].finish(), majMissing[i].finish());
        }
    }

    private static void registerCategory(String name, String added, String missing) {
        String base = "\\p{" + name + "}";
        if (added.isEmpty() && missing.isEmpty()) {
            POSITIVE_EXPR.put(name, base);
            NEGATIVE_EXPR.put(name, "\\P{" + name + "}");
            return;
        }
        String positive;
        if (!added.isEmpty() && !missing.isEmpty()) {
            positive = "[[" + base + "&&[^" + added + "]]" + missing + "]";
        } else if (!added.isEmpty()) {
            positive = "[" + base + "&&[^" + added + "]]";
        } else {
            positive = "[" + base + missing + "]";
        }
        POSITIVE_EXPR.put(name, positive);
        NEGATIVE_EXPR.put(name, "[^" + positive + "]");
    }

    private static final class RangeBuilder {
        private final StringBuilder sb = new StringBuilder();
        private int start = -1;
        private int end = -1;

        void add(int cp) {
            if (start == -1) {
                start = cp;
                end = cp;
            } else if (cp == end + 1) {
                end = cp;
            } else {
                flush();
                start = cp;
                end = cp;
            }
        }

        String finish() {
            flush();
            return sb.toString();
        }

        private void flush() {
            if (start == -1) {
                return;
            }
            appendCp(sb, start);
            if (end > start) {
                if (end > start + 1) {
                    sb.append('-');
                }
                appendCp(sb, end);
            }
            start = -1;
            end = -1;
        }

        private static void appendCp(StringBuilder sb, int cp) {
            if (cp <= 0xFFFF) {
                sb.append(String.format("\\u%04X", cp));
            } else {
                sb.append("\\x{").append(Integer.toHexString(cp).toUpperCase()).append('}');
            }
        }
    }
}

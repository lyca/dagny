// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.lang.Character.UnicodeScript;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Parses and validates W3C XPath/XSLT 3.1 UCA collation query parameters (F&amp;O 3.1 Section 5.3.3).
 */
final class UcaCollationParams {
    static final int GROUP_SPACE = 0;
    static final int GROUP_PUNCT = 1;
    static final int GROUP_SYMBOL = 2;
    static final int GROUP_CURRENCY = 3;
    static final int GROUP_DIGIT = 4;
    static final int GROUP_SCRIPT_BASE = 5;

    enum Alternate { NON_IGNORABLE, SHIFTED, BLANKED }
    enum CaseFirst { DEFAULT, LOWER, UPPER }

    private static final Pattern LANG_PATTERN = Pattern.compile("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*");
    private static final Pattern SCRIPT_4_PATTERN = Pattern.compile("[A-Za-z]{4}");
    private static final Set<String> SUPPORTED_VERSIONS = Set.of(
            "5.0", "5.0.0", "5.1", "5.1.0", "5.2", "5.2.0",
            "6.0", "6.0.0", "6.1", "6.1.0", "6.2", "6.2.0", "6.3", "6.3.0",
            "7.0", "7.0.0", "8.0", "8.0.0", "9.0", "9.0.0",
            "10.0", "10.0.0", "11.0", "11.0.0", "12.0", "12.0.0",
            "13.0", "13.0.0", "14.0", "14.0.0", "15.0", "15.0.0",
            "15.1", "15.1.0", "16.0", "16.0.0"
    );

    final boolean fallback;
    final Locale locale;
    final int strength;
    final int maxVariableRank;
    final Alternate alternate;
    final boolean backwards;
    final boolean normalization;
    final boolean caseLevel;
    final CaseFirst caseFirst;
    final boolean numeric;
    private final Map<Integer, Integer> reorderedGroupRanks;
    private final int othersInsertionRank;

    private UcaCollationParams(
            boolean fallback, Locale locale, int strength, int maxVariableRank,
            Alternate alternate, boolean backwards, boolean normalization,
            boolean caseLevel, CaseFirst caseFirst, boolean numeric,
            Map<Integer, Integer> reorderedGroupRanks, int othersInsertionRank) {
        this.fallback = fallback;
        this.locale = locale;
        this.strength = strength;
        this.maxVariableRank = maxVariableRank;
        this.alternate = alternate;
        this.backwards = backwards;
        this.normalization = normalization;
        this.caseLevel = caseLevel;
        this.caseFirst = caseFirst;
        this.numeric = numeric;
        this.reorderedGroupRanks = reorderedGroupRanks;
        this.othersInsertionRank = othersInsertionRank;
    }

    static UcaCollationParams parse(String uri) {
        Map<String, String> rawParams = new LinkedHashMap<>();
        String invalidReason = null;
        if (uri != null) {
            int qIdx = uri.indexOf('?');
            if (qIdx >= 0 && qIdx + 1 < uri.length()) {
                String query = uri.substring(qIdx + 1);
                for (String pair : query.split("[;&]")) {
                    if (pair.isEmpty()) continue;
                    int eq = pair.indexOf('=');
                    if (eq <= 0) {
                        if (invalidReason == null) invalidReason = "Malformed UCA parameter: " + pair;
                    } else {
                        String k = pair.substring(0, eq).trim();
                        String v = pair.substring(eq + 1).trim();
                        rawParams.put(k, v);
                    }
                }
            }
        }

        boolean fallback = true;
        String fallbackVal = rawParams.get("fallback");
        if (fallbackVal != null) {
            if ("no".equalsIgnoreCase(fallbackVal)) {
                fallback = false;
            } else if (!"yes".equalsIgnoreCase(fallbackVal)) {
                if (invalidReason == null) invalidReason = "Invalid fallback value: " + fallbackVal;
            }
        }

        if (invalidReason != null && !fallback) {
            throw new XsltDynamicError("FOCH0002", invalidReason + " in collation URI: " + uri);
        }

        Locale locale = Locale.ROOT;
        boolean explicitLocaleFrCa = false;
        int strength = 3;
        int maxVariableRank = GROUP_PUNCT;
        Alternate alternate = Alternate.NON_IGNORABLE;
        Boolean backwardsExplicit = null;
        boolean normalization = false;
        boolean caseLevel = false;
        CaseFirst caseFirst = CaseFirst.DEFAULT;
        boolean numeric = false;
        Map<Integer, Integer> reorderMap = new HashMap<>();
        int othersInsertion = 0;

        for (Map.Entry<String, String> e : rawParams.entrySet()) {
            String k = e.getKey();
            String v = e.getValue();
            switch (k) {
                case "fallback" -> { }
                case "lang", "language" -> {
                    if (!v.isEmpty() && LANG_PATTERN.matcher(v).matches()) {
                        locale = Locale.forLanguageTag(v);
                        explicitLocaleFrCa = "fr".equalsIgnoreCase(locale.getLanguage())
                                && "CA".equalsIgnoreCase(locale.getCountry());
                    } else {
                        rejectIfStrict(fallback, uri, "Invalid lang value: " + v);
                    }
                }
                case "version" -> {
                    if (!SUPPORTED_VERSIONS.contains(v)) {
                        rejectIfStrict(fallback, uri, "Unsupported UCA version: " + v);
                    }
                }
                case "strength" -> {
                    Integer parsed = parseStrength(v);
                    if (parsed != null) {
                        strength = parsed;
                    } else {
                        rejectIfStrict(fallback, uri, "Invalid strength value: " + v);
                    }
                }
                case "maxVariable" -> {
                    Integer rank = parseVariableGroup(v);
                    if (rank != null) {
                        maxVariableRank = rank;
                    } else {
                        rejectIfStrict(fallback, uri, "Invalid maxVariable value: " + v);
                    }
                }
                case "alternate" -> {
                    switch (v.toLowerCase(Locale.ROOT)) {
                        case "non-ignorable" -> alternate = Alternate.NON_IGNORABLE;
                        case "shifted" -> alternate = Alternate.SHIFTED;
                        case "blanked" -> alternate = Alternate.BLANKED;
                        default -> rejectIfStrict(fallback, uri, "Invalid alternate value: " + v);
                    }
                }
                case "backwards" -> {
                    if ("yes".equalsIgnoreCase(v)) backwardsExplicit = Boolean.TRUE;
                    else if ("no".equalsIgnoreCase(v)) backwardsExplicit = Boolean.FALSE;
                    else rejectIfStrict(fallback, uri, "Invalid backwards value: " + v);
                }
                case "normalization" -> {
                    if ("yes".equalsIgnoreCase(v)) normalization = true;
                    else if ("no".equalsIgnoreCase(v)) normalization = false;
                    else rejectIfStrict(fallback, uri, "Invalid normalization value: " + v);
                }
                case "caseLevel" -> {
                    if ("yes".equalsIgnoreCase(v)) caseLevel = true;
                    else if ("no".equalsIgnoreCase(v)) caseLevel = false;
                    else rejectIfStrict(fallback, uri, "Invalid caseLevel value: " + v);
                }
                case "caseFirst" -> {
                    switch (v.toLowerCase(Locale.ROOT)) {
                        case "upper" -> caseFirst = CaseFirst.UPPER;
                        case "lower" -> caseFirst = CaseFirst.LOWER;
                        default -> rejectIfStrict(fallback, uri, "Invalid caseFirst value: " + v);
                    }
                }
                case "numeric" -> {
                    if ("yes".equalsIgnoreCase(v)) numeric = true;
                    else if ("no".equalsIgnoreCase(v)) numeric = false;
                    else rejectIfStrict(fallback, uri, "Invalid numeric value: " + v);
                }
                case "reorder" -> {
                    List<Integer> parsedOrder = parseReorderCodes(v);
                    if (parsedOrder != null) {
                        reorderMap.clear();
                        int rank = 0;
                        int othersRank = -1;
                        for (int code : parsedOrder) {
                            if (code == -1) {
                                othersRank = rank;
                                rank += 1000;
                            } else {
                                reorderMap.putIfAbsent(code, rank++);
                            }
                        }
                        othersInsertion = (othersRank >= 0) ? othersRank : rank;
                    } else {
                        rejectIfStrict(fallback, uri, "Invalid reorder value: " + v);
                    }
                }
                default -> rejectIfStrict(fallback, uri, "Unsupported UCA parameter: " + k);
            }
        }

        boolean backwards = (backwardsExplicit != null) ? backwardsExplicit : explicitLocaleFrCa;
        return new UcaCollationParams(
                fallback, locale, strength, maxVariableRank, alternate, backwards,
                normalization, caseLevel, caseFirst, numeric, reorderMap, othersInsertion
        );
    }

    int effectiveGroupRank(int groupId) {
        if (reorderedGroupRanks.isEmpty()) {
            return groupId;
        }
        Integer explicit = reorderedGroupRanks.get(groupId);
        if (explicit != null) {
            return explicit;
        }
        return othersInsertionRank + groupId;
    }

    static int scriptGroup(UnicodeScript script) {
        if (script == UnicodeScript.LATIN) {
            return GROUP_SCRIPT_BASE;
        }
        return GROUP_SCRIPT_BASE + 1 + script.ordinal();
    }

    private static void rejectIfStrict(boolean fallback, String uri, String message) {
        if (!fallback) {
            throw new XsltDynamicError("FOCH0002", message + " in collation URI: " + uri);
        }
    }

    private static Integer parseStrength(String v) {
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "primary", "1" -> 1;
            case "secondary", "2" -> 2;
            case "tertiary", "3" -> 3;
            case "quaternary", "4" -> 4;
            case "identical", "5" -> 5;
            default -> null;
        };
    }

    private static Integer parseVariableGroup(String v) {
        return switch (v.toLowerCase(Locale.ROOT)) {
            case "space" -> GROUP_SPACE;
            case "punct" -> GROUP_PUNCT;
            case "symbol" -> GROUP_SYMBOL;
            case "currency" -> GROUP_CURRENCY;
            default -> null;
        };
    }

    private static List<Integer> parseReorderCodes(String v) {
        if (v.isEmpty()) return null;
        String[] parts = v.split(",");
        List<Integer> codes = new ArrayList<>(parts.length);
        for (String raw : parts) {
            String tok = raw.trim();
            if (tok.isEmpty()) return null;
            switch (tok.toLowerCase(Locale.ROOT)) {
                case "space" -> codes.add(GROUP_SPACE);
                case "punct" -> codes.add(GROUP_PUNCT);
                case "symbol" -> codes.add(GROUP_SYMBOL);
                case "currency" -> codes.add(GROUP_CURRENCY);
                case "digit" -> codes.add(GROUP_DIGIT);
                case "others", "zzzz" -> codes.add(-1);
                default -> {
                    if (!SCRIPT_4_PATTERN.matcher(tok).matches()) {
                        return null;
                    }
                    try {
                        UnicodeScript script = UnicodeScript.forName(tok);
                        codes.add(scriptGroup(script));
                    } catch (IllegalArgumentException e) {
                        return null;
                    }
                }
            }
        }
        return codes;
    }
}

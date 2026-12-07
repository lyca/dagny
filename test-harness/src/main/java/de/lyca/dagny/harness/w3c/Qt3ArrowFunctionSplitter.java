// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits glued function names and declared variable prefixes produced by the 2016 W3C
 * {@code Qt3toXSLT3converter.xsl} stylesheet when reconstructing arrow chains.
 */
final class Qt3ArrowFunctionSplitter {

    static final Set<String> XPATH_KEYWORDS = Set.of(
            "and", "or", "eq", "ne", "lt", "le", "gt", "ge", "is",
            "to", "div", "idiv", "mod", "union", "intersect", "except",
            "as", "of", "in", "satisfies", "return", "else", "then",
            "instance", "treat", "cast", "castable",
            "where", "order", "by", "group", "for", "let", "some", "every",
            "if", "typeswitch", "switch"
    );

    static final Set<String> SINGLE_ARG_ONLY_FNS = Set.of(
            "head", "tail", "reverse", "distinct-values", "count", "boolean",
            "abs", "ceiling", "floor", "round", "string-length",
            "upper-case", "lower-case", "normalize-space"
    );

    static final Set<String> KNOWN_FNS = Set.of(
            "abs", "adjust-date-to-timezone", "adjust-dateTime-to-timezone", "adjust-time-to-timezone",
            "apply", "boolean", "ceiling", "codepoints-to-string", "concat", "contains", "count",
            "current-date", "current-dateTime", "current-time", "data", "dayTimeDuration", "deep-equal",
            "distinct-values", "empty", "ends-with", "exactly-one", "exists", "false", "filter", "floor",
            "fold-left", "fold-right", "for-each", "get", "head", "index-of", "insert-before", "join",
            "keys", "lower-case", "matches", "max", "min", "normalize-space", "normalize-unicode", "not",
            "number", "one-or-more", "put", "remove", "replace", "resolve-uri", "reverse", "round",
            "round-half-to-even", "size", "sort", "starts-with", "static-base-uri", "string",
            "string-join", "string-length", "string-to-codepoints", "subsequence", "substring",
            "substring-after", "substring-before", "sum", "tail", "tokenize", "trace", "translate",
            "true", "unordered", "upper-case", "yearMonthDuration", "zero-or-one"
    );

    static final Set<String> MAP_ONLY_FNS = Set.of("keys", "put", "size", "get");
    static final Set<String> ADJUST_TZ_FNS = Set.of(
            "adjust-dateTime-to-timezone", "adjust-date-to-timezone", "adjust-time-to-timezone"
    );

    private Qt3ArrowFunctionSplitter() {}

    static int splitGluedCallArgStart(String s, int pos, int nameEnd) {
        if (nameEnd >= s.length() || s.charAt(nameEnd) != '(') return -1;
        String whole = s.substring(pos, nameEnd);
        if (KNOWN_FNS.contains(whole) || whole.startsWith("unfolded:") || whole.startsWith("xs:")
                || whole.startsWith("fn:") || whole.startsWith("map:") || whole.startsWith("array:")) {
            return -1;
        }
        int unfoldedIdx = whole.lastIndexOf("unfolded:literal");
        if (unfoldedIdx > 0 && unfoldedIdx + "unfolded:literal".length() == whole.length()) {
            return pos + unfoldedIdx;
        }
        for (String pfx : List.of("xs:", "fn:", "map:", "array:")) {
            int pfxIdx = whole.lastIndexOf(pfx);
            if (pfxIdx > 0) return pos + pfxIdx;
        }
        String bestSuffix = null;
        for (String fn : KNOWN_FNS) {
            if (whole.length() > fn.length() && whole.endsWith(fn)
                    && (bestSuffix == null || fn.length() > bestSuffix.length())) {
                bestSuffix = fn;
            }
        }
        return bestSuffix != null ? nameEnd - bestSuffix.length() : -1;
    }

    static String qualifyMapFn(String name, boolean targetIsMap) {
        if (name.indexOf(':') >= 0) return name;
        return (MAP_ONLY_FNS.contains(name) || (targetIsMap && "remove".equals(name))) ? "map:" + name : name;
    }

    static List<String> splitConcatenatedFunctions(String rawName) {
        if (rawName.indexOf(':') >= 0 || KNOWN_FNS.contains(rawName)) return List.of(rawName);
        List<String> memo = factorFunctions(rawName, 0);
        return memo != null && memo.size() >= 2 ? memo : List.of(rawName);
    }

    private static List<String> factorFunctions(String s, int start) {
        if (start == s.length()) return List.of();
        List<String> matches = new ArrayList<>();
        for (String fn : KNOWN_FNS) {
            if (s.startsWith(fn, start)) matches.add(fn);
        }
        matches.sort(Comparator.comparingInt(String::length).reversed());
        for (String fn : matches) {
            List<String> rest = factorFunctions(s, start + fn.length());
            if (rest != null) {
                List<String> res = new ArrayList<>(rest.size() + 1);
                res.add(fn);
                res.addAll(rest);
                return res;
            }
        }
        return null;
    }

    static String findConcatenatedDeclaredVar(String varName, Set<String> declaredVars) {
        if (declaredVars.contains(varName)) return null;
        String best = null;
        for (String v : declaredVars) {
            if (varName.length() > v.length() && varName.startsWith(v)
                    && factorFunctions(varName.substring(v.length()), 0) != null
                    && (best == null || v.length() > best.length())) {
                best = v;
            }
        }
        return best;
    }

    static Set<String> collectDeclaredVars(String expr) {
        Set<String> vars = new HashSet<>();
        int len = expr.length();
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i < len; i++) {
            char c = expr.charAt(i);
            if (inS) {
                if (c == '\'' && i + 1 < len && expr.charAt(i + 1) == '\'') i++;
                else if (c == '\'') inS = false;
            } else if (inD) {
                if (c == '"' && i + 1 < len && expr.charAt(i + 1) == '"') i++;
                else if (c == '"') inD = false;
            } else if (c == '\'') {
                inS = true;
            } else if (c == '"') {
                inD = true;
            } else if (c == '$') {
                int end = readQNameEnd(expr, i + 1);
                if (end > i + 1) {
                    int after = skipWs(expr, end);
                    if ((after + 1 < len && expr.charAt(after) == ':' && expr.charAt(after + 1) == '=')
                            || startsWord(expr, after, "in")) {
                        vars.add(expr.substring(i + 1, end));
                    }
                }
            }
        }
        return vars;
    }

    static boolean startsWord(String s, int pos, String word) {
        if (!s.startsWith(word, pos)) return false;
        if (pos > 0 && isNamePart(s.charAt(pos - 1))) return false;
        int end = pos + word.length();
        return end >= s.length() || !isNamePart(s.charAt(end));
    }

    static int skipWs(String s, int pos) {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        return pos;
    }

    static int readQNameEnd(String s, int start) {
        if (start >= s.length() || !isNameStart(s.charAt(start))) return start;
        int i = start + 1;
        while (i < s.length() && isNamePart(s.charAt(i))) i++;
        if (i + 1 < s.length() && s.charAt(i) == ':' && isNameStart(s.charAt(i + 1))) {
            i += 2;
            while (i < s.length() && isNamePart(s.charAt(i))) i++;
        }
        return i;
    }

    static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9') || c == '-' || c == '.';
    }

    static int findStringLiteralEnd(String s, int openPos, char quote) {
        for (int i = openPos + 1; i < s.length(); i++) {
            if (s.charAt(i) == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) i++;
                else return i;
            }
        }
        return -1;
    }

    static int findBalanced(String s, int openPos, char openCh, char closeCh) {
        int depth = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inS) {
                if (c == '\'' && i + 1 < s.length() && s.charAt(i + 1) == '\'') i++;
                else if (c == '\'') inS = false;
            } else if (inD) {
                if (c == '"' && i + 1 < s.length() && s.charAt(i + 1) == '"') i++;
                else if (c == '"') inD = false;
            } else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == openCh) depth++;
            else if (c == closeCh && --depth == 0) return i;
        }
        return -1;
    }
}

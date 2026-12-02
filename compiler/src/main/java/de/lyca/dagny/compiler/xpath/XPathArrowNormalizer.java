// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reconstructs XPath 3.1 arrow expressions ({@code =>}) mangled by the 2016 W3C
 * {@code Qt3toXSLT3converter.xsl} stylesheet (which dropped {@code =>}, {@code map:} prefixes,
 * and outer argument parentheses on {@code ArrowPostfix}).
 */
final class XPathArrowNormalizer {

    private static final String UNFOLDED_PREFIX = "unfolded:literal(";

    private static final Set<String> XPATH_KEYWORDS = Set.of(
            "and", "or", "eq", "ne", "lt", "le", "gt", "ge", "is",
            "to", "div", "idiv", "mod", "union", "intersect", "except",
            "as", "of", "in", "satisfies", "return", "else", "then",
            "instance", "treat", "cast", "castable",
            "where", "order", "by", "group", "for", "let", "some", "every",
            "if", "typeswitch", "switch"
    );

    private static final Set<String> SINGLE_ARG_ONLY_FNS = Set.of(
            "head", "tail", "reverse", "distinct-values", "count", "boolean",
            "abs", "ceiling", "floor", "round", "string-length",
            "upper-case", "lower-case", "normalize-space"
    );

    private static final Set<String> KNOWN_FNS = Set.of(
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

    private static final Set<String> MAP_ONLY_FNS = Set.of("keys", "put", "size", "get");
    private static final Set<String> ADJUST_TZ_FNS = Set.of(
            "adjust-dateTime-to-timezone", "adjust-date-to-timezone", "adjust-time-to-timezone"
    );

    private XPathArrowNormalizer() {}

    static String normalize(String expr) {
        if (expr == null || expr.isEmpty()) return expr;
        return normalizeRange(expr, collectDeclaredVars(expr));
    }

    private static String normalizeRange(String s, Set<String> declaredVars) {
        int len = s.length();
        StringBuilder out = new StringBuilder(len + 16);
        Deque<BraceKind> stack = new ArrayDeque<>();
        int i = 0;

        while (i < len) {
            char ch = s.charAt(i);
            if (ch == '\'' || ch == '"') {
                int end = findStringLiteralEnd(s, i, ch);
                int stop = end >= 0 ? end + 1 : len;
                out.append(s, i, stop);
                i = stop;
            } else if (ch == 'Q' && i + 1 < len && s.charAt(i + 1) == '{') {
                int close = s.indexOf('}', i + 2);
                int stop = close >= 0 ? close + 1 : len;
                out.append(s, i, stop);
                i = stop;
            } else if (ch == 'u' && s.startsWith(UNFOLDED_PREFIX, i)) {
                out.append(UNFOLDED_PREFIX);
                stack.push(BraceKind.UNFOLDED_PAREN);
                i += UNFOLDED_PREFIX.length();
            } else if (ch == 'm' && startsWord(s, i, "map") && skipWs(s, i + 3) < len && s.charAt(skipWs(s, i + 3)) == '{') {
                int j = skipWs(s, i + 3);
                out.append(s, i, j + 1);
                stack.push(BraceKind.MAP_BRACE);
                i = j + 1;
            } else if (ch == '(' || ch == '[' || ch == '{') {
                stack.push(ch == '(' ? BraceKind.PAREN : (ch == '[' ? BraceKind.BRACKET : BraceKind.BRACE));
                out.append(ch);
                i++;
            } else if (ch == '#') {
                out.append(ch);
                int j = i + 1;
                while (j < len && Character.isDigit(s.charAt(j))) {
                    out.append(s.charAt(j++));
                }
                if (j > i + 1 && j < len && isNameStart(s.charAt(j))) {
                    StringBuilder arrowOut = new StringBuilder();
                    int next = parseArrowChain(s, j, false, false, declaredVars, arrowOut);
                    if (next > j) {
                        out.append(arrowOut);
                        i = next;
                        continue;
                    }
                }
                i = j;
            } else if (ch == '$') {
                int next = tryAppendConcatVarArrow(s, i, declaredVars, out);
                if (next > i) {
                    i = next;
                } else {
                    out.append(ch);
                    i++;
                }
            } else if (ch == ')' || ch == ']' || ch == '}') {
                BraceKind closed = stack.isEmpty() ? null : stack.pop();
                out.append(ch);
                i++;
                i = appendPostCloseArrow(s, i, ch, closed, declaredVars, out);
            } else {
                out.append(ch);
                i++;
            }
        }
        return out.toString();
    }

    private static int tryAppendConcatVarArrow(String s, int i, Set<String> declaredVars, StringBuilder out) {
        int nameEnd = readQNameEnd(s, i + 1);
        if (nameEnd <= i + 1) return i;
        int callBoundary = splitGluedCallArgStart(s, i + 1, nameEnd);
        String rawVar = s.substring(i + 1, callBoundary >= 0 ? callBoundary : nameEnd);
        String matchedVar = findConcatenatedDeclaredVar(rawVar, declaredVars);
        if (matchedVar == null) return i;
        out.append('$').append(matchedVar);
        int chainStart = i + 1 + matchedVar.length();
        StringBuilder arrowOut = new StringBuilder();
        int next = parseArrowChain(s, chainStart, false, false, declaredVars, arrowOut);
        if (next > chainStart) {
            out.append(arrowOut);
            return next;
        }
        out.setLength(out.length() - matchedVar.length() - 1);
        return i;
    }

    private static int appendPostCloseArrow(String s, int i, char ch, BraceKind closed,
                                            Set<String> declaredVars, StringBuilder out) {
        int len = s.length();
        if (ch == ')' && closed == BraceKind.UNFOLDED_PAREN && i < len) {
            int wsEnd = skipWs(s, i);
            if (wsEnd > i && wsEnd < len && s.charAt(wsEnd) == '[') {
                int arrEnd = findBalanced(s, wsEnd, '[', ']');
                if (arrEnd > wsEnd) {
                    out.append(" => (").append(normalizeRange(s.substring(wsEnd, arrEnd + 1), declaredVars)).append(")()");
                    return arrEnd + 1;
                }
            }
            if (s.charAt(i) == '(') {
                int parenEnd = findBalanced(s, i, '(', ')');
                if (parenEnd > i) {
                    int next = parenEnd + 1;
                    StringBuilder sub = new StringBuilder(s.substring(i, next));
                    StringBuilder tail = new StringBuilder();
                    if (next < len && isNameStart(s.charAt(next))) {
                        int consumed = parseArrowChain(s, next, false, false, declaredVars, tail);
                        if (consumed > next) {
                            sub.append(tail);
                            next = consumed;
                        }
                    }
                    out.append(" => (").append(normalizeRange(sub.toString(), declaredVars)).append(")()");
                    return next;
                }
            }
        }
        if (ch == '}' && closed == BraceKind.MAP_BRACE) {
            int wsEnd = skipWs(s, i);
            if (wsEnd < len && isNameStart(s.charAt(wsEnd))) {
                StringBuilder arrowOut = new StringBuilder();
                int next = parseArrowChain(s, wsEnd, true, false, declaredVars, arrowOut);
                if (next > wsEnd) {
                    out.append(arrowOut);
                    return next;
                }
            }
            return i;
        }
        if ((ch == ')' || ch == ']') && i < len) {
            char nextChar = s.charAt(i);
            if (nextChar == '$') {
                StringBuilder arrowOut = new StringBuilder();
                int next = parseVarArrowChain(s, i, declaredVars, arrowOut);
                if (next > i) {
                    out.append(arrowOut);
                    return next;
                }
            } else if (nextChar == 'm' && startsWord(s, i, "map")) {
                int j = skipWs(s, i + 3);
                if (j < len && s.charAt(j) == '{') {
                    int mapEnd = findBalanced(s, j, '{', '}');
                    if (mapEnd > j) {
                        out.append(" => (").append(normalizeRange(s.substring(i, mapEnd + 1), declaredVars)).append(")()");
                        return mapEnd + 1;
                    }
                }
            } else if (isNameStart(nextChar)) {
                StringBuilder arrowOut = new StringBuilder();
                int next = parseArrowChain(s, i, false, closed == BraceKind.UNFOLDED_PAREN, declaredVars, arrowOut);
                if (next > i) {
                    out.append(arrowOut);
                    return next;
                }
            }
        }
        return i;
    }

    private static int parseVarArrowChain(String s, int pos, Set<String> declaredVars, StringBuilder out) {
        int nameEnd = readQNameEnd(s, pos + 1);
        if (nameEnd <= pos + 1) return pos;
        int callBoundary = splitGluedCallArgStart(s, pos + 1, nameEnd);
        String rawVar = s.substring(pos + 1, callBoundary >= 0 ? callBoundary : nameEnd);
        String matchedVar = findConcatenatedDeclaredVar(rawVar, declaredVars);
        String varName = matchedVar != null ? matchedVar : rawVar;
        int cur = pos + 1 + varName.length();

        out.append(" => $").append(varName).append('(');
        List<String> args = new ArrayList<>();
        if (matchedVar == null) {
            cur = parseSwallowedArgs(s, cur, declaredVars, args);
        }
        out.append(String.join(", ", args)).append(')');
        return appendNextArrowStep(s, cur, false, declaredVars, out);
    }

    private static int parseArrowChain(String s, int pos, boolean targetIsMap, boolean allowUnknown,
                                       Set<String> declaredVars, StringBuilder out) {
        int nameEnd = readQNameEnd(s, pos);
        if (nameEnd <= pos) return pos;
        int len = s.length();
        int callBoundary = splitGluedCallArgStart(s, pos, nameEnd);
        if (callBoundary < 0 && nameEnd < len && s.charAt(nameEnd) == '(') {
            String rawName = s.substring(pos, nameEnd);
            if (XPATH_KEYWORDS.contains(rawName)) return pos;
            int close = findBalanced(s, nameEnd, '(', ')');
            if (close < 0) return pos;
            String innerArgs = normalizeRange(s.substring(nameEnd, close + 1), declaredVars);
            if (ADJUST_TZ_FNS.contains(rawName) && "()".equals(innerArgs.trim())) {
                innerArgs = "(())";
            }
            if (SINGLE_ARG_ONLY_FNS.contains(rawName)) {
                out.append(" => (").append(rawName).append(innerArgs).append(")()");
            } else {
                out.append(" => ").append(qualifyMapFn(rawName, targetIsMap)).append(innerArgs);
            }
            return appendNextArrowStep(s, close + 1, false, declaredVars, out);
        }

        int effectiveEnd = callBoundary >= 0 ? callBoundary : nameEnd;
        String rawName = s.substring(pos, effectiveEnd);
        if (XPATH_KEYWORDS.contains(rawName)) return pos;

        List<String> fnNames = splitConcatenatedFunctions(rawName);
        if (!allowUnknown && callBoundary < 0 && rawName.indexOf(':') < 0
                && fnNames.size() == 1 && !KNOWN_FNS.contains(rawName)) {
            return pos;
        }
        for (int idx = 0; idx < fnNames.size(); idx++) {
            String rawFn = fnNames.get(idx);
            out.append(" => ").append(qualifyMapFn(rawFn, targetIsMap)).append('(');
            targetIsMap = "put".equals(rawFn) || "remove".equals(rawFn);
            if (idx == fnNames.size() - 1) {
                List<String> args = new ArrayList<>();
                int cur = parseSwallowedArgs(s, effectiveEnd, declaredVars, args);
                out.append(String.join(", ", args)).append(')');
                return appendNextArrowStep(s, cur, targetIsMap, declaredVars, out);
            }
            out.append(')');
        }
        return effectiveEnd;
    }

    private static int appendNextArrowStep(String s, int cur, boolean targetIsMap,
                                           Set<String> declaredVars, StringBuilder out) {
        if (cur >= s.length()) return cur;
        char c = s.charAt(cur);
        if (c == '$') return parseVarArrowChain(s, cur, declaredVars, out);
        if (isNameStart(c)) return parseArrowChain(s, cur, targetIsMap, false, declaredVars, out);
        return cur;
    }

    private static int splitGluedCallArgStart(String s, int pos, int nameEnd) {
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

    private static int parseSwallowedArgs(String s, int pos, Set<String> declaredVars, List<String> args) {
        int len = s.length();
        int cur = pos;
        while (cur < len) {
            int wsSkipped = skipWs(s, cur);
            if (wsSkipped < len && s.charAt(wsSkipped) == '[' && wsSkipped > cur) {
                int close = findBalanced(s, wsSkipped, '[', ']');
                if (close > wsSkipped) {
                    args.add(normalizeRange(s.substring(wsSkipped, close + 1), declaredVars));
                    cur = close + 1;
                    continue;
                }
            }
            char c = s.charAt(cur);
            if (c == '(') {
                int close = findBalanced(s, cur, '(', ')');
                if (close < 0) break;
                args.add(normalizeRange(s.substring(cur, close + 1), declaredVars));
                cur = close + 1;
            } else if (isNameStart(c)) {
                int qEnd = readQNameEnd(s, cur);
                if (qEnd <= cur || qEnd >= len || s.charAt(qEnd) != '(' || splitGluedCallArgStart(s, cur, qEnd) >= 0) break;
                int close = findBalanced(s, qEnd, '(', ')');
                if (close < 0) break;
                int argEnd = close + 1;
                StringBuilder argSb = new StringBuilder(normalizeRange(s.substring(cur, argEnd), declaredVars));
                if (argEnd < len && isNameStart(s.charAt(argEnd))) {
                    int subQEnd = readQNameEnd(s, argEnd);
                    if (subQEnd > argEnd && subQEnd < len && s.charAt(subQEnd) == '('
                            && ADJUST_TZ_FNS.contains(s.substring(argEnd, subQEnd))) {
                        int subClose = findBalanced(s, subQEnd, '(', ')');
                        if (subClose > subQEnd) {
                            String subArgs = normalizeRange(s.substring(subQEnd, subClose + 1), declaredVars);
                            if ("()".equals(subArgs.trim())) {
                                subArgs = "(())";
                            }
                            argSb.append(" => ").append(s, argEnd, subQEnd).append(subArgs);
                            argEnd = subClose + 1;
                        }
                    }
                }
                args.add(argSb.toString());
                cur = argEnd;
            } else {
                break;
            }
        }
        return cur;
    }

    private static String qualifyMapFn(String name, boolean targetIsMap) {
        if (name.indexOf(':') >= 0) return name;
        return (MAP_ONLY_FNS.contains(name) || (targetIsMap && "remove".equals(name))) ? "map:" + name : name;
    }

    private static List<String> splitConcatenatedFunctions(String rawName) {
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

    private static String findConcatenatedDeclaredVar(String varName, Set<String> declaredVars) {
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

    private static Set<String> collectDeclaredVars(String expr) {
        Set<String> vars = new HashSet<>();
        int len = expr.length();
        boolean inS = false, inD = false;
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

    private static boolean startsWord(String s, int pos, String word) {
        if (!s.startsWith(word, pos)) return false;
        if (pos > 0 && isNamePart(s.charAt(pos - 1))) return false;
        int end = pos + word.length();
        return end >= s.length() || !isNamePart(s.charAt(end));
    }

    private static int skipWs(String s, int pos) {
        while (pos < s.length() && Character.isWhitespace(s.charAt(pos))) pos++;
        return pos;
    }

    private static int readQNameEnd(String s, int start) {
        if (start >= s.length() || !isNameStart(s.charAt(start))) return start;
        int i = start + 1;
        while (i < s.length() && isNamePart(s.charAt(i))) i++;
        if (i + 1 < s.length() && s.charAt(i) == ':' && isNameStart(s.charAt(i + 1))) {
            i += 2;
            while (i < s.length() && isNamePart(s.charAt(i))) i++;
        }
        return i;
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isNamePart(char c) {
        return isNameStart(c) || (c >= '0' && c <= '9') || c == '-' || c == '.';
    }

    private static int findStringLiteralEnd(String s, int openPos, char quote) {
        for (int i = openPos + 1; i < s.length(); i++) {
            if (s.charAt(i) == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) i++;
                else return i;
            }
        }
        return -1;
    }

    private static int findBalanced(String s, int openPos, char openCh, char closeCh) {
        int depth = 0;
        boolean inS = false, inD = false;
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

    private enum BraceKind {
        PAREN, UNFOLDED_PAREN, BRACKET, MAP_BRACE, BRACE
    }
}

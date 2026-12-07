// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Set;

/**
 * Reconstructs XPath 3.1 arrow expressions ({@code =>}) mangled by the 2016 W3C
 * {@code Qt3toXSLT3converter.xsl} stylesheet (which dropped {@code =>}, {@code map:} prefixes,
 * and outer argument parentheses on {@code ArrowPostfix}).
 */
final class Qt3ArrowNormalizer {

    private static final String UNFOLDED_PREFIX = "unfolded:literal(";

    private Qt3ArrowNormalizer() {}

    static String normalize(String expr) {
        if (expr == null || expr.isEmpty()) return expr;
        return normalizeRange(expr, Qt3ArrowFunctionSplitter.collectDeclaredVars(expr));
    }

    private static String normalizeRange(String s, Set<String> declaredVars) {
        int len = s.length();
        StringBuilder out = new StringBuilder(len + 16);
        Deque<BraceKind> stack = new ArrayDeque<>();
        int i = 0;

        while (i < len) {
            char ch = s.charAt(i);
            if (ch == '\'' || ch == '"') {
                int end = Qt3ArrowFunctionSplitter.findStringLiteralEnd(s, i, ch);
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
            } else if (ch == 'm' && Qt3ArrowFunctionSplitter.startsWord(s, i, "map")
                    && Qt3ArrowFunctionSplitter.skipWs(s, i + 3) < len
                    && s.charAt(Qt3ArrowFunctionSplitter.skipWs(s, i + 3)) == '{') {
                int j = Qt3ArrowFunctionSplitter.skipWs(s, i + 3);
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
                if (j > i + 1 && j < len && Qt3ArrowFunctionSplitter.isNameStart(s.charAt(j))) {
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
        int nameEnd = Qt3ArrowFunctionSplitter.readQNameEnd(s, i + 1);
        if (nameEnd <= i + 1) return i;
        int callBoundary = Qt3ArrowFunctionSplitter.splitGluedCallArgStart(s, i + 1, nameEnd);
        String rawVar = s.substring(i + 1, callBoundary >= 0 ? callBoundary : nameEnd);
        String matchedVar = Qt3ArrowFunctionSplitter.findConcatenatedDeclaredVar(rawVar, declaredVars);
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
            int wsEnd = Qt3ArrowFunctionSplitter.skipWs(s, i);
            if (wsEnd > i && wsEnd < len && s.charAt(wsEnd) == '[') {
                int arrEnd = Qt3ArrowFunctionSplitter.findBalanced(s, wsEnd, '[', ']');
                if (arrEnd > wsEnd) {
                    out.append(" => (").append(normalizeRange(s.substring(wsEnd, arrEnd + 1), declaredVars)).append(")()");
                    return arrEnd + 1;
                }
            }
            if (s.charAt(i) == '(') {
                int parenEnd = Qt3ArrowFunctionSplitter.findBalanced(s, i, '(', ')');
                if (parenEnd > i) {
                    int next = parenEnd + 1;
                    StringBuilder sub = new StringBuilder(s.substring(i, next));
                    StringBuilder tail = new StringBuilder();
                    if (next < len && Qt3ArrowFunctionSplitter.isNameStart(s.charAt(next))) {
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
            int wsEnd = Qt3ArrowFunctionSplitter.skipWs(s, i);
            if (wsEnd < len && Qt3ArrowFunctionSplitter.isNameStart(s.charAt(wsEnd))) {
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
            } else if (nextChar == 'm' && Qt3ArrowFunctionSplitter.startsWord(s, i, "map")) {
                int j = Qt3ArrowFunctionSplitter.skipWs(s, i + 3);
                if (j < len && s.charAt(j) == '{') {
                    int mapEnd = Qt3ArrowFunctionSplitter.findBalanced(s, j, '{', '}');
                    if (mapEnd > j) {
                        out.append(" => (").append(normalizeRange(s.substring(i, mapEnd + 1), declaredVars)).append(")()");
                        return mapEnd + 1;
                    }
                }
            } else if (Qt3ArrowFunctionSplitter.isNameStart(nextChar)) {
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
        int nameEnd = Qt3ArrowFunctionSplitter.readQNameEnd(s, pos + 1);
        if (nameEnd <= pos + 1) return pos;
        int callBoundary = Qt3ArrowFunctionSplitter.splitGluedCallArgStart(s, pos + 1, nameEnd);
        String rawVar = s.substring(pos + 1, callBoundary >= 0 ? callBoundary : nameEnd);
        String matchedVar = Qt3ArrowFunctionSplitter.findConcatenatedDeclaredVar(rawVar, declaredVars);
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
        int nameEnd = Qt3ArrowFunctionSplitter.readQNameEnd(s, pos);
        if (nameEnd <= pos) return pos;
        int len = s.length();
        int callBoundary = Qt3ArrowFunctionSplitter.splitGluedCallArgStart(s, pos, nameEnd);
        if (callBoundary < 0 && nameEnd < len && s.charAt(nameEnd) == '(') {
            String rawName = s.substring(pos, nameEnd);
            if (Qt3ArrowFunctionSplitter.XPATH_KEYWORDS.contains(rawName)) return pos;
            int close = Qt3ArrowFunctionSplitter.findBalanced(s, nameEnd, '(', ')');
            if (close < 0) return pos;
            String innerArgs = normalizeRange(s.substring(nameEnd, close + 1), declaredVars);
            if (Qt3ArrowFunctionSplitter.ADJUST_TZ_FNS.contains(rawName) && "()".equals(innerArgs.trim())) {
                innerArgs = "(())";
            }
            if (Qt3ArrowFunctionSplitter.SINGLE_ARG_ONLY_FNS.contains(rawName)) {
                out.append(" => (").append(rawName).append(innerArgs).append(")()");
            } else {
                out.append(" => ").append(Qt3ArrowFunctionSplitter.qualifyMapFn(rawName, targetIsMap)).append(innerArgs);
            }
            return appendNextArrowStep(s, close + 1, false, declaredVars, out);
        }

        int effectiveEnd = callBoundary >= 0 ? callBoundary : nameEnd;
        String rawName = s.substring(pos, effectiveEnd);
        if (Qt3ArrowFunctionSplitter.XPATH_KEYWORDS.contains(rawName)) return pos;

        List<String> fnNames = Qt3ArrowFunctionSplitter.splitConcatenatedFunctions(rawName);
        if (!allowUnknown && callBoundary < 0 && rawName.indexOf(':') < 0
                && fnNames.size() == 1 && !Qt3ArrowFunctionSplitter.KNOWN_FNS.contains(rawName)) {
            return pos;
        }
        for (int idx = 0; idx < fnNames.size(); idx++) {
            String rawFn = fnNames.get(idx);
            out.append(" => ").append(Qt3ArrowFunctionSplitter.qualifyMapFn(rawFn, targetIsMap)).append('(');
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
        if (Qt3ArrowFunctionSplitter.isNameStart(c)) return parseArrowChain(s, cur, targetIsMap, false, declaredVars, out);
        return cur;
    }

    private static int parseSwallowedArgs(String s, int pos, Set<String> declaredVars, List<String> args) {
        int len = s.length();
        int cur = pos;
        while (cur < len) {
            int wsSkipped = Qt3ArrowFunctionSplitter.skipWs(s, cur);
            if (wsSkipped < len && s.charAt(wsSkipped) == '[' && wsSkipped > cur) {
                int close = Qt3ArrowFunctionSplitter.findBalanced(s, wsSkipped, '[', ']');
                if (close > wsSkipped) {
                    args.add(normalizeRange(s.substring(wsSkipped, close + 1), declaredVars));
                    cur = close + 1;
                    continue;
                }
            }
            char c = s.charAt(cur);
            if (c == '(') {
                int close = Qt3ArrowFunctionSplitter.findBalanced(s, cur, '(', ')');
                if (close < 0) break;
                args.add(normalizeRange(s.substring(cur, close + 1), declaredVars));
                cur = close + 1;
            } else if (Qt3ArrowFunctionSplitter.isNameStart(c)) {
                int qEnd = Qt3ArrowFunctionSplitter.readQNameEnd(s, cur);
                if (qEnd <= cur || qEnd >= len || s.charAt(qEnd) != '('
                        || Qt3ArrowFunctionSplitter.splitGluedCallArgStart(s, cur, qEnd) >= 0) {
                    break;
                }
                int close = Qt3ArrowFunctionSplitter.findBalanced(s, qEnd, '(', ')');
                if (close < 0) break;
                int argEnd = close + 1;
                StringBuilder argSb = new StringBuilder(normalizeRange(s.substring(cur, argEnd), declaredVars));
                if (argEnd < len && Qt3ArrowFunctionSplitter.isNameStart(s.charAt(argEnd))) {
                    int subQEnd = Qt3ArrowFunctionSplitter.readQNameEnd(s, argEnd);
                    if (subQEnd > argEnd && subQEnd < len && s.charAt(subQEnd) == '('
                            && Qt3ArrowFunctionSplitter.ADJUST_TZ_FNS.contains(s.substring(argEnd, subQEnd))) {
                        int subClose = Qt3ArrowFunctionSplitter.findBalanced(s, subQEnd, '(', ')');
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

    private enum BraceKind {
        PAREN, UNFOLDED_PAREN, BRACKET, MAP_BRACE, BRACE
    }
}

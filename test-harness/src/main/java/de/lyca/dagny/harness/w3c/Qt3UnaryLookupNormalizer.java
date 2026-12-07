// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

/**
 * Reconstructs QT3 {@code Qt3toXSLT3converter.xsl} {@code UnaryLookup} and {@code ArrowPostfix}
 * artifacts where {@code ?} or {@code =>} was dropped during XSLT 3.0 conversion.
 */
final class Qt3UnaryLookupNormalizer {

    private Qt3UnaryLookupNormalizer() {}

    static String normalize(String expr) {
        if (expr == null || expr.isEmpty()) {
            return expr;
        }
        String s = normalizeAxisGluedArrow(expr);
        s = normalizeArrayMapPredicates(s);
        s = normalizeBangLookup(s);
        return s;
    }

    private static String normalizeAxisGluedArrow(String expr) {
        int len = expr.length();
        StringBuilder sb = null;
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i < len; i++) {
            char c = expr.charAt(i);
            if (inS) {
                if (sb != null) sb.append(c);
                if (c == '\'' && i + 1 < len && expr.charAt(i + 1) == '\'') {
                    if (sb != null) sb.append('\'');
                    i++;
                } else if (c == '\'') {
                    inS = false;
                }
            } else if (inD) {
                if (sb != null) sb.append(c);
                if (c == '"' && i + 1 < len && expr.charAt(i + 1) == '"') {
                    if (sb != null) sb.append('"');
                    i++;
                } else if (c == '"') {
                    inD = false;
                }
            } else if (c == '\'') {
                inS = true;
                if (sb != null) sb.append(c);
            } else if (c == '"') {
                inD = true;
                if (sb != null) sb.append(c);
            } else if (expr.startsWith("child::", i) && (i == 0 || !isNamePart(expr.charAt(i - 1)))) {
                int nameStart = i + "child::".length();
                int nameEnd = nameStart;
                while (nameEnd < len && isNamePart(expr.charAt(nameEnd))) nameEnd++;
                int afterWs = skipWs(expr, nameEnd);
                if (nameEnd > nameStart && afterWs == len) {
                    String full = expr.substring(i + "child::".length(), nameEnd);
                    String fn = findGluedZeroArgArrowSuffix(full);
                    if (fn != null) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 8);
                            sb.append(expr, 0, i);
                        }
                        String step = full.substring(0, full.length() - fn.length());
                        sb.append("child::").append(step).append(" => ").append(fn).append("()");
                        i = nameEnd - 1;
                        continue;
                    }
                }
                if (sb != null) sb.append(c);
            } else {
                if (sb != null) sb.append(c);
            }
        }
        return sb != null ? sb.toString() : expr;
    }

    private static String findGluedZeroArgArrowSuffix(String full) {
        for (String fn : new String[]{"distinct-values", "reverse", "count", "head", "tail", "keys", "size", "sum"}) {
            if (full.length() > fn.length() && full.endsWith(fn)) {
                return fn;
            }
        }
        return null;
    }

    private static String normalizeArrayMapPredicates(String expr) {
        String current = expr;
        int len = current.length();
        StringBuilder sb = new StringBuilder(len + 16);
        boolean changed = false;
        boolean inS = false;
        boolean inD = false;
        int i = 0;
        while (i < len) {
            char c = current.charAt(i);
            if (inS) {
                sb.append(c);
                if (c == '\'' && i + 1 < len && current.charAt(i + 1) == '\'') {
                    sb.append('\'');
                    i += 2;
                } else {
                    if (c == '\'') inS = false;
                    i++;
                }
            } else if (inD) {
                sb.append(c);
                if (c == '"' && i + 1 < len && current.charAt(i + 1) == '"') {
                    sb.append('"');
                    i += 2;
                } else {
                    if (c == '"') inD = false;
                    i++;
                }
            } else if (c == '\'') {
                inS = true;
                sb.append(c);
                i++;
            } else if (c == '"') {
                inD = true;
                sb.append(c);
                i++;
            } else if (c == '[' && isArrayMapOrLookupTarget(current, i - 1)) {
                int close = findBalanced(current, i, '[', ']');
                if (close > i) {
                    String inner = current.substring(i + 1, close);
                    String rewritten = rewritePredicateBody(inner);
                    sb.append('[').append(rewritten).append(']');
                    if (!rewritten.equals(inner)) {
                        changed = true;
                    }
                    i = close + 1;
                    continue;
                }
                sb.append(c);
                i++;
            } else {
                sb.append(c);
                i++;
            }
        }
        return changed ? sb.toString() : expr;
    }

    private static String rewritePredicateBody(String rawBody) {
        String trimmed = rawBody.trim();
        if (trimmed.isEmpty() || ".".equals(trimmed) || trimmed.startsWith("?")
                || trimmed.contains(". ?") || trimmed.contains(".?")
                || trimmed.startsWith("exists(")) {
            return rawBody;
        }
        boolean outerParens = false;
        String work = trimmed;
        if (work.startsWith("(") && findBalanced(work, 0, '(', ')') == work.length() - 1) {
            outerParens = true;
            work = work.substring(1, work.length() - 1).trim();
        }
        if (work.startsWith("?")) {
            return rawBody;
        }
        int opPos = findTopLevelComparisonOp(work);
        if (opPos > 0) {
            String lhs = work.substring(0, opPos).trim();
            String rest = work.substring(opPos);
            if (!lhs.isEmpty() && !lhs.startsWith("?") && !".".equals(lhs)
                    && !lhs.contains("position(") && !lhs.contains("last(")) {
                String lookupLhs = toUnaryLookup(lhs);
                return outerParens ? "(" + lookupLhs + " " + rest + ")" : lookupLhs + " " + rest;
            }
            return rawBody;
        }
        int parenOpen = work.indexOf('(');
        if (parenOpen > 0 && isSimpleNCName(work.substring(0, parenOpen))) {
            int parenClose = findBalanced(work, parenOpen, '(', ')');
            if (parenClose > parenOpen) {
                String argsStr = work.substring(parenOpen + 1, parenClose);
                int comma = findTopLevelComma(argsStr);
                if (comma > 0) {
                    String arg0 = argsStr.substring(0, comma).trim();
                    String afterComma = argsStr.substring(comma);
                    if (arg0.startsWith("unfolded:literal(") && afterComma.contains("?")) {
                        return work.substring(0, parenOpen + 1) + "?(" + arg0 + ")" + afterComma + work.substring(parenClose);
                    }
                }
            }
        }
        return rawBody;
    }

    private static String toUnaryLookup(String lhs) {
        if ("*".equals(lhs)) {
            return "?*";
        }
        if (isSimpleNCName(lhs)) {
            return "?" + lhs;
        }
        return "?(" + lhs + ")";
    }

    private static String normalizeBangLookup(String expr) {
        int len = expr.length();
        StringBuilder sb = new StringBuilder(len + 8);
        boolean changed = false;
        boolean inS = false;
        boolean inD = false;
        int i = 0;
        while (i < len) {
            char c = expr.charAt(i);
            if (inS) {
                sb.append(c);
                if (c == '\'' && i + 1 < len && expr.charAt(i + 1) == '\'') {
                    sb.append('\'');
                    i += 2;
                } else {
                    if (c == '\'') inS = false;
                    i++;
                }
            } else if (inD) {
                sb.append(c);
                if (c == '"' && i + 1 < len && expr.charAt(i + 1) == '"') {
                    sb.append('"');
                    i += 2;
                } else {
                    if (c == '"') inD = false;
                    i++;
                }
            } else if (c == '\'') {
                inS = true;
                sb.append(c);
                i++;
            } else if (c == '"') {
                inD = true;
                sb.append(c);
                i++;
            } else if (c == '!' && !(i + 1 < len && expr.charAt(i + 1) == '=')) {
                int p = skipWs(expr, i + 1);
                if (p < len && expr.charAt(p) == '(') {
                    int close = findBalanced(expr, p, '(', ')');
                    if (close > p) {
                        String inner = expr.substring(p + 1, close).trim();
                        if ("*".equals(inner) && isArrayMapOrLookupTarget(expr, i - 1)) {
                            sb.append("! ( ?* )");
                            changed = true;
                            i = close + 1;
                            continue;
                        }
                        if (inner.startsWith("unfolded:literal(") && endsWithBangWildcard(sb)) {
                            sb.append("! ( ?(").append(inner).append(") )");
                            changed = true;
                            i = close + 1;
                            continue;
                        }
                    }
                }
                sb.append(c);
                i++;
            } else {
                sb.append(c);
                i++;
            }
        }
        return changed ? sb.toString() : expr;
    }

    private static boolean endsWithBangWildcard(StringBuilder sb) {
        String s = sb.toString();
        int p = skipWsBack(s, s.length() - 1);
        while (p >= 0 && s.charAt(p) == ')') {
            int open = findBalancedBack(s, p, '(', ')');
            if (open < 0) break;
            String inside = s.substring(open + 1, p).trim();
            if ("?*".equals(inside)) {
                return true;
            }
            p = skipWsBack(s, p - 1);
        }
        return false;
    }

    private static boolean isArrayMapOrLookupTarget(String s, int pos) {
        int p = skipWsBack(s, pos);
        if (p < 0) return false;
        if (p >= 1 && s.charAt(p) == '*' && s.charAt(p - 1) == '?') {
            return true;
        }
        if (s.charAt(p) == ')') {
            int open = findBalancedBack(s, p, '(', ')');
            if (open < 0) return false;
            return isSequenceOfArraysOrMaps(s.substring(open + 1, p));
        }
        return false;
    }

    private static boolean isSequenceOfArraysOrMaps(String inside) {
        String t = inside.trim();
        while (t.startsWith("(") && findBalanced(t, 0, '(', ')') == t.length() - 1) {
            t = t.substring(1, t.length() - 1).trim();
        }
        if (t.isEmpty()) return false;
        int start = 0;
        int len = t.length();
        int count = 0;
        int dP = 0;
        int dB = 0;
        int dC = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i <= len; i++) {
            boolean atEnd = i == len;
            char c = atEnd ? ',' : t.charAt(i);
            if (!atEnd) {
                if (inS) {
                    if (c == '\'' && i + 1 < len && t.charAt(i + 1) == '\'') i++;
                    else if (c == '\'') inS = false;
                    continue;
                } else if (inD) {
                    if (c == '"' && i + 1 < len && t.charAt(i + 1) == '"') i++;
                    else if (c == '"') inD = false;
                    continue;
                } else if (c == '\'') { inS = true; continue; }
                else if (c == '"') { inD = true; continue; }
                else if (c == '(') { dP++; continue; }
                else if (c == ')') { dP--; continue; }
                else if (c == '[') { dB++; continue; }
                else if (c == ']') { dB--; continue; }
                else if (c == '{') { dC++; continue; }
                else if (c == '}') { dC--; continue; }
            }
            if ((atEnd || (c == ',' && dP == 0 && dB == 0 && dC == 0))) {
                String item = t.substring(start, i).trim();
                if (!isSingleArrayOrMapItem(item)) return false;
                count++;
                start = i + 1;
            }
        }
        return count > 0;
    }

    private static boolean isSingleArrayOrMapItem(String item) {
        if (item.startsWith("[") && item.endsWith("]")) {
            return findBalanced(item, 0, '[', ']') == item.length() - 1;
        }
        if (item.startsWith("map")) {
            int j = skipWs(item, 3);
            if (j < item.length() && item.charAt(j) == '{') {
                return findBalanced(item, j, '{', '}') == item.length() - 1;
            }
        }
        return false;
    }

    private static int findTopLevelComparisonOp(String s) {
        int len = s.length();
        int dP = 0;
        int dB = 0;
        int dC = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (inS) {
                if (c == '\'' && i + 1 < len && s.charAt(i + 1) == '\'') i++;
                else if (c == '\'') inS = false;
            } else if (inD) {
                if (c == '"' && i + 1 < len && s.charAt(i + 1) == '"') i++;
                else if (c == '"') inD = false;
            } else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == '(') dP++;
            else if (c == ')') dP--;
            else if (c == '[') dB++;
            else if (c == ']') dB--;
            else if (c == '{') dC++;
            else if (c == '}') dC--;
            else if (dP == 0 && dB == 0 && dC == 0) {
                if (c == '=' && (i == 0 || s.charAt(i - 1) != ':' && s.charAt(i - 1) != '!' && s.charAt(i - 1) != '<' && s.charAt(i - 1) != '>')
                        && (i + 1 >= len || s.charAt(i + 1) != '>')) {
                    return i;
                }
                if ((c == '!' && i + 1 < len && s.charAt(i + 1) == '=') || c == '<' || c == '>') {
                    return i;
                }
                for (String kw : new String[]{"eq", "ne", "lt", "le", "gt", "ge"}) {
                    if (s.startsWith(kw, i)
                            && (i == 0 || !isNamePart(s.charAt(i - 1)))
                            && (i + kw.length() >= len || !isNamePart(s.charAt(i + kw.length())))) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }

    private static int findTopLevelComma(String s) {
        int dP = 0;
        int dB = 0;
        int dC = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inS) {
                if (c == '\'' && i + 1 < s.length() && s.charAt(i + 1) == '\'') i++;
                else if (c == '\'') inS = false;
            } else if (inD) {
                if (c == '"' && i + 1 < s.length() && s.charAt(i + 1) == '"') i++;
                else if (c == '"') inD = false;
            } else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == '(') dP++;
            else if (c == ')') dP--;
            else if (c == '[') dB++;
            else if (c == ']') dB--;
            else if (c == '{') dC++;
            else if (c == '}') dC--;
            else if (c == ',' && dP == 0 && dB == 0 && dC == 0) return i;
        }
        return -1;
    }

    private static boolean isSimpleNCName(String s) {
        if (s.isEmpty()) return false;
        char c0 = s.charAt(0);
        if (!((c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || c0 == '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            if (!isNamePart(s.charAt(i))) return false;
        }
        return true;
    }

    private static boolean isNamePart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static int skipWsBack(String s, int i) {
        while (i >= 0 && Character.isWhitespace(s.charAt(i))) i--;
        return i;
    }

    private static int findBalanced(String s, int openPos, char openCh, char closeCh) {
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

    private static int findBalancedBack(String s, int closePos, char openCh, char closeCh) {
        int depth = 0;
        boolean inS = false;
        boolean inD = false;
        for (int i = closePos; i >= 0; i--) {
            char c = s.charAt(i);
            if (inS) {
                if (c == '\'' && i - 1 >= 0 && s.charAt(i - 1) == '\'') i--;
                else if (c == '\'') inS = false;
            } else if (inD) {
                if (c == '"' && i - 1 >= 0 && s.charAt(i - 1) == '"') i--;
                else if (c == '"') inD = false;
            } else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == closeCh) depth++;
            else if (c == openCh && --depth == 0) return i;
        }
        return -1;
    }
}

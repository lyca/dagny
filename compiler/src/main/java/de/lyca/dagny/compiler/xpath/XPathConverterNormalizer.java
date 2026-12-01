package de.lyca.dagny.compiler.xpath;

import java.util.Map;

/**
 * Normalizes QT3 {@code Qt3toXSLT3converter.xsl} {@code unfolded:literal(...)} artifacts
 * before ANTLR lexing and parsing.
 */
final class XPathConverterNormalizer {

    private static final String QT3_UNFOLDED_NS = "http://www.w3.org/QT3/unfolded";
    private static final String UNFOLDED_PREFIX = "unfolded:literal(";

    private XPathConverterNormalizer() {}

    static String normalize(String xpathExpr, Map<String, String> namespaces) {
        if (xpathExpr == null) {
            return xpathExpr;
        }
        boolean isQt3Unfolded = namespaces != null && QT3_UNFOLDED_NS.equals(namespaces.get("unfolded"));
        boolean hasUnfoldedLiteral = xpathExpr.contains("unfolded:literal");
        if (!hasUnfoldedLiteral && !isQt3Unfolded) {
            return xpathExpr;
        }
        String normalized = hasUnfoldedLiteral ? normalizeUnfoldedFunctionRefs(xpathExpr) : xpathExpr;
        if (isQt3Unfolded && normalized.indexOf('&') >= 0) {
            normalized = unescapeUnfoldedStringLiterals(normalized);
        }
        if (isQt3Unfolded) {
            normalized = XPathUnaryLookupNormalizer.normalize(normalized);
            normalized = XPathArrowNormalizer.normalize(normalized);
        }
        return normalized;
    }

    private static String normalizeUnfoldedFunctionRefs(String xpathExpr) {
        int len = xpathExpr.length();
        StringBuilder sb = null;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < len; i++) {
            char ch = xpathExpr.charAt(i);
            char next = (i + 1 < len) ? xpathExpr.charAt(i + 1) : '\0';
            if (inSingleQuote) {
                if (sb != null) sb.append(ch);
                if (ch == '\'') {
                    if (next == '\'') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inSingleQuote = false;
                    }
                }
            } else if (inDoubleQuote) {
                if (sb != null) sb.append(ch);
                if (ch == '"') {
                    if (next == '"') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inDoubleQuote = false;
                    }
                }
            } else if (ch == '\'') {
                inSingleQuote = true;
                if (sb != null) sb.append(ch);
            } else if (ch == '"') {
                inDoubleQuote = true;
                if (sb != null) sb.append(ch);
            } else if (ch == '#') {
                int j = i + 1;
                while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                if (xpathExpr.startsWith(UNFOLDED_PREFIX, j)) {
                    j += UNFOLDED_PREFIX.length();
                    while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                    int digitsStart = j;
                    while (j < len && xpathExpr.charAt(j) >= '0' && xpathExpr.charAt(j) <= '9') j++;
                    int digitsEnd = j;
                    while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                    if (digitsEnd > digitsStart && j < len && xpathExpr.charAt(j) == ')') {
                        if (sb == null) {
                            sb = new StringBuilder(len);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append('#').append(xpathExpr, digitsStart, digitsEnd);
                        i = j;
                        continue;
                    }
                }
                if (sb != null) sb.append(ch);
            } else if (ch == '?') {
                int j = i + 1;
                while (j < len && Character.isWhitespace(xpathExpr.charAt(j))) j++;
                if (xpathExpr.startsWith(UNFOLDED_PREFIX, j)) {
                    int close = findBalancedParenClose(xpathExpr, j + UNFOLDED_PREFIX.length() - 1);
                    if (close > j) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 8);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append("?(").append(xpathExpr, j, close + 1).append(')');
                        i = close;
                        continue;
                    }
                } else if (j < len && xpathExpr.charAt(j) == '$') {
                    int varEnd = findLookupVarEnd(xpathExpr, j + 1);
                    if (varEnd > j + 1) {
                        if (sb == null) {
                            sb = new StringBuilder(len + 8);
                            sb.append(xpathExpr, 0, i);
                        }
                        sb.append("?(").append(xpathExpr, j, varEnd).append(')');
                        i = varEnd - 1;
                        continue;
                    }
                }
                if (sb != null) sb.append(ch);
            } else {
                if (sb != null) sb.append(ch);
            }
        }
        return sb != null ? sb.toString() : xpathExpr;
    }

    private static String unescapeUnfoldedStringLiterals(String expr) {
        int len = expr.length();
        StringBuilder sb = null;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < len; i++) {
            char ch = expr.charAt(i);
            char next = (i + 1 < len) ? expr.charAt(i + 1) : '\0';
            if (inSingle) {
                if (sb != null) sb.append(ch);
                if (ch == '\'') {
                    if (next == '\'') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inSingle = false;
                    }
                }
            } else if (inDouble) {
                if (sb != null) sb.append(ch);
                if (ch == '"') {
                    if (next == '"') {
                        if (sb != null) sb.append(next);
                        i++;
                    } else {
                        inDouble = false;
                    }
                }
            } else if (ch == '\'') {
                inSingle = true;
                if (sb != null) sb.append(ch);
            } else if (ch == '"') {
                inDouble = true;
                if (sb != null) sb.append(ch);
            } else if (ch == 'u' && expr.startsWith(UNFOLDED_PREFIX, i)) {
                int j = i + UNFOLDED_PREFIX.length();
                while (j < len && Character.isWhitespace(expr.charAt(j))) j++;
                if (j < len && (expr.charAt(j) == '"' || expr.charAt(j) == '\'')) {
                    char quote = expr.charAt(j);
                    int strEnd = findStringLiteralEnd(expr, j, quote);
                    if (strEnd > j) {
                        int k = strEnd + 1;
                        while (k < len && Character.isWhitespace(expr.charAt(k))) k++;
                        if (k < len && expr.charAt(k) == ')') {
                            String rawInner = expr.substring(j + 1, strEnd);
                            if (rawInner.indexOf('&') >= 0) {
                                String decoded = decodeXmlEntitiesInLiteral(rawInner, quote);
                                if (!decoded.equals(rawInner)) {
                                    if (sb == null) {
                                        sb = new StringBuilder(len);
                                        sb.append(expr, 0, i);
                                    }
                                    sb.append(expr, i, j + 1).append(decoded).append(quote);
                                    i = strEnd;
                                    continue;
                                }
                            }
                        }
                    }
                }
                if (sb != null) sb.append(ch);
            } else {
                if (sb != null) sb.append(ch);
            }
        }
        return sb != null ? sb.toString() : expr;
    }

    private static int findStringLiteralEnd(String s, int openQuotePos, char quote) {
        int len = s.length();
        for (int i = openQuotePos + 1; i < len; i++) {
            if (s.charAt(i) == quote) {
                if (i + 1 < len && s.charAt(i + 1) == quote) {
                    i++;
                } else {
                    return i;
                }
            }
        }
        return -1;
    }

    private static String decodeXmlEntitiesInLiteral(String raw, char quote) {
        StringBuilder out = new StringBuilder(raw.length());
        int len = raw.length();
        for (int i = 0; i < len; i++) {
            char c = raw.charAt(i);
            if (c == quote && i + 1 < len && raw.charAt(i + 1) == quote) {
                out.append(quote).append(quote);
                i++;
                continue;
            }
            if (c == '&') {
                int semi = raw.indexOf(';', i + 1);
                if (semi > i + 1 && semi - i <= 12) {
                    String ref = raw.substring(i + 1, semi);
                    int cp = resolveXmlEntityCodePoint(ref);
                    if (cp >= 0) {
                        if (cp == quote) {
                            out.append(quote).append(quote);
                        } else {
                            out.appendCodePoint(cp);
                        }
                        i = semi;
                        continue;
                    }
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    private static int resolveXmlEntityCodePoint(String ref) {
        return switch (ref) {
            case "lt" -> '<';
            case "gt" -> '>';
            case "amp" -> '&';
            case "quot" -> '"';
            case "apos" -> '\'';
            default -> {
                if (ref.startsWith("#x") || ref.startsWith("#X")) {
                    try {
                        int cp = Integer.parseInt(ref.substring(2), 16);
                        yield Character.isValidCodePoint(cp) ? cp : -1;
                    } catch (NumberFormatException e) {
                        yield -1;
                    }
                } else if (ref.startsWith("#")) {
                    try {
                        int cp = Integer.parseInt(ref.substring(1), 10);
                        yield Character.isValidCodePoint(cp) ? cp : -1;
                    } catch (NumberFormatException e) {
                        yield -1;
                    }
                }
                yield -1;
            }
        };
    }

    private static int findBalancedParenClose(String s, int openPos) {
        int depth = 0;
        boolean inS = false, inD = false;
        for (int i = openPos; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inS) { if (c == '\'') inS = false; }
            else if (inD) { if (c == '"') inD = false; }
            else if (c == '\'') inS = true;
            else if (c == '"') inD = true;
            else if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    private static int findLookupVarEnd(String s, int start) {
        if (start >= s.length()) return start;
        if (s.startsWith("Q{", start)) {
            int brace = s.indexOf('}', start + 2);
            if (brace < 0) return start;
            start = brace + 1;
        }
        int j = start;
        while (j < s.length()) {
            char c = s.charAt(j);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':') j++;
            else break;
        }
        return j;
    }
}

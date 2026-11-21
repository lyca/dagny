package de.lyca.dagny.runtime.fn.regex;

import java.lang.Character.UnicodeBlock;
import java.util.Set;
import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Property tables, character class constants, quantifier helpers, and comment-mode whitespace
 * preprocessing for {@link XPathRegexTranslator}.
 */
public final class XPathRegexProperties {

    public static final String NAME_START_CHARS =
        ":A-Z_a-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u02FF\\u0370-\\u037D\\u037F-\\u1FFF" +
        "\\u200C-\\u200D\\u2070-\\u218F\\u2C00-\\u2FEF\\u3001-\\uD7FF\\uF900-\\uFDCF\\uFDF0-\\uFFFD" +
        "\\x{10000}-\\x{EFFFF}";

    public static final String NAME_CHARS =
        NAME_START_CHARS + "\\-.0-9\\u00B7\\u0300-\\u036F\\u203F-\\u2040";

    private static final String PRIVATE_USE_RANGES =
        "\\uE000-\\uF8FF\\x{F0000}-\\x{FFFFD}\\x{100000}-\\x{10FFFD}";

    private static final Set<String> VALID_CATEGORIES = Set.of(
        "L", "Lu", "Ll", "Lt", "Lm", "Lo",
        "M", "Mn", "Mc", "Me",
        "N", "Nd", "Nl", "No",
        "P", "Pc", "Pd", "Ps", "Pe", "Pi", "Pf", "Po",
        "Z", "Zs", "Zl", "Zp",
        "S", "Sm", "Sc", "Sk", "So",
        "C", "Cc", "Cf", "Co", "Cn"
    );

    private XPathRegexProperties() {}

    /**
     * Strips XML whitespace (#x9, #xA, #xD, #x20) outside character class expressions [...]
     * as specified by the XPath 3.1 'x' regex flag.
     */
    public static String stripCommentsWhitespace(String regex) {
        StringBuilder sb = new StringBuilder(regex.length());
        int len = regex.length();
        int inCharClass = 0;
        boolean escaped = false;
        boolean prevUnescapedHyphen = false;

        for (int i = 0; i < len; i++) {
            char c = regex.charAt(i);
            if (inCharClass == 0) {
                if (isXmlWhitespace(c)) {
                    continue;
                }
                sb.append(c);
                if (escaped) {
                    escaped = false;
                } else if (c == '\\') {
                    escaped = true;
                } else if (c == '[') {
                    inCharClass++;
                    prevUnescapedHyphen = false;
                }
            } else {
                sb.append(c);
                if (escaped) {
                    escaped = false;
                    prevUnescapedHyphen = false;
                } else if (c == '\\') {
                    escaped = true;
                    prevUnescapedHyphen = false;
                } else if (c == '[') {
                    if (prevUnescapedHyphen) {
                        inCharClass++;
                    }
                    prevUnescapedHyphen = false;
                } else if (c == ']') {
                    inCharClass--;
                    prevUnescapedHyphen = false;
                } else {
                    prevUnescapedHyphen = (c == '-');
                }
            }
        }
        return sb.toString();
    }

    private static boolean isXmlWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    public static String translateProperty(String prop, boolean negated, boolean insideCharClass, boolean caseInsensitive) {
        if (prop == null || prop.isEmpty()) {
            throw new XsltDynamicError("FORX0002", "Empty Unicode property escape in XPath regex");
        }
        if ("IsPrivateUse".equals(prop)) {
            if (insideCharClass) {
                return negated ? "[^" + PRIVATE_USE_RANGES + "]" : PRIVATE_USE_RANGES;
            }
            return negated ? "[^" + PRIVATE_USE_RANGES + "]" : "[" + PRIVATE_USE_RANGES + "]";
        }
        if (VALID_CATEGORIES.contains(prop)) {
            String escaped = "\\" + (negated ? 'P' : 'p') + "{" + prop + "}";
            if (!insideCharClass && caseInsensitive) {
                return "(?-i:" + escaped + ")";
            }
            return escaped;
        }
        if (prop.startsWith("Is")) {
            String blockCandidate = prop.substring(2);
            if (!isValidBlockToken(blockCandidate)) {
                throw new XsltDynamicError("FORX0002", "Invalid Unicode block name in XPath regex: " + prop);
            }
            UnicodeBlock ub = resolveUnicodeBlock(blockCandidate);
            if (ub == null) {
                throw new XsltDynamicError("FORX0002", "Unknown Unicode block name in XPath regex: " + prop);
            }
            return "\\" + (negated ? 'P' : 'p') + "{In" + ub + "}";
        }
        throw new XsltDynamicError("FORX0002", "Invalid or unsupported property escape '\\" + (negated ? 'P' : 'p') + "{" + prop + "}'");
    }

    private static boolean isValidBlockToken(String s) {
        if (s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public static UnicodeBlock resolveUnicodeBlock(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return UnicodeBlock.forName(name);
        } catch (IllegalArgumentException e) {
            String cleaned = name.replace("-", "");
            try {
                return UnicodeBlock.forName(cleaned);
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }

    static boolean isMetacharacter(char c) {
        return c == '\\' || c == '|' || c == '.' || c == '-' || c == '^'
                || c == '?' || c == '*' || c == '+' || c == '{' || c == '}'
                || c == '(' || c == ')' || c == '[' || c == ']' || c == '$';
    }

    static boolean isValidQuantifier(String content) {
        if (content.isEmpty()) {
            return false;
        }
        int comma = content.indexOf(',');
        if (comma == -1) {
            return isDigits(content);
        }
        String minStr = content.substring(0, comma);
        String maxStr = content.substring(comma + 1);
        if (!isDigits(minStr)) {
            return false;
        }
        if (maxStr.isEmpty()) {
            return true;
        }
        if (!isDigits(maxStr)) {
            return false;
        }
        try {
            return Integer.parseInt(minStr) <= Integer.parseInt(maxStr);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }
}

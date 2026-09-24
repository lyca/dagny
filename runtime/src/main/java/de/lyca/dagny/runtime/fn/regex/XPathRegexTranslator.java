package de.lyca.dagny.runtime.fn.regex;

import java.lang.Character.UnicodeBlock;
import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Translates W3C XPath / XQuery / XSLT regular expressions to Java regular expressions.
 * Handles Unicode block translation (\p{Is...} -> \p{In...}), character class escapes (\c, \i),
 * character class subtraction (-[...]), and validates XPath regex syntax constraints.
 */
public final class XPathRegexTranslator {

    private static final String NAME_START_CHARS =
        ":A-Z_a-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u02FF\\u0370-\\u037D\\u037F-\\u1FFF" +
        "\\u200C-\\u200D\\u2070-\\u218F\\u2C00-\\u2FEF\\u3001-\\uD7FF\\uF900-\\uFDCF\\uFDF0-\\uFFFD" +
        "\\x{10000}-\\x{EFFFF}";

    private static final String NAME_CHARS =
        NAME_START_CHARS + "\\-.0-9\\u00B7\\u0300-\\u036F\\u203F-\\u2040";

    private XPathRegexTranslator() {}

    /**
     * Translates an XPath/XQuery/XSLT regular expression to a Java-compatible regular expression.
     */
    public static String translate(String xpathRegex) {
        if (xpathRegex == null || xpathRegex.isEmpty()) {
            return xpathRegex;
        }

        StringBuilder sb = new StringBuilder(xpathRegex.length() + 32);
        int len = xpathRegex.length();
        int inCharClass = 0;
        int parenDepth = 0;
        boolean canQuantify = false;
        boolean canMakeReluctant = false;

        for (int i = 0; i < len; i++) {
            char c = xpathRegex.charAt(i);

            if (c == '\\') {
                if (i + 1 >= len) {
                    throw new XsltDynamicError("FORX0002", "Dangling escape '\\' at end of regex");
                }
                char next = xpathRegex.charAt(i + 1);

                // Invalid escapes: u, x, 0, a, e
                if (next == 'u' || next == 'x' || next == '0' || next == 'a' || next == 'e') {
                    throw new XsltDynamicError("FORX0002", "Invalid escape sequence '\\" + next + "' in XPath regex");
                }

                // Property escapes \p{...} / \P{...}
                if ((next == 'p' || next == 'P') && i + 2 < len && xpathRegex.charAt(i + 2) == '{') {
                    int close = xpathRegex.indexOf('}', i + 3);
                    if (close == -1) {
                        throw new XsltDynamicError("FORX0002", "Unclosed property escape '\\" + next + "{'");
                    }
                    String propName = xpathRegex.substring(i + 3, close).trim();
                    String translatedProp = translateProperty(propName);
                    sb.append('\\').append(next).append('{').append(translatedProp).append('}');
                    i = close;
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                }

                // XML Name characters: \i, \I, \c, \C
                if (next == 'i') {
                    if (inCharClass > 0) {
                        sb.append(NAME_START_CHARS);
                    } else {
                        sb.append('[').append(NAME_START_CHARS).append(']');
                    }
                    i++;
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'I') {
                    if (inCharClass > 0) {
                        sb.append("&&[^[").append(NAME_START_CHARS).append("]]");
                    } else {
                        sb.append("[^").append(NAME_START_CHARS).append(']');
                    }
                    i++;
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'c') {
                    if (inCharClass > 0) {
                        sb.append(NAME_CHARS);
                    } else {
                        sb.append('[').append(NAME_CHARS).append(']');
                    }
                    i++;
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'C') {
                    if (inCharClass > 0) {
                        sb.append("&&[^[").append(NAME_CHARS).append("]]");
                    } else {
                        sb.append("[^").append(NAME_CHARS).append(']');
                    }
                    i++;
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                }

                sb.append(c).append(next);
                i++;
                canQuantify = (inCharClass == 0);
                canMakeReluctant = false;
                continue;
            }

            if (inCharClass > 0) {
                // Inside character class [...]
                if (c == '[') {
                    // In XML Schema regex, '[' inside character class is only allowed in '-[' (subtraction)
                    throw new XsltDynamicError("FORX0002", "Unescaped '[' inside character class");
                } else if (c == ']') {
                    inCharClass--;
                    sb.append(']');
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                } else if (c == '-' && i + 1 < len && xpathRegex.charAt(i + 1) == '[') {
                    // Character class subtraction: -[
                    if (i + 2 < len && xpathRegex.charAt(i + 2) == '^') {
                        // -[^...]: subtracting a complement is intersection with the set: &&[
                        sb.append("&&[");
                        i += 2; // skip '-' and '[' and '^'
                    } else {
                        // -[...]: subtracting a set: &&[^
                        sb.append("&&[^");
                        i++; // skip '-' and '['
                    }
                    inCharClass++;
                    continue;
                } else {
                    sb.append(c);
                    continue;
                }
            }

            // Outside character class
            if (c == '[') {
                inCharClass++;
                sb.append('[');
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == ']') {
                throw new XsltDynamicError("FORX0002", "Unmatched ']' in regex");
            } else if (c == '(') {
                if (i + 1 < len && xpathRegex.charAt(i + 1) == '?') {
                    throw new XsltDynamicError("FORX0002", "(? is not allowed in XPath regex");
                }
                parenDepth++;
                sb.append('(');
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == ')') {
                if (parenDepth == 0) {
                    throw new XsltDynamicError("FORX0002", "Unmatched ')' in regex");
                }
                parenDepth--;
                sb.append(')');
                canQuantify = true;
                canMakeReluctant = false;
                continue;
            } else if (c == '|') {
                sb.append('|');
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == '^' || c == '$') {
                sb.append(c);
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == '?') {
                if (canMakeReluctant) {
                    sb.append('?');
                    canMakeReluctant = false;
                    canQuantify = false;
                } else if (canQuantify) {
                    sb.append('?');
                    canMakeReluctant = true;
                    canQuantify = false;
                } else {
                    throw new XsltDynamicError("FORX0002", "Quantifier '?' without preceding atom");
                }
                continue;
            } else if (c == '*' || c == '+') {
                if (!canQuantify) {
                    throw new XsltDynamicError("FORX0002", "Quantifier '" + c + "' without preceding atom");
                }
                sb.append(c);
                canMakeReluctant = true;
                canQuantify = false;
                continue;
            } else if (c == '{') {
                // Check if valid quantifier {n} or {n,m} or {n,}
                int close = xpathRegex.indexOf('}', i + 1);
                if (close != -1 && isValidQuantifier(xpathRegex.substring(i + 1, close))) {
                    if (!canQuantify) {
                        throw new XsltDynamicError("FORX0002", "Quantifier '{...}' without preceding atom");
                    }
                    sb.append(xpathRegex, i, close + 1);
                    i = close;
                    canMakeReluctant = true;
                    canQuantify = false;
                    continue;
                } else {
                    throw new XsltDynamicError("FORX0002", "Lone or invalid '{' in XPath regex");
                }
            } else if (c == '}') {
                throw new XsltDynamicError("FORX0002", "Unmatched '}' in regex");
            } else {
                sb.append(c);
                canQuantify = true;
                canMakeReluctant = false;
            }
        }

        if (inCharClass != 0) {
            throw new XsltDynamicError("FORX0002", "Unclosed character class '['");
        }
        if (parenDepth != 0) {
            throw new XsltDynamicError("FORX0002", "Unclosed parenthesis '('");
        }

        return sb.toString();
    }

    private static boolean isValidQuantifier(String content) {
        if (content.isEmpty()) return false;
        int comma = content.indexOf(',');
        if (comma == -1) {
            return isDigits(content);
        }
        String first = content.substring(0, comma);
        String second = content.substring(comma + 1);
        if (!isDigits(first)) return false;
        if (second.isEmpty()) return true; // {n,}
        if (!isDigits(second)) return false;
        try {
            return Integer.parseInt(first) <= Integer.parseInt(second);
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isDigits(String s) {
        if (s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static String translateProperty(String prop) {
        if (prop.startsWith("Is")) {
            String blockCandidate = prop.substring(2);
            UnicodeBlock ub = resolveUnicodeBlock(blockCandidate);
            if (ub != null) {
                return "In" + ub.toString();
            }
        } else if (prop.startsWith("In")) {
            String blockCandidate = prop.substring(2);
            UnicodeBlock ub = resolveUnicodeBlock(blockCandidate);
            if (ub != null) {
                return "In" + ub.toString();
            }
        }
        return prop;
    }

    /**
     * Resolves a block name according to W3C XML Schema / XPath rules to a Java UnicodeBlock.
     */
    public static UnicodeBlock resolveUnicodeBlock(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return UnicodeBlock.forName(name);
        } catch (IllegalArgumentException e) {
            if ("PrivateUse".equalsIgnoreCase(name) || "PrivateUseArea".equalsIgnoreCase(name)) {
                return UnicodeBlock.PRIVATE_USE_AREA;
            }
            String cleaned = name.replace("-", "").replace("_", "");
            try {
                return UnicodeBlock.forName(cleaned);
            } catch (IllegalArgumentException ex) {
                return null;
            }
        }
    }
}

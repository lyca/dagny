package de.lyca.dagny.runtime.fn.regex;

import java.lang.Character.UnicodeBlock;

/**
 * Translates W3C XPath / XQuery / XSLT regular expressions to Java regular expressions.
 * Handles Unicode block translation (\p{Is...} -> \p{In...}), character class escapes, etc.
 */
public final class XPathRegexTranslator {

    private XPathRegexTranslator() {}

    /**
     * Translates an XPath/XQuery/XSLT regular expression to a Java-compatible regular expression.
     */
    public static String translate(String xpathRegex) {
        if (xpathRegex == null || xpathRegex.isEmpty()) {
            return xpathRegex;
        }

        StringBuilder sb = new StringBuilder(xpathRegex.length() + 16);
        int len = xpathRegex.length();
        int i = 0;

        while (i < len) {
            char c = xpathRegex.charAt(i);
            if (c == '\\' && i + 1 < len) {
                char next = xpathRegex.charAt(i + 1);
                if ((next == 'p' || next == 'P') && i + 2 < len && xpathRegex.charAt(i + 2) == '{') {
                    int close = xpathRegex.indexOf('}', i + 3);
                    if (close != -1) {
                        String propName = xpathRegex.substring(i + 3, close).trim();
                        String translatedProp = translateProperty(propName);
                        sb.append('\\').append(next).append('{').append(translatedProp).append('}');
                        i = close + 1;
                        continue;
                    }
                }
                sb.append(c);
                sb.append(next);
                i += 2;
                continue;
            }
            sb.append(c);
            i++;
        }

        return sb.toString();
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

package de.lyca.dagny.runtime.fn.regex;

import java.lang.Character.UnicodeBlock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Pattern;
import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Translates W3C XPath / XQuery / XSLT regular expressions to Java regular expressions.
 * Handles Unicode block translation (\p{Is...} -> \p{In...}), character class escapes (\c, \i, \w, \d, \s),
 * character class subtraction (-[...]), anchor semantics (^, $), non-capturing groups (?:...),
 * back-reference validation, and enforces strict XPath regex syntax constraints (FORX0002).
 */
public final class XPathRegexTranslator {

    private static final String NAME_START_CHARS =
        ":A-Z_a-z\\u00C0-\\u00D6\\u00D8-\\u00F6\\u00F8-\\u02FF\\u0370-\\u037D\\u037F-\\u1FFF" +
        "\\u200C-\\u200D\\u2070-\\u218F\\u2C00-\\u2FEF\\u3001-\\uD7FF\\uF900-\\uFDCF\\uFDF0-\\uFFFD" +
        "\\x{10000}-\\x{EFFFF}";

    private static final String NAME_CHARS =
        NAME_START_CHARS + "\\-.0-9\\u00B7\\u0300-\\u036F\\u203F-\\u2040";

    private static final class CharClassFrame {
        final int startIdxInSb;
        boolean hasSubtraction;
        int charCountBeforeSub;
        boolean lastAtomWasMultiChar;
        boolean sawHyphenForRange;

        CharClassFrame(int startIdxInSb) {
            this.startIdxInSb = startIdxInSb;
            this.hasSubtraction = false;
            this.charCountBeforeSub = 0;
            this.lastAtomWasMultiChar = false;
            this.sawHyphenForRange = false;
        }
    }

    private XPathRegexTranslator() {}

    /**
     * Translates an XPath/XQuery/XSLT regular expression with default flags (0).
     */
    public static String translate(String xpathRegex) {
        return translate(xpathRegex, 0);
    }

    /**
     * Translates an XPath/XQuery/XSLT regular expression with the specified flags.
     */
    public static String translate(String xpathRegex, int flags) {
        if (xpathRegex == null || xpathRegex.isEmpty()) {
            return xpathRegex;
        }

        boolean multiline = (flags & Pattern.MULTILINE) != 0;
        StringBuilder sb = new StringBuilder(xpathRegex.length() + 32);
        int len = xpathRegex.length();
        int inCharClass = 0;
        int parenDepth = 0;
        int closedCapturingGroups = 0;
        Deque<Boolean> groupStack = new ArrayDeque<>();
        Deque<CharClassFrame> classStack = new ArrayDeque<>();
        boolean canQuantify = false;
        boolean canMakeReluctant = false;

        for (int i = 0; i < len; i++) {
            char c = xpathRegex.charAt(i);

            if (c == '\\') {
                if (i + 1 >= len) {
                    throw new XsltDynamicError("FORX0002", "Dangling escape '\\' at end of regex");
                }
                char next = xpathRegex.charAt(i + 1);

                if (inCharClass > 0) {
                    CharClassFrame curFrame = classStack.peek();
                    // Escapes inside character class
                    if (next >= '0' && next <= '9') {
                        throw new XsltDynamicError("FORX0002", "Back-reference or octal escape '\\" + next + "' not allowed inside character class");
                    }

                    boolean isMultiChar = (next == 'p' || next == 'P' || next == 'd' || next == 'D' ||
                                           next == 's' || next == 'S' || next == 'w' || next == 'W' ||
                                           next == 'i' || next == 'I' || next == 'c' || next == 'C');
                    if (isMultiChar) {
                        if (curFrame.sawHyphenForRange) {
                            throw new XsltDynamicError("FORX0002", "Character class cannot be used as a range endpoint");
                        }
                        curFrame.lastAtomWasMultiChar = true;
                    } else {
                        curFrame.sawHyphenForRange = false;
                        curFrame.lastAtomWasMultiChar = false;
                    }

                    if (next == 'p' || next == 'P') {
                        if (i + 2 < len && xpathRegex.charAt(i + 2) == '{') {
                            int close = xpathRegex.indexOf('}', i + 3);
                            if (close == -1) {
                                throw new XsltDynamicError("FORX0002", "Unclosed property escape '\\" + next + "{'");
                            }
                            String propName = xpathRegex.substring(i + 3, close).trim();
                            if (isPrivateUseProperty(propName)) {
                                if (next == 'p') {
                                    sb.append("\\p{InPrivate_Use_Area}\\p{InSupplementary_Private_Use_Area_A}\\p{InSupplementary_Private_Use_Area_B}");
                                } else {
                                    sb.append("&&[^\\p{InPrivate_Use_Area}\\p{InSupplementary_Private_Use_Area_A}\\p{InSupplementary_Private_Use_Area_B}]");
                                }
                            } else {
                                String translatedProp = translateProperty(propName);
                                sb.append('\\').append(next).append('{').append(translatedProp).append('}');
                            }
                            i = close;
                            if (!curFrame.hasSubtraction) curFrame.charCountBeforeSub++;
                            continue;
                        } else {
                            throw new XsltDynamicError("FORX0002", "Invalid property escape '\\" + next + "'");
                        }
                    } else if (next == 'd') {
                        sb.append("\\p{Nd}");
                    } else if (next == 'D') {
                        sb.append("\\P{Nd}");
                    } else if (next == 's') {
                        sb.append("\\s");
                    } else if (next == 'S') {
                        sb.append("\\S");
                    } else if (next == 'w') {
                        sb.append("[^\\p{P}\\p{Z}\\p{C}]");
                    } else if (next == 'W') {
                        sb.append("\\p{P}\\p{Z}\\p{C}");
                    } else if (next == 'i') {
                        sb.append(NAME_START_CHARS);
                    } else if (next == 'I') {
                        sb.append("&&[^[").append(NAME_START_CHARS).append("]]");
                    } else if (next == 'c') {
                        sb.append(NAME_CHARS);
                    } else if (next == 'C') {
                        sb.append("&&[^[").append(NAME_CHARS).append("]]");
                    } else if (next == 'n' || next == 'r' || next == 't') {
                        sb.append('\\').append(next);
                    } else if (isMetacharacter(next)) {
                        sb.append('\\').append(next);
                    } else {
                        throw new XsltDynamicError("FORX0002", "Invalid escape sequence '\\" + next + "' inside character class");
                    }
                    i++;
                    if (!curFrame.hasSubtraction) curFrame.charCountBeforeSub++;
                    continue;
                }

                // Outside character class
                if (next >= '1' && next <= '9') {
                    // Back-reference: read all consecutive digits
                    int dEnd = i + 1;
                    while (dEnd < len && Character.isDigit(xpathRegex.charAt(dEnd))) {
                        dEnd++;
                    }
                    String digits = xpathRegex.substring(i + 1, dEnd);
                    int fullNum = -1;
                    try {
                        fullNum = Integer.parseInt(digits);
                    } catch (NumberFormatException ignored) {}

                    if (fullNum > 0 && fullNum <= closedCapturingGroups) {
                        sb.append('\\').append(digits);
                        i = dEnd - 1;
                        canQuantify = true;
                        canMakeReluctant = false;
                        continue;
                    }

                    int firstDigit = digits.charAt(0) - '0';
                    if (firstDigit > 0 && firstDigit <= closedCapturingGroups) {
                        sb.append('\\').append(firstDigit);
                        i++; // consume first digit only
                        canQuantify = true;
                        canMakeReluctant = false;
                        continue;
                    }

                    throw new XsltDynamicError("FORX0002", "Invalid back-reference '\\" + digits + "': group does not exist or not yet closed");
                }

                // Property escapes \p{...} / \P{...}
                if (next == 'p' || next == 'P') {
                    if (i + 2 < len && xpathRegex.charAt(i + 2) == '{') {
                        int close = xpathRegex.indexOf('}', i + 3);
                        if (close == -1) {
                            throw new XsltDynamicError("FORX0002", "Unclosed property escape '\\" + next + "{'");
                        }
                        String propName = xpathRegex.substring(i + 3, close).trim();
                        if (isPrivateUseProperty(propName)) {
                            if (next == 'p') {
                                sb.append("[\\p{InPrivate_Use_Area}\\p{InSupplementary_Private_Use_Area_A}\\p{InSupplementary_Private_Use_Area_B}]");
                            } else {
                                sb.append("[^\\p{InPrivate_Use_Area}\\p{InSupplementary_Private_Use_Area_A}\\p{InSupplementary_Private_Use_Area_B}]");
                            }
                        } else {
                            String translatedProp = translateProperty(propName);
                            sb.append('\\').append(next).append('{').append(translatedProp).append('}');
                        }
                        i = close;
                        canQuantify = true;
                        canMakeReluctant = false;
                        continue;
                    } else {
                        throw new XsltDynamicError("FORX0002", "Invalid property escape '\\" + next + "'");
                    }
                }

                // Predefined character class escapes
                if (next == 'd') {
                    sb.append("\\p{Nd}");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'D') {
                    sb.append("\\P{Nd}");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 's') {
                    sb.append("\\s");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'S') {
                    sb.append("\\S");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'w') {
                    sb.append("[^\\p{P}\\p{Z}\\p{C}]");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'W') {
                    sb.append("[\\p{P}\\p{Z}\\p{C}]");
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'i') {
                    sb.append('[').append(NAME_START_CHARS).append(']');
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'I') {
                    sb.append("[^").append(NAME_START_CHARS).append(']');
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'c') {
                    sb.append('[').append(NAME_CHARS).append(']');
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'C') {
                    sb.append("[^").append(NAME_CHARS).append(']');
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (next == 'n' || next == 'r' || next == 't') {
                    sb.append('\\').append(next);
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else if (isMetacharacter(next)) {
                    sb.append('\\').append(next);
                    i++;
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                } else {
                    throw new XsltDynamicError("FORX0002", "Invalid escape sequence '\\" + next + "' in XPath regex");
                }
            }

            if (inCharClass > 0) {
                // Inside character class [...]
                if (c == '[') {
                    throw new XsltDynamicError("FORX0002", "Unescaped '[' inside character class");
                } else if (c == ']') {
                    inCharClass--;
                    classStack.pop();
                    sb.append(']');
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                    continue;
                } else if (c == '-' && i + 1 < len && xpathRegex.charAt(i + 1) == '[') {
                    // Character class subtraction: -[
                    CharClassFrame curFrame = classStack.peek();
                    if (curFrame.charCountBeforeSub == 0) {
                        throw new XsltDynamicError("FORX0002", "Character class subtraction requires non-empty class before '-['");
                    }
                    if (!curFrame.hasSubtraction) {
                        sb.insert(curFrame.startIdxInSb, '[');
                        sb.append(']');
                        curFrame.hasSubtraction = true;
                    }
                    if (i + 2 < len && xpathRegex.charAt(i + 2) == '^') {
                        // -[^...]: subtracting a complement is intersection with the set: &&[
                        sb.append("&&[");
                        int subStart = sb.length() - 1;
                        i += 2; // skip '-', '[', '^'
                        classStack.push(new CharClassFrame(subStart));
                    } else {
                        // -[...]: subtracting a set: &&[^
                        sb.append("&&[^");
                        int subStart = sb.length() - 2;
                        i += 1; // skip '-', '['
                        classStack.push(new CharClassFrame(subStart));
                    }
                    inCharClass++;
                    continue;
                } else if (c == '-') {
                    CharClassFrame curFrame = classStack.peek();
                    boolean isLeading = (curFrame.charCountBeforeSub == 0);
                    boolean isTrailing = (i + 1 < len && xpathRegex.charAt(i + 1) == ']');
                    if (!isLeading && !isTrailing) {
                        if (curFrame.lastAtomWasMultiChar || curFrame.sawHyphenForRange) {
                            throw new XsltDynamicError("FORX0002", "Character class cannot be used as a range endpoint");
                        }
                        curFrame.sawHyphenForRange = true;
                    }
                    if (!curFrame.hasSubtraction) {
                        curFrame.charCountBeforeSub++;
                    }
                    sb.append('-');
                    continue;
                } else {
                    sb.append(c);
                    CharClassFrame curFrame = classStack.peek();
                    curFrame.sawHyphenForRange = false;
                    curFrame.lastAtomWasMultiChar = false;
                    if (!curFrame.hasSubtraction) {
                        curFrame.charCountBeforeSub++;
                    }
                    continue;
                }
            }

            // Outside character class
            if (c == '[') {
                int startPos = sb.length();
                sb.append('[');
                if (i + 1 < len && xpathRegex.charAt(i + 1) == '^') {
                    sb.append('^');
                    i++;
                }
                classStack.push(new CharClassFrame(startPos));
                inCharClass++;
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == ']') {
                throw new XsltDynamicError("FORX0002", "Unmatched ']' in regex");
            } else if (c == '(') {
                if (i + 1 < len && xpathRegex.charAt(i + 1) == '?') {
                    if (i + 2 < len && xpathRegex.charAt(i + 2) == ':') {
                        // Non-capturing group in XPath 3.0: (?:...)
                        sb.append("(?:");
                        i += 2;
                        groupStack.push(false);
                        parenDepth++;
                        canQuantify = false;
                        canMakeReluctant = false;
                        continue;
                    } else {
                        throw new XsltDynamicError("FORX0002", "Invalid group syntax '(?' in XPath regex");
                    }
                }
                parenDepth++;
                groupStack.push(true);
                sb.append('(');
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == ')') {
                if (parenDepth == 0) {
                    throw new XsltDynamicError("FORX0002", "Unmatched ')' in regex");
                }
                parenDepth--;
                if (groupStack.pop()) {
                    closedCapturingGroups++;
                }
                sb.append(')');
                canQuantify = true;
                canMakeReluctant = false;
                continue;
            } else if (c == '|') {
                sb.append('|');
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == '^') {
                if (multiline) {
                    sb.append('^');
                } else {
                    sb.append("\\A");
                }
                canQuantify = false;
                canMakeReluctant = false;
                continue;
            } else if (c == '$') {
                if (multiline) {
                    sb.append('$');
                } else {
                    sb.append("\\z");
                }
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
            throw new XsltDynamicError("FORX0002", "Unclosed parenthesis");
        }

        return sb.toString();
    }

    private static boolean isMetacharacter(char c) {
        return c == '\\' || c == '|' || c == '.' || c == '-' || c == '^' ||
               c == '?' || c == '*' || c == '+' || c == '{' || c == '}' ||
               c == '(' || c == ')' || c == '[' || c == ']' || c == '$';
    }

    private static boolean isValidQuantifier(String content) {
        if (content.isEmpty()) return false;
        int comma = content.indexOf(',');
        if (comma == -1) {
            return isDigits(content);
        }
        String minStr = content.substring(0, comma).trim();
        String maxStr = content.substring(comma + 1).trim();
        if (!isDigits(minStr)) return false;
        if (maxStr.isEmpty()) return true; // {n,}
        if (!isDigits(maxStr)) return false;
        try {
            int min = Integer.parseInt(minStr);
            int max = Integer.parseInt(maxStr);
            return min <= max;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) return false;
        }
        return true;
    }

    private static String translateProperty(String prop) {
        if (prop.startsWith("Is") || prop.startsWith("In")) {
            String blockCandidate = prop.substring(2);
            UnicodeBlock ub = resolveUnicodeBlock(blockCandidate);
            if (ub != null) {
                return "In" + ub.toString();
            }
        }
        return prop;
    }

    private static boolean isPrivateUseProperty(String prop) {
        if (prop == null) return false;
        String p = prop;
        if (p.startsWith("Is") || p.startsWith("is") || p.startsWith("In") || p.startsWith("in")) {
            p = p.substring(2);
        }
        return "PrivateUse".equalsIgnoreCase(p) || "PrivateUseArea".equalsIgnoreCase(p);
    }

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

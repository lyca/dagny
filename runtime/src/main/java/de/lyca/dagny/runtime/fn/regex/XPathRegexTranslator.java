// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn.regex;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.regex.Pattern;
import de.lyca.dagny.runtime.error.XsltDynamicError;

/**
 * Translates W3C XPath / XQuery / XSLT regular expressions to Java regular expressions.
 * Handles Unicode block/category validation, character class escapes (\c, \i, \w, \d, \s),
 * character class subtraction (-[...]), anchor semantics (^, $), 'x' flag whitespace stripping,
 * back-reference validation, and enforces strict XPath regex syntax constraints (FORX0002).
 */
public final class XPathRegexTranslator {

    private static final class CharClassFrame {
        final int startIdxInSb;
        boolean hasSubtraction;
        int charCountBeforeSub;
        boolean lastAtomWasMultiChar;
        boolean sawHyphenForRange;
        boolean lastAtomCompletedRange;
        int rangeStartCp = -1;

        CharClassFrame(int startIdxInSb) {
            this.startIdxInSb = startIdxInSb;
        }
    }

    private XPathRegexTranslator() {}

    public static String translate(String xpathRegex) {
        return translate(xpathRegex, 0);
    }

    public static String translate(String xpathRegex, int flags) {
        if (xpathRegex == null || xpathRegex.isEmpty()) {
            return xpathRegex;
        }
        String effective = (flags & Pattern.COMMENTS) != 0
                ? XPathRegexProperties.stripCommentsWhitespace(xpathRegex)
                : xpathRegex;
        if (effective.isEmpty()) {
            return effective;
        }

        boolean multiline = (flags & Pattern.MULTILINE) != 0;
        boolean dotAll = (flags & Pattern.DOTALL) != 0;
        boolean caseInsensitive = (flags & Pattern.CASE_INSENSITIVE) != 0;
        StringBuilder sb = new StringBuilder(effective.length() + 32);
        int len = effective.length();
        int inCharClass = 0;
        int nextGroupId = 1;
        Deque<Integer> groupStack = new ArrayDeque<>();
        BitSet closedGroups = new BitSet();
        Deque<CharClassFrame> classStack = new ArrayDeque<>();
        boolean canQuantify = false;
        boolean canMakeReluctant = false;

        for (int i = 0; i < len; i++) {
            char c = effective.charAt(i);

            if (c == '\\') {
                if (i + 1 >= len) {
                    throw new XsltDynamicError("FORX0002", "Dangling escape '\\' at end of regex");
                }
                char next = effective.charAt(i + 1);

                if (inCharClass > 0) {
                    i = handleInClassEscape(effective, i, next, len, classStack.peek(), sb, caseInsensitive);
                    continue;
                }

                if (next >= '1' && next <= '9') {
                    i = handleBackReference(effective, i, len, nextGroupId - 1, closedGroups, sb);
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                }

                if (next == 'p' || next == 'P') {
                    i = handleOutsidePropertyEscape(effective, i, next, len, sb, caseInsensitive);
                    canQuantify = true;
                    canMakeReluctant = false;
                    continue;
                }

                appendOutsideEscape(next, sb);
                i++;
                canQuantify = true;
                canMakeReluctant = false;
                continue;
            }

            if (inCharClass > 0) {
                CharClassFrame curFrame = classStack.peek();
                if (c == '[') {
                    throw new XsltDynamicError("FORX0002", "Unescaped '[' inside character class");
                } else if (c == ']') {
                    if (curFrame.sawHyphenForRange) {
                        throw new XsltDynamicError("FORX0002", "Incomplete character range before ']'");
                    }
                    if (curFrame.charCountBeforeSub == 0 && !curFrame.hasSubtraction) {
                        throw new XsltDynamicError("FORX0002", "Empty character class '[]' is not allowed");
                    }
                    inCharClass--;
                    classStack.pop();
                    sb.append(']');
                    canQuantify = (inCharClass == 0);
                    canMakeReluctant = false;
                } else if (c == '-' && i + 1 < len && effective.charAt(i + 1) == '[') {
                    if (curFrame.sawHyphenForRange) {
                        throw new XsltDynamicError("FORX0002", "Incomplete character range before '-['");
                    }
                    if (curFrame.charCountBeforeSub == 0) {
                        throw new XsltDynamicError("FORX0002", "Character class subtraction requires non-empty class before '-['");
                    }
                    if (!curFrame.hasSubtraction) {
                        sb.insert(curFrame.startIdxInSb, '[');
                        sb.append(']');
                        curFrame.hasSubtraction = true;
                    }
                    if (i + 2 < len && effective.charAt(i + 2) == '^') {
                        sb.append("&&[");
                        int subStart = sb.length() - 1;
                        i += 2;
                        classStack.push(new CharClassFrame(subStart));
                    } else {
                        sb.append("&&[^");
                        int subStart = sb.length() - 2;
                        i += 1;
                        classStack.push(new CharClassFrame(subStart));
                    }
                    inCharClass++;
                } else if (c == '-') {
                    handleInClassHyphen(effective, i, len, curFrame, sb);
                } else {
                    int cp = c;
                    if (Character.isHighSurrogate(c) && i + 1 < len && Character.isLowSurrogate(effective.charAt(i + 1))) {
                        char low = effective.charAt(i + 1);
                        cp = Character.toCodePoint(c, low);
                        sb.append(c).append(low);
                        i++;
                    } else {
                        sb.append(c);
                    }
                    recordSingleCharInClass(curFrame, cp, sb, caseInsensitive);
                }
                continue;
            }

            if (c == '[') {
                int startPos = sb.length();
                sb.append('[');
                if (i + 1 < len && effective.charAt(i + 1) == '^') {
                    sb.append('^');
                    i++;
                }
                classStack.push(new CharClassFrame(startPos));
                inCharClass++;
                canQuantify = false;
                canMakeReluctant = false;
            } else if (c == ']') {
                throw new XsltDynamicError("FORX0002", "Unmatched ']' in regex");
            } else if (c == '(') {
                if (i + 1 < len && effective.charAt(i + 1) == '?') {
                    if (i + 2 < len && effective.charAt(i + 2) == ':') {
                        sb.append("(?:");
                        i += 2;
                        groupStack.push(-1);
                    } else {
                        throw new XsltDynamicError("FORX0002", "Invalid group syntax '(?' in XPath regex");
                    }
                } else {
                    groupStack.push(nextGroupId++);
                    sb.append('(');
                }
                canQuantify = false;
                canMakeReluctant = false;
            } else if (c == ')') {
                if (groupStack.isEmpty()) {
                    throw new XsltDynamicError("FORX0002", "Unmatched ')' in regex");
                }
                int gid = groupStack.pop();
                if (gid > 0) {
                    closedGroups.set(gid);
                }
                sb.append(')');
                canQuantify = true;
                canMakeReluctant = false;
            } else if (c == '|') {
                sb.append('|');
                canQuantify = false;
                canMakeReluctant = false;
            } else if (c == '^') {
                sb.append(multiline ? "(?:\\A|^)" : "(?:\\A)");
                canQuantify = true;
                canMakeReluctant = false;
            } else if (c == '$') {
                sb.append(multiline ? "(?:$)" : "(?:\\z)");
                canQuantify = true;
                canMakeReluctant = false;
            } else if (c == '.') {
                sb.append(dotAll ? "." : "[^\\n\\r]");
                canQuantify = true;
                canMakeReluctant = false;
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
            } else if (c == '*' || c == '+') {
                if (!canQuantify) {
                    throw new XsltDynamicError("FORX0002", "Quantifier '" + c + "' without preceding atom");
                }
                sb.append(c);
                canMakeReluctant = true;
                canQuantify = false;
            } else if (c == '{') {
                int close = effective.indexOf('}', i + 1);
                if (close != -1 && XPathRegexProperties.isValidQuantifier(effective.substring(i + 1, close))) {
                    if (!canQuantify) {
                        throw new XsltDynamicError("FORX0002", "Quantifier '{...}' without preceding atom");
                    }
                    sb.append(effective, i, close + 1);
                    i = close;
                    canMakeReluctant = true;
                    canQuantify = false;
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
        if (!groupStack.isEmpty()) {
            throw new XsltDynamicError("FORX0002", "Unclosed parenthesis");
        }
        return sb.toString();
    }

    private static int handleInClassEscape(
            String regex, int i, char next, int len, CharClassFrame curFrame, StringBuilder sb, boolean caseInsensitive
    ) {
        if (next >= '0' && next <= '9') {
            throw new XsltDynamicError("FORX0002", "Back-reference or octal escape '\\" + next + "' not allowed inside character class");
        }
        boolean isMultiChar = (next == 'p' || next == 'P' || next == 'd' || next == 'D'
                || next == 's' || next == 'S' || next == 'w' || next == 'W'
                || next == 'i' || next == 'I' || next == 'c' || next == 'C');
        if (isMultiChar) {
            if (curFrame.sawHyphenForRange) {
                throw new XsltDynamicError("FORX0002", "Character class cannot be used as a range endpoint");
            }
            curFrame.lastAtomWasMultiChar = true;
            curFrame.lastAtomCompletedRange = false;
            if (next == 'p' || next == 'P') {
                if (i + 2 >= len || regex.charAt(i + 2) != '{') {
                    throw new XsltDynamicError("FORX0002", "Invalid property escape '\\" + next + "'");
                }
                int close = regex.indexOf('}', i + 3);
                if (close == -1) {
                    throw new XsltDynamicError("FORX0002", "Unclosed property escape '\\" + next + "{'");
                }
                String propName = regex.substring(i + 3, close);
                sb.append(XPathRegexProperties.translateProperty(propName, next == 'P', true, caseInsensitive));
                if (!curFrame.hasSubtraction) {
                    curFrame.charCountBeforeSub++;
                }
                return close;
            }
            switch (next) {
                case 'd' -> sb.append(Unicode6Categories.translateCategory("Nd", false, true, false));
                case 'D' -> sb.append(Unicode6Categories.translateCategory("Nd", true, true, false));
                case 's' -> sb.append(" \\t\\n\\r");
                case 'S' -> sb.append("[^ \\t\\n\\r]");
                case 'w' -> sb.append(Unicode6Categories.wordCharClass());
                case 'W' -> sb.append(Unicode6Categories.nonWordCharClass(true));
                case 'i' -> sb.append(XPathRegexProperties.NAME_START_CHARS);
                case 'I' -> sb.append("[^").append(XPathRegexProperties.NAME_START_CHARS).append(']');
                case 'c' -> sb.append(XPathRegexProperties.NAME_CHARS);
                case 'C' -> sb.append("[^").append(XPathRegexProperties.NAME_CHARS).append(']');
                default -> {}
            }
            if (!curFrame.hasSubtraction) {
                curFrame.charCountBeforeSub++;
            }
            return i + 1;
        }

        int cp;
        if (next == 'n') {
            cp = '\n';
            sb.append("\\n");
        } else if (next == 'r') {
            cp = '\r';
            sb.append("\\r");
        } else if (next == 't') {
            cp = '\t';
            sb.append("\\t");
        } else if (XPathRegexProperties.isMetacharacter(next)) {
            cp = next;
            sb.append('\\').append(next);
        } else {
            throw new XsltDynamicError("FORX0002", "Invalid escape sequence '\\" + next + "' inside character class");
        }
        recordSingleCharInClass(curFrame, cp, sb, caseInsensitive);
        return i + 1;
    }

    private static void handleInClassHyphen(String regex, int i, int len, CharClassFrame curFrame, StringBuilder sb) {
        boolean isLeading = (curFrame.charCountBeforeSub == 0 && !curFrame.hasSubtraction);
        boolean isTrailing = (i + 1 < len && regex.charAt(i + 1) == ']');
        if (curFrame.sawHyphenForRange) {
            throw new XsltDynamicError("FORX0002", "Double hyphen '--' not allowed in character class");
        }
        if (!isLeading && !isTrailing && !curFrame.lastAtomCompletedRange) {
            if (curFrame.lastAtomWasMultiChar) {
                throw new XsltDynamicError("FORX0002", "Character class cannot be used as a range endpoint");
            }
            curFrame.sawHyphenForRange = true;
            curFrame.lastAtomCompletedRange = false;
            sb.append('-');
        } else {
            // Leading, trailing, or immediately following a completed range (XSD 1.1 Bug 21425): literal hyphen.
            curFrame.rangeStartCp = '-';
            curFrame.lastAtomWasMultiChar = false;
            curFrame.lastAtomCompletedRange = false;
            sb.append("\\-");
        }
        if (!curFrame.hasSubtraction) {
            curFrame.charCountBeforeSub++;
        }
    }

    private static void recordSingleCharInClass(CharClassFrame curFrame, int cp, StringBuilder sb, boolean caseInsensitive) {
        if (curFrame.sawHyphenForRange) {
            if (curFrame.rangeStartCp > cp) {
                throw new XsltDynamicError("FORX0002", "Invalid character range: start codepoint exceeds end codepoint");
            }
            if (caseInsensitive && ((curFrame.rangeStartCp <= 'K' && 'K' <= cp) || (curFrame.rangeStartCp <= 'k' && 'k' <= cp))) {
                sb.append("\\u212A");
            }
            curFrame.sawHyphenForRange = false;
            curFrame.lastAtomCompletedRange = true;
        } else {
            curFrame.rangeStartCp = cp;
            curFrame.lastAtomCompletedRange = false;
        }
        curFrame.lastAtomWasMultiChar = false;
        if (!curFrame.hasSubtraction) {
            curFrame.charCountBeforeSub++;
        }
    }

    private static int handleBackReference(
            String regex, int i, int len, int totalOpenedGroups, BitSet closedGroups, StringBuilder sb
    ) {
        int dEnd = i + 1;
        while (dEnd < len && regex.charAt(dEnd) >= '0' && regex.charAt(dEnd) <= '9') {
            dEnd++;
        }
        String digits = regex.substring(i + 1, dEnd);
        for (int pLen = digits.length(); pLen >= 1; pLen--) {
            String prefix = digits.substring(0, pLen);
            int num;
            try {
                num = Integer.parseInt(prefix);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (num > 0 && num <= totalOpenedGroups) {
                if (!closedGroups.get(num)) {
                    throw new XsltDynamicError("FORX0002", "Invalid back-reference '\\" + prefix + "': group not yet closed");
                }
                sb.append('\\').append(prefix);
                if (pLen < digits.length()) {
                    sb.append("(?:)");
                }
                return i + pLen;
            }
        }
        throw new XsltDynamicError("FORX0002", "Invalid back-reference '\\" + digits + "': group does not exist");
    }

    private static int handleOutsidePropertyEscape(
            String regex, int i, char next, int len, StringBuilder sb, boolean caseInsensitive
    ) {
        if (i + 2 >= len || regex.charAt(i + 2) != '{') {
            throw new XsltDynamicError("FORX0002", "Invalid property escape '\\" + next + "'");
        }
        int close = regex.indexOf('}', i + 3);
        if (close == -1) {
            throw new XsltDynamicError("FORX0002", "Unclosed property escape '\\" + next + "{'");
        }
        String propName = regex.substring(i + 3, close);
        sb.append(XPathRegexProperties.translateProperty(propName, next == 'P', false, caseInsensitive));
        return close;
    }

    private static void appendOutsideEscape(char next, StringBuilder sb) {
        switch (next) {
            case 'd' -> sb.append(Unicode6Categories.translateCategory("Nd", false, false, false));
            case 'D' -> sb.append(Unicode6Categories.translateCategory("Nd", true, false, false));
            case 's' -> sb.append("[ \\t\\n\\r]");
            case 'S' -> sb.append("[^ \\t\\n\\r]");
            case 'w' -> sb.append(Unicode6Categories.wordCharClass());
            case 'W' -> sb.append(Unicode6Categories.nonWordCharClass(false));
            case 'i' -> sb.append('[').append(XPathRegexProperties.NAME_START_CHARS).append(']');
            case 'I' -> sb.append("[^").append(XPathRegexProperties.NAME_START_CHARS).append(']');
            case 'c' -> sb.append('[').append(XPathRegexProperties.NAME_CHARS).append(']');
            case 'C' -> sb.append("[^").append(XPathRegexProperties.NAME_CHARS).append(']');
            case 'n', 'r', 't' -> sb.append('\\').append(next);
            default -> {
                if (XPathRegexProperties.isMetacharacter(next)) {
                    sb.append('\\').append(next);
                } else {
                    throw new XsltDynamicError("FORX0002", "Invalid escape sequence '\\" + next + "' in XPath regex");
                }
            }
        }
    }
}

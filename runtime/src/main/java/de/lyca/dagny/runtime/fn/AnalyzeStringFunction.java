// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.fn.regex.XPathRegexProperties;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Implements XPath 3.1 {@code fn:analyze-string($input as xs:string?, $pattern as xs:string[, $flags as xs:string])}.
 */
public final class AnalyzeStringFunction {

    private static final String FN_URI = FunctionRegistry.FN_URI;

    private AnalyzeStringFunction() {}

    public static Sequence analyzeString(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        String input = extractOptionalString(inputSeq, "first");
        String regexStr = extractRequiredString(patternSeq, "second");
        String flagsStr = extractFlagsString(flagsSeq);

        int flags = StringFunctions.parseRegexFlagString(flagsStr);
        boolean isQuote = (flags & Pattern.LITERAL) != 0;
        int compileFlags = (flags & ~Pattern.COMMENTS) | Pattern.UNIX_LINES;

        Pattern pattern;
        try {
            if (isQuote) {
                pattern = Pattern.compile(regexStr, compileFlags);
            } else {
                String translated = XPathRegexTranslator.translate(regexStr, flags);
                pattern = Pattern.compile(translated, compileFlags);
            }
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FORX0002", "Invalid regular expression in fn:analyze-string(): " + regexStr, e);
        }

        if (pattern.matcher("").matches()) {
            throw new XsltDynamicError("FORX0003", "Regular expression in fn:analyze-string() must not match a zero-length string: " + regexStr);
        }

        String groupRegex = (!isQuote && (flags & Pattern.COMMENTS) != 0)
                ? XPathRegexProperties.stripCommentsWhitespace(regexStr)
                : regexStr;
        int[] parentOf = isQuote ? new int[1] : computeGroupParents(groupRegex);

        Controller ctrl = Controller.current();
        NamePool pool = ctrl != null ? ctrl.namePool() : NamePool.getDefault();
        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);

        int rootId = builder.startRootElement("", FN_URI, "analyze-string-result");
        builder.addNamespaceDeclaration(rootId, "", FN_URI);

        Matcher m = pattern.matcher(input);
        int lastEnd = 0;
        while (m.find()) {
            if (m.start() > lastEnd) {
                emitNonMatch(builder, input.substring(lastEnd, m.start()));
            }
            emitMatch(builder, input, m, parentOf);
            lastEnd = m.end();
        }
        if (lastEnd < input.length()) {
            emitNonMatch(builder, input.substring(lastEnd));
        }

        builder.endElement();
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, rootId);
    }

    private static String extractOptionalString(Sequence seq, String argPos) {
        if (seq == null || seq.isEmpty()) {
            return "";
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "The " + argPos + " argument of fn:analyze-string() cannot contain more than one item");
        }
        return BuiltInFunctions.requireStringOrUntyped(seq);
    }

    private static String extractRequiredString(Sequence seq, String argPos) {
        if (seq == null || seq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "The " + argPos + " argument of fn:analyze-string() cannot be empty");
        }
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "The " + argPos + " argument of fn:analyze-string() cannot contain more than one item");
        }
        return BuiltInFunctions.requireStringOrUntyped(seq);
    }

    private static String extractFlagsString(Sequence flagsSeq) {
        if (flagsSeq == null) {
            return "";
        }
        if (flagsSeq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "The third argument ($flags) of fn:analyze-string() cannot be an empty sequence");
        }
        if (flagsSeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "The third argument ($flags) of fn:analyze-string() cannot contain more than one item");
        }
        return BuiltInFunctions.requireStringOrUntyped(flagsSeq);
    }

    private static void emitNonMatch(FlatNodeStoreBuilder builder, String text) {
        builder.startElement("", FN_URI, "non-match");
        if (!text.isEmpty()) {
            builder.addText(text);
        }
        builder.endElement();
    }

    private static void emitMatch(FlatNodeStoreBuilder builder, String input, Matcher m, int[] parentOf) {
        builder.startElement("", FN_URI, "match");
        emitGroupContents(builder, input, m, 0, m.start(), m.end(), parentOf);
        builder.endElement();
    }

    private static void emitGroupContents(FlatNodeStoreBuilder builder, String input, Matcher m,
                                          int parentGroup, int rangeStart, int rangeEnd, int[] parentOf) {
        int maxGroup = Math.min(m.groupCount(), parentOf.length - 1);
        List<Integer> children = null;
        for (int g = 1; g <= maxGroup; g++) {
            if (parentOf[g] == parentGroup && m.start(g) != -1) {
                int gs = m.start(g);
                int ge = m.end(g);
                if (gs >= rangeStart && ge <= rangeEnd) {
                    if (children == null) {
                        children = new ArrayList<>();
                    }
                    children.add(g);
                }
            }
        }
        if (children == null) {
            if (rangeEnd > rangeStart) {
                builder.addText(input.substring(rangeStart, rangeEnd));
            }
            return;
        }
        children.sort(Comparator.comparingInt((Integer g) -> m.start(g)).thenComparingInt(g -> g));
        int cursor = rangeStart;
        for (int g : children) {
            int gs = m.start(g);
            int ge = m.end(g);
            if (gs < cursor) {
                continue;
            }
            if (gs > cursor) {
                builder.addText(input.substring(cursor, gs));
            }
            builder.startElement("", FN_URI, "group");
            builder.addAttribute("", "", "nr", Integer.toString(g));
            emitGroupContents(builder, input, m, g, gs, ge, parentOf);
            builder.endElement();
            cursor = ge;
        }
        if (cursor < rangeEnd) {
            builder.addText(input.substring(cursor, rangeEnd));
        }
    }

    private static int[] computeGroupParents(String regex) {
        List<Integer> parents = new ArrayList<>();
        parents.add(0); // index 0 unused
        Deque<Integer> openCapturing = new ArrayDeque<>();
        Deque<Boolean> allGroups = new ArrayDeque<>();
        int inCharClass = 0;
        int len = regex.length();

        for (int i = 0; i < len; i++) {
            char c = regex.charAt(i);
            if (c == '\\') {
                i++;
                continue;
            }
            if (inCharClass > 0) {
                if (c == ']') {
                    inCharClass--;
                } else if (c == '-' && i + 1 < len && regex.charAt(i + 1) == '[') {
                    inCharClass++;
                    i++;
                }
                continue;
            }
            if (c == '[') {
                inCharClass++;
            } else if (c == '(') {
                if (i + 2 < len && regex.charAt(i + 1) == '?' && regex.charAt(i + 2) == ':') {
                    allGroups.push(false);
                    i += 2;
                } else {
                    int gNum = parents.size();
                    int parent = openCapturing.isEmpty() ? 0 : openCapturing.peek();
                    parents.add(parent);
                    openCapturing.push(gNum);
                    allGroups.push(true);
                }
            } else if (c == ')') {
                if (!allGroups.isEmpty() && allGroups.pop()) {
                    if (!openCapturing.isEmpty()) {
                        openCapturing.pop();
                    }
                }
            }
        }

        int[] result = new int[parents.size()];
        for (int i = 0; i < parents.size(); i++) {
            result[i] = parents.get(i);
        }
        return result;
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.TransformComparisonHelper;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationContext;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.contains;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.endsWith;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.formatDoubleForXPath;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.formatFloatForXPath;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.requireStringOrUntyped;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.resolveCollation;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.startsWith;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.substring;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.substringAfter;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.substringBefore;

public final class StringFunctions {
    private StringFunctions() {}

    // --- String Functions ---
    public static Sequence string(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        if (seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new XsltTypeError("XPTY0004", "fn:string called with sequence of more than one item in non-backwards-compatible mode");
        }
        Item item = seq.head();
        if (item instanceof DoubleValue dv) {
            return StringValue.of(formatDoubleForXPath(dv.value()));
        } else if (item instanceof FloatValue fv) {
            return StringValue.of(formatFloatForXPath(fv.value()));
        }
        return StringValue.of(item.stringValue());
    }

    public static String formatDoubleForXPath(double value) {
        return DoubleValue.format(value);
    }

    public static String formatFloatForXPath(float value) {
        return FloatValue.format(value);
    }

    public static Sequence concat(Sequence... seqs) {
        StringBuilder sb = new StringBuilder();
        for (Sequence seq : seqs) {
            if (seq == null || seq.isEmpty()) {
                continue;
            }
            Sequence atom = XdmCoercion.atomize(seq);
            if (atom.isEmpty()) {
                continue;
            }
            if (atom.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
                throw new XsltTypeError("XPTY0004", "Argument to fn:concat cannot contain more than one item");
            }
            sb.append(atom.head().stringValue());
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq) {
        return substring(strSeq, startSeq, null);
    }

    private static double xpathRound(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return v;
        return Math.floor(v + 0.5);
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq, Sequence lenSeq) {
        if (strSeq == null || strSeq.isEmpty() || startSeq == null || startSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        if (lenSeq != null && lenSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = BuiltInFunctions.toString(strSeq);
        int totalCodePoints = str.codePointCount(0, str.length());
        if (totalCodePoints == 0) {
            return StringValue.EMPTY;
        }

        double startVal = BuiltInFunctions.toDouble(startSeq);
        if (Double.isNaN(startVal)) {
            return StringValue.EMPTY;
        }
        double s = xpathRound(startVal);
        if (Double.isNaN(s)) {
            return StringValue.EMPTY;
        }

        double endVal;
        if (lenSeq == null) {
            endVal = Double.POSITIVE_INFINITY;
        } else {
            double lenVal = BuiltInFunctions.toDouble(lenSeq);
            if (Double.isNaN(lenVal)) {
                return StringValue.EMPTY;
            }
            double l = xpathRound(lenVal);
            if (Double.isNaN(l)) {
                return StringValue.EMPTY;
            }
            endVal = s + l;
            if (Double.isNaN(endVal)) {
                return StringValue.EMPTY;
            }
        }

        int pStart = (s <= 1.0) ? 1 : (s > totalCodePoints ? totalCodePoints + 1 : (int) s);
        int pEnd = (endVal > totalCodePoints) ? totalCodePoints : (endVal <= 1.0 ? 0 : (int) endVal - 1);
        if (pStart > pEnd) {
            return StringValue.EMPTY;
        }

        int startOffset = str.offsetByCodePoints(0, pStart - 1);
        int endOffset = str.offsetByCodePoints(startOffset, pEnd - pStart + 1);
        return StringValue.of(str.substring(startOffset, endOffset));
    }

    public static Collation resolveCollation(Sequence collationSeq) {
        if (collationSeq == null || collationSeq.isEmpty()) {
            return CollationRegistry.getCollation(CollationContext.getDefaultCollation());
        }
        String uri = collationSeq.head().stringValue();
        return CollationRegistry.getCollation(uri);
    }

    public static Sequence defaultCollation() {
        return StringValue.of(CollationContext.getDefaultCollation());
    }

    public static Sequence compare(Sequence s1, Sequence s2) {
        return compareImpl(s1, s2, null, false);
    }

    public static Sequence compare(Sequence s1, Sequence s2, Sequence collationSeq) {
        return compareImpl(s1, s2, collationSeq, true);
    }

    private static Sequence compareImpl(Sequence s1, Sequence s2, Sequence collationSeq, boolean hasCollation) {
        Collation collation;
        if (hasCollation) {
            if (collationSeq == null || collationSeq.isEmpty()) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:compare cannot be empty");
            }
            Sequence atomColl = XdmCoercion.atomize(collationSeq);
            if (atomColl.size() != 1) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:compare must be a single xs:string");
            }
            Item ch = atomColl.head();
            if (!(ch instanceof StringValue || ch instanceof UntypedAtomic || ch instanceof AnyUriValue || ch instanceof DoeStringValue)) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:compare must be xs:string");
            }
            collation = CollationRegistry.getCollation(ch.stringValue());
        } else {
            collation = resolveCollation(null);
        }
        boolean empty1 = s1 == null || s1.isEmpty();
        boolean empty2 = s2 == null || s2.isEmpty();
        String str1 = empty1 ? null : BuiltInFunctions.requireStringOrUntyped(s1);
        String str2 = empty2 ? null : BuiltInFunctions.requireStringOrUntyped(s2);
        if (empty1 || empty2) {
            return EmptySequence.INSTANCE;
        }
        int cmp = collation.compare(str1, str2);
        return IntegerValue.of(Integer.signum(cmp));
    }

    public static Sequence indexOf(Sequence seq, Sequence search) {
        return indexOfImpl(seq, search, null, false);
    }

    public static Sequence indexOf(Sequence seq, Sequence search, Sequence collationSeq) {
        return indexOfImpl(seq, search, collationSeq, true);
    }

    private static Sequence indexOfImpl(Sequence seq, Sequence search, Sequence collationSeq, boolean hasCollation) {
        Collation collation;
        if (hasCollation) {
            if (collationSeq == null || collationSeq.isEmpty()) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:index-of cannot be empty");
            }
            Sequence atomColl = XdmCoercion.atomize(collationSeq);
            if (atomColl.size() != 1) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:index-of must be a single xs:string");
            }
            Item ch = atomColl.head();
            if (!(ch instanceof StringValue || ch instanceof UntypedAtomic || ch instanceof AnyUriValue || ch instanceof DoeStringValue)) {
                throw new XsltTypeError("XPTY0004", "Collation argument to fn:index-of must be xs:string");
            }
            collation = CollationRegistry.getCollation(ch.stringValue());
        } else {
            collation = resolveCollation(null);
        }
        if (search == null || search.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Search argument to fn:index-of cannot be empty");
        }
        if (search.size() > 1 || (search.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem))) {
            throw new XsltTypeError("XPTY0004", "Search argument to fn:index-of must be a single atomic value");
        }
        Sequence atomSearch = XdmCoercion.atomize(search);
        if (atomSearch.size() != 1 || !(atomSearch.head() instanceof AtomicItem rawTarget)) {
            throw new XsltTypeError("XPTY0004", "Search argument to fn:index-of must atomize to a single atomic value");
        }
        if (seq == null || seq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        AtomicItem target = (rawTarget instanceof UntypedAtomic || rawTarget instanceof DoeStringValue)
                ? StringValue.of(rawTarget.stringValue())
                : rawTarget;
        Sequence atomSeq = XdmCoercion.atomize(seq);
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = atomSeq.iterate();
        long idx = 1;
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof AtomicItem rawItem) {
                AtomicItem a = (rawItem instanceof UntypedAtomic || rawItem instanceof DoeStringValue)
                        ? StringValue.of(rawItem.stringValue())
                        : rawItem;
                boolean match;
                try {
                    match = TransformComparisonHelper.valueEqualAtomic(a, target, collation);
                } catch (XsltTypeError ignored) {
                    match = false;
                }
                if (match) {
                    builder.add(IntegerValue.of(idx));
                }
            }
            idx++;
        }
        return builder.build();
    }

    public static Sequence substringBefore(Sequence arg1, Sequence arg2) {
        return substringBefore(arg1, arg2, null);
    }

    public static Sequence substringBefore(Sequence arg1, Sequence arg2, Sequence collationSeq) {
        String str = requireStringOrUntyped(arg1);
        String find = requireStringOrUntyped(arg2);
        if (str.isEmpty() || find.isEmpty()) return StringValue.EMPTY;
        Collation collation = resolveCollation(collationSeq);
        return StringValue.of(collation.substringBefore(str, find));
    }

    public static Sequence substringAfter(Sequence arg1, Sequence arg2) {
        return substringAfter(arg1, arg2, null);
    }

    public static Sequence substringAfter(Sequence arg1, Sequence arg2, Sequence collationSeq) {
        String str = requireStringOrUntyped(arg1);
        String find = requireStringOrUntyped(arg2);
        if (str.isEmpty()) return StringValue.EMPTY;
        if (find.isEmpty()) return StringValue.of(str);
        Collation collation = resolveCollation(collationSeq);
        return StringValue.of(collation.substringAfter(str, find));
    }

    public static Sequence translate(Sequence argSeq, Sequence mapSeq, Sequence transSeq) {
        if (!NumericOperations.isBackwardsCompatible()
                && (mapSeq == null || mapSeq.size() != 1 || transSeq == null || transSeq.size() != 1)) {
            throw new XsltTypeError("XPTY0004", "Map and translation strings in fn:translate must be single xs:string values");
        }
        String arg = requireStringOrUntyped(argSeq);
        String mapString = requireStringOrUntyped(mapSeq);
        String transString = requireStringOrUntyped(transSeq);
        if (arg.isEmpty() || mapString.isEmpty()) {
            return StringValue.of(arg);
        }
        StringBuilder sb = new StringBuilder(arg.length());
        for (int i = 0; i < arg.length(); ) {
            int cp = arg.codePointAt(i);
            int charCount = Character.charCount(cp);
            int idx = -1;
            int mapIdx = 0;
            for (int j = 0; j < mapString.length(); ) {
                int mcp = mapString.codePointAt(j);
                int mCount = Character.charCount(mcp);
                if (mcp == cp) {
                    idx = mapIdx;
                    break;
                }
                mapIdx++;
                j += mCount;
            }
            if (idx == -1) {
                sb.appendCodePoint(cp);
            } else {
                int transIdx = 0;
                for (int k = 0; k < transString.length(); ) {
                    int tcp = transString.codePointAt(k);
                    int tCount = Character.charCount(tcp);
                    if (transIdx == idx) {
                        sb.appendCodePoint(tcp);
                        break;
                    }
                    transIdx++;
                    k += tCount;
                }
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence stringLength(Sequence seq) {
        if (seq != null && seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new XsltTypeError("XPTY0004", "fn:string-length called with sequence of more than one item in non-backwards-compatible mode");
        }
        String str = BuiltInFunctions.requireStringOrUntyped(seq);
        return IntegerValue.of(str.codePointCount(0, str.length()));
    }

    public static Sequence normalizeSpace(Sequence seq) {
        String str = BuiltInFunctions.toString(seq).strip();
        String normalized = str.replaceAll("\\s+", " ");
        return StringValue.of(normalized);
    }

    public static Sequence contains(Sequence sourceSeq, Sequence subSeq) {
        return contains(sourceSeq, subSeq, null);
    }

    public static Sequence contains(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = BuiltInFunctions.requireStringOrUntyped(sourceSeq);
        String sub = BuiltInFunctions.requireStringOrUntyped(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.contains(src, sub));
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq) {
        return startsWith(sourceSeq, subSeq, null);
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = BuiltInFunctions.requireStringOrUntyped(sourceSeq);
        String sub = BuiltInFunctions.requireStringOrUntyped(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.startsWith(src, sub));
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq) {
        return endsWith(sourceSeq, subSeq, null);
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = BuiltInFunctions.requireStringOrUntyped(sourceSeq);
        String sub = BuiltInFunctions.requireStringOrUntyped(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.endsWith(src, sub));
    }

    public static int parseRegexFlags(Sequence flagsSeq) {
        if (flagsSeq == null || flagsSeq.isEmpty()) {
            return 0;
        }
        return parseRegexFlagString(BuiltInFunctions.requireStringOrUntyped(flagsSeq));
    }

    public static int parseRegexFlagString(String f) {
        if (f == null || f.isEmpty()) {
            return 0;
        }
        int flags = 0;
        boolean[] seen = new boolean[128];
        for (int i = 0; i < f.length(); i++) {
            char ch = f.charAt(i);
            if (ch >= 128 || seen[ch]) {
                throw new XsltDynamicError("FORX0001", "Invalid or duplicate regex flag: '" + ch + "'");
            }
            seen[ch] = true;
            switch (ch) {
                case 's' -> flags |= Pattern.DOTALL;
                case 'm' -> flags |= Pattern.MULTILINE;
                case 'i' -> {
                    flags |= Pattern.CASE_INSENSITIVE;
                    flags |= Pattern.UNICODE_CASE;
                }
                case 'x' -> flags |= Pattern.COMMENTS;
                case 'q' -> flags |= Pattern.LITERAL;
                default -> throw new XsltDynamicError("FORX0001", "Invalid regex flag: '" + ch + "'");
            }
        }
        return flags;
    }

    private static String requireNonEmptySingleString(Sequence seq, String paramName) {
        if (seq == null || seq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Required string argument ($" + paramName + ") cannot be empty sequence");
        }
        return BuiltInFunctions.requireStringOrUntyped(seq);
    }

    private static Pattern compileXPathRegex(String regex, int flags) {
        int javaFlags = (flags & ~Pattern.COMMENTS) | Pattern.UNIX_LINES;
        try {
            if ((flags & Pattern.LITERAL) != 0) {
                return Pattern.compile(regex, javaFlags);
            }
            String translated = XPathRegexTranslator.translate(regex, flags);
            return Pattern.compile(translated, javaFlags);
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FORX0002", "Invalid regular expression: " + regex, e);
        }
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq) {
        return matchesWithFlags(inputSeq, patternSeq, "");
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        String flagsStr = requireNonEmptySingleString(flagsSeq, "flags");
        return matchesWithFlags(inputSeq, patternSeq, flagsStr);
    }

    private static Sequence matchesWithFlags(Sequence inputSeq, Sequence patternSeq, String flagsStr) {
        String regex = requireNonEmptySingleString(patternSeq, "pattern");
        int flags = parseRegexFlagString(flagsStr);
        String input = (inputSeq == null || inputSeq.isEmpty()) ? "" : BuiltInFunctions.requireStringOrUntyped(inputSeq);
        Pattern pattern = compileXPathRegex(regex, flags);
        return BooleanValue.of(pattern.matcher(input).find());
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq) {
        return replaceWithFlags(inputSeq, patternSeq, replacementSeq, "");
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq, Sequence flagsSeq) {
        String flagsStr = requireNonEmptySingleString(flagsSeq, "flags");
        return replaceWithFlags(inputSeq, patternSeq, replacementSeq, flagsStr);
    }

    private static Sequence replaceWithFlags(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq, String flagsStr) {
        String regex = requireNonEmptySingleString(patternSeq, "pattern");
        String replacement = requireNonEmptySingleString(replacementSeq, "replacement");
        int flags = parseRegexFlagString(flagsStr);
        boolean isQuote = (flags & Pattern.LITERAL) != 0;

        Pattern pattern = compileXPathRegex(regex, flags);
        if (pattern.matcher("").matches()) {
            throw new XsltDynamicError("FORX0003", "Pattern in fn:replace matches a zero-length string: " + regex);
        }

        if (!isQuote) {
            validateReplacementString(replacement);
        }

        if (inputSeq == null || inputSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String input = BuiltInFunctions.requireStringOrUntyped(inputSeq);

        if (isQuote) {
            return StringValue.of(pattern.matcher(input).replaceAll(Matcher.quoteReplacement(replacement)));
        }

        Matcher m = pattern.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            StringBuilder rep = new StringBuilder();
            for (int i = 0; i < replacement.length(); i++) {
                char ch = replacement.charAt(i);
                if (ch == '$') {
                    int firstDigit = replacement.charAt(i + 1) - '0';
                    int twoDigit = -1;
                    if (i + 2 < replacement.length() && Character.isDigit(replacement.charAt(i + 2))) {
                        twoDigit = firstDigit * 10 + (replacement.charAt(i + 2) - '0');
                    }
                    if (twoDigit != -1 && twoDigit <= m.groupCount()) {
                        String g = m.group(twoDigit);
                        if (g != null) rep.append(g);
                        i += 2;
                    } else if (firstDigit <= m.groupCount()) {
                        String g = m.group(firstDigit);
                        if (g != null) rep.append(g);
                        i += 1;
                    } else {
                        i += 1;
                    }
                } else if (ch == '\\') {
                    i++;
                    rep.append(replacement.charAt(i));
                } else {
                    rep.append(ch);
                }
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep.toString()));
        }
        m.appendTail(sb);
        return StringValue.of(sb.toString());
    }

    private static void validateReplacementString(String replacement) {
        for (int i = 0; i < replacement.length(); i++) {
            char ch = replacement.charAt(i);
            if (ch == '$') {
                if (i == 0 || replacement.charAt(i - 1) != '\\') {
                    if (i + 1 >= replacement.length() || replacement.charAt(i + 1) < '0' || replacement.charAt(i + 1) > '9') {
                        throw new XsltDynamicError("FORX0004", "Invalid replacement string: '$' not followed by digit");
                    }
                }
            } else if (ch == '\\') {
                if (i + 1 >= replacement.length() || (replacement.charAt(i + 1) != '\\' && replacement.charAt(i + 1) != '$')) {
                    throw new XsltDynamicError("FORX0004", "Invalid replacement string: lone escape character '\\'");
                }
                i++;
            }
        }
    }

    public static Sequence tokenize(Sequence inputSeq) {
        if (inputSeq == null || inputSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String raw = BuiltInFunctions.requireStringOrUntyped(inputSeq);
        String input = trimXmlWhitespace(raw);
        if (input.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String[] parts = input.split("[ \\t\\n\\r]+");
        Item[] items = new Item[parts.length];
        for (int i = 0; i < parts.length; i++) {
            items[i] = StringValue.of(parts[i]);
        }
        return Sequence.of(items);
    }

    private static String trimXmlWhitespace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isXmlWs(s.charAt(start))) {
            start++;
        }
        while (end > start && isXmlWs(s.charAt(end - 1))) {
            end--;
        }
        return (start == 0 && end == s.length()) ? s : s.substring(start, end);
    }

    private static boolean isXmlWs(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq) {
        return tokenizeWithFlags(inputSeq, patternSeq, "");
    }

    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        String flagsStr = requireNonEmptySingleString(flagsSeq, "flags");
        return tokenizeWithFlags(inputSeq, patternSeq, flagsStr);
    }

    private static Sequence tokenizeWithFlags(Sequence inputSeq, Sequence patternSeq, String flagsStr) {
        String pattern = requireNonEmptySingleString(patternSeq, "pattern");
        int flags = parseRegexFlagString(flagsStr);
        Pattern p = compileXPathRegex(pattern, flags);
        if (p.matcher("").matches()) {
            throw new XsltDynamicError("FORX0003", "Pattern in fn:tokenize matches empty string");
        }
        if (inputSeq == null || inputSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String input = BuiltInFunctions.requireStringOrUntyped(inputSeq);
        if (input.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String[] parts = p.split(input, -1);
        Item[] items = new Item[parts.length];
        for (int i = 0; i < parts.length; i++) {
            items[i] = StringValue.of(parts[i]);
        }
        return Sequence.of(items);
    }

    public static Sequence upperCase(Sequence seq) {
        return StringValue.of(requireStringOrUntyped(seq).toUpperCase());
    }

    public static Sequence lowerCase(Sequence seq) {
        return StringValue.of(requireStringOrUntyped(seq).toLowerCase());
    }
}

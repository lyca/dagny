package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.json.JsonParser;
import de.lyca.dagny.runtime.json.JsonToXmlConverter;
import de.lyca.dagny.runtime.json.XmlToJsonConverter;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.Instant;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import de.lyca.dagny.runtime.fn.regex.XPathRegexTranslator;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import de.lyca.dagny.runtime.collation.*;
import java.util.Arrays;

/**
 * Pure, stateless implementations of XPath 3.1 / F&amp;O functions.
 */
public final class BuiltInFunctions {
    public static final ThreadLocal<ZoneOffset> IMPLICIT_TIMEZONE = ThreadLocal.withInitial(() -> ZoneOffset.UTC);
    public static final ThreadLocal<java.time.OffsetDateTime> CURRENT_DATE_TIME = ThreadLocal.withInitial(java.time.OffsetDateTime::now);

    public static Sequence currentDateTime() {
        java.time.OffsetDateTime now = CURRENT_DATE_TIME.get();
        return DateTimeValue.of(now.toLocalDateTime(), now.getOffset());
    }

    public static Sequence currentDate() {
        java.time.OffsetDateTime now = CURRENT_DATE_TIME.get();
        return DateValue.of(now.toLocalDate(), now.getOffset());
    }

    public static Sequence currentTime() {
        java.time.OffsetDateTime now = CURRENT_DATE_TIME.get();
        return TimeValue.of(now.toLocalTime(), now.getOffset());
    }

    public static Sequence implicitTimezone() {
        ZoneOffset zo = IMPLICIT_TIMEZONE.get();
        return DurationValue.ofSeconds(zo.getTotalSeconds());
    }

    public static final ThreadLocal<String> DEFAULT_BASE_URI = new ThreadLocal<>();
    public static final ThreadLocal<DecimalFormatResolver> DECIMAL_FORMAT_RESOLVER = new ThreadLocal<>();
    public static final ThreadLocal<java.util.function.Supplier<Sequence>> CURRENT_OUTPUT_URI_SUPPLIER = new ThreadLocal<>();

    public static Sequence currentOutputUri() {
        var supplier = CURRENT_OUTPUT_URI_SUPPLIER.get();
        return supplier != null ? supplier.get() : Sequence.empty();
    }

    public static final ThreadLocal<java.util.function.Function<String, Sequence>> CURRENT_MERGE_GROUP_RESOLVER = new ThreadLocal<>();
    public static final ThreadLocal<java.util.function.Supplier<Sequence>> CURRENT_MERGE_KEY_SUPPLIER = new ThreadLocal<>();

    public static final ThreadLocal<java.util.function.Supplier<Sequence>> CURRENT_GROUP_SUPPLIER = new ThreadLocal<>();
    public static final ThreadLocal<java.util.function.Supplier<Sequence>> CURRENT_GROUPING_KEY_SUPPLIER = new ThreadLocal<>();

    public static Sequence currentGroup() {
        var supplier = CURRENT_GROUP_SUPPLIER.get();
        if (supplier == null) {
            throw new XsltDynamicError("XTDE1061", "current-group() called when current group is absent");
        }
        return supplier.get();
    }

    public static Sequence currentGroupingKey() {
        var supplier = CURRENT_GROUPING_KEY_SUPPLIER.get();
        if (supplier == null) {
            throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when current grouping key is absent");
        }
        return supplier.get();
    }

    public static Sequence currentMergeGroup() {
        var resolver = CURRENT_MERGE_GROUP_RESOLVER.get();
        if (resolver == null) {
            throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        return resolver.apply(null);
    }

    public static Sequence currentMergeGroup(Sequence sourceNameSeq) {
        var resolver = CURRENT_MERGE_GROUP_RESOLVER.get();
        if (resolver == null) {
            throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
        }
        String sourceName = (sourceNameSeq != null && sourceNameSeq.head() != null) ? sourceNameSeq.head().stringValue() : "";
        return resolver.apply(sourceName);
    }

    public static Sequence currentMergeKey() {
        var supplier = CURRENT_MERGE_KEY_SUPPLIER.get();
        if (supplier == null) {
            throw new XsltDynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
        }
        return supplier.get();
    }

    private BuiltInFunctions() {}

    // --- Node / Identifier Functions ---
    public static Sequence generateId(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item item = seq.head();
        if (item instanceof NodeItem ni) {
            return StringValue.of("d" + ni.nodeId());
        }
        return StringValue.of("id" + System.identityHashCode(item));
    }

    // --- String Functions ---
    public static Sequence string(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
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
        if (Double.isNaN(value)) return "NaN";
        if (value == Double.POSITIVE_INFINITY) return "INF";
        if (value == Double.NEGATIVE_INFINITY) return "-INF";
        if (value == 0.0) return (1.0 / value < 0) ? "-0" : "0";
        if (value == (long) value && Math.abs(value) >= 0.000_001 && Math.abs(value) < 1_000_000) {
            return Long.toString((long) value);
        }
        return Double.toString(value);
    }

    public static String formatFloatForXPath(float value) {
        if (Float.isNaN(value)) return "NaN";
        if (value == Float.POSITIVE_INFINITY) return "INF";
        if (value == Float.NEGATIVE_INFINITY) return "-INF";
        if (value == 0.0f) return (1.0f / value < 0) ? "-0" : "0";
        if (value == (long) value && Math.abs(value) >= 0.000_001f && Math.abs(value) < 1_000_000f) {
            return Long.toString((long) value);
        }
        return Float.toString(value);
    }

    public static Sequence concat(Sequence... seqs) {
        StringBuilder sb = new StringBuilder();
        for (Sequence seq : seqs) {
            if (seq != null && !seq.isEmpty()) {
                sb.append(seq.head().stringValue());
            }
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq) {
        return substring(strSeq, startSeq, null);
    }

    public static Sequence substring(Sequence strSeq, Sequence startSeq, Sequence lenSeq) {
        String str = toString(strSeq);
        int start = (int) Math.round(toDouble(startSeq)) - 1; // 1-based XPath indexing
        if (start < 0) start = 0;
        if (start >= str.length()) return StringValue.EMPTY;

        if (lenSeq == null) {
            return StringValue.of(str.substring(start));
        }

        int len = (int) Math.round(toDouble(lenSeq));
        if (len <= 0) return StringValue.EMPTY;
        int end = Math.min(start + len, str.length());
        return StringValue.of(str.substring(start, end));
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
        return compare(s1, s2, null);
    }

    public static Sequence compare(Sequence s1, Sequence s2, Sequence collationSeq) {
        if (s1 == null || s1.isEmpty() || s2 == null || s2.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        Collation collation = resolveCollation(collationSeq);
        String str1 = s1.head().stringValue();
        String str2 = s2.head().stringValue();
        int cmp = collation.compare(str1, str2);
        return IntegerValue.of(Integer.signum(cmp));
    }

    public static Sequence indexOf(Sequence seq, Sequence search) {
        return indexOf(seq, search, null);
    }

    public static Sequence indexOf(Sequence seq, Sequence search, Sequence collationSeq) {
        if (seq == null || seq.isEmpty() || search == null || search.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        Item target = search.head();
        Collation collation = resolveCollation(collationSeq);
        boolean isStringTarget = target instanceof StringValue || target instanceof UntypedAtomic || target instanceof AnyUriValue || target instanceof NodeItem;
        String targetStr = target.stringValue();

        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = seq.iterate();
        long idx = 1;
        while (it.hasNext()) {
            Item item = it.next();
            boolean match = false;
            if (isStringTarget && (item instanceof StringValue || item instanceof UntypedAtomic || item instanceof AnyUriValue || item instanceof NodeItem)) {
                match = collation.equals(item.stringValue(), targetStr);
            } else if (item.equals(target)) {
                match = true;
            } else if (isNumeric(item) && isNumeric(target)) {
                try {
                    match = Double.compare(Double.parseDouble(item.stringValue()), Double.parseDouble(targetStr)) == 0;
                } catch (Exception ignored) {}
            }
            if (match) {
                builder.add(IntegerValue.of(idx));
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
        if (argSeq == null || argSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String arg = requireStringOrUntyped(argSeq);
        String mapString = requireStringOrUntyped(mapSeq);
        String transString = toString(transSeq);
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
        String str = toString(seq);
        return IntegerValue.of(str.length());
    }

    public static Sequence normalizeSpace(Sequence seq) {
        String str = toString(seq).strip();
        String normalized = str.replaceAll("\\s+", " ");
        return StringValue.of(normalized);
    }

    public static Sequence contains(Sequence sourceSeq, Sequence subSeq) {
        return contains(sourceSeq, subSeq, null);
    }

    public static Sequence contains(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.contains(src, sub));
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq) {
        return startsWith(sourceSeq, subSeq, null);
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.startsWith(src, sub));
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq) {
        return endsWith(sourceSeq, subSeq, null);
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        Collation collation = resolveCollation(collationSeq);
        return BooleanValue.of(collation.endsWith(src, sub));
    }

    public static int parseRegexFlags(Sequence flagsSeq) {
        if (flagsSeq == null || flagsSeq.isEmpty()) {
            return 0;
        }
        String f = toString(flagsSeq);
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

    private static Pattern compileXPathRegex(String regex, int flags) {
        try {
            String translated = XPathRegexTranslator.translate(regex, flags);
            return Pattern.compile(translated, flags | Pattern.UNIX_LINES);
        } catch (Exception e) {
            throw new XsltDynamicError("FORX0002", "Invalid regular expression: " + regex, e);
        }
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq) {
        return matches(inputSeq, patternSeq, EmptySequence.INSTANCE);
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        String input = (inputSeq == null || inputSeq.isEmpty()) ? "" : toString(inputSeq);
        String regex = toString(patternSeq);
        int flags = parseRegexFlags(flagsSeq);
        Pattern pattern = compileXPathRegex(regex, flags);
        return BooleanValue.of(pattern.matcher(input).find());
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq) {
        return replace(inputSeq, patternSeq, replacementSeq, EmptySequence.INSTANCE);
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq, Sequence flagsSeq) {
        if (inputSeq == null || inputSeq.isEmpty()) {
            return StringValue.of("");
        }
        String input = toString(inputSeq);
        String regex = toString(patternSeq);
        String replacement = toString(replacementSeq);
        int flags = parseRegexFlags(flagsSeq);
        boolean isQuote = (flags & Pattern.LITERAL) != 0;

        Pattern pattern;
        if (isQuote) {
            pattern = Pattern.compile(regex, flags | Pattern.UNIX_LINES);
        } else {
            pattern = compileXPathRegex(regex, flags);
        }

        if (isQuote) {
            StringBuilder repBuf = new StringBuilder(replacement.length());
            for (int i = 0; i < replacement.length(); i++) {
                char ch = replacement.charAt(i);
                if (ch == '\\' && i + 1 < replacement.length()) {
                    char next = replacement.charAt(i + 1);
                    if (next == '$' || next == '\\') {
                        repBuf.append(next);
                        i++;
                        continue;
                    }
                }
                repBuf.append(ch);
            }
            String literalReplacement = repBuf.toString();
            Matcher m = pattern.matcher(input);
            return StringValue.of(m.replaceAll(Matcher.quoteReplacement(literalReplacement)));
        }

        for (int i = 0; i < replacement.length(); i++) {
            char ch = replacement.charAt(i);
            if (ch == '$') {
                if (i == 0 || replacement.charAt(i - 1) != '\\') {
                    if (i + 1 >= replacement.length() || !Character.isDigit(replacement.charAt(i + 1))) {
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

    public static Sequence tokenize(Sequence inputSeq) {
        if (inputSeq == null || inputSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String input = toString(inputSeq).trim();
        if (input.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String[] parts = input.split("\\s+");
        Item[] items = new Item[parts.length];
        for (int i = 0; i < parts.length; i++) {
            items[i] = StringValue.of(parts[i]);
        }
        return Sequence.of(items);
    }

    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq) {
        return tokenize(inputSeq, patternSeq, EmptySequence.INSTANCE);
    }

    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        if (inputSeq == null || inputSeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String input = toString(inputSeq);
        if (input.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        String pattern = toString(patternSeq);
        int flags = parseRegexFlags(flagsSeq);
        Pattern p = compileXPathRegex(pattern, flags);
        if (p.matcher("").matches()) {
            throw new XsltDynamicError("FORX0003", "Pattern in fn:tokenize matches empty string");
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

    // --- Boolean Functions ---

    public static Sequence booleanFn(Sequence seq) {
        return BooleanValue.of(XdmCoercion.effectiveBooleanValue(seq));
    }

    public static Sequence not(Sequence seq) {
        return BooleanValue.of(!XdmCoercion.effectiveBooleanValue(seq));
    }

    public static Sequence trueFn() {
        return BooleanValue.TRUE;
    }

    public static Sequence falseFn() {
        return BooleanValue.FALSE;
    }

    // --- Sequence Functions ---

    public static Sequence count(Sequence seq) {
        return IntegerValue.of(seq != null ? seq.size() : 0);
    }

    public static Sequence empty(Sequence seq) {
        return BooleanValue.of(seq == null || seq.isEmpty());
    }

    public static Sequence exists(Sequence seq) {
        return BooleanValue.of(seq != null && !seq.isEmpty());
    }

    public static Sequence head(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        return seq.head();
    }

    public static Sequence subsequence(Sequence seq, Sequence startSeq) {
        if (seq == null || seq.isEmpty() || startSeq == null || startSeq.isEmpty()) {
            return Sequence.empty();
        }
        double dStart;
        try {
            dStart = Double.parseDouble(startSeq.head().stringValue().trim());
        } catch (Exception e) {
            return Sequence.empty();
        }
        if (Double.isNaN(dStart)) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        Sequence.Builder builder = Sequence.builder();
        int size = seq.size();
        for (int p = 1; p <= size; p++) {
            if (p >= start) {
                builder.add(seq.itemAt(p - 1));
            }
        }
        return builder.build();
    }

    public static Sequence reverse(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        int size = seq.size();
        Sequence.Builder builder = Sequence.builder();
        for (int i = size - 1; i >= 0; i--) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    public static Sequence subsequence(Sequence seq, Sequence startSeq, Sequence lenSeq) {
        if (seq == null || seq.isEmpty() || startSeq == null || startSeq.isEmpty() || lenSeq == null || lenSeq.isEmpty()) {
            return Sequence.empty();
        }
        double dStart, dLen;
        try {
            dStart = Double.parseDouble(startSeq.head().stringValue().trim());
            dLen = Double.parseDouble(lenSeq.head().stringValue().trim());
        } catch (Exception e) {
            return Sequence.empty();
        }
        if (Double.isNaN(dStart) || Double.isNaN(dLen) || dLen <= 0) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        long len = Math.round(dLen);
        Sequence.Builder builder = Sequence.builder();
        int size = seq.size();
        for (int p = 1; p <= size; p++) {
            if (p >= start && p < start + len) {
                builder.add(seq.itemAt(p - 1));
            }
        }
        return builder.build();
    }

    public static Sequence tail(Sequence seq) {
        if (seq == null || seq.size() <= 1) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        for (int i = 1; i < seq.size(); i++) {
            builder.add(seq.itemAt(i));
        }
        return builder.build();
    }

    // --- Numeric Functions ---

    public static Sequence number(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return DoubleValue.of(Double.NaN);
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return DoubleValue.of(Double.NaN);
        }
        try {
            return DoubleValue.of(Double.parseDouble(atom.head().stringValue().trim()));
        } catch (NumberFormatException e) {
            return DoubleValue.of(Double.NaN);
        }
    }

    public static Sequence abs(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Item item = seq.head();
        if (item instanceof IntegerValue iv) {
            long v = iv.asLong();
            if (v == Long.MIN_VALUE) {
                return BigIntegerValue.of(NumericOperations.BIG_LONG_MIN.abs());
            }
            return IntegerValue.of(Math.abs(v));
        }
        if (item instanceof BigIntegerValue bv) {
            return NumericOperations.toIntegerItem(bv.value().abs());
        }
        if (item instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().abs());
        }
        if (item instanceof FloatValue fv) {
            return FloatValue.of(Math.abs(fv.value()));
        }
        if (item instanceof DoubleValue dv) {
            return DoubleValue.of(Math.abs(dv.value()));
        }
        double d = toDouble(seq);
        return DoubleValue.of(Math.abs(d));
    }

    public static Sequence round(Sequence seq) {
        return round(seq, null);
    }

    public static Sequence round(Sequence seq, Sequence precisionSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        int prec = 0;
        if (precisionSeq != null && !precisionSeq.isEmpty()) {
            prec = (int) toDouble(precisionSeq);
        }
        Item head = seq.head();
        if (head instanceof IntegerItem iv) {
            if (prec >= 0) return iv;
            BigDecimal bd = new BigDecimal(iv.asBigInteger());
            bd = bd.setScale(prec, java.math.RoundingMode.HALF_UP);
            return NumericOperations.toIntegerItem(bd.toBigInteger());
        }
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(prec, java.math.RoundingMode.HALF_UP));
        }
        if (head instanceof FloatValue fv) {
            float f = fv.value();
            if (Float.isNaN(f) || Float.isInfinite(f) || f == 0.0f) {
                return fv;
            }
            BigDecimal bd = BigDecimal.valueOf((double) f).setScale(prec, java.math.RoundingMode.HALF_UP);
            return FloatValue.of(bd.floatValue());
        }
        double d = toDouble(seq);
        if (Double.isNaN(d) || Double.isInfinite(d) || d == 0.0) {
            return DoubleValue.of(d);
        }
        BigDecimal bd = BigDecimal.valueOf(d).setScale(prec, java.math.RoundingMode.HALF_UP);
        return DoubleValue.of(bd.doubleValue());
    }

    public static Sequence floor(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof IntegerItem) return head;
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(0, java.math.RoundingMode.FLOOR));
        }
        if (head instanceof FloatValue fv) {
            return FloatValue.of((float) Math.floor(fv.value()));
        }
        double d = toDouble(seq);
        return DoubleValue.of(Math.floor(d));
    }

    public static Sequence ceiling(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof IntegerItem) return head;
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(0, java.math.RoundingMode.CEILING));
        }
        if (head instanceof FloatValue fv) {
            return FloatValue.of((float) Math.ceil(fv.value()));
        }
        double d = toDouble(seq);
        return DoubleValue.of(Math.ceil(d));
    }

    public static Sequence avg(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return Sequence.empty();
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
            boolean isYM = dvFirst.durationType() == AtomicType.YEAR_MONTH_DURATION;
            int totalM = 0;
            double totalS = 0.0;
            int count = 0;
            for (int i = 0; i < atom.size(); i++) {
                Item item = atom.itemAt(i);
                if (item instanceof DurationValue dv && dv.durationType() == dvFirst.durationType()) {
                    if (isYM) totalM += dv.totalMonths();
                    else totalS += dv.totalSeconds();
                    count++;
                } else {
                    throw new XsltTypeError("FORG0006", "Cannot average mixed or invalid duration types in fn:avg");
                }
            }
            if (count == 0) return Sequence.empty();
            if (isYM) return DurationValue.ofMonths((int) Math.round((double) totalM / count));
            return DurationValue.ofSeconds(totalS / count);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            try {
                acc = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:avg: " + ua.stringValue());
            }
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new XsltTypeError("FORG0006", "Cannot average non-numeric item: " + first);
        }

        int count = atom.size();
        for (int i = 1; i < count; i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                try {
                    next = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:avg: " + ua.stringValue());
                }
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new XsltTypeError("FORG0006", "Cannot average non-numeric item: " + item);
            }
            acc = NumericOperations.add(acc, next);
        }
        return NumericOperations.divide(acc, IntegerValue.of(count));
    }

    public static Sequence sum(Sequence seq) {
        return sum(seq, IntegerValue.ZERO);
    }

    public static Sequence min(Sequence seq) {
        return min(seq, null);
    }

    private static int compareAtomicItems(Item i1, Item i2, Collation collation) {
        if (isNumeric(i1) && isNumeric(i2) && i1 instanceof AtomicItem a1 && i2 instanceof AtomicItem a2) {
            return NumericOperations.compare(a1, a2);
        }
        if (i1 instanceof DateTimeValue dt1 && i2 instanceof DateTimeValue dt2) {
            ZoneOffset off1 = dt1.offset();
            ZoneOffset off2 = dt2.offset();
            ZoneOffset def = IMPLICIT_TIMEZONE.get();
            Instant inst1 = dt1.asLocalDateTime().atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = dt2.asLocalDateTime().atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof DateValue dv1 && i2 instanceof DateValue dv2) {
            ZoneOffset off1 = dv1.offset();
            ZoneOffset off2 = dv2.offset();
            ZoneOffset def = IMPLICIT_TIMEZONE.get();
            Instant inst1 = dv1.asLocalDate().atStartOfDay().atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = dv2.asLocalDate().atStartOfDay().atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof TimeValue tv1 && i2 instanceof TimeValue tv2) {
            ZoneOffset off1 = tv1.offset();
            ZoneOffset off2 = tv2.offset();
            ZoneOffset def = IMPLICIT_TIMEZONE.get();
            LocalDate epoch = LocalDate.of(1972, 1, 1);
            Instant inst1 = epoch.atTime(tv1.asLocalTime()).atOffset(off1 != null ? off1 : def).toInstant();
            Instant inst2 = epoch.atTime(tv2.asLocalTime()).atOffset(off2 != null ? off2 : def).toInstant();
            return inst1.compareTo(inst2);
        }
        if (i1 instanceof DurationValue d1 && i2 instanceof DurationValue d2) {
            if (d1.durationType() == AtomicType.YEAR_MONTH_DURATION && d2.durationType() == AtomicType.YEAR_MONTH_DURATION) {
                return Integer.compare(d1.totalMonths(), d2.totalMonths());
            }
            if (d1.durationType() == AtomicType.DAY_TIME_DURATION && d2.durationType() == AtomicType.DAY_TIME_DURATION) {
                return Double.compare(d1.totalSeconds(), d2.totalSeconds());
            }
            throw new XsltDynamicError("FORG0006", "Cannot compare duration values with fn:min/fn:max: " + d1.durationType() + " and " + d2.durationType());
        }
        return collation.compare(i1.stringValue(), i2.stringValue());
    }

    public static Sequence min(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) return Sequence.empty();
        Item minItem = atom.head();
        Collation collation = resolveCollation(collationSeq);
        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            if (isNumeric(minItem) && isNumeric(item)) {
                if (minItem instanceof AtomicItem a1 && item instanceof AtomicItem a2) {
                    double d1 = NumericOperations.toPrecisionDouble(a1);
                    double d2 = NumericOperations.toPrecisionDouble(a2);
                    if (Double.isNaN(d1) || Double.isNaN(d2)) {
                        return DoubleValue.NaN;
                    }
                    if (NumericOperations.compare(a2, a1) < 0) {
                        minItem = item;
                    }
                }
            } else {
                if (compareAtomicItems(item, minItem, collation) < 0) {
                    minItem = item;
                }
            }
        }
        return Sequence.of(minItem);
    }

    public static Sequence max(Sequence seq) {
        return max(seq, null);
    }

    public static Sequence max(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) return Sequence.empty();
        Item maxItem = atom.head();
        Collation collation = resolveCollation(collationSeq);
        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            if (isNumeric(maxItem) && isNumeric(item)) {
                if (maxItem instanceof AtomicItem a1 && item instanceof AtomicItem a2) {
                    double d1 = NumericOperations.toPrecisionDouble(a1);
                    double d2 = NumericOperations.toPrecisionDouble(a2);
                    if (Double.isNaN(d1) || Double.isNaN(d2)) {
                        return DoubleValue.NaN;
                    }
                    if (NumericOperations.compare(a2, a1) > 0) {
                        maxItem = item;
                    }
                }
            } else {
                if (compareAtomicItems(item, maxItem, collation) > 0) {
                    maxItem = item;
                }
            }
        }
        return Sequence.of(maxItem);
    }

    private static boolean isNumeric(Item item) {
        if (item instanceof IntegerItem || item instanceof DecimalValue || item instanceof DoubleValue || item instanceof FloatValue) {
            return true;
        }
        try {
            Double.parseDouble(item.stringValue());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static Sequence sum(Sequence seq, Sequence zero) {
        if (seq == null || seq.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        Item first = atom.head();
        if (first instanceof DurationValue dvFirst) {
            boolean isYM = dvFirst.durationType() == AtomicType.YEAR_MONTH_DURATION;
            int totalM = 0;
            double totalS = 0.0;
            for (int i = 0; i < atom.size(); i++) {
                Item item = atom.itemAt(i);
                if (item instanceof DurationValue dv && dv.durationType() == dvFirst.durationType()) {
                    if (isYM) totalM += dv.totalMonths();
                    else totalS += dv.totalSeconds();
                } else {
                    throw new XsltTypeError("FORG0006", "Cannot sum mixed or invalid duration types in fn:sum");
                }
            }
            if (isYM) return DurationValue.ofMonths(totalM);
            return DurationValue.ofSeconds(totalS);
        }
        AtomicItem acc;
        if (first instanceof UntypedAtomic ua) {
            try {
                acc = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
            } catch (NumberFormatException e) {
                throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:sum: " + ua.stringValue());
            }
        } else if (first instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
            acc = ai;
        } else {
            throw new XsltTypeError("FORG0006", "Invalid item type in fn:sum: " + first);
        }

        for (int i = 1; i < atom.size(); i++) {
            Item item = atom.itemAt(i);
            AtomicItem next;
            if (item instanceof UntypedAtomic ua) {
                try {
                    next = DoubleValue.of(Double.parseDouble(ua.stringValue().trim()));
                } catch (NumberFormatException e) {
                    throw new XsltDynamicError("FORG0001", "Cannot convert untypedAtomic to double in fn:sum: " + ua.stringValue());
                }
            } else if (item instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                next = ai;
            } else {
                throw new XsltTypeError("FORG0006", "Invalid item type in fn:sum: " + item);
            }
            acc = NumericOperations.add(acc, next);
        }
        return acc;
    }

    public static Sequence formatNumber(Sequence value, Sequence picture, Sequence formatName) {
        DecimalFormatSymbolsDefinition symbols = DecimalFormatSymbolsDefinition.DEFAULT;
        if (formatName != null && !formatName.isEmpty()) {
            String name = formatName.head().stringValue().trim();
            DecimalFormatResolver resolver = DECIMAL_FORMAT_RESOLVER.get();
            symbols = resolver != null ? resolver.resolve(name) : null;
            if (symbols == null) {
                throw new XsltDynamicError("FODF1280", "Decimal format not declared: " + name);
            }
        } else {
            DecimalFormatResolver resolver = DECIMAL_FORMAT_RESOLVER.get();
            if (resolver != null) {
                DecimalFormatSymbolsDefinition resolved = resolver.resolve(null);
                if (resolved != null) {
                    symbols = resolved;
                }
            }
        }

        if (picture == null || picture.isEmpty()) {
            throw new XsltDynamicError("FODF1310", "Empty decimal format picture");
        }
        String pic = picture.head().stringValue();

        if (value == null || value.isEmpty()) {
            return StringValue.of(symbols.nan());
        }

        Item item = value.head();
        double d;
        if (item instanceof DoubleValue dv) {
            d = dv.value();
        } else if (item instanceof FloatValue fv) {
            d = fv.value();
        } else if (item instanceof IntegerItem iv) {
            d = iv.asDouble();
        } else if (item instanceof DecimalValue dec) {
            d = dec.asDouble();
        } else {
            try {
                d = Double.parseDouble(item.stringValue().trim());
            } catch (Exception e) {
                return StringValue.of(symbols.nan());
            }
        }

        return StringValue.of(XsltDecimalFormatter.format(d, pic, symbols));
    }

    // --- Higher-Order Functions ---

    public static Sequence forEach(Sequence seq, Sequence fnSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        if (!(fnSeq != null && fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:for-each must be a function item");
        }
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = fn.invoke(List.of(item));
            if (res != null && !res.isEmpty()) {
                SequenceIterator resIt = res.iterate();
                while (resIt.hasNext()) {
                    builder.add(resIt.next());
                }
            }
        }
        return builder.build();
    }

    public static Sequence filter(Sequence seq, Sequence fnSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        if (!(fnSeq != null && fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:filter must be a function item");
        }
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Sequence res = fn.invoke(List.of(item));
            if (XdmCoercion.effectiveBooleanValue(res)) {
                builder.add(item);
            }
        }
        return builder.build();
    }

    public static Sequence distinctValues(Sequence seq) {
        return distinctValues(seq, null);
    }

    public static Sequence distinctValues(Sequence seq, Sequence collationSeq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Collation collation = resolveCollation(collationSeq);
        List<Item> result = new ArrayList<>();
        Set<Object> seen = new HashSet<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            Item atomic = (item instanceof NodeItem ni)
                    ? StringValue.of(ni.nodeStore().getStringValue(ni.nodeId()))
                    : item;
            Object key;
            if (atomic instanceof AtomicItem ai && (ai.atomicType() == AtomicType.INTEGER || ai.atomicType() == AtomicType.DECIMAL || ai.atomicType() == AtomicType.DOUBLE || ai.atomicType() == AtomicType.FLOAT)) {
                double d = ai.asDouble();
                key = Double.isNaN(d) ? "NaN" : Double.valueOf(d);
            } else if (atomic instanceof BooleanValue bv) {
                key = Boolean.valueOf(bv.asBoolean());
            } else {
                key = CollationKeyWrapper.of(atomic.stringValue(), collation);
            }
            if (seen.add(key)) {
                result.add(atomic);
            }
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence sort(Sequence input) {
        return sort(input, null, null);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq) {
        return sort(input, collationSeq, null);
    }

    public static Sequence sort(Sequence input, Sequence collationSeq, Sequence keySeq) {
        if (input == null || input.isEmpty()) return Sequence.empty();
        Collation collation = resolveCollation(collationSeq);
        FunctionItem keyFunc = (keySeq != null && keySeq.head() instanceof FunctionItem fi) ? fi : null;

        List<Item> items = new ArrayList<>();
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }

        int n = items.size();
        List<Sequence> keys = new ArrayList<>(n);
        for (Item item : items) {
            if (keyFunc != null) {
                keys.add(keyFunc.invoke(List.of(Sequence.of(item))));
            } else {
                keys.add(XdmCoercion.atomize(Sequence.of(item)));
            }
        }

        Integer[] indices = new Integer[n];
        for (int i = 0; i < n; i++) indices[i] = i;

        Arrays.sort(indices, (i1, i2) -> {
            Sequence k1 = keys.get(i1);
            Sequence k2 = keys.get(i2);
            int len1 = k1.size(), len2 = k2.size();
            int minLen = Math.min(len1, len2);
            for (int k = 0; k < minLen; k++) {
                Item it1 = k1.itemAt(k);
                Item it2 = k2.itemAt(k);
                int cmp;
                if (isNumeric(it1) && isNumeric(it2)) {
                    cmp = Double.compare(Double.parseDouble(it1.stringValue()), Double.parseDouble(it2.stringValue()));
                } else {
                    cmp = collation.compare(it1.stringValue(), it2.stringValue());
                }
                if (cmp != 0) return cmp;
            }
            if (len1 != len2) {
                return Integer.compare(len1, len2);
            }
            return Integer.compare(i1, i2);
        });

        Item[] sorted = new Item[n];
        for (int i = 0; i < n; i++) {
            sorted[i] = items.get(indices[i]);
        }
        return Sequence.of(sorted);
    }

    public static Sequence foldLeft(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (!(fnSeq != null && fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:fold-left must be a function item");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            result = fn.invoke(List.of(result, item));
        }
        return result;
    }

    public static Sequence foldRight(Sequence seq, Sequence zero, Sequence fnSeq) {
        if (!(fnSeq != null && fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:fold-right must be a function item");
        }
        Sequence result = zero != null ? zero : Sequence.empty();
        if (seq == null || seq.isEmpty()) return result;
        List<Item> items = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            items.add(it.next());
        }
        for (int i = items.size() - 1; i >= 0; i--) {
            result = fn.invoke(List.of(items.get(i), result));
        }
        return result;
    }

    public static Sequence forEachPair(Sequence seq1, Sequence seq2, Sequence fnSeq) {
        if (seq1 == null || seq1.isEmpty() || seq2 == null || seq2.isEmpty()) return Sequence.empty();
        if (!(fnSeq != null && fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Third argument to fn:for-each-pair must be a function item");
        }
        Sequence.Builder builder = Sequence.builder();
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            Item item1 = it1.next();
            Item item2 = it2.next();
            Sequence res = fn.invoke(List.of(item1, item2));
            if (res != null && !res.isEmpty()) {
                SequenceIterator resIt = res.iterate();
                while (resIt.hasNext()) {
                    builder.add(resIt.next());
                }
            }
        }
        return builder.build();
    }

    public static Sequence functionName(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.isEmpty() || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Argument to fn:function-name must be a function item");
        }
        QNameValue name = fn.functionName();
        return name != null ? name : Sequence.empty();
    }

    public static Sequence functionArity(Sequence fnSeq) {
        if (fnSeq == null || fnSeq.isEmpty() || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "Argument to fn:function-arity must be a function item");
        }
        return IntegerValue.of(fn.arity());
    }

    public static Sequence roundHalfToEven(Sequence val, Sequence precisionSeq) {
        if (val == null || val.isEmpty()) return Sequence.empty();
        int prec = 0;
        if (precisionSeq != null && !precisionSeq.isEmpty()) {
            prec = (int) toDouble(precisionSeq);
        }
        Item head = val.head();
        if (head instanceof IntegerItem iv) {
            if (prec >= 0) return iv;
            BigDecimal bd = new BigDecimal(iv.asBigInteger());
            bd = bd.setScale(prec, java.math.RoundingMode.HALF_EVEN);
            return NumericOperations.toIntegerItem(bd.toBigInteger());
        }
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(prec, java.math.RoundingMode.HALF_EVEN));
        }
        double d = toDouble(val);
        if (Double.isNaN(d) || Double.isInfinite(d) || d == 0.0) return DoubleValue.of(d);
        BigDecimal bd = BigDecimal.valueOf(d);
        bd = bd.setScale(prec, java.math.RoundingMode.HALF_EVEN);
        return DoubleValue.of(bd.doubleValue());
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2) {
        return deepEqual(seq1, seq2, null);
    }

    public static Sequence deepEqual(Sequence seq1, Sequence seq2, Sequence collationSeq) {
        if (containsFunctionItem(seq1) || containsFunctionItem(seq2)) {
            throw new XsltTypeError("FOTY0015", "Cannot compare function items with fn:deep-equal");
        }
        if (seq1 == null || seq1.isEmpty()) {
            return BooleanValue.of(seq2 == null || seq2.isEmpty());
        }
        if (seq2 == null || seq2.isEmpty()) {
            return BooleanValue.FALSE;
        }
        if (seq1.size() != seq2.size()) {
            return BooleanValue.FALSE;
        }
        Collation collation = resolveCollation(collationSeq);
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            Item i1 = it1.next();
            Item i2 = it2.next();
            if (i1 instanceof NodeItem n1 && i2 instanceof NodeItem n2) {
                if (!nodeDeepEqual(n1.nodeStore(), n1.nodeId(), n2.nodeStore(), n2.nodeId(), collation)) {
                    return BooleanValue.FALSE;
                }
            } else if (i1 instanceof MapItem m1 && i2 instanceof MapItem m2) {
                if (m1.mapSize() != m2.mapSize()) return BooleanValue.FALSE;
                for (Map.Entry<Item, Sequence> entry : m1.asMap().entrySet()) {
                    Sequence v2 = m2.get(entry.getKey());
                    if (v2 == null || !XdmCoercion.effectiveBooleanValue(deepEqual(entry.getValue(), v2, collationSeq))) {
                        return BooleanValue.FALSE;
                    }
                }
            } else if (i1 instanceof ArrayItem a1 && i2 instanceof ArrayItem a2) {
                if (a1.arrayLength() != a2.arrayLength()) return BooleanValue.FALSE;
                for (int i = 1; i <= a1.arrayLength(); i++) {
                    if (!XdmCoercion.effectiveBooleanValue(deepEqual(a1.get(i), a2.get(i), collationSeq))) {
                        return BooleanValue.FALSE;
                    }
                }
            } else {
                if (!collation.equals(i1.stringValue(), i2.stringValue())) {
                    return BooleanValue.FALSE;
                }
            }
        }
        return BooleanValue.TRUE;
    }

    private static boolean nodeDeepEqual(NodeStore s1, int n1, NodeStore s2, int n2, Collation collation) {
        byte k1 = s1.getNodeKind(n1);
        byte k2 = s2.getNodeKind(n2);
        if (k1 != k2) return false;
        switch (k1) {
            case NodeKind.DOCUMENT, NodeKind.ELEMENT -> {
                if (k1 == NodeKind.ELEMENT) {
                    int code1 = s1.getNameCode(n1);
                    int code2 = s2.getNameCode(n2);
                    String local1 = s1.getNamePool().getLocalName(code1);
                    String local2 = s2.getNamePool().getLocalName(code2);
                    String uri1 = s1.getNamePool().getUri(code1);
                    String uri2 = s2.getNamePool().getUri(code2);
                    if (!local1.equals(local2) || !Objects.equals(uri1, uri2)) return false;

                    Map<String, String> attrs1 = new HashMap<>();
                    for (int a = s1.getFirstAttribute(n1); a != -1; a = s1.getNextAttribute(a)) {
                        int ac = s1.getNameCode(a);
                        String qn = "{" + Objects.toString(s1.getNamePool().getUri(ac), "") + "}" + s1.getNamePool().getLocalName(ac);
                        attrs1.put(qn, s1.getRawValue(a).toString());
                    }
                    Map<String, String> attrs2 = new HashMap<>();
                    for (int a = s2.getFirstAttribute(n2); a != -1; a = s2.getNextAttribute(a)) {
                        int ac = s2.getNameCode(a);
                        String qn = "{" + Objects.toString(s2.getNamePool().getUri(ac), "") + "}" + s2.getNamePool().getLocalName(ac);
                        attrs2.put(qn, s2.getRawValue(a).toString());
                    }
                    if (attrs1.size() != attrs2.size()) return false;
                    for (Map.Entry<String, String> entry : attrs1.entrySet()) {
                        String v2 = attrs2.get(entry.getKey());
                        if (v2 == null || !collation.equals(entry.getValue(), v2)) return false;
                    }
                }

                int c1 = nextSignificantChild(s1, s1.getFirstChild(n1));
                int c2 = nextSignificantChild(s2, s2.getFirstChild(n2));
                while (c1 != -1 && c2 != -1) {
                    if (!nodeDeepEqual(s1, c1, s2, c2, collation)) return false;
                    c1 = nextSignificantChild(s1, s1.getNextSibling(c1));
                    c2 = nextSignificantChild(s2, s2.getNextSibling(c2));
                }
                return c1 == -1 && c2 == -1;
            }
            case NodeKind.TEXT, NodeKind.COMMENT -> {
                return collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            case NodeKind.ATTRIBUTE -> {
                int code1 = s1.getNameCode(n1);
                int code2 = s2.getNameCode(n2);
                String local1 = s1.getNamePool().getLocalName(code1);
                String local2 = s2.getNamePool().getLocalName(code2);
                String uri1 = s1.getNamePool().getUri(code1);
                String uri2 = s2.getNamePool().getUri(code2);
                return local1.equals(local2) && Objects.equals(uri1, uri2) &&
                        collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                String t1 = s1.getNamePool().getLocalName(s1.getNameCode(n1));
                String t2 = s2.getNamePool().getLocalName(s2.getNameCode(n2));
                return t1.equals(t2) && collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
            default -> {
                return collation.equals(s1.getRawValue(n1).toString(), s2.getRawValue(n2).toString());
            }
        }
    }

    private static int nextSignificantChild(NodeStore s, int c) {
        while (c != -1) {
            byte k = s.getNodeKind(c);
            if (k == NodeKind.ELEMENT || k == NodeKind.TEXT) {
                if (k == NodeKind.TEXT && s.getRawValue(c).length() == 0) {
                    c = s.getNextSibling(c);
                    continue;
                }
                return c;
            }
            c = s.getNextSibling(c);
        }
        return -1;
    }

    private static boolean containsFunctionItem(Sequence seq) {
        if (seq == null || seq.isEmpty()) return false;
        if (seq instanceof FunctionItem) return true;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (it.next() instanceof FunctionItem) return true;
        }
        return false;
    }

    // --- Helpers ---

    public static String toString(Sequence seq) {
        if (seq == null || seq.isEmpty()) return "";
        return seq.head().stringValue();
    }

    public static String requireStringOrUntyped(Sequence seq) {
        if (seq == null || seq.isEmpty()) return "";
        Item item = seq.head();
        if (item instanceof StringValue sv) return sv.stringValue();
        if (item instanceof UntypedAtomic ua) return ua.stringValue();
        if (item instanceof NodeItem ni) return ni.stringValue();
        throw new XsltTypeError("XPTY0004", "Expected xs:string or xs:untypedAtomic, but got " + item.getClass().getSimpleName());
    }

    public static Sequence localNameFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            return StringValue.of(qv.localName());
        }
        throw new XsltTypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    public static Sequence namespaceUriFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            String uri = qv.namespaceUri();
            if (uri == null || uri.isEmpty()) {
                return Sequence.empty();
            }
            return StringValue.of(uri);
        }
        throw new XsltTypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    public static Sequence prefixFromQName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (head instanceof QNameValue qv) {
            String prefix = qv.prefix();
            if (prefix == null || prefix.isEmpty()) {
                return Sequence.empty();
            }
            return StringValue.of(prefix);
        }
        throw new XsltTypeError("XPTY0004", "Expected xs:QName, but got " + head.getClass().getSimpleName());
    }

    private static final Pattern TZ_PATTERN = Pattern.compile("(Z|[+-](?:0[0-9]|1[0-3]):[0-5][0-9]|[+-]14:00)$");

    public static Sequence dateTime(Sequence dateSeq, Sequence timeSeq) {
        if (dateSeq == null || dateSeq.isEmpty() || timeSeq == null || timeSeq.isEmpty()) {
            return Sequence.empty();
        }
        Item dItem = dateSeq.head();
        Item tItem = timeSeq.head();
        DateValue dVal;
        if (dItem instanceof DateValue dv) {
            dVal = dv;
        } else {
            dVal = DateValue.of(dItem.stringValue());
        }
        TimeValue tVal;
        if (tItem instanceof TimeValue tv) {
            tVal = tv;
        } else {
            tVal = TimeValue.of(tItem.stringValue());
        }

        LocalDate ld = dVal.asLocalDate();
        LocalTime lt = tVal.asLocalTime();

        String dTz = extractTimezone(dVal.rawString());
        String tTz = extractTimezone(tVal.rawString());

        if (dTz != null && tTz != null) {
            if (!normalizeTz(dTz).equals(normalizeTz(tTz))) {
                throw new XsltDynamicError("FORG0008", "dateTime(): Incompatible timezones: " + dTz + " and " + tTz);
            }
        }

        String tz = (tTz != null) ? tTz : ((dTz != null) ? dTz : "");
        if ("+00:00".equals(tz) || "-00:00".equals(tz)) {
            tz = "Z";
        }
        String iso = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE.format(ld) + "T"
                + java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt) + tz;
        return DateTimeValue.of(iso);
    }

    private static String extractTimezone(String raw) {
        if (raw == null) return null;
        Matcher m = TZ_PATTERN.matcher(raw.trim());
        return m.find() ? m.group(1) : null;
    }

    private static String normalizeTz(String tz) {
        if (tz == null) return "";
        if ("Z".equals(tz) || "+00:00".equals(tz) || "-00:00".equals(tz)) return "+00:00";
        return tz;
    }

    public static Sequence adjustDateTimeToTimezone(Sequence dtSeq, Sequence tzSeq) {
        if (dtSeq == null || dtSeq.isEmpty()) return Sequence.empty();
        Item head = dtSeq.head();
        LocalDateTime ldt;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof DateTimeValue dtv) {
            ldt = dtv.asLocalDateTime();
            if (dtv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = dtv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            ldt = java.time.format.DateTimeFormatter.ISO_DATE_TIME.parse(raw, LocalDateTime::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return DateTimeValue.of(ldt);
            }
            return head instanceof DateTimeValue ? (DateTimeValue) head : DateTimeValue.of(ldt);
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);

        LocalDateTime newLdt;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            newLdt = ldt.plusSeconds(diffSecs);
        } else {
            newLdt = ldt;
        }
        String tzStr = DateValue.formatOffset(newOffset);
        String baseStr = java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(newLdt);
        return new DateTimeValue(newLdt, newOffset, baseStr + tzStr);
    }

    public static Sequence adjustDateToTimezone(Sequence dSeq, Sequence tzSeq) {
        if (dSeq == null || dSeq.isEmpty()) return Sequence.empty();
        Item head = dSeq.head();
        LocalDate ld;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof DateValue dv) {
            ld = dv.asLocalDate();
            if (dv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = dv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            ld = java.time.format.DateTimeFormatter.ISO_DATE.parse(raw, LocalDate::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return new DateValue(ld, null, ld.toString());
            }
            return head instanceof DateValue ? (DateValue) head : new DateValue(ld, null, ld.toString());
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        ZoneOffset newOffset = ZoneOffset.ofTotalSeconds(targetSecs);

        LocalDate newLd;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            LocalDateTime ldt = ld.atStartOfDay().plusSeconds(diffSecs);
            newLd = ldt.toLocalDate();
        } else {
            newLd = ld;
        }
        String tzStr = DateValue.formatOffset(newOffset);
        return new DateValue(newLd, newOffset, newLd.toString() + tzStr);
    }

    public static Sequence adjustTimeToTimezone(Sequence tSeq, Sequence tzSeq) {
        if (tSeq == null || tSeq.isEmpty()) return Sequence.empty();
        Item head = tSeq.head();
        LocalTime lt;
        boolean hasTz = false;
        int currentOffsetSecs = 0;
        if (head instanceof TimeValue tv) {
            lt = tv.asLocalTime();
            if (tv.offset() != null) {
                hasTz = true;
                currentOffsetSecs = tv.offset().getTotalSeconds();
            }
        } else {
            String raw = head.stringValue().trim();
            lt = java.time.format.DateTimeFormatter.ISO_TIME.parse(raw, LocalTime::from);
            if (raw.endsWith("Z")) {
                hasTz = true;
                currentOffsetSecs = 0;
            } else {
                Matcher m = Pattern.compile("([+-])(\\d\\d):(\\d\\d)$").matcher(raw);
                if (m.find()) {
                    hasTz = true;
                    int sign = m.group(1).equals("-") ? -1 : 1;
                    currentOffsetSecs = sign * (Integer.parseInt(m.group(2)) * 3600 + Integer.parseInt(m.group(3)) * 60);
                }
            }
        }

        if (tzSeq == null || tzSeq.isEmpty()) {
            if (hasTz) {
                return new TimeValue(lt, null, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
            }
            return head instanceof TimeValue ? (TimeValue) head : new TimeValue(lt, null, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(lt));
        }

        Item tzItem = tzSeq.head();
        DurationValue dur;
        if (tzItem instanceof DurationValue dv) {
            dur = dv;
        } else {
            dur = DurationValue.parse(tzItem.stringValue(), AtomicType.DAY_TIME_DURATION);
        }
        int targetSecs = (int) Math.round(dur.totalSeconds());
        if (Math.abs(targetSecs) > 14 * 3600 || targetSecs % 60 != 0) {
            throw new XsltDynamicError("FODT0003", "Timezone duration exceeds 14 hours or not whole minutes: " + dur);
        }
        String tzSign = targetSecs < 0 ? "-" : "+";
        int absSecs = Math.abs(targetSecs);
        int tzH = absSecs / 3600;
        int tzM = (absSecs % 3600) / 60;
        String tzStr = String.format("%s%02d:%02d", tzSign, tzH, tzM);

        LocalTime newLt;
        if (hasTz) {
            int diffSecs = targetSecs - currentOffsetSecs;
            newLt = lt.plusSeconds(diffSecs);
        } else {
            newLt = lt;
        }
        return new TimeValue(newLt, java.time.format.DateTimeFormatter.ISO_LOCAL_TIME.format(newLt) + tzStr);
    }

    public static Sequence formatDate(Sequence dateSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(dateSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.DATE);
    }

    public static Sequence formatTime(Sequence timeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(timeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.TIME);
    }

    public static Sequence formatDateTime(Sequence dateTimeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return formatTemporal(dateTimeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq, TemporalKind.DATE_TIME);
    }

    private enum TemporalKind { DATE, TIME, DATE_TIME }

    private static Sequence formatTemporal(Sequence valueSeq, Sequence pictureSeq, Sequence langSeq, Sequence calSeq, Sequence placeSeq, TemporalKind kind) {
        if (valueSeq == null || valueSeq.isEmpty()) return Sequence.empty();
        if (pictureSeq == null || pictureSeq.isEmpty()) {
            throw new XsltDynamicError("XTDE1340", "Empty picture string");
        }
        String picture = pictureSeq.head().stringValue();

        String lang = (langSeq != null && !langSeq.isEmpty()) ? langSeq.head().stringValue().trim() : null;
        String cal = (calSeq != null && !calSeq.isEmpty()) ? calSeq.head().stringValue().trim() : null;

        LocalDate date = null;
        LocalTime time = null;
        String tzOffsetStr = null;

        Item head = valueSeq.head();
        String raw = null;
        if (head instanceof DateValue dv) {
            date = dv.asLocalDate();
            raw = dv.rawString();
            if (kind == TemporalKind.TIME) {
                throw new XsltDynamicError("XTDE1350", "Cannot format xs:date as time");
            }
        } else if (head instanceof TimeValue tv) {
            time = tv.asLocalTime();
            raw = tv.rawString();
            if (kind == TemporalKind.DATE) {
                throw new XsltDynamicError("XTDE1350", "Cannot format xs:time as date");
            }
        } else if (head instanceof DateTimeValue dtv) {
            date = dtv.asLocalDateTime().toLocalDate();
            time = dtv.asLocalDateTime().toLocalTime();
            raw = dtv.rawString();
        } else {
            String str = head.stringValue().trim();
            raw = str;
            if (kind == TemporalKind.DATE) {
                try {
                    date = LocalDate.parse(str.replaceFirst("Z|[+-].*$", ""));
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid date: " + str);
                }
            } else if (kind == TemporalKind.TIME) {
                try {
                    time = LocalTime.parse(str.replaceFirst("Z|[+-].*$", ""));
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid time: " + str);
                }
            } else {
                try {
                    LocalDateTime ldt = LocalDateTime.parse(str.replaceFirst("Z|[+-].*$", ""));
                    date = ldt.toLocalDate();
                    time = ldt.toLocalTime();
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid dateTime: " + str);
                }
            }
        }
        ZoneOffset offFallback = null;
        if (head instanceof DateTimeValue dtv) offFallback = dtv.offset();
        else if (head instanceof DateValue dv) offFallback = dv.offset();
        else if (head instanceof TimeValue tv) offFallback = tv.offset();

        if (offFallback != null) {
            tzOffsetStr = DateValue.formatOffset(offFallback);
            if ("Z".equals(tzOffsetStr)) tzOffsetStr = "+00:00";
        } else if (raw != null) {
            if (raw.endsWith("Z")) {
                tzOffsetStr = "+00:00";
            } else {
                Matcher m = Pattern.compile("([+-]\\d\\d:\\d\\d)$").matcher(raw);
                if (m.find()) {
                    tzOffsetStr = m.group(1);
                }
            }
        }

        StringBuilder prefix = new StringBuilder();
        if (cal != null && !cal.isEmpty() && !cal.equalsIgnoreCase("AD") && !cal.equalsIgnoreCase("ISO")) {
            prefix.append("[Calendar: AD]");
        }
        if (lang != null && !lang.isEmpty() && !lang.equalsIgnoreCase("en")) {
            prefix.append("[Language: en]");
        }

        String formatted = formatPicture(date, time, tzOffsetStr, picture, kind, lang, cal);
        return StringValue.of(prefix + formatted);
    }

    private static String formatPicture(LocalDate date, LocalTime time, String tzOffsetStr, String picture,
                                         TemporalKind kind, String lang, String calendar) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int len = picture.length();
        boolean hasEra = picture.contains("[E") || picture.contains("[e");
        while (i < len) {
            char c = picture.charAt(i);
            if (c == '[') {
                if (i + 1 < len && picture.charAt(i + 1) == '[') {
                    sb.append('[');
                    i += 2;
                    continue;
                }
                int close = picture.indexOf(']', i);
                if (close < 0) {
                    throw new XsltDynamicError("XTDE1340", "Unclosed variable marker '[' in picture: " + picture);
                }
                String marker = picture.substring(i + 1, close).trim();
                sb.append(evaluateDateComponent(date, time, tzOffsetStr, marker, kind, lang, calendar, hasEra));
                i = close + 1;
            } else if (c == ']') {
                if (i + 1 < len && picture.charAt(i + 1) == ']') {
                    sb.append(']');
                    i += 2;
                    continue;
                }
                throw new XsltDynamicError("XTDE1340", "Unescaped ']' in picture: " + picture);
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static String evaluateDateComponent(LocalDate date, LocalTime time, String tzOffsetStr, String marker,
                                                TemporalKind kind, String lang, String calendar, boolean hasEra) {
        if (marker.isEmpty()) {
            throw new XsltDynamicError("XTDE1340", "Empty variable marker '[]'");
        }
        char comp = marker.charAt(0);
        String formatMod = marker.length() > 1 ? marker.substring(1).trim() : "";

        String formatToken = formatMod;
        int minWidth = 0;
        int maxWidth = Integer.MAX_VALUE;
        if (formatMod.contains(",")) {
            int commaIdx = formatMod.indexOf(',');
            formatToken = formatMod.substring(0, commaIdx).trim();
            String widthMod = formatMod.substring(commaIdx + 1).trim();
            if (!widthMod.isEmpty()) {
                if (widthMod.contains("-")) {
                    String[] parts = widthMod.split("-", -1);
                    try {
                        if (!parts[0].isEmpty() && !parts[0].equals("*")) {
                            minWidth = Integer.parseInt(parts[0]);
                        }
                        if (parts.length > 1 && !parts[1].isEmpty() && !parts[1].equals("*")) {
                            maxWidth = Integer.parseInt(parts[1]);
                        }
                    } catch (NumberFormatException ignored) {}
                } else if (!widthMod.equals("*")) {
                    try {
                        minWidth = Integer.parseInt(widthMod);
                    } catch (NumberFormatException ignored) {}
                }
            }
        }

        if (kind == TemporalKind.TIME) {
            if (comp == 'Y' || comp == 'M' || comp == 'D' || comp == 'd' || comp == 'F' || comp == 'W' || comp == 'w' || comp == 'E') {
                throw new XsltDynamicError("XTDE1350", "Date component '" + comp + "' not available for xs:time");
            }
        } else if (kind == TemporalKind.DATE) {
            if (comp == 'H' || comp == 'h' || comp == 'm' || comp == 's' || comp == 'f' || comp == 'P') {
                throw new XsltDynamicError("XTDE1350", "Time component '" + comp + "' not available for xs:date");
            }
        }

        switch (comp) {
            case 'Y' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'Y' not available");
                int year = hasEra ? Math.abs(date.getYear()) : date.getYear();
                return formatNumericComponent(year, formatToken, minWidth, maxWidth, 1);
            }
            case 'M' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'M' not available");
                int month = date.getMonthValue();
                if (formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    String[] names = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
                    String name = names[month - 1];
                    String res;
                    if (formatToken.startsWith("Nn")) res = name;
                    else if (formatToken.startsWith("N")) res = name.toUpperCase();
                    else res = name.toLowerCase();

                    if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                        res = res.substring(0, maxWidth);
                    }
                    if (minWidth > 0 && res.length() < minWidth) {
                        res = res + " ".repeat(minWidth - res.length());
                    }
                    return res;
                }
                return formatNumericComponent(month, formatToken, minWidth, maxWidth, 1);
            }
            case 'D' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'D' not available");
                int day = date.getDayOfMonth();
                return formatNumericComponent(day, formatToken, minWidth, maxWidth, 1);
            }
            case 'd' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'd' not available");
                int dayOfYear = date.getDayOfYear();
                return formatNumericComponent(dayOfYear, formatToken, minWidth, maxWidth, 1);
            }
            case 'F' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'F' not available");
                java.time.DayOfWeek dow = date.getDayOfWeek();
                String[] days = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};
                String dayName = days[dow.getValue() - 1];
                if (formatToken.isEmpty() || formatToken.startsWith("N") || formatToken.startsWith("n")) {
                    String res;
                    if (formatToken.startsWith("Nn") || formatToken.isEmpty()) res = dayName;
                    else if (formatToken.startsWith("N")) res = dayName.toUpperCase();
                    else res = dayName.toLowerCase();

                    if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                        if (maxWidth >= 3 && minWidth <= 3) {
                            res = res.substring(0, 3);
                        } else {
                            res = res.substring(0, maxWidth);
                        }
                    }
                    if (minWidth > 0 && res.length() < minWidth) {
                        res = res + " ".repeat(minWidth - res.length());
                    }
                    return res;
                }
                return formatNumericComponent(dow.getValue(), formatToken, minWidth, maxWidth, 1);
            }
            case 'W' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'W' not available");
                int weekOfYear = date.get(java.time.temporal.WeekFields.ISO.weekOfWeekBasedYear());
                return formatNumericComponent(weekOfYear, formatToken, minWidth, maxWidth, 1);
            }
            case 'w' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'w' not available");
                int weekOfMonth = date.get(java.time.temporal.WeekFields.ISO.weekOfMonth());
                return formatNumericComponent(weekOfMonth, formatToken, minWidth, maxWidth, 1);
            }
            case 'H' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'H' not available");
                int hour = time.getHour();
                return formatNumericComponent(hour, formatToken, minWidth, maxWidth, 1);
            }
            case 'h' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'h' not available");
                int hour = time.getHour() % 12;
                if (hour == 0) hour = 12;
                return formatNumericComponent(hour, formatToken, minWidth, maxWidth, 1);
            }
            case 'P' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'P' not available");
                boolean pm = time.getHour() >= 12;
                String res;
                if ("Nn".equals(formatToken)) {
                    res = pm ? "Pm" : "Am";
                } else if ("N".equals(formatToken)) {
                    res = pm ? "PM" : "AM";
                } else if ("n".equals(formatToken)) {
                    res = pm ? "pm" : "am";
                } else if (formatToken != null && formatToken.startsWith("N")) {
                    res = pm ? "P.M." : "A.M.";
                } else {
                    res = pm ? "p.m." : "a.m.";
                }
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                return res;
            }
            case 'm' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'm' not available");
                int minute = time.getMinute();
                return formatNumericComponent(minute, formatToken, minWidth, maxWidth, 2);
            }
            case 's' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 's' not available");
                int sec = time.getSecond();
                return formatNumericComponent(sec, formatToken, minWidth, maxWidth, 2);
            }
            case 'f' -> {
                if (time == null) throw new XsltDynamicError("XTDE1350", "Time component 'f' not available");
                return formatFractionalSeconds(time, formatToken, minWidth, maxWidth);
            }
            case 'Z' -> {
                if (tzOffsetStr == null) return "";
                int hours = 0;
                int minutes = 0;
                String sign = "+";
                if (tzOffsetStr.length() >= 6) {
                    sign = tzOffsetStr.substring(0, 1);
                    hours = Integer.parseInt(tzOffsetStr.substring(1, 3));
                    minutes = Integer.parseInt(tzOffsetStr.substring(4, 6));
                }
                if (formatToken.contains("t") && hours == 0 && minutes == 0) {
                    return "Z";
                }
                if (formatToken.contains("0101")) {
                    return String.format("%s%02d%02d", sign, hours, minutes);
                }
                if (formatToken.contains("01")) {
                    if (minutes == 0) return String.format("%s%02d", sign, hours);
                    return String.format("%s%02d:%02d", sign, hours, minutes);
                }
                if (formatToken.contains("1")) {
                    if (minutes == 0) return String.format("%s%d", sign, hours);
                    return String.format("%s%d:%02d", sign, hours, minutes);
                }
                return String.format("%s%02d:%02d", sign, hours, minutes);
            }
            case 'z' -> {
                if (tzOffsetStr == null) return "";
                int hours = 0;
                int minutes = 0;
                String sign = "+";
                if (tzOffsetStr.length() >= 6) {
                    sign = tzOffsetStr.substring(0, 1);
                    hours = Integer.parseInt(tzOffsetStr.substring(1, 3));
                    minutes = Integer.parseInt(tzOffsetStr.substring(4, 6));
                }
                String offsetPart;
                if (formatToken.startsWith("0")) {
                    if (minutes == 0) {
                        offsetPart = sign + hours;
                    } else {
                        offsetPart = String.format("%s%d:%02d", sign, hours, minutes);
                    }
                } else if (minWidth == 2 && maxWidth == 2) {
                    if (minutes == 0) {
                        offsetPart = String.format("%s%02d", sign, hours);
                    } else {
                        offsetPart = String.format("%s%02d:%02d", sign, hours, minutes);
                    }
                } else {
                    offsetPart = String.format("%s%02d:%02d", sign, hours, minutes);
                }
                return "GMT" + offsetPart;
            }
            case 'C' -> {
                return calendar != null && !calendar.isEmpty() ? calendar : "ISO";
            }
            case 'E' -> {
                if (date == null) throw new XsltDynamicError("XTDE1350", "Date component 'E' not available");
                boolean ad = date.getYear() > 0;
                String res;
                if (formatToken.startsWith("n")) {
                    res = ad ? "ad" : "bc";
                } else {
                    res = ad ? "AD" : "BC";
                }
                if (maxWidth != Integer.MAX_VALUE && res.length() > maxWidth) {
                    res = res.substring(0, maxWidth);
                }
                return res;
            }
            default -> throw new XsltDynamicError("XTDE1340", "Invalid component specifier: " + comp);
        }
    }

    private static String formatFractionalSeconds(LocalTime time, String formatToken, int minWidth, int maxWidth) {
        int nano = time.getNano();
        String nanoStr = String.format("%09d", nano);
        int sigLen = 9;
        while (sigLen > 1 && nanoStr.charAt(sigLen - 1) == '0') {
            sigLen--;
        }

        int minDigits = 1;
        int maxDigits = 9;
        if (minWidth > 0 || maxWidth != Integer.MAX_VALUE) {
            if (minWidth > 0) minDigits = minWidth;
            if (maxWidth != Integer.MAX_VALUE) maxDigits = maxWidth;
        } else if (!formatToken.isEmpty()) {
            int zeroes = 0;
            for (char ch : formatToken.toCharArray()) {
                if (ch == '0' || ch == '1') zeroes++;
            }
            if (zeroes > 0) {
                minDigits = zeroes;
                maxDigits = zeroes;
            }
        }

        int len = Math.max(minDigits, Math.min(sigLen, maxDigits));
        if (len <= 9) {
            String sub = nanoStr.substring(0, len);
            if (sub.length() < minDigits) {
                sub = sub + "0".repeat(minDigits - sub.length());
            }
            return sub;
        } else {
            return nanoStr + "0".repeat(len - 9);
        }
    }

    private static String formatNumericComponent(int value, String formatToken, int minWidth, int maxWidth, int defaultMinDigits) {
        boolean isNegative = value < 0;
        int absVal = Math.abs(value);

        if (!formatToken.isEmpty()) {
            if (formatToken.startsWith("W") || formatToken.startsWith("w")) {
                boolean ordinal = formatToken.endsWith("o") || formatToken.endsWith("t");
                return toEnglishWords(absVal, ordinal, formatToken);
            }
            if (formatToken.startsWith("I")) {
                return toRomanNumeral(absVal).toUpperCase();
            }
            if (formatToken.startsWith("i")) {
                return toRomanNumeral(absVal).toLowerCase();
            }
            if (formatToken.equals("A") || formatToken.equals("a")) {
                return toAlpha(absVal, formatToken.equals("a"));
            }
        }

        boolean ordinal = formatToken.endsWith("o") || formatToken.endsWith("t");
        String numToken = ordinal ? formatToken.substring(0, formatToken.length() - 1) : formatToken;

        int zeroChar = '0';
        int tokenDigits = 0;
        for (int i = 0; i < numToken.length(); ) {
            int cp = numToken.codePointAt(i);
            if (Character.isDigit(cp)) {
                if (zeroChar == '0') {
                    zeroChar = cp - Character.getNumericValue(cp);
                }
                tokenDigits++;
            }
            i += Character.charCount(cp);
        }

        int minDigits = (minWidth > 0) ? minWidth : (tokenDigits > 0 ? tokenDigits : defaultMinDigits);
        int maxDigits = (maxWidth != Integer.MAX_VALUE) ? maxWidth : Integer.MAX_VALUE;

        if (tokenDigits > 1 && numToken.codePointAt(0) == zeroChar && minWidth == 0 && maxWidth == Integer.MAX_VALUE) {
            minDigits = tokenDigits;
            maxDigits = tokenDigits;
        }

        String res = String.valueOf(absVal);
        if (res.length() < minDigits) {
            res = "0".repeat(minDigits - res.length()) + res;
        }
        if (res.length() > maxDigits) {
            res = res.substring(res.length() - maxDigits);
        }

        if (zeroChar != '0') {
            StringBuilder digitsSb = new StringBuilder();
            for (char ch : res.toCharArray()) {
                if (ch >= '0' && ch <= '9') {
                    digitsSb.appendCodePoint(zeroChar + (ch - '0'));
                } else {
                    digitsSb.append(ch);
                }
            }
            res = digitsSb.toString();
        }

        if (ordinal) {
            res = res + getOrdinalSuffix(absVal);
        }
        if (isNegative) {
            res = "-" + res;
        }
        return res;
    }

    private static String getOrdinalSuffix(int val) {
        int rem100 = Math.abs(val) % 100;
        if (rem100 >= 11 && rem100 <= 13) {
            return "th";
        }
        return switch (Math.abs(val) % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
    }

    private static String toAlpha(int n, boolean lower) {
        if (n <= 0) return "0";
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            n--;
            sb.append((char) ('A' + (n % 26)));
            n /= 26;
        }
        String s = sb.reverse().toString();
        return lower ? s.toLowerCase() : s;
    }

    private static final String[] UNITS = {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] TENS = {
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] ORDINAL_UNITS = {
            "zeroth", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"
    };
    private static final String[] ORDINAL_TENS = {
            "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"
    };

    private static String toEnglishWords(int n, boolean ordinal, String caseMode) {
        if (n == 0) {
            return applyCase(ordinal ? "zeroth" : "zero", caseMode);
        }
        StringBuilder sb = new StringBuilder();
        int thousands = n / 1000;
        int rem = n % 1000;
        int hundreds = rem / 100;
        int rem2 = rem % 100;

        if (thousands > 0) {
            sb.append(UNITS[thousands]).append(" thousand");
            if (hundreds == 0 && rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 8);
                sb.append("thousandth");
            }
        }

        if (hundreds > 0) {
            if (thousands > 0) {
                sb.append(" ");
            }
            sb.append(UNITS[hundreds]).append(" hundred");
            if (rem2 == 0 && ordinal) {
                sb.setLength(sb.length() - 7);
                sb.append("hundredth");
            }
        }

        if (rem2 > 0) {
            if (thousands > 0 || hundreds > 0) {
                sb.append(" and ");
            }
            if (rem2 < 20) {
                sb.append(ordinal ? ORDINAL_UNITS[rem2] : UNITS[rem2]);
            } else {
                int t = rem2 / 10;
                int o = rem2 % 10;
                if (o == 0) {
                    sb.append(ordinal ? ORDINAL_TENS[t] : TENS[t]);
                } else {
                    sb.append(TENS[t]).append(" ").append(ordinal ? ORDINAL_UNITS[o] : UNITS[o]);
                }
            }
        }

        return applyCase(sb.toString(), caseMode);
    }

    private static String applyCase(String words, String caseMode) {
        if (caseMode == null || caseMode.isEmpty()) return words;
        if (caseMode.startsWith("Ww") || caseMode.startsWith("Nn")) {
            String[] parts = words.split(" ");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) sb.append(" ");
                String p = parts[i];
                if (p.isEmpty()) continue;
                if ("and".equalsIgnoreCase(p) && i > 0) {
                    sb.append("and");
                } else {
                    sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1).toLowerCase());
                }
            }
            return sb.toString();
        } else if (caseMode.startsWith("W") || caseMode.startsWith("N")) {
            return words.toUpperCase();
        } else {
            return words.toLowerCase();
        }
    }

    private static final int[] ROMAN_VALUES = {1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
    private static final String[] ROMAN_SYMBOLS = {"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};

    private static String toRomanNumeral(int n) {
        if (n <= 0 || n > 3999) return String.valueOf(n);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ROMAN_VALUES.length; i++) {
            while (n >= ROMAN_VALUES[i]) {
                sb.append(ROMAN_SYMBOLS[i]);
                n -= ROMAN_VALUES[i];
            }
        }
        return sb.toString();
    }

    public static double toDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Double.NaN;
        Item item = seq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerItem iv) return iv.asDouble();
        if (item instanceof DecimalValue dv) return dv.asDouble();
        try {
            return Double.parseDouble(item.stringValue().trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    // --- Map Functions ---
    public static Sequence mapEntry(Sequence key, Sequence value) {
        if (key == null || key.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be empty in map:entry");
        }
        if (key.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Map key cannot contain multiple items in map:entry");
        }
        if (key.head() instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function item in map:entry");
        }
        Sequence atomKey = XdmCoercion.atomize(key);
        if (atomKey.size() != 1) {
            throw new XsltTypeError("XPTY0004", "Map key must atomize to a single atomic value in map:entry");
        }
        Item keyItem = atomKey.head();
        if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map:entry");
        }
        return MapItem.of(keyItem, value != null ? value : EmptySequence.INSTANCE);
    }

    public static Sequence mapGet(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        if (keySeq == null || keySeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        if (keySeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Key argument to map:get cannot contain multiple items");
        }
        if (keySeq.head() instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Key argument to map:get cannot be a function item");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1) {
            return EmptySequence.INSTANCE;
        }
        return mapItem.get(atomKey.head());
    }

    public static Sequence mapPut(Sequence mapSeq, Sequence keySeq, Sequence valueSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            throw new XsltTypeError("XPTY0004", "Expected map item in map:put");
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be empty in map:put");
        }
        if (keySeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Map key cannot contain multiple items in map:put");
        }
        if (keySeq.head() instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function item in map:put");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1) {
            throw new XsltTypeError("XPTY0004", "Map key must atomize to a single atomic value in map:put");
        }
        Item keyItem = atomKey.head();
        if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map:put");
        }
        return mapItem.put(keyItem, valueSeq != null ? valueSeq : EmptySequence.INSTANCE);
    }

    public static Sequence mapContains(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return BooleanValue.FALSE;
        }
        if (keySeq == null || keySeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        if (keySeq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Key argument to map:contains cannot contain multiple items");
        }
        if (keySeq.head() instanceof FunctionItem) {
            throw new XsltTypeError("XPTY0004", "Key argument to map:contains cannot be a function item");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1) {
            return BooleanValue.FALSE;
        }
        return BooleanValue.of(mapItem.contains(atomKey.head()));
    }

    public static Sequence mapRemove(Sequence mapSeq, Sequence keysSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        if (keysSeq == null || keysSeq.isEmpty()) {
            return mapItem;
        }
        MapItem current = mapItem;
        SequenceIterator it = keysSeq.iterate();
        while (it.hasNext()) {
            Item key = it.next();
            if (key instanceof FunctionItem) {
                throw new XsltTypeError("XPTY0004", "Key in map:remove cannot be a function item");
            }
            Sequence atomKey = XdmCoercion.atomize(Sequence.of(key));
            if (atomKey.size() == 1) {
                current = current.remove(atomKey.head());
            }
        }
        return current;
    }

    public static Sequence mapKeys(Sequence mapSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        Sequence.Builder builder = Sequence.builder();
        for (Item k : mapItem.keys()) {
            builder.add(k);
        }
        return builder.build();
    }

    public static Sequence mapSize(Sequence mapSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return IntegerValue.ZERO;
        }
        return IntegerValue.of(mapItem.mapSize());
    }

    public static Sequence mapMerge(Sequence mapsSeq) {
        return mapMerge(mapsSeq, null);
    }

    public static Sequence mapMerge(Sequence mapsSeq, Sequence options) {
        if (mapsSeq == null || mapsSeq.isEmpty()) {
            return MapItem.EMPTY;
        }
        String duplicates = "use-first";
        if (options != null && !options.isEmpty() && options.head() instanceof MapItem optMap) {
            Sequence dupSeq = optMap.get(StringValue.of("duplicates"));
            if (dupSeq != null && !dupSeq.isEmpty()) {
                duplicates = dupSeq.head().stringValue().trim();
            }
        }
        MapItem.Builder builder = MapItem.builder();
        SequenceIterator it = mapsSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof MapItem mapItem)) {
                throw new XsltTypeError("XPTY0004", "Operand in map:merge must be a map, found: " + item);
            }
            for (var entry : mapItem.getEntries().entrySet()) {
                if ("use-last".equals(duplicates)) {
                    builder.put(entry.getKey(), entry.getValue());
                } else if ("combine".equals(duplicates)) {
                    Sequence existing = builder.get(entry.getKey());
                    builder.put(entry.getKey(), existing == null ? entry.getValue() : Sequence.concat(existing, entry.getValue()));
                } else if ("reject".equals(duplicates)) {
                    if (builder.containsKey(entry.getKey())) {
                        throw new XsltDynamicError("FOJS0003", "Duplicate key found in map:merge: " + entry.getKey().item());
                    }
                    builder.put(entry.getKey(), entry.getValue());
                } else { // "use-first" (default)
                    if (!builder.containsKey(entry.getKey())) {
                        builder.put(entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        return builder.build();
    }

    public static Sequence mapForEach(Sequence mapSeq, Sequence actionSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || actionSeq == null || actionSeq.isEmpty()) {
            return Sequence.empty();
        }
        Item mapItem = mapSeq.head();
        if (!(mapItem instanceof MapItem mi)) {
            throw new XsltTypeError("XPTY0004", "First argument to map:for-each must be a map, found: " + mapItem);
        }
        Item actionItem = actionSeq.head();
        if (!(actionItem instanceof FunctionItem fi)) {
            throw new XsltTypeError("XPTY0004", "Second argument to map:for-each must be a function, found: " + actionItem);
        }
        List<Item> result = new ArrayList<>();
        for (java.util.Map.Entry<Item, Sequence> entry : mi.asMap().entrySet()) {
            Sequence res = fi.invoke(List.of(Sequence.of(entry.getKey()), entry.getValue()));
            if (res != null && !res.isEmpty()) {
                SequenceIterator it = res.iterate();
                while (it.hasNext()) {
                    result.add(it.next());
                }
            }
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence mapFind(Sequence input, Sequence keySeq) {
        if (input == null || input.isEmpty() || keySeq == null || keySeq.isEmpty()) {
            return Sequence.empty();
        }
        Item key = keySeq.head();
        Sequence.Builder builder = Sequence.builder();
        collectMapFind(input, key, builder);
        return builder.build();
    }

    private static void collectMapFind(Sequence seq, Item key, Sequence.Builder builder) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem mapItem) {
                if (mapItem.contains(key)) {
                    builder.addSequence(mapItem.get(key));
                }
                for (Sequence val : mapItem.asMap().values()) {
                    collectMapFind(val, key, builder);
                }
            }
        }
    }

    // --- Array Functions ---
    public static Sequence arraySize(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return IntegerValue.ZERO;
        }
        return IntegerValue.of(arrayItem.arrayLength());
    }

    public static Sequence arrayGet(Sequence arraySeq, Sequence posSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return Sequence.empty();
        }
        int pos = (int) Math.round(toDouble(posSeq));
        return arrayItem.get(pos);
    }

    public static Sequence arrayPut(Sequence arraySeq, Sequence posSeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new IllegalArgumentException("XPTY0004: Expected array in array:put");
        }
        int pos = (int) Math.round(toDouble(posSeq));
        return arrayItem.put(pos, member != null ? member : Sequence.empty());
    }

    public static Sequence arrayAppend(Sequence arraySeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new IllegalArgumentException("XPTY0004: Expected array in array:append");
        }
        return arrayItem.append(member != null ? member : Sequence.empty());
    }

    public static Sequence arrayInsertBefore(Sequence arraySeq, Sequence posSeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new IllegalArgumentException("XPTY0004: Expected array in array:insert-before");
        }
        int pos = (int) Math.round(Double.parseDouble(posSeq.head().stringValue()));
        return arrayItem.insertBefore(pos, member != null ? member : Sequence.empty());
    }

    public static Sequence arrayRemove(Sequence arraySeq, Sequence posSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new IllegalArgumentException("XPTY0004: Expected array in array:remove");
        }
        List<Integer> positions = new ArrayList<>();
        SequenceIterator it = posSeq.iterate();
        while (it.hasNext()) {
            positions.add((int) Math.round(Double.parseDouble(it.next().stringValue())));
        }
        positions.sort(Collections.reverseOrder());
        ArrayItem result = arrayItem;
        for (int p : positions) {
            result = result.remove(p);
        }
        return result;
    }

    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        int start = (int) Math.round(toDouble(startSeq));
        return arrayItem.subarray(start, arrayItem.arrayLength() - start + 1);
    }

    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq, Sequence lenSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        int start = (int) Math.round(toDouble(startSeq));
        int len = (int) Math.round(toDouble(lenSeq));
        return arrayItem.subarray(start, len);
    }

    public static Sequence arrayHead(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return Sequence.empty();
        }
        return arrayItem.get(1);
    }

    public static Sequence arrayTail(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        if (arrayItem.arrayLength() <= 1) return ArrayItem.EMPTY;
        return arrayItem.subarray(2, arrayItem.arrayLength() - 1);
    }

    public static Sequence arrayReverse(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        List<Sequence> rev = new ArrayList<>(arrayItem.members());
        Collections.reverse(rev);
        return new ArrayItem(rev);
    }

    public static Sequence arrayJoin(Sequence arraysSeq) {
        if (arraysSeq == null || arraysSeq.isEmpty()) {
            return ArrayItem.EMPTY;
        }
        List<Sequence> all = new ArrayList<>();
        SequenceIterator it = arraysSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem arr) {
                all.addAll(arr.members());
            }
        }
        return new ArrayItem(all);
    }

    public static Sequence arrayFlatten(Sequence input) {
        if (input == null || input.isEmpty()) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        flattenInput(input, builder);
        return builder.build();
    }

    private static void flattenInput(Sequence seq, Sequence.Builder builder) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem arr) {
                for (Sequence member : arr.members()) {
                    flattenInput(member, builder);
                }
            } else {
                builder.add(item);
            }
        }
    }

    public static Sequence stringJoin(Sequence seq) {
        return stringJoin(seq, StringValue.EMPTY);
    }

    public static Sequence stringToCodepoints(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        String str = arg.head().stringValue();
        int len = str.length();
        if (len == 0) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        for (int i = 0; i < len; ) {
            int cp = str.codePointAt(i);
            builder.add(IntegerValue.of(cp));
            i += Character.charCount(cp);
        }
        return builder.build();
    }

    public static Sequence codepointsToString(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return StringValue.EMPTY;
        }
        int size = arg.size();
        StringBuilder sb = size > 0 ? new StringBuilder(size) : new StringBuilder();
        SequenceIterator it = arg.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            long cp;
            if (item instanceof AtomicItem ai) {
                cp = ai.asLong();
            } else {
                cp = Long.parseLong(item.stringValue());
            }
            sb.appendCodePoint((int) cp);
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence stringJoin(Sequence seq, Sequence sepSeq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String sep = (sepSeq != null && !sepSeq.isEmpty()) ? sepSeq.head().stringValue() : "";
        StringBuilder sb = new StringBuilder();
        SequenceIterator it = seq.iterate();
        boolean first = true;
        while (it.hasNext()) {
            if (!first) sb.append(sep);
            sb.append(it.next().stringValue());
            first = false;
        }
        return StringValue.of(sb.toString());
    }

    // --- JSON Functions ---
    public static Sequence parseJson(Sequence jsonSeq) {
        return JsonParser.parse(jsonSeq, null);
    }

    public static Sequence parseJson(Sequence jsonSeq, Sequence optionsSeq) {
        return JsonParser.parse(jsonSeq, optionsSeq);
    }

    public static Sequence jsonToXml(Sequence jsonSeq) {
        return JsonToXmlConverter.convert(jsonSeq, null);
    }

    public static Sequence jsonToXml(Sequence jsonSeq, Sequence optionsSeq) {
        return JsonToXmlConverter.convert(jsonSeq, optionsSeq);
    }

    public static Sequence xmlToJson(Sequence nodeSeq) {
        return XmlToJsonConverter.convert(nodeSeq, null);
    }

    public static Sequence xmlToJson(Sequence nodeSeq, Sequence optionsSeq) {
        return XmlToJsonConverter.convert(nodeSeq, optionsSeq);
    }

    // --- Sequence Cardinality Functions ---
    public static Sequence zeroOrOne(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        SequenceIterator it = seq.iterate();
        Item first = it.next();
        if (it.hasNext()) {
            throw new XsltDynamicError("FORG0003", "fn:zero-or-one called with a sequence of more than one item");
        }
        return first;
    }

    public static Sequence oneOrMore(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            throw new XsltDynamicError("FORG0004", "fn:one-or-more called with an empty sequence");
        }
        return seq;
    }

    public static Sequence exactlyOne(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            throw new XsltDynamicError("FORG0005", "fn:exactly-one called with an empty sequence");
        }
        SequenceIterator it = seq.iterate();
        Item first = it.next();
        if (it.hasNext()) {
            throw new XsltDynamicError("FORG0005", "fn:exactly-one called with a sequence of more than one item");
        }
        return first;
    }

    public static Sequence unordered(Sequence seq) {
        return seq != null ? seq : Sequence.empty();
    }

    // --- System / Introspection Functions ---
    private static final List<String> XSL_SYSTEM_PROPERTIES = List.of(
            "version",
            "vendor",
            "vendor-url",
            "product-name",
            "product-version",
            "is-schema-aware",
            "supports-serialization",
            "supports-backwards-compatibility",
            "supports-namespace-axis",
            "supports-streaming",
            "supports-dynamic-evaluation",
            "xpath-version",
            "xsd-version"
    );

    public static Sequence availableSystemProperties() {
        List<Item> result = new ArrayList<>(XSL_SYSTEM_PROPERTIES.size());
        for (String prop : XSL_SYSTEM_PROPERTIES) {
            result.add(QNameValue.of("xsl", "http://www.w3.org/1999/XSL/Transform", prop));
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence systemProperty(Sequence propSeq) {
        if (propSeq == null || propSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item head = propSeq.head();
        String local;
        String uri = null;
        if (head instanceof QNameValue qnv) {
            local = qnv.localName();
            uri = qnv.namespaceUri();
        } else {
            String prop = head.stringValue().trim();
            local = prop;
            if (local.startsWith("Q{") && local.contains("}")) {
                int end = local.indexOf('}');
                uri = local.substring(2, end);
                local = local.substring(end + 1);
            } else if (local.contains("}")) {
                local = local.substring(local.indexOf('}') + 1);
            } else if (local.contains(":")) {
                String prefix = local.substring(0, local.indexOf(':'));
                local = local.substring(local.indexOf(':') + 1);
                if ("xsl".equals(prefix)) {
                    uri = "http://www.w3.org/1999/XSL/Transform";
                }
            }
        }

        if (uri != null && !uri.isEmpty() && !"http://www.w3.org/1999/XSL/Transform".equals(uri)) {
            return StringValue.EMPTY;
        }

        return switch (local) {
            case "version" -> StringValue.of("3.0");
            case "vendor" -> StringValue.of("Dagn\u00fd");
            case "vendor-url" -> StringValue.of("https://github.com/lyca/dagny");
            case "product-name" -> StringValue.of("Dagn\u00fd");
            case "product-version" -> StringValue.of("1.0.0");
            case "is-schema-aware" -> StringValue.of("no");
            case "supports-streaming" -> StringValue.of("no");
            case "supports-backwards-compatibility" -> StringValue.of("yes");
            case "supports-namespace-axis" -> StringValue.of("no");
            case "supports-serialization" -> StringValue.of("yes");
            case "supports-dynamic-evaluation" -> StringValue.of("yes");
            case "xpath-version" -> StringValue.of("3.1");
            case "xsd-version" -> StringValue.of("1.1");
            default -> StringValue.EMPTY;
        };
    }

    public static Sequence functionAvailable(Sequence nameSeq) {
        return functionAvailable(nameSeq, null);
    }

    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        int arity = aritySeq != null && !aritySeq.isEmpty() ? (int) Math.round(toDouble(aritySeq)) : -1;
        String local = name;
        String uri = null;
        if (name.startsWith("Q{")) {
            int end = name.indexOf('}');
            uri = name.substring(2, end);
            local = name.substring(end + 1);
        } else if (name.contains(":")) {
            String prefix = name.substring(0, name.indexOf(':'));
            local = name.substring(name.indexOf(':') + 1);
            if ("fn".equals(prefix) || "xpath".equals(prefix)) uri = FunctionRegistry.FN_URI;
            else if ("map".equals(prefix)) uri = FunctionRegistry.MAP_URI;
            else if ("array".equals(prefix)) uri = FunctionRegistry.ARRAY_URI;
            else if ("math".equals(prefix)) uri = FunctionRegistry.MATH_URI;
            else if ("xs".equals(prefix)) uri = FunctionRegistry.XS_URI;
            else {
                return BooleanValue.FALSE;
            }
        }
        if (uri == null || uri.isEmpty()) uri = FunctionRegistry.FN_URI;

        if (arity >= 0) {
            return BooleanValue.of(FunctionRegistry.standard().lookup(uri, local, arity) != null);
        }
        for (int a = 0; a <= 5; a++) {
            if (FunctionRegistry.standard().lookup(uri, local, a) != null) {
                return BooleanValue.TRUE;
            }
        }
        return BooleanValue.FALSE;
    }

    private static final java.util.Set<String> KNOWN_XSLT_ELEMENTS = java.util.Set.of(
            "apply-imports", "apply-templates", "attribute", "attribute-set", "break",
            "call-template", "catch", "character-map", "choose", "comment", "copy",
            "copy-of", "element", "evaluate", "fallback", "for-each", "for-each-group",
            "fork", "function", "if", "import", "include", "iterate", "key", "matching-substring",
            "message", "mode", "namespace", "namespace-alias", "next-iteration", "next-match",
            "non-matching-substring", "number", "on-completion", "otherwise", "output",
            "output-character", "package", "param", "perform-sort", "preserve-space",
            "processing-instruction", "result-document", "sequence", "sort", "strip-space",
            "stylesheet", "template", "text", "transform", "try", "use-package", "value-of",
            "variable", "when", "with-param"
    );

    public static Sequence elementAvailable(Sequence nameSeq) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        String local = name;
        if (local.contains("}")) {
            local = local.substring(local.indexOf('}') + 1);
        } else if (local.contains(":")) {
            local = local.substring(local.indexOf(':') + 1);
        }
        return BooleanValue.of(KNOWN_XSLT_ELEMENTS.contains(local));
    }

    private static final java.util.Set<String> KNOWN_SCHEMA_TYPES = java.util.Set.of(
            "anyType", "anySimpleType", "anyAtomicType", "untyped", "untypedAtomic",
            "string", "boolean", "decimal", "float", "double", "duration",
            "dateTime", "time", "date", "gYearMonth", "gYear", "gMonthDay", "gDay", "gMonth",
            "hexBinary", "base64Binary", "anyURI", "QName", "NOTATION",
            "normalizedString", "token", "language", "NMTOKEN", "NMTOKENS", "Name", "NCName",
            "ID", "IDREF", "IDREFS", "ENTITY", "ENTITIES",
            "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
            "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
            "positiveInteger", "yearMonthDuration", "dayTimeDuration", "dateTimeStamp", "error"
    );

    public static Sequence typeAvailable(Sequence nameSeq) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        String uri = "";
        String local = name;
        if (name.startsWith("Q{") && name.contains("}")) {
            int closeIdx = name.indexOf('}');
            uri = name.substring(2, closeIdx);
            local = name.substring(closeIdx + 1);
        } else if (name.contains(":")) {
            int colon = name.indexOf(':');
            String prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
            if ("xs".equals(prefix) || "xsd".equals(prefix)) {
                uri = "http://www.w3.org/2001/XMLSchema";
            } else {
                return BooleanValue.FALSE;
            }
        } else {
            return BooleanValue.FALSE;
        }

        if ("http://www.w3.org/2001/XMLSchema".equals(uri)) {
            return BooleanValue.of(KNOWN_SCHEMA_TYPES.contains(local));
        }
        return BooleanValue.FALSE;
    }

    public static Sequence apply(Sequence fnSeq, Sequence arraySeq) {
        if (fnSeq == null || fnSeq.isEmpty() || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "First argument to fn:apply must be a function item");
        }
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arr)) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:apply must be an array");
        }
        if (arr.arrayLength() != fn.arity()) {
            throw new XsltDynamicError("FOAP0001", "Array size (" + arr.arrayLength() + ") does not match function arity (" + fn.arity() + ")");
        }
        List<Sequence> args = new ArrayList<>(arr.arrayLength());
        for (int i = 1; i <= arr.arrayLength(); i++) {
            args.add(arr.get(i));
        }
        return fn.invoke(args);
    }

    public static Sequence langNode(Sequence testSeq, NodeStore store, int nodeId) {
        if (testSeq == null || testSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String test = testSeq.head().stringValue().trim();
        if (store == null || nodeId < 0) {
            return BooleanValue.FALSE;
        }
        int curr = nodeId;
        String xmlLang = null;
        while (curr >= 0) {
            int attr = store.getFirstAttribute(curr);
            while (attr >= 0) {
                int nameCode = store.getNameCode(attr);
                String local = store.getNamePool().getLocalName(nameCode);
                String uri = store.getNamePool().getUri(nameCode);
                if ("lang".equals(local) && "http://www.w3.org/XML/1998/namespace".equals(uri)) {
                    xmlLang = store.getStringValue(attr);
                    break;
                }
                attr = store.getNextAttribute(attr);
            }
            if (xmlLang != null) break;
            curr = store.getParent(curr);
        }
        if (xmlLang == null) {
            return BooleanValue.FALSE;
        }
        xmlLang = xmlLang.trim();
        boolean matches = xmlLang.equalsIgnoreCase(test) ||
                (xmlLang.length() > test.length() &&
                 xmlLang.substring(0, test.length()).equalsIgnoreCase(test) &&
                 xmlLang.charAt(test.length()) == '-');
        return BooleanValue.of(matches);
    }

    public static Sequence formatInteger(Sequence valueSeq, Sequence pictureSeq) {
        if (valueSeq == null || valueSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item item = valueSeq.head();
        String picture = pictureSeq != null && !pictureSeq.isEmpty() ? pictureSeq.head().stringValue() : "0";
        try {
            DecimalFormat df = new DecimalFormat(picture, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US));
            if (item instanceof IntegerValue iv) {
                return StringValue.of(df.format(iv.asLong()));
            } else if (item instanceof BigIntegerValue bv) {
                return StringValue.of(df.format(bv.value()));
            } else {
                try {
                    return StringValue.of(df.format(new java.math.BigInteger(item.stringValue().trim())));
                } catch (Exception e) {
                    return StringValue.of(df.format((long) toDouble(valueSeq)));
                }
            }
        } catch (Exception e) {
            return StringValue.of(item.stringValue());
        }
    }

    // --- XPath 3.1 Standard & Node Functions ---

    public static Sequence name(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:name must be a node");
        int code = ni.nodeStore().getNameCode(ni.nodeId());
        if (code == -1) return StringValue.EMPTY;
        String prefix = ni.nodeStore().getNamePool().getPrefix(code);
        String local = ni.nodeStore().getNamePool().getLocalName(code);
        return StringValue.of(prefix.isEmpty() ? local : prefix + ":" + local);
    }

    public static Sequence localName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:local-name must be a node");
        int code = ni.nodeStore().getNameCode(ni.nodeId());
        return StringValue.of(code != -1 ? ni.nodeStore().getNamePool().getLocalName(code) : "");
    }

    public static Sequence namespaceUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return StringValue.EMPTY;
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri must be a node");
        int code = ni.nodeStore().getNameCode(ni.nodeId());
        if (code == -1) return StringValue.EMPTY;
        String uri = ni.nodeStore().getNamePool().getUri(code);
        return StringValue.of(uri != null ? uri : "");
    }

    public static Sequence nodeName(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:node-name must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.DOCUMENT || kind == NodeKind.TEXT || kind == NodeKind.COMMENT) {
            return Sequence.empty();
        }
        if (kind == NodeKind.PROCESSING_INSTRUCTION) {
            int code = store.getNameCode(nodeId);
            if (code == -1) return Sequence.empty();
            String local = store.getNamePool().getLocalName(code);
            return QNameValue.of(null, null, local);
        }
        if (kind == NodeKind.NAMESPACE) {
            int code = store.getNameCode(nodeId);
            if (code == -1) return Sequence.empty();
            String local = store.getNamePool().getLocalName(code);
            if (local == null || local.isEmpty()) {
                return Sequence.empty();
            }
            return QNameValue.of(null, null, local);
        }
        int code = store.getNameCode(nodeId);
        if (code == -1) return Sequence.empty();
        String prefix = store.getNamePool().getPrefix(code);
        String uri = store.getNamePool().getUri(code);
        String local = store.getNamePool().getLocalName(code);
        return QNameValue.of(prefix, uri, local);
    }

    public static Sequence inScopePrefixes(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:in-scope-prefixes must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:in-scope-prefixes must be an element node");
        }
        Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
        List<Item> prefixes = new ArrayList<>();
        prefixes.add(StringValue.of("xml"));
        for (Map.Entry<String, String> entry : inScope.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();
            if (p.isEmpty()) {
                if (u != null && !u.isEmpty()) {
                    prefixes.add(StringValue.EMPTY);
                }
            } else if (!"xml".equals(p)) {
                prefixes.add(StringValue.of(p));
            }
        }
        return Sequence.of(prefixes.toArray(Item[]::new));
    }

    public static Sequence namespaceUriForPrefix(Sequence prefixSeq, Sequence elementSeq) {
        if (elementSeq == null || elementSeq.isEmpty()) return Sequence.empty();
        Item item = elementSeq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri-for-prefix must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:namespace-uri-for-prefix must be an element node");
        }
        String prefix = prefixSeq != null && !prefixSeq.isEmpty() ? prefixSeq.head().stringValue() : "";
        if ("xml".equals(prefix)) {
            return StringValue.of("http://www.w3.org/XML/1998/namespace");
        }
        Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
        String uri = inScope.get(prefix);
        if (uri != null && (!prefix.isEmpty() || !uri.isEmpty())) {
            return StringValue.of(uri);
        }
        return Sequence.empty();
    }

    public static Sequence resolveQName(Sequence qnameSeq, Sequence elementSeq) {
        if (qnameSeq == null || qnameSeq.isEmpty()) {
            return Sequence.empty();
        }
        if (elementSeq == null || elementSeq.isEmpty() || !(elementSeq.head() instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Second argument to fn:resolve-QName must be an element node");
        }
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            throw new XsltDynamicError("XPTY0004", "Second argument to fn:resolve-QName must be an element node");
        }
        String qname = qnameSeq.head().stringValue().trim();
        String prefix = "";
        String local = qname;
        int colon = qname.indexOf(':');
        if (colon >= 0) {
            prefix = qname.substring(0, colon);
            local = qname.substring(colon + 1);
            if (prefix.isEmpty() || local.isEmpty() || local.indexOf(':') >= 0 || !isValidNCName(prefix) || !isValidNCName(local)) {
                throw new XsltDynamicError("FORG0001", "Invalid lexical QName: " + qname);
            }
        } else {
            if (qname.isEmpty() || !isValidNCName(qname)) {
                throw new XsltDynamicError("FORG0001", "Invalid lexical QName: " + qname);
            }
        }
        String uri;
        if ("xml".equals(prefix)) {
            uri = "http://www.w3.org/XML/1998/namespace";
        } else {
            Map<String, String> inScope = store.getInScopeNamespaces(nodeId);
            uri = inScope.get(prefix);
            if (uri == null) {
                if (prefix.isEmpty()) {
                    uri = "";
                } else {
                    throw new XsltDynamicError("FONS0004", "No namespace in scope for prefix: " + prefix);
                }
            }
        }
        return QNameValue.of(prefix, uri, local);
    }

    private static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    public static Sequence root(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:root must be a node");
        NodeStore store = ni.nodeStore();
        int cur = ni.nodeId();
        while (true) {
            int p = store.getParent(cur);
            if (p == -1 || p == NodeStore.NULL_NODE) break;
            cur = p;
        }
        return NodeItem.of(store, cur);
    }

    public static Sequence baseUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:base-uri must be a node");
        String uri = ni.nodeStore().getBaseUri(ni.nodeId());
        return (uri != null && !uri.isEmpty()) ? AnyUriValue.of(uri) : Sequence.empty();
    }

    public static Sequence copyOf(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(deepCopyNode(ni));
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem deepCopyNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);

        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(NamePool.getDefault());
        int rootId;
        switch (kind) {
            case NodeKind.DOCUMENT -> {
                builder.startDocument();
                copyChildren(src, srcId, builder);
                builder.endDocument();
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, 0);
            }
            case NodeKind.ELEMENT -> {
                rootId = copyElementSubtree(src, srcId, builder, true);
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.ATTRIBUTE -> {
                rootId = copyStandaloneAttribute(src, srcId, builder);
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.TEXT -> {
                rootId = builder.addRootText(src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.COMMENT -> {
                rootId = builder.addRootComment(src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = src.getNameCode(srcId);
                String target = src.getNamePool().getLocalName(code);
                rootId = builder.addRootProcessingInstruction(target, src.getRawValue(srcId));
                FlatNodeStore store = builder.build();
                return NodeItem.of(store, rootId);
            }
            default -> {
                return ni;
            }
        }
    }

    public static Sequence snapshot(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> result = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                result.add(snapshotNode(ni));
            } else {
                result.add(item);
            }
        }
        if (result.size() == 1) {
            return result.get(0);
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static NodeItem snapshotNode(NodeItem ni) {
        NodeStore src = ni.nodeStore();
        int srcId = ni.nodeId();
        byte kind = src.getNodeKind(srcId);
        if (kind == NodeKind.DOCUMENT) {
            return deepCopyNode(ni);
        }

        List<Integer> ancestors = new ArrayList<>();
        int p = src.getParent(srcId);
        while (p != -1 && p != NodeStore.NULL_NODE) {
            ancestors.add(0, p);
            p = src.getParent(p);
        }

        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(NamePool.getDefault());
        boolean hasDoc = false;
        for (int a : ancestors) {
            byte ak = src.getNodeKind(a);
            if (ak == NodeKind.DOCUMENT) {
                builder.startDocument();
                hasDoc = true;
            } else if (ak == NodeKind.ELEMENT) {
                int code = src.getNameCode(a);
                String prefix = src.getNamePool().getPrefix(code);
                String uri = src.getNamePool().getUri(code);
                String local = src.getNamePool().getLocalName(code);
                int aid;
                if (builder.stackDepth() == 0 && !hasDoc) {
                    aid = builder.startRootElement(prefix, uri, local);
                } else {
                    aid = builder.startElement(prefix, uri, local);
                }
                Map<String, String> ns = src.getInScopeNamespaces(a);
                builder.setElementNamespaces(aid, ns);
                for (int at = src.getFirstAttribute(a); at != -1; at = src.getNextAttribute(at)) {
                    int atc = src.getNameCode(at);
                    String ap = src.getNamePool().getPrefix(atc);
                    String au = src.getNamePool().getUri(atc);
                    String al = src.getNamePool().getLocalName(atc);
                    builder.addAttribute(ap, au, al, src.getRawValue(at));
                }
            }
        }

        int targetNodeId;
        byte nk = src.getNodeKind(srcId);
        if (nk == NodeKind.ELEMENT) {
            int code = src.getNameCode(srcId);
            String prefix = src.getNamePool().getPrefix(code);
            String uri = src.getNamePool().getUri(code);
            String local = src.getNamePool().getLocalName(code);
            if (builder.stackDepth() == 0 && !hasDoc) {
                targetNodeId = builder.startRootElement(prefix, uri, local);
            } else {
                targetNodeId = builder.startElement(prefix, uri, local);
            }
            Map<String, String> ns = src.getInScopeNamespaces(srcId);
            builder.setElementNamespaces(targetNodeId, ns);
            for (int at = src.getFirstAttribute(srcId); at != -1; at = src.getNextAttribute(at)) {
                int atc = src.getNameCode(at);
                String ap = src.getNamePool().getPrefix(atc);
                String au = src.getNamePool().getUri(atc);
                String al = src.getNamePool().getLocalName(atc);
                builder.addAttribute(ap, au, al, src.getRawValue(at));
            }
            for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
                copySubtree(src, c, builder);
            }
            builder.endElement();
        } else if (nk == NodeKind.ATTRIBUTE) {
            int atc = src.getNameCode(srcId);
            String ap = src.getNamePool().getPrefix(atc);
            String au = src.getNamePool().getUri(atc);
            String al = src.getNamePool().getLocalName(atc);
            if (builder.stackDepth() > 0) {
                targetNodeId = builder.addAttribute(ap, au, al, src.getRawValue(srcId));
            } else {
                targetNodeId = builder.addRootAttribute(ap, au, al, src.getRawValue(srcId));
            }
        } else if (nk == NodeKind.TEXT) {
            targetNodeId = builder.addText(src.getRawValue(srcId));
        } else if (nk == NodeKind.COMMENT) {
            targetNodeId = builder.addComment(src.getRawValue(srcId));
        } else if (nk == NodeKind.PROCESSING_INSTRUCTION) {
            int code = src.getNameCode(srcId);
            String target = src.getNamePool().getLocalName(code);
            targetNodeId = builder.addProcessingInstruction(target, src.getRawValue(srcId));
        } else {
            return ni;
        }

        for (int i = ancestors.size() - 1; i >= 0; i--) {
            int a = ancestors.get(i);
            byte ak = src.getNodeKind(a);
            if (ak == NodeKind.ELEMENT) {
                builder.endElement();
            } else if (ak == NodeKind.DOCUMENT) {
                builder.endDocument();
            }
        }
        FlatNodeStore store = builder.build();
        return NodeItem.of(store, targetNodeId);
    }

    private static void copySubtree(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        byte kind = src.getNodeKind(srcId);
        switch (kind) {
            case NodeKind.ELEMENT -> {
                int code = src.getNameCode(srcId);
                String prefix = src.getNamePool().getPrefix(code);
                String uri = src.getNamePool().getUri(code);
                String local = src.getNamePool().getLocalName(code);
                int elemId = builder.startElement(prefix, uri, local);
                Map<String, String> ns = src.getInScopeNamespaces(srcId);
                builder.setElementNamespaces(elemId, ns);
                for (int a = src.getFirstAttribute(srcId); a != -1; a = src.getNextAttribute(a)) {
                    int ac = src.getNameCode(a);
                    String ap = src.getNamePool().getPrefix(ac);
                    String au = src.getNamePool().getUri(ac);
                    String al = src.getNamePool().getLocalName(ac);
                    builder.addAttribute(ap, au, al, src.getRawValue(a));
                }
                for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
                    copySubtree(src, c, builder);
                }
                builder.endElement();
            }
            case NodeKind.TEXT -> builder.addText(src.getRawValue(srcId));
            case NodeKind.COMMENT -> builder.addComment(src.getRawValue(srcId));
            case NodeKind.PROCESSING_INSTRUCTION -> {
                int code = src.getNameCode(srcId);
                String target = src.getNamePool().getLocalName(code);
                builder.addProcessingInstruction(target, src.getRawValue(srcId));
            }
            default -> {}
        }
    }

    private static void copyChildren(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
            copySubtree(src, c, builder);
        }
    }

    private static int copyStandaloneAttribute(NodeStore src, int srcId, FlatNodeStoreBuilder builder) {
        int code = src.getNameCode(srcId);
        String prefix = src.getNamePool().getPrefix(code);
        String uri = src.getNamePool().getUri(code);
        String local = src.getNamePool().getLocalName(code);
        return builder.addRootAttribute(prefix, uri, local, src.getRawValue(srcId));
    }

    private static int copyElementSubtree(NodeStore src, int srcId, FlatNodeStoreBuilder builder, boolean isRoot) {
        int code = src.getNameCode(srcId);
        String prefix = src.getNamePool().getPrefix(code);
        String uri = src.getNamePool().getUri(code);
        String local = src.getNamePool().getLocalName(code);
        int elemId;
        if (isRoot) {
            elemId = builder.startRootElement(prefix, uri, local);
        } else {
            elemId = builder.startElement(prefix, uri, local);
        }
        Map<String, String> ns = src.getInScopeNamespaces(srcId);
        builder.setElementNamespaces(elemId, ns);
        for (int a = src.getFirstAttribute(srcId); a != -1; a = src.getNextAttribute(a)) {
            int ac = src.getNameCode(a);
            String ap = src.getNamePool().getPrefix(ac);
            String au = src.getNamePool().getUri(ac);
            String al = src.getNamePool().getLocalName(ac);
            builder.addAttribute(ap, au, al, src.getRawValue(a));
        }
        for (int c = src.getFirstChild(srcId); c != -1; c = src.getNextSibling(c)) {
            copySubtree(src, c, builder);
        }
        builder.endElement();
        return elemId;
    }

    public static Sequence outermost(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        List<NodeItem> nodes = getDistinctDocumentOrderedNodes(seq);
        if (nodes.isEmpty()) return Sequence.empty();
        List<NodeItem> result = new ArrayList<>();
        Set<NodeItem> allNodes = new HashSet<>(nodes);
        for (NodeItem ni : nodes) {
            NodeStore store = ni.nodeStore();
            int cur = store.getParent(ni.nodeId());
            boolean hasAncestorInSet = false;
            while (cur != -1 && cur != NodeStore.NULL_NODE) {
                if (allNodes.contains(NodeItem.of(store, cur))) {
                    hasAncestorInSet = true;
                    break;
                }
                cur = store.getParent(cur);
            }
            if (!hasAncestorInSet) {
                result.add(ni);
            }
        }
        return toDocumentOrderedNodeSequence(result);
    }

    public static Sequence innermost(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        List<NodeItem> nodes = getDistinctDocumentOrderedNodes(seq);
        if (nodes.isEmpty()) return Sequence.empty();
        List<NodeItem> result = new ArrayList<>();
        for (NodeItem ni : nodes) {
            boolean isAncestorOfAnother = false;
            for (NodeItem other : nodes) {
                if (other.equals(ni)) continue;
                if (other.nodeStore() != ni.nodeStore()) continue;
                int cur = other.nodeStore().getParent(other.nodeId());
                while (cur != -1 && cur != NodeStore.NULL_NODE) {
                    if (cur == ni.nodeId()) {
                        isAncestorOfAnother = true;
                        break;
                    }
                    cur = other.nodeStore().getParent(cur);
                }
                if (isAncestorOfAnother) break;
            }
            if (!isAncestorOfAnother) {
                result.add(ni);
            }
        }
        return toDocumentOrderedNodeSequence(result);
    }

    private static List<NodeItem> getDistinctDocumentOrderedNodes(Sequence seq) {
        List<NodeItem> list = new ArrayList<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Expected node, but got " + item.getClass().getSimpleName());
            }
            list.add(ni);
        }
        List<NodeItem> distinct = new ArrayList<>();
        Set<NodeItem> seen = new HashSet<>();
        for (NodeItem ni : list) {
            if (seen.add(ni)) distinct.add(ni);
        }
        distinct.sort((a, b) -> {
            if (a.nodeStore() == b.nodeStore()) {
                return Integer.compare(a.nodeId(), b.nodeId());
            }
            return Integer.compare(System.identityHashCode(a.nodeStore()), System.identityHashCode(b.nodeStore()));
        });
        return distinct;
    }

    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        if (nodes.isEmpty()) {
            return Sequence.empty();
        }
        NodeStore firstStore = nodes.get(0).nodeStore();
        boolean allSameStore = true;
        for (NodeItem ni : nodes) {
            if (ni.nodeStore() != firstStore) {
                allSameStore = false;
                break;
            }
        }
        if (allSameStore) {
            int[] nodeIds = nodes.stream().mapToInt(NodeItem::nodeId).distinct().sorted().toArray();
            return NodeSequence.of(firstStore, nodeIds, nodeIds.length);
        }
        return Sequence.of(nodes.toArray(Item[]::new));
    }

    public static Sequence hasChildren(Sequence seq) {
        if (seq == null || seq.isEmpty()) return BooleanValue.FALSE;
        Item head = seq.head();
        if (!(head instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:has-children must be a node");
        }
        byte kind = ni.nodeStore().getNodeKind(ni.nodeId());
        if (kind == NodeKind.DOCUMENT || kind == NodeKind.ELEMENT) {
            return BooleanValue.of(ni.nodeStore().getFirstChild(ni.nodeId()) != -1);
        }
        return BooleanValue.FALSE;
    }

    public static Sequence path(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item head = seq.head();
        if (!(head instanceof NodeItem ni)) {
            throw new XsltDynamicError("XPTY0004", "Argument to fn:path must be a node");
        }
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        byte kind = store.getNodeKind(nodeId);
        if (kind == NodeKind.DOCUMENT) {
            return StringValue.of("/");
        }
        List<String> steps = new ArrayList<>();
        int cur = nodeId;
        boolean hasDocumentRoot = false;
        while (cur != -1 && cur != NodeStore.NULL_NODE) {
            byte curKind = store.getNodeKind(cur);
            if (curKind == NodeKind.DOCUMENT) {
                hasDocumentRoot = true;
                break;
            }
            int p = store.getParent(cur);
            if (p == -1 || p == NodeStore.NULL_NODE) {
                // If this node has no parent and is not a document node, it is the root of the tree.
                // XPath 3.1: if the root of the tree is not a document node, no step is added for the root node itself.
                break;
            }
            if (curKind == NodeKind.ELEMENT) {
                int code = store.getNameCode(cur);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                String eqName = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : "Q{}" + local;
                int pos = 1;
                if (p != -1 && p != NodeStore.NULL_NODE) {
                    for (int s = store.getFirstChild(p); s != -1 && s != cur; s = store.getNextSibling(s)) {
                        if (store.getNodeKind(s) == NodeKind.ELEMENT && store.getNameCode(s) == code) {
                            pos++;
                        }
                    }
                }
                steps.add(0, eqName + "[" + pos + "]");
            } else if (curKind == NodeKind.ATTRIBUTE) {
                int code = store.getNameCode(cur);
                String local = store.getNamePool().getLocalName(code);
                String uri = store.getNamePool().getUri(code);
                String eqName = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : "Q{}" + local;
                steps.add(0, "@" + eqName);
            } else if (curKind == NodeKind.TEXT) {
                int pos = 1;
                if (p != -1 && p != NodeStore.NULL_NODE) {
                    for (int s = store.getFirstChild(p); s != -1 && s != cur; s = store.getNextSibling(s)) {
                        if (store.getNodeKind(s) == NodeKind.TEXT) {
                            pos++;
                        }
                    }
                }
                steps.add(0, "text()[" + pos + "]");
            } else if (curKind == NodeKind.COMMENT) {
                int pos = 1;
                if (p != -1 && p != NodeStore.NULL_NODE) {
                    for (int s = store.getFirstChild(p); s != -1 && s != cur; s = store.getNextSibling(s)) {
                        if (store.getNodeKind(s) == NodeKind.COMMENT) {
                            pos++;
                        }
                    }
                }
                steps.add(0, "comment()[" + pos + "]");
            } else if (curKind == NodeKind.PROCESSING_INSTRUCTION) {
                String target = store.getNamePool().getLocalName(store.getNameCode(cur));
                int pos = 1;
                if (p != -1 && p != NodeStore.NULL_NODE) {
                    for (int s = store.getFirstChild(p); s != -1 && s != cur; s = store.getNextSibling(s)) {
                        if (store.getNodeKind(s) == NodeKind.PROCESSING_INSTRUCTION &&
                                target.equals(store.getNamePool().getLocalName(store.getNameCode(s)))) {
                            pos++;
                        }
                    }
                }
                steps.add(0, "processing-instruction(" + target + ")[" + pos + "]");
            }
            cur = p;
        }
        if (hasDocumentRoot) {
            return StringValue.of("/" + String.join("/", steps));
        } else {
            return steps.isEmpty()
                    ? StringValue.of("Q{http://www.w3.org/2005/xpath-functions}root()")
                    : StringValue.of("Q{http://www.w3.org/2005/xpath-functions}root()/" + String.join("/", steps));
        }
    }

    public static Sequence containsToken(Sequence input, Sequence tokenSeq, Sequence collationSeq) {
        if (tokenSeq == null || tokenSeq.isEmpty()) return BooleanValue.FALSE;
        String token = tokenSeq.head().stringValue().trim();
        if (token.isEmpty() || token.matches(".*\s+.*")) {
            return BooleanValue.FALSE;
        }
        if (input == null || input.isEmpty()) return BooleanValue.FALSE;
        Collation collation = resolveCollation(collationSeq);
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            String val = it.next().stringValue();
            String[] parts = val.trim().split("\s+");
            for (String part : parts) {
                if (collation.equals(part, token)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    public static Sequence collationKey(Sequence keySeq, Sequence collationSeq) {
        if (keySeq == null || keySeq.isEmpty()) return StringValue.of("");
        String key = keySeq.head().stringValue();
        Collation collation = resolveCollation(collationSeq);
        byte[] bytes = collation.getCollationKey(key);
        return StringValue.of(java.util.Base64.getEncoder().encodeToString(bytes));
    }

    public static Sequence randomNumberGenerator(Sequence seedSeq) {
        long seed;
        if (seedSeq == null || seedSeq.isEmpty()) {
            seed = System.nanoTime();
        } else {
            seed = seedSeq.head().stringValue().hashCode();
        }
        return makeRngMap(seed);
    }

    private static MapItem makeRngMap(long seed) {
        java.util.Random rnd = new java.util.Random(seed);
        double d = rnd.nextDouble();
        long nextSeed = rnd.nextLong();

        Map<Item, Sequence> map = new LinkedHashMap<>();
        map.put(StringValue.of("number"), DoubleValue.of(d));
        map.put(StringValue.of("next"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return makeRngMap(nextSeed);
            }
            @Override
            public int arity() {
                return 0;
            }
        });
        map.put(StringValue.of("permute"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                if (args.isEmpty() || args.get(0).isEmpty()) return Sequence.empty();
                List<Item> items = new ArrayList<>();
                SequenceIterator it = args.get(0).iterate();
                while (it.hasNext()) items.add(it.next());
                java.util.Collections.shuffle(items, new java.util.Random(seed));
                return Sequence.of(items.toArray(Item[]::new));
            }
            @Override
            public int arity() {
                return 1;
            }
        });
        return MapItem.of(map);
    }

    public static Sequence environmentVariable(Sequence nameSeq) {
        if (nameSeq == null || nameSeq.isEmpty()) return Sequence.empty();
        String name = nameSeq.head().stringValue();
        String val = System.getenv(name);
        return val != null ? StringValue.of(val) : Sequence.empty();
    }

    public static Sequence availableEnvironmentVariables() {
        Set<String> keys = System.getenv().keySet();
        List<Item> items = new ArrayList<>();
        for (String k : keys) {
            items.add(StringValue.of(k));
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    public static Sequence remove(Sequence target, Sequence posSeq) {
        if (target == null || target.isEmpty()) return Sequence.empty();
        if (posSeq == null || posSeq.isEmpty()) return target;
        long pos = (long) toDouble(posSeq);
        if (pos < 1 || pos > target.size()) return target;
        List<Item> result = new ArrayList<>();
        SequenceIterator it = target.iterate();
        long idx = 1;
        while (it.hasNext()) {
            Item item = it.next();
            if (idx != pos) {
                result.add(item);
            }
            idx++;
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence insertBefore(Sequence target, Sequence posSeq, Sequence inserts) {
        if (inserts == null || inserts.isEmpty()) return target != null ? target : Sequence.empty();
        if (target == null || target.isEmpty()) return inserts;
        long pos = (long) toDouble(posSeq);
        List<Item> result = new ArrayList<>();
        if (pos <= 1) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
            SequenceIterator it = target.iterate();
            while (it.hasNext()) result.add(it.next());
            return Sequence.of(result.toArray(Item[]::new));
        }
        SequenceIterator it = target.iterate();
        long idx = 1;
        boolean inserted = false;
        while (it.hasNext()) {
            if (idx == pos) {
                SequenceIterator insIt = inserts.iterate();
                while (insIt.hasNext()) result.add(insIt.next());
                inserted = true;
            }
            result.add(it.next());
            idx++;
        }
        if (!inserted) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence resolveUri(Sequence relSeq, Sequence baseSeq) {
        if (relSeq == null || relSeq.isEmpty()) return Sequence.empty();
        String rel = relSeq.head().stringValue();
        try {
            java.net.URI r = new java.net.URI(rel);
            if (r.isAbsolute()) {
                return AnyUriValue.of(r.toString());
            }
            if (baseSeq == null || baseSeq.isEmpty()) {
                throw new XsltDynamicError("FONS0005", "Base URI is not provided");
            }
            String base = baseSeq.head().stringValue();
            java.net.URI b = new java.net.URI(base);
            if (!b.isAbsolute()) {
                throw new XsltDynamicError("FORG0002", "Base URI must be absolute: " + base);
            }
            if (rel.isEmpty()) {
                return AnyUriValue.of(b.toString());
            }
            return AnyUriValue.of(b.resolve(r).toString());
        } catch (XsltDynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new XsltDynamicError("FORG0002", "Invalid URI: " + rel, e);
        }
    }

    private static final String HEX_DIGITS = "0123456789ABCDEF";

    public static Sequence encodeForUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z') || (cp >= '0' && cp <= '9')
                    || cp == '-' || cp == '_' || cp == '.' || cp == '~') {
                sb.appendCodePoint(cp);
            } else {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence iriToUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126 || cp == ' ' || cp == '<' || cp == '>' || cp == '"'
                    || cp == '{' || cp == '}' || cp == '|' || cp == '\\' || cp == '^' || cp == '`') {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence escapeHtmlUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = uriSeq.head().stringValue();
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126) {
                String sub = s.substring(i, i + charCount);
                byte[] bytes = sub.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    int bVal = b & 0xFF;
                    sb.append('%');
                    sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
                    sb.append(HEX_DIGITS.charAt(bVal & 0xF));
                }
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    private static DateTimeValue toDateTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateTimeValue dtv) return dtv;
        if (head instanceof UntypedAtomic ua) return DateTimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:dateTime?, got " + head.getClass().getSimpleName());
    }

    private static DateValue toDateValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DateValue dv) return dv;
        if (head instanceof UntypedAtomic ua) return DateValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:date?, got " + head.getClass().getSimpleName());
    }

    private static TimeValue toTimeValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof TimeValue tv) return tv;
        if (head instanceof UntypedAtomic ua) return TimeValue.of(ua.stringValue());
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:time?, got " + head.getClass().getSimpleName());
    }

    private static DurationValue toDurationValue(Sequence arg, String fnName) {
        if (arg == null || arg.isEmpty()) return null;
        Item head = arg.head();
        if (head instanceof DurationValue dur) return dur;
        if (head instanceof UntypedAtomic ua) return DurationValue.parse(ua.stringValue(), AtomicType.DURATION);
        throw new XsltTypeError("XPTY0004", fnName + " requires xs:duration?, got " + head.getClass().getSimpleName());
    }

    public static Sequence yearFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:year-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getYear());
    }

    public static Sequence monthFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:month-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMonthValue());
    }

    public static Sequence dayFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:day-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getDayOfMonth());
    }

    public static Sequence hoursFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:hours-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getHour());
    }

    public static Sequence minutesFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:minutes-from-dateTime");
        return dtv == null ? Sequence.empty() : IntegerValue.of(dtv.asLocalDateTime().getMinute());
    }

    public static Sequence secondsFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:seconds-from-dateTime");
        if (dtv == null) return Sequence.empty();
        int sec = dtv.asLocalDateTime().getSecond();
        int nano = dtv.asLocalDateTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromDateTime(Sequence arg) {
        DateTimeValue dtv = toDateTimeValue(arg, "fn:timezone-from-dateTime");
        if (dtv == null || dtv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dtv.offset().getTotalSeconds());
    }

    public static Sequence yearFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:year-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getYear());
    }

    public static Sequence monthFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:month-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getMonthValue());
    }

    public static Sequence dayFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:day-from-date");
        return dv == null ? Sequence.empty() : IntegerValue.of(dv.asLocalDate().getDayOfMonth());
    }

    public static Sequence timezoneFromDate(Sequence arg) {
        DateValue dv = toDateValue(arg, "fn:timezone-from-date");
        if (dv == null || dv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(dv.offset().getTotalSeconds());
    }

    public static Sequence hoursFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:hours-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getHour());
    }

    public static Sequence minutesFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:minutes-from-time");
        return tv == null ? Sequence.empty() : IntegerValue.of(tv.asLocalTime().getMinute());
    }

    public static Sequence secondsFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:seconds-from-time");
        if (tv == null) return Sequence.empty();
        int sec = tv.asLocalTime().getSecond();
        int nano = tv.asLocalTime().getNano();
        if (nano == 0) return DecimalValue.of(BigDecimal.valueOf(sec));
        BigDecimal frac = BigDecimal.valueOf(nano).divide(BigDecimal.valueOf(1_000_000_000L), MathContext.DECIMAL128).stripTrailingZeros();
        return DecimalValue.of(BigDecimal.valueOf(sec).add(frac));
    }

    public static Sequence timezoneFromTime(Sequence arg) {
        TimeValue tv = toTimeValue(arg, "fn:timezone-from-time");
        if (tv == null || tv.offset() == null) return Sequence.empty();
        return DurationValue.ofSeconds(tv.offset().getTotalSeconds());
    }

    public static Sequence yearsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:years-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.years());
    }

    public static Sequence monthsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:months-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.months());
    }

    public static Sequence daysFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:days-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.days());
    }

    public static Sequence hoursFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:hours-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.hours());
    }

    public static Sequence minutesFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:minutes-from-duration");
        return dur == null ? Sequence.empty() : IntegerValue.of(dur.sign() * dur.minutes());
    }

    public static Sequence secondsFromDuration(Sequence arg) {
        DurationValue dur = toDurationValue(arg, "fn:seconds-from-duration");
        if (dur == null) return Sequence.empty();
        double s = dur.sign() * dur.seconds();
        return DecimalValue.of(BigDecimal.valueOf(s).stripTrailingZeros());
    }

    public static Sequence parseXml(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        String xml = arg.head().stringValue();
        try {
            XmlTreeLoader loader = new XmlTreeLoader();
            FlatNodeStore store = loader.load(new java.io.StringReader(xml));
            return new NodeItem(store, 0);
        } catch (Exception e) {
            throw new XsltDynamicError("FODC0002", "Error parsing XML in parse-xml(): " + e.getMessage(), e);
        }
    }

    public static Sequence codepointEqual(Sequence seq1, Sequence seq2) {
        if (seq1 == null || seq1.isEmpty() || seq2 == null || seq2.isEmpty()) {
            return Sequence.empty();
        }
        return BooleanValue.of(seq1.head().stringValue().equals(seq2.head().stringValue()));
    }

    public static Sequence normalizeUnicode(Sequence strSeq, Sequence formSeq) {
        if (strSeq == null || strSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = strSeq.head().stringValue();
        String form = "NFC";
        if (formSeq != null && !formSeq.isEmpty()) {
            form = formSeq.head().stringValue().trim().toUpperCase(java.util.Locale.ROOT);
        }
        if (form.isEmpty()) {
            return StringValue.of(str);
        }
        java.text.Normalizer.Form nForm = switch (form) {
            case "NFC" -> java.text.Normalizer.Form.NFC;
            case "NFD" -> java.text.Normalizer.Form.NFD;
            case "NFKC" -> java.text.Normalizer.Form.NFKC;
            case "NFKD" -> java.text.Normalizer.Form.NFKD;
            default -> throw new XsltDynamicError("FOCH0003", "Unsupported normalization form: " + form);
        };
        return StringValue.of(java.text.Normalizer.normalize(str, nForm));
    }

    public static Sequence documentUri(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:document-uri must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.DOCUMENT) {
            return Sequence.empty();
        }
        String uri = store.getDocumentUri();
        return (uri != null && !uri.isEmpty()) ? AnyUriValue.of(uri) : Sequence.empty();
    }

    public static Sequence nilled(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        Item item = seq.head();
        if (!(item instanceof NodeItem ni)) throw new XsltDynamicError("XPTY0004", "Argument to fn:nilled must be a node");
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        if (store.getNodeKind(nodeId) != NodeKind.ELEMENT) {
            return Sequence.empty();
        }
        for (int attr = store.getFirstAttribute(nodeId); attr >= 0; attr = store.getNextAttribute(attr)) {
            int nameCode = store.getNameCode(attr);
            String local = store.getNamePool().getLocalName(nameCode);
            String uri = store.getNamePool().getUri(nameCode);
            if ("nil".equals(local) && "http://www.w3.org/2001/XMLSchema-instance".equals(uri)) {
                String val = store.getStringValue(attr).trim();
                return BooleanValue.of("true".equals(val) || "1".equals(val));
            }
        }
        return BooleanValue.FALSE;
    }

    public static Sequence unparsedEntityUri(Sequence entityNameSeq, Sequence nodeSeq) {
        if (nodeSeq != null && !nodeSeq.isEmpty()) {
            Item item = nodeSeq.head();
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:unparsed-entity-uri must be a node");
            }
            NodeStore store = ni.nodeStore();
            int root = getDocRootNodeId(store, ni.nodeId());
            if (store.getNodeKind(root) != NodeKind.DOCUMENT) {
                throw new XsltDynamicError("XTDE1370", "Root node of context tree is not a document node");
            }
        }
        return StringValue.EMPTY;
    }

    public static Sequence unparsedEntityPublicId(Sequence entityNameSeq, Sequence nodeSeq) {
        if (nodeSeq != null && !nodeSeq.isEmpty()) {
            Item item = nodeSeq.head();
            if (!(item instanceof NodeItem ni)) {
                throw new XsltDynamicError("XPTY0004", "Argument to fn:unparsed-entity-public-id must be a node");
            }
            NodeStore store = ni.nodeStore();
            int root = getDocRootNodeId(store, ni.nodeId());
            if (store.getNodeKind(root) != NodeKind.DOCUMENT) {
                throw new XsltDynamicError("XTDE1380", "Root node of context tree is not a document node");
            }
        }
        return StringValue.EMPTY;
    }

    private static int getDocRootNodeId(NodeStore store, int nodeId) {
        int cur = nodeId;
        while (true) {
            int p = store.getParent(cur);
            if (p == -1 || p == NodeStore.NULL_NODE) break;
            cur = p;
        }
        return cur;
    }

    public static Sequence trace(Sequence value, Sequence label) {
        String lbl = label != null && !label.isEmpty() ? label.head().stringValue() : "";
        System.err.println("trace [" + lbl + "]: " + (value != null ? value.toString() : "()"));
        return value != null ? value : Sequence.empty();
    }
}

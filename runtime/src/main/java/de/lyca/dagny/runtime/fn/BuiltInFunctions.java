package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.json.JsonParser;
import de.lyca.dagny.runtime.json.JsonToXmlConverter;
import de.lyca.dagny.runtime.json.XmlToJsonConverter;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.regex.Pattern;

/**
 * Pure, stateless implementations of XPath 3.1 / F&amp;O functions.
 */
public final class BuiltInFunctions {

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

    public static Sequence substringBefore(Sequence arg1, Sequence arg2) {
        String str = requireStringOrUntyped(arg1);
        String find = requireStringOrUntyped(arg2);
        if (str.isEmpty() || find.isEmpty()) return StringValue.EMPTY;
        int idx = str.indexOf(find);
        if (idx < 0) return StringValue.EMPTY;
        return StringValue.of(str.substring(0, idx));
    }

    public static Sequence substringAfter(Sequence arg1, Sequence arg2) {
        String str = requireStringOrUntyped(arg1);
        String find = requireStringOrUntyped(arg2);
        if (str.isEmpty()) return StringValue.EMPTY;
        if (find.isEmpty()) return StringValue.of(str);
        int idx = str.indexOf(find);
        if (idx < 0) return StringValue.EMPTY;
        return StringValue.of(str.substring(idx + find.length()));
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
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        return BooleanValue.of(src.contains(sub));
    }

    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq) {
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        return BooleanValue.of(src.startsWith(sub));
    }

    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq) {
        String src = toString(sourceSeq);
        String sub = toString(subSeq);
        return BooleanValue.of(src.endsWith(sub));
    }

    public static Sequence matches(Sequence inputSeq, Sequence patternSeq) {
        String input = toString(inputSeq);
        String regex = toString(patternSeq);
        return BooleanValue.of(Pattern.compile(regex).matcher(input).find());
    }

    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq) {
        String input = toString(inputSeq);
        String regex = toString(patternSeq);
        String replacement = toString(replacementSeq);
        return StringValue.of(Pattern.compile(regex).matcher(input).replaceAll(replacement));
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
        int flags = 0;
        if (flagsSeq != null && !flagsSeq.isEmpty()) {
            String f = toString(flagsSeq);
            if (f.contains("s")) flags |= Pattern.DOTALL;
            if (f.contains("m")) flags |= Pattern.MULTILINE;
            if (f.contains("i")) flags |= Pattern.CASE_INSENSITIVE;
            if (f.contains("x")) flags |= Pattern.COMMENTS;
        }
        Pattern p = Pattern.compile(pattern, flags);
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
            return IntegerValue.of(Math.abs(iv.asLong()));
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
        if (head instanceof IntegerValue iv) {
            if (prec >= 0) return iv;
            BigDecimal bd = BigDecimal.valueOf(iv.asLong());
            bd = bd.setScale(prec, java.math.RoundingMode.HALF_UP);
            return IntegerValue.of(bd.longValue());
        }
        if (head instanceof DecimalValue dv) {
            return DecimalValue.of(dv.asBigDecimal().setScale(prec, java.math.RoundingMode.HALF_UP));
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
        double d = toDouble(seq);
        return DoubleValue.of(Math.floor(d));
    }

    public static Sequence ceiling(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Sequence.empty();
        double d = toDouble(seq);
        return DoubleValue.of(Math.ceil(d));
    }

    public static Sequence sum(Sequence seq) {
        return sum(seq, IntegerValue.ZERO);
    }

    public static Sequence sum(Sequence seq, Sequence zero) {
        if (seq == null || seq.isEmpty()) {
            return zero != null ? zero : IntegerValue.ZERO;
        }
        double sum = 0.0;
        boolean allInt = true;
        for (int i = 0; i < seq.size(); i++) {
            Item item = seq.itemAt(i);
            String str = item.stringValue().trim();
            try {
                double val = Double.parseDouble(str);
                sum += val;
                if (str.contains(".") || str.contains("e") || str.contains("E")) {
                    allInt = false;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (allInt && sum == (long) sum) {
            return IntegerValue.of((long) sum);
        }
        return DoubleValue.of(sum);
    }

    public static Sequence formatNumber(Sequence value, Sequence picture, Sequence formatName) {
        if (formatName != null && !formatName.isEmpty()) {
            String name = formatName.head().stringValue().trim();
            throw new XsltDynamicError("FODF1280", "Decimal format not declared: " + name);
        }
        if (value == null || value.isEmpty()) return StringValue.of("NaN");
        double d = toDouble(value);
        String pic = picture != null && !picture.isEmpty() ? picture.head().stringValue() : "#0.###";
        try {
            DecimalFormat df = new DecimalFormat(pic);
            return StringValue.of(df.format(d));
        } catch (Exception e) {
            return StringValue.of(String.valueOf(d));
        }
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
                key = atomic.stringValue();
            }
            if (seen.add(key)) {
                result.add(atomic);
            }
        }
        return Sequence.of(result.toArray(Item[]::new));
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
        if (head instanceof IntegerValue iv) {
            if (prec >= 0) return iv;
            BigDecimal bd = BigDecimal.valueOf(iv.asLong());
            bd = bd.setScale(prec, java.math.RoundingMode.HALF_EVEN);
            return IntegerValue.of(bd.longValue());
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
        SequenceIterator it1 = seq1.iterate();
        SequenceIterator it2 = seq2.iterate();
        while (it1.hasNext() && it2.hasNext()) {
            Item i1 = it1.next();
            Item i2 = it2.next();
            if (!i1.stringValue().equals(i2.stringValue())) {
                return BooleanValue.FALSE;
            }
        }
        return BooleanValue.TRUE;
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

    public static Sequence adjustDateTimeToTimezone(Sequence dtSeq, Sequence tzSeq) {
        if (dtSeq == null || dtSeq.isEmpty()) return Sequence.empty();
        Item head = dtSeq.head();
        LocalDateTime ldt;
        if (head instanceof DateTimeValue dtv) {
            ldt = dtv.asLocalDateTime();
        } else {
            ldt = java.time.format.DateTimeFormatter.ISO_DATE_TIME.parse(head.stringValue().trim(), LocalDateTime::from);
        }
        return DateTimeValue.of(ldt);
    }

    public static Sequence adjustDateToTimezone(Sequence dSeq, Sequence tzSeq) {
        if (dSeq == null || dSeq.isEmpty()) return Sequence.empty();
        Item head = dSeq.head();
        LocalDate ld;
        if (head instanceof DateValue dv) {
            ld = dv.asLocalDate();
        } else {
            ld = java.time.format.DateTimeFormatter.ISO_DATE.parse(head.stringValue().trim(), LocalDate::from);
        }
        return DateValue.of(ld);
    }

    public static Sequence adjustTimeToTimezone(Sequence tSeq, Sequence tzSeq) {
        if (tSeq == null || tSeq.isEmpty()) return Sequence.empty();
        Item head = tSeq.head();
        LocalTime lt;
        if (head instanceof TimeValue tv) {
            lt = tv.asLocalTime();
        } else {
            lt = java.time.format.DateTimeFormatter.ISO_TIME.parse(head.stringValue().trim(), LocalTime::from);
        }
        return TimeValue.of(lt);
    }

    public static Sequence formatDate(Sequence dateSeq, Sequence pictureSeq) {
        if (dateSeq == null || dateSeq.isEmpty()) return Sequence.empty();
        String picture = pictureSeq != null && !pictureSeq.isEmpty() ? pictureSeq.head().stringValue() : "[Y0001]-[M01]-[D01]";
        LocalDate date;
        Item head = dateSeq.head();
        if (head instanceof DateValue dv) {
            date = dv.asLocalDate();
        } else if (head instanceof DateTimeValue dtv) {
            date = dtv.asLocalDateTime().toLocalDate();
        } else {
            try {
                date = LocalDate.parse(head.stringValue().trim());
            } catch (Exception e) {
                throw new XsltTypeError("XPTY0004", "Invalid xs:date: " + head.stringValue());
            }
        }
        return StringValue.of(formatDatePicture(date, picture));
    }

    private static String formatDatePicture(LocalDate date, String picture) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int len = picture.length();
        while (i < len) {
            char c = picture.charAt(i);
            if (c == '[') {
                int close = picture.indexOf(']', i);
                if (close > i) {
                    String spec = picture.substring(i + 1, close);
                    sb.append(evaluateDateSpec(date, spec));
                    i = close + 1;
                    continue;
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static String evaluateDateSpec(LocalDate date, String spec) {
        if (spec.startsWith("D")) {
            return String.valueOf(date.getDayOfMonth());
        }
        if (spec.startsWith("Mi")) {
            return toRomanNumeral(date.getMonthValue()).toLowerCase();
        }
        if (spec.startsWith("MI")) {
            return toRomanNumeral(date.getMonthValue()).toUpperCase();
        }
        if (spec.startsWith("M01")) {
            return String.format("%02d", date.getMonthValue());
        }
        if (spec.startsWith("M")) {
            return String.valueOf(date.getMonthValue());
        }
        if (spec.startsWith("Y0001") || spec.startsWith("Y001") || spec.startsWith("Y01")) {
            return String.format("%04d", date.getYear());
        }
        if (spec.startsWith("Y")) {
            return String.valueOf(date.getYear());
        }
        return spec;
    }

    private static String toRomanNumeral(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            case 6 -> "VI";
            case 7 -> "VII";
            case 8 -> "VIII";
            case 9 -> "IX";
            case 10 -> "X";
            case 11 -> "XI";
            case 12 -> "XII";
            default -> String.valueOf(n);
        };
    }

    public static double toDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Double.NaN;
        Item item = seq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerValue iv) return iv.asDouble();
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
            throw new IllegalArgumentException("XPTY0004: Map key cannot be empty");
        }
        return MapItem.of(key.head(), value != null ? value : EmptySequence.INSTANCE);
    }

    public static Sequence mapGet(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        if (keySeq == null || keySeq.isEmpty()) {
            return EmptySequence.INSTANCE;
        }
        return mapItem.get(keySeq.head());
    }

    public static Sequence mapPut(Sequence mapSeq, Sequence keySeq, Sequence valueSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            throw new IllegalArgumentException("XPTY0004: Expected map item in map:put");
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new IllegalArgumentException("XPTY0004: Map key cannot be empty in map:put");
        }
        return mapItem.put(keySeq.head(), valueSeq != null ? valueSeq : EmptySequence.INSTANCE);
    }

    public static Sequence mapContains(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return BooleanValue.FALSE;
        }
        if (keySeq == null || keySeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        return BooleanValue.of(mapItem.contains(keySeq.head()));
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
            current = current.remove(it.next());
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
        MapItem result = MapItem.EMPTY;
        SequenceIterator it = mapsSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem mapItem) {
                for (var entry : mapItem.asMap().entrySet()) {
                    result = result.put(entry.getKey(), entry.getValue());
                }
            }
        }
        return result;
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
        Sequence.Builder builder = Sequence.builder();
        str.codePoints().forEach(cp -> builder.add(IntegerValue.of(cp)));
        return builder.build();
    }

    public static Sequence codepointsToString(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return StringValue.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        var it = arg.iterate();
        while (it.hasNext()) {
            long cp = Long.parseLong(it.next().stringValue());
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

    // --- System / Introspection Functions ---
    public static Sequence systemProperty(Sequence propSeq) {
        if (propSeq == null || propSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String prop = propSeq.head().stringValue().trim();
        String local = prop;
        if (local.contains("}")) {
            local = local.substring(local.indexOf('}') + 1);
        } else if (local.contains(":")) {
            local = local.substring(local.indexOf(':') + 1);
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
            case "xpath-version" -> StringValue.of("3.1");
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
            if ("fn".equals(prefix)) uri = FunctionRegistry.FN_URI;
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
            "string", "integer", "int", "long", "short", "byte", "decimal", "float", "double",
            "boolean", "date", "dateTime", "time", "anyURI", "QName", "untypedAtomic", "untyped",
            "anyAtomicType", "item", "node", "element", "attribute", "text", "comment", "processing-instruction"
    );

    public static Sequence typeAvailable(Sequence nameSeq) {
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
        return BooleanValue.of(KNOWN_SCHEMA_TYPES.contains(local));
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
        long val;
        Item item = valueSeq.head();
        if (item instanceof IntegerValue iv) {
            val = iv.asLong();
        } else {
            try {
                val = Long.parseLong(item.stringValue().trim());
            } catch (Exception e) {
                val = (long) toDouble(valueSeq);
            }
        }
        String picture = pictureSeq != null && !pictureSeq.isEmpty() ? pictureSeq.head().stringValue() : "0";
        try {
            DecimalFormat df = new DecimalFormat(picture, java.text.DecimalFormatSymbols.getInstance(java.util.Locale.US));
            return StringValue.of(df.format(val));
        } catch (Exception e) {
            return StringValue.of(String.valueOf(val));
        }
    }
}

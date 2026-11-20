package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.TypeValidator;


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
import java.math.BigInteger;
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
    private static final FunctionRegistry STANDARD_REGISTRY = FunctionRegistry.standard();

    public static ZoneOffset currentImplicitZoneOffset() {
        Controller c = Controller.current();
        return c != null ? c.implicitTimezone() : ZoneOffset.UTC;
    }

    static ZoneOffset currentImplicitTimezone() {
        return currentImplicitZoneOffset();
    }

    public static Sequence currentDateTime() {
        Controller c = Controller.current();
        java.time.OffsetDateTime now = c != null ? c.currentDateTime() : java.time.OffsetDateTime.now();
        return DateTimeValue.of(now.toLocalDateTime(), now.getOffset());
    }

    public static Sequence currentDate() {
        Controller c = Controller.current();
        java.time.OffsetDateTime now = c != null ? c.currentDateTime() : java.time.OffsetDateTime.now();
        return DateValue.of(now.toLocalDate(), now.getOffset());
    }

    public static Sequence currentTime() {
        Controller c = Controller.current();
        java.time.OffsetDateTime now = c != null ? c.currentDateTime() : java.time.OffsetDateTime.now();
        return TimeValue.of(now.toLocalTime(), now.getOffset());
    }

    public static Sequence implicitTimezone() {
        return DurationValue.ofSeconds(currentImplicitTimezone().getTotalSeconds());
    }

    public static Sequence currentOutputUri() {
        Controller c = Controller.current();
        return c != null ? c.currentOutputUri() : Sequence.empty();
    }

    public static Sequence currentGroup() {
        Controller c = Controller.current();
        if (c != null) {
            return c.getCurrentGroup();
        }
        throw new XsltDynamicError("XTDE1061", "current-group() called when current group is absent");
    }

    public static Sequence currentGroupingKey() {
        Controller c = Controller.current();
        if (c != null) {
            return c.getCurrentGroupingKey();
        }
        throw new XsltDynamicError("XTDE1071", "current-grouping-key() called when current grouping key is absent");
    }

    public static Sequence currentMergeGroup() {
        return currentMergeGroup((Sequence) null);
    }

    public static Sequence currentMergeGroup(Sequence sourceNameSeq) {
        Controller c = Controller.current();
        if (c != null) {
            String sourceName = (sourceNameSeq != null && sourceNameSeq.head() != null) ? sourceNameSeq.head().stringValue() : null;
            return c.getCurrentMergeGroup(sourceName);
        }
        throw new XsltDynamicError("XTDE3480", "current-merge-group() called when current merge group is absent");
    }

    public static Sequence currentMergeKey() {
        Controller c = Controller.current();
        if (c != null) {
            return c.getCurrentMergeKey();
        }
        throw new XsltDynamicError("XTDE3510", "current-merge-key() called when current merge key is absent");
    }

    public static Sequence regexGroup(Sequence groupSeq) {
        if (groupSeq == null || groupSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        int groupNum = (int) Math.round(toDouble(groupSeq));
        return StringValue.of(regexGroup(groupNum));
    }

    public static String regexGroup(int groupNumber) {
        Controller c = Controller.current();
        return c != null ? c.regexGroup(groupNumber) : "";
    }

    private BuiltInFunctions() {}

    // --- Node / Identifier Functions ---
    public static Sequence generateId(Sequence seq) {
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        if (seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new XsltTypeError("XPTY0004", "fn:generate-id called with sequence of more than one item");
        }
        Item item = seq.head();
        if (item instanceof NodeItem ni) {
            return StringValue.of("d" + ni.nodeId());
        }
        if (item instanceof XdmNode) {
            return StringValue.of("id" + System.identityHashCode(item));
        }
        throw new XsltTypeError("XPTY0004", "fn:generate-id argument must be a node, got " + item.getClass().getSimpleName());
    }

    // --- String Functions ---
    public static Sequence string(Sequence seq) {
        return StringFunctions.string(seq);
    }
    public static String formatDoubleForXPath(double value) {
        return StringFunctions.formatDoubleForXPath(value);
    }
    public static String formatFloatForXPath(float value) {
        return StringFunctions.formatFloatForXPath(value);
    }
    public static Sequence concat(Sequence... seqs) {
        return StringFunctions.concat(seqs);
    }
    public static Sequence substring(Sequence strSeq, Sequence startSeq) {
        return StringFunctions.substring(strSeq, startSeq);
    }
    public static Sequence substring(Sequence strSeq, Sequence startSeq, Sequence lenSeq) {
        return StringFunctions.substring(strSeq, startSeq, lenSeq);
    }
    public static Collation resolveCollation(Sequence collationSeq) {
        return StringFunctions.resolveCollation(collationSeq);
    }
    public static Sequence defaultCollation() {
        return StringFunctions.defaultCollation();
    }
    public static Sequence compare(Sequence s1, Sequence s2) {
        return StringFunctions.compare(s1, s2);
    }
    public static Sequence compare(Sequence s1, Sequence s2, Sequence collationSeq) {
        return StringFunctions.compare(s1, s2, collationSeq);
    }
    public static Sequence indexOf(Sequence seq, Sequence search) {
        return StringFunctions.indexOf(seq, search);
    }
    public static Sequence indexOf(Sequence seq, Sequence search, Sequence collationSeq) {
        return StringFunctions.indexOf(seq, search, collationSeq);
    }
    public static Sequence substringBefore(Sequence arg1, Sequence arg2) {
        return StringFunctions.substringBefore(arg1, arg2);
    }
    public static Sequence substringBefore(Sequence arg1, Sequence arg2, Sequence collationSeq) {
        return StringFunctions.substringBefore(arg1, arg2, collationSeq);
    }
    public static Sequence substringAfter(Sequence arg1, Sequence arg2) {
        return StringFunctions.substringAfter(arg1, arg2);
    }
    public static Sequence substringAfter(Sequence arg1, Sequence arg2, Sequence collationSeq) {
        return StringFunctions.substringAfter(arg1, arg2, collationSeq);
    }
    public static Sequence translate(Sequence argSeq, Sequence mapSeq, Sequence transSeq) {
        return StringFunctions.translate(argSeq, mapSeq, transSeq);
    }
    public static Sequence stringLength(Sequence seq) {
        return StringFunctions.stringLength(seq);
    }
    public static Sequence normalizeSpace(Sequence seq) {
        return StringFunctions.normalizeSpace(seq);
    }
    public static Sequence contains(Sequence sourceSeq, Sequence subSeq) {
        return StringFunctions.contains(sourceSeq, subSeq);
    }
    public static Sequence contains(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        return StringFunctions.contains(sourceSeq, subSeq, collationSeq);
    }
    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq) {
        return StringFunctions.startsWith(sourceSeq, subSeq);
    }
    public static Sequence startsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        return StringFunctions.startsWith(sourceSeq, subSeq, collationSeq);
    }
    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq) {
        return StringFunctions.endsWith(sourceSeq, subSeq);
    }
    public static Sequence endsWith(Sequence sourceSeq, Sequence subSeq, Sequence collationSeq) {
        return StringFunctions.endsWith(sourceSeq, subSeq, collationSeq);
    }
    public static int parseRegexFlags(Sequence flagsSeq) {
        return StringFunctions.parseRegexFlags(flagsSeq);
    }
    public static Sequence matches(Sequence inputSeq, Sequence patternSeq) {
        return StringFunctions.matches(inputSeq, patternSeq);
    }
    public static Sequence matches(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        return StringFunctions.matches(inputSeq, patternSeq, flagsSeq);
    }
    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq) {
        return StringFunctions.replace(inputSeq, patternSeq, replacementSeq);
    }
    public static Sequence replace(Sequence inputSeq, Sequence patternSeq, Sequence replacementSeq, Sequence flagsSeq) {
        return StringFunctions.replace(inputSeq, patternSeq, replacementSeq, flagsSeq);
    }
    public static Sequence tokenize(Sequence inputSeq) {
        return StringFunctions.tokenize(inputSeq);
    }
    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq) {
        return StringFunctions.tokenize(inputSeq, patternSeq);
    }
    public static Sequence tokenize(Sequence inputSeq, Sequence patternSeq, Sequence flagsSeq) {
        return StringFunctions.tokenize(inputSeq, patternSeq, flagsSeq);
    }
    public static Sequence upperCase(Sequence seq) {
        return StringFunctions.upperCase(seq);
    }
    public static Sequence lowerCase(Sequence seq) {
        return StringFunctions.lowerCase(seq);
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
        if (dStart == Double.NEGATIVE_INFINITY) {
            return seq;
        }
        if (dStart == Double.POSITIVE_INFINITY) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        if (seq instanceof RangeSequence rs) {
            if (start <= 1) return rs;
            BigInteger sliceStart = BigInteger.valueOf(rs.start()).add(BigInteger.valueOf(start - 1));
            BigInteger rsEnd = BigInteger.valueOf(rs.end());
            if (sliceStart.compareTo(rsEnd) > 0) return Sequence.empty();
            return RangeSequence.of(sliceStart.longValueExact(), rsEnd.longValueExact());
        }
        int size = seq.size();
        if (start > size) return Sequence.empty();
        if (start <= 1) return seq;
        Sequence.Builder builder = Sequence.builder();
        for (int i = (int) (start - 1); i < size; i++) {
            builder.add(seq.itemAt(i));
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
        if (dStart == Double.POSITIVE_INFINITY || (dStart == Double.NEGATIVE_INFINITY && dLen == Double.POSITIVE_INFINITY)) {
            return Sequence.empty();
        }
        long start = Math.round(dStart);
        long len = dLen == Double.POSITIVE_INFINITY ? Long.MAX_VALUE : Math.round(dLen);
        if (seq instanceof RangeSequence rs) {
            BigInteger bStart = BigInteger.valueOf(start);
            BigInteger firstPos = bStart.max(BigInteger.ONE);
            BigInteger rsStart = BigInteger.valueOf(rs.start());
            BigInteger rsEnd = BigInteger.valueOf(rs.end());
            BigInteger sliceStart = rsStart.add(firstPos.subtract(BigInteger.ONE));
            BigInteger sliceEnd;
            if (dLen == Double.POSITIVE_INFINITY) {
                sliceEnd = rsEnd;
            } else {
                BigInteger bEndIncl = bStart.add(BigInteger.valueOf(len)).subtract(BigInteger.ONE);
                if (bEndIncl.compareTo(BigInteger.ONE) < 0) return Sequence.empty();
                sliceEnd = rsStart.add(bEndIncl.subtract(BigInteger.ONE)).min(rsEnd);
            }
            if (sliceStart.compareTo(sliceEnd) > 0) return Sequence.empty();
            return RangeSequence.of(sliceStart.longValueExact(), sliceEnd.longValueExact());
        }
        int size = seq.size();
        if (start > size) return Sequence.empty();
        int fromIdx = (int) Math.max(0L, start - 1);
        int toIdx = size;
        if (dLen != Double.POSITIVE_INFINITY) {
            BigInteger endExcl = BigInteger.valueOf(start).add(BigInteger.valueOf(len));
            if (endExcl.compareTo(BigInteger.ONE) <= 0) return Sequence.empty();
            toIdx = endExcl.compareTo(BigInteger.valueOf(size + 1L)) >= 0 ? size : endExcl.intValue() - 1;
        }
        if (fromIdx >= toIdx) return Sequence.empty();
        Sequence.Builder builder = Sequence.builder();
        for (int i = fromIdx; i < toIdx; i++) {
            builder.add(seq.itemAt(i));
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
        return MathFunctions.number(seq);
    }
    public static Sequence abs(Sequence seq) {
        return MathFunctions.abs(seq);
    }
    public static Sequence round(Sequence seq) {
        return MathFunctions.round(seq);
    }
    public static Sequence round(Sequence seq, Sequence precisionSeq) {
        return MathFunctions.round(seq, precisionSeq);
    }
    public static Sequence floor(Sequence seq) {
        return MathFunctions.floor(seq);
    }
    public static Sequence ceiling(Sequence seq) {
        return MathFunctions.ceiling(seq);
    }
    public static Sequence avg(Sequence seq) {
        return MathFunctions.avg(seq);
    }
    public static Sequence sum(Sequence seq) {
        return MathFunctions.sum(seq);
    }
    public static Sequence min(Sequence seq) {
        return MathFunctions.min(seq);
    }
    public static Sequence min(Sequence seq, Sequence collationSeq) {
        return MathFunctions.min(seq, collationSeq);
    }
    public static Sequence max(Sequence seq) {
        return MathFunctions.max(seq);
    }
    public static Sequence max(Sequence seq, Sequence collationSeq) {
        return MathFunctions.max(seq, collationSeq);
    }
    public static Sequence sum(Sequence seq, Sequence zero) {
        return MathFunctions.sum(seq, zero);
    }
    public static Sequence formatNumber(Sequence value, Sequence picture, Sequence formatName) {
        return MathFunctions.formatNumber(value, picture, formatName);
    }
    // --- Higher-Order Functions ---
    public static Sequence forEach(Sequence seq, Sequence fnSeq) {
        return HigherOrderFunctions.forEach(seq, fnSeq);
    }
    public static Sequence filter(Sequence seq, Sequence fnSeq) {
        return HigherOrderFunctions.filter(seq, fnSeq);
    }
    public static Sequence distinctValues(Sequence seq) {
        return HigherOrderFunctions.distinctValues(seq);
    }
    public static Sequence distinctValues(Sequence seq, Sequence collationSeq) {
        return HigherOrderFunctions.distinctValues(seq, collationSeq);
    }
    public static Sequence sort(Sequence input) {
        return HigherOrderFunctions.sort(input);
    }
    public static Sequence sort(Sequence input, Sequence collationSeq) {
        return HigherOrderFunctions.sort(input, collationSeq);
    }
    public static Sequence sort(Sequence input, Sequence collationSeq, Sequence keySeq) {
        return HigherOrderFunctions.sort(input, collationSeq, keySeq);
    }
    public static Sequence foldLeft(Sequence seq, Sequence zero, Sequence fnSeq) {
        return HigherOrderFunctions.foldLeft(seq, zero, fnSeq);
    }
    public static Sequence foldRight(Sequence seq, Sequence zero, Sequence fnSeq) {
        return HigherOrderFunctions.foldRight(seq, zero, fnSeq);
    }
    public static Sequence forEachPair(Sequence seq1, Sequence seq2, Sequence fnSeq) {
        return HigherOrderFunctions.forEachPair(seq1, seq2, fnSeq);
    }
    public static Sequence functionName(Sequence fnSeq) {
        return HigherOrderFunctions.functionName(fnSeq);
    }
    public static Sequence functionArity(Sequence fnSeq) {
        return HigherOrderFunctions.functionArity(fnSeq);
    }
    public static Sequence roundHalfToEven(Sequence val, Sequence precisionSeq) {
        return HigherOrderFunctions.roundHalfToEven(val, precisionSeq);
    }
    public static Sequence deepEqual(Sequence seq1, Sequence seq2) {
        return HigherOrderFunctions.deepEqual(seq1, seq2);
    }
    public static Sequence deepEqual(Sequence seq1, Sequence seq2, Sequence collationSeq) {
        return HigherOrderFunctions.deepEqual(seq1, seq2, collationSeq);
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
        if (item instanceof AnyUriValue auv) return auv.stringValue();
        if (item instanceof UntypedAtomic ua) return ua.stringValue();
        if (item instanceof XdmNode ni) return ni.stringValue();
        if (de.lyca.dagny.runtime.xdm.NumericOperations.isBackwardsCompatible()) {
            return item.stringValue();
        }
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
                return StringValue.of("");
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

    public static Sequence dateTime(Sequence dateSeq, Sequence timeSeq) {
        return DateTimeFunctions.dateTime(dateSeq, timeSeq);
    }

    public static Sequence adjustDateTimeToTimezone(Sequence dtSeq, Sequence tzSeq) {
        return DateTimeFunctions.adjustDateTimeToTimezone(dtSeq, tzSeq);
    }

    public static Sequence adjustDateToTimezone(Sequence dSeq, Sequence tzSeq) {
        return DateTimeFunctions.adjustDateToTimezone(dSeq, tzSeq);
    }

    public static Sequence adjustTimeToTimezone(Sequence tSeq, Sequence tzSeq) {
        return DateTimeFunctions.adjustTimeToTimezone(tSeq, tzSeq);
    }

    public static Sequence formatDate(Sequence dateSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimeFunctions.formatDate(dateSeq, pictureSeq, languageSeq, calendarSeq, placeSeq);
    }

    public static Sequence formatTime(Sequence timeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimeFunctions.formatTime(timeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq);
    }

    public static Sequence formatDateTime(Sequence dateTimeSeq, Sequence pictureSeq, Sequence languageSeq, Sequence calendarSeq, Sequence placeSeq) {
        return DateTimeFunctions.formatDateTime(dateTimeSeq, pictureSeq, languageSeq, calendarSeq, placeSeq);
    }

    public static double toDouble(Sequence seq) {
        if (seq == null || seq.isEmpty()) return Double.NaN;
        Item item = seq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerItem iv) return iv.asDouble();
        if (item instanceof DecimalValue dv) return dv.asDouble();
        if (item instanceof BooleanValue bv) return bv.asBoolean() ? 1.0 : 0.0;
        String s = item.stringValue().trim();
        if ("INF".equals(s) || "+INF".equals(s)) return Double.POSITIVE_INFINITY;
        if ("-INF".equals(s)) return Double.NEGATIVE_INFINITY;
        if ("NaN".equals(s)) return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    // --- Map & Array Functions ---
    public static Sequence mapEntry(Sequence key, Sequence value) {
        return MapArrayFunctions.mapEntry(key, value);
    }
    public static Sequence mapGet(Sequence mapSeq, Sequence keySeq) {
        return MapArrayFunctions.mapGet(mapSeq, keySeq);
    }
    public static Sequence mapPut(Sequence mapSeq, Sequence keySeq, Sequence valueSeq) {
        return MapArrayFunctions.mapPut(mapSeq, keySeq, valueSeq);
    }
    public static Sequence mapContains(Sequence mapSeq, Sequence keySeq) {
        return MapArrayFunctions.mapContains(mapSeq, keySeq);
    }
    public static Sequence mapRemove(Sequence mapSeq, Sequence keysSeq) {
        return MapArrayFunctions.mapRemove(mapSeq, keysSeq);
    }
    public static Sequence mapKeys(Sequence mapSeq) {
        return MapArrayFunctions.mapKeys(mapSeq);
    }
    public static Sequence mapSize(Sequence mapSeq) {
        return MapArrayFunctions.mapSize(mapSeq);
    }
    public static Sequence mapMerge(Sequence mapsSeq) {
        return MapArrayFunctions.mapMerge(mapsSeq);
    }
    public static Sequence mapMerge(Sequence mapsSeq, Sequence options) {
        return MapArrayFunctions.mapMerge(mapsSeq, options);
    }
    public static Sequence mapForEach(Sequence mapSeq, Sequence actionSeq) {
        return MapArrayFunctions.mapForEach(mapSeq, actionSeq);
    }
    public static Sequence mapFind(Sequence input, Sequence keySeq) {
        return MapArrayFunctions.mapFind(input, keySeq);
    }
    public static Sequence arraySize(Sequence arraySeq) {
        return MapArrayFunctions.arraySize(arraySeq);
    }
    public static Sequence arrayGet(Sequence arraySeq, Sequence posSeq) {
        return MapArrayFunctions.arrayGet(arraySeq, posSeq);
    }
    public static Sequence arrayPut(Sequence arraySeq, Sequence posSeq, Sequence member) {
        return MapArrayFunctions.arrayPut(arraySeq, posSeq, member);
    }
    public static Sequence arrayAppend(Sequence arraySeq, Sequence member) {
        return MapArrayFunctions.arrayAppend(arraySeq, member);
    }
    public static Sequence arrayInsertBefore(Sequence arraySeq, Sequence posSeq, Sequence member) {
        return MapArrayFunctions.arrayInsertBefore(arraySeq, posSeq, member);
    }
    public static Sequence arrayRemove(Sequence arraySeq, Sequence posSeq) {
        return MapArrayFunctions.arrayRemove(arraySeq, posSeq);
    }
    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq) {
        return MapArrayFunctions.arraySubarray(arraySeq, startSeq);
    }
    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq, Sequence lenSeq) {
        return MapArrayFunctions.arraySubarray(arraySeq, startSeq, lenSeq);
    }
    public static Sequence arrayHead(Sequence arraySeq) {
        return MapArrayFunctions.arrayHead(arraySeq);
    }
    public static Sequence arrayTail(Sequence arraySeq) {
        return MapArrayFunctions.arrayTail(arraySeq);
    }
    public static Sequence arrayReverse(Sequence arraySeq) {
        return MapArrayFunctions.arrayReverse(arraySeq);
    }
    public static Sequence arrayJoin(Sequence arraysSeq) {
        return MapArrayFunctions.arrayJoin(arraysSeq);
    }
    public static Sequence arrayFlatten(Sequence input) {
        return MapArrayFunctions.arrayFlatten(input);
    }
    public static Sequence stringJoin(Sequence seq) {
        return MapArrayFunctions.stringJoin(seq);
    }
    public static Sequence stringToCodepoints(Sequence arg) {
        return MapArrayFunctions.stringToCodepoints(arg);
    }
    public static Sequence codepointsToString(Sequence arg) {
        return MapArrayFunctions.codepointsToString(arg);
    }
    public static Sequence stringJoin(Sequence seq, Sequence sepSeq) {
        return MapArrayFunctions.stringJoin(seq, sepSeq);
    }
    public static Sequence parseJson(Sequence jsonSeq) {
        return MapArrayFunctions.parseJson(jsonSeq);
    }
    public static Sequence parseJson(Sequence jsonSeq, Sequence optionsSeq) {
        return MapArrayFunctions.parseJson(jsonSeq, optionsSeq);
    }
    public static Sequence jsonToXml(Sequence jsonSeq) {
        return MapArrayFunctions.jsonToXml(jsonSeq);
    }
    public static Sequence jsonToXml(Sequence jsonSeq, Sequence optionsSeq) {
        return MapArrayFunctions.jsonToXml(jsonSeq, optionsSeq);
    }
    public static Sequence xmlToJson(Sequence nodeSeq) {
        return MapArrayFunctions.xmlToJson(nodeSeq);
    }
    public static Sequence xmlToJson(Sequence nodeSeq, Sequence optionsSeq) {
        return MapArrayFunctions.xmlToJson(nodeSeq, optionsSeq);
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
        return systemProperty(propSeq, null);
    }

    public static Sequence systemProperty(Sequence propSeq, Map<String, String> inScopeNamespaces) {
        if (propSeq == null || propSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item head = propSeq.head();
        String local;
        String uri = "";
        if (head instanceof QNameValue qnv) {
            local = qnv.localName();
            uri = qnv.namespaceUri() != null ? qnv.namespaceUri() : "";
        } else {
            String prop = head.stringValue().trim();
            if (!TypeValidator.isValidEQNameOrQName(prop)) {
                throw new XsltDynamicError("XTDE1390", "Invalid QName or EQName for system-property: " + prop);
            }
            if (prop.startsWith("Q{") && prop.contains("}")) {
                int end = prop.indexOf('}');
                uri = prop.substring(2, end);
                if (uri.contains("{")) {
                    throw new XsltDynamicError("XTDE1390", "Invalid EQName for system-property: " + prop);
                }
                local = prop.substring(end + 1);
            } else if (prop.contains(":")) {
                int colon = prop.indexOf(':');
                String prefix = prop.substring(0, colon);
                local = prop.substring(colon + 1);
                if ("xml".equals(prefix)) {
                    uri = "http://www.w3.org/XML/1998/namespace";
                } else if (inScopeNamespaces != null) {
                    uri = inScopeNamespaces.get(prefix);
                    if (uri == null) {
                        throw new XsltDynamicError("XTDE1390", "Prefix in system-property is not declared: " + prefix);
                    }
                } else if ("xsl".equals(prefix)) {
                    uri = "http://www.w3.org/1999/XSL/Transform";
                } else {
                    throw new XsltDynamicError("XTDE1390", "Prefix in system-property is not declared: " + prefix);
                }
            } else {
                local = prop;
            }
        }

        if (!"http://www.w3.org/1999/XSL/Transform".equals(uri)) {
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
        return functionAvailable(nameSeq, null, null);
    }

    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq) {
        return functionAvailable(nameSeq, aritySeq, null);
    }

    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq, Map<String, String> inScopeNamespaces) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        if (!TypeValidator.isValidEQNameOrQName(name)) {
            throw new XsltDynamicError("XTDE1400", "Argument to function-available() is not a valid EQName or lexical QName: " + name);
        }
        boolean hasArity = aritySeq != null && !aritySeq.isEmpty();
        int arity = hasArity ? (int) Math.round(toDouble(aritySeq)) : -1;
        String local;
        String uri;
        if (name.startsWith("Q{")) {
            int end = name.indexOf('}');
            uri = name.substring(2, end);
            if (uri.contains("{")) {
                throw new XsltDynamicError("XTDE1400", "Argument to function-available() is not a valid EQName or lexical QName: " + name);
            }
            local = name.substring(end + 1);
        } else if (name.contains(":")) {
            int colon = name.indexOf(':');
            String prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
            if ("xml".equals(prefix)) {
                uri = "http://www.w3.org/XML/1998/namespace";
            } else if (inScopeNamespaces != null) {
                uri = inScopeNamespaces.get(prefix);
                if (uri == null) {
                    throw new XsltDynamicError("XTDE1400", "Prefix in function-available() is not declared: " + prefix);
                }
            } else if ("fn".equals(prefix) || "xpath".equals(prefix)) {
                uri = FunctionRegistry.FN_URI;
            } else if ("map".equals(prefix)) {
                uri = FunctionRegistry.MAP_URI;
            } else if ("array".equals(prefix)) {
                uri = FunctionRegistry.ARRAY_URI;
            } else if ("math".equals(prefix)) {
                uri = FunctionRegistry.MATH_URI;
            } else if ("xs".equals(prefix)) {
                uri = FunctionRegistry.XS_URI;
            } else {
                throw new XsltDynamicError("XTDE1400", "Prefix in function-available() is not declared: " + prefix);
            }
        } else {
            local = name;
            uri = FunctionRegistry.FN_URI;
        }
        if (hasArity && arity < 0) {
            return BooleanValue.FALSE;
        }

        if (FunctionRegistry.XS_URI.equals(uri)) {
            boolean ok = (!hasArity || arity == 1)
                    && KNOWN_SCHEMA_TYPES.contains(local)
                    && !"anyType".equals(local)
                    && !"anySimpleType".equals(local)
                    && !"anyAtomicType".equals(local)
                    && !"untyped".equals(local)
                    && !"NOTATION".equals(local);
            return BooleanValue.of(ok);
        }

        if (FunctionRegistry.FN_URI.equals(uri)
                || FunctionRegistry.MATH_URI.equals(uri)
                || FunctionRegistry.MAP_URI.equals(uri)
                || FunctionRegistry.ARRAY_URI.equals(uri)) {
            if (hasArity) {
                if (STANDARD_REGISTRY.lookup(uri, local, arity) != null
                        || (FunctionRegistry.FN_URI.equals(uri) && isExtraSupportedFnFunction(local, arity))) {
                    return BooleanValue.TRUE;
                }
            } else {
                for (int a = 0; a <= 5; a++) {
                    if (STANDARD_REGISTRY.lookup(uri, local, a) != null
                            || (FunctionRegistry.FN_URI.equals(uri) && isExtraSupportedFnFunction(local, a))) {
                        return BooleanValue.TRUE;
                    }
                }
            }
        }

        Controller ctrl = Controller.current();
        if (ctrl != null && ctrl.activeFunctions() != null) {
            for (FunctionDefinition f : ctrl.activeFunctions().values()) {
                if ("abstract".equals(f.visibility())) {
                    continue;
                }
                String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
                String fName = f.name();
                String fLocal = fName.startsWith("Q{") && fName.contains("}")
                        ? fName.substring(fName.indexOf('}') + 1)
                        : (fName.contains(":") ? fName.substring(fName.indexOf(':') + 1) : fName);
                if (Objects.equals(uri, fUri) && Objects.equals(local, fLocal) && (!hasArity || f.arity() == arity)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static boolean isExtraSupportedFnFunction(String local, int arity) {
        return switch (local) {
            case "doc", "doc-available", "stream-available", "parse-xml-fragment" -> arity == 1;
            case "document", "id", "idref", "element-with-id", "lang",
                 "unparsed-text", "unparsed-text-lines", "unparsed-text-available",
                 "json-doc", "serialize" -> arity == 1 || arity == 2;
            case "key" -> arity == 2 || arity == 3;
            case "function-lookup" -> arity == 2;
            case "uri-collection" -> arity == 0 || arity == 1;
            default -> false;
        };
    }

    private static final java.util.Set<String> KNOWN_XSLT_ELEMENTS = java.util.Set.of(
            "accept", "accumulator", "accumulator-rule", "analyze-string", "apply-imports", "apply-templates",
            "assert", "attribute", "attribute-set", "break", "call-template", "catch",
            "character-map", "choose", "comment", "context-item", "copy", "copy-of",
            "decimal-format", "document", "element", "evaluate", "expose", "fallback", "for-each",
            "for-each-group", "fork", "function", "global-context-item", "if", "import",
            "import-schema", "include", "iterate", "key", "map", "map-entry", "matching-substring",
            "merge", "merge-action", "merge-key", "merge-source", "message", "mode", "namespace",
            "namespace-alias", "next-iteration", "next-match", "non-matching-substring", "number",
            "on-completion", "on-empty", "on-non-empty", "otherwise", "output", "output-character",
            "override", "package", "param", "perform-sort", "preserve-space", "processing-instruction",
            "result-document", "sequence", "sort", "source-document", "strip-space", "stylesheet",
            "template", "text", "transform", "try", "use-package", "value-of", "variable",
            "when", "where-populated", "with-param"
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
            "positiveInteger", "yearMonthDuration", "dayTimeDuration", "dateTimeStamp", "numeric", "error"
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
        return NodePathFunctions.name(seq);
    }
    public static Sequence localName(Sequence seq) {
        return NodePathFunctions.localName(seq);
    }
    public static Sequence namespaceUri(Sequence seq) {
        return NodePathFunctions.namespaceUri(seq);
    }
    public static Sequence nodeName(Sequence seq) {
        return NodePathFunctions.nodeName(seq);
    }
    public static Sequence inScopePrefixes(Sequence seq) {
        return NodePathFunctions.inScopePrefixes(seq);
    }
    public static Sequence namespaceUriForPrefix(Sequence prefixSeq, Sequence elementSeq) {
        return NodePathFunctions.namespaceUriForPrefix(prefixSeq, elementSeq);
    }
    public static Sequence resolveQName(Sequence qnameSeq, Sequence elementSeq) {
        return NodePathFunctions.resolveQName(qnameSeq, elementSeq);
    }
    public static Sequence root(Sequence seq) {
        return NodePathFunctions.root(seq);
    }
    public static Sequence baseUri(Sequence seq) {
        return NodePathFunctions.baseUri(seq);
    }
    public static Sequence copyOf(Sequence seq) {
        return NodePathFunctions.copyOf(seq);
    }
    public static NodeItem deepCopyNode(NodeItem ni) {
        return NodePathFunctions.deepCopyNode(ni);
    }
    public static Sequence snapshot(Sequence seq) {
        return NodePathFunctions.snapshot(seq);
    }
    public static NodeItem snapshotNode(NodeItem ni) {
        return NodePathFunctions.snapshotNode(ni);
    }
    public static NodeItem snapshotNode(Item item) {
        if (item instanceof NodeItem ni) {
            return NodePathFunctions.snapshotNode(ni);
        } else if (item instanceof de.lyca.dagny.runtime.streaming.StreamedNodeItem sni) {
            return sni.snapshot();
        }
        throw new IllegalArgumentException("Cannot snapshot non-node item: " + item);
    }
    public static Sequence outermost(Sequence seq) {
        return NodePathFunctions.outermost(seq);
    }
    public static Sequence innermost(Sequence seq) {
        return NodePathFunctions.innermost(seq);
    }
    public static Sequence toDocumentOrderedNodeSequence(List<NodeItem> nodes) {
        return NodePathFunctions.toDocumentOrderedNodeSequence(nodes);
    }
    public static Sequence hasChildren(Sequence seq) {
        return NodePathFunctions.hasChildren(seq);
    }
    public static Sequence path(Sequence seq) {
        return NodePathFunctions.path(seq);
    }
    public static Sequence containsToken(Sequence input, Sequence tokenSeq, Sequence collationSeq) {
        return NodePathFunctions.containsToken(input, tokenSeq, collationSeq);
    }
    public static Sequence collationKey(Sequence keySeq, Sequence collationSeq) {
        return NodePathFunctions.collationKey(keySeq, collationSeq);
    }
    public static Sequence randomNumberGenerator(Sequence seedSeq) {
        return NodePathFunctions.randomNumberGenerator(seedSeq);
    }
    public static Sequence environmentVariable(Sequence nameSeq) {
        return NodePathFunctions.environmentVariable(nameSeq);
    }
    public static Sequence availableEnvironmentVariables() {
        return NodePathFunctions.availableEnvironmentVariables();
    }
    public static Sequence remove(Sequence target, Sequence posSeq) {
        return NodePathFunctions.remove(target, posSeq);
    }
    public static Sequence insertBefore(Sequence target, Sequence posSeq, Sequence inserts) {
        return NodePathFunctions.insertBefore(target, posSeq, inserts);
    }
    public static Sequence resolveUri(Sequence relSeq, Sequence baseSeq) {
        return NodePathFunctions.resolveUri(relSeq, baseSeq);
    }
    public static Sequence encodeForUri(Sequence uriSeq) {
        return NodePathFunctions.encodeForUri(uriSeq);
    }
    public static Sequence iriToUri(Sequence uriSeq) {
        return NodePathFunctions.iriToUri(uriSeq);
    }
    public static Sequence escapeHtmlUri(Sequence uriSeq) {
        return NodePathFunctions.escapeHtmlUri(uriSeq);
    }
    public static Sequence yearFromDateTime(Sequence arg) {
        return NodePathFunctions.yearFromDateTime(arg);
    }
    public static Sequence monthFromDateTime(Sequence arg) {
        return NodePathFunctions.monthFromDateTime(arg);
    }
    public static Sequence dayFromDateTime(Sequence arg) {
        return NodePathFunctions.dayFromDateTime(arg);
    }
    public static Sequence hoursFromDateTime(Sequence arg) {
        return NodePathFunctions.hoursFromDateTime(arg);
    }
    public static Sequence minutesFromDateTime(Sequence arg) {
        return NodePathFunctions.minutesFromDateTime(arg);
    }
    public static Sequence secondsFromDateTime(Sequence arg) {
        return NodePathFunctions.secondsFromDateTime(arg);
    }
    public static Sequence timezoneFromDateTime(Sequence arg) {
        return NodePathFunctions.timezoneFromDateTime(arg);
    }
    public static Sequence yearFromDate(Sequence arg) {
        return NodePathFunctions.yearFromDate(arg);
    }
    public static Sequence monthFromDate(Sequence arg) {
        return NodePathFunctions.monthFromDate(arg);
    }
    public static Sequence dayFromDate(Sequence arg) {
        return NodePathFunctions.dayFromDate(arg);
    }
    public static Sequence timezoneFromDate(Sequence arg) {
        return NodePathFunctions.timezoneFromDate(arg);
    }
    public static Sequence hoursFromTime(Sequence arg) {
        return NodePathFunctions.hoursFromTime(arg);
    }
    public static Sequence minutesFromTime(Sequence arg) {
        return NodePathFunctions.minutesFromTime(arg);
    }
    public static Sequence secondsFromTime(Sequence arg) {
        return NodePathFunctions.secondsFromTime(arg);
    }
    public static Sequence timezoneFromTime(Sequence arg) {
        return NodePathFunctions.timezoneFromTime(arg);
    }
    public static Sequence yearsFromDuration(Sequence arg) {
        return NodePathFunctions.yearsFromDuration(arg);
    }
    public static Sequence monthsFromDuration(Sequence arg) {
        return NodePathFunctions.monthsFromDuration(arg);
    }
    public static Sequence daysFromDuration(Sequence arg) {
        return NodePathFunctions.daysFromDuration(arg);
    }
    public static Sequence hoursFromDuration(Sequence arg) {
        return NodePathFunctions.hoursFromDuration(arg);
    }
    public static Sequence minutesFromDuration(Sequence arg) {
        return NodePathFunctions.minutesFromDuration(arg);
    }
    public static Sequence secondsFromDuration(Sequence arg) {
        return NodePathFunctions.secondsFromDuration(arg);
    }
    public static Sequence parseXml(Sequence arg) {
        return NodePathFunctions.parseXml(arg);
    }
    public static Sequence codepointEqual(Sequence seq1, Sequence seq2) {
        return NodePathFunctions.codepointEqual(seq1, seq2);
    }
    public static Sequence normalizeUnicode(Sequence strSeq, Sequence formSeq) {
        return NodePathFunctions.normalizeUnicode(strSeq, formSeq);
    }
    public static Sequence documentUri(Sequence seq) {
        return NodePathFunctions.documentUri(seq);
    }
    public static Sequence nilled(Sequence seq) {
        return NodePathFunctions.nilled(seq);
    }
    public static Sequence unparsedEntityUri(Sequence entityNameSeq, Sequence nodeSeq) {
        return NodePathFunctions.unparsedEntityUri(entityNameSeq, nodeSeq);
    }
    public static Sequence unparsedEntityPublicId(Sequence entityNameSeq, Sequence nodeSeq) {
        return NodePathFunctions.unparsedEntityPublicId(entityNameSeq, nodeSeq);
    }
    public static Sequence trace(Sequence value, Sequence label) {
        return NodePathFunctions.trace(value, label);
    }

    public static Sequence collection() { return NodePathFunctions.collection(); }
    public static Sequence collection(Sequence uriSeq) { return NodePathFunctions.collection(uriSeq); }
    public static Sequence uriCollection() { return NodePathFunctions.uriCollection(); }
    public static Sequence uriCollection(Sequence uriSeq) { return NodePathFunctions.uriCollection(uriSeq); }
    public static Sequence transform(Sequence optionsSeq) { return NodePathFunctions.transform(optionsSeq); }
}

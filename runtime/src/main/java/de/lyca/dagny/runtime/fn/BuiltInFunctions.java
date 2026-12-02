// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;



import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XdmNode;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import java.util.Map;

import java.math.BigInteger;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import de.lyca.dagny.runtime.collation.Collation;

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
            return StringValue.of("d" + ni.nodeStore().documentId() + "n" + ni.nodeId());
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
        if (seq == null) return IntegerValue.ZERO;
        if (seq instanceof RangeSequence rs) {
            return NumericOperations.toIntegerItem(rs.exactCount());
        }
        return IntegerValue.of(seq.size());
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

    private static double requireSubsequenceDouble(Sequence argSeq, String argName) {
        if (argSeq == null || argSeq.isEmpty()) {
            if (NumericOperations.isBackwardsCompatible()) return Double.NaN;
            throw new XsltTypeError("XPTY0004", "fn:subsequence " + argName + " must be a single xs:double");
        }
        if (argSeq.size() != 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new XsltTypeError("XPTY0004", "fn:subsequence " + argName + " must be a single xs:double");
        }
        Item item = argSeq.head();
        if (item instanceof DoubleValue dv) return dv.value();
        if (item instanceof FloatValue fv) return fv.value();
        if (item instanceof IntegerItem iv) return iv.asDouble();
        if (item instanceof DecimalValue dv) return dv.asDouble();
        if (item instanceof UntypedAtomic || item instanceof XdmNode || NumericOperations.isBackwardsCompatible()) {
            if (item instanceof BooleanValue bv) return bv.asBoolean() ? 1.0 : 0.0;
            String raw = item.stringValue().trim();
            if ("INF".equals(raw) || "+INF".equals(raw)) return Double.POSITIVE_INFINITY;
            if ("-INF".equals(raw)) return Double.NEGATIVE_INFINITY;
            if ("NaN".equals(raw)) return Double.NaN;
            try {
                return Double.parseDouble(raw);
            } catch (NumberFormatException e) {
                if (NumericOperations.isBackwardsCompatible()) return Double.NaN;
                throw new XsltDynamicError("FORG0001", "Cannot convert " + raw + " to xs:double in fn:subsequence", e);
            }
        }
        throw new XsltTypeError("XPTY0004", "fn:subsequence " + argName + " must be numeric, got " + item.getClass().getSimpleName());
    }

    public static Sequence subsequence(Sequence seq, Sequence startSeq) {
        double dStart = requireSubsequenceDouble(startSeq, "startingLoc");
        if (seq == null || seq.isEmpty()) {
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
        double dStart = requireSubsequenceDouble(startSeq, "startingLoc");
        double dLen = requireSubsequenceDouble(lenSeq, "length");
        if (seq == null || seq.isEmpty()) {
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
        if (seq.size() > 1 && !NumericOperations.isBackwardsCompatible()) {
            throw new XsltTypeError("XPTY0004", "Expected at most one item for string argument");
        }
        Item item = seq.head();
        if (item instanceof StringValue sv) return sv.stringValue();
        if (item instanceof AnyUriValue auv) return auv.stringValue();
        if (item instanceof UntypedAtomic ua) return ua.stringValue();
        if (item instanceof DoeStringValue dsv) return dsv.stringValue();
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
            return AnyUriValue.of(qv.namespaceUri());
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
    public static Sequence availableSystemProperties() {
        return FunctionIntrospectionHelper.availableSystemProperties();
    }
    public static Sequence systemProperty(Sequence propSeq) {
        return systemProperty(propSeq, null);
    }
    public static Sequence systemProperty(Sequence propSeq, Map<String, String> inScopeNamespaces) {
        return FunctionIntrospectionHelper.systemProperty(propSeq, inScopeNamespaces);
    }
    public static Sequence functionAvailable(Sequence nameSeq) { return functionAvailable(nameSeq, null, null); }
    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq) { return functionAvailable(nameSeq, aritySeq, null); }
    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq, Map<String, String> inScopeNamespaces) { return FunctionIntrospectionHelper.functionAvailable(nameSeq, aritySeq, inScopeNamespaces, STANDARD_REGISTRY); }
    public static Sequence elementAvailable(Sequence nameSeq) { return elementAvailable(nameSeq, null); }
    public static Sequence elementAvailable(Sequence nameSeq, Map<String, String> inScopeNamespaces) { return FunctionIntrospectionHelper.elementAvailable(nameSeq, inScopeNamespaces); }
    public static Sequence typeAvailable(Sequence nameSeq) { return typeAvailable(nameSeq, null); }
    public static Sequence typeAvailable(Sequence nameSeq, Map<String, String> inScopeNamespaces) { return FunctionIntrospectionHelper.typeAvailable(nameSeq, inScopeNamespaces); }

    public static Sequence apply(Sequence fnSeq, Sequence arraySeq) {
        if (fnSeq == null || fnSeq.size() != 1 || !(fnSeq.head() instanceof FunctionItem fn)) {
            throw new XsltTypeError("XPTY0004", "First argument to fn:apply must be a function item");
        }
        if (arraySeq == null || arraySeq.size() != 1 || !(arraySeq.head() instanceof ArrayItem arr)) {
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
        String test = requireStringOrUntyped(testSeq).trim();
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
        return IntegerFormatter.formatInteger(valueSeq, pictureSeq, null);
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

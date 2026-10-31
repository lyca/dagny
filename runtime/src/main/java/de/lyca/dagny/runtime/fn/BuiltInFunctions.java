package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.PathMatcher;
import java.net.URI;
import de.lyca.dagny.runtime.transform.DocumentRuntime;

/**
 * Pure, stateless implementations of XPath 3.1 / F&amp;O functions.
 */
public final class BuiltInFunctions {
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
        Item item = seq.head();
        if (item instanceof NodeItem ni) {
            return StringValue.of("d" + ni.nodeId());
        }
        return StringValue.of("id" + System.identityHashCode(item));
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

    public static Sequence collection() {
        return collection(StringValue.of(""));
    }

    public static Sequence collection(Sequence uriSeq) {
        Controller ctrl = Controller.current();
        Sequence uris = uriCollection(uriSeq);
        if (uris == null || uris.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> docs = new ArrayList<>();
        SequenceIterator it = uris.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            String u = item.stringValue();
            Sequence doc = DocumentRuntime.doc(ctrl, u, null);
            if (doc != null && !doc.isEmpty()) {
                docs.add(doc.head());
            }
        }
        return Sequence.of(docs.toArray(new Item[0]));
    }

    public static Sequence uriCollection() {
        return uriCollection(StringValue.of(""));
    }

    public static Sequence uriCollection(Sequence uriSeq) {
        Controller ctrl = Controller.current();
        String uri = (uriSeq != null && !uriSeq.isEmpty()) ? uriSeq.head().stringValue() : "";
        List<String> list = ctrl != null ? ctrl.getCollectionUris(uri) : null;
        if (list != null) {
            List<Item> res = new ArrayList<>(list.size());
            for (String u : list) {
                res.add(AnyUriValue.of(u));
            }
            return Sequence.of(res.toArray(new Item[0]));
        }
        if (uri.contains("?select=")) {
            int qIdx = uri.indexOf("?select=");
            String basePart = uri.substring(0, qIdx);
            String selectPart = uri.substring(qIdx + 8);
            int ampIdx = selectPart.indexOf("&");
            if (ampIdx >= 0) {
                selectPart = selectPart.substring(0, ampIdx);
            }
            try {
                Path dirPath;
                if (basePart.isEmpty() || ".".equals(basePart)) {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr)).getParent();
                    } else {
                        dirPath = Paths.get(".");
                    }
                } else if (basePart.startsWith("file:")) {
                    dirPath = Paths.get(new URI(basePart));
                } else {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr).resolve(basePart));
                    } else {
                        dirPath = Paths.get(basePart);
                    }
                }
                if (Files.isDirectory(dirPath)) {
                    List<Item> res = new ArrayList<>();
                    PathMatcher matcher = dirPath.getFileSystem().getPathMatcher("glob:" + selectPart);
                    try (var stream = Files.list(dirPath)) {
                        List<Path> matching = stream.filter(p -> matcher.matches(p.getFileName())).sorted().toList();
                        for (Path p : matching) {
                            res.add(AnyUriValue.of(p.toUri().toString()));
                        }
                    }
                    return Sequence.of(res.toArray(new Item[0]));
                }
            } catch (Exception ignored) {}
        }
        return Sequence.empty();
    }

    public static Sequence transform(Sequence optionsSeq) {
        if (optionsSeq == null || optionsSeq.isEmpty()) {
            throw new XsltTypeError("XPTY0004", "Options parameter for fn:transform cannot be empty");
        }
        Item opt = optionsSeq.head();
        Controller ctrl = Controller.current();
        Controller.TransformBridge bridge = Controller.getDefaultTransformBridge();
        if (bridge == null) {
            throw new XsltDynamicError("FOXT0001", "Transform bridge not configured");
        }
        return bridge.transform(ctrl, opt);
    }
}

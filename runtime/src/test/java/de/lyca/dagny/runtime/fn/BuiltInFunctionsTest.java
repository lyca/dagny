// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.RangeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuiltInFunctionsTest {

    @Test
    void testStringFunctions() {
        // concat
        Sequence resConcat = BuiltInFunctions.concat(
                new Sequence[]{StringValue.of("Dag"), StringValue.of("ný"), StringValue.of(" 3.1")}
        );
        assertThat(resConcat).isEqualTo(StringValue.of("Dagný 3.1"));

        // substring (1-based index)
        Sequence resSub = BuiltInFunctions.substring(
                StringValue.of("hello world"), IntegerValue.of(2), IntegerValue.of(4)
        );
        assertThat(resSub).isEqualTo(StringValue.of("ello"));

        // string-length
        assertThat(BuiltInFunctions.stringLength(StringValue.of("test"))).isEqualTo(IntegerValue.of(4));
        assertThat(BuiltInFunctions.stringLength(Sequence.empty())).isEqualTo(IntegerValue.of(0));

        // normalize-space
        assertThat(BuiltInFunctions.normalizeSpace(StringValue.of("  hello \t  world \n ")))
                .isEqualTo(StringValue.of("hello world"));

        // contains, starts-with, ends-with
        assertThat(BuiltInFunctions.contains(StringValue.of("banana"), StringValue.of("nan"))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.contains(StringValue.of("banana"), StringValue.of("apple"))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.startsWith(StringValue.of("banana"), StringValue.of("ba"))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.endsWith(StringValue.of("banana"), StringValue.of("na"))).isEqualTo(BooleanValue.TRUE);

        // upper-case, lower-case
        assertThat(BuiltInFunctions.upperCase(StringValue.of("xml"))).isEqualTo(StringValue.of("XML"));
        assertThat(BuiltInFunctions.lowerCase(StringValue.of("XML"))).isEqualTo(StringValue.of("xml"));
    }

    @Test
    void testBooleanFunctions() {
        assertThat(BuiltInFunctions.not(BooleanValue.TRUE)).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.not(BooleanValue.FALSE)).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.not(Sequence.empty())).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.not(IntegerValue.of(0))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.not(IntegerValue.of(1))).isEqualTo(BooleanValue.FALSE);

        assertThat(BuiltInFunctions.booleanFn(StringValue.of("non-empty"))).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.booleanFn(StringValue.of(""))).isEqualTo(BooleanValue.FALSE);

        assertThat(BuiltInFunctions.trueFn()).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.falseFn()).isEqualTo(BooleanValue.FALSE);
    }

    @Test
    void testSequenceFunctions() {
        Sequence seq = Sequence.of(IntegerValue.of(1), IntegerValue.of(2), IntegerValue.of(3));

        assertThat(BuiltInFunctions.count(seq)).isEqualTo(IntegerValue.of(3));
        assertThat(BuiltInFunctions.count(Sequence.empty())).isEqualTo(IntegerValue.of(0));

        assertThat(BuiltInFunctions.empty(Sequence.empty())).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.empty(seq)).isEqualTo(BooleanValue.FALSE);

        assertThat(BuiltInFunctions.exists(seq)).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.exists(Sequence.empty())).isEqualTo(BooleanValue.FALSE);

        assertThat(BuiltInFunctions.head(seq)).isEqualTo(IntegerValue.of(1));
        assertThat(BuiltInFunctions.head(Sequence.empty())).isEqualTo(Sequence.empty());

        Sequence tail = BuiltInFunctions.tail(seq);
        assertThat(tail.size()).isEqualTo(2);
        assertThat(tail.itemAt(0)).isEqualTo(IntegerValue.of(2));
        assertThat(tail.itemAt(1)).isEqualTo(IntegerValue.of(3));
    }

    @Test
    void testNumericFunctions() {
        assertThat(BuiltInFunctions.abs(IntegerValue.of(-42))).isEqualTo(IntegerValue.of(42));
        assertThat(BuiltInFunctions.abs(DoubleValue.of(-3.14))).isEqualTo(DoubleValue.of(3.14));

        assertThat(BuiltInFunctions.round(DoubleValue.of(2.5))).isEqualTo(DoubleValue.of(3.0));
        assertThat(BuiltInFunctions.round(DoubleValue.of(2.4))).isEqualTo(DoubleValue.of(2.0));

        assertThat(BuiltInFunctions.floor(DoubleValue.of(2.9))).isEqualTo(DoubleValue.of(2.0));
        assertThat(BuiltInFunctions.ceiling(DoubleValue.of(2.1))).isEqualTo(DoubleValue.of(3.0));
    }

    @Test
    void testNewXPath31Functions() {
        // contains-token
        assertThat(BuiltInFunctions.containsToken(StringValue.of("red green blue"), StringValue.of("green"), null))
                .isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.containsToken(StringValue.of("red green blue"), StringValue.of("yellow"), null))
                .isEqualTo(BooleanValue.FALSE);

        // remove and insert-before
        Sequence seq = Sequence.of(StringValue.of("a"), StringValue.of("b"), StringValue.of("c"));
        Sequence rem = BuiltInFunctions.remove(seq, IntegerValue.of(2));
        assertThat(rem.size()).isEqualTo(2);
        assertThat(rem.itemAt(0).stringValue()).isEqualTo("a");
        assertThat(rem.itemAt(1).stringValue()).isEqualTo("c");

        Sequence ins = BuiltInFunctions.insertBefore(rem, IntegerValue.of(2), StringValue.of("inserted"));
        assertThat(ins.size()).isEqualTo(3);
        assertThat(ins.itemAt(0).stringValue()).isEqualTo("a");
        assertThat(ins.itemAt(1).stringValue()).isEqualTo("inserted");
        assertThat(ins.itemAt(2).stringValue()).isEqualTo("c");

        // resolve-uri
        Sequence resolved = BuiltInFunctions.resolveUri(StringValue.of("child.xml"), StringValue.of("http://example.com/dir/parent.xml"));
        assertThat(resolved.head().stringValue()).isEqualTo("http://example.com/dir/child.xml");

        // environment variables
        assertThat(BuiltInFunctions.availableEnvironmentVariables()).isNotNull();

        // random number generator
        Sequence rng = BuiltInFunctions.randomNumberGenerator(IntegerValue.of(42));
        assertThat(rng).isInstanceOf(MapItem.class);
        MapItem rngMap = (MapItem) rng;
        assertThat(rngMap.contains(StringValue.of("number"))).isTrue();
        assertThat(rngMap.contains(StringValue.of("next"))).isTrue();
        assertThat(rngMap.contains(StringValue.of("permute"))).isTrue();
    }

    @Test
    void testYearFromDate() {
        Sequence res = BuiltInFunctions.yearFromDate(DateValue.of("2026-09-24"));
        assertThat(res).isEqualTo(IntegerValue.of(2026));
        assertThat(BuiltInFunctions.yearFromDate(Sequence.empty())).isEqualTo(Sequence.empty());
    }

    @Test
    void testParseXml() {
        Sequence res = BuiltInFunctions.parseXml(StringValue.of("<root attr=\"test\">hello</root>"));
        assertThat(res.head()).isInstanceOf(NodeItem.class);
        assertThat(BuiltInFunctions.parseXml(Sequence.empty())).isEqualTo(Sequence.empty());
    }

    @Test
    void testTrace() {
        Sequence val = IntegerValue.of(123);
        Sequence res = BuiltInFunctions.trace(val, StringValue.of("myLabel"));
        assertThat(res).isEqualTo(val);
    }

    @Test
    void testFormatNumberConformance() {
        // Non-zero decimal digits in picture and negative zero
        assertThat(BuiltInFunctions.formatNumber(DoubleValue.of(12.34), StringValue.of("99.999"), null).head().stringValue())
                .isEqualTo("12.340");
        assertThat(BuiltInFunctions.formatNumber(DoubleValue.of(-0.0), StringValue.of("0"), null).head().stringValue())
                .isEqualTo("-0");

        // Bug #29164 & exponential formatting
        assertThat(BuiltInFunctions.formatNumber(DecimalValue.of("0"), StringValue.of("#.#"), null).head().stringValue())
                .isEqualTo(".0");
        assertThat(BuiltInFunctions.formatNumber(DecimalValue.of("0.2"), StringValue.of(".#e0"), null).head().stringValue())
                .isEqualTo(".2e0");
        assertThat(BuiltInFunctions.formatNumber(DecimalValue.of("0.2"), StringValue.of("#e0"), null).head().stringValue())
                .isEqualTo("0.2e0");
        assertThat(BuiltInFunctions.formatNumber(DecimalValue.of("0.99999999"), StringValue.of("#.#e0"), null).head().stringValue())
                .isEqualTo("1e0");

        // Fractional grouping
        assertThat(BuiltInFunctions.formatNumber(DecimalValue.of("12345.6789012345"), StringValue.of("#.#,##,#"), null).head().stringValue())
                .isEqualTo("12345.6,78,9");

        // IEEE overflow with percent
        assertThat(BuiltInFunctions.formatNumber(DoubleValue.of(1e308), StringValue.of("0%"), null).head().stringValue())
                .isEqualTo("Infinity%");

        // Picture validation even for empty sequence & NaN; invalid input types
        assertThatThrownBy(() -> BuiltInFunctions.formatNumber(Sequence.empty(), StringValue.of("#,"), null))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FODF1310");
        assertThatThrownBy(() -> BuiltInFunctions.formatNumber(DoubleValue.NaN, StringValue.of("#.#e0%"), null))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FODF1310");
        assertThatThrownBy(() -> BuiltInFunctions.formatNumber(StringValue.of("abc"), StringValue.of("000"), null))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.formatNumber(DecimalValue.of("1.5"), DecimalValue.of("1.5"), null))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void testMinMaxConformance() {
        // Numeric and anyURI promotion
        Sequence mixedNum = BuiltInFunctions.max(Sequence.of(IntegerValue.of(5), DecimalValue.of("2.5"), DoubleValue.of(1.0)));
        assertThat(mixedNum.head()).isInstanceOf(DoubleValue.class);
        assertThat(((DoubleValue) mixedNum.head()).value()).isEqualTo(5.0);

        Sequence mixedUri = BuiltInFunctions.min(Sequence.of(AnyUriValue.of("b"), StringValue.of("a")));
        assertThat(mixedUri.head()).isInstanceOf(StringValue.class);
        assertThat(mixedUri.head().stringValue()).isEqualTo("a");

        // Float NaN vs Double NaN and UntypedAtomic cast
        assertThat(BuiltInFunctions.max(Sequence.of(FloatValue.NaN, IntegerValue.of(1))).head()).isEqualTo(FloatValue.NaN);
        assertThat(BuiltInFunctions.min(Sequence.of(UntypedAtomic.of("2.5"), IntegerValue.of(10))).head())
                .isEqualTo(DoubleValue.of(2.5));

        // FORG0006 for mixed families, NaN + non-numeric, and unordered singletons
        assertThatThrownBy(() -> BuiltInFunctions.max(Sequence.of(StringValue.of("100"), IntegerValue.of(2))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0006");
        assertThatThrownBy(() -> BuiltInFunctions.min(Sequence.of(DoubleValue.NaN, StringValue.of("a"))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0006");
        assertThatThrownBy(() -> BuiltInFunctions.max(Sequence.of(DurationValue.parse("P1D", AtomicType.DURATION))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0006");
        assertThatThrownBy(() -> BuiltInFunctions.min(Sequence.of(QNameValue.of("foo"))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0006");
    }

    @Test
    void testDeepEqualMapsArraysAndFunctions() {
        ArrayItem a1 = ArrayItem.of(IntegerValue.of(1), Sequence.of(StringValue.of("x"), StringValue.of("y")));
        ArrayItem a2 = ArrayItem.of(DecimalValue.of("1.0"), Sequence.of(StringValue.of("x"), StringValue.of("y")));
        assertThat(BuiltInFunctions.deepEqual(a1, a2)).isEqualTo(BooleanValue.TRUE);
        assertThat(BuiltInFunctions.deepEqual(a1, IntegerValue.of(1))).isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.deepEqual(a1, MapItem.EMPTY)).isEqualTo(BooleanValue.FALSE);

        MapItem m1 = MapItem.of(Map.of(StringValue.of("a"), Sequence.empty()));
        MapItem m2 = MapItem.of(Map.of(StringValue.of("b"), Sequence.empty()));
        assertThat(BuiltInFunctions.deepEqual(m1, m2)).isEqualTo(BooleanValue.FALSE);

        FunctionItem fn = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return Sequence.empty(); }
            @Override public int arity() { return 0; }
        };
        assertThatThrownBy(() -> BuiltInFunctions.deepEqual(fn, fn))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("FOTY0015");
        assertThatThrownBy(() -> BuiltInFunctions.deepEqual(ArrayItem.of(fn), ArrayItem.of(IntegerValue.of(1))))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("FOTY0015");
        assertThatThrownBy(() -> BuiltInFunctions.deepEqual(MapItem.of(StringValue.of("k"), fn), MapItem.EMPTY))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("FOTY0015");
    }

    @Test
    void testRoundAndRoundHalfToEvenConformance() {
        // Negative zero preservation for float and double
        Item rNegDouble = BuiltInFunctions.round(DoubleValue.of(-0.25)).head();
        assertThat(rNegDouble).isInstanceOf(DoubleValue.class);
        assertThat(Double.doubleToRawLongBits(((DoubleValue) rNegDouble).value()))
                .isEqualTo(Double.doubleToRawLongBits(-0.0));

        Item rNegFloat = BuiltInFunctions.round(FloatValue.of(-0.25f), IntegerValue.ZERO).head();
        assertThat(rNegFloat).isInstanceOf(FloatValue.class);
        assertThat(Float.floatToRawIntBits(((FloatValue) rNegFloat).value()))
                .isEqualTo(Float.floatToRawIntBits(-0.0f));

        Item rteNegFloat = BuiltInFunctions.roundHalfToEven(FloatValue.of(-0.25f), IntegerValue.ZERO).head();
        assertThat(rteNegFloat).isInstanceOf(FloatValue.class);
        assertThat(Float.floatToRawIntBits(((FloatValue) rteNegFloat).value()))
                .isEqualTo(Float.floatToRawIntBits(-0.0f));

        // Half towards positive infinity vs half-to-even
        assertThat(BuiltInFunctions.round(DoubleValue.of(-1.5))).isEqualTo(DoubleValue.of(-1.0));
        assertThat(BuiltInFunctions.roundHalfToEven(IntegerValue.of(1250), IntegerValue.of(-2)))
                .isEqualTo(IntegerValue.of(1200));
        assertThat(BuiltInFunctions.roundHalfToEven(IntegerValue.of(1350), IntegerValue.of(-2)))
                .isEqualTo(IntegerValue.of(1400));

        // Extreme precision beyond 32-bit int bounds
        IntegerValue bigPrec = IntegerValue.of(4294967296L);
        assertThat(BuiltInFunctions.roundHalfToEven(DoubleValue.of(1.5), bigPrec)).isEqualTo(DoubleValue.of(1.5));
        assertThat(BuiltInFunctions.roundHalfToEven(IntegerValue.of(12345), IntegerValue.of(-4294967296L)))
                .isEqualTo(IntegerValue.ZERO);

        // Type errors for non-numeric arg or non-integer precision
        assertThatThrownBy(() -> BuiltInFunctions.roundHalfToEven(StringValue.of("a string"), null))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.roundHalfToEven(DoubleValue.of(1.5), StringValue.of("two")))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void testStrictArgumentChecksBinaryMinMaxAndSortKey() {
        Sequence hexSeq = Sequence.of(BinaryValue.parseHex("01FF"), BinaryValue.parseHex("010A"), BinaryValue.parseHex("0200"));
        assertThat(BuiltInFunctions.min(hexSeq).head().stringValue()).isEqualTo("010A");
        assertThat(BuiltInFunctions.max(hexSeq).head().stringValue()).isEqualTo("0200");
        Sequence b64Seq = Sequence.of(BinaryValue.parseBase64("AQID"), BinaryValue.parseBase64("AQ=="));
        assertThat(BuiltInFunctions.min(b64Seq).head()).isEqualTo(BinaryValue.parseBase64("AQ=="));
        assertThatThrownBy(() -> BuiltInFunctions.min(Sequence.of(BinaryValue.parseHex("01"), BinaryValue.parseBase64("AQ=="))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0006");

        DurationValue bareDur = DurationValue.parse("P1D", AtomicType.DURATION);
        assertThatThrownBy(() -> BuiltInFunctions.avg(bareDur)).isInstanceOf(XsltTypeError.class).hasMessageContaining("FORG0006");
        assertThatThrownBy(() -> BuiltInFunctions.sum(bareDur)).isInstanceOf(XsltTypeError.class).hasMessageContaining("FORG0006");
        assertThat(BuiltInFunctions.sum(Sequence.empty(), bareDur)).isEqualTo(bareDur);

        FunctionItem negKey = new FunctionItem() {
            @Override public Sequence invoke(List<Sequence> args) { return IntegerValue.of(-((IntegerItem) args.get(0).head()).asLong()); }
            @Override public int arity() { return 1; }
        };
        Sequence sorted = BuiltInFunctions.sort(Sequence.of(IntegerValue.of(1), IntegerValue.of(3), IntegerValue.of(2)), negKey);
        assertThat(sorted.itemAt(0)).isEqualTo(IntegerValue.of(3));
        assertThat(sorted.itemAt(2)).isEqualTo(IntegerValue.of(1));

        assertThatThrownBy(() -> BuiltInFunctions.encodeForUri(IntegerValue.of(1))).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.codepointEqual(Sequence.empty(), IntegerValue.of(1))).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.insertBefore(Sequence.empty(), StringValue.of("x"), Sequence.empty())).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.insertBefore(Sequence.empty(), UntypedAtomic.of("x"), Sequence.empty())).isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> BuiltInFunctions.normalizeUnicode(StringValue.of("abc"), Sequence.empty())).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.stringJoin(StringValue.of("a"), Sequence.empty())).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.concat(negKey, StringValue.of("a"))).isInstanceOf(XsltTypeError.class).hasMessageContaining("FOTY0013");
        assertThatThrownBy(() -> BuiltInFunctions.concat(Sequence.of(StringValue.of("a"), StringValue.of("b")), StringValue.of("c")))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.forEach(Sequence.empty(), IntegerValue.of(1))).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.filter(IntegerValue.of(1), negKey)).isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper.fnLang2(StringValue.of("en"), Sequence.empty()))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.hasChildren(Sequence.of(IntegerValue.of(1), IntegerValue.of(2))))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> de.lyca.dagny.runtime.transform.TransformExpressionHelper.unary(StringValue.of("abc"), true, false))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void testCollationDistinctValuesTemporalRangeCountNumberAndCodepoints() {
        // UCA secondary strength case-insensitive collation & compare strictness
        assertThat(BuiltInFunctions.compare(StringValue.of("abc"), StringValue.of("ABC"),
                StringValue.of(CollationRegistry.UCA_BASE_URI + "?strength=secondary"))).isEqualTo(IntegerValue.ZERO);
        assertThatThrownBy(() -> BuiltInFunctions.compare(IntegerValue.of(123), IntegerValue.of(456)))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.compare(IntegerValue.of(123), Sequence.empty()))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");

        // fractional minute timezone adjustment -> FODT0003
        assertThatThrownBy(() -> BuiltInFunctions.adjustDateTimeToTimezone(
                DateTimeValue.of("2002-03-07T10:00:00-05:00"),
                DurationValue.parse("PT1H0.4S", AtomicType.DAY_TIME_DURATION)))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FODT0003");

        // contains-token strictly XML whitespace (not \f)
        assertThat(BuiltInFunctions.containsToken(StringValue.of("a\fb"), StringValue.of("a"), null))
                .isEqualTo(BooleanValue.FALSE);
        assertThat(BuiltInFunctions.containsToken(StringValue.of("a\tb\nc"), StringValue.of("b"), null))
                .isEqualTo(BooleanValue.TRUE);

        // distinct-values on temporals, NaN, -0.0, QNames
        Sequence dv = BuiltInFunctions.distinctValues(Sequence.of(
                DateTimeValue.of("2020-01-01T12:00:00Z"),
                DateTimeValue.of("2020-01-01T13:00:00+01:00"),
                DoubleValue.of(Double.NaN),
                FloatValue.of(Float.NaN),
                DoubleValue.of(-0.0),
                IntegerValue.ZERO,
                QNameValue.of("p1", "http://example.com", "a"),
                QNameValue.of("p2", "http://example.com", "a")
        ));
        assertThat(dv.size()).isEqualTo(4);

        // namespace-uri returns xs:anyURI
        assertThat(BuiltInFunctions.namespaceUri(Sequence.empty())).isInstanceOf(AnyUriValue.class);
        assertThat(BuiltInFunctions.namespaceUriFromQName(QNameValue.of("p", "http://example.com", "n")))
                .isEqualTo(AnyUriValue.of("http://example.com"));

        // large RangeSequence count
        Sequence bigRange = RangeSequence.of(1L, 3_000_000_000L);
        assertThat(BuiltInFunctions.count(bigRange)).isEqualTo(IntegerValue.of(3_000_000_000L));

        // fn:number rejects non-string/non-numeric/non-boolean atomic types as NaN
        assertThat(((DoubleValue) BuiltInFunctions.number(AnyUriValue.of("123")).head()).value()).isNaN();
        assertThat(((DoubleValue) BuiltInFunctions.number(GregorianValue.parse("2000", AtomicType.G_YEAR)).head()).value()).isNaN();
        assertThat(((DoubleValue) BuiltInFunctions.number(Sequence.empty()).head()).value()).isNaN();

        // codepoints-to-string type & BigInteger range checks
        assertThatThrownBy(() -> BuiltInFunctions.codepointsToString(StringValue.of("65")))
                .isInstanceOf(XsltTypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> BuiltInFunctions.codepointsToString(BigIntegerValue.of(new java.math.BigInteger("99999999999999999999"))))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FOCH0001");
    }
}

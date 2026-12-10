// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DateTimeValue;
import de.lyca.dagny.runtime.xdm.DateValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.DurationValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.GregorianValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class DistinctValuesTest {

    @Test
    void testMixedNumericBoundariesZeroAndNaN() {
        // 0.1 decimal vs 0.1f float in both orders
        DecimalValue dec01 = DecimalValue.of("0.1");
        FloatValue flt01 = FloatValue.of(0.1f);
        Sequence decFirst = BuiltInFunctions.distinctValues(Sequence.of(dec01, flt01));
        assertThat(decFirst.size()).isEqualTo(1);
        assertThat(decFirst.head()).isSameAs(dec01);

        Sequence fltFirst = BuiltInFunctions.distinctValues(Sequence.of(flt01, dec01));
        assertThat(fltFirst.size()).isEqualTo(1);
        assertThat(fltFirst.head()).isSameAs(flt01);

        // 0.1e0 double vs 0.1f float are NOT equal (double promotion preserves precision difference)
        DoubleValue dbl01 = DoubleValue.of(0.1);
        Sequence dblAndFlt = BuiltInFunctions.distinctValues(Sequence.of(dbl01, flt01));
        assertThat(dblAndFlt.size()).isEqualTo(2);

        // 16777217 (2^24 + 1) rounds to 16777216.0f in xs:float, but differs from 16777216.0e0 in xs:double
        IntegerValue int24Plus1 = IntegerValue.of(16777217L);
        FloatValue flt24 = FloatValue.of(16777216.0f);
        DoubleValue dbl24 = DoubleValue.of(16777216.0);
        Sequence intFlt = BuiltInFunctions.distinctValues(Sequence.of(int24Plus1, flt24));
        assertThat(intFlt.size()).isEqualTo(1);
        assertThat(intFlt.head()).isSameAs(int24Plus1);

        Sequence fltInt = BuiltInFunctions.distinctValues(Sequence.of(flt24, int24Plus1));
        assertThat(fltInt.size()).isEqualTo(1);
        assertThat(fltInt.head()).isSameAs(flt24);

        Sequence intDbl = BuiltInFunctions.distinctValues(Sequence.of(int24Plus1, dbl24));
        assertThat(intDbl.size()).isEqualTo(2);

        // Double-rounding trap: 16777217.0000000000000001 rounds directly to 16777218.0f
        DecimalValue aboveMidpoint = DecimalValue.of("16777217.0000000000000001");
        FloatValue flt24Plus2 = FloatValue.of(16777218.0f);
        Sequence trap = BuiltInFunctions.distinctValues(Sequence.of(flt24, aboveMidpoint, flt24Plus2));
        assertThat(trap.size()).isEqualTo(2);
        assertThat(trap.itemAt(0)).isSameAs(flt24);
        assertThat(trap.itemAt(1)).isSameAs(aboveMidpoint);

        // 9007199254740993 (2^53 + 1) vs 9007199254740992.0e0 (2^53)
        IntegerValue int53Plus1 = IntegerValue.of(9007199254740993L);
        IntegerValue int53 = IntegerValue.of(9007199254740992L);
        DoubleValue dbl53 = DoubleValue.of(9007199254740992.0e0);
        assertThat(BuiltInFunctions.distinctValues(Sequence.of(int53Plus1, dbl53)).size()).isEqualTo(1);
        assertThat(BuiltInFunctions.distinctValues(Sequence.of(dbl53, int53Plus1)).size()).isEqualTo(1);
        assertThat(BuiltInFunctions.distinctValues(Sequence.of(int53, int53Plus1)).size()).isEqualTo(2);

        // -0.0 vs +0.0 across all numeric types
        Sequence zeros = BuiltInFunctions.distinctValues(Sequence.of(
                DoubleValue.of(-0.0), FloatValue.of(-0.0f), IntegerValue.ZERO, DecimalValue.ZERO, DoubleValue.ZERO
        ));
        assertThat(zeros.size()).isEqualTo(1);

        // NaN across float & double collapses to one NaN (first retained)
        Sequence nans = BuiltInFunctions.distinctValues(Sequence.of(FloatValue.NaN, DoubleValue.NaN, IntegerValue.ONE));
        assertThat(nans.size()).isEqualTo(2);
        assertThat(nans.itemAt(0)).isSameAs(FloatValue.NaN);

        // Huge BigInteger values overflowing double precision
        BigInteger huge = BigInteger.TEN.pow(400);
        Sequence bigInts = BuiltInFunctions.distinctValues(Sequence.of(
                BigIntegerValue.of(huge),
                BigIntegerValue.of(huge.add(BigInteger.ONE)),
                BigIntegerValue.of(huge)
        ));
        assertThat(bigInts.size()).isEqualTo(2);
    }

    @Test
    void testStringTypesAndCollations() {
        AnyUriValue uri = AnyUriValue.of("Abc");
        StringValue str = StringValue.of("abc");
        UntypedAtomic untyped = UntypedAtomic.of("ABC");
        DoeStringValue doe = DoeStringValue.of("abc");

        Sequence codepointRes = BuiltInFunctions.distinctValues(Sequence.of(uri, str, untyped, doe));
        assertThat(codepointRes.size()).isEqualTo(3);

        Sequence ciRes = BuiltInFunctions.distinctValues(
                Sequence.of(uri, str, untyped, doe),
                StringValue.of(HtmlAsciiCaseInsensitiveCollation.URI));
        assertThat(ciRes.size()).isEqualTo(1);
        assertThat(ciRes.head()).isSameAs(uri);

        Sequence ucaPrimaryRes = BuiltInFunctions.distinctValues(
                Sequence.of(AnyUriValue.of("Cafe"), StringValue.of("café"), UntypedAtomic.of("CAFÉ")),
                StringValue.of(CollationRegistry.UCA_BASE_URI + "?strength=primary"));
        assertThat(ucaPrimaryRes.size()).isEqualTo(1);

        Sequence ucaSecondaryRes = BuiltInFunctions.distinctValues(
                Sequence.of(StringValue.of("Cafe"), StringValue.of("café"), StringValue.of("CAFE")),
                StringValue.of(CollationRegistry.UCA_BASE_URI + "?strength=secondary"));
        assertThat(ucaSecondaryRes.size()).isEqualTo(2);
    }

    @Test
    void testGregorianTemporalDurationBinaryQNameAndIncompatibleTypes() {
        Controller utcController = new Controller();
        utcController.setDynamicContext(DynamicContext.of(OffsetDateTime.now(ZoneOffset.UTC), ZoneOffset.UTC, null));
        utcController.run(() -> {
            Sequence res = BuiltInFunctions.distinctValues(Sequence.of(
                    GregorianValue.parse("2025", AtomicType.G_YEAR),
                    GregorianValue.parse("2025Z", AtomicType.G_YEAR),
                    GregorianValue.parse("--03-01-12:00", AtomicType.G_MONTH_DAY),
                    GregorianValue.parse("--03-02+12:00", AtomicType.G_MONTH_DAY),
                    DateTimeValue.of("2025-01-01T00:00:00Z"),
                    DateTimeValue.of("2025-01-01T01:00:00+01:00"),
                    DateValue.of("2025-05-01Z"),
                    DateValue.of("2025-05-01+00:00"),
                    TimeValue.of("18:15:00-05:00"),
                    TimeValue.of("23:15:00Z"),
                    DurationValue.parse("P1Y", AtomicType.DURATION),
                    DurationValue.parse("P12M", AtomicType.YEAR_MONTH_DURATION),
                    DurationValue.parse("PT1H", AtomicType.DAY_TIME_DURATION),
                    DurationValue.parse("PT3600S", AtomicType.DURATION),
                    BinaryValue.parseHex("0FB7"),
                    BinaryValue.parseHex("0fb7"),
                    BinaryValue.parseBase64("D7c="),
                    BinaryValue.ofBase64(new byte[]{0x0F, (byte) 0xB7}),
                    QNameValue.of("p1", "urn:ns", "local"),
                    QNameValue.of("p2", "urn:ns", "local"),
                    BooleanValue.TRUE,
                    IntegerValue.ONE,
                    StringValue.of("1"),
                    UntypedAtomic.of("1")
            ));
            // Groups: gYear, gMonthDay, dateTime, date, time, P1Y, PT1H, hexBinary, base64Binary, QName, true, 1, "1"
            assertThat(res.size()).isEqualTo(13);
        });
    }

    @Test
    void testScale50kDecimalsDoublesAndLargeIntegersUnderOneSecond() {
        final int count = 50_000;
        Item[] decimals = new Item[count];
        Item[] doubles = new Item[count];
        Item[] bigInts = new Item[count];
        for (int i = 0; i < count; i++) {
            decimals[i] = DecimalValue.of(BigDecimal.valueOf(101L + i, 2));
            doubles[i] = DoubleValue.of(1.5 + i);
            bigInts[i] = IntegerValue.of(10_000_000_000L + i);
        }
        Sequence decSeq = Sequence.of(decimals);
        Sequence dblSeq = Sequence.of(doubles);
        Sequence intSeq = Sequence.of(bigInts);

        // Warm-up
        BuiltInFunctions.distinctValues(Sequence.of(DecimalValue.of("1.01"), DoubleValue.of(1.5), IntegerValue.of(10_000_000_001L)));

        long t0 = System.nanoTime();
        Sequence decOut = BuiltInFunctions.distinctValues(decSeq);
        long decMs = (System.nanoTime() - t0) / 1_000_000L;
        assertThat(decOut.size()).isEqualTo(count);
        assertThat(decMs).isLessThan(1_000L);

        long t1 = System.nanoTime();
        Sequence dblOut = BuiltInFunctions.distinctValues(dblSeq);
        long dblMs = (System.nanoTime() - t1) / 1_000_000L;
        assertThat(dblOut.size()).isEqualTo(count);
        assertThat(dblMs).isLessThan(1_000L);

        long t2 = System.nanoTime();
        Sequence intOut = BuiltInFunctions.distinctValues(intSeq);
        long intMs = (System.nanoTime() - t2) / 1_000_000L;
        assertThat(intOut.size()).isEqualTo(count);
        assertThat(intMs).isLessThan(1_000L);
    }
}

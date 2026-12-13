// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

public class MapItemTest {

    @Test
    void persistentHamtImmutability() {
        MapItem m0 = MapItem.EMPTY;
        assertThat(m0.isEmptyMap()).isTrue();
        assertThat(m0.mapSize()).isEqualTo(0);

        MapItem m1 = m0.put(StringValue.of("a"), IntegerValue.of(1));
        assertThat(m0.isEmptyMap()).isTrue();
        assertThat(m0.mapSize()).isEqualTo(0);
        assertThat(m1.mapSize()).isEqualTo(1);
        assertThat(m1.get(StringValue.of("a")).head()).isEqualTo(IntegerValue.of(1));

        MapItem m2 = m1.put(StringValue.of("b"), IntegerValue.of(2));
        assertThat(m1.mapSize()).isEqualTo(1);
        assertThat(m2.mapSize()).isEqualTo(2);

        MapItem m3 = m2.remove(StringValue.of("a"));
        assertThat(m2.mapSize()).isEqualTo(2);
        assertThat(m3.mapSize()).isEqualTo(1);
        assertThat(m3.contains(StringValue.of("a"))).isFalse();
        assertThat(m3.contains(StringValue.of("b"))).isTrue();
    }

    @Test
    void hamtLargeKeySet() {
        MapItem m = MapItem.EMPTY;
        for (int i = 0; i < 100; i++) {
            m = m.put(IntegerValue.of(i), StringValue.of("val-" + i));
        }
        assertThat(m.mapSize()).isEqualTo(100);

        for (int i = 0; i < 100; i++) {
            assertThat(m.get(IntegerValue.of(i)).head().stringValue()).isEqualTo("val-" + i);
        }

        for (int i = 0; i < 50; i++) {
            m = m.remove(IntegerValue.of(i));
        }
        assertThat(m.mapSize()).isEqualTo(50);
        for (int i = 0; i < 50; i++) {
            assertThat(m.contains(IntegerValue.of(i))).isFalse();
        }
        for (int i = 50; i < 100; i++) {
            assertThat(m.contains(IntegerValue.of(i))).isTrue();
        }
    }

    @Test
    void builderTransientConstruction() {
        MapItem.Builder b = MapItem.builder();
        b.put(StringValue.of("k1"), IntegerValue.of(10));
        b.put(StringValue.of("k2"), IntegerValue.of(20));
        assertThat(b.containsKey(StringValue.of("k1"))).isTrue();
        assertThat(b.size()).isEqualTo(2);

        MapItem map = b.build();
        assertThat(map.mapSize()).isEqualTo(2);
        assertThat(map.get(StringValue.of("k1")).head()).isEqualTo(IntegerValue.of(10));
        assertThat(map.get(StringValue.of("k2")).head()).isEqualTo(IntegerValue.of(20));
    }

    @Test
    void sameKeyNumericEquivalenceAndHashAlignment() {
        // NaN eq NaN
        DoubleValue nanDouble = DoubleValue.of(Double.NaN);
        FloatValue nanFloat = FloatValue.of(Float.NaN);
        MapItem.ItemKey kNanD = new MapItem.ItemKey(nanDouble);
        MapItem.ItemKey kNanF = new MapItem.ItemKey(nanFloat);
        assertThat(kNanD).isEqualTo(kNanF);
        assertThat(kNanD.hashCode()).isEqualTo(kNanF.hashCode());

        // +0.0 eq -0.0 eq 0
        DoubleValue posZero = DoubleValue.of(0.0);
        DoubleValue negZero = DoubleValue.of(-0.0);
        FloatValue negZeroF = FloatValue.of(-0.0f);
        IntegerValue intZero = IntegerValue.of(0);
        DecimalValue decZero = DecimalValue.of("0.0");
        MapItem.ItemKey kPz = new MapItem.ItemKey(posZero);
        MapItem.ItemKey kNz = new MapItem.ItemKey(negZero);
        MapItem.ItemKey kNzf = new MapItem.ItemKey(negZeroF);
        MapItem.ItemKey kIz = new MapItem.ItemKey(intZero);
        MapItem.ItemKey kDz = new MapItem.ItemKey(decZero);
        assertThat(kPz).isEqualTo(kNz).isEqualTo(kNzf).isEqualTo(kIz).isEqualTo(kDz);
        assertThat(kPz.hashCode()).isEqualTo(kNz.hashCode()).isEqualTo(kNzf.hashCode())
                .isEqualTo(kIz.hashCode()).isEqualTo(kDz.hashCode());

        // 3 eq 3.0 (decimal) eq 3.0e0 (double) eq 3.0f (float)
        IntegerValue i3 = IntegerValue.of(3);
        DecimalValue d3 = DecimalValue.of("3.0");
        DoubleValue dbl3 = DoubleValue.of(3.0);
        FloatValue flt3 = FloatValue.of(3.0f);
        MapItem.ItemKey ki3 = new MapItem.ItemKey(i3);
        MapItem.ItemKey kd3 = new MapItem.ItemKey(d3);
        MapItem.ItemKey kdbl3 = new MapItem.ItemKey(dbl3);
        MapItem.ItemKey kflt3 = new MapItem.ItemKey(flt3);
        assertThat(ki3).isEqualTo(kd3).isEqualTo(kdbl3).isEqualTo(kflt3);
        assertThat(ki3.hashCode()).isEqualTo(kd3.hashCode()).isEqualTo(kdbl3.hashCode()).isEqualTo(kflt3.hashCode());

        // Exact comparison for large integers > 2^53
        BigInteger big1 = new BigInteger("9007199254740993"); // 2^53 + 1
        BigInteger big2 = new BigInteger("9007199254740992"); // 2^53
        BigIntegerValue b1 = BigIntegerValue.of(big1);
        BigIntegerValue b2 = BigIntegerValue.of(big2);
        MapItem.ItemKey kb1 = new MapItem.ItemKey(b1);
        MapItem.ItemKey kb2 = new MapItem.ItemKey(b2);
        assertThat(kb1).isNotEqualTo(kb2);
    }

    @Test
    void sameKeyTransitivityAndCanonicalMathematicalEquality() {
        // 2^53 (integer), 2^53 (double), 2^53 + 1 (integer)
        IntegerValue int2_53 = IntegerValue.of(9007199254740992L);
        DoubleValue dbl2_53 = DoubleValue.of(9007199254740992e0);
        IntegerValue int2_53Plus1 = IntegerValue.of(9007199254740993L);

        MapItem.ItemKey k2_53 = new MapItem.ItemKey(int2_53);
        MapItem.ItemKey kDbl2_53 = new MapItem.ItemKey(dbl2_53);
        MapItem.ItemKey k2_53Plus1 = new MapItem.ItemKey(int2_53Plus1);

        // 2^53 == 9007199254740992e0 with aligned hashCode
        assertThat(k2_53).isEqualTo(kDbl2_53);
        assertThat(k2_53.hashCode()).isEqualTo(kDbl2_53.hashCode());
        // 2^53 + 1 != 9007199254740992e0 and != 2^53 (transitivity holds!)
        assertThat(k2_53Plus1).isNotEqualTo(kDbl2_53);
        assertThat(k2_53Plus1).isNotEqualTo(k2_53);

        // Map operations distinguish 2^53 and 2^53 + 1, while matching double 2^53
        MapItem map = MapItem.EMPTY
                .put(int2_53, StringValue.of("exact-2^53"))
                .put(int2_53Plus1, StringValue.of("exact-2^53+1"));
        assertThat(map.mapSize()).isEqualTo(2);
        assertThat(map.contains(dbl2_53)).isTrue();
        assertThat(map.get(dbl2_53).head().stringValue()).isEqualTo("exact-2^53");
        assertThat(map.get(int2_53Plus1).head().stringValue()).isEqualTo("exact-2^53+1");

        // NaN as map key: map:get and map:contains with Double.NaN or Float.NaN
        MapItem nanMap = MapItem.EMPTY.put(DoubleValue.NaN, StringValue.of("nan-val"));
        assertThat(nanMap.contains(DoubleValue.NaN)).isTrue();
        assertThat(nanMap.contains(FloatValue.NaN)).isTrue();
        assertThat(nanMap.get(FloatValue.NaN).head().stringValue()).isEqualTo("nan-val");

        // Exact mathematical binary floating-point vs decimal: 0.5 matches, 1.1 does NOT match
        MapItem.ItemKey kDecHalf = new MapItem.ItemKey(DecimalValue.of("0.50"));
        MapItem.ItemKey kDblHalf = new MapItem.ItemKey(DoubleValue.of(0.5));
        MapItem.ItemKey kFltHalf = new MapItem.ItemKey(FloatValue.of(0.5f));
        assertThat(kDecHalf).isEqualTo(kDblHalf).isEqualTo(kFltHalf);
        assertThat(kDecHalf.hashCode()).isEqualTo(kDblHalf.hashCode()).isEqualTo(kFltHalf.hashCode());

        MapItem.ItemKey kDec11 = new MapItem.ItemKey(DecimalValue.of("1.1"));
        MapItem.ItemKey kDbl11 = new MapItem.ItemKey(DoubleValue.of(1.1));
        MapItem.ItemKey kFlt11 = new MapItem.ItemKey(FloatValue.of(1.1f));
        assertThat(kDec11).isNotEqualTo(kDbl11);
        assertThat(kDec11).isNotEqualTo(kFlt11);
        assertThat(kDbl11).isNotEqualTo(kFlt11);

        // +INF and -INF across float/double
        MapItem.ItemKey kPosInfD = new MapItem.ItemKey(DoubleValue.of(Double.POSITIVE_INFINITY));
        MapItem.ItemKey kPosInfF = new MapItem.ItemKey(FloatValue.of(Float.POSITIVE_INFINITY));
        MapItem.ItemKey kNegInfD = new MapItem.ItemKey(DoubleValue.of(Double.NEGATIVE_INFINITY));
        MapItem.ItemKey kNegInfF = new MapItem.ItemKey(FloatValue.of(Float.NEGATIVE_INFINITY));
        assertThat(kPosInfD).isEqualTo(kPosInfF);
        assertThat(kPosInfD.hashCode()).isEqualTo(kPosInfF.hashCode());
        assertThat(kNegInfD).isEqualTo(kNegInfF);
        assertThat(kNegInfD.hashCode()).isEqualTo(kNegInfF.hashCode());
        assertThat(kPosInfD).isNotEqualTo(kNegInfD);
    }

    @Test
    void sameKeyDateTimeEquivalenceAndHashAlignment() {
        // Timezone presence status difference -> not equal
        DateTimeValue noTz = new DateTimeValue(LocalDateTime.of(2024, 1, 1, 12, 0, 0), null, null);
        DateTimeValue withTz = new DateTimeValue(LocalDateTime.of(2024, 1, 1, 12, 0, 0), ZoneOffset.UTC, null);
        assertThat(new MapItem.ItemKey(noTz)).isNotEqualTo(new MapItem.ItemKey(withTz));

        // Same instant across different timezones -> equal and aligned hashCode
        DateTimeValue utc = new DateTimeValue(LocalDateTime.of(2024, 1, 1, 0, 0, 0), ZoneOffset.UTC, null);
        DateTimeValue plusOne = new DateTimeValue(LocalDateTime.of(2024, 1, 1, 1, 0, 0), ZoneOffset.ofHours(1), null);
        MapItem.ItemKey kUtc = new MapItem.ItemKey(utc);
        MapItem.ItemKey kPlusOne = new MapItem.ItemKey(plusOne);
        assertThat(kUtc).isEqualTo(kPlusOne);
        assertThat(kUtc.hashCode()).isEqualTo(kPlusOne.hashCode());

        // Time: 18:15:00-05:00 eq 23:15:00Z
        TimeValue t1 = new TimeValue(LocalTime.of(18, 15, 0), ZoneOffset.ofHours(-5), null);
        TimeValue t2 = new TimeValue(LocalTime.of(23, 15, 0), ZoneOffset.UTC, null);
        MapItem.ItemKey kt1 = new MapItem.ItemKey(t1);
        MapItem.ItemKey kt2 = new MapItem.ItemKey(t2);
        assertThat(kt1).isEqualTo(kt2);
        assertThat(kt1.hashCode()).isEqualTo(kt2.hashCode());

        // Date: 2024-01-01Z eq 2024-01-01+00:00
        DateValue d1 = DateValue.of(LocalDate.of(2024, 1, 1), ZoneOffset.UTC);
        DateValue d2 = DateValue.of(LocalDate.of(2024, 1, 1), ZoneOffset.ofHours(0));
        MapItem.ItemKey kd1 = new MapItem.ItemKey(d1);
        MapItem.ItemKey kd2 = new MapItem.ItemKey(d2);
        assertThat(kd1).isEqualTo(kd2);
        assertThat(kd1.hashCode()).isEqualTo(kd2.hashCode());
    }

    @Test
    void sameKeyGregorianEquivalenceAndHashAlignment() {
        // Timezone presence status difference -> not equal
        GregorianValue noTz = GregorianValue.parse("2024", AtomicType.G_YEAR);
        GregorianValue withTz = GregorianValue.parse("2024Z", AtomicType.G_YEAR);
        assertThat(new MapItem.ItemKey(noTz)).isNotEqualTo(new MapItem.ItemKey(withTz));

        // Distinct Gregorian primitive types do not collide even when normalized instant matches
        GregorianValue gy = GregorianValue.parse("1972Z", AtomicType.G_YEAR);
        GregorianValue gym = GregorianValue.parse("1972-01Z", AtomicType.G_YEAR_MONTH);
        GregorianValue gm = GregorianValue.parse("--01Z", AtomicType.G_MONTH);
        GregorianValue gmd = GregorianValue.parse("--01-01Z", AtomicType.G_MONTH_DAY);
        GregorianValue gd = GregorianValue.parse("---01Z", AtomicType.G_DAY);
        assertThat(new MapItem.ItemKey(gy))
                .isNotEqualTo(new MapItem.ItemKey(gym))
                .isNotEqualTo(new MapItem.ItemKey(gm))
                .isNotEqualTo(new MapItem.ItemKey(gmd))
                .isNotEqualTo(new MapItem.ItemKey(gd));

        // Equivalent UTC-normalized instants across different timezone offsets
        GregorianValue dayMinus12 = GregorianValue.parse("---01-12:00", AtomicType.G_DAY);
        GregorianValue dayPlus12 = GregorianValue.parse("---02+12:00", AtomicType.G_DAY);
        MapItem.ItemKey kdMinus = new MapItem.ItemKey(dayMinus12);
        MapItem.ItemKey kdPlus = new MapItem.ItemKey(dayPlus12);
        assertThat(kdMinus).isEqualTo(kdPlus);
        assertThat(kdMinus.hashCode()).isEqualTo(kdPlus.hashCode());

        GregorianValue mdMinus12 = GregorianValue.parse("--03-01-12:00", AtomicType.G_MONTH_DAY);
        GregorianValue mdPlus12 = GregorianValue.parse("--03-02+12:00", AtomicType.G_MONTH_DAY);
        MapItem.ItemKey kmdMinus = new MapItem.ItemKey(mdMinus12);
        MapItem.ItemKey kmdPlus = new MapItem.ItemKey(mdPlus12);
        assertThat(kmdMinus).isEqualTo(kmdPlus);
        assertThat(kmdMinus.hashCode()).isEqualTo(kmdPlus.hashCode());

        // Leap day --02-29 with timezone normalizes cleanly against 1972 leap reference year
        GregorianValue leapDay = GregorianValue.parse("--02-29Z", AtomicType.G_MONTH_DAY);
        GregorianValue leapDayZero = new GregorianValue(AtomicType.G_MONTH_DAY, 0, 2, 29, ZoneOffset.ofHours(0));
        MapItem map = MapItem.EMPTY.put(dayMinus12, StringValue.of("day"))
                .put(leapDay, StringValue.of("leap"));
        assertThat(map.get(dayPlus12).head().stringValue()).isEqualTo("day");
        assertThat(map.get(leapDayZero).head().stringValue()).isEqualTo("leap");
    }

    @Test
    void functionItemAsKeyRejected() {
        MapItem dummyMap = MapItem.EMPTY;
        assertThatThrownBy(() -> new MapItem.ItemKey(dummyMap))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void builtInMapFunctionsValidation() {
        // map:entry with empty or multi or function key
        assertThatThrownBy(() -> BuiltInFunctions.mapEntry(EmptySequence.INSTANCE, IntegerValue.of(1)))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> BuiltInFunctions.mapEntry(Sequence.of(StringValue.of("a"), StringValue.of("b")), IntegerValue.of(1)))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        assertThatThrownBy(() -> BuiltInFunctions.mapEntry(MapItem.EMPTY, IntegerValue.of(1)))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        // map:merge duplicates reject -> FOJS0003
        MapItem m1 = MapItem.of(StringValue.of("x"), IntegerValue.of(1));
        MapItem m2 = MapItem.of(StringValue.of("x"), IntegerValue.of(2));
        MapItem optReject = MapItem.of(StringValue.of("duplicates"), StringValue.of("reject"));
        assertThatThrownBy(() -> BuiltInFunctions.mapMerge(Sequence.of(m1, m2), optReject))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOJS0003");

        // map:merge non-map operand -> XPTY0004
        assertThatThrownBy(() -> BuiltInFunctions.mapMerge(Sequence.of(m1, IntegerValue.of(42)), null))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void zeroAllocNumericHashAndSameKeyExhaustiveContract() {
        // 42 across all 5 numeric types
        List<Item> fortyTwos = List.of(
                IntegerValue.of(42),
                BigIntegerValue.of(BigInteger.valueOf(42)),
                DecimalValue.of("42"),
                DecimalValue.of("42.00"),
                DecimalValue.of("4.2e1"),
                DoubleValue.of(42.0),
                FloatValue.of(42.0f)
        );
        assertAllPairwiseEqualAndSameHash(fortyTwos);

        // 0 across all representations including -0.0 and -0.0f
        List<Item> zeros = List.of(
                IntegerValue.ZERO,
                BigIntegerValue.of(BigInteger.ZERO),
                DecimalValue.ZERO,
                DecimalValue.of("0.000"),
                DoubleValue.ZERO,
                DoubleValue.of(-0.0),
                FloatValue.of(0.0f),
                FloatValue.of(-0.0f)
        );
        assertAllPairwiseEqualAndSameHash(zeros);

        // Long.MIN_VALUE across all 5 numeric types
        List<Item> minLongs = List.of(
                IntegerValue.of(Long.MIN_VALUE),
                BigIntegerValue.of(BigInteger.valueOf(Long.MIN_VALUE)),
                DecimalValue.of("-9223372036854775808"),
                DecimalValue.of("-9223372036854775808.00"),
                DoubleValue.of((double) Long.MIN_VALUE),
                FloatValue.of((float) Long.MIN_VALUE)
        );
        assertAllPairwiseEqualAndSameHash(minLongs);

        // Long.MAX_VALUE vs 2^63 (double rounding of Long.MAX_VALUE)
        MapItem.ItemKey kLongMax = new MapItem.ItemKey(IntegerValue.of(Long.MAX_VALUE));
        MapItem.ItemKey kDecLongMax = new MapItem.ItemKey(DecimalValue.of("9223372036854775807.0"));
        MapItem.ItemKey kBigLongMax = new MapItem.ItemKey(BigIntegerValue.of(BigInteger.valueOf(Long.MAX_VALUE)));
        assertThat(kLongMax).isEqualTo(kDecLongMax).isEqualTo(kBigLongMax);
        assertThat(kLongMax.hashCode()).isEqualTo(kDecLongMax.hashCode()).isEqualTo(kBigLongMax.hashCode());

        // 2^63 across double, float, BigInteger, Decimal (not equal to Long.MAX_VALUE!)
        BigInteger two63 = BigInteger.ONE.shiftLeft(63);
        List<Item> two63Items = List.of(
                BigIntegerValue.of(two63),
                DecimalValue.of(two63.toString()),
                DecimalValue.of(two63 + ".0"),
                DoubleValue.of((double) Long.MAX_VALUE),
                FloatValue.of((float) Long.MAX_VALUE)
        );
        assertAllPairwiseEqualAndSameHash(two63Items);
        assertThat(kLongMax).isNotEqualTo(new MapItem.ItemKey(DoubleValue.of((double) Long.MAX_VALUE)));

        // 0.1 across Decimal, Double, Float (all 3 unequal!)
        MapItem.ItemKey kDec01 = new MapItem.ItemKey(DecimalValue.of("0.1"));
        MapItem.ItemKey kDbl01 = new MapItem.ItemKey(DoubleValue.of(0.1));
        MapItem.ItemKey kFlt01 = new MapItem.ItemKey(FloatValue.of(0.1f));
        assertThat(kDec01).isNotEqualTo(kDbl01).isNotEqualTo(kFlt01);
        assertThat(kDbl01).isNotEqualTo(kFlt01);

        // 0.5 across Decimal, Double, Float (all 3 equal!)
        assertAllPairwiseEqualAndSameHash(List.of(
                DecimalValue.of("0.5"),
                DecimalValue.of("0.500"),
                DoubleValue.of(0.5),
                FloatValue.of(0.5f)
        ));

        // 10^100 across Decimal and BigInteger (equal, distinct from Double 1e100)
        BigInteger googol = BigInteger.TEN.pow(100);
        MapItem.ItemKey kBigGoogol = new MapItem.ItemKey(BigIntegerValue.of(googol));
        MapItem.ItemKey kDecGoogol = new MapItem.ItemKey(DecimalValue.of("1e100"));
        MapItem.ItemKey kDecGoogol2 = new MapItem.ItemKey(DecimalValue.of("10e99"));
        MapItem.ItemKey kDblGoogol = new MapItem.ItemKey(DoubleValue.of(1e100));
        assertThat(kBigGoogol).isEqualTo(kDecGoogol).isEqualTo(kDecGoogol2);
        assertThat(kBigGoogol.hashCode()).isEqualTo(kDecGoogol.hashCode()).isEqualTo(kDecGoogol2.hashCode());
        assertThat(kDblGoogol).isNotEqualTo(kBigGoogol).isNotEqualTo(kDecGoogol);
    }

    @Test
    void mapEqualsAndHashCodeWithoutCachedEntriesMaterialization() {
        MapItem dynamic1 = MapItem.EMPTY
                .put(IntegerValue.of(1), StringValue.of("one"))
                .put(DoubleValue.of(2.5), StringValue.of("two-half"))
                .put(StringValue.of("k"), IntegerValue.of(99));
        MapItem dynamic2 = MapItem.EMPTY
                .put(StringValue.of("k"), IntegerValue.of(99))
                .put(DecimalValue.of("1.0"), StringValue.of("one"))
                .put(FloatValue.of(2.5f), StringValue.of("two-half"));
        MapItem built = MapItem.builder()
                .put(FloatValue.of(1.0f), StringValue.of("one"))
                .put(DecimalValue.of("2.50"), StringValue.of("two-half"))
                .put(StringValue.of("k"), IntegerValue.of(99))
                .build();

        assertThat(dynamic1).isEqualTo(dynamic2).isEqualTo(built);
        assertThat(built).isEqualTo(dynamic1);
        assertThat(dynamic1.hashCode()).isEqualTo(dynamic2.hashCode()).isEqualTo(built.hashCode());

        MapItem diffVal = dynamic1.put(StringValue.of("k"), IntegerValue.of(100));
        MapItem diffSize = dynamic1.remove(StringValue.of("k"));
        assertThat(dynamic1).isNotEqualTo(diffVal).isNotEqualTo(diffSize);
    }

    private static void assertAllPairwiseEqualAndSameHash(List<Item> items) {
        List<MapItem.ItemKey> keys = items.stream().map(MapItem.ItemKey::new).toList();
        for (int i = 0; i < keys.size(); i++) {
            for (int j = 0; j < keys.size(); j++) {
                assertThat(keys.get(i)).isEqualTo(keys.get(j));
                assertThat(keys.get(i).hashCode()).isEqualTo(keys.get(j).hashCode());
            }
        }
    }
}

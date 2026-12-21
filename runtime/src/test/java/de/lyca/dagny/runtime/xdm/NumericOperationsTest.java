// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.CompareOp;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NumericOperationsTest {

    private static boolean evalCmp(Item l, Item r, CompareOp op) {
        return TransformExpressionHelper.compare(l, r, op, true, false, null) == BooleanValue.TRUE;
    }

    @Test
    void testFloatTypePromotionWithDecimalAndInteger() {
        FloatValue f11 = FloatValue.of(Float.parseFloat("1.1"));
        DecimalValue dec11 = DecimalValue.of("1.1");
        DoubleValue d11 = DoubleValue.of(Double.parseDouble("1.1"));

        // xs:float('1.1') eq 1.1 -> decimal promoted to xs:float -> true
        assertThat(NumericOperations.compare(f11, dec11)).isZero();
        assertThat(evalCmp(f11, dec11, CompareOp.EQ)).isTrue();
        assertThat(evalCmp(dec11, f11, CompareOp.EQ)).isTrue();

        // xs:float('1.1') eq xs:double('1.1') -> float promoted to xs:double -> false
        assertThat(NumericOperations.compare(f11, d11)).isNotZero();
        assertThat(evalCmp(f11, d11, CompareOp.EQ)).isFalse();
        assertThat(evalCmp(d11, f11, CompareOp.NE)).isTrue();

        // xs:double('1.1') eq 1.1 -> decimal promoted to xs:double -> true
        assertThat(NumericOperations.compare(d11, dec11)).isZero();
        assertThat(evalCmp(d11, dec11, CompareOp.EQ)).isTrue();

        // Integer > 2^24 promoted to xs:float loses precision as float, preserved as double
        FloatValue f24 = FloatValue.of(16777216.0f);
        DoubleValue d24 = DoubleValue.of(16777216.0);
        IntegerValue int24Plus1 = IntegerValue.of(16777217L);
        assertThat(evalCmp(f24, int24Plus1, CompareOp.EQ)).isTrue();
        assertThat(evalCmp(d24, int24Plus1, CompareOp.EQ)).isFalse();
    }

    @Test
    void testNaNComparisonsForFloatAndDouble() {
        NumericItem[] nans = {FloatValue.NaN, DoubleValue.NaN};
        NumericItem[] others = {FloatValue.NaN, DoubleValue.NaN, IntegerValue.ZERO, DecimalValue.ONE, FloatValue.of(1.0f), DoubleValue.of(1.0)};

        for (NumericItem nan : nans) {
            assertThat(NumericOperations.isNaN(nan)).isTrue();
            for (NumericItem other : others) {
                assertThat(evalCmp(nan, other, CompareOp.EQ)).isFalse();
                assertThat(evalCmp(nan, other, CompareOp.LT)).isFalse();
                assertThat(evalCmp(nan, other, CompareOp.LE)).isFalse();
                assertThat(evalCmp(nan, other, CompareOp.GT)).isFalse();
                assertThat(evalCmp(nan, other, CompareOp.GE)).isFalse();
                assertThat(evalCmp(nan, other, CompareOp.NE)).isTrue();

                assertThat(evalCmp(other, nan, CompareOp.EQ)).isFalse();
                assertThat(evalCmp(other, nan, CompareOp.LT)).isFalse();
                assertThat(evalCmp(other, nan, CompareOp.LE)).isFalse();
                assertThat(evalCmp(other, nan, CompareOp.GT)).isFalse();
                assertThat(evalCmp(other, nan, CompareOp.GE)).isFalse();
                assertThat(evalCmp(other, nan, CompareOp.NE)).isTrue();
            }
        }
    }

    @Test
    void testNegativeZeroAndExactIntegerComparison() {
        FloatValue negZeroF = FloatValue.of(-0.0f);
        DoubleValue negZeroD = DoubleValue.of(-0.0);
        assertThat(evalCmp(negZeroF, FloatValue.ZERO, CompareOp.EQ)).isTrue();
        assertThat(evalCmp(negZeroF, IntegerValue.ZERO, CompareOp.EQ)).isTrue();
        assertThat(evalCmp(negZeroD, DoubleValue.ZERO, CompareOp.EQ)).isTrue();
        assertThat(evalCmp(negZeroD, IntegerValue.ZERO, CompareOp.EQ)).isTrue();

        BigIntegerValue bi1 = BigIntegerValue.of(new BigInteger("99999999999999999999999999999"));
        BigIntegerValue bi2 = BigIntegerValue.of(new BigInteger("99999999999999999999999999998"));
        assertThat(NumericOperations.compare(bi1, bi2)).isGreaterThan(0);
        assertThat(evalCmp(bi1, bi2, CompareOp.GT)).isTrue();
    }

    @Test
    void numericPredicatesAndPrecisionConversions() {
        assertThat(NumericOperations.isNumeric(IntegerValue.of(1))).isTrue();
        assertThat(NumericOperations.isNumeric(StringValue.of("1"))).isFalse();
        assertThat(NumericOperations.isNaN(DoubleValue.NaN)).isTrue();
        assertThat(NumericOperations.isNaN(FloatValue.NaN)).isTrue();
        assertThat(NumericOperations.isNaN(DecimalValue.ZERO)).isFalse();
        assertThat(NumericOperations.isNaN(IntegerValue.ZERO)).isFalse();

        assertThat(NumericOperations.isNumericOrUntyped(UntypedAtomic.of("5"), false)).isTrue();
        assertThat(NumericOperations.isNumericOrUntyped(StringValue.of("5"), false)).isFalse();
        assertThat(NumericOperations.isNumericOrUntyped(StringValue.of("5"), true)).isTrue();
        assertThat(NumericOperations.isNumericOrUntyped(AnyUriValue.of("5"), true)).isTrue();
        assertThat(NumericOperations.isNumericOrUntyped(BooleanValue.TRUE, true)).isTrue();

        // toPrecisionDouble
        assertThat(NumericOperations.toPrecisionDouble(IntegerValue.of(3), false)).isEqualTo(3.0);
        assertThat(NumericOperations.toPrecisionDouble(FloatValue.of(2.5f), false)).isEqualTo(2.5);
        assertThat(NumericOperations.toPrecisionDouble(DecimalValue.of("1.25"), false)).isEqualTo(1.25);
        assertThat(NumericOperations.toPrecisionDouble(BooleanValue.TRUE, true)).isEqualTo(1.0);
        assertThat(NumericOperations.toPrecisionDouble(BooleanValue.FALSE, true)).isEqualTo(0.0);
        assertThat(NumericOperations.toPrecisionDouble(UntypedAtomic.of("4.5"), false)).isEqualTo(4.5);
        assertThat(NumericOperations.toPrecisionDouble(UntypedAtomic.of("bad"), true)).isNaN();
        assertThat(NumericOperations.toPrecisionDouble(StringValue.of("7.5"), true)).isEqualTo(7.5);
        assertThat(NumericOperations.toPrecisionDouble(AnyUriValue.of("bad"), true)).isNaN();
        assertThatThrownBy(() -> NumericOperations.toPrecisionDouble(UntypedAtomic.of("bad"), false))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NumericOperations.toPrecisionDouble(StringValue.of("5"), false))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // toPrecisionFloat
        assertThat(NumericOperations.toPrecisionFloat(FloatValue.of(1.5f))).isEqualTo(1.5f);
        assertThat(NumericOperations.toPrecisionFloat(DecimalValue.of("2.5"))).isEqualTo(2.5f);
        assertThat(NumericOperations.toPrecisionFloat(IntegerValue.of(4))).isEqualTo(4.0f);
        assertThat(NumericOperations.toPrecisionFloat(UntypedAtomic.of("3.5"))).isEqualTo(3.5f);
        assertThatThrownBy(() -> NumericOperations.toPrecisionFloat(DoubleValue.of(1.0)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> NumericOperations.toPrecisionFloat(UntypedAtomic.of("bad")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NumericOperations.toPrecisionFloat(StringValue.of("1.0")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void arithmeticOperatorsPromotionOverflowAndDivisionErrors() {
        BigIntegerValue big = BigIntegerValue.of(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.TEN));

        // add / subtract / multiply across all types + overflow promotion + bc
        assertThat(NumericOperations.add(IntegerValue.of(Long.MAX_VALUE), IntegerValue.of(1))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.add(big, IntegerValue.of(1)).asBigInteger()).isEqualTo(big.asBigInteger().add(BigInteger.ONE));
        assertThat(NumericOperations.add(DecimalValue.of("1.5"), IntegerValue.of(2)).stringValue()).isEqualTo("3.5");
        assertThat(NumericOperations.add(FloatValue.of(1.5f), IntegerValue.of(2))).isEqualTo(FloatValue.of(3.5f));
        assertThat(NumericOperations.add(DoubleValue.of(1.5), IntegerValue.of(2))).isEqualTo(DoubleValue.of(3.5));
        assertThat(NumericOperations.add(StringValue.of("2"), BooleanValue.TRUE, true)).isEqualTo(DoubleValue.of(3.0));

        assertThat(NumericOperations.subtract(IntegerValue.of(Long.MIN_VALUE), IntegerValue.of(1))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.subtract(big, IntegerValue.of(10))).isEqualTo(IntegerValue.of(Long.MAX_VALUE));
        assertThat(NumericOperations.subtract(DecimalValue.of("5.5"), IntegerValue.of(2)).stringValue()).isEqualTo("3.5");
        assertThat(NumericOperations.subtract(FloatValue.of(5.5f), IntegerValue.of(2))).isEqualTo(FloatValue.of(3.5f));
        assertThat(NumericOperations.subtract(UntypedAtomic.of("5"), IntegerValue.of(2))).isEqualTo(DoubleValue.of(3.0));
        assertThat(NumericOperations.subtract(StringValue.of("5"), StringValue.of("2"), true)).isEqualTo(DoubleValue.of(3.0));

        assertThat(NumericOperations.multiply(IntegerValue.of(Long.MAX_VALUE), IntegerValue.of(2))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.multiply(big, IntegerValue.of(2))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.multiply(DecimalValue.of("1.5"), IntegerValue.of(2)).stringValue()).isEqualTo("3");
        assertThat(NumericOperations.multiply(FloatValue.of(1.5f), IntegerValue.of(2))).isEqualTo(FloatValue.of(3.0f));
        assertThat(NumericOperations.multiply(DoubleValue.of(1.5), IntegerValue.of(2))).isEqualTo(DoubleValue.of(3.0));
        assertThat(NumericOperations.multiply(StringValue.of("3"), StringValue.of("4"), true)).isEqualTo(DoubleValue.of(12.0));

        // divide (decimal exact + repeating DECIMAL128 + div-by-zero + float/double/bc)
        assertThat(NumericOperations.divide(IntegerValue.of(1), IntegerValue.of(4)).stringValue()).isEqualTo("0.25");
        assertThat(NumericOperations.divide(IntegerValue.of(1), IntegerValue.of(3))).isInstanceOf(DecimalValue.class);
        assertThat(NumericOperations.divide(FloatValue.of(6.0f), IntegerValue.of(2))).isEqualTo(FloatValue.of(3.0f));
        assertThat(NumericOperations.divide(DoubleValue.of(6.0), IntegerValue.of(2))).isEqualTo(DoubleValue.of(3.0));
        assertThat(NumericOperations.divide(StringValue.of("6"), StringValue.of("2"), true)).isEqualTo(DoubleValue.of(3.0));
        assertThatThrownBy(() -> NumericOperations.divide(IntegerValue.of(1), IntegerValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");

        // integerDivide (idiv)
        assertThat(NumericOperations.integerDivide(IntegerValue.of(Long.MIN_VALUE), IntegerValue.of(-1))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.integerDivide(IntegerValue.of(10), IntegerValue.of(3))).isEqualTo(IntegerValue.of(3));
        assertThat(NumericOperations.integerDivide(DecimalValue.of("-7.9"), DecimalValue.of("2"))).isEqualTo(IntegerValue.of(-3));
        assertThat(NumericOperations.integerDivide(DoubleValue.of(-7.9), DoubleValue.of(2.0))).isEqualTo(IntegerValue.of(-3));
        assertThat(NumericOperations.integerDivide(DoubleValue.of(5.0), DoubleValue.of(Double.POSITIVE_INFINITY))).isEqualTo(IntegerValue.ZERO);
        assertThat(NumericOperations.integerDivide(DoubleValue.of(1e25), DoubleValue.of(1.0))).isInstanceOf(BigIntegerValue.class);
        assertThatThrownBy(() -> NumericOperations.integerDivide(DoubleValue.NaN, DoubleValue.of(1.0)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0002");
        assertThatThrownBy(() -> NumericOperations.integerDivide(DoubleValue.of(Double.POSITIVE_INFINITY), DoubleValue.of(1.0)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");
        assertThatThrownBy(() -> NumericOperations.integerDivide(DoubleValue.of(1.0), DoubleValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");
        assertThatThrownBy(() -> NumericOperations.integerDivide(IntegerValue.of(1), IntegerValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");

        // mod
        assertThat(NumericOperations.mod(IntegerValue.of(10), IntegerValue.of(3))).isEqualTo(IntegerValue.of(1));
        assertThat(NumericOperations.mod(big, IntegerValue.of(10))).isInstanceOf(IntegerValue.class);
        assertThat(NumericOperations.mod(DecimalValue.of("5.5"), DecimalValue.of("2")).stringValue()).isEqualTo("1.5");
        assertThat(NumericOperations.mod(FloatValue.of(5.5f), FloatValue.of(2.0f))).isEqualTo(FloatValue.of(1.5f));
        assertThat(NumericOperations.mod(DoubleValue.of(5.5), DoubleValue.of(2.0))).isEqualTo(DoubleValue.of(1.5));
        assertThat(NumericOperations.mod(StringValue.of("5"), StringValue.of("2"), true)).isEqualTo(DoubleValue.of(1.0));
        assertThatThrownBy(() -> NumericOperations.mod(IntegerValue.of(1), IntegerValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");
        assertThatThrownBy(() -> NumericOperations.mod(big, IntegerValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");
        assertThatThrownBy(() -> NumericOperations.mod(DecimalValue.of("1.5"), DecimalValue.ZERO))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOAR0001");

        // negate
        assertThat(NumericOperations.negate(IntegerValue.of(Long.MIN_VALUE))).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.negate(IntegerValue.of(5))).isEqualTo(IntegerValue.of(-5));
        assertThat(NumericOperations.negate(big)).isInstanceOf(BigIntegerValue.class);
        assertThat(NumericOperations.negate(DecimalValue.of("2.5")).stringValue()).isEqualTo("-2.5");
        assertThat(NumericOperations.negate(FloatValue.of(2.5f))).isEqualTo(FloatValue.of(-2.5f));
        assertThat(NumericOperations.negate(DoubleValue.of(2.5))).isEqualTo(DoubleValue.of(-2.5));
        assertThat(NumericOperations.negate(UntypedAtomic.of("3.5"))).isEqualTo(DoubleValue.of(-3.5));
        assertThat(NumericOperations.negate(StringValue.of("4"), true)).isEqualTo(DoubleValue.of(-4.0));
        assertThatThrownBy(() -> NumericOperations.negate(UntypedAtomic.of("bad")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");

        // matchesPosition & compare
        assertThat(NumericOperations.matchesPosition(IntegerValue.of(3), 3L)).isTrue();
        assertThat(NumericOperations.matchesPosition(DoubleValue.of(3.0), 3L)).isTrue();
        assertThat(NumericOperations.matchesPosition(DecimalValue.of("3.0"), 3L)).isTrue();
        assertThat(NumericOperations.matchesPosition(UntypedAtomic.of("3"), 3L)).isTrue();
        assertThat(NumericOperations.compare(DoubleValue.of(-0.0), DoubleValue.of(0.0))).isEqualTo(0);
        assertThat(NumericOperations.compare(FloatValue.of(-0.0f), FloatValue.of(0.0f))).isEqualTo(0);
        assertThat(NumericOperations.compare(DecimalValue.of("2.5"), IntegerValue.of(2))).isPositive();
        assertThat(NumericOperations.compare(big, IntegerValue.of(1))).isPositive();
        assertThat(NumericOperations.compare((AtomicItem) UntypedAtomic.of("-0.0"), (AtomicItem) IntegerValue.ZERO)).isEqualTo(0);
    }
}

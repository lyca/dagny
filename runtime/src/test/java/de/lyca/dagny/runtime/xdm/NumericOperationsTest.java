// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.transform.TransformExpressionHelper;
import de.lyca.dagny.runtime.transform.TransformExpressionHelper.CompareOp;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;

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
}

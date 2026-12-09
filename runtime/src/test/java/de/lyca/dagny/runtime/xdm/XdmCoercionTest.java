// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XdmCoercionTest {

    @Test
    void testEffectiveBooleanValueOfEmptySequence() {
        assertThat(XdmCoercion.effectiveBooleanValue(Sequence.empty())).isFalse();
    }

    @Test
    void testEffectiveBooleanValueOfNodeSequence() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("root");
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        NodeItem nodeItem = new NodeItem(store, root);
        assertThat(XdmCoercion.effectiveBooleanValue(nodeItem)).isTrue();

        NodeSequence nodeSeq = NodeSequence.of(store, new int[]{0, root}, 2);
        // A sequence starting with a node has EBV == true even if length > 1
        assertThat(XdmCoercion.effectiveBooleanValue(nodeSeq)).isTrue();
    }

    @Test
    void testEffectiveBooleanValueOfAtomicItems() {
        // Booleans
        assertThat(XdmCoercion.effectiveBooleanValue(BooleanValue.TRUE)).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(BooleanValue.FALSE)).isFalse();

        // Strings / UntypedAtomic
        assertThat(XdmCoercion.effectiveBooleanValue(StringValue.of(""))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(StringValue.of("hello"))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(UntypedAtomic.of(""))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(UntypedAtomic.of("false"))).isTrue(); // In XPath, non-empty string is true!

        // Numbers
        assertThat(XdmCoercion.effectiveBooleanValue(IntegerValue.of(0))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(IntegerValue.of(1))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(DoubleValue.of(0.0))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(DoubleValue.of(-0.0))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(DoubleValue.of(Double.NaN))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(DoubleValue.of(0.0001))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(FloatValue.of(0.0f))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(FloatValue.of(-0.0f))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(FloatValue.NaN)).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(FloatValue.of(0.1f))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(DecimalValue.of("1e-400"))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(DecimalValue.of("0.000"))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(BigIntegerValue.of(new BigInteger("100000000000000000000")))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(BigIntegerValue.of(BigInteger.ZERO))).isFalse();
    }

    @Test
    void testEffectiveBooleanValueInvalidMultiItemSequence() {
        Sequence seq = Sequence.of(IntegerValue.of(1), IntegerValue.of(2));
        // A sequence of multiple items whose first item is NOT a node throws FORG0006
        assertThatThrownBy(() -> XdmCoercion.effectiveBooleanValue(seq))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0006");
    }

    @Test
    void testAtomization() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("greeting");
        builder.addText("Hello World");
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        NodeItem nodeItem = new NodeItem(store, root);
        Sequence atomized = XdmCoercion.atomize(nodeItem);

        assertThat(atomized.size()).isEqualTo(1);
        assertThat(atomized.head()).isInstanceOf(UntypedAtomic.class);
        assertThat(atomized.head().stringValue()).isEqualTo("Hello World");

        // Atomic items remain themselves
        IntegerValue num = IntegerValue.of(42);
        assertThat(XdmCoercion.atomize(num)).isSameAs(num);
    }

    @Test
    void testCasting() {
        // String -> Integer
        AtomicItem castInt = XdmCoercion.castAs(StringValue.of("42"), AtomicType.INTEGER);
        assertThat(castInt).isEqualTo(IntegerValue.of(42));

        // Derived integer subtype -> xs:integer strips schemaTypeName
        IntegerValue longVal = IntegerValue.of(120L, "long");
        AtomicItem castFromLong = XdmCoercion.castAs(longVal, AtomicType.INTEGER);
        assertThat(castFromLong).isEqualTo(IntegerValue.of(120L));
        assertThat(castFromLong.schemaTypeName()).isNull();

        BigIntegerValue bigUnsigned = BigIntegerValue.of(new BigInteger("18446744073709551615"), "unsignedLong");
        AtomicItem castFromBig = XdmCoercion.castAs(bigUnsigned, AtomicType.INTEGER);
        assertThat(castFromBig.schemaTypeName()).isNull();

        // String -> Double
        AtomicItem castDouble = XdmCoercion.castAs(StringValue.of("3.14"), AtomicType.DOUBLE);
        assertThat(castDouble).isEqualTo(DoubleValue.of(3.14));

        // String -> Boolean
        assertThat(XdmCoercion.castAs(StringValue.of("true"), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.TRUE);
        assertThat(XdmCoercion.castAs(StringValue.of("1"), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.TRUE);
        assertThat(XdmCoercion.castAs(StringValue.of("false"), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.FALSE);
        assertThat(XdmCoercion.castAs(StringValue.of("0"), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.FALSE);

        // Numeric -> String
        assertThat(XdmCoercion.castAs(IntegerValue.of(99), AtomicType.STRING)).isEqualTo(StringValue.of("99"));

        // Invalid cast
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("abc"), AtomicType.INTEGER))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testCastToNumeric() {
        IntegerValue iv = IntegerValue.of(17);
        assertThat(XdmCoercion.castToNumeric(iv)).isSameAs(iv);
        DecimalValue dv = DecimalValue.of(new BigDecimal("17.2"));
        assertThat(XdmCoercion.castToNumeric(dv)).isSameAs(dv);
        FloatValue fv = FloatValue.of(1000.0f);
        assertThat(XdmCoercion.castToNumeric(fv)).isSameAs(fv);
        DoubleValue dbl = DoubleValue.of(1e3);
        assertThat(XdmCoercion.castToNumeric(dbl)).isSameAs(dbl);

        assertThat(XdmCoercion.castToNumeric(StringValue.of("12"))).isEqualTo(DoubleValue.of(12.0));
        assertThat(XdmCoercion.castToNumeric(StringValue.of("12.5"))).isEqualTo(DoubleValue.of(12.5));
        assertThat(XdmCoercion.castToNumeric(UntypedAtomic.of("12.5e2"))).isEqualTo(DoubleValue.of(1250.0));
        assertThat(XdmCoercion.castToNumeric(BooleanValue.TRUE)).isEqualTo(DoubleValue.of(1.0));
        assertThat(XdmCoercion.castToNumeric(BooleanValue.FALSE)).isEqualTo(DoubleValue.ZERO);

        assertThatThrownBy(() -> XdmCoercion.castToNumeric(StringValue.of("12.5f2")))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> XdmCoercion.castToNumeric(StringValue.of("12.5f")))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> XdmCoercion.castToNumeric(DateValue.of("2020-01-01")))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");
    }

    @Test
    void testBase64AndHexBinaryValidationAndCasts() {
        BinaryValue b64 = BinaryValue.parseBase64("  Zm 9v\n");
        assertThat(b64.atomicType()).isEqualTo(AtomicType.BASE64_BINARY);
        assertThat(b64.stringValue()).isEqualTo("Zm9v");

        BinaryValue hex = (BinaryValue) XdmCoercion.castAs(b64, AtomicType.HEX_BINARY);
        assertThat(hex.atomicType()).isEqualTo(AtomicType.HEX_BINARY);
        assertThat(hex.stringValue()).isEqualTo("666F6F");
        assertThat(XdmCoercion.castAs(hex, AtomicType.BASE64_BINARY)).isEqualTo(b64);

        // Non-zero padding bits in base64Binary -> FORG0001
        assertThatThrownBy(() -> BinaryValue.parseBase64("AB=="))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> BinaryValue.parseBase64("AAB="))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        // Length not multiple of 4 -> FORG0001
        assertThatThrownBy(() -> BinaryValue.parseBase64("Zm9"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        // Disallowed binary casts -> XPTY0004
        assertThatThrownBy(() -> XdmCoercion.castAs(b64, AtomicType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> XdmCoercion.castAs(hex, AtomicType.ANY_URI))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Odd length hex -> FORG0001
        assertThatThrownBy(() -> BinaryValue.parseHex("0aF"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
    }

    @Test
    void testGregorianAndStrictNumericCasts() {
        GregorianValue gy = GregorianValue.parse("2026+00:00", AtomicType.G_YEAR);
        assertThat(gy.stringValue()).isEqualTo("2026Z");
        GregorianValue gmd = GregorianValue.parse("--02-29Z", AtomicType.G_MONTH_DAY);
        assertThat(gmd.stringValue()).isEqualTo("--02-29Z");

        assertThatThrownBy(() -> GregorianValue.parse("0000", AtomicType.G_YEAR))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> GregorianValue.parse("02026", AtomicType.G_YEAR))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> GregorianValue.parse("--02-30", AtomicType.G_MONTH_DAY))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");

        // Strict numeric lexical checks & FOCA0002
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("1.0d"), AtomicType.DOUBLE))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("1.0f"), AtomicType.FLOAT))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThat(XdmCoercion.castAs(StringValue.of("+INF"), AtomicType.DOUBLE))
                .isEqualTo(DoubleValue.of(Double.POSITIVE_INFINITY));
        assertThat(XdmCoercion.castAs(StringValue.of("+INF"), AtomicType.FLOAT))
                .isEqualTo(FloatValue.of(Float.POSITIVE_INFINITY));
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("+NaN"), AtomicType.DOUBLE))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> XdmCoercion.castAs(StringValue.of("1e2"), AtomicType.DECIMAL))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> XdmCoercion.castAs(DoubleValue.NaN, AtomicType.INTEGER))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0002");
        assertThatThrownBy(() -> XdmCoercion.castAs(FloatValue.of(Float.POSITIVE_INFINITY), AtomicType.DECIMAL))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0002");

        // Numeric -> Boolean and disallowed float -> anyURI
        assertThat(XdmCoercion.castAs(DoubleValue.of(3.0), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.TRUE);
        assertThat(XdmCoercion.castAs(DoubleValue.NaN, AtomicType.BOOLEAN)).isEqualTo(BooleanValue.FALSE);
        assertThat(XdmCoercion.castAs(FloatValue.of(-0.0f), AtomicType.BOOLEAN)).isEqualTo(BooleanValue.FALSE);
        assertThatThrownBy(() -> XdmCoercion.castAs(FloatValue.of(1.0f), AtomicType.ANY_URI))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
    }

    @Test
    void testSealedHierarchyAndExhaustiveEbvAndAtomize() {
        assertThat(Sequence.class.isSealed()).isTrue();
        assertThat(Item.class.isSealed()).isTrue();
        assertThat(AtomicItem.class.isSealed()).isTrue();
        assertThat(XdmNode.class.isSealed()).isTrue();
        assertThat(FunctionItem.class.isSealed()).isFalse();
        assertThat(XPathException.class.isSealed()).isTrue();
        assertThat(Modifier.isFinal(StaticError.class.getModifiers())).isTrue();
        assertThat(Modifier.isFinal(DynamicError.class.getModifiers())).isTrue();
        assertThat(Modifier.isFinal(TypeError.class.getModifiers())).isTrue();

        assertThat(XdmCoercion.effectiveBooleanValue(null)).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(AnyUriValue.of(""))).isFalse();
        assertThat(XdmCoercion.effectiveBooleanValue(AnyUriValue.of("urn:x"))).isTrue();
        assertThat(XdmCoercion.effectiveBooleanValue(CompositeSequence.of(StringValue.of("a")))).isTrue();
        assertThatThrownBy(() -> XdmCoercion.effectiveBooleanValue((FunctionItem) args -> Sequence.empty()))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0006");
        assertThatThrownBy(() -> XdmCoercion.effectiveBooleanValue(new AbstractVariableSequence("v")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE3052");

        Sequence nestedArr = ArrayItem.of(IntegerValue.of(1), StringValue.of("x"));
        assertThat(XdmCoercion.atomize(nestedArr)).isEqualTo(Sequence.of(IntegerValue.of(1), StringValue.of("x")));
        assertThatThrownBy(() -> XdmCoercion.atomize((FunctionItem) args -> Sequence.empty()))
                .isInstanceOf(TypeError.class).hasMessageContaining("FOTY0013");
    }
}

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NodeSequenceTest {

    @Test
    void testExact64BitAndBigIntegerCasting() {
        // > 2^53 (9007199254740992) must not lose lower bits via double conversion
        Item largeLong = NodeSequence.castStringToTargetType("9007199254740993", "xs:integer");
        assertThat(largeLong).isInstanceOf(IntegerValue.class);
        assertThat(((IntegerItem) largeLong).asBigInteger()).isEqualTo(new BigInteger("9007199254740993"));

        Item maxLong = NodeSequence.castStringToTargetType(Long.toString(Long.MAX_VALUE), "xs:long");
        assertThat(maxLong).isEqualTo(IntegerValue.of(Long.MAX_VALUE));

        Item minLong = NodeSequence.castStringToTargetType(Long.toString(Long.MIN_VALUE), "xs:long");
        assertThat(minLong).isEqualTo(IntegerValue.of(Long.MIN_VALUE));

        // > Long.MAX_VALUE -> BigIntegerValue
        String huge = "123456789012345678901234567890";
        Item bigInt = NodeSequence.castStringToTargetType(" " + huge + " ", "xs:integer");
        assertThat(bigInt).isInstanceOf(BigIntegerValue.class);
        assertThat(((IntegerItem) bigInt).asBigInteger()).isEqualTo(new BigInteger(huge));

        String negHuge = "-99999999999999999999999999";
        Item negBigInt = NodeSequence.castStringToTargetType(negHuge, "xs:negativeInteger");
        assertThat(negBigInt).isInstanceOf(BigIntegerValue.class);
        assertThat(((IntegerItem) negBigInt).asBigInteger()).isEqualTo(new BigInteger(negHuge));

        // unsignedLong up to 2^64 - 1
        String uLongMax = "18446744073709551615";
        Item uLongItem = NodeSequence.castStringToTargetType(uLongMax, "xs:unsignedLong");
        assertThat(((IntegerItem) uLongItem).asBigInteger()).isEqualTo(new BigInteger(uLongMax));
    }

    @Test
    void testNodeSequenceAtomizeExactInteger() {
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        int root = builder.startElement("num");
        builder.addText("9007199254740993");
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        NodeSequence seq = NodeSequence.of(store, new int[]{root}, 1);
        Sequence atomized = seq.atomize("xs:integer");
        assertThat(atomized.size()).isEqualTo(1);
        assertThat(atomized.head()).isInstanceOf(IntegerItem.class);
        assertThat(((IntegerItem) atomized.head()).asBigInteger()).isEqualTo(new BigInteger("9007199254740993"));
    }

    @Test
    void testInvalidIntegerAndSubtypeBoundsThrowFORG0001() {
        String[] invalidIntegers = {"abc", "1.5", "1e5", "", "   ", "+", "-", "12 34"};
        for (String s : invalidIntegers) {
            assertThatThrownBy(() -> NodeSequence.castStringToTargetType(s, "xs:integer"))
                    .as("Expected FORG0001 for '" + s + "' as xs:integer")
                    .isInstanceOf(XsltDynamicError.class)
                    .hasMessageContaining("FORG0001");
        }

        // Subtype range violations
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("2147483648", "xs:int"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("32768", "xs:short"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("128", "xs:byte"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("-1", "xs:nonNegativeInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("0", "xs:positiveInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("1", "xs:nonPositiveInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("0", "xs:negativeInteger"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("18446744073709551616", "xs:unsignedLong"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("9223372036854775808", "xs:long"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("4294967296", "xs:unsignedInt"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("65536", "xs:unsignedShort"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("256", "xs:unsignedByte"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");

        // Other invalid lexical values must propagate FORG0001 instead of falling back to UntypedAtomic
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-decimal", "xs:decimal"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-double", "xs:double"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
        assertThatThrownBy(() -> NodeSequence.castStringToTargetType("not-a-float", "xs:float"))
                .isInstanceOf(XsltDynamicError.class).hasMessageContaining("FORG0001");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class XdmKeyIndexTest {

    @Test
    void testFindPutAndNanBehavior() {
        // nanEqualsNan = true (distinct-values / group-by)
        XdmKeyIndex<String> groupIdx = new XdmKeyIndex<>(CodepointCollation.INSTANCE, true);
        assertThat(groupIdx.isEmpty()).isTrue();
        assertThat(groupIdx.putSingle(FloatValue.NaN, "first-nan")).isNull();
        assertThat(groupIdx.findSingle(DoubleValue.NaN)).isEqualTo("first-nan");
        assertThat(groupIdx.putSingle(DoubleValue.NaN, "updated-nan")).isEqualTo("first-nan");
        assertThat(groupIdx.values()).containsExactly("updated-nan");

        // Float / decimal boundary in putSingle & findSingle
        assertThat(groupIdx.putSingle(DecimalValue.of("0.1"), "dec")).isNull();
        assertThat(groupIdx.findSingle(FloatValue.of(0.1f))).isEqualTo("dec");
        assertThat(groupIdx.putSingle(IntegerValue.of(16777217L), "int")).isNull();
        assertThat(groupIdx.findSingle(FloatValue.of(16777216.0f))).isEqualTo("int");
        assertThat(groupIdx.size()).isEqualTo(3);

        // nanEqualsNan = false (xsl:key)
        XdmKeyIndex<String> keyIdx = new XdmKeyIndex<>(HtmlAsciiCaseInsensitiveCollation.INSTANCE, false);
        assertThat(keyIdx.putSingle(DoubleValue.NaN, "nan-1")).isNull();
        assertThat(keyIdx.findSingle(DoubleValue.NaN)).isNull();
        assertThat(keyIdx.findSingle(FloatValue.NaN)).isNull();
        assertThat(keyIdx.findOrComputeSingle(FloatValue.NaN, k -> "nan-2")).isEqualTo("nan-2");
        assertThat(keyIdx.findSingle(FloatValue.NaN)).isNull();

        assertThat(keyIdx.putSingle(AnyUriValue.of("KEY"), "v1")).isNull();
        assertThat(keyIdx.findSingle(StringValue.of("key"))).isEqualTo("v1");

        // Composite keys with nanEqualsNan = false vs true
        Sequence compWithNan = Sequence.of(StringValue.of("a"), DoubleValue.NaN);
        assertThat(keyIdx.putComposite(compWithNan, "c-nan")).isNull();
        assertThat(keyIdx.findComposite(compWithNan)).isNull();

        Sequence compNormal1 = Sequence.of(AnyUriValue.of("Abc"), IntegerValue.of(16777217L));
        Sequence compNormal2 = Sequence.of(StringValue.of("abc"), FloatValue.of(16777216.0f));
        assertThat(keyIdx.putComposite(compNormal1, "c1")).isNull();
        assertThat(keyIdx.findComposite(compNormal2)).isEqualTo("c1");
        assertThat(keyIdx.putComposite(compNormal2, "c2")).isEqualTo("c1");
        assertThat(keyIdx.findComposite(compNormal1)).isEqualTo("c2");
    }

    @Test
    void testAtomicEqualityNanToggle() {
        assertThat(XdmKeyEquality.atomicItemsEqual(FloatValue.NaN, FloatValue.NaN, CodepointCollation.INSTANCE, true)).isTrue();
        assertThat(XdmKeyEquality.atomicItemsEqual(FloatValue.NaN, DoubleValue.NaN, CodepointCollation.INSTANCE, true)).isTrue();
        assertThat(XdmKeyEquality.atomicItemsEqual(FloatValue.NaN, FloatValue.NaN, CodepointCollation.INSTANCE, false)).isFalse();
        assertThat(XdmKeyEquality.atomicItemsEqual(FloatValue.NaN, DoubleValue.NaN, CodepointCollation.INSTANCE, false)).isFalse();
    }
}

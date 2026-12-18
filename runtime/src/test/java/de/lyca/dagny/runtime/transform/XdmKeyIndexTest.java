// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void testCompactNoInsertionOrderIntSlotAndFloatFallback() {
        XdmKeyIndex<List<Integer>> idx = new XdmKeyIndex<>(CodepointCollation.INSTANCE, false, false);
        assertThat(idx.isEmpty()).isTrue();
        assertThatThrownBy(idx::values).isInstanceOf(UnsupportedOperationException.class);

        XdmKeyIndex.IntPairFactory<List<Integer>> promoter = (a, b) -> {
            List<Integer> list = new ArrayList<>();
            list.add(a);
            list.add(b);
            return list;
        };
        XdmKeyIndex.IntValueAppender<List<Integer>> appender = List::add;

        // First hit stored inline without container promotion
        idx.addIntSingle(StringValue.of("sku-1"), 42, promoter, appender);
        assertThat(idx.size()).isEqualTo(1);
        XdmKeyIndex.Slot<List<Integer>> slot1 = idx.findSingleSlot(StringValue.of("sku-1"));
        assertThat(slot1).isNotNull();
        assertThat(slot1.hasValue()).isFalse();
        assertThat(slot1.intValue()).isEqualTo(42);

        // Duplicate intVal does not promote
        idx.addIntSingle(StringValue.of("sku-1"), 42, promoter, appender);
        assertThat(slot1.hasValue()).isFalse();
        assertThat(slot1.intValue()).isEqualTo(42);

        // Distinct second & third hits promote to container
        idx.addIntSingle(StringValue.of("sku-1"), 99, promoter, appender);
        idx.addIntSingle(StringValue.of("sku-1"), 123, promoter, appender);
        assertThat(slot1.hasValue()).isTrue();
        assertThat(slot1.value()).containsExactly(42, 99, 123);

        // NaN with nanEqualsNan=false is not indexed
        idx.addIntSingle(DoubleValue.NaN, 7, promoter, appender);
        assertThat(idx.findSingleSlot(DoubleValue.NaN)).isNull();
        assertThat(idx.size()).isEqualTo(1);

        // Float/decimal/integer rounding boundary works with entries == null (primaryBuckets scan)
        idx.addIntSingle(IntegerValue.of(16777217L), 500, promoter, appender);
        XdmKeyIndex.Slot<List<Integer>> floatHit = idx.findSingleSlot(FloatValue.of(16777216.0f));
        assertThat(floatHit).isNotNull();
        assertThat(floatHit.hasValue()).isFalse();
        assertThat(floatHit.intValue()).isEqualTo(500);

        // Composite inline single hit and promotion
        Sequence compKey = Sequence.of(StringValue.of("c"), DecimalValue.of("0.1"));
        idx.addIntComposite(compKey, 10, promoter, appender);
        XdmKeyIndex.Slot<List<Integer>> compSlot = idx.findCompositeSlot(Sequence.of(StringValue.of("c"), FloatValue.of(0.1f)));
        assertThat(compSlot).isNotNull();
        assertThat(compSlot.hasValue()).isFalse();
        assertThat(compSlot.intValue()).isEqualTo(10);

        idx.addIntComposite(compKey, 20, promoter, appender);
        assertThat(compSlot.hasValue()).isTrue();
        assertThat(compSlot.value()).containsExactly(10, 20);
    }

    @Test
    void testPresizedCodepointFastPathHashCollisionsAndCrossTypeStringKeys() {
        XdmKeyIndex<List<Integer>> idx = new XdmKeyIndex<>(CodepointCollation.INSTANCE, false, false, 128);
        XdmKeyIndex.IntPairFactory<List<Integer>> promoter = (a, b) -> {
            List<Integer> list = new ArrayList<>();
            list.add(a);
            list.add(b);
            return list;
        };
        XdmKeyIndex.IntValueAppender<List<Integer>> appender = List::add;

        // "AaAa", "BBBB", "AaBB", "BBAa" all share the exact same String.hashCode()
        idx.addIntSingle(UntypedAtomic.of("AaAa"), 1, promoter, appender);
        idx.addIntSingle(StringValue.of("BBBB"), 2, promoter, appender);
        idx.addIntSingle(AnyUriValue.of("AaBB"), 3, promoter, appender);
        idx.addIntSingle(new DoeStringValue("BBAa"), 4, promoter, appender);
        assertThat(idx.size()).isEqualTo(4);

        // Cross-type matching on the same codepoint-collation hash bucket
        idx.addIntSingle(StringValue.of("AaAa"), 11, promoter, appender);
        idx.addIntSingle(UntypedAtomic.of("BBBB"), 22, promoter, appender);
        idx.addIntSingle(UntypedAtomic.of("AaBB"), 33, promoter, appender);
        idx.addIntSingle(StringValue.of("BBAa"), 44, promoter, appender);
        assertThat(idx.size()).isEqualTo(4);

        assertThat(idx.findSingleSlot(AnyUriValue.of("AaAa")).value()).containsExactly(1, 11);
        assertThat(idx.findSingleSlot(UntypedAtomic.of("BBBB")).value()).containsExactly(2, 22);
        assertThat(idx.findSingleSlot(StringValue.of("AaBB")).value()).containsExactly(3, 33);
        assertThat(idx.findSingleSlot(UntypedAtomic.of("BBAa")).value()).containsExactly(4, 44);
    }
}

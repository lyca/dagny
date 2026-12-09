// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.grouping;

import de.lyca.dagny.runtime.collation.CodepointCollation;
import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.collation.HtmlAsciiCaseInsensitiveCollation;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.transform.CompilerServices;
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
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.TimeValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

class GroupingRuntimeTest {

    private static final Collation CODEPOINT = CodepointCollation.INSTANCE;
    private static final Collation CASE_INSENSITIVE = HtmlAsciiCaseInsensitiveCollation.INSTANCE;

    @Test
    void testFloatDoubleRoundingBoundariesAndNaN() {
        // 16777217 (2^24 + 1) rounds to even 16777216.0f when promoted to xs:float
        FloatValue f24 = FloatValue.of(16777216.0f);
        IntegerValue int24Plus1 = IntegerValue.of(16777217L);
        assertThat(GroupingRuntime.groupingItemsMatch(f24, int24Plus1, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(int24Plus1, f24, CODEPOINT)).isTrue();

        // Double-rounding trap: 16777217.0000000000000001 rounds directly to 16777218.0f,
        // whereas double-rounding via double would erroneously yield 16777216.0f.
        DecimalValue aboveMidpoint = DecimalValue.of("16777217.0000000000000001");
        FloatValue f24Plus2 = FloatValue.of(16777218.0f);
        assertThat(GroupingRuntime.groupingItemsMatch(f24, aboveMidpoint, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(aboveMidpoint, f24, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(f24Plus2, aboveMidpoint, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(aboveMidpoint, f24Plus2, CODEPOINT)).isTrue();

        // Double-rounding trap near 1.0f midpoint (1 + 2^-24 + 1e-30)
        DecimalValue nearOneMidpoint = DecimalValue.of("1.000000059604644775390625000001");
        assertThat(GroupingRuntime.groupingItemsMatch(FloatValue.of(1.0f), nearOneMidpoint, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(FloatValue.of(Math.nextUp(1.0f)), nearOneMidpoint, CODEPOINT)).isTrue();

        // Double-rounding trap for 64-bit integer > 2^53: 2^53 + 2^29 + 1 = 9007199791611905
        long intMidPlusOne = (1L << 53) + (1L << 29) + 1L;
        FloatValue fPow53 = FloatValue.of((float) (1L << 53));
        FloatValue fPow53Next = FloatValue.of(Math.nextUp((float) (1L << 53)));
        assertThat(GroupingRuntime.groupingItemsMatch(fPow53, IntegerValue.of(intMidPlusOne), CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(fPow53Next, IntegerValue.of(intMidPlusOne), CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(fPow53Next, BigIntegerValue.of(BigInteger.valueOf(intMidPlusOne)), CODEPOINT)).isTrue();

        // Double vs integer preserves 53-bit precision
        assertThat(GroupingRuntime.groupingItemsMatch(DoubleValue.of(16777216.0), int24Plus1, CODEPOINT)).isFalse();

        // NaN matches NaN across xs:float and xs:double per XSLT 3.0 §14.3
        assertThat(GroupingRuntime.groupingItemsMatch(FloatValue.NaN, DoubleValue.NaN, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(DoubleValue.NaN, FloatValue.NaN, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(FloatValue.NaN, FloatValue.ZERO, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(DoubleValue.NaN, IntegerValue.ZERO, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(FloatValue.of(-0.0f), FloatValue.ZERO, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(DoubleValue.of(-0.0), IntegerValue.ZERO, CODEPOINT)).isTrue();
    }

    @Test
    void testStringCompatibleAndAnyUriWithCollation() {
        AnyUriValue uri = AnyUriValue.of("abc");
        StringValue str = StringValue.of("abc");
        UntypedAtomic untyped = UntypedAtomic.of("abc");
        DoeStringValue doe = DoeStringValue.of("abc");

        assertThat(GroupingRuntime.groupingItemsMatch(uri, str, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(uri, untyped, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(uri, doe, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(str, untyped, CODEPOINT)).isTrue();

        AnyUriValue upperUri = AnyUriValue.of("ABC");
        assertThat(GroupingRuntime.groupingItemsMatch(upperUri, str, CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(upperUri, str, CASE_INSENSITIVE)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(upperUri, untyped, CASE_INSENSITIVE)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(upperUri, AnyUriValue.of("abc"), CASE_INSENSITIVE)).isTrue();
    }

    @Test
    void testGregorianAndTemporalWithImplicitTimezone() {
        GregorianValue yNoTz = GregorianValue.parse("2025", AtomicType.G_YEAR);
        GregorianValue yUtc = GregorianValue.parse("2025Z", AtomicType.G_YEAR);
        GregorianValue md = GregorianValue.parse("--05-01", AtomicType.G_MONTH_DAY);
        GregorianValue mdSame = GregorianValue.parse("--05-01", AtomicType.G_MONTH_DAY);
        GregorianValue mdMinus12 = GregorianValue.parse("--03-01-12:00", AtomicType.G_MONTH_DAY);
        GregorianValue mdPlus12 = GregorianValue.parse("--03-02+12:00", AtomicType.G_MONTH_DAY);

        Controller utcController = new Controller();
        utcController.setDynamicContext(DynamicContext.of(OffsetDateTime.now(ZoneOffset.UTC), ZoneOffset.UTC, null));
        utcController.run(() -> {
            assertThat(GroupingRuntime.groupingItemsMatch(yNoTz, yUtc, CODEPOINT)).isTrue();
            assertThat(GroupingRuntime.groupingItemsMatch(md, mdSame, CODEPOINT)).isTrue();
            assertThat(GroupingRuntime.groupingItemsMatch(mdMinus12, mdPlus12, CODEPOINT)).isTrue();
            assertThat(GroupingRuntime.groupingItemsMatch(yNoTz, md, CODEPOINT)).isFalse();
        });

        Controller plusTwoController = new Controller();
        plusTwoController.setDynamicContext(DynamicContext.of(OffsetDateTime.now(ZoneOffset.ofHours(2)), ZoneOffset.ofHours(2), null));
        plusTwoController.run(() -> {
            assertThat(GroupingRuntime.groupingItemsMatch(yNoTz, yUtc, CODEPOINT)).isFalse();
            assertThat(GroupingRuntime.groupingItemsMatch(
                    GregorianValue.parse("2025+02:00", AtomicType.G_YEAR), yNoTz, CODEPOINT)).isTrue();
        });

        assertThat(GroupingRuntime.groupingItemsMatch(
                DateTimeValue.of("2025-01-01T00:00:00Z"),
                DateTimeValue.of("2025-01-01T01:00:00+01:00"),
                CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(
                DateValue.of("2025-05-01Z"),
                DateValue.of("2025-05-01+00:00"),
                CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(
                TimeValue.of("18:15:00-05:00"),
                TimeValue.of("23:15:00Z"),
                CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(
                DurationValue.parse("P1Y", AtomicType.DURATION),
                DurationValue.parse("P12M", AtomicType.YEAR_MONTH_DURATION),
                CODEPOINT)).isTrue();
    }

    @Test
    void testBinaryQNameBooleanAndIncompatibleTypes() {
        BinaryValue hexUpper = BinaryValue.parseHex("0FB7");
        BinaryValue hexLower = BinaryValue.parseHex("0fb7");
        BinaryValue b64 = BinaryValue.parseBase64("D7c=");
        BinaryValue b64Same = BinaryValue.ofBase64(new byte[]{0x0F, (byte) 0xB7});

        assertThat(GroupingRuntime.groupingItemsMatch(hexUpper, hexLower, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(b64, b64Same, CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(hexUpper, b64, CODEPOINT)).isFalse();

        assertThat(GroupingRuntime.groupingItemsMatch(
                QNameValue.of("a", "urn:ns", "local"),
                QNameValue.of("b", "urn:ns", "local"),
                CODEPOINT)).isTrue();
        assertThat(GroupingRuntime.groupingItemsMatch(BooleanValue.TRUE, BooleanValue.TRUE, CODEPOINT)).isTrue();

        // Incompatible types must not match and must not throw XPTY0004
        assertThat(GroupingRuntime.groupingItemsMatch(IntegerValue.of(1), StringValue.of("1"), CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(IntegerValue.of(1), UntypedAtomic.of("1"), CODEPOINT)).isFalse();
        assertThat(GroupingRuntime.groupingItemsMatch(BooleanValue.TRUE, StringValue.of("true"), CODEPOINT)).isFalse();

        // Composite sequence key matching
        Sequence composite1 = Sequence.of(AnyUriValue.of("k"), FloatValue.NaN, hexUpper);
        Sequence composite2 = Sequence.of(StringValue.of("k"), DoubleValue.NaN, hexLower);
        assertThat(GroupingRuntime.groupingKeysMatch(composite1, composite2, CODEPOINT)).isTrue();
    }

    @Test
    void testGroupingKeyIndexMixedTypeBucketEquivalence() {
        GroupingKeyIndex numericIdx = new GroupingKeyIndex(CODEPOINT);
        GroupingRuntime.GroupRecord ones = numericIdx.findOrCreateSingle(IntegerValue.of(1));
        assertThat(numericIdx.findOrCreateSingle(DecimalValue.of("1.0"))).isSameAs(ones);
        assertThat(numericIdx.findOrCreateSingle(DoubleValue.of(1.0e0))).isSameAs(ones);
        assertThat(numericIdx.findOrCreateSingle(FloatValue.of(1.0f))).isSameAs(ones);

        GroupingRuntime.GroupRecord zeros = numericIdx.findOrCreateSingle(DoubleValue.of(-0.0));
        assertThat(numericIdx.findOrCreateSingle(IntegerValue.ZERO)).isSameAs(zeros);
        assertThat(numericIdx.findOrCreateSingle(DoubleValue.ZERO)).isSameAs(zeros);
        assertThat(numericIdx.findOrCreateSingle(FloatValue.of(-0.0f))).isSameAs(zeros);

        GroupingRuntime.GroupRecord nans = numericIdx.findOrCreateSingle(FloatValue.NaN);
        assertThat(numericIdx.findOrCreateSingle(DoubleValue.NaN)).isSameAs(nans);

        // Rounding boundary in both insertion orders
        GroupingRuntime.GroupRecord intFirst = numericIdx.findOrCreateSingle(IntegerValue.of(16777217L));
        assertThat(numericIdx.findOrCreateSingle(FloatValue.of(16777216.0f))).isSameAs(intFirst);
        GroupingRuntime.GroupRecord fltFirst = numericIdx.findOrCreateSingle(FloatValue.of(16777218.0f));
        assertThat(numericIdx.findOrCreateSingle(DecimalValue.of("16777217.0000000000000001"))).isSameAs(fltFirst);

        // Distinct non-numeric types in same index
        GroupingRuntime.GroupRecord dt = numericIdx.findOrCreateSingle(DateTimeValue.of("2025-01-01T12:00:00Z"));
        assertThat(numericIdx.findOrCreateSingle(DateTimeValue.of("2025-01-01T14:00:00+02:00"))).isSameAs(dt);
        GroupingRuntime.GroupRecord hex = numericIdx.findOrCreateSingle(BinaryValue.parseHex("0FB7"));
        assertThat(numericIdx.findOrCreateSingle(BinaryValue.parseHex("0fb7"))).isSameAs(hex);
        GroupingRuntime.GroupRecord dur = numericIdx.findOrCreateSingle(DurationValue.parse("P1Y", AtomicType.DURATION));
        assertThat(numericIdx.findOrCreateSingle(DurationValue.parse("P12M", AtomicType.YEAR_MONTH_DURATION))).isSameAs(dur);
        GroupingRuntime.GroupRecord qn = numericIdx.findOrCreateSingle(QNameValue.of("p1", "urn:x", "n"));
        assertThat(numericIdx.findOrCreateSingle(QNameValue.of("p2", "urn:x", "n"))).isSameAs(qn);

        // Order of first appearance preserved
        assertThat(numericIdx.groups()).containsExactly(ones, zeros, nans, intFirst, fltFirst, dt, hex, dur, qn);

        // Collations: html-ascii-case-insensitive, UCA, and custom Collation without collationKey()
        GroupingKeyIndex ciIdx = new GroupingKeyIndex(CASE_INSENSITIVE);
        GroupingRuntime.GroupRecord ciGrp = ciIdx.findOrCreateSingle(AnyUriValue.of("Abc"));
        assertThat(ciIdx.findOrCreateSingle(StringValue.of("abc"))).isSameAs(ciGrp);
        assertThat(ciIdx.findOrCreateSingle(UntypedAtomic.of("ABC"))).isSameAs(ciGrp);

        Collation ucaPrimary = CollationRegistry.getCollation(CollationRegistry.UCA_BASE_URI + "?strength=primary");
        GroupingKeyIndex ucaIdx = new GroupingKeyIndex(ucaPrimary);
        GroupingRuntime.GroupRecord ucaGrp = ucaIdx.findOrCreateSingle(AnyUriValue.of("Cafe"));
        assertThat(ucaIdx.findOrCreateSingle(StringValue.of("café"))).isSameAs(ucaGrp);

        Collation customNoKeyCollation = new Collation() {
            @Override public String uri() { return "urn:test:custom-no-key"; }
            @Override public int compare(String s1, String s2) {
                return s1.toLowerCase(Locale.ROOT).compareTo(s2.toLowerCase(Locale.ROOT));
            }
            @Override public boolean contains(String s, String sub) { return false; }
            @Override public boolean startsWith(String s, String p) { return false; }
            @Override public boolean endsWith(String s, String suf) { return false; }
            @Override public String substringBefore(String s, String sub) { return ""; }
            @Override public String substringAfter(String s, String sub) { return ""; }
            @Override public int indexOf(String s, String sub) { return -1; }
            @Override public byte[] getCollationKey(String s) { return null; }
        };
        GroupingKeyIndex customIdx = new GroupingKeyIndex(customNoKeyCollation);
        GroupingRuntime.GroupRecord c1 = customIdx.findOrCreateSingle(StringValue.of("Alpha"));
        GroupingRuntime.GroupRecord c2 = customIdx.findOrCreateSingle(StringValue.of("Beta"));
        assertThat(customIdx.findOrCreateSingle(AnyUriValue.of("ALPHA"))).isSameAs(c1);
        assertThat(customIdx.findOrCreateSingle(UntypedAtomic.of("beta"))).isSameAs(c2);
        assertThat(customIdx.groups()).containsExactly(c1, c2);

        // Composite keys including float rounding boundary and empty sequence
        GroupingKeyIndex compIdx = new GroupingKeyIndex(CASE_INSENSITIVE);
        GroupingRuntime.GroupRecord comp1 = compIdx.findOrCreateComposite(
                Sequence.of(AnyUriValue.of("Abc"), IntegerValue.of(16777217L), BinaryValue.parseHex("0FB7")));
        assertThat(compIdx.findOrCreateComposite(
                Sequence.of(StringValue.of("abc"), FloatValue.of(16777216.0f), BinaryValue.parseHex("0fb7"))))
                .isSameAs(comp1);
        GroupingRuntime.GroupRecord compEmpty = compIdx.findOrCreateComposite(Sequence.empty());
        assertThat(compIdx.findOrCreateComposite(Sequence.empty())).isSameAs(compEmpty);
        assertThat(compIdx.groups()).containsExactly(comp1, compEmpty);
    }

    @Test
    void testScale50kUniqueKeysSingleAndCompositeUnderTwoSeconds() {
        final int count = 50_000;
        FlatNodeStoreBuilder builder = FlatNodeStore.builder();
        builder.startDocument();
        builder.startElement("root");
        int[] expectedIds = new int[count];
        for (int i = 0; i < count; i++) {
            expectedIds[i] = builder.startElement("item");
            builder.endElement();
        }
        builder.endElement();
        builder.endDocument();
        FlatNodeStore store = builder.build();

        Object selectAst = new Object();
        Object singleKeyAst = new Object();
        Object compositeKeyAst = new Object();

        Controller.XPathEvaluatorBridge bridge = (ast, s, ctxNode, pos, last, vars) -> {
            if (ast == selectAst) {
                return de.lyca.dagny.runtime.xdm.NodeSequence.of(store, expectedIds, count);
            }
            int idx = pos - 1;
            if (ast == singleKeyAst) {
                return StringValue.of("key-" + idx);
            }
            if (ast == compositeKeyAst) {
                return Sequence.of(IntegerValue.of(idx), StringValue.of("part-" + (idx & 0xFF)));
            }
            return Sequence.empty();
        };

        Controller controller = new Controller(new CompilerServices(bridge, null, null, null, null, null));

        long t0 = System.nanoTime();
        GroupExecutionState singleState = GroupingRuntime.prepareForEachGroup(
                controller, store, 0, selectAst, singleKeyAst, null, null, null,
                null, CodepointCollation.URI, false, null, null, null);
        long singleMs = (System.nanoTime() - t0) / 1_000_000L;

        assertThat(singleState.groupCount()).isEqualTo(count);
        assertThat(singleState.getGroupInitialNode(0)).isEqualTo(expectedIds[0]);
        assertThat(singleState.getGroupInitialNode(count - 1)).isEqualTo(expectedIds[count - 1]);
        assertThat(singleMs).isLessThan(2_000L);

        long t1 = System.nanoTime();
        GroupExecutionState compositeState = GroupingRuntime.prepareForEachGroup(
                controller, store, 0, selectAst, compositeKeyAst, null, null, null,
                null, CodepointCollation.URI, true, null, null, null);
        long compositeMs = (System.nanoTime() - t1) / 1_000_000L;

        assertThat(compositeState.groupCount()).isEqualTo(count);
        assertThat(compositeState.getGroupInitialNode(0)).isEqualTo(expectedIds[0]);
        assertThat(compositeState.getGroupInitialNode(count - 1)).isEqualTo(expectedIds[count - 1]);
        assertThat(compositeMs).isLessThan(2_000L);
    }
}

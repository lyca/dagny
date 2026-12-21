// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.type.TypedFunctionTest;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TypeValidatorTest {

    @Test
    void matchesTreatAsCastAndNameValidation() {
        assertThat(TypeValidator.matchesSequenceType(null, IntegerValue.of(1), SequenceType.INTEGER)).isTrue();
        assertThat(TypeValidator.matchesSequenceType(null, null, null)).isTrue();
        assertThat(TypeValidator.treatAs(null, IntegerValue.of(5), SequenceType.INTEGER)).isEqualTo(IntegerValue.of(5));
        assertThatThrownBy(() -> TypeValidator.treatAs(null, StringValue.of("x"), SequenceType.INTEGER))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XPDY0050");

        assertThat(TypeValidator.isNumericUnionType(null)).isFalse();
        assertThat(TypeValidator.isNumericUnionType("xs:numeric")).isTrue();
        assertThat(TypeValidator.isNumericUnionType("xsd:numeric")).isTrue();
        assertThat(TypeValidator.isNumericUnionType("Q{http://www.w3.org/2001/XMLSchema}numeric")).isTrue();
        assertThat(TypeValidator.isNumericUnionType("xs:string")).isFalse();

        assertThat(TypeValidator.resolveCastAtomicType("xs:integer")).isEqualTo(AtomicType.INTEGER);
        assertThat(TypeValidator.resolveCastAtomicType("xs:unsignedShort")).isEqualTo(AtomicType.INTEGER);
        assertThat(TypeValidator.resolveCastAtomicType("xs:NCName")).isEqualTo(AtomicType.STRING);
        assertThatThrownBy(() -> TypeValidator.resolveCastAtomicType("xs:NOTATION"))
                .isInstanceOf(StaticError.class).hasMessageContaining("XPST0080");
        assertThatThrownBy(() -> TypeValidator.resolveCastAtomicType("xs:doesNotExist"))
                .isInstanceOf(StaticError.class).hasMessageContaining("XPST0051");

        assertThat(TypeValidator.castAs(null, StringValue.of("42"), "xs:integer", false)).isEqualTo(IntegerValue.of(42));
        assertThat(TypeValidator.castableAs(null, StringValue.of("42"), "xs:integer", false)).isTrue();
        assertThat(TypeValidator.castToAtomicType(null, StringValue.of("7"), AtomicType.INTEGER, false)).isEqualTo(IntegerValue.of(7));
        assertThat(TypeValidator.castableAsAtomicType(null, StringValue.of("7"), AtomicType.INTEGER, false)).isTrue();
        assertThat(TypeValidator.castToAtomicItemType(null, StringValue.of("9"), AtomicItemType.INTEGER, false)).isEqualTo(IntegerValue.of(9));
        assertThat(TypeValidator.castableAsAtomicItemType(null, StringValue.of("9"), AtomicItemType.INTEGER, false)).isTrue();

        assertThat(TypeValidator.isValidEQNameOrQName("Q{urn:x}local")).isTrue();
        assertThat(TypeValidator.isValidEQNameOrQName("Q{urn:x")).isFalse();
        assertThat(TypeValidator.isValidEQNameOrQName("p:local")).isTrue();
        assertThat(TypeValidator.isValidEQNameOrQName("a:b:c")).isFalse();
        assertThat(TypeValidator.isValidEQNameOrQName("")).isFalse();
        assertThat(TypeValidator.isValidQName(null)).isFalse();
        assertThat(TypeValidator.isValidQName(":bad")).isFalse();
        assertThat(TypeValidator.isValidNCName("valid_1.2-3")).isTrue();
        assertThat(TypeValidator.isValidNCName("1invalid")).isFalse();
    }

    @Test
    void validateAndCoerceParamsReturnsTemplatesAndFunctionCoercion() {
        // Param validation & coercion
        assertThat(TypeValidator.validateAndCoerceFunctionParam("p", Sequence.empty(), SequenceType.INTEGER_OPTIONAL).isEmpty()).isTrue();
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionParam("with-param $x", Sequence.empty(), SequenceType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0590");
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionParam("param $x", Sequence.empty(), SequenceType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThat(TypeValidator.validateAndCoerceFunctionParam("p", StringValue.of("http://example.com"), SequenceType.ANY_URI).head())
                .isInstanceOf(AnyUriValue.class);
        assertThat(TypeValidator.validateAndCoerceFunctionParam("p", StringValue.of("abc"), SequenceType.UNTYPED_ATOMIC).head())
                .isInstanceOf(UntypedAtomic.class);
        assertThat(TypeValidator.validateAndCoerceFunctionParam("p", StringValue.of("tok"),
                new SequenceType(AtomicItemType.NCNAME, Occurrence.EXACTLY_ONE)).head().stringValue()).isEqualTo("tok");
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionParam("p", UntypedAtomic.of("not-int"), SequenceType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Function return validation & coercion
        assertThat(TypeValidator.validateAndCoerceFunctionReturn("fn", Sequence.empty(), SequenceType.STRING_OPTIONAL).isEmpty()).isTrue();
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionReturn("xsl:evaluate", Sequence.empty(), SequenceType.STRING))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionReturn("f()", Sequence.empty(), SequenceType.STRING))
                .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0780");
        assertThat(TypeValidator.validateAndCoerceFunctionReturn("f()", IntegerValue.of(3), SequenceType.DOUBLE))
                .isEqualTo(DoubleValue.of(3.0));
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionReturn("f()", UntypedAtomic.of("bad"), SequenceType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0780");

        // TypedFunctionTest coercion wrapper
        FunctionItem rawFn = new FunctionItem() {
            @Override public int arity() { return 1; }
            @Override public QNameValue functionName() { return QNameValue.of("f"); }
            @Override public List<SequenceType> parameterTypes() { return List.of(SequenceType.DOUBLE); }
            @Override public SequenceType returnType() { return SequenceType.INTEGER; }
            @Override public Sequence invoke(List<Sequence> args) {
                return IntegerValue.of((long) ((DoubleValue) args.get(0).head()).value());
            }
        };
        SequenceType typedFnSeq = new SequenceType(
                new TypedFunctionTest(List.of(SequenceType.INTEGER), SequenceType.DOUBLE),
                Occurrence.EXACTLY_ONE);
        Sequence wrappedSeq = TypeValidator.validateAndCoerceFunctionParam("cb", rawFn, typedFnSeq);
        FunctionItem wrapped = (FunctionItem) wrappedSeq.head();
        assertThat(wrapped.arity()).isEqualTo(1);
        assertThat(wrapped.functionName()).isEqualTo(QNameValue.of("f"));
        assertThat(wrapped.parameterTypes()).containsExactly(SequenceType.INTEGER);
        assertThat(wrapped.returnType()).isEqualTo(SequenceType.DOUBLE);
        assertThat(wrapped.invoke(List.of(UntypedAtomic.of("7")))).isEqualTo(DoubleValue.of(7.0));

        Set<NodeStore> stores = new HashSet<>();
        wrapped.collectRetainedNodeStores(stores, new HashSet<>());
        assertThat(stores).isEmpty();

        assertThatThrownBy(() -> wrapped.invoke(List.of(UntypedAtomic.of("nope"))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionParam("cb", IntegerValue.of(1), typedFnSeq))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceFunctionReturn("cb", Sequence.of(rawFn, rawFn), typedFnSeq))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Template return & validateAndCoerce TextTest / EMPTY / XTDE error
        SequenceType textStar = new SequenceType(TextTest.INSTANCE, Occurrence.ZERO_OR_MORE);
        Sequence textRes = TypeValidator.validateAndCoerceTemplateReturn("t", Sequence.of(StringValue.of("hi"), UntypedAtomic.of("!")), textStar);
        assertThat(textRes.size()).isEqualTo(2);
        assertThatThrownBy(() -> TypeValidator.validateAndCoerceTemplateReturn("t", Sequence.empty(), SequenceType.INTEGER))
                .isInstanceOf(TypeError.class).hasMessageContaining("XTTE0505");

        assertThat(TypeValidator.validateAndCoerce("v", Sequence.empty(), SequenceType.EMPTY).isEmpty()).isTrue();
        assertThatThrownBy(() -> TypeValidator.validateAndCoerce("v", IntegerValue.of(1), SequenceType.EMPTY, "XTDE0999"))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE0999");
        assertThat(TypeValidator.validateAndCoerce("v", StringValue.of("txt"), textStar).size()).isEqualTo(1);
    }

    @Test
    void coerceItemAndMultiItemSequences() {
        assertThat(TypeValidator.coerceItemToType(IntegerValue.of(2), AtomicItemType.DOUBLE)).isEqualTo(DoubleValue.of(2.0));
        assertThat(TypeValidator.coerceItemToType(IntegerValue.of(2), AtomicItemType.FLOAT)).isEqualTo(FloatValue.of(2.0f));
        assertThat(TypeValidator.coerceItemToType(IntegerValue.of(2), AtomicItemType.DECIMAL)).isEqualTo(DecimalValue.of("2"));
        assertThat(TypeValidator.coerceItemToType(DoubleValue.of(5.0), AtomicItemType.INTEGER)).isEqualTo(IntegerValue.of(5));
        assertThat(TypeValidator.coerceItemToType(DecimalValue.of("6.0"), AtomicItemType.INTEGER)).isEqualTo(IntegerValue.of(6));
        assertThat(TypeValidator.coerceItemToType(DecimalValue.of("6.5"), AtomicItemType.DOUBLE)).isEqualTo(DoubleValue.of(6.5));
        assertThat(TypeValidator.coerceItemToType(DecimalValue.of("6.5"), AtomicItemType.FLOAT)).isEqualTo(FloatValue.of(6.5f));
        assertThat(TypeValidator.coerceItemToType(FloatValue.of(1.5f), AtomicItemType.DOUBLE)).isEqualTo(DoubleValue.of(1.5));
        assertThat(TypeValidator.coerceItemToType(AnyUriValue.of("urn:a"), AtomicItemType.STRING)).isEqualTo(StringValue.of("urn:a"));

        Sequence multi = Sequence.of(IntegerValue.of(1), IntegerValue.of(2));
        Sequence coerced = TypeValidator.coerceToType(multi, new SequenceType(AtomicItemType.DOUBLE, Occurrence.ZERO_OR_MORE));
        assertThat(coerced.size()).isEqualTo(2);
        assertThat(coerced.head()).isEqualTo(DoubleValue.of(1.0));

        // NodeSequence atomization coercion
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        b.startDocument();
        int el = b.startElement("", "", "n");
        b.addText("123");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();
        Sequence fromNode = TypeValidator.coerceToType(NodeSequence.of(store, new int[]{el}, 1), SequenceType.INTEGER);
        assertThat(fromNode.head()).isEqualTo(IntegerValue.of(123));
        assertThat(TypeValidator.coerceItemToType(NodeItem.of(store, el), AtomicItemType.INTEGER)).isEqualTo(IntegerValue.of(123));
    }
}

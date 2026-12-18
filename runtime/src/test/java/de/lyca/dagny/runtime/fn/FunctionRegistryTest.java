// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.transform.FunctionLookupRuntimeHelper;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionRegistryTest {

    @Test
    void testLookupStandardFunctions() {
        FunctionRegistry registry = FunctionRegistry.standard();

        // fn:concat/2
        XPathFunction concat = registry.lookup(FunctionRegistry.FN_URI, "concat", 2);
        assertThat(concat).isNotNull();
        Sequence concatResult = concat.call(new Sequence[]{StringValue.of("Hello, "), StringValue.of("World!")});
        assertThat(concatResult).isEqualTo(StringValue.of("Hello, World!"));

        // fn:not/1
        XPathFunction notFn = registry.lookup(FunctionRegistry.FN_URI, "not", 1);
        assertThat(notFn).isNotNull();
        Sequence notResult = notFn.call(new Sequence[]{BooleanValue.FALSE});
        assertThat(notResult).isEqualTo(BooleanValue.TRUE);

        // fn:count/1
        XPathFunction countFn = registry.lookup(FunctionRegistry.FN_URI, "count", 1);
        assertThat(countFn).isNotNull();
        Sequence countResult = countFn.call(new Sequence[]{Sequence.of(IntegerValue.of(10), IntegerValue.of(20))});
        assertThat(countResult).isEqualTo(IntegerValue.of(2));

        // fn:unknown/0 -> null
        assertThat(registry.lookup(FunctionRegistry.FN_URI, "unknownFn", 0)).isNull();
    }

    @Test
    void testRegisterCustomFunction() {
        FunctionRegistry registry = FunctionRegistry.standard();
        registry.register("http://example.com/custom", "doubleIt", 1, args -> {
            Item item = args[0].head();
            if (item instanceof IntegerValue iv) {
                return IntegerValue.of(iv.asLong() * 2);
            }
            return Sequence.empty();
        });

        XPathFunction custom = registry.lookup("http://example.com/custom", "doubleIt", 1);
        assertThat(custom).isNotNull();
        Sequence res = custom.call(new Sequence[]{IntegerValue.of(21)});
        assertThat(res).isEqualTo(IntegerValue.of(42));
    }

    @Test
    void testXsNumericConstructor() {
        FunctionRegistry registry = FunctionRegistry.standard();
        assertThat(registry.lookupReturnType(FunctionRegistry.XS_URI, "numeric", 1))
                .isEqualTo(SequenceType.NUMERIC_OPTIONAL);
        XPathFunction numericFn = registry.lookup(FunctionRegistry.XS_URI, "numeric", 1);
        assertThat(numericFn.call(new Sequence[]{StringValue.of("12.5e2")})).isEqualTo(DoubleValue.of(1250.0));
        assertThat(numericFn.call(new Sequence[]{IntegerValue.of(42)})).isEqualTo(IntegerValue.of(42));
        assertThat(numericFn.call(new Sequence[]{Sequence.empty()})).isEqualTo(Sequence.empty());
        assertThatThrownBy(() -> numericFn.call(new Sequence[]{StringValue.of("12.5f2")}))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FORG0001");
    }

    @Test
    void testFnQNameValidation() {
        FunctionRegistry registry = FunctionRegistry.standard();
        XPathFunction qnameFn = registry.lookup(FunctionRegistry.FN_URI, "QName", 2);
        assertThat(qnameFn).isNotNull();

        assertThat(qnameFn.call(new Sequence[]{StringValue.of(""), StringValue.of("foo")}))
                .isEqualTo(QNameValue.of("", "", "foo"));
        assertThat(qnameFn.call(new Sequence[]{StringValue.of("http://example.com"), StringValue.of("p:foo")}))
                .isEqualTo(QNameValue.of("p", "http://example.com", "foo"));

        for (Sequence[] badTypes : new Sequence[][]{
                {Sequence.empty(), Sequence.empty()},
                {IntegerValue.of(100), StringValue.of("a")},
                {StringValue.of("http://example.com"), IntegerValue.of(100)}
        }) {
            assertThatThrownBy(() -> qnameFn.call(badTypes))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XPTY0004");
        }

        for (String[] badLexical : new String[][]{
                {"", "p:a"},
                {"http://example.com", "1a"},
                {"http://example.com", " "},
                {"http://example.com", ":a"},
                {"my:qName", "http://example.com"}
        }) {
            assertThatThrownBy(() -> qnameFn.call(new Sequence[]{
                    StringValue.of(badLexical[0]), StringValue.of(badLexical[1])}))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("FOCA0002");
        }
    }

    @Test
    void testFunctionLookupEmptyUriAndContextFunctions() {
        assertThat(FunctionLookupRuntimeHelper.lookup((FunctionLookupRuntimeHelper.FocusSnapshot) null,
                QNameValue.of("", "", "round"), IntegerValue.of(1), null)).isEqualTo(Sequence.empty());
        assertThatThrownBy(() -> FunctionLookupRuntimeHelper.resolveNamedRef(
                (FunctionLookupRuntimeHelper.FocusSnapshot) null, "Q{}round", 1, null))
                .isInstanceOf(StaticError.class)
                .hasMessageContaining("XPST0017");
        assertThat(FunctionLookupRuntimeHelper.resolveNamedRef(
                (FunctionLookupRuntimeHelper.FocusSnapshot) null, "fn:round", 1, null)).isNotNull();
        assertThat(FunctionLookupRuntimeHelper.lookup((FunctionLookupRuntimeHelper.FocusSnapshot) null,
                QNameValue.of("fn", FunctionRegistry.FN_URI, "round"), IntegerValue.of(-1), null))
                .isEqualTo(Sequence.empty());
        assertThatThrownBy(() -> FunctionLookupRuntimeHelper.lookup((FunctionLookupRuntimeHelper.FocusSnapshot) null,
                Sequence.empty(), IntegerValue.of(1), null))
                .isInstanceOf(TypeError.class)
                .hasMessageContaining("XPTY0004");

        FunctionRegistry registry = FunctionRegistry.standard();
        assertThat(registry.lookup(FunctionRegistry.FN_URI, "lang", 2)).isNotNull();
        assertThat(registry.lookup(FunctionRegistry.FN_URI, "id", 2)).isNotNull();
        assertThat(registry.lookup(FunctionRegistry.FN_URI, "element-with-id", 2)).isNotNull();
        assertThat(registry.lookup(FunctionRegistry.FN_URI, "idref", 2)).isNotNull();
    }

    @Test
    void testStandardSharedIsImmutableSingletonAndStandardIsIsolatedMutableCopy() {
        FunctionRegistry shared1 = FunctionRegistry.standardShared();
        FunctionRegistry shared2 = FunctionRegistry.standardShared();
        assertThat(shared1).isSameAs(shared2);
        assertThat(shared1.lookup(FunctionRegistry.FN_URI, "concat", 2)).isNotNull();
        assertThat(shared1.lookup(FunctionRegistry.MAP_URI, "merge", 1)).isNotNull();
        assertThat(shared1.lookup(FunctionRegistry.ARRAY_URI, "size", 1)).isNotNull();

        assertThatThrownBy(() -> shared1.register("http://example.com/custom", "nope", 0, args -> Sequence.empty()))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> shared1.register(
                "http://example.com/custom", "nope", 0, args -> Sequence.empty(), SequenceType.EMPTY))
                .isInstanceOf(UnsupportedOperationException.class);

        FunctionRegistry mutable1 = FunctionRegistry.standard();
        FunctionRegistry mutable2 = FunctionRegistry.standard();
        assertThat(mutable1).isNotSameAs(shared1).isNotSameAs(mutable2);

        mutable1.register("http://example.com/custom", "onlyInMutable1", 0, args -> StringValue.of("ok"));
        assertThat(mutable1.lookup("http://example.com/custom", "onlyInMutable1", 0)).isNotNull();
        assertThat(mutable2.lookup("http://example.com/custom", "onlyInMutable1", 0)).isNull();
        assertThat(shared1.lookup("http://example.com/custom", "onlyInMutable1", 0)).isNull();
    }
}

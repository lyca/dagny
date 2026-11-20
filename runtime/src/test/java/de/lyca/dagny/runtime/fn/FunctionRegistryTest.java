package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.*;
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
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FORG0001");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.json;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JsonParserEdgeCasesTest {

    private static MapItem opts(Object... kv) {
        Map<Item, Sequence> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            Item k = kv[i] instanceof Item it ? it : StringValue.of(String.valueOf(kv[i]));
            Sequence v = kv[i + 1] instanceof Sequence s ? s : StringValue.of(String.valueOf(kv[i + 1]));
            m.put(k, v);
        }
        return MapItem.of(m);
    }

    private static FunctionItem fn(int arity, List<SequenceType> params, SequenceType ret,
                                   java.util.function.Function<List<Sequence>, Sequence> impl) {
        return new FunctionItem() {
            @Override public int arity() { return arity; }
            @Override public List<SequenceType> parameterTypes() { return params; }
            @Override public SequenceType returnType() { return ret; }
            @Override public Sequence invoke(List<Sequence> args) { return impl.apply(args); }
        };
    }

    @Test
    void testEscapesSurrogatePairsAndIsolatedSurrogatesWithEscapeAndFallback() {
        // Standard escapes + valid UTF-16 surrogate pair (\uD83D\uDE00 -> U+1F600) + literal surrogate pair
        String raw = "\"\\\"\\\\\\/\\n\\r\\t\\u0041\\uD83D\\uDE00😀\"";
        assertThat(JsonParser.parse(StringValue.of(raw)).head().stringValue())
                .isEqualTo("\"\\/\n\r\tA😀😀");

        // Non-XML control chars & isolated surrogates & U+FFFE/U+FFFF with escape=false (default -> U+FFFD)
        String invalids = "\"\\b\\f\\u0000\\u0008\\u000C\\uD83D\\u0041\\uDE00" + "\uD83D" + "x" + "\uDE00\uFFFE\"";
        assertThat(JsonParser.parse(StringValue.of(invalids)).head().stringValue())
                .isEqualTo("\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD\uFFFDA\uFFFD\uFFFDx\uFFFD\uFFFD");

        // Same escapes with escape=true retain backslash-escape forms
        MapItem escapeTrue = opts("escape", BooleanValue.TRUE);
        assertThat(JsonParser.parse(StringValue.of("\"\\\\\\b\\f\\n\\r\\t\\u0000\\u005C\\u000A\\u000D\\u0009\\uD83D\\uDE00\""), escapeTrue)
                .head().stringValue())
                .isEqualTo("\\\\\\b\\f\\n\\r\\t\\u0000\\\\\\n\\r\\t😀");
        assertThat(JsonParser.parse(StringValue.of("\"\\uD83D" + "\uDE00\""), escapeTrue).head().stringValue())
                .isEqualTo("\\uD83D\\uDE00");

        // Fallback function receives canonical escape string for invalid XML chars & control escapes
        FunctionItem fb = fn(1, List.of(SequenceType.STRING), SequenceType.STRING,
                args -> StringValue.of("[" + args.get(0).head().stringValue() + "]"));
        MapItem withFb = opts("fallback", fb);
        assertThat(JsonParser.parse(StringValue.of("\"\\b\\f\\u0000\\uD83D\""), withFb).head().stringValue())
                .isEqualTo("[\\b][\\f][\\u0000][\\uD83D]");

        // Both escape=true and fallback -> FOJS0005
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("escape", BooleanValue.TRUE, "fallback", fb)))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FOJS0005");
    }

    @Test
    void testDuplicatesLiberalNullOptionAndInputTypes() {
        // duplicates: reject (FOJS0003), use-first, use-last, invalid "retain" (FOJS0005)
        String dup = "{\"a\":1,\"a\":2}";
        assertThatThrownBy(() -> JsonParser.parse(StringValue.of(dup), opts("duplicates", "reject")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOJS0003");
        assertThat(((MapItem) JsonParser.parse(StringValue.of(dup), opts("duplicates", "use-first")).head())
                .get(StringValue.of("a")).head()).isEqualTo(DoubleValue.of(1.0));
        assertThat(((MapItem) JsonParser.parse(StringValue.of(dup), opts("duplicates", "use-last")).head())
                .get(StringValue.of("a")).head()).isEqualTo(DoubleValue.of(2.0));
        assertThatThrownBy(() -> JsonParser.parse(StringValue.of(dup), opts("duplicates", "retain")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOJS0005");

        // liberal=true allows leading '+', leading zeroes, trailing commas in objects and arrays
        MapItem libTrue = opts("liberal", UntypedAtomic.of("1"), "unknown-opt", "ignored", IntegerValue.of(7), "ignored-key");
        MapItem parsed = (MapItem) JsonParser.parse(StringValue.of("{\"p\":+01,\"arr\":[1,2,],}"), libTrue).head();
        assertThat(parsed.get(StringValue.of("p")).head()).isEqualTo(DoubleValue.of(1.0));
        assertThat(((ArrayItem) parsed.get(StringValue.of("arr")).head()).arrayLength()).isEqualTo(2);

        // liberal=false rejects leading '+' and leading zeroes and trailing commas
        MapItem libFalse = opts("liberal", UntypedAtomic.of("0"));
        for (String strictErr : new String[]{"+1", "01", "{\"a\":1,}", "[1,]"}) {
            assertThatThrownBy(() -> JsonParser.parse(StringValue.of(strictErr), libFalse))
                    .as("Expected FOJS0001 for: " + strictErr)
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FOJS0001");
        }

        // null option: custom value & 0-arity FunctionItem supplier
        assertThat(JsonParser.parse(StringValue.of("null")).isEmpty()).isTrue();
        assertThat(JsonParser.parse(StringValue.of("null"), opts("null", StringValue.of("NIL"))).head().stringValue())
                .isEqualTo("NIL");
        FunctionItem nullFn = fn(0, List.of(), SequenceType.STRING, args -> StringValue.of("GENERATED"));
        assertThat(JsonParser.parse(StringValue.of("null"), opts("null", nullFn)).head().stringValue())
                .isEqualTo("GENERATED");

        // Empty input, NodeItem input, AnyUriValue input, booleans, scientific numbers, empty containers
        assertThat(JsonParser.parse(Sequence.empty()).isEmpty()).isTrue();
        assertThat(JsonParser.parse(AnyUriValue.of("true")).head()).isEqualTo(BooleanValue.TRUE);
        assertThat(JsonParser.parse(StringValue.of("false")).head()).isEqualTo(BooleanValue.FALSE);
        assertThat(JsonParser.parse(StringValue.of("-12.34e+2")).head()).isEqualTo(DoubleValue.of(-1234.0));
        assertThat(JsonParser.parse(StringValue.of("{}")).head()).isEqualTo(MapItem.EMPTY);
        assertThat(JsonParser.parse(StringValue.of("[]")).head()).isEqualTo(ArrayItem.EMPTY);

        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(new NamePool());
        b.startDocument();
        int root = b.startElement("j");
        b.addText("[1,true]");
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();
        assertThat(((ArrayItem) JsonParser.parse(NodeItem.of(store, root)).head()).arrayLength()).isEqualTo(2);
    }

    @Test
    void testSyntaxErrorsFojs0001OptionValidationXpty0004AndDeepNesting() {
        // Syntax errors -> FOJS0001
        for (String bad : new String[]{
                "", "   ", "1 2", "@", "{", "[", "{\"a\"}", "{1:2}", "{\"a\":1", "[1",
                "{\"a\":1 2}", "[1 2]", "\"unclosed", "\"\u0007\"", "\"\\", "\"\\x\"",
                "\"\\u12\"", "\"\\uZZZZ\"", "-", "1.", "1e", "1e+", "1abc", "tru", "fal", "nul"
        }) {
            assertThatThrownBy(() -> JsonParser.parse(StringValue.of(bad)))
                    .as("Expected FOJS0001 for: " + bad)
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("FOJS0001");
        }

        // Type errors on input and options -> XPTY0004
        assertThatThrownBy(() -> JsonParser.parse(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.parse(Sequence.of(StringValue.of("1"), StringValue.of("2"))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("liberal", "not-bool")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("duplicates", IntegerValue.of(1))))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("fallback", MapItem.EMPTY)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Fallback function with bad arity, bad param type, bad return type, or bad runtime return -> XPTY0004
        FunctionItem badArity = fn(2, null, null, args -> StringValue.EMPTY);
        FunctionItem badParam = fn(1, List.of(SequenceType.INTEGER), SequenceType.STRING, args -> StringValue.EMPTY);
        FunctionItem badRetType = fn(1, List.of(SequenceType.STRING), SequenceType.EMPTY, args -> Sequence.empty());
        FunctionItem badRuntimeRet = fn(1, List.of(SequenceType.STRING), SequenceType.ITEM_STAR, args -> IntegerValue.of(1));
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("fallback", badArity)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("fallback", badParam)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.validateOptions(opts("fallback", badRetType)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> JsonParser.parse(StringValue.of("\"\\u0000\""), opts("fallback", badRuntimeRet)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // Deep mixed nesting of objects and arrays without StackOverflowError
        int depth = 1_500;
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            deep.append(i % 2 == 0 ? "{\"x\":" : "[");
        }
        deep.append("true");
        for (int i = depth - 1; i >= 0; i--) {
            deep.append(i % 2 == 0 ? "}" : "]");
        }
        Sequence res = JsonParser.parse(StringValue.of(deep.toString()));
        assertThat(res.head()).isInstanceOf(MapItem.class);
    }
}

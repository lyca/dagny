// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.format;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.fn.DecimalFormatSymbolsDefinition;
import de.lyca.dagny.runtime.fn.IntegerFormatter;
import de.lyca.dagny.runtime.fn.MathFunctions;
import de.lyca.dagny.runtime.fn.XsltDecimalFormatter;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.math.BigInteger;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NumberFormatterAndFormatRuntimeTest {

    private static List<BigInteger> nums(long... values) {
        return java.util.Arrays.stream(values).mapToObj(BigInteger::valueOf).toList();
    }

    private static String fmt(List<BigInteger> numbers, String format) {
        return NumberFormatter.formatNumbers(numbers, format, null, null, null, null, null, null);
    }

    @Test
    void testNumberFormatterDecimalRomanAlphabeticAndEnclosedTokens() {
        assertThat(fmt(nums(1, 2, 3), null)).isEqualTo("1.2.3");
        assertThat(fmt(nums(1, 2, 3), "")).isEqualTo("1.2.3");
        assertThat(fmt(List.of(), "[1.a]")).isEqualTo("[]");
        assertThat(fmt(null, "---")).isEqualTo("------");
        assertThat(fmt(nums(5), "---")).isEqualTo("---5---");
        assertThat(fmt(nums(1, 2, 3, 4), "[01-a.I]")).isEqualTo("[01-b.III.IV]");

        // Roman numerals (lower/upper & bounds)
        assertThat(NumberFormatter.toRoman(1999, true)).isEqualTo("MCMXCIX");
        assertThat(NumberFormatter.toRoman(44, false)).isEqualTo("xliv");
        assertThat(NumberFormatter.toRoman(0, true)).isEqualTo("0");
        assertThat(NumberFormatter.toRoman(5000, false)).isEqualTo("5000");
        assertThat(fmt(nums(9, 14), "i/I")).isEqualTo("ix/XIV");

        // Alphabetic & letter-value
        assertThat(NumberFormatter.toAlphabetic(1, false)).isEqualTo("a");
        assertThat(NumberFormatter.toAlphabetic(26, false)).isEqualTo("z");
        assertThat(NumberFormatter.toAlphabetic(27, true)).isEqualTo("AA");
        assertThat(NumberFormatter.toAlphabetic(702, true)).isEqualTo("ZZ");
        assertThat(NumberFormatter.toAlphabetic(0, false)).isEqualTo("0");
        assertThat(NumberFormatter.formatNumbers(nums(3), "A", null, "en", "traditional", null, null, null)).isEqualTo("C");
        assertThat(NumberFormatter.formatNumbers(nums(3), "a", null, "en", "alphabetic", null, null, null)).isEqualTo("c");

        // Enclosed Unicode digit ranges and fallback when out of range
        assertThat(fmt(nums(1, 20, 21), "\u2460-\u2460-\u2460")).isEqualTo("\u2460-\u2473-21");
        assertThat(fmt(nums(2, 25), "\u2474,\u2474")).isEqualTo("\u2475,25");
        assertThat(fmt(nums(3, 0), "\u2488,\u2488")).isEqualTo("\u248A,0");
    }

    @Test
    void testNumberFormatterUnicodeDigitsGroupingStartAtAndOrdinals() {
        // Unicode Arabic-Indic and Devanagari digits + grouping + negative
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(12345), "\u0660\u0660", null, null, ",", "3"))
                .isEqualTo("\u0661\u0662,\u0663\u0664\u0665");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(42), "\u0966\u0966\u0966", null, null, null, null))
                .isEqualTo("\u0966\u096A\u0968");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(-1234567), "0", null, null, "_", "3"))
                .isEqualTo("-1_234_567");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(42), "1", null, null, ",", "invalid"))
                .isEqualTo("42");

        // English decimal ordinals including 11th/12th/13th exceptions
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(1), "1", "en", "yes", null, null)).isEqualTo("1st");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(2), "1", "en", "yes", null, null)).isEqualTo("2nd");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(3), "1", "en", "yes", null, null)).isEqualTo("3rd");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(4), "1", "en", "yes", null, null)).isEqualTo("4th");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(11), "1", "en", "yes", null, null)).isEqualTo("11th");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(12), "1", "en", "yes", null, null)).isEqualTo("12th");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(13), "1", "en", "yes", null, null)).isEqualTo("13th");
        assertThat(NumberFormatter.toDecimal(BigInteger.valueOf(21), "1", null, "yes", null, null)).isEqualTo("21st");

        // start-at offsets (including trailing reuse & ignored invalid tokens)
        assertThat(NumberFormatter.formatNumbers(nums(1, 2, 3), "1.1.1", "10 20", null, null, null, null, null))
                .isEqualTo("10.21.22");
        assertThat(NumberFormatter.formatNumbers(nums(1, 2), "1.1", "bad 5", null, null, null, null, null))
                .isEqualTo("5.6");
    }

    @Test
    void testNumberFormatterWordsEnglishGermanAndItalian() {
        // English cardinals (w, W, Ww) across scales, negative, and > Long.MAX_VALUE
        assertThat(NumberFormatter.formatWords(BigInteger.ZERO, "w", "en", null)).isEqualTo("zero");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(-42), "Ww", "en", null)).isEqualTo("Minus Forty-Two");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(30), "W", "en", null)).isEqualTo("THIRTY");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(300), "w", "en", null)).isEqualTo("three hundred");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(305), "w", "en", null)).isEqualTo("three hundred five");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2000), "w", "en", null)).isEqualTo("two thousand");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2_000_000), "w", "en", null)).isEqualTo("two million");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1_002_003_004L), "w", "en", null))
                .isEqualTo("one billion two million three thousand four");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2_000_000_000L), "w", "en", null))
                .isEqualTo("two billion");
        BigInteger huge = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.TEN);
        assertThat(NumberFormatter.formatWords(huge, "w", "en", null)).isEqualTo(huge.toString());

        // English ordinals across scales
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(-1), "w", "en", "yes")).isEqualTo("minus first");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(12), "Ww", "en", "yes")).isEqualTo("Twelfth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(40), "w", "en", "%spellout-ordinal")).isEqualTo("fortieth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(42), "w", "en", "yes")).isEqualTo("forty-second");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(200), "w", "en", "yes")).isEqualTo("two hundredth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(201), "w", "en", "yes")).isEqualTo("two hundred first");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(5000), "w", "en", "yes")).isEqualTo("five thousandth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(5002), "w", "en", "yes")).isEqualTo("five thousand second");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(3_000_000), "w", "en", "yes")).isEqualTo("three millionth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(3_000_001), "w", "en", "yes")).isEqualTo("three million first");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1_000_000_000L), "w", "en", "yes")).isEqualTo("one billionth");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1_000_000_003L), "w", "en", "yes")).isEqualTo("one billion third");
        assertThat(NumberFormatter.formatWords(huge, "w", "en", "yes")).isEqualTo(huge.toString());

        // German cardinals and ordinals
        assertThat(NumberFormatter.formatWords(BigInteger.ZERO, "w", "de", null)).isEqualTo("null");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(-1), "w", "de", null)).isEqualTo("minus eins");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(17), "w", "de", null)).isEqualTo("siebzehn");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(40), "w", "de", null)).isEqualTo("vierzig");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(42), "w", "de", null)).isEqualTo("zweiundvierzig");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(100), "w", "de", null)).isEqualTo("einhundert");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(205), "w", "de", null)).isEqualTo("zweihundertfünf");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1000), "w", "de", null)).isEqualTo("eintausend");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2001), "w", "de", null)).isEqualTo("zweitausendeins");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1_000_000), "w", "de", null)).isEqualTo("eine million");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2_000_003), "Ww", "de", null)).isEqualTo("Zwei Millionen Drei");

        assertThat(NumberFormatter.formatWords(BigInteger.ZERO, "w", "de", "yes")).isEqualTo("0");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1), "w", "de", "yes")).isEqualTo("erste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(3), "w", "de", "-er")).isEqualTo("dritter");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(7), "w", "de", "%spellout-ordinal")).isEqualTo("siebte");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(15), "w", "de", "yes")).isEqualTo("fünfzehnte");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(20), "w", "de", "yes")).isEqualTo("zwanzigste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(21), "w", "de", "yes")).isEqualTo("einundzwanzigste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(100), "w", "de", "yes")).isEqualTo("einhundertste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(202), "w", "de", "yes")).isEqualTo("zweihundertzweite");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1000), "w", "de", "yes")).isEqualTo("eintausendste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2004), "w", "de", "yes")).isEqualTo("zweitausendvierte");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1_000_000), "w", "de", "yes")).isEqualTo("eine millionste");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2_000_001), "w", "de", "yes")).isEqualTo("zwei millionen erste");

        // Italian masculine and feminine ordinals
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(1), "Ww", "it", "yes")).isEqualTo("Primo");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(2), "w", "it", "feminine")).isEqualTo("seconda");
        assertThat(NumberFormatter.formatWords(BigInteger.valueOf(3), "W", "it", "-a")).isEqualTo("TERZA");
    }

    @Test
    void testFormatRuntimeValueModeBackwardsCompatAndErrors() {
        Controller ctrl = new Controller();
        ctrl.run(() -> {
            assertThat(runValue(Sequence.of(DecimalValue.of("2.5"), IntegerValue.of(4)), "1.a", false))
                    .isEqualTo("3.d");
            assertThat(runValue(Sequence.empty(), "1", true)).isEqualTo("NaN");
            assertThat(runValue(StringValue.of("not-a-num"), "1", true)).isEqualTo("NaN");
            assertThat(runValue(DoubleValue.of(-5.0), "1", true)).isEqualTo("NaN");
            assertThat(runValue(DoubleValue.of(Double.POSITIVE_INFINITY), "1", true)).isEqualTo("NaN");
            assertThat(runValue(DoubleValue.of(3.6), "I", true)).isEqualTo("IV");

            // XTDE0030: invalid lang and start-at
            assertThatThrownBy(() -> FormatRuntime.executeNumberResolved(
                    newXmlSer(new StringWriter()), null, -1, Sequence.of(IntegerValue.of(1)), null,
                    "single", null, null, "1", "invalid_lang!", null, null, null, null, null, false))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("XTDE0030");
            assertThatThrownBy(() -> FormatRuntime.executeNumberResolved(
                    newXmlSer(new StringWriter()), null, -1, Sequence.of(IntegerValue.of(1)), null,
                    "single", null, null, "1", null, null, null, "1 abc", null, null, false))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("XTDE0030");

            // XTDE0980: negative or non-numeric value in XSLT 3.0 mode
            assertThatThrownBy(() -> runValue(IntegerValue.of(-1), "1", false))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("XTDE0980");
            assertThatThrownBy(() -> runValue(StringValue.of("abc"), "1", false))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("XTDE0980");

            // XTTE1000: select not a single node; XTTE0990: absent context or non-node synthetic item
            assertThatThrownBy(() -> FormatRuntime.executeNumber(
                    newXmlSer(new StringWriter()), null, -1, null, Sequence.of(IntegerValue.of(1)),
                    "single", null, null, "1", null, null, null, null, null, null))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XTTE1000");
            assertThatThrownBy(() -> FormatRuntime.executeNumber(
                    newXmlSer(new StringWriter()), null, -1, null, null,
                    "single", null, null, "1", null, null, null, null, null, null))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XTTE0990");

            int synthAtomic = ctrl.registerSyntheticItem(StringValue.of("x"));
            FlatNodeStore dummyStore = new FlatNodeStoreBuilder(new NamePool()).build();
            assertThatThrownBy(() -> FormatRuntime.executeNumber(
                    newXmlSer(new StringWriter()), dummyStore, synthAtomic, null, null,
                    "single", null, null, "1", null, null, null, null, null, null))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XTTE0990");
        });
    }

    @Test
    void testFormatRuntimeTreeCountingSingleMultipleAndAnyLevels() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool);
        b.startDocument();
        b.startElement("book");
        int ch1 = b.startElement("chapter");
        b.startElement("sec");
        b.endElement();
        b.endElement();
        int ch2 = b.startElement("chapter");
        b.startElement("sec");
        b.endElement();
        int sec2 = b.startElement("sec");
        int attrId = b.addAttribute("id", "s2");
        b.endElement();
        b.endElement();
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        Controller.PatternMatcherBridge matcher = (ast, st, nid) -> {
            String pat = String.valueOf(ast);
            if ("chapter|sec".equals(pat)) {
                String ln = st.getLocalName(nid);
                return "chapter".equals(ln) || "sec".equals(ln);
            }
            return pat.equals(st.getLocalName(nid));
        };
        Controller.AvtEvaluator avt = (st, nid, expr) -> String.valueOf(expr);
        Controller ctrl = new Controller(new CompilerServices(null, matcher, avt, null, null, null));

        ctrl.run(() -> {
            // level="single" default count on sec2 -> 2nd sec in ch2
            assertThat(runTree(store, sec2, null, "single", null, null, "1")).isEqualTo("2");
            // level="single" with count="chapter" from="book" on sec2 -> ancestor ch2 is 2nd chapter
            assertThat(runTree(store, sec2, null, "single", "chapter", "book", "I")).isEqualTo("II");
            // level="multiple" with count="chapter|sec" from="book" -> 2.2
            assertThat(runTree(store, sec2, null, "multiple", "chapter|sec", "book", "1.1")).isEqualTo("2.2");
            // level="any" across entire document -> 3rd sec overall
            assertThat(runTree(store, sec2, null, "any", "sec", null, "1")).isEqualTo("3");
            // level="any" with from="chapter" -> 2nd sec since ch2
            assertThat(runTree(store, sec2, null, "any", "sec", "chapter", "1")).isEqualTo("2");
            // level="any" on attribute node + selectAst pointing to NodeItem + synthetic node id
            assertThat(runTree(store, attrId, null, "any", null, null, "1")).isEqualTo("3");
            assertThat(runTree(store, ch1, NodeItem.of(store, ch2), "single", null, null, "a")).isEqualTo("b");
            int synthNode = ctrl.registerSyntheticItem(NodeItem.of(store, sec2));
            assertThat(runTree(store, synthNode, null, "single", null, null, "01")).isEqualTo("02");
        });
    }

    @Test
    void testFormatIntegerAndFormatNumberCoverageAndErrorCodes() {
        // format-integer edge cases
        assertThat(IntegerFormatter.formatInteger(IntegerValue.of(-42), StringValue.of("000"), null).head().stringValue())
                .isEqualTo("-042");
        assertThat(IntegerFormatter.formatInteger(IntegerValue.of(255), StringValue.of("16^00_00"), null).head().stringValue())
                .isEqualTo("00_ff");
        assertThatThrownBy(() -> IntegerFormatter.formatInteger(IntegerValue.of(1), StringValue.of("1;invalid"), null))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("FODF1310");

        // format-number with default & custom decimal format via Controller
        DecimalFormatSymbolsDefinition euro = new DecimalFormatSymbolsDefinition(
                "euro", ",", ".", "INF", "-", "NAN", "%", "\u2030", "0", "#", ";", "E");
        Controller ctrl = new Controller();
        ctrl.setDecimalFormatResolver(name -> name == null
                ? DecimalFormatSymbolsDefinition.DEFAULT
                : ("euro".equals(name) ? euro : null));

        ctrl.run(() -> {
            assertThat(fnFormatNum(DecimalValue.of("1234.5"), "#,##0.00", null)).isEqualTo("1,234.50");
            assertThat(fnFormatNum(DecimalValue.of("1234.5"), "#.##0,00", "euro")).isEqualTo("1.234,50");
            assertThat(fnFormatNum(DoubleValue.of(0.256), "0.0%", null)).isEqualTo("25.6%");
            assertThat(fnFormatNum(DoubleValue.of(0.0125), "0.0\u2030", null)).isEqualTo("12.5\u2030");
            assertThat(fnFormatNum(DoubleValue.of(1234.5), "0.00e0", null)).isEqualTo("1.23e3");
            assertThat(fnFormatNum(FloatValue.of(Float.NaN), "0.0", "euro")).isEqualTo("NAN");
            assertThat(fnFormatNum(DoubleValue.of(Double.POSITIVE_INFINITY), "0.0", "euro")).isEqualTo("INF");
            assertThat(fnFormatNum(DoubleValue.of(Double.NEGATIVE_INFINITY), "#,##0;(#,##0)", null)).isEqualTo("(Infinity)");
            assertThat(fnFormatNum(DoubleValue.of(-42.5), "#,##0.00;(#,##0.00)", null)).isEqualTo("(42.50)");
            assertThat(fnFormatNum(DoubleValue.of(-0.0), "0.0", null)).isEqualTo("-0.0");
            assertThat(fnFormatNum(IntegerValue.of(7), "000", null)).isEqualTo("007");
            assertThat(fnFormatNum(UntypedAtomic.of("3.14"), "0.0", null)).isEqualTo("3.1");
            assertThat(fnFormatNum(Sequence.empty(), "0.0", null)).isEqualTo("NaN");

            // Undeclared decimal format -> FODF1280
            assertThatThrownBy(() -> fnFormatNum(IntegerValue.of(1), "0", "missing"))
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("FODF1280");

            // Type errors -> XPTY0004
            assertThatThrownBy(() -> MathFunctions.formatNumber(StringValue.of("abc"), StringValue.of("0"), null))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XPTY0004");
            assertThatThrownBy(() -> MathFunctions.formatNumber(IntegerValue.of(1), IntegerValue.of(0), null))
                    .isInstanceOf(TypeError.class)
                    .hasMessageContaining("XPTY0004");
        });

        // Invalid decimal pictures -> FODF1310
        for (String badPic : new String[]{"", "a;b;c", "0;;0", "abc", "0%%", "0.0e0%", "0.0e#", "0..0", "0,,0", "0,", "0#"}) {
            assertThatThrownBy(() -> XsltDecimalFormatter.validatePicture(badPic, DecimalFormatSymbolsDefinition.DEFAULT))
                    .as("Expected FODF1310 for picture: " + badPic)
                    .isInstanceOf(DynamicError.class)
                    .hasMessageContaining("FODF1310");
        }
    }

    private static XmlSerializer newXmlSer(StringWriter sw) {
        return new XmlSerializer(sw, OutputProperties.DEFAULT.withOmitXmlDeclaration(true));
    }

    private static String runValue(Sequence value, String format, boolean bc) {
        StringWriter sw = new StringWriter();
        FormatRuntime.executeNumber(newXmlSer(sw), null, -1, value, null, "single", null, null,
                format, null, null, null, null, null, null, bc);
        return sw.toString();
    }

    private static String runTree(FlatNodeStore store, int contextNode, Object selectAst, String level,
                                  Object countAst, Object fromAst, String format) {
        StringWriter sw = new StringWriter();
        FormatRuntime.executeNumber(newXmlSer(sw), store, contextNode, null, selectAst, level, countAst, fromAst,
                (Object) format, null, null, null, null, null, null, false);
        return sw.toString();
    }

    private static String fnFormatNum(Sequence value, String picture, String formatName) {
        Sequence nameSeq = formatName != null ? StringValue.of(formatName) : null;
        return MathFunctions.formatNumber(value, StringValue.of(picture), nameSeq).head().stringValue();
    }
}

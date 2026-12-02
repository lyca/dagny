// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class ArrayTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private void assertTransformError(String selectExpr, String expectedErrorCode) {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="arr" select="['first', 'second', 'third']"/>
                        <out><xsl:value-of select="%s"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(selectExpr);
        assertThatThrownBy(() -> {
            Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
            runTransform(stylesheet, "<root/>");
        }).hasMessageContaining(expectedErrorCode);
    }

    @Test
    void testSquareAndCurlyArrayConstructors() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="sq" select="['first', 'second', 'third']"/>
                        <xsl:variable name="curly" select="array { 1 to 3 }"/>
                        <out>
                            <sq-first><xsl:value-of select="$sq?1"/></sq-first>
                            <sq-second><xsl:value-of select="$sq(2)"/></sq-second>
                            <curly-size><xsl:value-of select="array:size($curly)"/></curly-size>
                            <curly-third><xsl:value-of select="$curly?3"/></curly-third>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<sq-first>first</sq-first>");
        assertThat(res1).contains("<sq-second>second</sq-second>");
        assertThat(res1).contains("<curly-size>3</curly-size>");
        assertThat(res1).contains("<curly-third>3</curly-third>");
    }

    @Test
    void testArrayFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="a1" select="['a', 'b', 'c']"/>
                        <xsl:variable name="a2" select="array:append($a1, 'd')"/>
                        <xsl:variable name="a3" select="array:subarray($a2, 2, 2)"/>
                        <xsl:variable name="a4" select="array:reverse($a2)"/>
                        <out>
                            <size><xsl:value-of select="array:size($a2)"/></size>
                            <head><xsl:value-of select="array:head($a2)"/></head>
                            <sub-first><xsl:value-of select="$a3?1"/></sub-first>
                            <rev-first><xsl:value-of select="$a4?1"/></rev-first>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<size>4</size>");
        assertThat(res1).contains("<head>a</head>");
        assertThat(res1).contains("<sub-first>b</sub-first>");
        assertThat(res1).contains("<rev-first>d</rev-first>");
    }

    @Test
    void testArrayFlattenAndJoin() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array">
                    <xsl:template match="/">
                        <xsl:variable name="nested" select="[ [10, 20], [30, [40, 50]] ]"/>
                        <xsl:variable name="joined" select="array:join((['x', 'y'], ['z']))"/>
                        <out>
                            <flat><xsl:value-of select="array:flatten($nested)"/></flat>
                            <join-size><xsl:value-of select="array:size($joined)"/></join-size>
                            <join-all><xsl:value-of select="$joined?*"/></join-all>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<flat>10 20 30 40 50</flat>");
        assertThat(res1).contains("<join-size>3</join-size>");
        assertThat(res1).contains("<join-all>x y z</join-all>");
    }

    @Test
    void testArrayInvocationCardinalityTypeAndBoundsErrors() throws Exception {
        assertTransformError("$arr(())", "XPTY0004");
        assertTransformError("$arr((1, 2))", "XPTY0004");
        assertTransformError("$arr(1.5)", "XPTY0004");
        assertTransformError("$arr('1')", "XPTY0004");
        assertTransformError("$arr(0)", "FOAY0001");
        assertTransformError("$arr(9999999999999)", "FOAY0001");
        assertTransformError("$arr(xs:untypedAtomic('abc'))", "FORG0001");
    }

    @Test
    void testRangeAndConcatOperatorTypeAndCardinalityChecks() throws Exception {
        assertTransformError("(1, 2) to 5", "XPTY0004");
        assertTransformError("() to (1, 2)", "XPTY0004");
        assertTransformError("1.5 to 5", "XPTY0004");
        assertTransformError("1 to '5'", "XPTY0004");
        assertTransformError("() to 1.5", "XPTY0004");
        assertTransformError("('a', 'b') || 'c'", "XPTY0004");
        assertTransformError("'a' || ('b', 'c')", "XPTY0004");
        assertTransformError("['a', 'b'] || 'c'", "XPTY0004");

        String validXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:template match="/">
                        <out>
                            <empty-range><xsl:value-of select="count(() to 5)"/></empty-range>
                            <untyped-range><xsl:value-of select="xs:untypedAtomic('2') to xs:untypedAtomic('4')"/></untyped-range>
                            <concat-arr><xsl:value-of select="['x'] || () || 'y'"/></concat-arr>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet validStylesheet = new XsltLoader().load(new StringReader(validXslt));
        String res = runTransform(validStylesheet, "<root/>");
        assertThat(res).contains("<empty-range>0</empty-range>");
        assertThat(res).contains("<untyped-range>2 3 4</untyped-range>");
        assertThat(res).contains("<concat-arr>xy</concat-arr>");
    }

    @Test
    void testRangeOperatorInBackwardsCompatibleModeUsesFirstItem() throws Exception {
        String xslt = """
                <xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="(1 to 5) to (3, 4)" separator=","/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, "<root/>");
        assertThat(res).contains("<out>1,2,3</out>");
    }

    @Test
    void testArrayHigherOrderFunctionsAndApply() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="array xs">
                    <xsl:template match="/">
                        <xsl:variable name="nums" select="[5, 2, 4, 1, 3]"/>
                        <xsl:variable name="filt" select="array:filter($nums, function($x) { $x gt 2 })"/>
                        <xsl:variable name="each" select="array:for-each([1, 2, 3], function($x) { $x * 10 })"/>
                        <xsl:variable name="pair" select="array:for-each-pair(['a', 'b'], [1, 2, 3], concat#2)"/>
                        <xsl:variable name="fl" select="array:fold-left(['a', 'b', 'c'], 'X', concat#2)"/>
                        <xsl:variable name="fr" select="array:fold-right(['a', 'b', 'c'], 'X', concat#2)"/>
                        <xsl:variable name="sorted" select="array:sort($nums)"/>
                        <xsl:variable name="sortFn" select="function-lookup(xs:QName('array:sort'), 2)"/>
                        <xsl:variable name="sortedByLen" select="array:sort(['ccc', 'a', 'bb'], (), string-length#1)"/>
                        <out>
                            <filt><xsl:value-of select="$filt?*" separator=","/></filt>
                            <each><xsl:value-of select="$each?*" separator=","/></each>
                            <pair><xsl:value-of select="$pair?*" separator=","/></pair>
                            <fl><xsl:value-of select="$fl"/></fl>
                            <fr><xsl:value-of select="$fr"/></fr>
                            <sorted><xsl:value-of select="$sorted?*" separator=","/></sorted>
                            <sortedByLen><xsl:value-of select="$sortedByLen?*" separator=","/></sortedByLen>
                            <sorted3><xsl:value-of select="$sortFn(['ccc', 'a', 'bb'], string-length#1)?*" separator=","/></sorted3>
                            <applied><xsl:value-of select="apply(contains#2, ['hello', 'ell'])"/></applied>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, "<root/>");
        assertThat(res).contains("<filt>5,4,3</filt>");
        assertThat(res).contains("<each>10,20,30</each>");
        assertThat(res).contains("<pair>a1,b2</pair>");
        assertThat(res).contains("<fl>Xabc</fl>");
        assertThat(res).contains("<fr>abcX</fr>");
        assertThat(res).contains("<sorted>1,2,3,4,5</sorted>");
        assertThat(res).contains("<sortedByLen>a,bb,ccc</sortedByLen>");
        assertThat(res).contains("<sorted3>a,bb,ccc</sorted3>");
        assertThat(res).contains("<applied>true</applied>");
    }

    @Test
    void testArrayAndApplyTypeAndBoundsErrors() {
        assertTransformError("array:get([1, 2], 0)", "FOAY0001");
        assertTransformError("array:get((), 1)", "XPTY0004");
        assertTransformError("array:tail([])", "FOAY0001");
        assertTransformError("array:tail(())", "XPTY0004");
        assertTransformError("apply((abs#1, abs#1), [1])", "XPTY0004");
        assertTransformError("apply(abs#1, [1, 2])", "FOAP0001");
        assertTransformError("array:for-each-pair([1, 2], [1, 2], contains#2)", "XPTY0004");
    }
}

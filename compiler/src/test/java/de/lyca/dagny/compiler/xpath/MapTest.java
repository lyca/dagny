// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import static org.assertj.core.api.Assertions.assertThat;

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

public class MapTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    @Test
    void testMapConstructorAndLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { 'title': 'Dagny', 'edition': 3 }"/>
                        <out>
                            <title><xsl:value-of select="$m?title"/></title>
                            <edition><xsl:value-of select="$m?edition"/></edition>
                            <call><xsl:value-of select="$m('title')"/></call>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<title>Dagny</title><edition>3</edition><call>Dagny</call>");
    }

    @Test
    void testMapFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map">
                    <xsl:template match="/">
                        <xsl:variable name="m1" select="map:entry('a', 1)"/>
                        <xsl:variable name="m2" select="map:put($m1, 'b', 2)"/>
                        <res>
                            <size><xsl:value-of select="map:size($m2)"/></size>
                            <contains-a><xsl:value-of select="map:contains($m2, 'a')"/></contains-a>
                            <contains-c><xsl:value-of select="map:contains($m2, 'c')"/></contains-c>
                            <get-b><xsl:value-of select="map:get($m2, 'b')"/></get-b>
                        </res>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<size>2</size>");
        assertThat(res1).contains("<contains-a>true</contains-a>");
        assertThat(res1).contains("<contains-c>false</contains-c>");
        assertThat(res1).contains("<get-b>2</get-b>");
    }

    @Test
    void testMapMergeAndRemove() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map">
                    <xsl:template match="/">
                        <xsl:variable name="merged" select="map:merge((map { 'x': 10 }, map { 'y': 20, 'z': 30 }))"/>
                        <xsl:variable name="removed" select="map:remove($merged, 'y')"/>
                        <out>
                            <has-y><xsl:value-of select="map:contains($removed, 'y')"/></has-y>
                            <size><xsl:value-of select="map:size($removed)"/></size>
                            <z-val><xsl:value-of select="$removed?z"/></z-val>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<has-y>false</has-y><size>2</size><z-val>30</z-val>");
    }

    @Test
    void testNestedMapAndFind() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map">
                    <xsl:template match="/">
                        <xsl:variable name="nested" select="map { 'inner': map { 'deep': 99 } }"/>
                        <out>
                            <val><xsl:value-of select="$nested?inner?deep"/></val>
                            <find><xsl:value-of select="map:find($nested, 'deep')"/></find>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<val>99</val><find>99</find>");
    }

    @Test
    void testMapConstructorDuplicateKeyThrowsXQDY0137() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { 'a': 1, 'a': 2 }"/>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runTransform(stylesheet, "<root/>"))
                .hasMessageContaining("XQDY0137");
    }

    @Test
    void testXslMapDuplicateKeyThrowsXTDE3365() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m">
                            <xsl:map>
                                <xsl:map-entry key="'k'" select="1"/>
                                <xsl:map-entry key="'k'" select="2"/>
                            </xsl:map>
                        </xsl:variable>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runTransform(stylesheet, "<root/>"))
                .hasMessageContaining("XTDE3365");
    }

    @Test
    void testTryCatchDistinguishesMapConstructorXQDY0137FromXslMapXTDE3365() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:err="http://www.w3.org/2005/xqt-errors"
                                exclude-result-prefixes="err">
                    <xsl:template match="/">
                        <out>
                            <ctor>
                                <xsl:try>
                                    <xsl:sequence select="map{1:'a', 1:'b'}"/>
                                    <xsl:catch errors="err:XTDE3365">wrong-xtde3365</xsl:catch>
                                    <xsl:catch errors="err:XQDY0137">
                                        <xsl:value-of select="local-name-from-QName($err:code)"/>
                                    </xsl:catch>
                                </xsl:try>
                            </ctor>
                            <xslmap>
                                <xsl:try>
                                    <xsl:map>
                                        <xsl:map-entry key="1" select="'a'"/>
                                        <xsl:map-entry key="1" select="'b'"/>
                                    </xsl:map>
                                    <xsl:catch errors="err:XQDY0137">wrong-xqdy0137</xsl:catch>
                                    <xsl:catch errors="err:XTDE3365">
                                        <xsl:value-of select="local-name-from-QName($err:code)"/>
                                    </xsl:catch>
                                </xsl:try>
                            </xslmap>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, "<root/>");
        assertThat(res).contains("<ctor>XQDY0137</ctor><xslmap>XTDE3365</xslmap>");
    }

    @Test
    void testMapConstructorEmptyKeyThrowsXPTY0004() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { (): 1 }"/>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> {
            Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
            runTransform(stylesheet, "<root/>");
        }).hasMessageContaining("XPTY0004");
    }

    @Test
    void testMapConstructorDuplicateNaNAndExactLargeIntegerKeys() throws Exception {
        String xsltNanDup = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { xs:double('NaN'): 1, xs:float('NaN'): 2 }"/>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet sNan = new XsltLoader().load(new StringReader(xsltNanDup));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runTransform(sNan, "<root/>"))
                .hasMessageContaining("XQDY0137");

        String xsltLargeDistinct = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map" exclude-result-prefixes="map">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { 9007199254740992: 'exact', 9007199254740993: 'plus1' }"/>
                        <out><xsl:value-of select="map:get($m, 9007199254740992e0)"/>|<xsl:value-of select="map:get($m, 9007199254740993)"/>|<xsl:value-of select="map:contains($m, 9007199254740992e0)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet sLarge = new XsltLoader().load(new StringReader(xsltLargeDistinct));
        String res = runTransform(sLarge, "<root/>");
        assertThat(res).contains("<out>exact|plus1|true</out>");
    }
}

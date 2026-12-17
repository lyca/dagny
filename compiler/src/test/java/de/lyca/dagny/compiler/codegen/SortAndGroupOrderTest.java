// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SortAndGroupOrderTest {

    @Test
    void testSortAndGroupSortHighPrecisionIntegersAndDecimals() throws Exception {
        String xml = """
                <nums>
                  <n id="a" v="1000000000000000002"/>
                  <n id="b" v="1000000000000000001"/>
                  <n id="c" v="1000000000000000000"/>
                  <d id="x" v="1.000000000000000002"/>
                  <d id="y" v="1.000000000000000001"/>
                  <d id="z" v="1.000000000000000000"/>
                </nums>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <ints>
                                <xsl:for-each select="nums/n">
                                    <xsl:sort select="xs:integer(@v)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </ints>
                            <decs>
                                <xsl:for-each select="nums/d">
                                    <xsl:sort select="xs:decimal(@v)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </decs>
                            <grp-ints>
                                <xsl:for-each-group select="nums/n" group-by="xs:integer(@v)">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <xsl:value-of select="current-group()/@id"/>
                                </xsl:for-each-group>
                            </grp-ints>
                            <grp-decs>
                                <xsl:for-each-group select="nums/d" group-by="xs:decimal(@v)">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <xsl:value-of select="current-group()/@id"/>
                                </xsl:for-each-group>
                            </grp-decs>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = runTransform(xml, xslt, null);
        assertThat(result).contains("<ints>cba</ints>");
        assertThat(result).contains("<decs>zyx</decs>");
        assertThat(result).contains("<grp-ints>cba</grp-ints>");
        assertThat(result).contains("<grp-decs>zyx</grp-decs>");
    }

    @Test
    void testSortAndGroupDatesTimesDurationsAndBinary() throws Exception {
        String xml = """
                <data>
                  <dt id="1" d="2025-05-01Z" t="09:00:00Z"/>
                  <dt id="2" d="2025-05-01" t="10:00:00"/>
                  <ym id="y1" v="P200000000Y1M"/>
                  <ym id="y2" v="P200000000Y"/>
                  <dayt id="d1" v="P100000000DT0.000000002S"/>
                  <dayt id="d2" v="P100000000DT0.000000001S"/>
                  <bin id="b1" v="FF" b64="/w=="/>
                  <bin id="b2" v="80" b64="gA=="/>
                  <bin id="b3" v="01" b64="AA=="/>
                </data>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <dates>
                                <xsl:for-each select="data/dt">
                                    <xsl:sort select="xs:date(@d)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </dates>
                            <times>
                                <xsl:for-each select="data/dt">
                                    <xsl:sort select="xs:time(@t)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </times>
                            <ym>
                                <xsl:for-each select="data/ym">
                                    <xsl:sort select="xs:yearMonthDuration(@v)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </ym>
                            <dayt>
                                <xsl:for-each select="data/dayt">
                                    <xsl:sort select="xs:dayTimeDuration(@v)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </dayt>
                            <hex>
                                <xsl:for-each select="data/bin">
                                    <xsl:sort select="xs:hexBinary(@v)"/>
                                    <xsl:value-of select="@id"/>
                                </xsl:for-each>
                            </hex>
                            <b64>
                                <xsl:for-each-group select="data/bin" group-by="xs:base64Binary(@b64)">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <xsl:value-of select="current-group()/@id"/>
                                </xsl:for-each-group>
                            </b64>
                            <grp-dates>
                                <xsl:for-each-group select="data/dt" group-by="xs:date(@d)">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <xsl:value-of select="current-group()/@id"/>
                                </xsl:for-each-group>
                            </grp-dates>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        // With implicit timezone +02:00: 2025-05-01(+02:00) < 2025-05-01Z, and 10:00:00(+02:00) < 09:00:00Z
        String result = runTransform(xml, xslt, ZoneOffset.ofHours(2));
        assertThat(result).contains("<dates>21</dates>");
        assertThat(result).contains("<times>21</times>");
        assertThat(result).contains("<ym>y2y1</ym>");
        assertThat(result).contains("<dayt>d2d1</dayt>");
        assertThat(result).contains("<hex>b3b2b1</hex>");
        assertThat(result).contains("<b64>b3b2b1</b64>");
        assertThat(result).contains("<grp-dates>21</grp-dates>");
    }

    @Test
    void testSortBooleanVsStringThrowsXTDE1030() {
        String xml = """
                <items>
                  <item kind="bool">true</item>
                  <item kind="str">false</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <xsl:for-each select="items/item">
                                <xsl:sort select="if (@kind = 'bool') then xs:boolean(.) else xs:string(.)"/>
                                <xsl:value-of select="."/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runTransform(xml, xslt, null))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");
    }

    @Test
    void testUcaSortMixedStringAndIntegerThrowsXTDE1030() {
        String xml = """
                <items>
                  <item kind="str">Apfel</item>
                  <item kind="num">42</item>
                  <item kind="str">Äpfel</item>
                </items>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/">
                        <out>
                            <xsl:for-each select="items/item">
                                <xsl:sort select="if (@kind = 'num') then xs:integer(.) else xs:string(.)"
                                          collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary"/>
                                <xsl:value-of select="."/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runTransform(xml, xslt, null))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).getErrorCode())
                .isEqualTo("XTDE1030");
    }

    @Test
    void testUcaSortEmptySequencesDescendingMultiKeyAndStability() throws Exception {
        StringBuilder xml = new StringBuilder("<items>");
        // 30 items (> insertion sort threshold) with empty keys, UCA primary/secondary ties, and secondary codepoint keys
        xml.append("<item id=\"e1\"/>");
        xml.append("<item id=\"s1\" k=\"Straße\" sub=\"b\"/>");
        xml.append("<item id=\"s2\" k=\"Strasse\" sub=\"a\"/>");
        xml.append("<item id=\"s3\" k=\"STRASSE\" sub=\"c\"/>");
        xml.append("<item id=\"a1\" k=\"Apfel\" sub=\"z\"/>");
        xml.append("<item id=\"a2\" k=\"Äpfel\" sub=\"m\"/>");
        xml.append("<item id=\"e2\"/>");
        for (int i = 0; i < 25; i++) {
            String k = (i % 2 == 0) ? "café" : "CAFE";
            xml.append("<item id=\"c").append(String.format("%02d", i))
               .append("\" k=\"").append(k)
               .append("\" sub=\"x\"/>");
        }
        xml.append("</items>");

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                                exclude-result-prefixes="array">
                    <xsl:template match="/">
                        <out>
                            <primary-stable>
                                <xsl:for-each select="items/item[@id = ('e1','s1','s2','s3','a1','a2','e2')]">
                                    <xsl:sort select="@k"
                                              collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=primary"/>
                                    <xsl:value-of select="@id"/>
                                    <xsl:text>,</xsl:text>
                                </xsl:for-each>
                            </primary-stable>
                            <secondary-desc>
                                <xsl:for-each select="items/item[@id = ('e1','s1','s2','s3','a1','a2','e2')]">
                                    <xsl:sort select="@k" order="descending"
                                              collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary"/>
                                    <xsl:value-of select="@id"/>
                                    <xsl:text>,</xsl:text>
                                </xsl:for-each>
                            </secondary-desc>
                            <multikey>
                                <xsl:for-each select="items/item[@id = ('s1','s2','s3')]">
                                    <xsl:sort select="@k"
                                              collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary"/>
                                    <xsl:sort select="@sub"/>
                                    <xsl:value-of select="@id"/>
                                    <xsl:text>,</xsl:text>
                                </xsl:for-each>
                            </multikey>
                            <large-stable>
                                <xsl:for-each select="items/item[starts-with(@id, 'c')]">
                                    <xsl:sort select="@k"
                                              collation="http://www.w3.org/2013/collation/UCA?lang=en;strength=primary"/>
                                    <xsl:value-of select="@id"/>
                                    <xsl:text>,</xsl:text>
                                </xsl:for-each>
                            </large-stable>
                            <group-uca>
                                <xsl:for-each-group select="items/item[@id = ('s1','a1','a2')]"
                                                    group-by="@k"
                                                    default-collation="http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary">
                                    <xsl:sort select="current-grouping-key()" order="descending"/>
                                    <xsl:value-of select="current-grouping-key()"/>
                                    <xsl:text>,</xsl:text>
                                </xsl:for-each-group>
                            </group-uca>
                            <fn-sort>
                                <xsl:value-of select="string-join(
                                    sort(('Straße', 'Apfel', 'Strasse', 'Äpfel'),
                                         'http://www.w3.org/2013/collation/UCA?lang=de;strength=primary'),
                                    ',')"/>
                            </fn-sort>
                            <array-sort>
                                <xsl:value-of select="string-join(
                                    array:flatten(array:sort(['Straße', 'Apfel', 'Strasse', 'Äpfel'],
                                         'http://www.w3.org/2013/collation/UCA?lang=de;strength=primary')),
                                    ',')"/>
                            </array-sort>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = runTransform(xml.toString(), xslt, null);
        // Empty keys sort first stably (e1, e2), then Apfel/Äpfel primary-equal (a1, a2), then Straße/Strasse/STRASSE primary-equal (s1, s2, s3)
        assertThat(result).contains("<primary-stable>e1,e2,a1,a2,s1,s2,s3,</primary-stable>");
        // Descending with secondary strength: Straße=Strasse=STRASSE (stable s1,s2,s3), then Äpfel (a2), Apfel (a1), then empty (e1,e2)
        assertThat(result).contains("<secondary-desc>s1,s2,s3,a2,a1,e1,e2,</secondary-desc>");
        // Multi-key: UCA secondary tie broken by codepoint @sub (a, b, c -> s2, s1, s3)
        assertThat(result).contains("<multikey>s2,s1,s3,</multikey>");
        // 25 items (> merge-sort threshold) all primary-equal must remain in exact input order c00..c24
        StringBuilder expectedLarge = new StringBuilder("<large-stable>");
        for (int i = 0; i < 25; i++) {
            expectedLarge.append("c").append(String.format("%02d", i)).append(",");
        }
        expectedLarge.append("</large-stable>");
        assertThat(result).contains(expectedLarge.toString());
        assertThat(result).contains("<group-uca>Straße,Äpfel,Apfel,</group-uca>");
        assertThat(result).contains("<fn-sort>Apfel,Äpfel,Straße,Strasse</fn-sort>");
        assertThat(result).contains("<array-sort>Apfel,Äpfel,Straße,Strasse</array-sort>");
    }

    @Test
    void testFnSortMixedTypesWithUcaThrowsXPTY0004() {
        String xml = "<r/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:value-of select="sort(('a', 1, 'b'),
                                'http://www.w3.org/2013/collation/UCA?lang=de;strength=secondary')"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> runTransform(xml, xslt, null))
                .isInstanceOf(TypeError.class)
                .extracting(e -> ((TypeError) e).getErrorCode())
                .isEqualTo("XPTY0004");
    }

    private static String runTransform(String xml, String xslt, ZoneOffset implicitTimezone) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));
        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        if (implicitTimezone != null) {
            Controller controller = new Controller(compiled.getExecutable());
            controller.setDynamicContext(DynamicContext.of(OffsetDateTime.now(implicitTimezone), implicitTimezone, null));
            controller.run(() -> compiled.transform(controller, xmlStore, serializer));
        } else {
            compiled.transform(xmlStore, serializer);
        }
        return writer.toString();
    }
}

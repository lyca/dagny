// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class KeyTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    @Test
    void testBasicKeyLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="emp-by-dept" match="employee" use="@dept"/>
                    <xsl:template match="/">
                        <departments>
                            <sales>
                                <xsl:for-each select="key('emp-by-dept', 'sales')">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </sales>
                            <it>
                                <xsl:for-each select="key('emp-by-dept', 'it')">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </it>
                        </departments>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <company>
                    <employee name="Alice" dept="sales"/>
                    <employee name="Bob" dept="it"/>
                    <employee name="Charlie" dept="sales"/>
                    <employee name="Dave" dept="hr"/>
                </company>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<sales><name>Alice</name><name>Charlie</name></sales>");
        assertThat(res1).contains("<it><name>Bob</name></it>");
    }

    @Test
    void testKeyWithSequenceLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="item-by-category" match="item" use="@category"/>
                    <xsl:template match="/">
                        <selected>
                            <xsl:for-each select="key('item-by-category', ('books', 'games'))">
                                <item id="{@id}"/>
                            </xsl:for-each>
                        </selected>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <store>
                    <item id="1" category="books"/>
                    <item id="2" category="food"/>
                    <item id="3" category="games"/>
                    <item id="4" category="books"/>
                </store>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<item id=\"1\"></item>");
        assertThat(res1).contains("<item id=\"3\"></item>");
        assertThat(res1).contains("<item id=\"4\"></item>");
        assertThat(res1).doesNotContain("<item id=\"2\"");
    }

    @Test
    void testMergedKeysSameName() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="person-by-id" match="customer" use="@id"/>
                    <xsl:key name="person-by-id" match="supplier" use="@id"/>
                    <xsl:template match="/">
                        <result>
                            <p1><xsl:value-of select="key('person-by-id', 'P100')/@name"/></p1>
                            <p2><xsl:value-of select="key('person-by-id', 'P200')/@name"/></p2>
                        </result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <directory>
                    <customer id="P100" name="CustA"/>
                    <supplier id="P200" name="SuppB"/>
                </directory>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<p1>CustA</p1>");
        assertThat(res1).contains("<p2>SuppB</p2>");
    }

    @Test
    void testFnIdLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <first><xsl:value-of select="id('sec1')/title"/></first>
                            <second><xsl:value-of select="id('sec2 sec3')/title"/></second>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <!DOCTYPE doc [
                    <!ATTLIST section id ID #IMPLIED>
                ]>
                <doc>
                    <section id="sec1"><title>Section One</title></section>
                    <section id="sec2"><title>Section Two</title></section>
                    <section id="sec3"><title>Section Three</title></section>
                </doc>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<first>Section One</first>");
        assertThat(res1).contains("<second>Section Two Section Three</second>");
    }

    @Test
    void testKeyWithTopSubtree() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="emp-by-dept" match="employee" use="@dept"/>
                    <xsl:template match="/">
                        <out>
                            <b1>
                                <xsl:for-each select="key('emp-by-dept', 'sales', /company/branch[@id='b1'])">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </b1>
                            <b2>
                                <xsl:for-each select="key('emp-by-dept', 'sales', /company/branch[@id='b2'])">
                                    <name><xsl:value-of select="@name"/></name>
                                </xsl:for-each>
                            </b2>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <company>
                    <branch id="b1">
                        <employee name="Alice" dept="sales"/>
                        <employee name="Bob" dept="it"/>
                    </branch>
                    <branch id="b2">
                        <employee name="Charlie" dept="sales"/>
                    </branch>
                </company>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<b1><name>Alice</name></b1>");
        assertThat(res1).contains("<b2><name>Charlie</name></b2>");
    }


    @Test
    void testCircularityKeyMatchThrowsXTDE0640() throws Exception {
        String xslt = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="2.0">
                  <xsl:key name="k" match="a[@code=$p]" use="@code"/>
                  <xsl:param name="p" select="key('k', '2')"/>
                  <xsl:template match="/">
                      <out total="{sum(key('k', '2')/@value)}"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <t04>
                  <a id="a" code="1" value="10"/>
                  <a id="b" code="2" value="20"/>
                  <a id="c" code="2" value="30"/>
                  <a id="d" code="1" value="40"/>
                </t04>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> runTransform(stylesheet, xml))
                .isInstanceOf(de.lyca.dagny.runtime.error.DynamicError.class)
                .hasMessageContaining("XTDE0640");
    }

    @Test
    void testNumericKeyUsesXPathEqPromotionAndNaNIsNeverEqual() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:key name="num" match="item" use="number(@n)"/>
                    <xsl:key name="flt" match="fitem" use="xs:float(@n)"/>
                    <xsl:key name="comp" match="citem" use="(string(@k), number(@n))" composite="yes"/>
                    <xsl:template match="/">
                        <out>
                            <dbl-dec><xsl:value-of select="key('num', 3.7)/@id"/></dbl-dec>
                            <flt-dec><xsl:value-of select="key('flt', 1.1)/@id"/></flt-dec>
                            <flt-dbl><xsl:value-of select="key('flt', xs:double('1.1'))/@id"/></flt-dbl>
                            <nan-hit><xsl:value-of select="count(key('num', number('NaN')))"/></nan-hit>
                            <comp-hit><xsl:value-of select="key('comp', ('x', 3.7))/@id"/></comp-hit>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <root>
                    <item id="d37" n="3.7"/>
                    <item id="bad" n="not-a-number"/>
                    <fitem id="f11" n="1.1"/>
                    <citem id="c37" k="x" n="3.7"/>
                </root>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<dbl-dec>d37</dbl-dec>");
        assertThat(res).contains("<flt-dec>f11</flt-dec>");
        assertThat(res).contains("<flt-dbl></flt-dbl>");
        assertThat(res).contains("<nan-hit>0</nan-hit>");
        assertThat(res).contains("<comp-hit>c37</comp-hit>");
    }

    @Test
    void testLargeScale10000ElementsAnd10000KeyLookupsUnderOneSecond() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="item-by-id" match="item" use="@id"/>
                    <xsl:template match="/">
                        <out total="{sum(for $r in /doc/ref return number(key('item-by-id', $r/@target)/@v))}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        final int n = 10_000;
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("doc");
        for (int i = 0; i < n; i++) {
            b.startElement("item");
            b.addAttribute("id", "k" + i);
            b.addAttribute("v", "1");
            b.endElement();
        }
        for (int i = 0; i < n; i++) {
            b.startElement("ref");
            b.addAttribute("target", "k" + ((i * 7919) % n));
            b.endElement();
        }
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        long startNanos = System.nanoTime();
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        assertThat(writer.toString()).contains("total=\"10000\"");
        assertThat(elapsedMs).isLessThan(1000L);
    }

    @Test
    void testDeeplyNestedTree3000LevelsWithoutStackOverflow() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="by-code" match="item" use="@code"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="key('by-code', 'deep')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        final int depth = 3_000;
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        for (int i = 0; i < depth; i++) {
            b.startElement("n");
        }
        b.startElement("item");
        b.addAttribute("code", "deep");
        b.addText("leaf-ok");
        b.endElement();
        for (int i = 0; i < depth; i++) {
            b.endElement();
        }
        b.endDocument();
        FlatNodeStore store = b.build();

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        assertThat(writer.toString()).contains("<out>leaf-ok</out>");
    }

    @Test
    void testCompositeKeyAttributesSubtreeAndNanInCompositeKey() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="comp" match="entry" use="(@group, number(@num))" composite="yes"/>
                    <xsl:key name="attr-key" match="@code" use="."/>
                    <xsl:template match="/">
                        <out>
                            <all><xsl:value-of select="key('comp', ('g1', 10))/@id" separator=","/></all>
                            <top-b2><xsl:value-of select="key('comp', ('g1', 10), /root/sub[@id='s2'])/@id" separator=","/></top-b2>
                            <nan-comp><xsl:value-of select="count(key('comp', ('g1', number('NaN'))))"/></nan-comp>
                            <attrs><xsl:value-of select="count(key('attr-key', 'X', /root/sub[@id='s2']))"/></attrs>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <root>
                    <sub id="s1">
                        <entry id="e1" group="g1" num="10" code="X"/>
                        <entry id="e2" group="g1" num="bad" code="X"/>
                    </sub>
                    <sub id="s2">
                        <entry id="e3" group="g1" num="10" code="X"/>
                        <entry id="e4" group="g1" num="10" code="Y"/>
                    </sub>
                </root>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<all>e1,e3,e4</all>");
        assertThat(res).contains("<top-b2>e3,e4</top-b2>");
        assertThat(res).contains("<nan-comp>0</nan-comp>");
        assertThat(res).contains("<attrs>1</attrs>");
    }

    @Test
    void testLargeScale10000XmlIdLookupsUnderOneSecond() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out total="{sum(for $r in /doc/ref return number(id($r/@target)/@v))}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        final int n = 10_000;
        FlatNodeStoreBuilder b = FlatNodeStore.builder();
        b.startDocument();
        b.startElement("doc");
        for (int i = 0; i < n; i++) {
            b.startElement("item");
            b.addAttribute("xml", NamePool.NS_XML, "id", "id_" + i);
            b.addAttribute("v", "1");
            b.endElement();
        }
        for (int i = 0; i < n; i++) {
            b.startElement("ref");
            b.addAttribute("target", "id_" + ((i * 7919) % n));
            b.endElement();
        }
        b.endElement();
        b.endDocument();
        FlatNodeStore store = b.build();

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        long startNanos = System.nanoTime();
        StringWriter writer = new StringWriter();
        compiled.transform(store, new XmlSerializer(writer));
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        assertThat(writer.toString()).contains("total=\"10000\"");
        assertThat(elapsedMs).isLessThan(1000L);
    }

    @Test
    void testIdSecondArgResolvesDocumentRootAndElementWithId() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <via-id><xsl:value-of select="id('target', /root/other/dummy)"/></via-id>
                            <via-ewi><xsl:value-of select="element-with-id('target')"/></via-ewi>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<root><holder xml:id=\"target\">ok</holder><other><dummy/></other></root>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<via-id>ok</via-id>");
        assertThat(res).contains("<via-ewi>ok</via-ewi>");
    }

    @Test
    void testDotPatternKeyMatchesNamespaceNodesInDocumentAndSubtree() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="ns-dot" match="." use="local-name()"/>
                    <xsl:key name="ns-pred" match=".[local-name() = 'p2']" use="string(.)"/>
                    <xsl:key name="ns-union" match="leaf | ." use="local-name()"/>
                    <xsl:template match="/">
                        <out>
                            <all-p1><xsl:value-of select="key('ns-dot', 'p1')"/></all-p1>
                            <sub2-p1><xsl:value-of select="count(key('ns-dot', 'p1', /root/sub2))"/></sub2-p1>
                            <sub2-p2><xsl:value-of select="key('ns-dot', 'p2', /root/sub2)"/></sub2-p2>
                            <pred-p2><xsl:value-of select="local-name(key('ns-pred', 'urn:two'))"/></pred-p2>
                            <union-p1><xsl:value-of select="key('ns-union', 'p1')"/></union-p1>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <root>
                    <sub1 xmlns:p1="urn:one"><leaf/></sub1>
                    <sub2 xmlns:p2="urn:two"/>
                </root>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        assertThat(stylesheet.keys()).allSatisfy(k -> assertThat(k.mayMatchNamespaceNode()).isTrue());
        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<all-p1>urn:one urn:one</all-p1>");
        assertThat(res).contains("<sub2-p1>0</sub2-p1>");
        assertThat(res).contains("<sub2-p2>urn:two</sub2-p2>");
        assertThat(res).contains("<pred-p2>p2</pred-p2>");
        assertThat(res).contains("<union-p1>urn:one urn:one</union-p1>");
    }

    @Test
    void testKeyPreFilterMetadataAndCompiledFastPaths() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="urn:prod"
                                exclude-result-prefixes="p">
                    <xsl:key name="by-sku" match="product" use="@sku"/>
                    <xsl:key name="active-sku" match="product[@active='yes']" use="@sku"/>
                    <xsl:key name="ns-prod" match="p:item" use="@p:code"/>
                    <xsl:key name="attr-sku" match="@sku" use="."/>
                    <xsl:key name="missing-el" match="does-not-exist" use="@sku"/>
                    <xsl:key name="missing-attr" match="product" use="@no-such-attr"/>
                    <xsl:key name="comp-attr" match="product" use="@sku" composite="yes"/>
                    <xsl:key name="multi" match="product" use="@sku"/>
                    <xsl:key name="multi" match="does-not-exist" use="@sku"/>
                    <xsl:key name="multi" match="extra">
                        <xsl:value-of select="@sku"/>
                    </xsl:key>
                    <xsl:template match="/">
                        <out>
                            <sku><xsl:value-of select="key('by-sku', 'S2')"/></sku>
                            <active><xsl:value-of select="key('active-sku', 'S1')"/>|<xsl:value-of select="key('active-sku', 'S2')"/></active>
                            <ns><xsl:value-of select="key('ns-prod', 'N1')"/></ns>
                            <attr><xsl:value-of select="count(key('attr-sku', 'S1'))"/></attr>
                            <miss-el><xsl:value-of select="count(key('missing-el', 'S1'))"/></miss-el>
                            <miss-attr><xsl:value-of select="count(key('missing-attr', 'S1'))"/></miss-attr>
                            <comp><xsl:value-of select="key('comp-attr', 'S2')"/></comp>
                            <multi><xsl:value-of select="key('multi', 'S1')" separator=","/></multi>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <catalog xmlns:p="urn:prod">
                    <product sku="S1" active="no">P1</product>
                    <product sku="S2" active="yes">P2</product>
                    <extra sku="S1">E1</extra>
                    <p:item p:code="N1">NS1</p:item>
                </catalog>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        KeyDefinition bySku = stylesheet.keys().get(0);
        assertThat(bySku.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(bySku.targetNameUri()).isEmpty();
        assertThat(bySku.targetLocalName()).isEqualTo("product");
        assertThat(bySku.isSimpleNameMatch()).isTrue();
        assertThat(bySku.simpleUseAttributeUri()).isEmpty();
        assertThat(bySku.simpleUseAttributeLocalName()).isEqualTo("sku");

        KeyDefinition activeSku = stylesheet.keys().get(1);
        assertThat(activeSku.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(activeSku.targetLocalName()).isEqualTo("product");
        assertThat(activeSku.isSimpleNameMatch()).isFalse();
        assertThat(activeSku.simpleUseAttributeLocalName()).isEqualTo("sku");

        KeyDefinition nsProd = stylesheet.keys().get(2);
        assertThat(nsProd.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(nsProd.targetNameUri()).isEqualTo("urn:prod");
        assertThat(nsProd.targetLocalName()).isEqualTo("item");
        assertThat(nsProd.isSimpleNameMatch()).isTrue();
        assertThat(nsProd.simpleUseAttributeUri()).isEqualTo("urn:prod");
        assertThat(nsProd.simpleUseAttributeLocalName()).isEqualTo("code");

        KeyDefinition attrSku = stylesheet.keys().get(3);
        assertThat(attrSku.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(attrSku.targetLocalName()).isEqualTo("sku");
        assertThat(attrSku.isSimpleNameMatch()).isTrue();
        assertThat(attrSku.simpleUseAttributeLocalName()).isNull();

        String res = runTransform(stylesheet, xml);
        assertThat(res).contains("<sku>P2</sku>");
        assertThat(res).contains("<active>|P2</active>");
        assertThat(res).contains("<ns>NS1</ns>");
        assertThat(res).contains("<attr>2</attr>");
        assertThat(res).contains("<miss-el>0</miss-el>");
        assertThat(res).contains("<miss-attr>0</miss-attr>");
        assertThat(res).contains("<comp>P2</comp>");
        assertThat(res).contains("<multi>P1,E1</multi>");
    }
}

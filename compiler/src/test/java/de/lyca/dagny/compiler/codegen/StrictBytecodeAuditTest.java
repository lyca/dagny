// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Templates;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies that standard XSLT 3.0 constructs execute purely in compiled JVM bytecode
 * without falling back to the AST tree-walking interpreter when {@code strictBytecodeOnly}
 * is enabled, while explicit {@code xsl:evaluate} remains permitted.
 */
class StrictBytecodeAuditTest {

    private static String transformStrict(String xslt, String xml) throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTransformer transformer = (DagnyTransformer) templates.newTransformer();
        transformer.setOptions(transformer.options().toBuilder().strictBytecodeOnly(true).build());
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));
        return out.toString();
    }

    @Test
    void testComprehensiveXslt30ConstructsRunWithoutAstInterpreterFallback() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:f="urn:audit">
                    <xsl:mode use-accumulators="total"/>
                    <xsl:mode name="sc" on-no-match="shallow-copy" use-accumulators="total"/>
                    <xsl:mode name="ss" on-no-match="shallow-skip"/>

                    <xsl:key name="by-cat" match="item" use="@cat"/>
                    <xsl:key name="by-seq" match="item">
                        <xsl:sequence select="upper-case(@cat)"/>
                    </xsl:key>

                    <xsl:accumulator name="total" as="xs:integer" initial-value="0">
                        <xsl:accumulator-rule match="item" phase="start" select="$value + xs:integer(@val)"/>
                        <xsl:accumulator-rule match="item" phase="end">
                            <xsl:sequence select="$value + 1"/>
                        </xsl:accumulator-rule>
                    </xsl:accumulator>

                    <xsl:function name="f:make-adder" as="function(xs:integer) as xs:integer">
                        <xsl:param name="base" as="xs:integer"/>
                        <xsl:sequence select="function($x as xs:integer) as xs:integer { $base + $x }"/>
                    </xsl:function>

                    <xsl:attribute-set name="dyn-attrs">
                        <xsl:attribute name="{'a-' || @cat}" namespace="{'urn:ns:' || @cat}" select="(@val, 'ok')" separator="{','}"/>
                        <xsl:attribute name="static-attr" select="'yes'"/>
                    </xsl:attribute-set>

                    <xsl:template match="document-node(element(root))">
                        <out>
                            <templates>
                                <xsl:apply-templates select="root/list/item[@flag = 'yes'] | root/list/special">
                                    <xsl:sort select="xs:integer(@val)" data-type="number" order="{'descending'}"/>
                                </xsl:apply-templates>
                            </templates>
                            <keys>
                                <xsl:value-of select="string-join(key('by-cat', 'a')/text(), ',')"/>
                                <xsl:text>|</xsl:text>
                                <xsl:value-of select="string-join(key('by-seq', 'B')/text(), ',')"/>
                            </keys>
                            <acc>
                                <xsl:apply-templates select="." mode="sc"/>
                            </acc>
                            <skip>
                                <xsl:apply-templates select="root/list/item[1]" mode="ss"/>
                            </skip>
                            <group-nodes>
                                <xsl:for-each-group select="root/list/item" group-by="@cat">
                                    <xsl:sort select="current-grouping-key()"/>
                                    <g k="{current-grouping-key()}" c="{count(current-group())}"/>
                                </xsl:for-each-group>
                            </group-nodes>
                            <group-atomics>
                                <xsl:for-each-group select="('x', 'y', 'x', 'z')" group-by=".">
                                    <xsl:sort select="." order="descending"/>
                                    <ga k="{current-grouping-key()}" n="{count(current-group())}"/>
                                </xsl:for-each-group>
                            </group-atomics>
                            <group-adj>
                                <xsl:for-each-group select="root/list/item" group-adjacent="@cat">
                                    <adj k="{current-grouping-key()}" n="{count(current-group())}"/>
                                </xsl:for-each-group>
                            </group-adj>
                            <group-bounds>
                                <xsl:for-each-group select="root/list/item" group-starting-with="item[@cat='a']">
                                    <gs n="{count(current-group())}"/>
                                </xsl:for-each-group>
                                <xsl:for-each-group select="root/list/item" group-ending-with="item[@cat='b']">
                                    <ge n="{count(current-group())}"/>
                                </xsl:for-each-group>
                            </group-bounds>
                            <group-atomic-bounds>
                                <xsl:for-each-group select="('H', 'x', 'y', 'H', 'z')" group-starting-with=".[. = 'H']">
                                    <ags><xsl:value-of select="string-join(current-group(), '-')"/></ags>
                                </xsl:for-each-group>
                                <xsl:for-each-group select="(1, 2, 3, 4)" group-ending-with=".[. mod 2 = 0]">
                                    <age><xsl:value-of select="string-join(current-group() ! string(.), ':')"/></age>
                                </xsl:for-each-group>
                            </group-atomic-bounds>
                            <sort-atomics>
                                <xsl:for-each select="(3, 1, 2)">
                                    <xsl:sort select="." data-type="number"/>
                                    <v><xsl:value-of select="."/></v>
                                </xsl:for-each>
                            </sort-atomics>
                            <merge>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" select="root/list/item" sort-before-merge="yes">
                                        <xsl:merge-key select="@cat"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="root/extra/item" sort-before-merge="yes">
                                        <xsl:merge-key select="@cat"/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <m k="{current-merge-key()}" c="{count(current-merge-group())}"/>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </merge>
                            <iterate>
                                <xsl:iterate select="(10, 20, 30)">
                                    <xsl:param name="sum" select="0" as="xs:integer"/>
                                    <xsl:on-completion>
                                        <done><xsl:value-of select="$sum"/></done>
                                    </xsl:on-completion>
                                    <xsl:choose>
                                        <xsl:when test=". = 30">
                                            <xsl:break select="$sum + ."/>
                                        </xsl:when>
                                        <xsl:otherwise>
                                            <xsl:next-iteration>
                                                <xsl:with-param name="sum" select="$sum + ."/>
                                            </xsl:next-iteration>
                                        </xsl:otherwise>
                                    </xsl:choose>
                                </xsl:iterate>
                            </iterate>
                            <hof>
                                <xsl:variable name="add5" select="f:make-adder(5)"/>
                                <xsl:value-of select="string-join(for-each((1, 2, 3), $add5) ! string(.), ',')"/>
                            </hof>
                            <arrays>
                                <xsl:apply-templates select="array { 'u', 'v' }"/>
                            </arrays>
                            <avt-elem>
                                <xsl:element name="tag-{'ok'}" namespace="{'urn:elem'}">
                                    <xsl:attribute name="{'k-' || '1'}" select="'v1'"/>
                                    <xsl:processing-instruction name="{'pi-' || 'target'}">body</xsl:processing-instruction>
                                    <xsl:text>hi</xsl:text>
                                </xsl:element>
                            </avt-elem>
                            <attr-set>
                                <xsl:for-each select="root/list/item[1]">
                                    <xsl:element name="box" use-attribute-sets="dyn-attrs"/>
                                </xsl:for-each>
                            </attr-set>
                            <analyze>
                                <xsl:analyze-string select="'a1B2'" regex="{'[a-z]'}" flags="{'i'}">
                                    <xsl:matching-substring><m><xsl:value-of select="."/></m></xsl:matching-substring>
                                    <xsl:non-matching-substring><u-char><xsl:value-of select="."/></u-char></xsl:non-matching-substring>
                                </xsl:analyze-string>
                            </analyze>
                            <numbers>
                                <xsl:for-each select="root/list/item">
                                    <n><xsl:number count="item" from="list" format="{if (position() = 1) then 'A' else '1'}"/></n>
                                </xsl:for-each>
                            </numbers>
                        </out>
                    </xsl:template>

                    <xsl:template match="item[@flag = 'yes']" priority="1">
                        <i v="{@val}"><xsl:value-of select="."/></i>
                    </xsl:template>

                    <xsl:template match="item[following-sibling::item]" priority="2">
                        <xsl:next-match/>
                    </xsl:template>

                    <xsl:template match="item[position() &gt; 0]" mode="sc">
                        <xsl:copy>
                            <xsl:attribute name="after" select="accumulator-after('total')"/>
                            <xsl:attribute name="{'dyn'}" select="accumulator-before('total')"/>
                            <xsl:apply-templates mode="sc"/>
                        </xsl:copy>
                    </xsl:template>

                    <xsl:template match="@*" mode="ss">
                        <a name="{local-name()}"><xsl:value-of select="."/></a>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <root>
                    <list>
                        <item cat="a" val="10" flag="yes">one</item>
                        <item cat="b" val="20" flag="yes">two</item>
                        <item cat="a" val="5" flag="no">three</item>
                    </list>
                    <extra>
                        <item cat="a" val="7">four</item>
                    </extra>
                </root>
                """;

        String result = transformStrict(xslt, xml);
        assertThat(result).contains("<templates><i v=\"20\">two</i><i v=\"10\">one</i></templates>");
        assertThat(result).contains("<keys>one,three,four|two</keys>");
        assertThat(result).contains("<skip><a name=\"cat\">a</a><a name=\"val\">10</a><a name=\"flag\">yes</a></skip>");
        assertThat(result).contains("<group-nodes><g k=\"a\" c=\"2\"></g><g k=\"b\" c=\"1\"></g></group-nodes>");
        assertThat(result).contains("<group-atomics><ga k=\"z\" n=\"1\"></ga><ga k=\"y\" n=\"1\"></ga><ga k=\"x\" n=\"2\"></ga></group-atomics>");
        assertThat(result).contains("<group-adj><adj k=\"a\" n=\"1\"></adj><adj k=\"b\" n=\"1\"></adj><adj k=\"a\" n=\"1\"></adj></group-adj>");
        assertThat(result).contains("<group-bounds><gs n=\"2\"></gs><gs n=\"1\"></gs><ge n=\"2\"></ge><ge n=\"1\"></ge></group-bounds>");
        assertThat(result).contains("<group-atomic-bounds><ags>H-x-y</ags><ags>H-z</ags><age>1:2</age><age>3:4</age></group-atomic-bounds>");
        assertThat(result).contains("<sort-atomics><v>1</v><v>2</v><v>3</v></sort-atomics>");
        assertThat(result).contains("<merge><m k=\"a\" c=\"3\"></m><m k=\"b\" c=\"1\"></m></merge>");
        assertThat(result).contains("<iterate>60</iterate>");
        assertThat(result).contains("<hof>6,7,8</hof>");
        assertThat(result).contains("<arrays>uv</arrays>");
        assertThat(result).contains("<avt-elem><tag-ok k-1=\"v1\" xmlns=\"urn:elem\"><?pi-target body?>hi</tag-ok></avt-elem>");
        assertThat(result).contains("a-a=\"10,ok\"");
        assertThat(result).contains("urn:ns:a");
        assertThat(result).contains("static-attr=\"yes\"");
        assertThat(result).contains("<analyze><m>a</m><u-char>1</u-char><m>B</m><u-char>2</u-char></analyze>");
        assertThat(result).contains("<numbers><n>A</n><n>2</n><n>3</n></numbers>");
        assertThat(result).contains("after=\"11\"");
    }

    @Test
    void testApplyImportsAndOverridesRunInStrictBytecodeMode() throws Exception {
        String baseXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <base><xsl:value-of select="."/></base>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import href="base.xsl"/>
                    <xsl:template match="item">
                        <wrap><xsl:apply-imports/></wrap>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        URIResolver resolver = (href, base) -> "base.xsl".equals(href)
                ? new StreamSource(new StringReader(baseXslt))
                : null;
        factory.setURIResolver(resolver);
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(mainXslt)));
        DagnyTransformer transformer = (DagnyTransformer) templates.newTransformer();
        transformer.setOptions(transformer.options().toBuilder().strictBytecodeOnly(true).build());
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc><item>ok</item></doc>")), new StreamResult(out));
        assertThat(out.toString()).contains("<wrap><base>ok</base></wrap>");
    }

    @Test
    void testExplicitXslEvaluateAllowedInStrictBytecodeMode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/doc">
                        <out>
                            <xsl:evaluate xpath="concat('sum(', @expr, ')')" context-item="."
                                          base-uri="{'http://example.com/'}" schema-aware="{'no'}"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc expr='item'><item>4</item><item>6</item></doc>";

        String result = transformStrict(xslt, xml);
        assertThat(result).contains("<out>10</out>");
    }

    @Test
    void testStrictBytecodeGuardRejectsUnexpectedAstFallbacks() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<doc a='1'/>"));
        int docNode = store.getDocumentNode();
        XPathNode exprAst = XPathParser.parse("doc/@a");
        XPathNode matchAst = XPathParser.parse("doc");

        Controller ctrl = new Controller(CompilerRuntimeBridge.SERVICES);
        ctrl.setStrictBytecodeOnly(true);

        assertThatThrownBy(() -> ctrl.evalSequence(store, docNode, exprAst))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");

        assertThatThrownBy(() -> ctrl.evalSequenceWithFocus(store, docNode, 1, 1, exprAst))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");

        assertThatThrownBy(() -> ctrl.evalSequenceWithFocus(IntegerValue.of(7), 1, 1, exprAst))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");

        KeyDefinition keyDef = new KeyDefinition("k", "doc", matchAst, "@a", exprAst);
        assertThatThrownBy(() -> keyDef.matches(store, docNode, ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");
        assertThatThrownBy(() -> keyDef.evaluateUse(store, docNode, ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");

        AccumulatorDefinition accDef = new AccumulatorDefinition(
                "acc", "acc", null, null, "0", exprAst, false,
                List.of(new AccumulatorRule("doc", matchAst, "start-tag", "@a", exprAst, List.of(), 0.0)));
        assertThatThrownBy(() -> accDef.evaluateInitialValue(store, docNode, ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");
        assertThatThrownBy(() -> accDef.evaluateInitialValue(ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");
        assertThatThrownBy(() -> accDef.evaluateStartTag(store, docNode, IntegerValue.of(0), ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST interpreter fallback");

        AttributeValueTemplate dynAvt = AttributeValueTemplate.parse("a-{doc/@a}");
        assertThatThrownBy(() -> ctrl.evaluateAvt(store, docNode, dynAvt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode");
        assertThatThrownBy(() -> ctrl.evaluateAvt(store, docNode, "a-{doc/@a}"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode");
        assertThatThrownBy(() -> ctrl.evaluateAvt(StringValue.of("x"), dynAvt))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode");

        assertThatThrownBy(() -> ctrl.matchesPattern(store, docNode, matchAst))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST pattern matcher fallback in strictBytecodeOnly mode");
        assertThatThrownBy(() -> ctrl.matchesPattern(StringValue.of("x"), XPathParser.parse(".[. = 'x']")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST pattern matcher fallback in strictBytecodeOnly mode");

        AttributeInstruction uncompiledAttr = new AttributeInstruction(
                1, "a-{doc/@a}", null, java.util.Map.of(), "'v'", XPathParser.parse("'v'"),
                List.of(), " ", dynAvt, null, null);
        AttributeSetDefinition uncompiledSet = new AttributeSetDefinition("s", List.of(), List.of(uncompiledAttr));
        assertThatThrownBy(() -> uncompiledSet.apply(store, docNode, new RecordingXmlSerializer(), ctrl))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unexpected AST AVT interpreter fallback in strictBytecodeOnly mode");
    }
}

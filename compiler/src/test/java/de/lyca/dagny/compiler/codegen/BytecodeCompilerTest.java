// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BytecodeCompilerTest {

    @Test
    void testGenerateValidClassBytes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <html><body><h1>Generated</h1></body></html>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestStylesheet_01");

        assertThat(classBytes).isNotNull().isNotEmpty();
        // Magic bytes: 0xCAFEBABE
        assertThat(classBytes[0]).isEqualTo((byte) 0xCA);
        assertThat(classBytes[1]).isEqualTo((byte) 0xFE);
        assertThat(classBytes[2]).isEqualTo((byte) 0xBA);
        assertThat(classBytes[3]).isEqualTo((byte) 0xBE);

        // Verify with Java 25 Class-File API
        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();
    }

    @Test
    void testTemplateMethodsSynthesized() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <html><body><xsl:apply-templates select="catalog/book"/></body></html>
                    </xsl:template>
                    <xsl:template match="book">
                        <div class="book"><xsl:value-of select="title"/></div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestStylesheet_Methods");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        assertThat(methodNames).contains("transform", "template_0", "template_1");
    }

    @Test
    void testCompileAndExecuteGeneratedStylesheet() throws Exception {
        String xml = """
                <catalog>
                  <book id="99">
                    <title>Bytecode Power</title>
                  </book>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <html>
                            <body>
                                <xsl:apply-templates select="catalog/book"/>
                            </body>
                        </html>
                    </xsl:template>

                    <xsl:template match="book">
                        <div class="book" id="{@id}">
                            <h1><xsl:value-of select="title"/></h1>
                        </div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        assertThat(compiled).isNotNull();

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<html>");
        assertThat(result).contains("<div class=\"book\" id=\"99\">");
        assertThat(result).contains("<h1>Bytecode Power</h1>");
        assertThat(result).contains("</div>");
        assertThat(result).contains("</html>");
    }

    @Test
    void testCompileAndExecuteIfAndChoose() throws Exception {
        String xml = """
                <catalog>
                  <item status="active" type="book">Book One</item>
                  <item status="inactive" type="audio">Audio One</item>
                  <item status="active" type="video">Video One</item>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="catalog/item"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item">
                        <xsl:if test="@status = 'active'">
                            <entry>
                                <xsl:choose>
                                    <xsl:when test="@type = 'book'">[BOOK]</xsl:when>
                                    <xsl:when test="@type = 'audio'">[AUDIO]</xsl:when>
                                    <xsl:otherwise>[OTHER]</xsl:otherwise>
                                </xsl:choose>
                                <xsl:value-of select="."/>
                            </entry>
                        </xsl:if>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<entry>[BOOK]Book One</entry>");
        assertThat(result).doesNotContain("Audio One");
        assertThat(result).contains("<entry>[OTHER]Video One</entry>");
    }

    @Test
    void testCompileAndExecuteForEach() throws Exception {
        String xml = """
                <catalog>
                  <dept name="Books">
                    <item price="10">Java 25 Guide</item>
                    <item price="20">Compiler Design</item>
                  </dept>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <ul>
                            <xsl:for-each select="catalog/dept/item">
                                <li><xsl:value-of select="."/>: <xsl:value-of select="@price"/></li>
                            </xsl:for-each>
                        </ul>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<ul>");
        assertThat(result).contains("<li>Java 25 Guide: 10</li>");
        assertThat(result).contains("<li>Compiler Design: 20</li>");
        assertThat(result).contains("</ul>");
    }

    @Test
    void testCompileAndExecuteDynamicNodes() throws Exception {
        String xml = """
                <source tag="article" attr="category" val="tech">Content here</source>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="source">
                        <xsl:element name="{@tag}">
                            <xsl:attribute name="{@attr}" select="@val"/>
                            <xsl:text disable-output-escaping="yes">&lt;escaped&gt;</xsl:text>
                            <xsl:value-of select="."/>
                        </xsl:element>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<article category=\"tech\">");
        assertThat(result).contains("<escaped>");
        assertThat(result).contains("Content here");
        assertThat(result).contains("</article>");
    }

    @Test
    void testCompileAndExecuteCopyAndCopyOf() throws Exception {
        String xml = """
                <article id="a1">
                    <title>The Future of Compilers</title>
                    <body lang="en"><p>Deep copy text</p></body>
                </article>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="article">
                        <xsl:copy>
                            <xsl:copy-of select="@*"/>
                            <heading><xsl:value-of select="title"/></heading>
                            <xsl:copy-of select="body"/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<article id=\"a1\">");
        assertThat(result).contains("<heading>The Future of Compilers</heading>");
        assertThat(result).contains("<body lang=\"en\"><p>Deep copy text</p></body>");
        assertThat(result).contains("</article>");
    }

    @Test
    void testTemplateConflictResolutionAndPriorities() throws Exception {
        String xml = """
                <catalog>
                    <item id="1">Generic</item>
                    <item id="2" priority="high">HighPrio</item>
                    <other>Other</other>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="catalog/*"/></out>
                    </xsl:template>

                    <!-- Wildcard has default priority -0.5 -->
                    <xsl:template match="*">
                        <wildcard><xsl:value-of select="."/></wildcard>
                    </xsl:template>

                    <!-- item has default priority 0.0, so it overrides * -->
                    <xsl:template match="item">
                        <item-default><xsl:value-of select="."/></item-default>
                    </xsl:template>

                    <!-- explicit priority 1.0 overrides item-default for high items -->
                    <xsl:template match="item[@priority='high']" priority="1.0">
                        <item-high><xsl:value-of select="."/></item-high>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // item 1 should be caught by item-default (priority 0.0 > -0.5)
        assertThat(result).contains("<item-default>Generic</item-default>");
        // item 2 should be caught by item-high (priority 1.0 > 0.0)
        assertThat(result).contains("<item-high>HighPrio</item-high>");
        // other should be caught by wildcard (priority -0.5)
        assertThat(result).contains("<wildcard>Other</wildcard>");
    }

    @Test
    void testTemplateUnionPatterns() throws Exception {
        String xml = """
                <catalog>
                    <book>Book Content</book>
                    <article>Article Content</article>
                    <news>News Content</news>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="catalog/*"/></out>
                    </xsl:template>

                    <xsl:template match="book | article">
                        <pub><xsl:value-of select="."/></pub>
                    </xsl:template>

                    <xsl:template match="news">
                        <feed><xsl:value-of select="."/></feed>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<pub>Book Content</pub>");
        assertThat(result).contains("<pub>Article Content</pub>");
        assertThat(result).contains("<feed>News Content</feed>");
    }

    @Test
    void testCompileAndExecutePositionAndNumericPredicates() throws Exception {
        String xml = """
                <catalog>
                    <item id="1">First</item>
                    <item id="2">Second</item>
                    <item id="3">Third</item>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <first><xsl:value-of select="catalog/item[1]"/></first>
                            <last><xsl:value-of select="catalog/item[last()]"/></last>
                            <middle><xsl:value-of select="catalog/item[position() = 2]"/></middle>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<first>First</first>");
        assertThat(result).contains("<last>Third</last>");
        assertThat(result).contains("<middle>Second</middle>");
    }

    @Test
    void testCompileAndExecuteVariablesAndParameters() throws Exception {
        String xml = """
                <catalog>
                    <item id="1"><price>100</price></item>
                    <item id="2"><price>200</price></item>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="currency" select="'EUR'"/>

                    <xsl:template match="/">
                        <out currency="{$currency}">
                            <xsl:apply-templates select="catalog/item[1]">
                                <xsl:with-param name="tax" select="19"/>
                            </xsl:apply-templates>
                            <xsl:apply-templates select="catalog/item[2]"/>
                        </out>
                    </xsl:template>

                    <xsl:template match="item">
                        <xsl:param name="tax" select="0"/>
                        <xsl:variable name="discount" select="10"/>
                        <entry id="{@id}" total="{price + $tax - $discount}">
                            <xsl:value-of select="price + $tax - $discount"/>
                        </entry>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // Global variable in AVT:
        assertThat(result).contains("<out currency=\"EUR\">");
        // Item 1 with parameter tax=19, discount=10: 100 + 19 - 10 = 109.0
        assertThat(result).contains("<entry id=\"1\" total=\"109\">109</entry>");
        // Item 2 with default parameter tax=0, discount=10: 200 + 0 - 10 = 190.0
        assertThat(result).contains("<entry id=\"2\" total=\"190\">190</entry>");
    }

    @Test
    void testCompileAndExecuteNamedTemplatesAndSequence() throws Exception {
        String xml = """
                <catalog>
                    <item name="Widget" count="3"/>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:call-template name="renderBanner">
                                <xsl:with-param name="headline" select="'Welcome!'"/>
                            </xsl:call-template>
                            <xsl:apply-templates select="catalog/item"/>
                        </root>
                    </xsl:template>

                    <xsl:template name="renderBanner">
                        <xsl:param name="headline" select="'Default Headline'"/>
                        <banner><xsl:sequence select="$headline"/></banner>
                    </xsl:template>

                    <xsl:template match="item">
                        <product>
                            <xsl:sequence select="@name"/>
                        </product>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<root>");
        assertThat(result).contains("<banner>Welcome!</banner>");
        // Attribute node produced by sequence inside product element creates attribute:
        assertThat(result).contains("<product name=\"Widget\">");
        assertThat(result).contains("</root>");
    }

    @Test
    void testCompileAndExecuteModalTemplates() throws Exception {
        String xml = """
                <catalog>
                    <item id="1"><title>Alpha</title></item>
                    <item id="2"><title>Beta</title></item>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <toc>
                                <xsl:apply-templates select="catalog/item" mode="toc"/>
                            </toc>
                            <details>
                                <xsl:apply-templates select="catalog/item"/>
                            </details>
                        </out>
                    </xsl:template>

                    <!-- Default mode template -->
                    <xsl:template match="item">
                        <detail id="{@id}"><xsl:value-of select="title"/></detail>
                    </xsl:template>

                    <!-- Modal template with mode="#current" recursive call -->
                    <xsl:template match="item" mode="toc">
                        <li><xsl:apply-templates select="title" mode="#current"/></li>
                    </xsl:template>

                    <xsl:template match="title" mode="toc">
                        <xsl:value-of select="."/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<toc><li>Alpha</li><li>Beta</li></toc>");
        assertThat(result).contains("<details><detail id=\"1\">Alpha</detail><detail id=\"2\">Beta</detail></details>");
    }

    @Test
    void testCompileAndExecuteTunnelParameters() throws Exception {
        String xml = """
                <wrapper>
                    <container>
                        <leaf val="Hello"/>
                    </container>
                </wrapper>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="wrapper/container">
                                <xsl:with-param name="theme" select="'dark'" tunnel="yes"/>
                                <xsl:with-param name="nonTunnel" select="'initial'"/>
                            </xsl:apply-templates>
                        </out>
                    </xsl:template>

                    <!-- container does NOT declare theme tunnel param or forward it explicitly -->
                    <xsl:template match="container">
                        <xsl:param name="nonTunnel" select="'default-container'"/>
                        <box containerParam="{$nonTunnel}">
                            <xsl:apply-templates select="leaf"/>
                        </box>
                    </xsl:template>

                    <!-- leaf declares theme tunnel param and nonTunnel param -->
                    <xsl:template match="leaf">
                        <xsl:param name="theme" select="'light'" tunnel="yes"/>
                        <xsl:param name="nonTunnel" select="'default-leaf'"/>
                        <item theme="{$theme}" nonTunnel="{$nonTunnel}"><xsl:value-of select="@val"/></item>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // container received nonTunnel="initial"
        assertThat(result).contains("<box containerParam=\"initial\">");
        // leaf received tunnel="dark" transparently through container, and nonTunnel="default-leaf"
        assertThat(result).contains("<item");
        assertThat(result).contains("theme=\"dark\"");
        assertThat(result).contains("nonTunnel=\"default-leaf\"");
        assertThat(result).contains(">Hello</item>");
    }

    @Test
    void testCompileAndExecuteForEachSort() throws Exception {
        String xml = """
                <catalog>
                  <item name="Book" price="25"/>
                  <item name="Pen" price="3"/>
                  <item name="Laptop" price="1200"/>
                  <item name="Notebook" price="15"/>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <catalog>
                            <xsl:for-each select="catalog/item">
                                <xsl:sort select="@price" data-type="number" order="descending"/>
                                <product price="{@price}"><xsl:value-of select="@name"/></product>
                            </xsl:for-each>
                        </catalog>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // Should be sorted by price descending: Laptop (1200), Book (25), Notebook (15), Pen (3)
        assertThat(result).contains(
                "<product price=\"1200\">Laptop</product>" +
                "<product price=\"25\">Book</product>" +
                "<product price=\"15\">Notebook</product>" +
                "<product price=\"3\">Pen</product>"
        );
    }

    @Test
    void testCompileAndExecuteApplyTemplatesSort() throws Exception {
        String xml = """
                <org>
                  <emp dept="Sales" rank="2">Bob</emp>
                  <emp dept="Engineering" rank="1">Alice</emp>
                  <emp dept="Sales" rank="1">Charlie</emp>
                  <emp dept="Engineering" rank="2">Dave</emp>
                </org>
                """;

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <roster>
                            <xsl:apply-templates select="org/emp">
                                <xsl:sort select="@dept" order="ascending"/>
                                <xsl:sort select="@rank" data-type="number" order="ascending"/>
                            </xsl:apply-templates>
                        </roster>
                    </xsl:template>

                    <xsl:template match="emp">
                        <entry dept="{@dept}" rank="{@rank}"><xsl:value-of select="."/></entry>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        // Engineering 1 (Alice), Engineering 2 (Dave), Sales 1 (Charlie), Sales 2 (Bob)
        assertThat(result).contains(
                "<entry dept=\"Engineering\" rank=\"1\">Alice</entry>" +
                "<entry dept=\"Engineering\" rank=\"2\">Dave</entry>" +
                "<entry dept=\"Sales\" rank=\"1\">Charlie</entry>" +
                "<entry dept=\"Sales\" rank=\"2\">Bob</entry>"
        );
    }

    @Test
    void testIndexedDispatchMethodsExistOnGeneratedClass() throws Exception {
        String xslt = """
                <xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\">
                    <xsl:template match=\"a\">Alpha</xsl:template>
                    <xsl:template match=\"@id\">Id</xsl:template>
                    <xsl:template match=\"text()\">Text</xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        Class<?> clazz = compiled.getClass();

        // Verify decomposed kind-specific sub-methods exist
        assertThat(clazz.getDeclaredMethod("applyTemplates_document",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_element",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_attribute",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_text",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_comment",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_pi",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_namespace",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();

        assertThat(clazz.getDeclaredMethod("applyTemplates_item",
                de.lyca.dagny.runtime.transform.Controller.class,
                de.lyca.dagny.runtime.nodestore.NodeStore.class,
                int.class, String.class,
                de.lyca.dagny.runtime.serializer.XmlSerializer.class)).isNotNull();
    }

    @Test
    void testIndexedElementAndAttributeDispatch() throws Exception {
        String xml = """
                <catalog id=\"c1\">
                    <book id=\"b1\" isbn=\"123\">Programming</book>
                    <pen id=\"p1\" color=\"blue\">Ink</pen>
                    <other code=\"x\">Misc</other>
                </catalog>
                """;

        String xslt = """
                <xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\">
                    <xsl:template match=\"/\">
                        <out><xsl:apply-templates select=\"catalog/* | catalog/@*\"/></out>
                    </xsl:template>

                    <!-- Element specific lookupswitch cases -->
                    <xsl:template match=\"book\">
                        <got-book id=\"{@id}\"><xsl:value-of select=\".\"/></got-book>
                    </xsl:template>

                    <xsl:template match=\"pen\">
                        <got-pen color=\"{@color}\"><xsl:value-of select=\".\"/></got-pen>
                    </xsl:template>

                    <!-- Element wildcard case -->
                    <xsl:template match=\"*\">
                        <got-wildcard><xsl:value-of select=\".\"/></got-wildcard>
                    </xsl:template>

                    <!-- Attribute specific lookupswitch case -->
                    <xsl:template match=\"@id\">
                        <attr-id><xsl:value-of select=\".\"/></attr-id>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<got-book id=\"b1\">Programming</got-book>");
        assertThat(result).contains("<got-pen color=\"blue\">Ink</got-pen>");
        assertThat(result).contains("<got-wildcard>Misc</got-wildcard>");
        assertThat(result).contains("<attr-id>c1</attr-id>");
    }

    @Test
    void testIndexedAllNodeKindsDispatch() throws Exception {
        String xml = """
                <doc>
                    <!-- a comment -->
                    <?my-pi info?>
                    <item id=\"1\">TextContent</item>
                </doc>
                """;

        String xslt = """
                <xsl:stylesheet version=\"3.0\" xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\">
                    <xsl:template match=\"/\">
                        <res><xsl:apply-templates select=\"doc/node()\"/></res>
                    </xsl:template>

                    <xsl:template match=\"comment()\">
                        <c><xsl:value-of select=\".\"/></c>
                    </xsl:template>

                    <xsl:template match=\"processing-instruction()\">
                        <pi><xsl:value-of select=\".\"/></pi>
                    </xsl:template>

                    <xsl:template match=\"item\">
                        <e><xsl:apply-templates select=\"text()\"/></e>
                    </xsl:template>

                    <xsl:template match=\"text()\">
                        <t><xsl:value-of select=\".\"/></t>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<c> a comment </c>");
        assertThat(result).contains("<pi>info</pi>");
        assertThat(result).contains("<e><t>TextContent</t></e>");
    }

    @Test
    void testConstantFoldingAndBranchElimination() throws Exception {
        String xml = "<root/>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <!-- If with constant true: emitted -->
                            <xsl:if test="true()">
                                <true-branch>EMITTED_TRUE</true-branch>
                            </xsl:if>
                            <!-- If with constant false: dead branch eliminated completely -->
                            <xsl:if test="false()">
                                <false-branch>ELIMINATED_FALSE</false-branch>
                            </xsl:if>
                            <!-- Choose with constant expressions -->
                            <xsl:choose>
                                <xsl:when test="10 > 20">
                                    <dead-when>DEAD_WHEN_BRANCH</dead-when>
                                </xsl:when>
                                <xsl:when test="10 + 2 = 12">
                                    <live-when>LIVE_WHEN_BRANCH</live-when>
                                </xsl:when>
                                <xsl:otherwise>
                                    <dead-otherwise>DEAD_OTHERWISE_BRANCH</dead-otherwise>
                                </xsl:otherwise>
                            </xsl:choose>
                            <!-- Value-of with constant literal fast path -->
                            <folded-val><xsl:value-of select="100 + 23"/></folded-val>
                            <static-lit><xsl:value-of select="'constant-literal-text'"/></static-lit>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestConstantFolding");
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<true-branch>EMITTED_TRUE</true-branch>");
        assertThat(result).doesNotContain("ELIMINATED_FALSE");
        assertThat(result).contains("<live-when>LIVE_WHEN_BRANCH</live-when>");
        assertThat(result).doesNotContain("DEAD_WHEN_BRANCH");
        assertThat(result).doesNotContain("DEAD_OTHERWISE_BRANCH");
        assertThat(result).contains("<folded-val>123</folded-val>");
        assertThat(result).contains("<static-lit>constant-literal-text</static-lit>");

        // Verify ClassModel: ELIMINATED_FALSE and DEAD_WHEN_BRANCH should never appear in class bytes
        String classBytesString = new String(classBytes, java.nio.charset.StandardCharsets.ISO_8859_1);
        assertThat(classBytesString).doesNotContain("ELIMINATED_FALSE");
        assertThat(classBytesString).doesNotContain("DEAD_WHEN_BRANCH");
    }
    @Test
    void testChunkMethodsSynthesizedForLargeTemplate() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                """);
        for (int i = 0; i < 300; i++) {
            xslt.append("<item id=\"").append(i).append("\">value_").append(i).append("</item>\n");
        }
        xslt.append("""
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestLargeTemplateChunking");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify chunk methods were synthesized
        assertThat(methodNames).anyMatch(name -> name.startsWith("chunk_"));

        // Verify execution
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        String result = writer.toString();
        assertThat(result).contains("<item id=\"0\">value_0</item>");
        assertThat(result).contains("<item id=\"299\">value_299</item>");
    }

    @Test
    void testBatchedGlobalVariablesAndInitialDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 90 global variables
        for (int i = 0; i < 90; i++) {
            xslt.append("<xsl:variable name=\"g_").append(i).append("\" select=\"'val_").append(i).append("'\"/>\n");
        }
        // 60 modes
        for (int i = 0; i < 60; i++) {
            xslt.append("<xsl:mode name=\"mode_").append(i).append("\" on-no-match=\"shallow-copy\"/>\n");
        }
        // 110 named templates
        for (int i = 0; i < 110; i++) {
            xslt.append("<xsl:template name=\"tmpl_").append(i).append("\">");
            xslt.append("<res id=\"").append(i).append("\"><xsl:value-of select=\"$g_").append(i % 90).append("\"/></res>");
            xslt.append("</xsl:template>\n");
        }
        xslt.append("""
                    <xsl:template match="/">
                        <root><xsl:value-of select="$g_89"/></root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestBatchedGlobalsAndDispatch");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify batches for globals (90 / 40 -> 3 batches: 0, 1, 2)
        assertThat(methodNames).contains("initGlobalVariables_batch_0", "initGlobalVariables_batch_1", "initGlobalVariables_batch_2");

        // Verify batches for initial template dispatch (110 / 50 -> 3 batches: 0, 1, 2)
        assertThat(methodNames).contains("dispatchInitialTemplate_batch_0", "dispatchInitialTemplate_batch_1", "dispatchInitialTemplate_batch_2");

        // Verify batches for mode validation (60 / 50 -> 2 batches: 0, 1)
        assertThat(methodNames).contains("validateInitialMode_batch_0", "validateInitialMode_batch_1");

        // Execute transform with explicit initial template tmpl_105
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<input/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, "#default", "tmpl_105", serializer);

        assertThat(writer.toString()).contains("<res id=\"105\">val_15</res>");
    }

    @Test
    void testPartitionedModeAndTemplateDispatch() throws Exception {
        StringBuilder xslt = new StringBuilder();
        xslt.append("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                """);
        // 120 element match templates in default mode (to trigger fingerprint parts > 100)
        for (int i = 0; i < 120; i++) {
            xslt.append("<xsl:template match=\"elem_").append(i).append("\">");
            xslt.append("<out id=\"").append(i).append("\"><xsl:next-match/></out>");
            xslt.append("</xsl:template>\n");
        }
        // Fallback wildcard rule matching any element
        xslt.append("""
                    <xsl:template match="*">
                        <wildcard><xsl:value-of select="local-name()"/></wildcard>
                    </xsl:template>
                    <xsl:template match="/">
                        <root><xsl:apply-templates select="*"/></root>
                    </xsl:template>
                </xsl:stylesheet>
                """);

        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt.toString()));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestPartitionedDispatch");

        ClassModel model = ClassFile.of().parse(classBytes);
        List<String> methodNames = model.methods().stream().map(m -> m.methodName().stringValue()).toList();

        // Verify fingerprint parts were synthesized (>100 element rules)
        assertThat(methodNames).anyMatch(name -> name.contains("part_0"));
        assertThat(methodNames).anyMatch(name -> name.contains("part_1"));

        // Verify nextMatch batches (>80 rules -> batch_0 and batch_1)
        assertThat(methodNames).contains("nextMatch_batch_0", "nextMatch_batch_1");

        // Verify execution
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader("<elem_105/>"));
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        compiled.transform(xmlStore, serializer);

        assertThat(writer.toString()).contains("<out id=\"105\"><wildcard>elem_105</wildcard></out>");
    }
}

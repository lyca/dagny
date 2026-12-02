// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.AttributeInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.KeyDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeSourceDefinition;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledPatternRef;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.CompiledXPathRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AuxExprPatternBytecodeTest {

    private static CompiledStylesheet compile(String xslt, StylesheetConstantPool pool) throws Exception {
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        return new BytecodeCompiler().compile(ss, pool);
    }

    private static String transform(CompiledStylesheet compiled, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw));
        return sw.toString();
    }

    private static boolean hasBareXPathNodeContaining(List<Object> constants, String fragment) {
        return constants.stream()
                .filter(XPathNode.class::isInstance)
                .map(Object::toString)
                .anyMatch(s -> s.contains(fragment));
    }

    @Test
    void testSortSelectUsesCompiledXPathIncludingLocalVarAndAtomicFallback() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:template match="/doc">
                        <xsl:variable name="factor" select="10" as="xs:integer"/>
                        <out>
                            <nodes>
                                <xsl:for-each select="item">
                                    <xsl:sort select="xs:integer(@n) * $factor" data-type="number"/>
                                    <i><xsl:value-of select="."/></i>
                                </xsl:for-each>
                            </nodes>
                            <atomics>
                                <xsl:for-each select="(30, 5, 12)">
                                    <xsl:sort select=". * $factor" data-type="number" order="descending"/>
                                    <a><xsl:value-of select="."/></a>
                                </xsl:for-each>
                            </atomics>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(ss, pool);
        List<Object> constants = pool.build();

        List<SortInstruction> sorts = AstConstantBytecodeHelper
                .collectAll(List.of(ss.templates().getFirst().body()), ForEachInstruction.class)
                .stream()
                .flatMap(fe -> fe.sorts().stream())
                .toList();
        assertThat(sorts).hasSize(2);
        assertThat(sorts).allSatisfy(s -> assertThat(compiled.compiledXPathIndex(s, 0)).isGreaterThanOrEqualTo(0));
        assertThat(constants.stream().filter(CompiledXPathRef.class::isInstance).count()).isEqualTo(2);

        String res = transform(compiled, "<doc><item n='3'>three</item><item n='1'>one</item><item n='2'>two</item></doc>");
        assertThat(res).contains("<nodes><i>one</i><i>two</i><i>three</i></nodes>");
        assertThat(res).contains("<atomics><a>30</a><a>12</a><a>5</a></atomics>");
    }

    @Test
    void testSortXtte1020PreservedWithCompiledXPathRef() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/doc">
                        <out>
                            <xsl:for-each select="item">
                                <xsl:sort select="sub"/>
                                <xsl:value-of select="."/>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        CompiledStylesheet compiled = compile(xslt, new StylesheetConstantPool());
        assertThatThrownBy(() -> transform(compiled, "<doc><item><sub>a</sub><sub>b</sub></item><item><sub>c</sub></item></doc>"))
                .isInstanceOf(XsltTypeError.class)
                .hasMessageContaining("XTTE1020");
    }

    @Test
    void testForEachGroupExpressionsAndPatternsCompiled() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/doc">
                        <out>
                            <by-key>
                                <xsl:for-each-group select="item" group-by="@cat">
                                    <g k="{current-grouping-key()}"><xsl:value-of select="current-group()" separator=","/></g>
                                </xsl:for-each-group>
                            </by-key>
                            <adjacent>
                                <xsl:for-each-group select="item" group-adjacent="@cat">
                                    <a k="{current-grouping-key()}"><xsl:value-of select="count(current-group())"/></a>
                                </xsl:for-each-group>
                            </adjacent>
                            <ending>
                                <xsl:for-each-group select="seg/*" group-ending-with="brk">
                                    <line><xsl:value-of select="current-group()[self::span]" separator="-"/></line>
                                </xsl:for-each-group>
                            </ending>
                            <atomic>
                                <xsl:for-each-group select="('a', 'b', 'a')" group-by=".">
                                    <v><xsl:value-of select="current-grouping-key()"/>:<xsl:value-of select="count(current-group())"/></v>
                                </xsl:for-each-group>
                            </atomic>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = compile(xslt, pool);
        List<Object> constants = pool.build();

        assertThat(constants.stream().filter(CompiledXPathRef.class::isInstance).count()).isGreaterThanOrEqualTo(3);
        assertThat(constants.stream().anyMatch(ref -> ref instanceof CompiledPatternRef cpr && cpr.index() >= 0)).isTrue();
        assertThat(hasBareXPathNodeContaining(constants, "brk")).isFalse();

        String xml = "<doc><item cat='a'>1</item><item cat='b'>2</item><item cat='a'>3</item>"
                + "<seg><span>x</span><span>y</span><brk/><span>z</span><brk/></seg></doc>";
        String res = transform(compiled, xml);
        assertThat(res).contains("<by-key><g k=\"a\">1,3</g><g k=\"b\">2</g></by-key>");
        assertThat(res).contains("<adjacent><a k=\"a\">1</a><a k=\"b\">1</a><a k=\"a\">1</a></adjacent>");
        assertThat(res).contains("<ending><line>x-y</line><line>z</line></ending>");
        assertThat(res).contains("<atomic><v>a:2</v><v>b:1</v></atomic>");
    }

    @Test
    void testNumberKeyAndAttributeSetCompiled() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:key name="by-role" match="person" use="@role"/>
                    <xsl:attribute-set name="tag">
                        <xsl:attribute name="role" select="upper-case(@role)"/>
                    </xsl:attribute-set>
                    <xsl:template match="/doc">
                        <out count="{count(key('by-role', 'dev'))}">
                            <xsl:apply-templates select="//person"/>
                        </out>
                    </xsl:template>
                    <xsl:template match="person">
                        <p xsl:use-attribute-sets="tag">
                            <n><xsl:number count="person" from="chapter" level="any"/></n>
                            <v><xsl:value-of select="."/></v>
                        </p>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(ss, pool);
        List<Object> constants = pool.build();

        KeyDefinition kd = ss.keys().getFirst();
        assertThat(compiled.compiledPatternIndex(kd)).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledXPathIndex(kd, 0)).isGreaterThanOrEqualTo(0);

        AttributeInstruction attr = ss.attributeSets().getFirst().attributes().getFirst();
        assertThat(compiled.compiledXPathIndex(attr, 0)).isGreaterThanOrEqualTo(0);

        assertThat(constants.stream().filter(CompiledPatternRef.class::isInstance).count()).isGreaterThanOrEqualTo(2);
        assertThat(hasBareXPathNodeContaining(constants, "chapter")).isFalse();

        String res = transform(compiled, "<doc><chapter><person role='dev'>Ada</person><person role='ops'>Bob</person></chapter><chapter><person role='dev'>Lin</person></chapter></doc>");
        assertThat(res).contains("count=\"2\"");
        assertThat(res).contains("<p role=\"DEV\"><n>1</n><v>Ada</v></p>");
        assertThat(res).contains("<p role=\"DEV\"><n>1</n><v>Lin</v></p>");
    }

    @Test
    void testAccumulatorCompiledWithGlobalVarAndValueAndPackage(@TempDir Path tempDir) throws Exception {
        Path pkgDoc = tempDir.resolve("pkg-doc.xml");
        Files.writeString(pkgDoc, "<pkg-root><entry v='4'/><entry v='5'/></pkg-root>");
        String pkgDocUri = pkgDoc.toUri().toString();

        String pkgXslt = """
                <xsl:package name="urn:test:pkg" package-version="1.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:key name="pkg-key" match="entry" use="@code"/>
                    <xsl:accumulator name="pkg-sum" as="xs:integer" initial-value="0">
                        <xsl:accumulator-rule match="entry" select="$value + xs:integer(@v)"/>
                    </xsl:accumulator>
                    <xsl:template name="pkg-entry" visibility="public">
                        <xsl:variable name="kcount" select="count(key('pkg-key', 'x'))"/>
                        <xsl:source-document href="%s" use-accumulators="pkg-sum">
                            <pkg count="{$kcount}" sum="{accumulator-after('pkg-sum')}"/>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:package>
                """.formatted(pkgDocUri);
        String mainXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <xsl:use-package name="urn:test:pkg" package-version="1.0"/>
                    <xsl:mode use-accumulators="#all"/>
                    <xsl:variable name="bonus" select="5" as="xs:integer"/>
                    <xsl:accumulator name="main-acc" as="xs:integer" initial-value="10">
                        <xsl:accumulator-rule match="entry" select="$value + xs:integer(@v) + $bonus"/>
                    </xsl:accumulator>
                    <xsl:template match="/root">
                        <xsl:apply-templates select="entry"/>
                        <out main="{accumulator-after('main-acc')}">
                            <xsl:call-template name="pkg-entry"/>
                        </out>
                    </xsl:template>
                    <xsl:template match="entry"/>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        loader.registerPackage("urn:test:pkg", "1.0", pkgXslt, "urn:test:pkg");
        Stylesheet ss = loader.load(new StringReader(mainXslt));
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(ss, pool);

        AccumulatorDefinition mainAcc = ss.accumulators().stream()
                .filter(a -> "main-acc".equals(a.name())).findFirst().orElseThrow();
        assertThat(compiled.compiledXPathIndex(mainAcc, 0)).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledPatternIndex(mainAcc.rules().getFirst())).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledXPathIndex(mainAcc.rules().getFirst(), 0)).isGreaterThanOrEqualTo(0);

        String res = transform(compiled, "<root><entry code='x' v='2'/><entry code='y' v='3'/><entry code='x' v='4'/></root>");
        assertThat(res).contains("main=\"34\"");
        assertThat(res).contains("count=\"2\"").contains("sum=\"9\"");
    }

    @Test
    void testMergeAndMapForEachCompiled() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map">
                    <xsl:template match="/doc">
                        <xsl:variable name="m" as="map(*)">
                            <xsl:map>
                                <xsl:for-each select="left/rec">
                                    <xsl:map-entry key="string(@k)" select="string(.)"/>
                                </xsl:for-each>
                            </xsl:map>
                        </xsl:variable>
                        <out map-b="{map:get($m, 'b')}">
                            <merged>
                                <xsl:merge>
                                    <xsl:merge-source name="s1" for-each-item="left" select="rec">
                                        <xsl:merge-key select="@k"/>
                                    </xsl:merge-source>
                                    <xsl:merge-source name="s2" select="right/k">
                                        <xsl:merge-key/>
                                    </xsl:merge-source>
                                    <xsl:merge-action>
                                        <g k="{current-merge-key()}"><xsl:value-of select="current-merge-group()" separator="+"/></g>
                                    </xsl:merge-action>
                                </xsl:merge>
                            </merged>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        StylesheetConstantPool pool = new StylesheetConstantPool();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(ss, pool);
        List<Object> constants = pool.build();

        MergeInstruction mi = AstConstantBytecodeHelper.collectAll(List.of(ss.templates().getFirst().body()), MergeInstruction.class).getFirst();
        MergeSourceDefinition s1 = mi.sources().get(0);
        MergeSourceDefinition s2 = mi.sources().get(1);
        assertThat(compiled.compiledXPathIndex(s1, 0)).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledXPathIndex(s1, 2)).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledXPathIndex(s1.mergeKeys().getFirst(), 0)).isGreaterThanOrEqualTo(0);
        assertThat(compiled.compiledXPathIndex(s2, 2)).isGreaterThanOrEqualTo(0);
        assertThat(hasBareXPathNodeContaining(constants, "left/rec")).isFalse();
        assertThat(hasBareXPathNodeContaining(constants, "right/k")).isFalse();

        String res = transform(compiled, "<doc><left><rec k='a'>L1</rec><rec k='b'>L2</rec></left><right><k>b</k><k>c</k></right></doc>");
        assertThat(res).contains("map-b=\"L2\"");
        assertThat(res).contains("<g k=\"a\">L1</g>");
        assertThat(res).contains("<g k=\"b\">L2+b</g>");
        assertThat(res).contains("<g k=\"c\">c</g>");
    }
}

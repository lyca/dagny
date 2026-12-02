// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalVariableDependencySorterTest {

    @Test
    void testGlobalVariableBodyDependencySortedCorrectly() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="greeting">
                        <xsl:value-of select="concat('Hello ', $target)"/>
                    </xsl:variable>
                    <xsl:variable name="target" select="'World'"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$greeting"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = BytecodeCompiler.sortGlobalVariables(
                stylesheet.globalVariables(), stylesheet.namespaces());
        assertThat(sorted).extracting(VariableInstruction::name)
                .containsExactly("target", "greeting");

        String result = transformCompiled("<root/>", xslt);
        assertThat(result).contains("<out>Hello World</out>");
    }

    @Test
    void testStringLiteralDoesNotCreateFalseCycleOrDependency() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="second" select="concat('$first=', $first)"/>
                    <xsl:variable name="first" select="'$second'"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="concat($first, '|', $second)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = BytecodeCompiler.sortGlobalVariables(
                stylesheet.globalVariables(), stylesheet.namespaces());
        assertThat(sorted).extracting(VariableInstruction::name)
                .containsExactly("first", "second");

        String result = transformCompiled("<root/>", xslt);
        assertThat(result).contains("<out>$second|$first=$second</out>");
    }

    @Test
    void testEqNameAndPrefixAliasingDependencies() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p1="http://example.com/vars"
                                exclude-result-prefixes="p1">
                    <xsl:variable name="derivedEq" select="concat($Q{http://example.com/vars}base, '-eq')"/>
                    <xsl:variable name="derivedAlias" xmlns:p2="http://example.com/vars"
                                  select="concat($p2:base, '-alias')"/>
                    <xsl:variable name="p1:base" select="'CORE'"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="concat($derivedEq, '|', $derivedAlias)"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = BytecodeCompiler.sortGlobalVariables(
                stylesheet.globalVariables(), stylesheet.namespaces());
        assertThat(sorted.getFirst().name()).endsWith("base");

        String result = transformCompiled("<root/>", xslt);
        assertThat(result).contains("<out>CORE-eq|CORE-alias</out>");
    }

    @Test
    void testLocalBindingShadowingDoesNotCountAsGlobalDependency() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="x" select="for $y in (1, 2) return $y * 10"/>
                    <xsl:variable name="z" select="let $y := 5 return $y + 1"/>
                    <xsl:variable name="y" select="$x[1] + $z"/>
                    <xsl:template match="/">
                        <out><xsl:value-of select="$y"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = BytecodeCompiler.sortGlobalVariables(
                stylesheet.globalVariables(), stylesheet.namespaces());
        assertThat(sorted.getLast().name()).isEqualTo("y");

        String result = transformCompiled("<root/>", xslt);
        assertThat(result).contains("<out>16</out>");
    }

    @Test
    void testLocalInScopeNamespacesOnTemplateSortWhenAndVariable() throws Exception {
        String xml = """
                <data xmlns:a="http://ns-a.com" xmlns:b="http://ns-b.com">
                    <a:item a:key="2">Two</a:item>
                    <a:item a:key="1">One</a:item>
                    <b:item>B</b:item>
                </data>
                """;
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:variable name="prefixAVal" xmlns:loc="http://ns-a.com" select="string(/data/loc:item[1])"/>
                    <xsl:template match="/">
                        <out>
                            <var><xsl:value-of select="$prefixAVal"/></var>
                            <xsl:for-each xmlns:it="http://ns-a.com" select="data/it:item">
                                <xsl:sort xmlns:s="http://ns-a.com" select="@s:key" data-type="number"/>
                                <sorted><xsl:value-of select="."/></sorted>
                            </xsl:for-each>
                            <xsl:choose>
                                <xsl:when xmlns:w="http://ns-b.com" test="exists(data/w:item)">
                                    <has-b><xsl:apply-templates select="data/w:item" xmlns:w="http://ns-b.com"/></has-b>
                                </xsl:when>
                            </xsl:choose>
                        </out>
                    </xsl:template>
                    <xsl:template xmlns:t="http://ns-b.com" match="t:item">
                        <matched-b><xsl:value-of select="."/></matched-b>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transformCompiled(xml, xslt);
        assertThat(result)
                .contains("<var>Two</var>")
                .contains(">One</sorted>")
                .contains(">Two</sorted>")
                .contains(">B</matched-b>")
                .satisfies(r -> assertThat(r.indexOf(">One</sorted>")).isLessThan(r.indexOf(">Two</sorted>")));
    }

    @Test
    void testResolveAstPreservesLocalInScopeNamespaces() {
        XPathNode node = BytecodeCompiler.resolveAst(null, "loc:item", null, Map.of("loc", "http://local.example/ns"), null);
        assertThat(node).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) node;
        NameTest nt = (NameTest) path.steps().getFirst().nodeTest();
        assertThat(nt.uri()).isEqualTo("http://local.example/ns");
    }

    private static String transformCompiled(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }
}

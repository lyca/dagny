// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateConflictPriorityTest {

    private static String transformCompiled(String xml, String xslt) throws Exception {
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        compiled.transform(xmlStore, serializer);
        return writer.toString();
    }

    @Test
    void testContextItemPredicateBeatsElementPredicateByDefault() throws Exception {
        String xml = "<root><item a='1'>Val</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match=".[@a]">
                        <dot><xsl:value-of select="."/></dot>
                    </xsl:template>
                    <xsl:template match="item[@a]">
                        <elem><xsl:value-of select="."/></elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).contains("<out><dot>Val</dot></out>");
    }

    @Test
    void testContextItemPredicateBeatsNamedElementByDefault() throws Exception {
        String xml = "<root><item a='1'>Val</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match=".[@a]">
                        <dot><xsl:value-of select="."/></dot>
                    </xsl:template>
                    <xsl:template match="item">
                        <elem><xsl:value-of select="."/></elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xslt)).contains("<out><dot>Val</dot></out>");
    }

    @Test
    void testTwoContextItemPredicatesHaveEqualDefaultPriorityFailMode() {
        String xml = "<root><item a='1' b='2'>Val</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match=".[@a]">
                        <dotA><xsl:value-of select="."/></dotA>
                    </xsl:template>
                    <xsl:template match=".[@b]">
                        <dotB><xsl:value-of select="."/></dotB>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transformCompiled(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testWildcardPredicateAndElementPredicateHaveEqualDefaultPriorityFailMode() {
        String xml = "<root><item a='1'>Val</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="*[@a]">
                        <wild><xsl:value-of select="."/></wild>
                    </xsl:template>
                    <xsl:template match="item[@a]">
                        <elem><xsl:value-of select="."/></elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> transformCompiled(xml, xslt))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testWildcardPredicateAndElementPredicateUseDeclarationOrderWhenUseLast() throws Exception {
        String xml = "<root><item a='1'>Val</item></root>";

        String xsltElemLast = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="use-last"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="*[@a]">
                        <wild><xsl:value-of select="."/></wild>
                    </xsl:template>
                    <xsl:template match="item[@a]">
                        <elem><xsl:value-of select="."/></elem>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xsltElemLast)).contains("<out><elem>Val</elem></out>");

        String xsltWildLast = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="use-last"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/item"/></out>
                    </xsl:template>
                    <xsl:template match="item[@a]">
                        <elem><xsl:value-of select="."/></elem>
                    </xsl:template>
                    <xsl:template match="*[@a]">
                        <wild><xsl:value-of select="."/></wild>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(transformCompiled(xml, xsltWildLast)).contains("<out><wild>Val</wild></out>");
    }

    @Test
    void testNodeKindTestBeatsBareContextItemPattern() throws Exception {
        String xml = "<root><item>NodeText</item></root>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:apply-templates select="root/item"/>
                            <xsl:apply-templates select="42"/>
                        </out>
                    </xsl:template>
                    <xsl:template match="node()">
                        <node><xsl:value-of select="."/></node>
                    </xsl:template>
                    <xsl:template match=".">
                        <item><xsl:value-of select="."/></item>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transformCompiled(xml, xslt);
        assertThat(result).contains("<out><node>NodeText</node><item>42</item></out>");
    }

    @Test
    void testDocumentNodeWithElementTestBeatsBareDocumentNode() throws Exception {
        String xml = "<book><title>XSLT 3.0</title></book>";

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="document-node(element(book))">
                        <book-doc><xsl:value-of select="book/title"/></book-doc>
                    </xsl:template>
                    <xsl:template match="document-node()">
                        <generic-doc/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transformCompiled(xml, xslt);
        assertThat(result).contains("<book-doc>XSLT 3.0</book-doc>");
    }

    @Test
    void testUnionKeywordAssignsIndependentBranchPriorities() throws Exception {
        String xml = "<root><book>B</book><other>O</other></root>";

        // In "book union *", 'book' gets 0.0 and '*' gets -0.5.
        // A separate rule for 'other' gets 0.0, which beats the '*' branch (-0.5) without conflict!
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="/">
                        <out><xsl:apply-templates select="root/*"/></out>
                    </xsl:template>
                    <xsl:template match="other">
                        <specific-other><xsl:value-of select="."/></specific-other>
                    </xsl:template>
                    <xsl:template match="book union *">
                        <union-branch><xsl:value-of select="."/></union-branch>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transformCompiled(xml, xslt);
        assertThat(result).contains("<out><union-branch>B</union-branch><specific-other>O</specific-other></out>");
    }

    @Test
    void testAccumulatorRuleUnionSplitsBranchPriorities() throws Exception {
        String xml = "<root><a>1</a><b>2</b><c>3</c></root>";

        // Accumulator rule 1: match="b" (priority 0.0) -> +10
        // Accumulator rule 2: match="a | *" -> 'a' gets 0.0, '*' gets -0.5 -> +1
        // Even though rule 2 is declared after rule 1, for <b> rule 1 (0.0) beats '*' (-0.5)!
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:mode use-accumulators="#all"/>
                    <xsl:accumulator name="acc" as="xs:integer" initial-value="0">
                        <xsl:accumulator-rule match="b" select="$value + 10"/>
                        <xsl:accumulator-rule match="a | *" select="$value + 1"/>
                    </xsl:accumulator>
                    <xsl:template match="/">
                        <out><xsl:value-of select="accumulator-after('acc')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        // root (*) -> +1 (1), a (a) -> +1 (2), b (b) -> +10 (12), c (*) -> +1 (13)
        String result = transformCompiled(xml, xslt);
        assertThat(result).contains("<out>13</out>");
    }
}

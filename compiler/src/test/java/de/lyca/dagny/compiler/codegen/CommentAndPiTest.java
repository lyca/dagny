// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;
import org.xml.sax.InputSource;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommentAndPiTest {

    @Test
    void testCommentAndPiOutput() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:comment select="'--This is a comment--'"/>
                            <xsl:processing-instruction name="my-pi">some-data</xsl:processing-instruction>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));

        String res = out.toString();
        assertThat(res).contains("<!--- -This is a comment- - -->");
        assertThat(res).contains("<?my-pi some-data?>");
    }

    @Test
    void testPiInvalidTargetThrowsXTDE0890() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:processing-instruction name="{'xml'}">data</xsl:processing-instruction>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out)))
                .hasRootCauseInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0890");
    }

    @Test
    void testPiContentContainingEndDelimiterInsertsSpace() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:processing-instruction name="test">invalid?>content</xsl:processing-instruction>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<?test invalid? >content?>");
    }

    @Test
    void testMissingNameOnPiThrowsXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:processing-instruction>data</xsl:processing-instruction>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testCommentSelectAndChildrenThrowsXTSE0010() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:comment select="'hello'">world</xsl:comment>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XsltLoader loader = new XsltLoader();
        assertThatThrownBy(() -> loader.load(new InputSource(new StringReader(xslt)), null))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageMatching(".*(XTSE0010|XTSE0940).*");
    }

    @Test
    void testCommentInsideSequenceReturningFunctionPreservesNodeItem() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="urn:test" xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="f xs">
                    <xsl:function name="f:make-comment" as="comment()">
                        <xsl:param name="txt" as="xs:string"/>
                        <xsl:comment select="$txt"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:variable name="c" select="f:make-comment('node-ok')"/>
                        <out isComment="{$c instance of comment()}" val="{$c}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out isComment=\"true\" val=\"node-ok\"></out>");
    }
}

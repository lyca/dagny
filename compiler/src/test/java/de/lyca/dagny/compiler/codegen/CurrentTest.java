// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class CurrentTest {

    @Test
    void testCurrentInMatchPattern() throws Exception {
        String xsl = """
                <xsl:stylesheet exclude-result-prefixes="#all" version="2.0"
                    xmlns:testns="426EA502-B148-4ff6-BD1A-3447FB49C511" xmlns:xs="http://www.w3.org/2001/XMLSchema"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="*">
                        <xsl:copy><xsl:apply-templates select="*"/></xsl:copy>
                    </xsl:template>
                    <xsl:template as="comment()" match="foo[preceding-sibling::foo[. eq current()]]"
                        name="testns:test-template">
                        <xsl:comment select="'match'" />
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <test>
                    <foo>bar</foo>
                    <foo>baz</foo>
                    <foo>bar</foo>
                </test>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer t = factory.newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        t.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        System.out.println("TEST CURRENT OUTPUT: [" + out + "]");
        assertThat(out.toString()).contains("<test><foo></foo><foo></foo><!--match--></test>");
    }

    @Test
    void testCurrentInSelectPredicate() throws Exception {
        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <res val="{.}">
                            <xsl:copy-of select="../other[. = current()]"/>
                        </res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <root>
                    <item>A</item>
                    <item>B</item>
                    <other>A</other>
                    <other>C</other>
                </root>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer t = factory.newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        t.transform(new StreamSource(new StringReader(xml)), new StreamResult(out));

        assertThat(out.toString()).contains("<res val=\"A\"><other>A</other></res>");
        assertThat(out.toString()).contains("<res val=\"B\"></res>");
    }

    @Test
    void testCurrentWithArgumentsThrowsStaticError() {
        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <res val="{current(1)}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        org.junit.jupiter.api.Assertions.assertThrows(Exception.class, () -> {
            Transformer t = factory.newTransformer(new StreamSource(new StringReader(xsl)));
            t.transform(new StreamSource(new StringReader("<item/>")), new StreamResult(new StringWriter()));
        });
    }

}

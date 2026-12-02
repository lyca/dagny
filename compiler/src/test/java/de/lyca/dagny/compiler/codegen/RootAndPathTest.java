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
import static org.junit.jupiter.api.Assertions.assertThrows;

class RootAndPathTest {

    @Test
    void testRootContextAndArg() throws Exception {
        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="a">
                        <out>
                            <from-root-no-arg><xsl:value-of select="name(root())"/></from-root-no-arg>
                            <from-root-arg><xsl:value-of select="name(root(.))"/></from-root-arg>
                            <from-root-empty><xsl:value-of select="root(())"/></from-root-empty>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<doc><a>text</a></doc>";

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        String result = writer.toString();
        assertThat(result).contains("<from-root-no-arg></from-root-no-arg>");
        assertThat(result).contains("<from-root-arg></from-root-arg>");
    }

    @Test
    void testPathElementsAttributesTextComment() throws Exception {
        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <doc-path><xsl:value-of select="path()"/></doc-path>
                            <first-child><xsl:value-of select="path(doc)"/></first-child>
                            <second-item><xsl:value-of select="path(doc/item[2])"/></second-item>
                            <attr><xsl:value-of select="path(doc/item[2]/@val)"/></attr>
                            <text><xsl:value-of select="path(doc/item[1]/text()[1])"/></text>
                            <comment><xsl:value-of select="path(doc/comment()[1])"/></comment>
                            <pi><xsl:value-of select="path(doc/processing-instruction()[1])"/></pi>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <doc>
                    <!-- c1 -->
                    <?target pi1?>
                    <item val="1">first</item>
                    <item val="2">second</item>
                </doc>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        String result = writer.toString();
        assertThat(result).contains("<doc-path>/</doc-path>");
        assertThat(result).contains("<first-child>/Q{}doc[1]</first-child>");
        assertThat(result).contains("<second-item>/Q{}doc[1]/Q{}item[2]</second-item>");
        assertThat(result).contains("<attr>/Q{}doc[1]/Q{}item[2]/@val</attr>");
        assertThat(result).contains("<text>/Q{}doc[1]/Q{}item[1]/text()[1]</text>");
        assertThat(result).contains("<comment>/Q{}doc[1]/comment()[1]</comment>");
        assertThat(result).contains("<pi>/Q{}doc[1]/processing-instruction(target)[1]</pi>");
    }

    @Test
    void testRootAndPathTypeErrors() throws Exception {
        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out val="{root(123)}"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xsl)));
        assertThrows(Exception.class, () -> {
            transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(new StringWriter()));
        });
    }
}

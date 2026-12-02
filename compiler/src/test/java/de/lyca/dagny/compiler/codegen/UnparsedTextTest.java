// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.runtime.transform.TransformRuntime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class UnparsedTextTest {

    @TempDir
    File tempDir;

    @Test
    void testUnparsedTextAndAvailable() throws Exception {
        File textFile = new File(tempDir, "sample.txt");
        Files.writeString(textFile.toPath(), "Hello World\nLine 2");

        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <available><xsl:value-of select="unparsed-text-available('%s')"/></available>
                            <missing><xsl:value-of select="unparsed-text-available('nonexistent.txt')"/></missing>
                            <content><xsl:value-of select="unparsed-text('%s')"/></content>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(textFile.toURI().toASCIIString(), textFile.toURI().toASCIIString());

        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));

        String result = out.toString();
        assertThat(result).contains("<available>true</available>");
        assertThat(result).contains("<missing>false</missing>");
        assertThat(result).contains("<content>Hello World\nLine 2</content>");
    }

    @Test
    void testUnparsedTextLines() throws Exception {
        File textFile = new File(tempDir, "lines.txt");
        Files.writeString(textFile.toPath(), "First\r\nSecond\nThird\n");

        String xsl = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:for-each select="unparsed-text-lines('%s')">
                                <line nr="{position()}"><xsl:value-of select="."/></line>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(textFile.toURI().toASCIIString());

        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<dummy/>")), new StreamResult(out));

        String result = out.toString();
        assertThat(result).contains("<line nr=\"1\">First</line>");
        assertThat(result).contains("<line nr=\"2\">Second</line>");
        assertThat(result).contains("<line nr=\"3\">Third</line>");
        assertThat(result).doesNotContain("<line nr=\"4\">");
    }

    @Test
    void testFragmentThrowsFOUT1170() {
        assertThatThrownBy(() -> TransformRuntime.unparsedText("test.txt#fragment", null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOUT1170");
    }

    @Test
    void testIllegalCharacterThrowsFOUT1190() throws Exception {
        File file = new File(tempDir, "nul.txt");
        Files.write(file.toPath(), new byte[] {'a', 0, 'b'});

        assertThatThrownBy(() -> TransformRuntime.unparsedText(file.toURI().toASCIIString(), "utf-8"))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("FOUT1190");
    }
}

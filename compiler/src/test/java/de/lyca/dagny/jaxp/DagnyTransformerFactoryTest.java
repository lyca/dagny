package de.lyca.dagny.jaxp;

import org.junit.jupiter.api.Test;

import javax.xml.transform.*;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

class DagnyTransformerFactoryTest {

    @Test
    void testFactoryInstantiationAndSpiLookup() {
        TransformerFactory factory = new DagnyTransformerFactory();
        assertThat(factory).isNotNull();

        TransformerFactory spiFactory = TransformerFactory.newInstance(
                "de.lyca.dagny.jaxp.DagnyTransformerFactory",
                DagnyTransformerFactory.class.getClassLoader()
        );
        assertThat(spiFactory).isInstanceOf(DagnyTransformerFactory.class);
    }

    @Test
    void testTransformViaJaxp() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <response>
                            <greeting><xsl:value-of select="user/name"/></greeting>
                        </response>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <user>
                    <name>Dagny User</name>
                </user>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        assertThat(transformer).isNotNull();

        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        String result = writer.toString();
        assertThat(result).contains("<response>");
        assertThat(result).contains("<greeting>Dagny User</greeting>");
        assertThat(result).contains("</response>");
    }

    @Test
    void testTemplatesReuseAcrossMultipleTransformers() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <card id="{@id}">
                            <title><xsl:value-of select="item/title"/></title>
                        </card>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        assertThat(templates).isNotNull();

        // Run transformation 1
        Transformer t1 = templates.newTransformer();
        StringWriter w1 = new StringWriter();
        t1.transform(new StreamSource(new StringReader("<item><title>Item One</title></item>")), new StreamResult(w1));
        assertThat(w1.toString()).contains("<title>Item One</title>");

        // Run transformation 2
        Transformer t2 = templates.newTransformer();
        StringWriter w2 = new StringWriter();
        t2.transform(new StreamSource(new StringReader("<item><title>Item Two</title></item>")), new StreamResult(w2));
        assertThat(w2.toString()).contains("<title>Item Two</title>");
    }

    @Test
    void testNewTemplatesFromStreamSourceWithFileUri(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path xsltFile = tempDir.resolve("test.xsl");
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <ok/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        java.nio.file.Files.writeString(xsltFile, xslt);
        TransformerFactory factory = new DagnyTransformerFactory();
        StreamSource src = new StreamSource(xsltFile.toFile());
        Templates templates = factory.newTemplates(src);
        assertThat(templates).isNotNull();
    }
}

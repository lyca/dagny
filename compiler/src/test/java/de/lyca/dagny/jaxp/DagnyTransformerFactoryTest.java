package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.NamePool;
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

    @Test
    void testScopedNamePoolIsolation() throws Exception {
        DagnyTransformerFactory f1 = new DagnyTransformerFactory();
        DagnyTransformerFactory f2 = new DagnyTransformerFactory();

        assertThat(f1.getNamePool()).isNotNull();
        assertThat(f2.getNamePool()).isNotNull();
        assertThat(f1.getNamePool()).isNotSameAs(f2.getNamePool());

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTemplates t1 = (DagnyTemplates) f1.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTemplates t2 = (DagnyTemplates) f2.newTemplates(new StreamSource(new StringReader(xslt)));

        assertThat(t1.getNamePool()).isSameAs(f1.getNamePool());
        assertThat(t2.getNamePool()).isSameAs(f2.getNamePool());

        DagnyTransformer tr1 = (DagnyTransformer) t1.newTransformer();
        DagnyTransformer tr2 = (DagnyTransformer) t2.newTransformer();

        assertThat(tr1.getNamePool()).isSameAs(f1.getNamePool());
        assertThat(tr2.getNamePool()).isSameAs(f2.getNamePool());
    }

    @Test
    void testExplicitNamePoolPropagation() throws Exception {
        NamePool customPool = new NamePool();
        DagnyTransformerFactory factory = new DagnyTransformerFactory(customPool);
        assertThat(factory.getNamePool()).isSameAs(customPool);

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <target-element attr="hello"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<input-element input-attr='val'/>";

        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        assertThat(((DagnyTransformer) transformer).getNamePool()).isSameAs(customPool);

        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        assertThat(writer.toString()).contains("<target-element");
        int inputElemCode = customPool.allocate("", "", "input-element");
        assertThat(customPool.getLocalName(inputElemCode)).isEqualTo("input-element");
        int targetElemCode = customPool.allocate("", "", "target-element");
        assertThat(customPool.getLocalName(targetElemCode)).isEqualTo("target-element");
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Verify Controller.current() remains unbound outside transform scope")
    void testNoControllerLeakAfterTransform() throws Exception {
        assertThat(de.lyca.dagny.runtime.transform.Controller.current()).isNull();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>test</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));

        assertThat(writer.toString()).contains("<out>test</out>");
        assertThat(de.lyca.dagny.runtime.transform.Controller.current()).isNull();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Default collation stack is popped symmetrically on normal completion and exception")
    void testDefaultCollationPoppedSymmetrically() throws Exception {
        String okXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                    <xsl:template match="/">
                        <eq><xsl:value-of select="'A' = 'a'"/></eq>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String errXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                    <xsl:template match="/">
                        <out>ok</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        DagnyTransformer okTr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(okXslt)));
        StringWriter writer = new StringWriter();
        okTr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));
        assertThat(writer.toString()).contains("<eq>true</eq>");
        assertThat(okTr.controller().defaultCollationStack()).isEmpty();

        DagnyTransformer errTr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(errXslt)));
        errTr.setParameter("initial-mode", "missing-mode");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                errTr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);
        assertThat(errTr.controller().defaultCollationStack()).isEmpty();
    }
}

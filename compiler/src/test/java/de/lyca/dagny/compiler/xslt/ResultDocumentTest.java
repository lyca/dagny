// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class ResultDocumentTest {

    private record TransformResult(String principal, Map<String, String> secondary) {}

    private TransformResult runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter principalWriter = new StringWriter();
        OutputProperties props = stylesheet.effectiveOutputProperties();
        XmlSerializer serializer = new XmlSerializer(principalWriter, props);

        InMemoryResultDocumentHandler handler = new InMemoryResultDocumentHandler();
        Controller controller = new Controller();
        controller.setResultDocumentHandler(handler);

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        controller.run(() -> compiled.transform(controller, store, serializer));

        return new TransformResult(principalWriter.toString(), handler.getResults());
    }

    @Test
    void testMultipleResultDocuments() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <main>
                            <xsl:for-each select="catalog/book">
                                <xsl:result-document href="{@id}.xml">
                                    <book-details>
                                        <title><xsl:value-of select="title"/></title>
                                        <author><xsl:value-of select="author"/></author>
                                    </book-details>
                                </xsl:result-document>
                                <entry id="{@id}"/>
                            </xsl:for-each>
                        </main>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <catalog>
                    <book id="b1"><title>Dagny Guide</title><author>Dev</author></book>
                    <book id="b2"><title>Bytecode Power</title><author>Engine</author></book>
                </catalog>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        TransformResult res1 = runTransform(stylesheet, xml);
        assertThat(res1.principal()).contains("id=\"b1\"").contains("id=\"b2\"");
        assertThat(res1.secondary()).containsKey("b1.xml");
        assertThat(res1.secondary().get("b1.xml")).contains("<title>Dagny Guide</title>");
        assertThat(res1.secondary()).containsKey("b2.xml");
        assertThat(res1.secondary().get("b2.xml")).contains("<title>Bytecode Power</title>");
    }

    @Test
    void testResultDocumentWithNamedOutputFormat() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output name="text-out" method="text"/>
                    <xsl:template match="/">
                        <summary>
                            <xsl:result-document href="report.txt" format="text-out">
                                <xsl:for-each select="items/item">
                                    <xsl:value-of select="name"/>:<xsl:value-of select="qty"/>
                                </xsl:for-each>
                            </xsl:result-document>
                            <status>done</status>
                        </summary>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <items>
                    <item><name>ItemA</name><qty>10</qty></item>
                    <item><name>ItemB</name><qty>25</qty></item>
                </items>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        TransformResult res1 = runTransform(stylesheet, xml);
        assertThat(res1.principal()).contains("<summary><status>done");
        assertThat(res1.secondary()).containsKey("report.txt");
        assertThat(res1.secondary().get("report.txt")).contains("ItemA:10");
        assertThat(res1.secondary().get("report.txt")).contains("ItemB:25");
        assertThat(res1.secondary().get("report.txt")).doesNotContain("<item>");
    }

    @Test
    void testDuplicateHrefThrowsXTDE1490() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:result-document href="duplicate.xml">
                            <doc1/>
                        </xsl:result-document>
                        <xsl:result-document href="duplicate.xml">
                            <doc2/>
                        </xsl:result-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        assertThatThrownBy(() -> {
            Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
            runTransform(stylesheet, xml);
        }).hasMessageContaining("XTDE1490");
    }

    @Test
    void testResultDocumentCdataSectionElements() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ns="http://example.com/ns">
                    <xsl:template match="/">
                        <xsl:result-document href="out.xml" cdata-section-elements="ns:item">
                            <ns:item>test &amp; value</ns:item>
                        </xsl:result-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        TransformResult res = runTransform(stylesheet, xml);

        String doc = res.secondary().get("out.xml");
        assertThat(doc).contains("<ns:item xmlns:ns=\"http://example.com/ns\"><![CDATA[test & value]]></ns:item>");
    }

    @Test
    void testResultDocumentCdataSectionElementsDynamicValidation() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:result-document href="out.xml" cdata-section-elements="{'undeclared:elem'}">
                            <item>test</item>
                        </xsl:result-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        assertThatThrownBy(() -> {
            Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
            runTransform(stylesheet, xml);
        }).isInstanceOf(de.lyca.dagny.runtime.error.XsltDynamicError.class)
          .hasMessageContaining("SEPM0016");
    }

    @Test
    void testResultDocumentCdataSectionElementsStaticValidation() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:result-document href="out.xml" cdata-section-elements="undeclared:elem">
                            <item>test</item>
                        </xsl:result-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(de.lyca.dagny.runtime.error.XsltStaticError.class)
                .hasMessageContaining("XTSE0280");
    }
}

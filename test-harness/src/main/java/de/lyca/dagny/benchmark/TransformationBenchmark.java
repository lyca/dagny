package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.openjdk.jmh.annotations.*;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(1)
public class TransformationBenchmark {

    private String xmlPayload;
    private FlatNodeStore dagnyStore;
    private CompiledStylesheet dagnyCompiled;
    private Templates jdkTemplates;

    @Setup
    public void setup() throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("<catalog>");
        for (int i = 0; i < 100; i++) {
            sb.append("<book id=\"").append(i).append("\">")
              .append("<title>Book ").append(i).append("</title>")
              .append("<author>Author ").append(i).append("</author>")
              .append("</book>");
        }
        sb.append("</catalog>");
        xmlPayload = sb.toString();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <catalog-html>
                            <xsl:apply-templates select="catalog/book"/>
                        </catalog-html>
                    </xsl:template>
                    <xsl:template match="book">
                        <div class="book-entry" data-id="{@id}">
                            <h1><xsl:value-of select="title"/></h1>
                            <p><xsl:value-of select="author"/></p>
                        </div>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        XmlTreeLoader loader = new XmlTreeLoader();
        dagnyStore = loader.load(new StringReader(xmlPayload));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));
        BytecodeCompiler compiler = new BytecodeCompiler();
        dagnyCompiled = compiler.compile(stylesheet);

        TransformerFactory jdkFactory = TransformerFactory.newDefaultInstance();
        jdkTemplates = jdkFactory.newTemplates(new StreamSource(new StringReader(xslt)));
    }

    @Benchmark
    public String dagnyDirectBytecodeTransform() {
        StringWriter writer = new StringWriter(4096);
        XmlSerializer serializer = new XmlSerializer(writer);
        dagnyCompiled.transform(dagnyStore, serializer);
        return writer.toString();
    }

    @Benchmark
    public String jdkTransformerTransform() throws Exception {
        Transformer transformer = jdkTemplates.newTransformer();
        StringWriter writer = new StringWriter(4096);
        transformer.transform(new StreamSource(new StringReader(xmlPayload)), new StreamResult(writer));
        return writer.toString();
    }
}

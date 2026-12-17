// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.benchmark;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.XsltExecutable;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.ls.DOMImplementationLS;
import org.w3c.dom.ls.LSSerializer;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import javax.xml.transform.Templates;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;

@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 1)
@Measurement(iterations = 5, time = 1)
@Fork(2)
public class CompilerLoadingBenchmark {

    @Param({"20", "100", "300"})
    private int templateCount = 100;

    private String xsltContent;
    private DocumentBuilderFactory domFactory;
    private XMLInputFactory xmlInputFactory;
    private NamePool dagnySharedBasePool;
    private DagnyTransformerFactory dagnyTransformerFactory;
    private Processor saxonProcessor;
    private TransformerFactory jdkTransformerFactory;

    public void setTemplateCount(int count) {
        this.templateCount = count;
    }

    @Setup
    public void setup() throws Exception {
        domFactory = DocumentBuilderFactory.newInstance();
        domFactory.setNamespaceAware(true);
        xmlInputFactory = XMLInputFactory.newInstance();
        dagnyTransformerFactory = new DagnyTransformerFactory();
        saxonProcessor = new Processor(false);
        jdkTransformerFactory = TransformerFactory.newDefaultInstance();

        StringBuilder sb = new StringBuilder();
        sb.append("""
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:ext="http://example.com/ext"
                    xmlns:data="http://example.com/data"
                    exclude-result-prefixes="ext data">

                    <xsl:variable name="global-config" static="yes" select="'active'"/>
                """);

        for (int i = 0; i < templateCount; i++) {
            sb.append("    <xsl:template match='item_").append(i).append("' priority='").append(i).append(".0'>\n")
              .append("        <div class='item-card item-").append(i).append("'>\n")
              .append("            <xsl:variable name='local_").append(i).append("' select='@id'/>\n")
              .append("            <span data-id='{$local_").append(i).append("}'><xsl:value-of select='title'/></span>\n")
              .append("            <xsl:if test='price &gt; 100'>\n")
              .append("                <em class='highlight'>Expensive</em>\n")
              .append("            </xsl:if>\n")
              .append("        </div>\n")
              .append("    </xsl:template>\n");
        }
        sb.append("</xsl:stylesheet>\n");
        xsltContent = sb.toString();

        // Pre-warm a frozen shared base NamePool mirroring a long-lived Saxon Processor/NamePool
        dagnySharedBasePool = NamePool.getDefault().createChildPool();
        Stylesheet warmSheet = new XsltLoader(dagnySharedBasePool)
                .load(new StringReader(xsltContent), "file:///benchmark.xsl");
        new BytecodeCompiler(dagnySharedBasePool).compile(warmSheet, dagnySharedBasePool);
        if (!dagnySharedBasePool.isFrozen()) {
            dagnySharedBasePool.freeze();
        }
    }

    public String getXsltContent() {
        return xsltContent;
    }

    Processor getSaxonProcessor() {
        return saxonProcessor;
    }

    /**
     * Modern M6 Single-Pass Unified Ingestion:
     * Woodstox directly to FlatNodeStore with source location tracking.
     */
    @Benchmark
    public FlatNodeStore modernSinglePassIngestion() throws Exception {
        XmlTreeLoader loader = new XmlTreeLoader(true);
        return loader.load(new StringReader(xsltContent), null, "file:///benchmark.xsl", "file:///benchmark.xsl");
    }

    /**
     * Legacy 4-pass Ingestion pipeline prior to M6:
     * Pass 1: JDK DocumentBuilder parse to heavy org.w3c.dom object tree
     * Pass 2: StAX location scanner traversing DOM and attaching location data via setUserData
     * Pass 3: DOM LSSerializer serializing DOM back to XML String
     * Pass 4: Woodstox XmlTreeLoader re-parsing the serialized string into dummyStore
     */
    @Benchmark
    public FlatNodeStore legacyFourPassDomIngestion() throws Exception {
        // Pass 1: Parse DOM
        DocumentBuilder db = domFactory.newDocumentBuilder();
        Document doc = db.parse(new InputSource(new StringReader(xsltContent)));

        // Pass 2: Second-pass StAX location scan attaching locations via setUserData
        XMLStreamReader reader = xmlInputFactory.createXMLStreamReader(new StringReader(xsltContent));
        Deque<Element> stack = new ArrayDeque<>();
        Element current = doc.getDocumentElement();
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.START_ELEMENT) {
                if (current != null) {
                    current.setUserData("location", reader.getLocation().getLineNumber() + ":" + reader.getLocation().getColumnNumber(), null);
                    stack.push(current);
                    Node firstChild = current.getFirstChild();
                    while (firstChild != null && firstChild.getNodeType() != Node.ELEMENT_NODE) {
                        firstChild = firstChild.getNextSibling();
                    }
                    current = (Element) firstChild;
                }
            } else if (event == XMLStreamConstants.END_ELEMENT) {
                if (!stack.isEmpty()) {
                    current = stack.pop();
                    Node nextSib = current.getNextSibling();
                    while (nextSib != null && nextSib.getNodeType() != Node.ELEMENT_NODE) {
                        nextSib = nextSib.getNextSibling();
                    }
                    current = (Element) nextSib;
                }
            }
        }
        reader.close();

        // Pass 3: Serialize DOM to string via LSSerializer
        DOMImplementationLS lsImpl = (DOMImplementationLS) doc.getImplementation().getFeature("LS", "3.0");
        LSSerializer serializer = lsImpl.createLSSerializer();
        serializer.getDomConfig().setParameter("xml-declaration", false);
        String serializedXml = serializer.writeToString(doc);

        // Pass 4: Re-parse serialized XML into dummyStore via XmlTreeLoader
        FlatNodeStore dummyStore = new XmlTreeLoader().load(new StringReader(serializedXml));
        return dummyStore;
    }

    /**
     * Full Stylesheet compile loading with modern single-pass FlatNodeStore loader.
     */
    @Benchmark
    public Stylesheet modernXsltLoader() throws Exception {
        XsltLoader loader = new XsltLoader();
        return loader.load(new StringReader(xsltContent), "file:///benchmark.xsl");
    }

    /**
     * Full Stylesheet compile loading with legacy 4-pass ingestion + compile.
     */
    @Benchmark
    public Stylesheet legacySimulatedXsltLoader() throws Exception {
        legacyFourPassDomIngestion();
        XsltLoader loader = new XsltLoader();
        return loader.load(new StringReader(xsltContent), "file:///benchmark.xsl");
    }

    /**
     * Axis C (Fresh-Pool): Full Dagný stylesheet compilation (XsltLoader + JEP 484 BytecodeCompiler
     * + hidden class synthesis) into a fresh child {@link NamePool} per compile.
     */
    @Benchmark
    public CompiledStylesheet dagnyFullCompile() throws Exception {
        NamePool compilePool = NamePool.getDefault().createChildPool();
        XsltLoader loader = new XsltLoader(compilePool);
        Stylesheet stylesheet = loader.load(new StringReader(xsltContent), "file:///benchmark.xsl");
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        return compiler.compile(stylesheet, compilePool);
    }

    /**
     * Axis C (Warm-Pool): Full Dagný stylesheet compilation over a pre-warmed frozen base
     * {@link NamePool} (symmetric to {@link #saxonCompile()} reusing a warm {@link Processor}).
     */
    @Benchmark
    public CompiledStylesheet dagnyFullCompileSharedBasePool() throws Exception {
        NamePool compilePool = dagnySharedBasePool.createChildPool();
        XsltLoader loader = new XsltLoader(compilePool);
        Stylesheet stylesheet = loader.load(new StringReader(xsltContent), "file:///benchmark.xsl");
        BytecodeCompiler compiler = new BytecodeCompiler(compilePool);
        return compiler.compile(stylesheet, compilePool);
    }

    /**
     * Axis C (Fresh-Pool via JAXP): Full Dagný stylesheet compilation via standard JAXP
     * {@link DagnyTransformerFactory#newTemplates}, which allocates a fresh child {@link NamePool}.
     */
    @Benchmark
    public Templates dagnyJaxpNewTemplates() throws Exception {
        return dagnyTransformerFactory.newTemplates(
                new StreamSource(new StringReader(xsltContent), "file:///benchmark.xsl"));
    }

    /**
     * Axis C (Warm-Pool): Full Saxon-HE 12.5 stylesheet compilation reusing a pre-warmed
     * {@link Processor} and its internal {@code NamePool}.
     */
    @Benchmark
    public XsltExecutable saxonCompile() throws Exception {
        return saxonProcessor.newXsltCompiler().compile(
                new StreamSource(new StringReader(xsltContent), "file:///benchmark.xsl"));
    }

    /**
     * Axis C (Fresh-Pool): Full Saxon-HE 12.5 stylesheet compilation with a fresh {@link Processor}
     * and {@code NamePool} per invocation (symmetric to {@link #dagnyFullCompile()}).
     */
    @Benchmark
    public XsltExecutable saxonCompileFreshProcessor() throws Exception {
        Processor freshProcessor = new Processor(false);
        return freshProcessor.newXsltCompiler().compile(
                new StreamSource(new StringReader(xsltContent), "file:///benchmark.xsl"));
    }

    /**
     * Axis C: Full JDK Xalan stylesheet compilation via {@link TransformerFactory#newTemplates}.
     */
    @Benchmark
    public Templates jdkXalanCompile() throws Exception {
        return jdkTransformerFactory.newTemplates(
                new StreamSource(new StringReader(xsltContent), "file:///benchmark.xsl"));
    }
}

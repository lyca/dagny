// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.ext.DefaultHandler2;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLEventWriter;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.stream.events.XMLEvent;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Source;
import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMResult;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stax.StAXResult;
import javax.xml.transform.stax.StAXSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPath;
import java.io.StringReader;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JaxpSaxStaxAndAssociatedStylesheetTest {

    private static final String IDENTITY_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:template match="@*|node()">
                    <xsl:copy><xsl:apply-templates select="@*|node()"/></xsl:copy>
                </xsl:template>
            </xsl:stylesheet>
            """;

    private static final String COPY_OF_XSLT = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:template match="/"><xsl:copy-of select="."/></xsl:template>
            </xsl:stylesheet>
            """;

    private static XMLInputFactory newInputFactory() {
        return XMLInputFactory.newDefaultFactory();
    }

    private static XMLInputFactory newDeepInputFactory() {
        WstxInputFactory f = new WstxInputFactory();
        f.setProperty(WstxInputProperties.P_MAX_ELEMENT_DEPTH, 10_000);
        return f;
    }

    private static XMLOutputFactory newOutputFactory() {
        return XMLOutputFactory.newDefaultFactory();
    }

    @Test
    void testGetFeatureSupportsAllEightJaxpSourceAndResultTypes() throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        assertThat(factory.getFeature(StreamSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(StreamResult.FEATURE)).isTrue();
        assertThat(factory.getFeature(SAXSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(SAXResult.FEATURE)).isTrue();
        assertThat(factory.getFeature(DOMSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(DOMResult.FEATURE)).isTrue();
        assertThat(factory.getFeature(StAXSource.FEATURE)).isTrue();
        assertThat(factory.getFeature(StAXResult.FEATURE)).isTrue();
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isFalse();

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isTrue();
    }

    @Test
    void testStaxSourceStreamAndEventReadersForStylesheetInputAndXPath() throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="urn:demo" exclude-result-prefixes="p">
                    <xsl:strip-space elements="p:root"/>
                    <xsl:template match="/">
                        <out count="{count(//p:item)}" c="{normalize-space(//comment())}" pi="{//processing-instruction('t')}">
                            <xsl:value-of select="//p:item/@id"/>:<xsl:value-of select="//p:item"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <p:root xmlns:p="urn:demo">
                    <!-- note -->
                    <?t val?>
                    <p:item id="42" xml:space="preserve"> hello </p:item>
                </p:root>
                """;

        // 1. XMLStreamReader at START_DOCUMENT for both stylesheet and input
        XMLStreamReader xslSr = newInputFactory().createXMLStreamReader(new StringReader(xslt));
        Templates t1 = factory.newTemplates(new StAXSource(xslSr));
        XMLStreamReader xmlSr = newInputFactory().createXMLStreamReader(new StringReader(xml));
        StringWriter w1 = new StringWriter();
        t1.newTransformer().transform(new StAXSource(xmlSr), new StreamResult(w1));
        assertThat(w1.toString()).contains("count=\"1\"", "c=\"note\"", "pi=\"val\"", ">42: hello </out>");

        // 2. XMLEventReader at START_DOCUMENT for both stylesheet and input
        XMLEventReader xslEr = newInputFactory().createXMLEventReader(new StringReader(xslt));
        Templates t2 = factory.newTemplates(new StAXSource(xslEr));
        XMLEventReader xmlEr = newInputFactory().createXMLEventReader(new StringReader(xml));
        StringWriter w2 = new StringWriter();
        t2.newTransformer().transform(new StAXSource(xmlEr), new StreamResult(w2));
        assertThat(w2.toString()).contains("count=\"1\"", "c=\"note\"", "pi=\"val\"", ">42: hello </out>");

        // 3. XMLStreamReader positioned directly on START_ELEMENT (inner fragment) - caller reader stays open
        String multiXml = "<wrap xmlns:p=\"urn:demo\"><p:item id=\"7\">frag</p:item><after/></wrap>";
        XMLStreamReader fragSr = newInputFactory().createXMLStreamReader(new StringReader(multiXml));
        while (fragSr.hasNext() && !(fragSr.next() == XMLStreamConstants.START_ELEMENT && "item".equals(fragSr.getLocalName()))) {
            // advance to <p:item>
        }
        StringWriter w3 = new StringWriter();
        factory.newTransformer(new StreamSource(new StringReader(IDENTITY_XSLT)))
                .transform(new StAXSource(fragSr), new StreamResult(w3));
        assertThat(w3.toString()).contains("urn:demo", "id=\"7\"", ">frag</p:item>").doesNotContain("<after");
        assertThat(fragSr.nextTag()).isEqualTo(XMLStreamConstants.START_ELEMENT);
        assertThat(fragSr.getLocalName()).isEqualTo("after");

        // 4. XMLEventReader positioned directly on START_ELEMENT (inner fragment)
        XMLEventReader fragEr = newInputFactory().createXMLEventReader(new StringReader(multiXml));
        while (fragEr.hasNext() && !(fragEr.peek().isStartElement()
                && "item".equals(fragEr.peek().asStartElement().getName().getLocalPart()))) {
            fragEr.nextEvent();
        }
        StringWriter w4 = new StringWriter();
        factory.newTransformer(new StreamSource(new StringReader(IDENTITY_XSLT)))
                .transform(new StAXSource(fragEr), new StreamResult(w4));
        assertThat(w4.toString()).contains("urn:demo", "id=\"7\"", ">frag</p:item>").doesNotContain("<after");
        assertThat(fragEr.peek().isStartElement()).isTrue();
        assertThat(fragEr.peek().asStartElement().getName().getLocalPart()).isEqualTo("after");

        // 5. DagnyXPath with StAXSource (XMLStreamReader & XMLEventReader)
        XPath xpath = new DagnyXPathFactory().newXPath();
        XMLStreamReader xpSr = newInputFactory().createXMLStreamReader(new StringReader("<order><price>19.5</price></order>"));
        assertThat(xpath.evaluate("/order/price", new StAXSource(xpSr))).isEqualTo("19.5");
        XMLEventReader xpEr = newInputFactory().createXMLEventReader(new StringReader("<order><price>29.5</price></order>"));
        assertThat(xpath.evaluate("/order/price", new StAXSource(xpEr))).isEqualTo("29.5");
    }

    @Test
    void testSaxResultFiresPreciseSax2AndLexicalEvents() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root xmlns="urn:def" xmlns:a="urn:a" a:k="v">
                            <xsl:comment>hello-comment</xsl:comment>
                            <xsl:processing-instruction name="app">go</xsl:processing-instruction>
                            <child xmlns="">plain</child>
                            <a:empty/>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        List<String> events = new ArrayList<>();
        DefaultHandler2 recorder = new DefaultHandler2() {
            @Override public void startDocument() { events.add("startDoc"); }
            @Override public void endDocument() { events.add("endDoc"); }
            @Override public void startPrefixMapping(String p, String u) { events.add("+ns:" + p + "=" + u); }
            @Override public void endPrefixMapping(String p) { events.add("-ns:" + p); }
            @Override public void startElement(String u, String l, String q, Attributes a) {
                StringBuilder sb = new StringBuilder("+el:").append(u).append('|').append(l).append('|').append(q);
                for (int i = 0; i < a.getLength(); i++) {
                    sb.append('[').append(a.getURI(i)).append('|').append(a.getLocalName(i)).append('=').append(a.getValue(i)).append(']');
                }
                events.add(sb.toString());
            }
            @Override public void endElement(String u, String l, String q) { events.add("-el:" + q); }
            @Override public void characters(char[] ch, int s, int len) { events.add("txt:" + new String(ch, s, len)); }
            @Override public void comment(char[] ch, int s, int len) { events.add("cmt:" + new String(ch, s, len)); }
            @Override public void processingInstruction(String t, String d) { events.add("pi:" + t + ":" + d); }
        };

        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xslt)));
        // LexicalHandler resolved automatically when ContentHandler implements LexicalHandler
        transformer.transform(new StreamSource(new StringReader("<in/>")), new SAXResult(recorder));

        assertThat(events).first().isEqualTo("startDoc");
        assertThat(events).last().isEqualTo("endDoc");
        assertThat(events).contains(
                "+ns:=urn:def", "+ns:a=urn:a",
                "+el:urn:def|root|root[urn:a|k=v]",
                "cmt:hello-comment",
                "pi:app:go",
                "+ns:=", "+el:|child|child", "txt:plain", "-el:child", "-ns:",
                "+el:urn:a|empty|a:empty", "-el:a:empty",
                "-el:root", "-ns:a", "-ns:"
        );
        // Verify reverse endPrefixMapping order for root: -ns:a before -ns:
        assertThat(events.lastIndexOf("-ns:a")).isLessThan(events.lastIndexOf("-ns:"));

        // SAXResult with null handler fails cleanly
        assertThatThrownBy(() -> transformer.transform(new StreamSource(new StringReader("<in/>")), new SAXResult()))
                .isInstanceOf(TransformerException.class);
    }

    @Test
    void testStaxResultStreamAndEventWriterFlushWithoutClosingCallerWriter() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <doc xmlns="urn:main" xmlns:x="urn:x" x:id="9">
                            <xsl:comment>c1</xsl:comment>
                            <xsl:processing-instruction name="p">d</xsl:processing-instruction>
                            <inner xmlns="">body</inner>
                            <empty/>
                        </doc>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xslt)));

        // 1. XMLStreamWriter (with XML declaration)
        StringWriter sw1 = new StringWriter();
        XMLStreamWriter rawSw = newOutputFactory().createXMLStreamWriter(sw1);
        AtomicBoolean swFlushed = new AtomicBoolean();
        AtomicBoolean swClosed = new AtomicBoolean();
        XMLStreamWriter proxySw = (XMLStreamWriter) Proxy.newProxyInstance(
                XMLStreamWriter.class.getClassLoader(), new Class<?>[]{XMLStreamWriter.class},
                (p, m, args) -> {
                    if ("flush".equals(m.getName())) swFlushed.set(true);
                    if ("close".equals(m.getName())) swClosed.set(true);
                    return m.invoke(rawSw, args);
                });
        transformer.transform(new StreamSource(new StringReader("<in/>")), new StAXResult(proxySw));
        assertThat(swFlushed).isTrue();
        assertThat(swClosed).isFalse();
        assertThat(sw1.toString()).contains("<?xml", "urn:main", "x:id=\"9\"", "<!--c1-->", "<?p d?>", ">body</inner>");
        rawSw.close();

        // 2. XMLEventWriter (with omit-xml-declaration="yes")
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        StringWriter sw2 = new StringWriter();
        XMLEventWriter rawEw = newOutputFactory().createXMLEventWriter(sw2);
        AtomicBoolean ewFlushed = new AtomicBoolean();
        AtomicBoolean ewClosed = new AtomicBoolean();
        XMLEventWriter proxyEw = (XMLEventWriter) Proxy.newProxyInstance(
                XMLEventWriter.class.getClassLoader(), new Class<?>[]{XMLEventWriter.class},
                (p, m, args) -> {
                    if ("flush".equals(m.getName())) ewFlushed.set(true);
                    if ("close".equals(m.getName())) ewClosed.set(true);
                    return m.invoke(rawEw, args);
                });
        transformer.transform(new StreamSource(new StringReader("<in/>")), new StAXResult(proxyEw));
        assertThat(ewFlushed).isTrue();
        assertThat(ewClosed).isFalse();
        assertThat(sw2.toString()).doesNotContain("<?xml").contains("urn:main", "<!--c1-->", "<?p d?>", ">body</inner>");
        rawEw.close();
    }

    @Test
    void testDeepNesting5000LevelsStaxToSaxAndStaxToStaxWithoutStackOverflow() throws Exception {
        int depth = 5_000;
        StringBuilder xml = new StringBuilder(depth * 8 + 16);
        for (int i = 0; i < depth; i++) xml.append("<n>");
        xml.append("leaf");
        for (int i = 0; i < depth; i++) xml.append("</n>");
        String deepXml = xml.toString();

        Templates copyOf = new DagnyTransformerFactory().newTemplates(new StreamSource(new StringReader(COPY_OF_XSLT)));
        XMLInputFactory deepIn = newDeepInputFactory();

        // 1. StAXSource(XMLStreamReader) -> SAXResult
        AtomicInteger starts = new AtomicInteger();
        AtomicInteger ends = new AtomicInteger();
        AtomicInteger curDepth = new AtomicInteger();
        AtomicInteger maxDepth = new AtomicInteger();
        StringBuilder leafText = new StringBuilder();
        DefaultHandler2 counter = new DefaultHandler2() {
            @Override public void startElement(String u, String l, String q, Attributes a) {
                starts.incrementAndGet();
                maxDepth.accumulateAndGet(curDepth.incrementAndGet(), Math::max);
            }
            @Override public void endElement(String u, String l, String q) {
                ends.incrementAndGet();
                curDepth.decrementAndGet();
            }
            @Override public void characters(char[] ch, int s, int len) { leafText.append(ch, s, len); }
        };
        XMLStreamReader sr1 = deepIn.createXMLStreamReader(new StringReader(deepXml));
        copyOf.newTransformer().transform(new StAXSource(sr1), new SAXResult(counter));
        assertThat(starts.get()).isEqualTo(depth);
        assertThat(ends.get()).isEqualTo(depth);
        assertThat(maxDepth.get()).isEqualTo(depth);
        assertThat(leafText.toString()).isEqualTo("leaf");

        // 2. StAXSource(XMLEventReader) -> StAXResult(XMLStreamWriter)
        StringWriter sw = new StringWriter();
        XMLStreamWriter outSw = newOutputFactory().createXMLStreamWriter(sw);
        XMLEventReader er2 = deepIn.createXMLEventReader(new StringReader(deepXml));
        Transformer t2 = copyOf.newTransformer();
        t2.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        t2.transform(new StAXSource(er2), new StAXResult(outSw));
        outSw.close();
        assertThat(sw.toString()).isEqualTo(deepXml);

        // 3. StAXSource(XMLStreamReader) -> StAXResult(XMLEventWriter)
        AtomicInteger eventStarts = new AtomicInteger();
        AtomicInteger eventEnds = new AtomicInteger();
        XMLEventWriter countingEw = (XMLEventWriter) Proxy.newProxyInstance(
                XMLEventWriter.class.getClassLoader(), new Class<?>[]{XMLEventWriter.class},
                (p, m, args) -> {
                    if ("add".equals(m.getName()) && args != null && args.length == 1 && args[0] instanceof XMLEvent ev) {
                        if (ev.isStartElement()) eventStarts.incrementAndGet();
                        else if (ev.isEndElement()) eventEnds.incrementAndGet();
                    }
                    return null;
                });
        XMLStreamReader sr3 = deepIn.createXMLStreamReader(new StringReader(deepXml));
        copyOf.newTransformer().transform(new StAXSource(sr3), new StAXResult(countingEw));
        assertThat(eventStarts.get()).isEqualTo(depth);
        assertThat(eventEnds.get()).isEqualTo(depth);
    }

    @Test
    void testGetAssociatedStylesheetSingleMultipleFiltersRelativeUriAndResolver(@TempDir Path tempDir) throws Exception {
        Path baseXsl = tempDir.resolve("base.xsl");
        Path overrideXsl = tempDir.resolve("override.xsl");
        Files.writeString(baseXsl, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="root"><res><xsl:apply-templates/></res></xsl:template>
                    <xsl:template match="a"><a-base><xsl:value-of select="."/></a-base></xsl:template>
                    <xsl:template match="b"><b-base><xsl:value-of select="."/></b-base></xsl:template>
                </xsl:stylesheet>
                """);
        Files.writeString(overrideXsl, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="a"><a-override><xsl:value-of select="."/></a-override></xsl:template>
                </xsl:stylesheet>
                """);
        String docSysId = tempDir.resolve("doc.xml").toUri().toASCIIString();
        String multiPiXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <?xml-stylesheet href="ignored.css" type="text/css"?>
                <?xml-stylesheet href=unquoted.xsl type="text/xsl"?>
                <?xml-stylesheet href="dup.xsl" href="dup2.xsl" type="text/xsl"?>
                <?xml-stylesheet href="bad.xsl" alternate="maybe" type="text/xsl"?>
                <?xml-stylesheet href="alt-notitle.xsl" alternate="yes" type="text/xsl"?>
                <?xml-stylesheet href="base.xsl" type="text/xsl" media="screen, print" charset="UTF-8"?>
                <?xml-stylesheet href="override.xsl" type="application/xslt+xml" media="all" title="main" charset="utf-8"?>
                <?xml-stylesheet href="alt.xsl" type="text/xsl" media="print" title="alt-view" alternate="yes"?>
                <root><a>1</a><b>2</b></root>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();

        // 1. Multiple PIs -> synthetic <xsl:import> wrapper with proper precedence
        Source multiAssoc = factory.getAssociatedStylesheet(
                new StreamSource(new StringReader(multiPiXml), docSysId), "screen", null, "UTF-8");
        assertThat(multiAssoc).isNotNull();
        StringWriter out1 = new StringWriter();
        factory.newTransformer(multiAssoc).transform(new StreamSource(new StringReader(multiPiXml)), new StreamResult(out1));
        assertThat(out1.toString()).contains("<a-override>1</a-override>", "<b-base>2</b-base>");

        // 2. Single PI selected by title + alternate="yes" + media="print" via custom URIResolver
        factory.setURIResolver((href, base) -> "alt.xsl".equals(href)
                ? new StreamSource(new StringReader("""
                        <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                            <xsl:template match="/"><alt>ok</alt></xsl:template>
                        </xsl:stylesheet>"""), "urn:alt")
                : null);
        Source altAssoc = factory.getAssociatedStylesheet(
                new StreamSource(new StringReader(multiPiXml), docSysId), "print", "alt-view", null);
        assertThat(altAssoc).isNotNull();
        StringWriter out2 = new StringWriter();
        factory.newTransformer(altAssoc).transform(new StreamSource(new StringReader("<root/>")), new StreamResult(out2));
        assertThat(out2.toString()).contains("<alt>ok</alt>");
        factory.setURIResolver(null);

        // 3. media="all" matches any media; non-matching media/charset or missing PI returns null
        Source brailleAssoc = factory.getAssociatedStylesheet(
                new StreamSource(new StringReader(multiPiXml), docSysId), "braille", null, null);
        assertThat(brailleAssoc).isNotNull();
        assertThat(Path.of(URI.create(brailleAssoc.getSystemId()))).isEqualTo(overrideXsl);
        assertThat(factory.getAssociatedStylesheet(
                new StreamSource(new StringReader("<?xml-stylesheet href=\"base.xsl\" media=\"screen\"?><r/>"), docSysId),
                "braille", null, null)).isNull();
        assertThat(factory.getAssociatedStylesheet(
                new StreamSource(new StringReader(multiPiXml), docSysId), null, null, "ISO-8859-1")).isNull();
        assertThat(factory.getAssociatedStylesheet(
                new StreamSource(new StringReader("<root/>"), docSysId), null, null, null)).isNull();

        // 4. DOMSource, SAXSource, and StAXSource (Stream & Event) prolog extraction + entity decoding in pseudo-attrs
        String singlePiXml = "<?xml-stylesheet href='base&#x2E;xsl' type='text/xsl' title='a&amp;b&lt;&quot;&apos;&#65;'?><root><a>x</a></root>";
        Document dom = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder()
                .parse(new InputSource(new StringReader(singlePiXml)));
        Source fromDom = factory.getAssociatedStylesheet(new DOMSource(dom, docSysId), null, "a&b<\"'A", null);
        assertThat(fromDom).isNotNull();
        assertThat(Path.of(URI.create(fromDom.getSystemId()))).isEqualTo(baseXsl);

        InputSource saxIs = new InputSource(new StringReader(singlePiXml));
        saxIs.setSystemId(docSysId);
        assertThat(factory.getAssociatedStylesheet(new SAXSource(saxIs), null, "a&b<\"'A", null)).isNotNull();

        XMLStreamReader staxSr = newInputFactory().createXMLStreamReader(docSysId, new StringReader(singlePiXml));
        assertThat(factory.getAssociatedStylesheet(new StAXSource(staxSr), null, "a&b<\"'A", null)).isNotNull();

        XMLEventReader staxEr = newInputFactory().createXMLEventReader(docSysId, new StringReader(singlePiXml));
        assertThat(factory.getAssociatedStylesheet(new StAXSource(staxEr), null, "a&b<\"'A", null)).isNotNull();
    }

    @Test
    void testGetAssociatedStylesheetEnforcesXmlSecurityPolicy(@TempDir Path tempDir) throws Exception {
        Path styleFile = tempDir.resolve("local.xsl");
        Files.writeString(styleFile, IDENTITY_XSLT);
        String docSysId = tempDir.resolve("doc.xml").toUri().toASCIIString();
        String localXml = "<?xml-stylesheet href=\"local.xsl\" type=\"text/xsl\"?><root/>";
        String remoteXml = "<?xml-stylesheet href=\"http://evil.example/steal.xsl\" type=\"text/xsl\"?><root/>";

        // 1. FEATURE_SECURE_PROCESSING blocks file:// and http:// associated stylesheets
        DagnyTransformerFactory secureFactory = new DagnyTransformerFactory();
        secureFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        assertThatThrownBy(() -> secureFactory.getAssociatedStylesheet(
                new StreamSource(new StringReader(localXml), docSysId), null, null, null))
                .isInstanceOf(TransformerConfigurationException.class)
                .hasMessageContaining("XmlSecurityPolicy");
        assertThatThrownBy(() -> secureFactory.getAssociatedStylesheet(
                new StreamSource(new StringReader(remoteXml), docSysId), null, null, null))
                .isInstanceOf(TransformerConfigurationException.class)
                .hasMessageContaining("http");

        // 2. ACCESS_EXTERNAL_STYLESHEET="file" allows local file but blocks http://
        DagnyTransformerFactory fileOnlyFactory = new DagnyTransformerFactory();
        fileOnlyFactory.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "file");
        assertThat(fileOnlyFactory.getAssociatedStylesheet(
                new StreamSource(new StringReader(localXml), docSysId), null, null, null)).isNotNull();
        assertThatThrownBy(() -> fileOnlyFactory.getAssociatedStylesheet(
                new StreamSource(new StringReader(remoteXml), docSysId), null, null, null))
                .isInstanceOf(TransformerConfigurationException.class)
                .hasMessageContaining("http");

        // 3. Entity expansion / XXE in prolog blocked under FEATURE_SECURE_PROCESSING
        String xxeXml = """
                <!DOCTYPE root [
                  <!ENTITY ext SYSTEM "http://evil.example/dtd">
                ]>
                <?xml-stylesheet href="local.xsl" type="text/xsl"?>
                <root>&ext;</root>
                """;
        assertThatThrownBy(() -> secureFactory.getAssociatedStylesheet(
                new StreamSource(new StringReader(xxeXml), docSysId), null, null, null))
                .isInstanceOf(TransformerConfigurationException.class);
    }
}

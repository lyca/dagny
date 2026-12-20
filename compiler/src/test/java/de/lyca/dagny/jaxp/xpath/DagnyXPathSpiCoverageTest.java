// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.jaxp.DagnyXPathFactory;
import de.lyca.dagny.jaxp.xpath.DagnyDomBridge.DomLoadedStore;
import de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver.ResolvedInput;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Attr;
import org.w3c.dom.Comment;
import org.w3c.dom.DOMException;
import org.w3c.dom.Document;
import org.w3c.dom.DocumentFragment;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.w3c.dom.ProcessingInstruction;
import org.w3c.dom.Text;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.namespace.QName;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Source;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathEvaluationResult;
import javax.xml.xpath.XPathEvaluationResult.XPathResultType;
import javax.xml.xpath.XPathException;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactoryConfigurationException;
import javax.xml.xpath.XPathFunctionException;
import javax.xml.xpath.XPathNodes;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver.resolveInputSource;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver.resolveObject;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathInputResolver.resolveSource;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter.toEvaluationResult;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter.toJaxpQNameResult;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter.toSequence;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter.toTypedResult;
import static de.lyca.dagny.jaxp.xpath.DagnyXPathResultConverter.toXPathFunctionArgs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagnyXPathSpiCoverageTest {

    private static final String XML = """
            <root xmlns:ns="urn:ns" id="r1" ns:k="v">
              <!-- a comment --><?pi target-data?>
              <item num="1">first</item>
              <ns:item num="2">second</ns:item>
              <empty/>
            </root>
            """;

    private static NamePool newPool() {
        return NamePool.getDefault().createChildPool();
    }

    private static FlatNodeStore loadStore(String xml, NamePool pool) throws Exception {
        return new XmlTreeLoader(pool).load(new StringReader(xml));
    }

    private static Document parseDom(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        return dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static void assertAllReadOnly(List<Runnable> actions) {
        for (Runnable action : actions) {
            assertThatThrownBy(action::run).isInstanceOf(DOMException.class)
                    .extracting(e -> ((DOMException) e).code).isEqualTo(DOMException.NO_MODIFICATION_ALLOWED_ERR);
        }
    }

    @Test
    void testInputResolverAllTypesAndErrorPaths(@TempDir Path tempDir) throws Exception {
        NamePool pool = newPool();
        Path xmlFile = tempDir.resolve("doc.xml");
        Files.writeString(xmlFile, "<doc><v>42</v></doc>", StandardCharsets.UTF_8);
        byte[] okBytes = "<a/>".getBytes(StandardCharsets.UTF_8);
        byte[] badBytes = "<bad".getBytes(StandardCharsets.UTF_8);

        assertThat(List.of(resolveObject(null, pool).equals(ResolvedInput.ABSENT),
                resolveObject(Sequence.empty(), pool).equals(ResolvedInput.ABSENT),
                resolveSource(null, pool).equals(ResolvedInput.ABSENT))).containsOnly(true);
        FlatNodeStore store = loadStore("<doc><v>7</v></doc>", pool);
        FlatNodeStoreBuilder rootless = new FlatNodeStoreBuilder(pool);
        rootless.startRootElement("", "", "r");
        rootless.endElement();
        assertThat(List.of(resolveObject(NodeItem.of(store, store.getDocumentElement()), pool).contextNode() == store.getDocumentElement(),
                resolveObject(store, pool).contextNode() == store.getDocumentNode(),
                resolveObject(rootless.build(), pool).contextNode() == 0,
                resolveObject(IntegerValue.of(9), pool).syntheticContextItem().equals(IntegerValue.of(9)),
                resolveObject(Sequence.of(NodeItem.of(store, 0)), pool).store() == store,
                resolveObject(Sequence.of(StringValue.of("s")), pool).syntheticContextItem().equals(StringValue.of("s")))).containsOnly(true);
        assertThatThrownBy(() -> resolveObject(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), pool))
                .isInstanceOf(XPathExpressionException.class);

        Document dom = parseDom("<doc a='1'>hello</doc>");
        DocumentFragment frag = dom.createDocumentFragment();
        frag.appendChild(dom.createElement("f"));
        for (Node n : List.of(dom, dom.getDocumentElement(), dom.getDocumentElement().getAttributeNode("a"),
                dom.getDocumentElement().getFirstChild(), frag)) {
            assertThat(resolveObject(n, pool).contextNode()).isGreaterThanOrEqualTo(0);
        }

        assertThat(List.of(
                resolveInputSource(new InputSource(new StringReader("<a/>")), pool).store() != null,
                resolveInputSource(new InputSource(new ByteArrayInputStream(okBytes)), pool).store() != null,
                resolveInputSource(new InputSource(xmlFile.toUri().toASCIIString()), pool).store() != null,
                resolveInputSource(new InputSource(xmlFile.toString()), pool).store() != null,
                resolveObject(new StringReader("<a/>"), pool).store() != null,
                resolveObject(new ByteArrayInputStream(okBytes), pool).store() != null
        )).containsOnly(true);
        for (Source s : List.of(new StreamSource(new StringReader("<a/>")), new StreamSource(new ByteArrayInputStream(okBytes)),
                new StreamSource(xmlFile.toFile()), new DOMSource(dom), new SAXSource(new InputSource(new StringReader("<a/>"))))) {
            assertThat(resolveSource(s, pool).store()).isNotNull();
        }

        assertThatThrownBy(() -> resolveInputSource(null, pool)).isInstanceOf(NullPointerException.class);
        for (InputSource bad : List.of(new InputSource(), new InputSource(new StringReader("<bad")), new InputSource("ftp://example.com/a.xml"))) {
            assertThatThrownBy(() -> resolveInputSource(bad, pool)).isInstanceOf(XPathExpressionException.class);
        }
        assertThatThrownBy(() -> resolveInputSource(new InputSource(xmlFile.toUri().toASCIIString()), pool, XmlSecurityPolicy.STRICT_SECURE))
                .isInstanceOf(XPathExpressionException.class);
        Source custom = new Source() {
            @Override public void setSystemId(String s) {}
            @Override public String getSystemId() { return null; }
        };
        for (Source bad : List.of(new StreamSource(), new StreamSource(new StringReader("<bad")), custom)) {
            assertThatThrownBy(() -> resolveSource(bad, pool)).isInstanceOf(XPathExpressionException.class);
        }
        for (Object bad : List.of(new StringReader("<bad"), new ByteArrayInputStream(badBytes), Integer.valueOf(5))) {
            assertThatThrownBy(() -> resolveObject(bad, pool)).isInstanceOf(XPathExpressionException.class);
        }
    }

    @Test
    void testResultConverterAllConstantsTypesEdgeCasesAndCoercions() throws Exception {
        NamePool pool = newPool();
        FlatNodeStore store = loadStore("<a><b>1</b><b>2</b></a>", pool);
        NodeItem elem = NodeItem.of(store, store.getDocumentElement());
        Sequence empty = Sequence.empty();
        Map<Integer, Node> noDom = Map.of();

        assertThat(List.of(
                "".equals(toJaxpQNameResult(empty, XPathConstants.STRING, noDom)),
                Double.isNaN((Double) toJaxpQNameResult(empty, XPathConstants.NUMBER, noDom)),
                Boolean.FALSE.equals(toJaxpQNameResult(empty, XPathConstants.BOOLEAN, noDom)),
                toJaxpQNameResult(empty, XPathConstants.NODE, noDom) == null,
                ((NodeList) toJaxpQNameResult(empty, XPathConstants.NODESET, noDom)).getLength() == 0,
                Double.valueOf(Double.POSITIVE_INFINITY).equals(toJaxpQNameResult(DoubleValue.of(Double.POSITIVE_INFINITY), XPathConstants.NUMBER, noDom)),
                Double.isNaN((Double) toJaxpQNameResult(StringValue.of("nan-str"), XPathConstants.NUMBER, noDom))
        )).containsOnly(true);
        assertThatThrownBy(() -> toJaxpQNameResult(empty, null, noDom)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> toJaxpQNameResult(empty, new QName("urn:x", "bad"), noDom)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> toJaxpQNameResult(StringValue.of("x"), XPathConstants.NODE, noDom)).isInstanceOf(XPathExpressionException.class);
        assertThatThrownBy(() -> toJaxpQNameResult(Sequence.of(elem, StringValue.of("x")), XPathConstants.NODESET, noDom))
                .isInstanceOf(XPathExpressionException.class);

        assertThat(List.of(
                toTypedResult(StringValue.of("hi"), CharSequence.class, noDom).equals("hi"), toTypedResult(BooleanValue.TRUE, boolean.class, noDom),
                toTypedResult(DoubleValue.of(3.5), double.class, noDom) == 3.5, toTypedResult(FloatValue.of(2.5f), float.class, noDom) == 2.5f,
                toTypedResult(IntegerValue.of(7), int.class, noDom) == 7, toTypedResult(BigIntegerValue.of(BigInteger.valueOf(88)), long.class, noDom) == 88L,
                toTypedResult(DoubleValue.of(9.9), long.class, noDom) == 9L, toTypedResult(StringValue.of("12"), int.class, noDom) == 12,
                toTypedResult(DecimalValue.of(new BigDecimal("1.5")), BigDecimal.class, noDom).compareTo(new BigDecimal("1.5")) == 0,
                toTypedResult(IntegerValue.of(5), BigDecimal.class, noDom).compareTo(BigDecimal.valueOf(5)) == 0,
                toTypedResult(StringValue.of("2.5"), BigDecimal.class, noDom).compareTo(new BigDecimal("2.5")) == 0,
                toTypedResult(IntegerValue.of(5), BigInteger.class, noDom).equals(BigInteger.valueOf(5)),
                toTypedResult(StringValue.of("99"), BigInteger.class, noDom).equals(BigInteger.valueOf(99)),
                Double.isNaN(toTypedResult(empty, Number.class, noDom).doubleValue()),
                toTypedResult(BigIntegerValue.of(BigInteger.TEN), Number.class, noDom).equals(BigInteger.TEN),
                toTypedResult(DecimalValue.of(BigDecimal.ONE), Number.class, noDom).equals(BigDecimal.ONE),
                toTypedResult(FloatValue.of(1.5f), Number.class, noDom).equals(1.5f), toTypedResult(DoubleValue.of(2.5), Number.class, noDom).equals(2.5),
                toTypedResult(StringValue.of("4.5"), Number.class, noDom).equals(4.5), toTypedResult(elem, Node.class, noDom) instanceof Element,
                toTypedResult(elem, XPathNodes.class, noDom).size() == 1, toTypedResult(null, Sequence.class, noDom).isEmpty(),
                toTypedResult(empty, Item.class, noDom) == null, toTypedResult(BooleanValue.FALSE, Object.class, noDom).equals(false),
                toTypedResult(StringValue.of("x"), XPathEvaluationResult.class, noDom).type() == XPathResultType.STRING,
                toEvaluationResult(null, noDom).type() == XPathResultType.NODESET,
                toEvaluationResult(Sequence.of(elem, StringValue.of("a")), noDom).type() == XPathResultType.ANY
        )).containsOnly(true);
        List<?> emptyList = toTypedResult(empty, List.class, noDom);
        Map<?, ?> emptyMap = toTypedResult(empty, Map.class, noDom);
        List<?> arrList = toTypedResult(ArrayItem.of(IntegerValue.of(1), Sequence.empty()), List.class, noDom);
        MapItem mapItem = MapItem.builder().put(StringValue.of("k"), Sequence.of(IntegerValue.of(1), IntegerValue.of(2))).build();
        Map<?, ?> javaMap = toTypedResult(mapItem, Map.class, noDom);
        assertThat(List.of(emptyList.isEmpty(), emptyMap.isEmpty(), List.of(1.0, "a").size() == 2,
                arrList.size() == 2 && arrList.get(1) == null, List.of(1.0, 2.0).equals(javaMap.get("k")))).containsOnly(true);

        assertThatThrownBy(() -> toTypedResult(empty, null, noDom)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> toTypedResult(empty, UUID.class, noDom)).isInstanceOf(IllegalArgumentException.class);
        for (Class<?> c : List.of(Integer.class, BigDecimal.class, BigInteger.class)) {
            assertThatThrownBy(() -> toTypedResult(empty, c, noDom)).isInstanceOf(XPathExpressionException.class);
            assertThatThrownBy(() -> toTypedResult(StringValue.of("bad"), c, noDom)).isInstanceOf(XPathExpressionException.class);
        }
        assertThatThrownBy(() -> toTypedResult(Sequence.of(IntegerValue.of(1), IntegerValue.of(2)), Item.class, noDom))
                .isInstanceOf(XPathExpressionException.class);
        assertThatThrownBy(() -> toTypedResult(StringValue.of("x"), Map.class, noDom)).isInstanceOf(XPathExpressionException.class);

        assertThat(toXPathFunctionArgs(null, noDom)).isEmpty();
        List<Object> fnArgs = toXPathFunctionArgs(List.of(
                empty, elem, Sequence.of(elem, elem), BooleanValue.TRUE, mapItem, ArrayItem.of(StringValue.of("z")),
                Sequence.of(IntegerValue.of(1), StringValue.of("a"))), noDom);
        assertThat(List.of(fnArgs.get(0) == null, fnArgs.get(1) instanceof Node, fnArgs.get(2) instanceof NodeList,
                Boolean.TRUE.equals(fnArgs.get(3)), fnArgs.get(4) instanceof Map, fnArgs.get(5) instanceof List,
                List.of(1.0, "a").equals(fnArgs.get(6)))).containsOnly(true);

        Document dom = parseDom("<r><c/></r>");
        for (Object nodeObj : List.of(store, DagnyDomNode.wrap(store, store.getDocumentElement()), dom.getDocumentElement())) {
            assertThat(toSequence(nodeObj, pool).head()).isInstanceOf(NodeItem.class);
        }
        assertThat(List.of(
                toSequence(null, pool).isEmpty(), toSequence(DagnyDomNodeList.EMPTY, pool).isEmpty(), toSequence(List.of(), pool).isEmpty(),
                toSequence(dom.getElementsByTagName("c"), pool).size() == 1, toSequence(new Object[]{"a", 2}, pool).size() == 2,
                toSequence(Map.of("k", "v"), pool).head() instanceof MapItem, toSequence(IntegerValue.of(3), pool).equals(IntegerValue.of(3)),
                toSequence(true, pool).equals(BooleanValue.TRUE), toSequence((short) 4, pool).equals(IntegerValue.of(4)),
                toSequence((byte) 2, pool).equals(IntegerValue.of(2)), toSequence(5L, pool).equals(IntegerValue.of(5)),
                toSequence(BigInteger.TWO, pool).equals(BigIntegerValue.of(BigInteger.TWO)),
                toSequence(BigDecimal.TEN, pool).equals(DecimalValue.of(BigDecimal.TEN)),
                toSequence(1.5f, pool).equals(FloatValue.of(1.5f)), toSequence(2.5d, pool).equals(DoubleValue.of(2.5d)),
                toSequence(new AtomicInteger(11), pool).equals(DoubleValue.of(11.0)),
                "00000000-0000-0000-0000-000000000001".equals(toSequence(UUID.fromString("00000000-0000-0000-0000-000000000001"), pool).head().stringValue())
        )).containsOnly(true);
    }

    @Test
    void testDomBridgeAllNodeKindsWhitespaceAndToInputSource() throws Exception {
        NamePool pool = newPool();
        Document dom = parseDom("""
                <outer xmlns="urn:def" xmlns:p="urn:p">
                  <inner p:a="1" xml:space="preserve">  kept  </inner>
                  <strip xml:space="default">   </strip>
                  <mix>  text  </mix><noNs xmlns=""/><!-- c --><?pi d?>
                </outer>
                """);
        dom.setDocumentURI("file:///test.xml");
        dom.getElementsByTagNameNS("urn:def", "mix").item(0).appendChild(dom.createCDATASection("cd"));

        assertThat(DagnyDomBridge.fromDomNode(null, pool, null, "mem://empty").store().getDocumentUri()).isEqualTo("mem://empty");
        WhitespaceFilter stripAll = (uri, local) -> true;
        DomLoadedStore loaded = DagnyDomBridge.fromDomNode(dom, pool, stripAll, null);
        assertThat(loaded.store().getDocumentUri()).isEqualTo("file:///test.xml");
        Element inner = (Element) dom.getElementsByTagNameNS("urn:def", "inner").item(0);
        assertThat(DagnyDomBridge.fromDomDocument(inner, pool, null, "mem://inner").store().getDocumentElement()).isGreaterThanOrEqualTo(0);

        Attr detAttr = dom.createAttributeNS("urn:a", "a:x");
        detAttr.setValue("v");
        for (Node n : List.of(dom.createElementNS("urn:e", "e:solo"), detAttr,
                dom.createComment("cm"), dom.createProcessingInstruction("t", "d"), dom.createTextNode("txt"))) {
            assertThat(DagnyDomBridge.fromDomNode(n, pool).store().nodeCount()).isGreaterThan(0);
            if (!(n instanceof Attr)) {
                assertThat(DagnyDomBridge.fromDomDocument(n, pool, null, null).store().getDocumentNode()).isGreaterThanOrEqualTo(0);
            }
        }
        assertThat(DagnyDomBridge.toInputSource(new DOMSource(dom), pool).getSystemId()).isEqualTo("file:///test.xml");
        assertThat(DagnyDomBridge.toInputSource(new DOMSource(null, "file:///only.xml"), pool).getSystemId()).isEqualTo("file:///only.xml");
        assertThatThrownBy(() -> DagnyDomBridge.toInputSource(new DOMSource(), pool)).isInstanceOf(IllegalArgumentException.class);
        assertThat(DagnyDomBridge.toDomNode(loaded.store(), loaded.contextNodeId(), loaded.nodeIdToDom())).isSameAs(dom);
        assertThat(DagnyDomBridge.toDomNode(loaded.store(), loaded.contextNodeId(), null)).isInstanceOf(DagnyDomDocument.class);
    }

    @Test
    void testDomAdapterFullTraversalMetadataNodeListAndReadOnlyGuards() throws Exception {
        NamePool pool = newPool();
        FlatNodeStore store = loadStore(XML, pool);
        FlatNodeStore otherStore = loadStore("<other/>", pool);
        Document doc = (Document) DagnyDomNode.wrap(store, store.getDocumentNode());
        assertThat(List.of(DagnyDomNode.wrap(null, 0) == null, DagnyDomNode.wrap(store, -1) == null,
                doc.getNodeType() == Node.DOCUMENT_NODE, "#document".equals(doc.getNodeName()), doc.getNodeValue() == null,
                doc.getDoctype() == null, doc.getImplementation() == null, doc.getElementById("r1") == null,
                doc.getInputEncoding() == null, doc.getXmlEncoding() == null, !doc.getXmlStandalone(),
                "1.0".equals(doc.getXmlVersion()), !doc.getStrictErrorChecking(), doc.getDomConfig() == null,
                doc.getElementsByTagName("*").getLength() == 4, doc.getElementsByTagNameNS("*", "item").getLength() == 2,
                doc.getElementsByTagNameNS(null, "empty").getLength() == 1)).containsOnly(true);
        doc.setStrictErrorChecking(true);
        doc.normalizeDocument();

        Element root = doc.getDocumentElement();
        Element firstItem = (Element) root.getElementsByTagName("item").item(0);
        Element nsItem = (Element) root.getElementsByTagNameNS("urn:ns", "item").item(0);
        Element emptyEl = (Element) root.getElementsByTagName("empty").item(0);

        assertThat(List.of(firstItem.getParentNode().equals(root), root.getFirstChild() != null, root.getLastChild() != null,
                firstItem.getPreviousSibling() != null, firstItem.getNextSibling() != null, root.hasChildNodes(),
                !emptyEl.hasChildNodes(), !emptyEl.hasAttributes(), emptyEl.getAttributes().getLength() == 0,
                root.hasAttributes(), root.getAttributeNode("missing") == null,
                "v".equals(root.getAttributeNodeNS("urn:ns", "k").getValue()), root.getAttributeNodeNS("urn:ns", "missing") == null,
                "urn:ns".equals(nsItem.getNamespaceURI()), "ns".equals(nsItem.getPrefix()), "item".equals(nsItem.getLocalName()),
                "first".equals(firstItem.getTextContent()), root.compareDocumentPosition(root) == 0,
                firstItem.compareDocumentPosition(nsItem) == Node.DOCUMENT_POSITION_FOLLOWING,
                nsItem.compareDocumentPosition(firstItem) == Node.DOCUMENT_POSITION_PRECEDING,
                root.compareDocumentPosition(DagnyDomNode.wrap(otherStore, 0)) == Node.DOCUMENT_POSITION_DISCONNECTED,
                root.isEqualNode(doc.getDocumentElement()), root.hashCode() == doc.getDocumentElement().hashCode(),
                root.getSchemaTypeInfo() == null, root.getNamespaceURI() == null, root.getPrefix() == null,
                !root.isSupported("Core", "2.0"), root.lookupPrefix("urn:ns") == null, !root.isDefaultNamespace("urn:ns"),
                root.lookupNamespaceURI("ns") == null, root.getFeature("x", "1") == null, root.getUserData("k") == null,
                root.getBaseURI() == null)).containsOnly(true);
        root.normalize();

        Attr attr = root.getAttributeNode("id");
        assertThat(List.of(attr.getNodeType() == Node.ATTRIBUTE_NODE, "id".equals(attr.getName()), attr.getSpecified(),
                attr.getParentNode() == null, attr.getChildNodes().getLength() == 0, attr.getFirstChild() == null,
                attr.getLastChild() == null, attr.getPreviousSibling() == null, attr.getNextSibling() == null,
                attr.getAttributes() == null, attr.getSchemaTypeInfo() == null, !attr.isId())).containsOnly(true);

        Text text = (Text) firstItem.getFirstChild();
        assertThat(List.of(text.getNodeType() == Node.TEXT_NODE, "#text".equals(text.getNodeName()), "first".equals(text.getData()),
                text.getLength() == 5, "irs".equals(text.substringData(1, 3)), !text.isElementContentWhitespace(),
                text.getNamespaceURI() == null, text.getPrefix() == null, text.getLocalName() == null)).containsOnly(true);

        Comment comment = null;
        ProcessingInstruction pi = null;
        for (int i = 0; i < root.getChildNodes().getLength(); i++) {
            Node ch = root.getChildNodes().item(i);
            if (ch instanceof Comment cc) comment = cc;
            if (ch instanceof ProcessingInstruction pp) pi = pp;
        }
        Comment c = comment;
        ProcessingInstruction p = pi;
        assertThat(c).isNotNull();
        assertThat(p).isNotNull();
        assertThat(List.of("#comment".equals(c.getNodeName()), c.getLength() > 0, !c.substringData(0, 2).isEmpty(),
                p.getNodeType() == Node.PROCESSING_INSTRUCTION_NODE, "pi".equals(p.getTarget()), "target-data".equals(p.getData())))
                .containsOnly(true);

        NamedNodeMap attrMap = root.getAttributes();
        assertThat(List.of(attrMap.getLength() == 2, attrMap.item(0) != null, attrMap.item(99) == null,
                attrMap.getNamedItem("missing") == null, attrMap.getNamedItemNS("", "id") != null,
                attrMap.getNamedItemNS("urn:ns", "missing") == null)).containsOnly(true);

        DagnyDomNodeList list = new DagnyDomNodeList(List.of(firstItem, nsItem));
        Iterator<Node> it = list.iterator();
        assertThat(List.of(list.size() == 2, list.get(0).equals(firstItem), list.item(-1) == null,
                it.next().equals(firstItem), it.next().equals(nsItem), !it.hasNext())).containsOnly(true);
        assertThatThrownBy(() -> list.get(5)).isInstanceOf(XPathException.class);
        assertThatThrownBy(it::next).isInstanceOf(NoSuchElementException.class);

        assertAllReadOnly(List.of(
                () -> attr.setValue("x"), () -> p.setData("x"),
                () -> text.setData("x"), () -> text.appendData("x"), () -> text.insertData(0, "x"),
                () -> text.deleteData(0, 1), () -> text.replaceData(0, 1, "x"), () -> text.splitText(1), () -> text.replaceWholeText("x"),
                () -> c.setData("x"), () -> c.appendData("x"), () -> c.insertData(0, "x"), () -> c.deleteData(0, 1), () -> c.replaceData(0, 1, "x"),
                () -> attrMap.setNamedItem(attr), () -> attrMap.removeNamedItem("id"),
                () -> attrMap.setNamedItemNS(attr), () -> attrMap.removeNamedItemNS("urn:ns", "k"),
                () -> doc.setXmlStandalone(true), () -> doc.setXmlVersion("1.1"), () -> doc.setDocumentURI("x"),
                () -> doc.adoptNode(root), () -> doc.importNode(root, true), () -> doc.createDocumentFragment(),
                () -> doc.createTextNode("a"), () -> doc.createComment("a"), () -> doc.createCDATASection("a"),
                () -> doc.createProcessingInstruction("a", "b"), () -> doc.createAttribute("a"), () -> doc.createEntityReference("a"),
                () -> doc.createElementNS("u", "a"), () -> doc.createAttributeNS("u", "a"), () -> doc.renameNode(root, "u", "a"),
                () -> root.removeAttribute("id"), () -> root.setAttributeNode(attr), () -> root.removeAttributeNode(attr),
                () -> root.setAttributeNS("u", "a", "b"), () -> root.removeAttributeNS("u", "a"), () -> root.setAttributeNodeNS(attr),
                () -> root.setIdAttribute("id", true), () -> root.setIdAttributeNS("u", "a", true), () -> root.setIdAttributeNode(attr, true),
                () -> root.setNodeValue("x"), () -> root.insertBefore(firstItem, nsItem), () -> root.replaceChild(firstItem, nsItem),
                () -> root.removeChild(firstItem), () -> root.appendChild(firstItem), () -> root.cloneNode(true),
                () -> root.setPrefix("p"), () -> root.setUserData("k", "v", null)
        ));
    }

    @Test
    void testCompilerNamespacesVariablesFunctionsSecureProcessingAndAstWalk(@TempDir Path tempDir) throws Exception {
        DagnyXPathFactory factory = new DagnyXPathFactory();
        assertThatThrownBy(() -> factory.setFeature(null, true)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> factory.getFeature(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> factory.setFeature("urn:bad", true)).isInstanceOf(XPathFactoryConfigurationException.class);

        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        Path f = tempDir.resolve("sec.xml");
        Files.writeString(f, "<a/>", StandardCharsets.UTF_8);
        assertThatThrownBy(() -> factory.newXPath().evaluate("/a", new InputSource(f.toUri().toASCIIString())))
                .isInstanceOf(XPathExpressionException.class);

        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(new NamespaceContext() {
            @Override public String getNamespaceURI(String p) {
                return switch (p) { case "ns" -> "urn:ns"; case "v" -> "urn:vars"; default -> XMLConstants.NULL_NS_URI; };
            }
            @Override public String getPrefix(String u) { return null; }
            @Override public Iterator<String> getPrefixes(String u) { return List.<String>of().iterator(); }
        });
        xpath.setXPathVariableResolver(q -> switch (q.getLocalPart()) {
            case "x" -> 10; case "y" -> 2; case "k" -> "a"; default -> null;
        });
        xpath.setXPathFunctionResolver((q, arity) -> {
            if ("fail".equals(q.getLocalPart()) && arity == 0) return args -> { throw new XPathFunctionException("boom"); };
            if ("addOne".equals(q.getLocalPart()) && arity == 1) return args -> ((Number) args.getFirst()).doubleValue() + 1;
            return null;
        });

        String complex = """
                (for $i in (1, $y) return $i + $v:x)[. gt 10][1]
                + (let $t := $v:x return if ($t gt 0) then -$y + (map { $k: $t })?($k) else 0)
                + (if (some $s in (1, 2) satisfies $s = $y) then [$v:x, $y](1) else 0)
                + ((function($p) { ($p ! (. + 1)) cast as xs:integer })($y))
                + (if (($v:x castable as xs:integer) and ($v:x treat as xs:integer instance of xs:integer)) then 1 else 0)
                + ($y => ns:addOne())
                """;
        assertThat(xpath.evaluateExpression(complex, (Object) null, Integer.class)).isEqualTo(36);
        assertThat(xpath.evaluateExpression("count(/root/ns:item[@num = string($y)])", new InputSource(new StringReader(XML)), Integer.class))
                .isEqualTo(1);
        assertThat(xpath.evaluateExpression("/root/ns:item", new InputSource(new StringReader(XML))).type())
                .isEqualTo(XPathResultType.NODESET);
        assertThatThrownBy(() -> xpath.evaluate("ns:fail()", (Object) null, XPathConstants.STRING)).isInstanceOf(XPathExpressionException.class);
        assertThatThrownBy(() -> DagnyXPathCompiler.compile(null, null, null, null, newPool())).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DagnyXPathFactory().newXPath().evaluate("$unbound", (Object) null, XPathConstants.STRING))
                .isInstanceOf(XPathExpressionException.class);
    }
}

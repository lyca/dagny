// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamSource;
import javax.xml.xpath.XPath;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathEvaluationResult;
import javax.xml.xpath.XPathEvaluationResult.XPathResultType;
import javax.xml.xpath.XPathExpression;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathFactory;
import javax.xml.xpath.XPathFactoryConfigurationException;
import javax.xml.xpath.XPathFunction;
import javax.xml.xpath.XPathFunctionException;
import javax.xml.xpath.XPathNodes;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DagnyXPathFactoryTest {

    private static final String SAMPLE_XML = """
            <catalog xmlns:bk="urn:example:books">
                <bk:book id="b1" lang="de">
                    <bk:title>Dagný Kompilator</bk:title>
                    <bk:price>39.90</bk:price>
                </bk:book>
                <bk:book id="b2" lang="en">
                    <bk:title>XPath 3.1 Guide</bk:title>
                    <bk:price>24.50</bk:price>
                </bk:book>
            </catalog>
            """;

    @Test
    void testServiceLoaderDiscoveryAndObjectModels() throws Exception {
        XPathFactory discovered = XPathFactory.newInstance();
        assertThat(discovered).isInstanceOf(DagnyXPathFactory.class);

        XPathFactory nativeModel = XPathFactory.newInstance(DagnyXPathFactory.DAGNY_OBJECT_MODEL_URI);
        assertThat(nativeModel).isInstanceOf(DagnyXPathFactory.class);

        XPathFactory explicit = XPathFactory.newInstance(
                XPathFactory.DEFAULT_OBJECT_MODEL_URI,
                DagnyXPathFactory.class.getName(),
                DagnyXPathFactory.class.getClassLoader()
        );
        assertThat(explicit).isInstanceOf(DagnyXPathFactory.class);
        assertThat(ServiceLoader.load(XPathFactory.class).stream().map(ServiceLoader.Provider::type))
                .contains(DagnyXPathFactory.class);

        assertThat(discovered.isObjectModelSupported(XPathFactory.DEFAULT_OBJECT_MODEL_URI)).isTrue();
        assertThat(discovered.isObjectModelSupported(DagnyXPathFactory.DAGNY_OBJECT_MODEL_URI)).isTrue();
        assertThat(discovered.isObjectModelSupported("urn:unsupported:model")).isFalse();
        assertThatThrownBy(() -> discovered.isObjectModelSupported(""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> discovered.isObjectModelSupported(null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void testFeaturesResetAndNamePool() throws Exception {
        NamePool pool = new NamePool();
        DagnyXPathFactory factory = new DagnyXPathFactory(pool);
        assertThat(factory.getNamePool()).isSameAs(pool);

        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isFalse();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        assertThat(factory.getFeature(XMLConstants.FEATURE_SECURE_PROCESSING)).isTrue();
        assertThatThrownBy(() -> factory.setFeature("urn:unknown:feature", true))
                .isInstanceOf(XPathFactoryConfigurationException.class);
        assertThatThrownBy(() -> factory.getFeature("urn:unknown:feature"))
                .isInstanceOf(XPathFactoryConfigurationException.class);

        factory.setXPathVariableResolver(q -> 10);
        factory.setXPathFunctionResolver((q, a) -> args -> 99);

        XPath xpath = factory.newXPath();
        assertThat(xpath.getXPathVariableResolver()).isNotNull();
        assertThat(xpath.getXPathFunctionResolver()).isNotNull();
        xpath.setNamespaceContext(simpleNs("bk", "urn:example:books"));
        assertThat(xpath.getNamespaceContext()).isNotNull();

        xpath.reset();
        assertThat(xpath.getNamespaceContext()).isNull();
        assertThat(xpath.getXPathVariableResolver()).isNotNull();
        assertThat(xpath.evaluate("$v + 5", (Object) null, XPathConstants.NUMBER)).isEqualTo(15.0);
    }

    @Test
    void testNamespaceContextAndErrorHandling() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(simpleNs("bk", "urn:example:books"));

        FlatNodeStore store = loadStore(SAMPLE_XML);
        String firstTitle = xpath.evaluate("/catalog/bk:book[@id='b1']/bk:title", store);
        assertThat(firstTitle).isEqualTo("Dagný Kompilator");

        assertThat(xpath.evaluate("math:sqrt(16)", (Object) null, XPathConstants.NUMBER)).isEqualTo(4.0);

        assertThatThrownBy(() -> xpath.compile("/catalog/unknown:book"))
                .isInstanceOf(XPathExpressionException.class);
        assertThatThrownBy(() -> xpath.compile("1 + * 2"))
                .isInstanceOf(XPathExpressionException.class);
    }

    @Test
    void testVariableResolverAndUnboundVariableBehavior() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(simpleNs("tax", "urn:example:tax", "bk", "urn:example:books"));
        xpath.setXPathVariableResolver(qname -> switch (qname.getLocalPart()) {
            case "rate" -> "urn:example:tax".equals(qname.getNamespaceURI()) ? 1.19 : null;
            case "discount" -> 5;
            case "tags" -> List.of("a", "b", "c");
            case "cfg" -> Map.of("currency", "EUR", "min", 10);
            default -> null;
        });

        FlatNodeStore store = loadStore(SAMPLE_XML);
        Double gross = xpath.evaluateExpression(
                "number(/catalog/bk:book[@id='b1']/bk:price) * $tax:rate - $discount",
                store,
                Double.class
        );
        assertThat(gross).isCloseTo(39.90 * 1.19 - 5.0, org.assertj.core.data.Offset.offset(1e-6));

        assertThat(xpath.evaluateExpression("string-join($tags, '-')", (Object) null, String.class))
                .isEqualTo("a-b-c");
        assertThat(xpath.evaluateExpression("$cfg?currency", (Object) null, String.class))
                .isEqualTo("EUR");

        // Locally bound variables must not hit external resolver
        assertThat(xpath.evaluateExpression("let $local := 7 return $local * 6", (Object) null, Integer.class))
                .isEqualTo(42);

        // Unresolved variable throws at evaluate time
        XPathExpression missing = xpath.compile("$missing + 1");
        assertThatThrownBy(() -> missing.evaluate((Object) null, XPathConstants.NUMBER))
                .isInstanceOf(XPathExpressionException.class);
    }

    @Test
    void testFunctionResolverDirectArrowAndDomIdentity() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(simpleNs("ext", "urn:example:ext"));
        xpath.setXPathFunctionResolver((qname, arity) -> {
            if (!"urn:example:ext".equals(qname.getNamespaceURI())) {
                return null;
            }
            if ("square".equals(qname.getLocalPart()) && arity == 1) {
                return (XPathFunction) args -> {
                    double v = ((Number) args.getFirst()).doubleValue();
                    return v * v;
                };
            }
            if ("wrap".equals(qname.getLocalPart()) && arity == 2) {
                return (XPathFunction) args -> "[" + args.get(1) + ":" + args.get(0) + "]";
            }
            if ("nodeTag".equals(qname.getLocalPart()) && arity == 1) {
                return (XPathFunction) args -> {
                    if (!(args.getFirst() instanceof Node n)) {
                        throw new XPathFunctionException("Expected DOM Node");
                    }
                    return n.getNodeName() + "=" + n.getTextContent().trim();
                };
            }
            return null;
        });

        assertThat(xpath.evaluateExpression("ext:square(9)", (Object) null, Double.class)).isEqualTo(81.0);
        assertThat(xpath.evaluateExpression("'hello' => upper-case() => ext:wrap('EM')", (Object) null, String.class))
                .isEqualTo("[EM:HELLO]");

        Document dom = parseDom("<root><item>ok</item></root>");
        assertThat(xpath.evaluate("ext:nodeTag(/root/item)", dom)).isEqualTo("item=ok");
    }

    @Test
    void testAllXPathConstantsAndTypedEvaluationResults() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(simpleNs("bk", "urn:example:books"));
        FlatNodeStore store = loadStore(SAMPLE_XML);

        assertThat(xpath.evaluate("count(/catalog/bk:book)", store, XPathConstants.STRING)).isEqualTo("2");
        assertThat(xpath.evaluate("count(/catalog/bk:book)", store, XPathConstants.NUMBER)).isEqualTo(2.0);
        assertThat(xpath.evaluate("exists(/catalog/bk:book)", store, XPathConstants.BOOLEAN)).isEqualTo(true);
        assertThat(xpath.evaluate("exists(/catalog/bk:none)", store, XPathConstants.BOOLEAN)).isEqualTo(false);

        Object nodeObj = xpath.evaluate("/catalog/bk:book[1]/bk:title", store, XPathConstants.NODE);
        assertThat(nodeObj).isInstanceOf(Node.class);
        assertThat(((Node) nodeObj).getTextContent()).isEqualTo("Dagný Kompilator");
        assertThat(xpath.evaluate("/catalog/bk:none", store, XPathConstants.NODE)).isNull();

        NodeList books = (NodeList) xpath.evaluate("/catalog/bk:book", store, XPathConstants.NODESET);
        assertThat(books.getLength()).isEqualTo(2);
        assertThat(books).isInstanceOf(XPathNodes.class);
        assertThat(((XPathNodes) books).size()).isEqualTo(2);

        // Typed Java 9+ evaluateExpression overloads
        assertThat(xpath.evaluateExpression("10 + 32", (Object) null, Integer.class)).isEqualTo(42);
        assertThat(xpath.evaluateExpression("10000000000", (Object) null, Long.class)).isEqualTo(10_000_000_000L);
        assertThat(xpath.evaluateExpression("12.34", (Object) null, BigDecimal.class))
                .isEqualByComparingTo("12.34");
        assertThat(xpath.evaluateExpression("98765432109876543210", (Object) null, BigInteger.class))
                .isEqualTo(new BigInteger("98765432109876543210"));
        assertThat(xpath.evaluateExpression("42", (Object) null, Number.class)).isEqualTo(42L);
        assertThat(xpath.evaluateExpression("true()", (Object) null, Boolean.class)).isTrue();
        List<?> idStrings = xpath.evaluateExpression("/catalog/bk:book/@id/string()", store, List.class);
        assertThat(idStrings.toArray()).containsExactly("b1", "b2");
        List<?> idNodes = xpath.evaluateExpression("/catalog/bk:book/@id", store, List.class);
        assertThat(idNodes.stream().map(n -> ((Node) n).getNodeValue()).toList())
                .containsExactly("b1", "b2");
        assertThat(xpath.evaluateExpression("'abc'", (Object) null, Item.class))
                .isEqualTo(StringValue.of("abc"));

        Sequence seq = xpath.evaluateExpression("1 to 4", (Object) null, Sequence.class);
        assertThat(seq.size()).isEqualTo(4);

        // Untyped XPathEvaluationResult
        XPathEvaluationResult<?> nodeRes = xpath.evaluateExpression("/catalog/bk:book", store);
        assertThat(nodeRes.type()).isEqualTo(XPathResultType.NODESET);
        assertThat(((XPathNodes) nodeRes.value()).size()).isEqualTo(2);

        assertThat(xpath.evaluateExpression("1 + 2", (Object) null).type()).isEqualTo(XPathResultType.NUMBER);
        assertThat(xpath.evaluateExpression("'hi'", (Object) null).type()).isEqualTo(XPathResultType.STRING);
        assertThat(xpath.evaluateExpression("false()", (Object) null).type()).isEqualTo(XPathResultType.BOOLEAN);
        assertThat(xpath.evaluateExpression("1 to 3", (Object) null).type()).isEqualTo(XPathResultType.ANY);
    }

    @Test
    void testXPath31MapsArraysHofArrowAndJson() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();

        assertThat(xpath.evaluateExpression("map{'a': 1, 'b': 2}?a", (Object) null, Integer.class))
                .isEqualTo(1);
        assertThat(xpath.evaluateExpression("[10, 20, 30](2)", (Object) null, Integer.class))
                .isEqualTo(20);
        List<?> squares = xpath.evaluateExpression("for-each(1 to 3, function($x) { $x * $x })", (Object) null, List.class);
        assertThat(squares.toArray()).containsExactly(1.0, 4.0, 9.0);
        assertThat(xpath.evaluate("'hello' => upper-case()", (Object) null))
                .isEqualTo("HELLO");
        assertThat(xpath.evaluateExpression("parse-json('{\"k\":42,\"arr\":[7,8]}')?k", (Object) null, Integer.class))
                .isEqualTo(42);
        Map<?, ?> mapRes = xpath.evaluateExpression("map{'x': 10, 'y': 'ok'}", (Object) null, Map.class);
        assertThat(mapRes).hasSize(2);
        assertThat(mapRes.get("x")).isEqualTo(10.0);
        assertThat(mapRes.get("y")).isEqualTo("ok");
    }

    @Test
    void testSupportedInputRepresentationsAndZeroCopy() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        String xml = "<doc><val>dagny</val></doc>";

        // InputSource (Reader + InputStream)
        assertThat(xpath.evaluate("/doc/val", new InputSource(new StringReader(xml)))).isEqualTo("dagny");
        assertThat(xpath.evaluate("/doc/val", new InputSource(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))))
                .isEqualTo("dagny");

        // JAXP Source implementations
        assertThat(xpath.evaluate("/doc/val", new StreamSource(new StringReader(xml)))).isEqualTo("dagny");
        assertThat(xpath.evaluate("/doc/val", new SAXSource(new InputSource(new StringReader(xml))))).isEqualTo("dagny");

        Document dom = parseDom(xml);
        assertThat(xpath.evaluate("/doc/val", new DOMSource(dom))).isEqualTo("dagny");

        // Original DOM node identity preserved on return
        Node expectedValNode = dom.getElementsByTagName("val").item(0);
        Node actualValNode = (Node) xpath.evaluate("/doc/val", dom, XPathConstants.NODE);
        assertThat(actualValNode).isSameAs(expectedValNode);

        // Reader & InputStream directly
        assertThat(xpath.evaluate("/doc/val", new StringReader(xml))).isEqualTo("dagny");
        assertThat(xpath.evaluate("/doc/val", new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8))))
                .isEqualTo("dagny");

        // Native Dagny zero-copy NodeStore / NodeItem / Item / Sequence
        FlatNodeStore store = loadStore(xml);
        int docEl = store.getDocumentElement();
        DagnyXPathExpression expr = (DagnyXPathExpression) xpath.compile("val/string()");
        assertThat(expr.evaluateSequence(NodeItem.of(store, docEl)).head().stringValue()).isEqualTo("dagny");
        assertThat(xpath.evaluateExpression(". * 2", de.lyca.dagny.runtime.xdm.IntegerValue.of(21), Integer.class))
                .isEqualTo(42);
        assertThat(xpath.evaluateExpression(". || '!'", (Object) Sequence.of(StringValue.of("hi")), String.class))
                .isEqualTo("hi!");
    }

    @Test
    void testConcurrentThreadSafeEvaluationOnSharedStore() throws Exception {
        XPath xpath = new DagnyXPathFactory().newXPath();
        xpath.setNamespaceContext(simpleNs("bk", "urn:example:books"));
        XPathExpression compiled = xpath.compile("sum(/catalog/bk:book/bk:price)");

        FlatNodeStore sharedStore = loadStore(SAMPLE_XML);
        int threads = 16;
        CyclicBarrier barrier = new CyclicBarrier(threads);
        List<Future<Double>> futures = new ArrayList<>();

        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < threads; i++) {
                futures.add(exec.submit(() -> {
                    barrier.await();
                    for (int iter = 0; iter < 50; iter++) {
                        Double sum = compiled.evaluateExpression(sharedStore, Double.class);
                        if (Math.abs(sum - 64.40) > 1e-6) {
                            throw new AssertionError("Unexpected sum: " + sum);
                        }
                    }
                    assertThat(Controller.current()).isNull();
                    return compiled.evaluateExpression(sharedStore, Double.class);
                }));
            }
            for (Future<Double> f : futures) {
                assertThat(f.get()).isCloseTo(64.40, org.assertj.core.data.Offset.offset(1e-6));
            }
        }
        assertThat(Controller.current()).isNull();
    }

    private static FlatNodeStore loadStore(String xml) throws Exception {
        return new XmlTreeLoader(NamePool.getDefault().createChildPool()).load(new StringReader(xml));
    }

    private static Document parseDom(String xml) throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        return dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
    }

    private static NamespaceContext simpleNs(String... prefixUriPairs) {
        return new NamespaceContext() {
            @Override
            public String getNamespaceURI(String prefix) {
                for (int i = 0; i + 1 < prefixUriPairs.length; i += 2) {
                    if (prefixUriPairs[i].equals(prefix)) {
                        return prefixUriPairs[i + 1];
                    }
                }
                return XMLConstants.NULL_NS_URI;
            }

            @Override
            public String getPrefix(String namespaceURI) {
                for (int i = 0; i + 1 < prefixUriPairs.length; i += 2) {
                    if (prefixUriPairs[i + 1].equals(namespaceURI)) {
                        return prefixUriPairs[i];
                    }
                }
                return null;
            }

            @Override
            public Iterator<String> getPrefixes(String namespaceURI) {
                List<String> out = new ArrayList<>();
                for (int i = 0; i + 1 < prefixUriPairs.length; i += 2) {
                    if (prefixUriPairs[i + 1].equals(namespaceURI)) {
                        out.add(prefixUriPairs[i]);
                    }
                }
                return out.iterator();
            }
        };
    }
}

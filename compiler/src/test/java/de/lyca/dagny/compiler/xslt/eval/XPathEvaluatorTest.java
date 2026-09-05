package de.lyca.dagny.compiler.xslt.eval;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;

class XPathEvaluatorTest {

    private FlatNodeStore store;

    @BeforeEach
    void setUp() throws Exception {
        String xml = """
                <catalog>
                    <item id="1" price="10">First Item</item>
                    <item id="2" price="25">Second Item Long Name</item>
                    <item id="3" price="30">Third</item>
                </catalog>
                """;
        XmlTreeLoader loader = new XmlTreeLoader();
        store = loader.load(new StringReader(xml));
    }

    @Test
    void testNumericPredicates() {
        XPathNode ast1 = XPathParser.parse("catalog/item[1]");
        Sequence res1 = XPathEvaluator.eval(ast1, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(res1).isInstanceOf(NodeSequence.class);
        assertThat(res1.size()).isEqualTo(1);
        assertThat(res1.head().stringValue()).isEqualTo("First Item");

        XPathNode astLast = XPathParser.parse("catalog/item[last()]");
        Sequence resLast = XPathEvaluator.eval(astLast, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(resLast.size()).isEqualTo(1);
        assertThat(resLast.head().stringValue()).isEqualTo("Third");
    }

    @Test
    void testPositionAndComparisonPredicates() {
        XPathNode ast = XPathParser.parse("catalog/item[position() > 1 and @price >= 25]");
        Sequence res = XPathEvaluator.eval(ast, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(res.size()).isEqualTo(2);
    }

    @Test
    void testStandardFunctions() {
        XPathNode countAst = XPathParser.parse("count(catalog/item)");
        Sequence countRes = XPathEvaluator.eval(countAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(countRes.head().stringValue()).isEqualTo("3");

        XPathNode notAst = XPathParser.parse("not(catalog/item[@id = '99'])");
        Sequence notRes = XPathEvaluator.eval(notAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(notRes.head().stringValue()).isEqualTo("true");

        XPathNode lengthAst = XPathParser.parse("string-length(catalog/item[1])");
        Sequence lengthRes = XPathEvaluator.eval(lengthAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(lengthRes.head().stringValue()).isEqualTo("10");

        XPathNode numberAst = XPathParser.parse("number(catalog/item[1]/@price) + 5");
        Sequence numberRes = XPathEvaluator.eval(numberAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(numberRes.head().stringValue()).isEqualTo("15.0");

        XPathNode localNameAst = XPathParser.parse("local-name(catalog/item[1])");
        Sequence localNameRes = XPathEvaluator.eval(localNameAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(localNameRes.head().stringValue()).isEqualTo("item");

        XPathNode matchesAst = XPathParser.parse("matches(catalog/item[1], '^First')");
        Sequence matchesRes = XPathEvaluator.eval(matchesAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(matchesRes.head().stringValue()).isEqualTo("true");

        XPathNode replaceAst = XPathParser.parse("replace(catalog/item[1], 'Item', 'Product')");
        Sequence replaceRes = XPathEvaluator.eval(replaceAst, store, store.getDocumentNode(), Collections.emptyMap());
        assertThat(replaceRes.head().stringValue()).isEqualTo("First Product");
    }
}

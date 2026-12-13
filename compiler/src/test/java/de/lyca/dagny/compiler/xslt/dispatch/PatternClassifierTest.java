// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PatternClassifierTest {

    private NamePool namePool;
    private Map<String, String> namespaces;

    @BeforeEach
    void setUp() {
        namePool = new NamePool();
        namespaces = Map.of(
                "d", "http://example.com/doc",
                "xlink", "http://www.w3.org/1999/xlink"
        );
    }

    private PatternClassification classify(String expr) {
        XPathNode ast = XPathParser.parse(expr, null, namespaces);
        return PatternClassifier.classify(ast, namePool);
    }

    @Test
    void testSpecificElementPattern() {
        PatternClassification c1 = classify("para");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c1.isNameSpecific()).isTrue();
        assertThat(c1.localName()).isEqualTo("para");
        assertThat(c1.fingerprint()).isEqualTo(namePool.getFingerprint("", "para"));

        PatternClassification c2 = classify("d:section");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c2.isNameSpecific()).isTrue();
        assertThat(c2.localName()).isEqualTo("section");
        assertThat(c2.uri()).isEqualTo("http://example.com/doc");
        assertThat(c2.fingerprint()).isEqualTo(namePool.getFingerprint("http://example.com/doc", "section"));

        PatternClassification c3 = classify("div/para");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c3.localName()).isEqualTo("para");

        PatternClassification c4 = classify("//para");
        assertThat(c4.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c4.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c4.localName()).isEqualTo("para");
    }

    @Test
    void testWildcardElementPattern() {
        PatternClassification c1 = classify("*");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ELEMENT_WILDCARD);
        assertThat(c1.isNameSpecific()).isFalse();

        PatternClassification c2 = classify("element()");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ELEMENT_WILDCARD);
        assertThat(c2.isNameSpecific()).isFalse();

        PatternClassification c3 = classify("div/*");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ELEMENT_WILDCARD);
        assertThat(c3.isNameSpecific()).isFalse();
    }

    @Test
    void testSpecificAttributePattern() {
        PatternClassification c1 = classify("@id");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_SPECIFIC);
        assertThat(c1.isNameSpecific()).isTrue();
        assertThat(c1.localName()).isEqualTo("id");
        assertThat(c1.fingerprint()).isEqualTo(namePool.getFingerprint("", "id"));

        PatternClassification c2 = classify("@xlink:href");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_SPECIFIC);
        assertThat(c2.isNameSpecific()).isTrue();
        assertThat(c2.localName()).isEqualTo("href");
        assertThat(c2.uri()).isEqualTo("http://www.w3.org/1999/xlink");
        assertThat(c2.fingerprint()).isEqualTo(namePool.getFingerprint("http://www.w3.org/1999/xlink", "href"));

        PatternClassification c3 = classify("book/@id");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_SPECIFIC);
        assertThat(c3.localName()).isEqualTo("id");
    }

    @Test
    void testPrefixedAndDefaultNamespaceKindTestPatterns() {
        PatternClassification el = classify("element(d:section)");
        assertThat(el.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(el.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(el.isNameSpecific()).isTrue();
        assertThat(el.uri()).isEqualTo("http://example.com/doc");
        assertThat(el.localName()).isEqualTo("section");
        assertThat(el.fingerprint()).isEqualTo(namePool.getFingerprint("http://example.com/doc", "section"));

        PatternClassification attr = classify("attribute(xlink:href)");
        assertThat(attr.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(attr.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_SPECIFIC);
        assertThat(attr.isNameSpecific()).isTrue();
        assertThat(attr.uri()).isEqualTo("http://www.w3.org/1999/xlink");
        assertThat(attr.localName()).isEqualTo("href");
        assertThat(attr.fingerprint()).isEqualTo(namePool.getFingerprint("http://www.w3.org/1999/xlink", "href"));

        PatternClassification noDefEl = PatternClassifier.classify(
                XPathParser.parse("element(foo)", null, namespaces), namePool);
        assertThat(noDefEl.uri()).isEqualTo("");
        assertThat(noDefEl.localName()).isEqualTo("foo");
        assertThat(noDefEl.fingerprint()).isEqualTo(namePool.getFingerprint("", "foo"));

        PatternClassification defNsEl = PatternClassifier.classify(
                XPathParser.parse("element(foo)", "http://example.com/default", namespaces), namePool);
        assertThat(defNsEl.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(defNsEl.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(defNsEl.isNameSpecific()).isTrue();
        assertThat(defNsEl.uri()).isEqualTo("http://example.com/default");
        assertThat(defNsEl.localName()).isEqualTo("foo");
        assertThat(defNsEl.fingerprint()).isEqualTo(namePool.getFingerprint("http://example.com/default", "foo"));

        PatternClassification defNsAttr = PatternClassifier.classify(
                XPathParser.parse("attribute(id)", "http://example.com/default", namespaces), namePool);
        assertThat(defNsAttr.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(defNsAttr.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_SPECIFIC);
        assertThat(defNsAttr.uri()).isEqualTo("");
        assertThat(defNsAttr.localName()).isEqualTo("id");
    }

    @Test
    void testWildcardAttributePattern() {
        PatternClassification c1 = classify("@*");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_WILDCARD);
        assertThat(c1.isNameSpecific()).isFalse();

        PatternClassification c2 = classify("attribute()");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_WILDCARD);
        assertThat(c2.isNameSpecific()).isFalse();

        PatternClassification c3 = classify("book/@*");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_WILDCARD);
    }

    @Test
    void testNodeKindSpecificPatterns() {
        PatternClassification doc1 = classify("/");
        assertThat(doc1.targetNodeKind()).isEqualTo(NodeKind.DOCUMENT);
        assertThat(doc1.bucketKind()).isEqualTo(BucketKind.DOCUMENT);

        PatternClassification doc2 = classify("document-node()");
        assertThat(doc2.targetNodeKind()).isEqualTo(NodeKind.DOCUMENT);
        assertThat(doc2.bucketKind()).isEqualTo(BucketKind.DOCUMENT);

        PatternClassification text1 = classify("text()");
        assertThat(text1.targetNodeKind()).isEqualTo(NodeKind.TEXT);
        assertThat(text1.bucketKind()).isEqualTo(BucketKind.TEXT);

        PatternClassification text2 = classify("p/text()");
        assertThat(text2.targetNodeKind()).isEqualTo(NodeKind.TEXT);
        assertThat(text2.bucketKind()).isEqualTo(BucketKind.TEXT);

        PatternClassification comment = classify("comment()");
        assertThat(comment.targetNodeKind()).isEqualTo(NodeKind.COMMENT);
        assertThat(comment.bucketKind()).isEqualTo(BucketKind.COMMENT);

        PatternClassification pi = classify("processing-instruction()");
        assertThat(pi.targetNodeKind()).isEqualTo(NodeKind.PROCESSING_INSTRUCTION);
        assertThat(pi.bucketKind()).isEqualTo(BucketKind.PROCESSING_INSTRUCTION);

        PatternClassification ns = classify("namespace-node()");
        assertThat(ns.targetNodeKind()).isEqualTo(NodeKind.NAMESPACE);
        assertThat(ns.bucketKind()).isEqualTo(BucketKind.NAMESPACE);

        PatternClassification anyNode = classify("node()");
        assertThat(anyNode.targetNodeKind()).isEqualTo(NodeKind.ANY);
        assertThat(anyNode.bucketKind()).isEqualTo(BucketKind.ANY_NODE);
    }

    @Test
    void testPredicateFilteredPatterns() {
        PatternClassification c1 = classify("item[1]");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c1.localName()).isEqualTo("item");

        PatternClassification c2 = classify("c[@flag='yes']");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ELEMENT_SPECIFIC);
        assertThat(c2.localName()).isEqualTo("c");

        PatternClassification c3 = classify("*[2]");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ELEMENT_WILDCARD);
    }

    @Test
    void testUnionPatterns() {
        PatternClassification c1 = classify("a | b");
        assertThat(c1.targetNodeKind()).isEqualTo(NodeKind.ELEMENT);
        assertThat(c1.bucketKind()).isEqualTo(BucketKind.ELEMENT_WILDCARD);

        PatternClassification c2 = classify("@id | @name");
        assertThat(c2.targetNodeKind()).isEqualTo(NodeKind.ATTRIBUTE);
        assertThat(c2.bucketKind()).isEqualTo(BucketKind.ATTRIBUTE_WILDCARD);

        PatternClassification c3 = classify("a | @id");
        assertThat(c3.targetNodeKind()).isEqualTo(NodeKind.ANY);
        assertThat(c3.bucketKind()).isEqualTo(BucketKind.ANY_NODE);
    }

    @Test
    void testMayMatchNamespaceNode() {
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("."))).isTrue();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse(".[local-name() = 'x']"))).isTrue();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("(a | .)"))).isTrue();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("self::node()"))).isTrue();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("namespace-node()"))).isTrue();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("root/namespace::*"))).isTrue();

        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("node()"))).isFalse();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("item[normalize-space(.) = 'x']"))).isFalse();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("/"))).isFalse();
        assertThat(PatternClassifier.mayMatchNamespaceNode(XPathParser.parse("@id"))).isFalse();
    }
}

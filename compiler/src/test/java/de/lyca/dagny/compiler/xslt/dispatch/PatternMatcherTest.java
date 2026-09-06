package de.lyca.dagny.compiler.xslt.dispatch;

import static org.assertj.core.api.Assertions.assertThat;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

class PatternMatcherTest {

    @Test
    void testDocumentNodeAndRootPredicates() throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<doc id=\"1\"><item>text</item></doc>"));
        int docNode = store.getDocumentNode();
        int docElem = store.getFirstChild(docNode);
        int itemElem = store.getFirstChild(docElem);

        var pDocNode = XPathParser.parse("document-node()");
        assertThat(PatternMatcher.matches(pDocNode, store, docNode)).isTrue();
        assertThat(PatternMatcher.matches(pDocNode, store, docElem)).isFalse();

        var pRootPred = XPathParser.parse("/doc[@id='1']");
        assertThat(PatternMatcher.matches(pRootPred, store, docElem)).isTrue();

        var pRootPredMismatch = XPathParser.parse("/doc[@id='2']");
        assertThat(PatternMatcher.matches(pRootPredMismatch, store, docElem)).isFalse();

        var pDescendant = XPathParser.parse("//item");
        assertThat(PatternMatcher.matches(pDescendant, store, itemElem)).isTrue();
        assertThat(PatternMatcher.matches(pDescendant, store, docElem)).isFalse();

        var pDocDescendant = XPathParser.parse("doc//item");
        assertThat(PatternMatcher.matches(pDocDescendant, store, itemElem)).isTrue();
    }
}

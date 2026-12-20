// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DynamicContext;
import de.lyca.dagny.runtime.transform.Executable;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class StreamingPathNavigatorAndEvaluatorTest {

    private static final String CATALOG_XML = """
            <catalog xmlns:ns="urn:test:ns" name="main">
              <section id="s1" ns:tag="alpha">
                <item id="i1" active="yes">One</item>
                <ns:item id="i2" active="no">Two</ns:item>
                <!-- note-1 -->
                <?pi-1 payload?>
                <box id="b1"><box id="b1a">nested</box></box>
              </section>
              <section id="s2" ns:tag="beta">
                <item id="i3" active="yes">Three</item>
                <extra>Four</extra>
              </section>
            </catalog>
            """;

    private static StreamContext createStreamContext(String xml) throws Exception {
        XMLInputFactory factory = XMLInputFactory.newInstance();
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true);
        XMLStreamReader reader = factory.createXMLStreamReader(new StringReader(xml));
        return new StreamContext(new StaxStreamCursor(reader));
    }

    private static Controller newController(StreamContext sCtx) {
        Controller ctrl = new Controller(Executable.empty(), DynamicContext.standard());
        ctrl.pushStreamContext(sCtx);
        return ctrl;
    }

    private static List<String> sequenceStrings(Sequence seq) {
        List<String> out = new ArrayList<>();
        if (seq == null) return out;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            out.add(it.next().stringValue());
        }
        return out;
    }

    private static String runStreamingTransform(Path tempDir, String xml, String xslt) throws Exception {
        Path input = tempDir.resolve("input.xml");
        Files.writeString(input, xml);
        FlatNodeStore dummy = new XmlTreeLoader().load(new StringReader("<dummy/>"));
        Stylesheet sheet = new XsltLoader().load(new StringReader(xslt.formatted(input.toUri().toString())));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(sheet);
        StringWriter sw = new StringWriter();
        compiled.transform(dummy, new XmlSerializer(sw));
        return sw.toString();
    }

    @Test
    void testNavigatorForwardPathsAbsoluteAndDescendant() throws Exception {
        // Multi-step forward path catalog/section/item from DOCUMENT
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            Controller ctrl = newController(sCtx);
            List<String> ids = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("catalog/section/item"),
                    (item, store, nodeId, depth) -> ids.add(item.getAttributeValue("id")));
            assertThat(ids).containsExactly("i1", "i3");
        }

        // Absolute path /catalog/section/item at root element (depth == 1)
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            Controller ctrl = newController(sCtx);
            List<String> ids = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("/catalog/section/item"),
                    (item, store, nodeId, depth) -> ids.add(item.getAttributeValue("id")));
            assertThat(ids).containsExactly("i1", "i3");
        }

        // Single-step absolute path /catalog and ContextItemExpr (.)
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            Controller ctrl = newController(sCtx);
            List<String> names = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("/catalog"),
                    (item, store, nodeId, depth) -> names.add(item.localName()));
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("."),
                    (item, store, nodeId, depth) -> names.add("dot:" + item.localName()));
            StreamingPathNavigator.INSTANCE.navigate(ctrl, null, XPathParser.parse("."),
                    (item, store, nodeId, depth) -> names.add("never"));
            assertThat(names).containsExactly("catalog", "dot:catalog");
        }

        // Descendant path //item and descendant-or-self::box
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            Controller ctrl = newController(sCtx);
            List<String> ids = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse(".//item"),
                    (item, store, nodeId, depth) -> ids.add(item.getAttributeValue("id")));
            assertThat(ids).containsExactly("i1", "i3");
        }

        // Outermost on nested boxes skips inner <box id="b1a">
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            Controller ctrl = newController(sCtx);
            List<String> boxIds = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("outermost(.//box)"),
                    (item, store, nodeId, depth) -> boxIds.add(item.getAttributeValue("id")));
            assertThat(boxIds).containsExactly("b1");
        }
    }

    @Test
    void testNavigatorWildcardsKindTestsPredicatesAttributesAndAncestors() throws Exception {
        Map<String, String> ns = Map.of("ns", "urn:test:ns");

        // Wildcards (*, ns:*, *:item) and KindTests (comment(), processing-instruction(), node())
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            sCtx.nextChildElement(1); // <section id="s1">
            Controller ctrl = newController(sCtx);
            List<String> found = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("ns:*", "", ns),
                    (item, store, nodeId, depth) -> found.add(item.localName() + "=" + item.getAttributeValue("id")));
            assertThat(found).containsExactly("item=i2");
        }

        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            sCtx.nextChildElement(1); // <section id="s1">
            Controller ctrl = newController(sCtx);
            List<String> found = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("*:item", "", ns),
                    (item, store, nodeId, depth) -> found.add(item.getAttributeValue("id")));
            assertThat(found).containsExactly("i1", "i2");
        }

        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            sCtx.nextChildElement(1); // <section id="s1">
            Controller ctrl = newController(sCtx);
            List<String> kinds = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("comment()"),
                    (item, store, nodeId, depth) -> kinds.add("comment:" + item.stringValue().trim()));
            assertThat(kinds).containsExactly("comment:note-1");
        }

        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            sCtx.nextChildElement(1); // <section id="s1">
            Controller ctrl = newController(sCtx);
            List<String> pis = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("processing-instruction()"),
                    (item, store, nodeId, depth) -> pis.add(item.localName() + ":" + item.stringValue()));
            assertThat(pis).containsExactly("pi-1:payload");
        }

        // Null selectAst navigates all child nodes
        try (StreamContext sCtx = createStreamContext("<p>a<b/>c</p>")) {
            sCtx.next(); // <p>
            Controller ctrl = newController(sCtx);
            List<Byte> kinds = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, null,
                    (item, store, nodeId, depth) -> kinds.add(item.nodeKind()));
            assertThat(kinds).containsExactly(NodeKind.TEXT, NodeKind.ELEMENT, NodeKind.TEXT);
        }

        // Attributes, Self, Ancestor, Ancestor-or-self, FilterExpr
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            sCtx.nextChildElement(1); // <section id="s1">
            sCtx.nextChildElement(2); // <item id="i1">
            Controller ctrl = newController(sCtx);
            List<String> attrs = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("@*"),
                    (item, store, nodeId, depth) -> attrs.add(item.localName() + "=" + item.stringValue()));
            assertThat(attrs).containsExactly("id=i1", "active=yes");

            List<String> self = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("self::item"),
                    (item, store, nodeId, depth) -> self.add(item.getAttributeValue("id")));
            assertThat(self).containsExactly("i1");

            List<String> ancestors = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("ancestor::*"),
                    (item, store, nodeId, depth) -> ancestors.add(item.localName()));
            assertThat(ancestors).containsExactly("catalog", "section");

            List<String> ancOrSelf = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("ancestor-or-self::*"),
                    (item, store, nodeId, depth) -> ancOrSelf.add(item.localName()));
            assertThat(ancOrSelf).containsExactly("catalog", "section", "item");
        }

        // FilterExpr with boolean predicate and positional predicate
        try (StreamContext sCtx = createStreamContext("<root><item id='1' ok='yes'/><item id='2' ok='no'/><item id='3' ok='yes'/></root>")) {
            sCtx.next(); // <root>
            Controller ctrl = newController(sCtx);
            List<String> filtered = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("(item)[@ok = 'yes'][2]"),
                    (item, store, nodeId, depth) -> filtered.add(item.getAttributeValue("id")));
            assertThat(filtered).containsExactly("3");
        }
    }

    @Test
    void testNavigatorCopyOfSnapshotDataSimpleMapAndSequenceConstructor() throws Exception {
        // copy-of(item)
        try (StreamContext sCtx = createStreamContext("<root><item id='1'>A</item><item id='2'>B</item></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> copied = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("copy-of(item)"),
                    (item, store, nodeId, depth) -> copied.add(store.getAttribute(nodeId, "", "id") + ":" + store.getStringValue(nodeId)));
            assertThat(copied).containsExactly("1:A", "2:B");
        }

        // snapshot(item) preserves ancestor spine
        try (StreamContext sCtx = createStreamContext("<root r='R'><item id='1'>A</item></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> snapped = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("snapshot(item)"),
                    (item, store, nodeId, depth) -> {
                        int parent = store.getParent(nodeId);
                        snapped.add(store.getAttribute(parent, "", "r") + "/" + store.getStringValue(nodeId));
                    });
            assertThat(snapped).containsExactly("R/A");
        }

        // data(item) atomizes streamed items into synthetic items
        try (StreamContext sCtx = createStreamContext("<root><item>X</item><item>Y</item></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> vals = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("data(item)"),
                    (item, store, nodeId, depth) -> vals.add(ctrl.getSyntheticItem(nodeId).stringValue()));
            assertThat(vals).containsExactly("X", "Y");
        }

        // SimpleMapExpr producing StreamedNodeItem (@id), NodeItem (copy-of(.)), and AtomicItem (upper-case(@id))
        try (StreamContext sCtx = createStreamContext("<root><item id='a'/><item id='b'/></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> mapped = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("item ! upper-case(@id)"),
                    (item, store, nodeId, depth) -> mapped.add(ctrl.getSyntheticItem(nodeId).stringValue()));
            assertThat(mapped).containsExactly("A", "B");
        }

        try (StreamContext sCtx = createStreamContext("<root><item id='a'/><item id='b'/></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> mappedAttrs = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("item ! @id"),
                    (item, store, nodeId, depth) -> mappedAttrs.add(item.stringValue()));
            assertThat(mappedAttrs).containsExactly("a", "b");
        }

        // SequenceConstructorExpr & general sequence fallback
        try (StreamContext sCtx = createStreamContext("<root><a id='1'/><b id='2'/></root>")) {
            sCtx.next();
            Controller ctrl = newController(sCtx);
            List<String> seqVals = new ArrayList<>();
            StreamingPathNavigator.INSTANCE.navigate(ctrl, sCtx, XPathParser.parse("(10, 20)"),
                    (item, store, nodeId, depth) -> seqVals.add(ctrl.getSyntheticItem(nodeId).stringValue()));
            assertThat(seqVals).containsExactly("10", "20");
        }
    }

    @Test
    void testStreamedPathEvaluatorAxesWildcardsPredicatesAndAncestors() throws Exception {
        Map<String, String> ns = Map.of("ns", "urn:test:ns");

        // Child elements, predicates, positional predicates, and chained steps on materialized NodeItem
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog>
            Controller ctrl = newController(sCtx);
            Sequence res = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("section[@id='s1']/item[@active='yes']"));
            assertThat(sequenceStrings(res)).containsExactly("One");
        }

        // Descendant step normalization (//item) and nested descendants
        try (StreamContext sCtx = createStreamContext("<root><a id='1'><a id='2'>inner</a></a></root>")) {
            sCtx.next(); // <root>
            Controller ctrl = newController(sCtx);
            Sequence res = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse(".//a/@id"));
            assertThat(sequenceStrings(res)).containsExactly("1", "2");
        }

        // Descendant-or-self on element
        try (StreamContext sCtx = createStreamContext("<root id='r'><child id='c'/></root>")) {
            sCtx.next(); // <root>
            Controller ctrl = newController(sCtx);
            Sequence res = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("descendant-or-self::*/@id"));
            assertThat(sequenceStrings(res)).containsExactly("r", "c");
        }

        // Non-element children: text(), comment(), processing-instruction(), node()
        try (StreamContext sCtx = createStreamContext("<p>hi<!--c--><?t d?><x>sub</x></p>")) {
            sCtx.next(); // <p>
            Controller ctrl = newController(sCtx);
            Sequence res = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("node()"));
            List<String> vals = sequenceStrings(res);
            assertThat(vals).containsExactly("hi", "c", "d", "sub");
        }

        // Attribute wildcards (@*, @ns:*) and Parent/Ancestor/Ancestor-or-self navigation
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            sCtx.next(); // <catalog name="main">
            sCtx.nextChildElement(1); // <section id="s1" ns:tag="alpha">
            sCtx.nextChildElement(2); // <item id="i1" active="yes">
            StreamedNodeItem item = sCtx.currentNode();
            Controller ctrl = newController(sCtx);

            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("@id")))).containsExactly("i1");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("@*")))).containsExactly("i1", "yes");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("../@id")))).containsExactly("s1");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("../@ns:*", "", ns)))).containsExactly("alpha");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("ancestor::section/@id")))).containsExactly("s1");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("ancestor::*[1]/@id")))).containsExactly("s1");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("ancestor::catalog/@name")))).containsExactly("main");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("ancestor-or-self::*[@id]/@id")))).containsExactly("s1", "i1");
            assertThat(sequenceStrings(ctrl.evalSequence(item, XPathParser.parse("self::item[@active='yes']/@id")))).containsExactly("i1");

            // Parent of attribute -> owning element
            StreamedNodeItem attr = item.getAttribute("id");
            assertThat(sequenceStrings(ctrl.evalSequence(attr, XPathParser.parse("../@active")))).containsExactly("yes");

            // Parent of text node -> owning element
            sCtx.next(); // text "One"
            assertThat(sCtx.currentNode().nodeKind()).isEqualTo(NodeKind.TEXT);
            assertThat(sequenceStrings(ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("../@id")))).containsExactly("i1");
        }

        // Parent of depth-1 element -> document node
        try (StreamContext sCtx = createStreamContext("<root/>")) {
            sCtx.next(); // <root>
            Controller ctrl = newController(sCtx);
            Sequence parentSeq = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("parent::node()"));
            Item head = parentSeq.head();
            assertThat(head).isInstanceOf(StreamedNodeItem.class);
            assertThat(((StreamedNodeItem) head).nodeKind()).isEqualTo(NodeKind.DOCUMENT);
        }

        // Document-level streamed path materializes cleanly
        try (StreamContext sCtx = createStreamContext(CATALOG_XML)) {
            Controller ctrl = newController(sCtx);
            Sequence res = ctrl.evalSequence(sCtx.currentNode(), XPathParser.parse("catalog/section[@id='s2']/extra"));
            assertThat(sequenceStrings(res)).containsExactly("Four");
        }
    }

    @Test
    void testEndToEndNestedForEachApplyTemplatesIterateBreakOutermostAndInnermost(@TempDir Path tempDir) throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:mode name="s" streamable="yes"/>
                  <xsl:template match="section" mode="s">
                    <sec id="{@id}">
                      <xsl:for-each select="item[@active = 'yes']">
                        <it id="{@id}" sec="{../@id}"><xsl:value-of select="."/></it>
                      </xsl:for-each>
                    </sec>
                  </xsl:template>
                  <xsl:template match="/">
                    <out>
                      <apply>
                        <xsl:source-document streamable="yes" href="%1$s">
                          <xsl:apply-templates select="catalog/section" mode="s"/>
                        </xsl:source-document>
                      </apply>
                      <iter>
                        <xsl:source-document streamable="yes" href="%1$s">
                          <xsl:iterate select="catalog/section/item">
                            <xsl:param name="acc" select="''"/>
                            <xsl:choose>
                              <xsl:when test="@id = 'i3'">
                                <xsl:break><stopped acc="{$acc}" at="{@id}"/></xsl:break>
                              </xsl:when>
                              <xsl:otherwise>
                                <xsl:next-iteration>
                                  <xsl:with-param name="acc" select="concat($acc, @id, ';')"/>
                                </xsl:next-iteration>
                              </xsl:otherwise>
                            </xsl:choose>
                          </xsl:iterate>
                        </xsl:source-document>
                      </iter>
                      <outer>
                        <xsl:source-document streamable="yes" href="%1$s">
                          <xsl:for-each select="outermost(.//box)">
                            <b id="{@id}"/>
                          </xsl:for-each>
                        </xsl:source-document>
                      </outer>
                      <inner>
                        <xsl:source-document streamable="yes" href="%1$s">
                          <xsl:variable name="snap" select="snapshot(/*)"/>
                          <xsl:for-each select="innermost($snap//box)">
                            <b id="{@id}"/>
                          </xsl:for-each>
                        </xsl:source-document>
                      </inner>
                    </out>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runStreamingTransform(tempDir, CATALOG_XML, xslt);
        assertThat(out).contains("<sec id=\"s1\"><it id=\"i1\" sec=\"s1\">One</it></sec>");
        assertThat(out).contains("<sec id=\"s2\"><it id=\"i3\" sec=\"s2\">Three</it></sec>");
        assertThat(out).contains("<stopped acc=\"i1;\" at=\"i3\"></stopped>");
        assertThat(out).contains("<outer><b id=\"b1\"></b></outer>");
        assertThat(out).contains("<inner><b id=\"b1a\"></b></inner>");
    }
}

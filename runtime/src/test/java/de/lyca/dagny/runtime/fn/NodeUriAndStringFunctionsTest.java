// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.nodestore.DtdMetadata;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.streaming.StaxStreamCursor;
import de.lyca.dagny.runtime.streaming.StreamContext;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.UnparsedTextRuntime;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.stream.XMLInputFactory;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NodeUriAndStringFunctionsTest {

    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";

    private record TreeFixture(FlatNodeStore store, int doc, int root, int item1, int item2,
                               int attrId, int attrRef, int text1, int comment1, int pi1) {}

    private static TreeFixture buildTree() {
        NamePool pool = new NamePool();
        FlatNodeStoreBuilder b = new FlatNodeStoreBuilder(pool)
                .setDocumentUri("file:///docs/tree.xml")
                .setBaseUri("file:///docs/tree.xml");
        int doc = b.startDocument();
        int root = b.startElement("p", "urn:p", "root");
        b.addNamespaceDeclaration(root, "p", "urn:p");
        b.addNamespaceDeclaration(root, "", "urn:def");
        b.addAttribute("xml", XML_NS, "lang", "en-US");
        int item1 = b.startElement("", "urn:def", "item");
        int attrId = b.addAttribute("xml", XML_NS, "id", "id1");
        int text1 = b.addText("alpha");
        b.endElement();
        int item2 = b.startElement("", "urn:def", "item");
        int attrRef = b.addAttribute("", "", "ref", "id1");
        int comment1 = b.addComment("note");
        int pi1 = b.addProcessingInstruction("pi", "data");
        b.endElement();
        b.endElement();
        b.endDocument();

        DtdMetadata dtd = new DtdMetadata();
        dtd.markIdAttribute(attrId);
        dtd.markIdrefAttribute(attrRef);
        dtd.addUnparsedEntity("logo", "file:///docs/logo.png", "-//Test//Logo//EN");
        b.setDtdMetadata(dtd);
        return new TreeFixture(b.build(), doc, root, item1, item2, attrId, attrRef, text1, comment1, pi1);
    }

    @Test
    void testNodePathFunctionsNamesNamespacesRootBaseDocUriAndNilled() throws Exception {
        TreeFixture fx = buildTree();
        NodeItem doc = NodeItem.of(fx.store(), fx.doc());
        NodeItem root = NodeItem.of(fx.store(), fx.root());
        NodeItem item1 = NodeItem.of(fx.store(), fx.item1());
        NodeItem item2 = NodeItem.of(fx.store(), fx.item2());
        NodeItem attrId = NodeItem.of(fx.store(), fx.attrId());
        NodeItem text1 = NodeItem.of(fx.store(), fx.text1());
        NodeItem comment1 = NodeItem.of(fx.store(), fx.comment1());
        NodeItem pi1 = NodeItem.of(fx.store(), fx.pi1());

        // name, local-name, namespace-uri, node-name
        assertThat(NodePathFunctions.name(root).head().stringValue()).isEqualTo("p:root");
        assertThat(NodePathFunctions.localName(root).head().stringValue()).isEqualTo("root");
        assertThat(NodePathFunctions.namespaceUri(root).head().stringValue()).isEqualTo("urn:p");
        assertThat(NodePathFunctions.nodeName(root).head()).isEqualTo(QNameValue.of("p", "urn:p", "root"));
        assertThat(NodePathFunctions.nodeName(doc).isEmpty()).isTrue();
        assertThat(NodePathFunctions.nodeName(text1).isEmpty()).isTrue();
        assertThat(NodePathFunctions.nodeName(comment1).isEmpty()).isTrue();
        assertThat(NodePathFunctions.name(Sequence.empty()).head().stringValue()).isEmpty();

        // in-scope-prefixes, namespace-uri-for-prefix, resolve-QName
        assertThat(NodePathFunctions.inScopePrefixes(root).size()).isEqualTo(3);
        assertThat(NodePathFunctions.namespaceUriForPrefix(StringValue.of("p"), root).head().stringValue()).isEqualTo("urn:p");
        assertThat(NodePathFunctions.namespaceUriForPrefix(StringValue.of("xml"), root).head().stringValue()).isEqualTo(XML_NS);
        assertThat(NodePathFunctions.namespaceUriForPrefix(StringValue.of("missing"), root).isEmpty()).isTrue();
        assertThat(NodePathFunctions.resolveQName(StringValue.of("p:foo"), root).head()).isEqualTo(QNameValue.of("p", "urn:p", "foo"));
        assertThat(NodePathFunctions.resolveQName(StringValue.of("bar"), root).head()).isEqualTo(QNameValue.of("", "urn:def", "bar"));
        assertThat(NodePathFunctions.resolveQName(StringValue.of("xml:id"), root).head()).isEqualTo(QNameValue.of("xml", XML_NS, "id"));
        assertThatThrownBy(() -> NodePathFunctions.resolveQName(StringValue.of("1bad"), root))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCA0002");
        assertThatThrownBy(() -> NodePathFunctions.resolveQName(StringValue.of("unbound:x"), root))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FONS0004");
        assertThatThrownBy(() -> NodePathFunctions.resolveQName(StringValue.of("a"), text1))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // root, base-uri, document-uri, nilled, has-children
        assertThat(NodePathFunctions.root(text1).head()).isEqualTo(doc);
        assertThat(NodePathFunctions.baseUri(item1).head().stringValue()).isEqualTo("file:///docs/tree.xml");
        assertThat(NodePathFunctions.documentUri(doc).head().stringValue()).isEqualTo("file:///docs/tree.xml");
        assertThat(NodePathFunctions.documentUri(root).isEmpty()).isTrue();
        assertThat(NodePathFunctions.nilled(root).head()).isEqualTo(BooleanValue.FALSE);
        assertThat(NodePathFunctions.nilled(text1).isEmpty()).isTrue();
        assertThat(NodePathFunctions.hasChildren(root).head()).isEqualTo(BooleanValue.TRUE);
        assertThat(NodePathFunctions.hasChildren(text1).head()).isEqualTo(BooleanValue.FALSE);
        assertThat(NodePathFunctions.hasChildren(Sequence.empty()).head()).isEqualTo(BooleanValue.FALSE);
        assertThatThrownBy(() -> NodePathFunctions.hasChildren(Sequence.of(item1, item2)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        assertThatThrownBy(() -> NodePathFunctions.hasChildren(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // fn:path across document, elements, attributes, text, comment, PI, namespace, and rootless element
        assertThat(NodePathFunctions.path(doc).head().stringValue()).isEqualTo("/");
        assertThat(NodePathFunctions.path(item2).head().stringValue()).isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[2]");
        assertThat(NodePathFunctions.path(attrId).head().stringValue())
                .isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[1]/@Q{" + XML_NS + "}id");
        assertThat(NodePathFunctions.path(NodeItem.of(fx.store(), fx.attrRef())).head().stringValue())
                .isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[2]/@ref");
        assertThat(NodePathFunctions.path(text1).head().stringValue())
                .isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[1]/text()[1]");
        assertThat(NodePathFunctions.path(comment1).head().stringValue())
                .isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[2]/comment()[1]");
        assertThat(NodePathFunctions.path(pi1).head().stringValue())
                .isEqualTo("/Q{urn:p}root[1]/Q{urn:def}item[2]/processing-instruction(pi)[1]");

        NamePool np = new NamePool();
        FlatNodeStore rootless = FlatNodeStore.singleRootNode(np, NodeKind.ELEMENT, np.allocate("", "", "solo"), "");
        assertThat(NodePathFunctions.path(NodeItem.of(rootless, 0)).head().stringValue())
                .isEqualTo("Q{http://www.w3.org/2005/xpath-functions}root()");

        // StreamedNodeItem paths for root, base-uri, document-uri, has-children, nilled
        try (StaxStreamCursor cursor = new StaxStreamCursor(
                XMLInputFactory.newInstance().createXMLStreamReader(new StringReader("<s/>")), null, "file:///s.xml")) {
            StreamContext sctx = new StreamContext(cursor);
            StreamedNodeItem sDoc = StreamedNodeItem.forCurrentEvent(sctx);
            assertThat(NodePathFunctions.documentUri(sDoc).head().stringValue()).isEqualTo("file:///s.xml");
            assertThat(NodePathFunctions.hasChildren(sDoc).head()).isEqualTo(BooleanValue.TRUE);
            cursor.next();
            StreamedNodeItem sElem = StreamedNodeItem.forCurrentEvent(sctx);
            assertThat(NodePathFunctions.baseUri(sElem).head().stringValue()).isEqualTo("file:///s.xml");
            assertThat(NodePathFunctions.nilled(sElem).head()).isEqualTo(BooleanValue.FALSE);
            assertThat(NodePathFunctions.root(sElem).head()).isInstanceOf(StreamedNodeItem.class);
        }
    }

    @Test
    void testInnermostOutermostIdIdrefGenerateIdLangAndUnparsedEntity() {
        TreeFixture fx = buildTree();
        NodeItem doc = NodeItem.of(fx.store(), fx.doc());
        NodeItem root = NodeItem.of(fx.store(), fx.root());
        NodeItem item1 = NodeItem.of(fx.store(), fx.item1());
        NodeItem item2 = NodeItem.of(fx.store(), fx.item2());
        NodeItem text1 = NodeItem.of(fx.store(), fx.text1());

        // innermost & outermost (with duplicates and mixed nesting)
        Sequence mixed = Sequence.of(item2, root, text1, item1, item1);
        Sequence outer = NodePathFunctions.outermost(mixed);
        assertThat(outer.size()).isEqualTo(1);
        assertThat(outer.head()).isEqualTo(root);

        Sequence inner = NodePathFunctions.innermost(mixed);
        assertThat(inner.size()).isEqualTo(2);
        assertThat(inner.itemAt(0)).isEqualTo(text1);
        assertThat(inner.itemAt(1)).isEqualTo(item2);
        assertThatThrownBy(() -> NodePathFunctions.outermost(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // fn:id, fn:element-with-id, fn:idref, fn:generate-id, fn:lang
        Controller ctrl = new Controller();
        assertThat(ContextFunctionRuntimeHelper.fnId2(ctrl, fx.store(), fx.doc(), StringValue.of("id1"), doc).head())
                .isEqualTo(item1);
        assertThat(ContextFunctionRuntimeHelper.fnElementWithId2(ctrl, fx.store(), fx.doc(), StringValue.of("id1"), doc).head())
                .isEqualTo(item1);
        assertThat(ContextFunctionRuntimeHelper.fnIdref2(ctrl, fx.store(), fx.doc(), StringValue.of("id1"), doc).head())
                .isEqualTo(NodeItem.of(fx.store(), fx.attrRef()));
        assertThat(BuiltInFunctions.generateId(item1).head().stringValue())
                .isNotEmpty()
                .isNotEqualTo(BuiltInFunctions.generateId(item2).head().stringValue());
        assertThat(ContextFunctionRuntimeHelper.fnLang2(StringValue.of("en"), item1).head()).isEqualTo(BooleanValue.TRUE);
        assertThat(ContextFunctionRuntimeHelper.fnLang2(StringValue.of("EN-us"), item1).head()).isEqualTo(BooleanValue.TRUE);
        assertThat(ContextFunctionRuntimeHelper.fnLang2(StringValue.of("de"), item1).head()).isEqualTo(BooleanValue.FALSE);
        assertThatThrownBy(() -> ContextFunctionRuntimeHelper.fnLang2(StringValue.of("en"), IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // unparsed-entity-uri & unparsed-entity-public-id + XTDE1370/XTDE1380 on rootless element
        assertThat(NodePathFunctions.unparsedEntityUri(StringValue.of("logo"), item1).head().stringValue())
                .isEqualTo("file:///docs/logo.png");
        assertThat(NodePathFunctions.unparsedEntityPublicId(StringValue.of("logo"), item1).head().stringValue())
                .isEqualTo("-//Test//Logo//EN");
        assertThat(NodePathFunctions.unparsedEntityUri(StringValue.of("absent"), item1).head().stringValue()).isEmpty();

        NamePool np = new NamePool();
        NodeItem rootless = NodeItem.of(FlatNodeStore.singleRootNode(np, NodeKind.ELEMENT, np.allocate("", "", "e"), ""), 0);
        assertThatThrownBy(() -> NodePathFunctions.unparsedEntityUri(StringValue.of("logo"), rootless))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1370");
        assertThatThrownBy(() -> NodePathFunctions.unparsedEntityPublicId(StringValue.of("logo"), rootless))
                .isInstanceOf(DynamicError.class).hasMessageContaining("XTDE1380");
    }

    @Test
    void testUriCollectionEnvRngParseXmlAndUnparsedText(@TempDir Path tempDir) throws Exception {
        // resolve-uri + FONS0005 / FORG0002 / XPTY0004
        assertThat(UriCollectionAndMiscFunctions.resolveUri(StringValue.of("sub/a.xml"), StringValue.of("http://ex.org/dir/")).head().stringValue())
                .isEqualTo("http://ex.org/dir/sub/a.xml");
        assertThat(UriCollectionAndMiscFunctions.resolveUri(StringValue.of("https://abs.org/x"), null).head().stringValue())
                .isEqualTo("https://abs.org/x");
        assertThat(UriCollectionAndMiscFunctions.resolveUri(StringValue.EMPTY, StringValue.of("http://ex.org/a")).head().stringValue())
                .isEqualTo("http://ex.org/a");
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.resolveUri(StringValue.of("rel"), null))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FONS0005");
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.resolveUri(StringValue.of("rel"), StringValue.of("not-abs")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0002");
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.resolveUri(StringValue.of("rel"), StringValue.of("urn:opaque")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0002");

        // encode-for-uri, iri-to-uri, escape-html-uri (including astral surrogate pair U+1F600)
        assertThat(UriCollectionAndMiscFunctions.encodeForUri(StringValue.of("a/b c~😀")).head().stringValue())
                .isEqualTo("a%2Fb%20c~%F0%9F%98%80");
        assertThat(UriCollectionAndMiscFunctions.iriToUri(StringValue.of("http://ex.org/a b/ü")).head().stringValue())
                .isEqualTo("http://ex.org/a%20b/%C3%BC");
        assertThat(UriCollectionAndMiscFunctions.escapeHtmlUri(StringValue.of("http://ex.org/a b/ü")).head().stringValue())
                .isEqualTo("http://ex.org/a b/%C3%BC");
        assertThat(UriCollectionAndMiscFunctions.encodeForUri(Sequence.empty()).head().stringValue()).isEmpty();

        // environment-variable, available-environment-variables, collation-key, contains-token
        assertThat(UriCollectionAndMiscFunctions.availableEnvironmentVariables().isEmpty()).isFalse();
        assertThat(UriCollectionAndMiscFunctions.environmentVariable(StringValue.of("DAGNY_NONEXISTENT_ENV_XYZ_97")).isEmpty()).isTrue();
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.environmentVariable(IntegerValue.of(1)))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        BinaryValue key = (BinaryValue) UriCollectionAndMiscFunctions.collationKey(StringValue.of("abc"), null).head();
        assertThat(key.bytes()).isNotEmpty();
        assertThat(UriCollectionAndMiscFunctions.containsToken(
                Sequence.of(StringValue.of("red\tgreen"), StringValue.of("blue")), StringValue.of(" green "), null).head())
                .isEqualTo(BooleanValue.TRUE);
        assertThat(UriCollectionAndMiscFunctions.containsToken(StringValue.of("red green"), StringValue.of("red green"), null).head())
                .isEqualTo(BooleanValue.FALSE);

        // random-number-generator, remove, insert-before, codepoint-equal, trace
        MapItem rng = (MapItem) UriCollectionAndMiscFunctions.randomNumberGenerator(StringValue.of("seed-97")).head();
        assertThat(rng.get(StringValue.of("number")).head()).isInstanceOf(DoubleValue.class);
        MapItem nextRng = (MapItem) ((FunctionItem) rng.get(StringValue.of("next")).head()).invoke(List.of()).head();
        assertThat(nextRng.get(StringValue.of("number")).head()).isInstanceOf(DoubleValue.class);
        Sequence perm = ((FunctionItem) rng.get(StringValue.of("permute")).head())
                .invoke(List.of(Sequence.of(IntegerValue.of(1), IntegerValue.of(2), IntegerValue.of(3))));
        assertThat(perm.size()).isEqualTo(3);

        Sequence seq = Sequence.of(StringValue.of("a"), StringValue.of("b"), StringValue.of("c"));
        assertThat(UriCollectionAndMiscFunctions.remove(seq, IntegerValue.of(2)).size()).isEqualTo(2);
        assertThat(UriCollectionAndMiscFunctions.insertBefore(seq, UntypedAtomic.of("2"), StringValue.of("x")).itemAt(1).stringValue())
                .isEqualTo("x");
        assertThat(UriCollectionAndMiscFunctions.insertBefore(seq, IntegerValue.of(0), StringValue.of("z")).itemAt(0).stringValue())
                .isEqualTo("z");
        assertThat(UriCollectionAndMiscFunctions.insertBefore(seq, IntegerValue.of(99), StringValue.of("w")).itemAt(3).stringValue())
                .isEqualTo("w");
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.insertBefore(seq, UntypedAtomic.of("bad"), StringValue.of("x")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORG0001");
        assertThat(UriCollectionAndMiscFunctions.codepointEqual(StringValue.of("a"), StringValue.of("a")).head()).isEqualTo(BooleanValue.TRUE);
        assertThat(UriCollectionAndMiscFunctions.codepointEqual(Sequence.empty(), StringValue.of("a")).isEmpty()).isTrue();
        assertThat(UriCollectionAndMiscFunctions.trace(StringValue.of("v"), StringValue.of("lbl")).head().stringValue()).isEqualTo("v");

        // parse-xml, parse-xml-fragment, collection/uri-collection (registered + glob + FODC0002/FODC0004), unparsed-text*
        NodeItem parsed = (NodeItem) UriCollectionAndMiscFunctions.parseXml(StringValue.of("<ok>42</ok>")).head();
        assertThat(parsed.stringValue()).isEqualTo("42");
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.parseXml(StringValue.of("<broken")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0006");
        assertThat(ParseXmlFragmentFunction.parseXmlFragment(StringValue.of("<a/>text<b/>")).head().stringValue()).isEqualTo("text");

        Path xmlFile = tempDir.resolve("doc1.xml");
        Files.writeString(xmlFile, "<doc>hi</doc>", StandardCharsets.UTF_8);
        Path txtFile = tempDir.resolve("lines.txt");
        Files.writeString(txtFile, "\uFEFFline1\r\nline2\n", StandardCharsets.UTF_8);

        Controller ctrl = new Controller();
        ctrl.registerCollection("urn:my-coll", List.of(xmlFile.toUri().toString()));
        ctrl.run(() -> {
            assertThat(UriCollectionAndMiscFunctions.uriCollection(StringValue.of("urn:my-coll")).size()).isEqualTo(1);
            assertThat(UriCollectionAndMiscFunctions.collection(StringValue.of("urn:my-coll")).head().stringValue()).isEqualTo("hi");
            assertThat(UriCollectionAndMiscFunctions.uriCollection(StringValue.of(tempDir.toUri() + "?select=*.xml")).size()).isEqualTo(1);
            assertThatThrownBy(() -> UriCollectionAndMiscFunctions.uriCollection(StringValue.of("urn:missing")))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0002");
            assertThatThrownBy(() -> UriCollectionAndMiscFunctions.uriCollection(StringValue.of("ht tp://bad uri")))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FODC0004");

            assertThat(UnparsedTextRuntime.unparsedText(ctrl, txtFile.toUri().toString(), "UTF-8").head().stringValue())
                    .isEqualTo("line1\r\nline2\n");
            assertThat(UnparsedTextRuntime.unparsedTextLines(ctrl, txtFile.toUri().toString(), null).size()).isEqualTo(2);
            assertThat(UnparsedTextRuntime.unparsedTextAvailable(ctrl, txtFile.toUri().toString(), null).head()).isEqualTo(BooleanValue.TRUE);
            assertThat(UnparsedTextRuntime.unparsedTextAvailable(ctrl, tempDir.resolve("nope.txt").toUri().toString(), null).head())
                    .isEqualTo(BooleanValue.FALSE);
            assertThatThrownBy(() -> UnparsedTextRuntime.unparsedText(ctrl, txtFile.toUri() + "#frag", null))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FOUT1170");
            assertThatThrownBy(() -> UnparsedTextRuntime.unparsedText(ctrl, txtFile.toUri().toString(), "NO-SUCH-ENC"))
                    .isInstanceOf(DynamicError.class).hasMessageContaining("FOUT1190");
            assertThatThrownBy(() -> UriCollectionAndMiscFunctions.transform(Sequence.empty()))
                    .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");
        });
    }

    @Test
    void testStringFunctionsNormalizeUnicodeCodepointsTranslateAndRegexEdgeCases() {
        // normalize-unicode (NFC/NFD/NFKC/NFKD/empty/FOCH0003)
        String decomposed = "e\u0301";
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of(decomposed), StringValue.of("NFC")).head().stringValue())
                .isEqualTo("\u00E9");
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of("\u00E9"), StringValue.of("NFD")).head().stringValue())
                .isEqualTo(decomposed);
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of("\uFB01"), StringValue.of("NFKC")).head().stringValue())
                .isEqualTo("fi");
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of("\uFB01"), StringValue.of("NFKD")).head().stringValue())
                .isEqualTo("fi");
        assertThat(UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of(decomposed), StringValue.EMPTY).head().stringValue())
                .isEqualTo(decomposed);
        assertThatThrownBy(() -> UriCollectionAndMiscFunctions.normalizeUnicode(StringValue.of("a"), StringValue.of("INVALID")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCH0003");

        // codepoints-to-string & string-to-codepoints with surrogate pairs + FOCH0001
        Sequence cps = BuiltInFunctions.stringToCodepoints(StringValue.of("A😀Z"));
        assertThat(cps.size()).isEqualTo(3);
        assertThat(((IntegerValue) cps.itemAt(1)).asLong()).isEqualTo(0x1F600L);
        assertThat(BuiltInFunctions.codepointsToString(cps).head().stringValue()).isEqualTo("A😀Z");
        assertThatThrownBy(() -> BuiltInFunctions.codepointsToString(IntegerValue.of(0)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCH0001");
        assertThatThrownBy(() -> BuiltInFunctions.codepointsToString(IntegerValue.of(0xD800)))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FOCH0001");

        // translate with surrogate pairs & deletions
        assertThat(StringFunctions.translate(StringValue.of("a😀b🚀c"), StringValue.of("😀🚀b"), StringValue.of("XY")).head().stringValue())
                .isEqualTo("aXYc");
        assertThatThrownBy(() -> StringFunctions.translate(StringValue.of("a"), Sequence.empty(), StringValue.of("b")))
                .isInstanceOf(TypeError.class).hasMessageContaining("XPTY0004");

        // string, concat, substring (surrogate pairs, NaN/Inf), string-length, compare, index-of, replace, tokenize
        assertThat(StringFunctions.string(DoubleValue.of(1.5)).head().stringValue()).isEqualTo("1.5");
        assertThat(StringFunctions.string(FloatValue.of(2.5f)).head().stringValue()).isEqualTo("2.5");
        assertThat(StringFunctions.concat(StringValue.of("a"), Sequence.empty(), IntegerValue.of(2)).head().stringValue()).isEqualTo("a2");
        assertThat(StringFunctions.substring(StringValue.of("A😀B"), IntegerValue.of(2), IntegerValue.of(1)).head().stringValue()).isEqualTo("😀");
        assertThat(StringFunctions.substring(StringValue.of("abc"), DoubleValue.of(Double.NaN)).head().stringValue()).isEmpty();
        assertThat(StringFunctions.stringLength(StringValue.of("A😀B")).head()).isEqualTo(IntegerValue.of(3));
        assertThat(StringFunctions.normalizeSpace(StringValue.of("  a \t\n b  ")).head().stringValue()).isEqualTo("a b");
        assertThat(StringFunctions.compare(StringValue.of("a"), StringValue.of("b")).head()).isEqualTo(IntegerValue.of(-1));
        assertThat(StringFunctions.compare(Sequence.empty(), StringValue.of("b")).isEmpty()).isTrue();
        assertThat(StringFunctions.indexOf(Sequence.of(StringValue.of("a"), IntegerValue.of(1), StringValue.of("a")), StringValue.of("a")).size())
                .isEqualTo(2);
        assertThat(StringFunctions.substringBefore(StringValue.of("a-b-c"), StringValue.of("-")).head().stringValue()).isEqualTo("a");
        assertThat(StringFunctions.substringAfter(StringValue.of("a-b-c"), StringValue.of("-")).head().stringValue()).isEqualTo("b-c");
        assertThat(StringFunctions.upperCase(StringValue.of("ab")).head().stringValue()).isEqualTo("AB");
        assertThat(StringFunctions.lowerCase(StringValue.of("AB")).head().stringValue()).isEqualTo("ab");

        assertThat(StringFunctions.matches(StringValue.of("Hello"), StringValue.of("hello"), StringValue.of("i")).head())
                .isEqualTo(BooleanValue.TRUE);
        assertThat(StringFunctions.replace(StringValue.of("a.b"), StringValue.of("."), StringValue.of("$1"), StringValue.of("q")).head().stringValue())
                .isEqualTo("a$1b");
        assertThat(StringFunctions.replace(StringValue.of("ab"), StringValue.of("(a)(b)"), StringValue.of("$2\\$$1\\\\")).head().stringValue())
                .isEqualTo("b$a\\");
        assertThatThrownBy(() -> StringFunctions.replace(StringValue.of("a"), StringValue.of("a*"), StringValue.of("x")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORX0003");
        assertThatThrownBy(() -> StringFunctions.replace(StringValue.of("a"), StringValue.of("a"), StringValue.of("$x")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORX0004");
        assertThatThrownBy(() -> StringFunctions.replace(StringValue.of("a"), StringValue.of("a"), StringValue.of("\\x")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORX0004");
        assertThat(StringFunctions.tokenize(StringValue.of("  one\ttwo\nthree  ")).size()).isEqualTo(3);
        assertThat(StringFunctions.tokenize(StringValue.of("a,b,,c"), StringValue.of(",")).size()).isEqualTo(4);
        assertThatThrownBy(() -> StringFunctions.tokenize(StringValue.of("a"), StringValue.of("a*")))
                .isInstanceOf(DynamicError.class).hasMessageContaining("FORX0003");
    }
}

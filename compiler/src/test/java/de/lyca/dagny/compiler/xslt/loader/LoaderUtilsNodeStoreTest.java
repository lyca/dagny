// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.runtime.collation.CollationRegistry;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.type.SequenceType;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoaderUtilsNodeStoreTest {

    private FlatNodeStore parseXml(String xml) throws Exception {
        return new XmlTreeLoader(true).load(new StringReader(xml));
    }

    private int findFirstElement(FlatNodeStore store, String localName) {
        int count = store.nodeCount();
        for (int i = 0; i < count; i++) {
            if (store.getNodeKind(i) == NodeKind.ELEMENT && localName.equals(store.getLocalName(i))) {
                return i;
            }
        }
        throw new IllegalArgumentException("Element not found: " + localName);
    }

    private int findElementWithAttr(FlatNodeStore store, String localName, String attrName, String attrVal) {
        int count = store.nodeCount();
        for (int i = 0; i < count; i++) {
            if (store.getNodeKind(i) == NodeKind.ELEMENT && localName.equals(store.getLocalName(i))) {
                if (attrVal.equals(LoaderUtils.getAttribute(store, i, attrName))) {
                    return i;
                }
            }
        }
        throw new IllegalArgumentException("Element not found: " + localName + " with " + attrName + "=" + attrVal);
    }

    @Test
    void testAttributeAccess() throws Exception {
        String xml = """
                <root xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0" xsl:version="2.0" id="main">
                    <child attr="val"/>
                </root>
                """;
        FlatNodeStore store = parseXml(xml);
        int root = findFirstElement(store, "root");

        assertThat(LoaderUtils.hasAttribute(store, root, "version")).isTrue();
        assertThat(LoaderUtils.getAttribute(store, root, "version")).isEqualTo("3.0");
        assertThat(LoaderUtils.hasAttribute(store, root, "id")).isTrue();
        assertThat(LoaderUtils.getAttribute(store, root, "id")).isEqualTo("main");
        assertThat(LoaderUtils.hasAttribute(store, root, "non-existent")).isFalse();
        assertThat(LoaderUtils.getAttribute(store, root, "non-existent")).isNull();

        assertThat(LoaderUtils.hasAttribute(store, root, LoaderUtils.XSLT_NS, "version")).isTrue();
        assertThat(LoaderUtils.getAttribute(store, root, LoaderUtils.XSLT_NS, "version")).isEqualTo("2.0");
    }

    @Test
    void testLookupNamespaceUri() throws Exception {
        String xml = """
                <root xmlns="http://default.org" xmlns:foo="http://foo.org" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <child xmlns="" xmlns:bar="http://bar.org">
                        <grandchild/>
                    </child>
                </root>
                """;
        FlatNodeStore store = parseXml(xml);
        int root = findFirstElement(store, "root");
        int child = findFirstElement(store, "child");
        int grandchild = findFirstElement(store, "grandchild");

        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "foo")).isEqualTo("http://foo.org");
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "xsl")).isEqualTo(LoaderUtils.XSLT_NS);
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "")).isEqualTo("http://default.org");
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, null)).isEqualTo("http://default.org");
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "xml")).isEqualTo("http://www.w3.org/XML/1998/namespace");
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "xmlns")).isNull();
        assertThat(LoaderUtils.lookupNamespaceUri(store, root, "unknown")).isNull();

        // In child, default namespace is undeclared (xmlns="")
        assertThat(LoaderUtils.lookupNamespaceUri(store, child, "")).isNull();
        assertThat(LoaderUtils.lookupNamespaceUri(store, child, "bar")).isEqualTo("http://bar.org");
        assertThat(LoaderUtils.lookupNamespaceUri(store, child, "foo")).isEqualTo("http://foo.org");

        // In grandchild, inherits from child and root
        assertThat(LoaderUtils.lookupNamespaceUri(store, grandchild, "")).isNull();
        assertThat(LoaderUtils.lookupNamespaceUri(store, grandchild, "bar")).isEqualTo("http://bar.org");
        assertThat(LoaderUtils.lookupNamespaceUri(store, grandchild, "foo")).isEqualTo("http://foo.org");
    }

    @Test
    void testInScopeAndDeclaredNamespaces() throws Exception {
        String xml = """
                <root xmlns="http://default.org" xmlns:foo="http://foo.org">
                    <child xmlns:bar="http://bar.org"/>
                </root>
                """;
        FlatNodeStore store = parseXml(xml);
        int root = findFirstElement(store, "root");
        int child = findFirstElement(store, "child");

        Map<String, String> localRoot = LoaderUtils.getLocalDeclaredNamespaces(store, root);
        assertThat(localRoot).containsEntry("", "http://default.org").containsEntry("foo", "http://foo.org");

        Map<String, String> localChild = LoaderUtils.getLocalDeclaredNamespaces(store, child);
        assertThat(localChild).containsOnly(Map.entry("bar", "http://bar.org"));

        Map<String, String> inScopeChild = LoaderUtils.getInScopeNamespaces(store, child);
        assertThat(inScopeChild)
                .containsEntry("", "http://default.org")
                .containsEntry("foo", "http://foo.org")
                .containsEntry("bar", "http://bar.org");
    }

    @Test
    void testExtractVersionAndForwardsCompatibility() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="4.0">
                    <xsl:template name="t" version="3.0">
                        <child/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");
        int template = findFirstElement(store, "template");
        int child = findFirstElement(store, "child");

        assertThat(LoaderUtils.extractVersion(store, sheet)).isEqualTo("4.0");
        assertThat(LoaderUtils.isForwardsCompatible(store, sheet, null)).isTrue();

        assertThat(LoaderUtils.extractVersion(store, template)).isEqualTo("3.0");
        assertThat(LoaderUtils.isForwardsCompatible(store, template, null)).isFalse();

        assertThat(LoaderUtils.extractVersion(store, child)).isEqualTo("3.0");
    }

    @Test
    void testExtractXpathDefaultNamespace() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xpath-default-namespace="http://example.com/ns">
                    <lre xsl:xpath-default-namespace="http://example.com/lre"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");
        int lre = findFirstElement(store, "lre");

        assertThat(LoaderUtils.extractXpathDefaultNamespace(store, sheet)).isEqualTo("http://example.com/ns");
        assertThat(LoaderUtils.extractXpathDefaultNamespace(store, lre)).isEqualTo("http://example.com/lre");
    }

    @Test
    void testExpandText() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" expand-text="yes">
                    <xsl:template name="t1">
                        <child xsl:expand-text="no">
                            <grandchild/>
                        </child>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");
        int template = findFirstElement(store, "template");
        int child = findFirstElement(store, "child");
        int grandchild = findFirstElement(store, "grandchild");

        assertThat(LoaderUtils.extractExpandText(store, sheet)).isEqualTo("yes");
        assertThat(LoaderUtils.getInScopeExpandText(store, sheet)).isTrue();
        assertThat(LoaderUtils.getInScopeExpandText(store, template)).isTrue();
        assertThat(LoaderUtils.extractExpandText(store, child)).isEqualTo("no");
        assertThat(LoaderUtils.getInScopeExpandText(store, child)).isFalse();
        assertThat(LoaderUtils.getInScopeExpandText(store, grandchild)).isFalse();
    }

    @Test
    void testResolveQNameAndMode() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:my="http://example.com/my" version="3.0">
                    <xsl:template name="my:tmpl"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");

        assertThat(LoaderUtils.resolveQName(store, sheet, "my:func")).isEqualTo("Q{http://example.com/my}func");
        assertThat(LoaderUtils.resolveQName(store, sheet, "Q{http://other.org}test")).isEqualTo("Q{http://other.org}test");
        assertThat(LoaderUtils.resolveQName(store, sheet, "plainName")).isEqualTo("plainName");

        assertThatThrownBy(() -> LoaderUtils.resolveQName(store, sheet, "unknown:func"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0280");

        assertThatThrownBy(() -> LoaderUtils.resolveQName(store, sheet, ":invalid"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0020");

        // Mode QName resolution
        assertThat(LoaderUtils.resolveModeQName(store, sheet, "#unnamed", "defMode")).isEqualTo("#unnamed");
        assertThat(LoaderUtils.resolveModeQName(store, sheet, "#default", "defMode")).isEqualTo("defMode");
        assertThat(LoaderUtils.resolveModeQName(store, sheet, "#all", "defMode")).isEqualTo("#all");
        assertThat(LoaderUtils.resolveModeQName(store, sheet, "#current", "defMode")).isEqualTo("#current");
        assertThat(LoaderUtils.resolveModeQName(store, sheet, "my:mode", "defMode")).isEqualTo("Q{http://example.com/my}mode");
    }

    @Test
    void testExtensionPrefixes() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:ext="http://example.com/ext"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                extension-element-prefixes="ext">
                    <reserved extension-element-prefixes="xs"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");
        int res = findFirstElement(store, "reserved");

        Set<String> exts = LoaderUtils.parseExtensionPrefixes(store, sheet, Set.of());
        assertThat(exts).contains("http://example.com/ext");

        assertThatThrownBy(() -> LoaderUtils.parseExtensionPrefixes(store, res, Set.of()))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0800");
    }

    @Test
    void testInScopeDefaultCollation() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                default-collation="http://www.w3.org/2005/xpath-functions/collation/codepoint">
                    <child/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");
        int child = findFirstElement(store, "child");

        assertThat(LoaderUtils.getInScopeDefaultCollation(store, sheet)).isEqualTo(CollationRegistry.CODEPOINT_URI);
        assertThat(LoaderUtils.getInScopeDefaultCollation(store, child)).isEqualTo(CollationRegistry.CODEPOINT_URI);
    }

    @Test
    void testIsPreserveSpace() throws Exception {
        String xml = """
                <root xml:space="preserve">
                    <child>
                        <grandchild xml:space="default"/>
                    </child>
                </root>
                """;
        FlatNodeStore store = parseXml(xml);
        int root = findFirstElement(store, "root");
        int child = findFirstElement(store, "child");
        int grandchild = findFirstElement(store, "grandchild");

        assertThat(LoaderUtils.isPreserveSpace(store, root)).isTrue();
        assertThat(LoaderUtils.isPreserveSpace(store, child)).isTrue();
        assertThat(LoaderUtils.isPreserveSpace(store, grandchild)).isFalse();
    }

    @Test
    void testParseSequenceTypeAndResolveNameTest() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                    <elem/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int sheet = findFirstElement(store, "stylesheet");

        SequenceType st = LoaderUtils.parseSequenceType("xs:string*", store, sheet, null);
        assertThat(st).isNotNull();

        assertThat(LoaderUtils.resolvePrefixForNameTest(store, sheet, "#default")).isNull();
        assertThat(LoaderUtils.resolvePrefixForNameTest(store, sheet, "xs")).isEqualTo("http://www.w3.org/2001/XMLSchema");
        assertThatThrownBy(() -> LoaderUtils.resolvePrefixForNameTest(store, sheet, "unknown"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0280");
    }

    @Test
    void testValidateAllowedAttributes() throws Exception {
        String xml3 = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="3.0">
                    <xsl:template name="t" invalid-attr="val"/>
                    <xsl:template name="t2" xsl:invalid="val"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store3 = parseXml(xml3);
        int t = findFirstElement(store3, "template");
        int t2 = findElementWithAttr(store3, "template", "name", "t2");

        assertThatThrownBy(() -> LoaderUtils.validateAllowedAttributes(store3, t, Set.of("name"), "3.0"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");

        assertThatThrownBy(() -> LoaderUtils.validateAllowedAttributes(store3, t2, Set.of("name"), "3.0"))
                .isInstanceOf(XsltStaticError.class)
                .hasMessageContaining("XTSE0090");

        // In 4.0 forwards compatibility mode, unknown unprefixed attribute is allowed
        String xml4 = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" version="4.0">
                    <xsl:template name="t" unknown-attr="val"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store4 = parseXml(xml4);
        int t4 = findFirstElement(store4, "template");
        LoaderUtils.validateAllowedAttributes(store4, t4, Set.of("name"), "4.0");
    }

    @Test
    void testParseContextRoot() throws Exception {
        String xml = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:my="http://example.com"
                                version="3.0" expand-text="yes">
                    <xsl:template name="t"/>
                </xsl:stylesheet>
                """;
        FlatNodeStore store = parseXml(xml);
        int root = findFirstElement(store, "stylesheet");

        ParseContext ctx = ParseContext.root(store, root);
        assertThat(ctx.version()).isEqualTo("3.0");
        assertThat(ctx.expandText()).isTrue();
        assertThat(ctx.namespaces()).containsEntry("my", "http://example.com");
        assertThat(ctx.declaredAccumulators()).isNotNull().isEmpty();
    }
}

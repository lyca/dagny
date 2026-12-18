// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.DynamicError;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class XmlNamespaceTrackerTest {

    @Test
    void testDeepNesting5000Elements() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();
        int maxDepth = 5_000;

        for (int i = 0; i < maxDepth; i++) {
            tracker.pushElement("", "e" + i, "");
            if (i % 500 == 0) {
                attrs.clear();
                tracker.declareNamespace("p" + i, "urn:ns:" + i, false, false, attrs);
                assertThat(attrs.getString("xmlns:p" + i)).isEqualTo("urn:ns:" + i);
            }
        }
        assertThat(tracker.depth()).isEqualTo(maxDepth);
        assertThat(tracker.currentLocalName()).isEqualTo("e4999");
        assertThat(tracker.getInScopeUri("p0")).isEqualTo("urn:ns:0");
        assertThat(tracker.getInScopeUri("p4500")).isEqualTo("urn:ns:4500");

        for (int i = maxDepth - 1; i >= 0; i--) {
            String popped = tracker.popElement("", "e" + i);
            assertThat(popped).isEqualTo("e" + i);
            if (i == 4500) {
                assertThat(tracker.getInScopeUri("p4500")).isNull();
                assertThat(tracker.getInScopeUri("p4000")).isEqualTo("urn:ns:4000");
            }
        }
        assertThat(tracker.isEmpty()).isTrue();
        assertThat(tracker.depth()).isZero();
        assertThat(tracker.getInScopeUri("p0")).isNull();
    }

    @Test
    void testNamespaceShadowingAndPopRestoration() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        tracker.pushElement("a", "root", "urn:v1");
        tracker.declareNamespace("a", "urn:v1", false, false, attrs);
        assertThat(attrs.getString("xmlns:a")).isEqualTo("urn:v1");
        assertThat(tracker.getInScopeUri("a")).isEqualTo("urn:v1");

        // Child redeclaring same URI -> suppressed (no duplicate xmlns)
        attrs.clear();
        tracker.pushElement("a", "same", "urn:v1");
        tracker.declareNamespace("a", "urn:v1", false, false, attrs);
        assertThat(attrs.isEmpty()).isTrue();
        assertThat(tracker.getInScopeUri("a")).isEqualTo("urn:v1");

        // Grandchild shadows prefix 'a' with 'urn:v2'
        attrs.clear();
        tracker.pushElement("a", "shadow", "urn:v2");
        tracker.declareNamespace("a", "urn:v2", false, false, attrs);
        assertThat(attrs.getString("xmlns:a")).isEqualTo("urn:v2");
        assertThat(tracker.getInScopeUri("a")).isEqualTo("urn:v2");

        // Pop grandchild -> 'urn:v1' restored
        tracker.popElement("a", "shadow");
        assertThat(tracker.getInScopeUri("a")).isEqualTo("urn:v1");

        tracker.popElement("a", "same");
        assertThat(tracker.getInScopeUri("a")).isEqualTo("urn:v1");

        tracker.popElement("a", "root");
        assertThat(tracker.getInScopeUri("a")).isNull();
    }

    @Test
    void testDefaultNamespaceAndXmlnsEmptyUndeclaration() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        // Root with no default namespace -> xmlns="" is a no-op
        tracker.pushElement("", "root", "");
        tracker.declareNamespace("", "", false, false, attrs);
        assertThat(attrs.isEmpty()).isTrue();
        assertThat(tracker.hasActiveDefaultNamespace()).isFalse();

        // Child in default namespace urn:def
        attrs.clear();
        tracker.pushElement("", "a", "urn:def");
        tracker.declareNamespace("", "urn:def", false, false, attrs);
        assertThat(attrs.getString("xmlns")).isEqualTo("urn:def");
        assertThat(tracker.hasActiveDefaultNamespace()).isTrue();
        assertThat(tracker.getInScopeUri("")).isEqualTo("urn:def");

        // Grandchild in no namespace -> xmlns="" emitted and active default becomes false
        attrs.clear();
        tracker.pushElement("", "b", "");
        tracker.declareNamespace("", "", false, false, attrs);
        assertThat(attrs.getString("xmlns")).isEmpty();
        assertThat(tracker.hasActiveDefaultNamespace()).isFalse();
        assertThat(tracker.getInScopeUri("")).isEmpty();

        // Pop grandchild -> default namespace urn:def restored
        tracker.popElement("", "b");
        assertThat(tracker.hasActiveDefaultNamespace()).isTrue();
        assertThat(tracker.getInScopeUri("")).isEqualTo("urn:def");

        tracker.popElement("", "a");
        assertThat(tracker.hasActiveDefaultNamespace()).isFalse();
        tracker.popElement("", "root");
    }

    @Test
    void testXml11PrefixUndeclarationAndUndeclareMissingNamespaces() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        tracker.pushElement("", "root", "urn:def");
        tracker.declareNamespace("", "urn:def", true, false, attrs);
        tracker.declareNamespace("p", "urn:p", true, false, attrs);
        tracker.declareNamespace("q", "urn:q", true, false, attrs);
        assertThat(tracker.getInScopeUri("p")).isEqualTo("urn:p");
        assertThat(tracker.getInScopeUri("q")).isEqualTo("urn:q");

        // XML 1.0 (undeclarePrefixes=false): xmlns:p="" ignored
        attrs.clear();
        tracker.pushElement("", "child10", "");
        tracker.declareNamespace("p", "", false, false, attrs);
        assertThat(attrs.isEmpty()).isTrue();
        assertThat(tracker.getInScopeUri("p")).isEqualTo("urn:p");
        tracker.popElement("", "child10");

        // XML 1.1 (undeclarePrefixes=true): xmlns:p="" emitted
        attrs.clear();
        tracker.pushElement("", "child11", "");
        tracker.declareNamespace("p", "", true, false, attrs);
        assertThat(attrs.getString("xmlns:p")).isEmpty();
        assertThat(tracker.getInScopeUri("p")).isEmpty();

        // undeclareMissingNamespaces undeclares default and 'q', keeping 'p' (already explicit) and 'keep'
        attrs.clear();
        tracker.undeclareMissingNamespaces(Map.of(), true, attrs);
        assertThat(attrs.getString("xmlns")).isEmpty();
        assertThat(attrs.getString("xmlns:q")).isEmpty();
        assertThat(attrs.containsKey("xmlns:p")).isFalse();

        tracker.popElement("", "child11");
        assertThat(tracker.getInScopeUri("p")).isEqualTo("urn:p");
        assertThat(tracker.getInScopeUri("q")).isEqualTo("urn:q");
        tracker.popElement("", "root");
    }

    @Test
    void testInheritNamespacesFlagAndConflictErrors() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        assertThat(tracker.isCurrentElementInheritNamespaces()).isTrue();
        tracker.pushElement("", "parent", "");
        assertThat(tracker.isCurrentElementInheritNamespaces()).isTrue();
        tracker.setCurrentElementInheritNamespaces(false);
        assertThat(tracker.isCurrentElementInheritNamespaces()).isFalse();

        // XTDE0440: adding non-empty default namespace to unprefixed element in no namespace
        assertThatThrownBy(() -> tracker.declareNamespace("", "urn:conflict", false, false, attrs))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("XTDE0440");

        // XTDE0430: conflicting explicit declarations for same prefix on same element
        tracker.declareNamespace("x", "urn:one", false, false, attrs);
        assertThatThrownBy(() -> tracker.declareNamespace("x", "urn:two", false, false, attrs))
                .isInstanceOf(DynamicError.class)
                .hasMessageContaining("XTDE0430");

        // Child defaults back to inherit=true
        tracker.pushElement("", "child", "");
        assertThat(tracker.isCurrentElementInheritNamespaces()).isTrue();
        tracker.popElement("", "child");
        assertThat(tracker.isCurrentElementInheritNamespaces()).isFalse();
        tracker.popElement("", "parent");
    }

    @Test
    void testGenerateInventedPrefixAndElementPrefixRewriting() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        tracker.pushElement("p", "elem", "urn:orig");
        tracker.declareNamespace("p_0", "urn:taken", false, false, attrs);
        attrs.put("xmlns:p_1", "urn:pending");

        String invented = tracker.generateInventedPrefix("p", attrs);
        assertThat(invented).isEqualTo("p_2");

        // Declaring prefix 'p' with a different URI rewrites current element's prefix to invented prefix
        tracker.declareNamespace("p", "urn:new", false, false, attrs);
        assertThat(tracker.currentPrefix()).isEqualTo("p_2");
        assertThat(tracker.currentQName()).isEqualTo("p_2:elem");
        assertThat(attrs.getString("xmlns:p_2")).isEqualTo("urn:orig");
        assertThat(attrs.getString("xmlns:p")).isEqualTo("urn:new");
        assertThat(tracker.getInScopeUri("p_2")).isEqualTo("urn:orig");
        assertThat(tracker.getInScopeUri("p")).isEqualTo("urn:new");

        tracker.popElement("p", "elem");
    }

    @Test
    void testHtml5NamespaceSuppressionAndAttributePromotion() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        PendingAttributeList attrs = new PendingAttributeList();

        tracker.pushElement("", "html", HtmlSerializationSupport.XHTML_NS);
        // Suppress SVG namespace on HTML5 element
        tracker.declareNamespace("s", "http://www.w3.org/2000/svg", false, true, attrs);
        assertThat(attrs.isEmpty()).isTrue();
        assertThat(tracker.getInScopeUri("s")).isNull();
        assertThat(tracker.getSuppressedHtml5Uri("s")).isEqualTo("http://www.w3.org/2000/svg");

        // Child element inherits suppressed prefix; attribute promotes it lazily
        tracker.pushElement("", "div", HtmlSerializationSupport.XHTML_NS);
        tracker.promoteSuppressedPrefixForAttribute("s:attr", attrs);
        assertThat(attrs.getString("xmlns:s")).isEqualTo("http://www.w3.org/2000/svg");
        assertThat(tracker.getInScopeUri("s")).isEqualTo("http://www.w3.org/2000/svg");

        tracker.popElement("", "div");
        assertThat(tracker.getInScopeUri("s")).isNull();
        assertThat(tracker.getSuppressedHtml5Uri("s")).isEqualTo("http://www.w3.org/2000/svg");

        tracker.popElement("", "html");
        assertThat(tracker.getSuppressedHtml5Uri("s")).isNull();
    }

    @Test
    void testSuppressIndentationAndCdataMatching() {
        XmlNamespaceTracker tracker = new XmlNamespaceTracker();
        OutputProperties props = new OutputProperties(
                "xml", false, Set.of("Q{urn:c}code"), null, null, "UTF-8", true,
                null, true, null, "1.0", null, true, true, true,
                null, false, false, null, null, Set.of("pre")
        );

        tracker.pushElement("p", "pre", "urn:p");
        assertThat(tracker.isSuppressIndentation(props)).isTrue();
        tracker.pushElement("c", "code", "urn:c");
        assertThat(tracker.isSuppressIndentation(props)).isTrue();
        assertThat(tracker.isCdataSectionElement(props)).isTrue();
        tracker.popElement("c", "code");
        tracker.popElement("p", "pre");
        assertThat(tracker.isSuppressIndentation(props)).isFalse();
        assertThat(tracker.isCdataSectionElement(props)).isFalse();
    }
}

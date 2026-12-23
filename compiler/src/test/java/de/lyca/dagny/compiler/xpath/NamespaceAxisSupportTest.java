// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.jaxp.DagnyTransformer;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.MemorySegmentNodeStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.transform.Templates;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end tests for XSLT 3.0 {@code namespace::} axis support, {@code xsl:supports-namespace-axis}
 * capability configuration, {@code XPST0010} enforcement, off-heap parity, and streaming.
 */
class NamespaceAxisSupportTest {

    private static final String OFFHEAP_THRESHOLD_PROP = "dagny.nodestore.offheap.thresholdBytes";

    private static final String SAMPLE_XML = """
            <root xmlns="urn:default" xmlns:a="urn:a" xmlns:b="urn:b" attr="v">
                <child xmlns="" xmlns:a="urn:a-override" xmlns:c="urn:c" id="1">text</child>
            </root>
            """;

    private static String transform(DagnyTransformerFactory factory, String xslt, String xml) throws Exception {
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        StringWriter out = new StringWriter();
        templates.newTransformer().transform(new StreamSource(new StringReader(xml)), new StreamResult(out));
        return out.toString();
    }

    private static Throwable rootCause(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur;
    }

    @Test
    void systemPropertySupportsNamespaceAxisAtCompileTimeAndRuntime() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="text"/>
                    <xsl:template match="/">
                        <xsl:text>rt=</xsl:text>
                        <xsl:value-of select="system-property('xsl:supports-namespace-axis')"/>
                        <xsl:text>;ct=</xsl:text>
                        <xsl:text use-when="system-property('xsl:supports-namespace-axis') = 'yes'">yes</xsl:text>
                        <xsl:text use-when="system-property('xsl:supports-namespace-axis') = 'no'">no</xsl:text>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory defaultFactory = new DagnyTransformerFactory();
        assertThat(defaultFactory.getAttribute("supports-namespace-axis")).isEqualTo(true);
        assertThat(transform(defaultFactory, xslt, "<r/>")).isEqualTo("rt=yes;ct=yes");

        DagnyTransformerFactory disabledFactory = new DagnyTransformerFactory();
        disabledFactory.setAttribute("supports-namespace-axis", false);
        assertThat(disabledFactory.getAttribute("supports-namespace-axis")).isEqualTo(false);
        assertThat(transform(disabledFactory, xslt, "<r/>")).isEqualTo("rt=no;ct=no");
    }

    @Test
    void namespaceAxisSemanticsOrderParentAndGenerateIdStability() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="text"/>
                    <xsl:template match="/*">
                        <xsl:variable name="root" select="."/>
                        <xsl:variable name="child" select="*[1]"/>
                        <xsl:text>root-xml=</xsl:text>
                        <xsl:value-of select="namespace::xml"/>
                        <xsl:text>|root-a=</xsl:text>
                        <xsl:value-of select="namespace::a"/>
                        <xsl:text>|child-all=</xsl:text>
                        <xsl:for-each select="$child/namespace::*">
                            <xsl:sort select="name()"/>
                            <xsl:value-of select="concat(name(), '=', ., ',')"/>
                        </xsl:for-each>
                        <xsl:text>|parent-match=</xsl:text>
                        <xsl:value-of select="($child/namespace::a/parent::* is $child) and ($child/namespace::xml/.. is $child)"/>
                        <xsl:text>|doc-order=</xsl:text>
                        <xsl:value-of select="($root &lt;&lt; $root/namespace::a) and ($root/namespace::a &lt;&lt; $root/@attr) and ($root/namespace::a &lt;&lt; $child)"/>
                        <xsl:text>|id-stable=</xsl:text>
                        <xsl:value-of select="generate-id($child/namespace::a) eq generate-id($child/namespace::a)"/>
                        <xsl:text>|id-distinct=</xsl:text>
                        <xsl:value-of select="generate-id($root/namespace::a) ne generate-id($child/namespace::a) and generate-id($child/namespace::a) ne generate-id($child/namespace::b)"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String result = transform(new DagnyTransformerFactory(), xslt, SAMPLE_XML);
        assertThat(result).isEqualTo(
                "root-xml=http://www.w3.org/XML/1998/namespace"
                        + "|root-a=urn:a"
                        + "|child-all=a=urn:a-override,b=urn:b,c=urn:c,xml=http://www.w3.org/XML/1998/namespace,"
                        + "|parent-match=true"
                        + "|doc-order=true"
                        + "|id-stable=true"
                        + "|id-distinct=true"
        );
    }

    @Test
    void namespaceAxisOffHeapMemorySegmentParity(@TempDir Path dir) throws Exception {
        Path xmlFile = dir.resolve("namespaces.xml");
        Files.writeString(xmlFile, SAMPLE_XML);

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="text"/>
                    <xsl:template match="/*">
                        <xsl:for-each select="descendant-or-self::*">
                            <xsl:value-of select="local-name()"/>
                            <xsl:text>:</xsl:text>
                            <xsl:for-each select="namespace::*">
                                <xsl:sort select="name()"/>
                                <xsl:value-of select="concat(name(), '=', ., ';')"/>
                            </xsl:for-each>
                            <xsl:text>p=</xsl:text>
                            <xsl:value-of select="local-name(namespace::xml/parent::*)"/>
                            <xsl:text>|id=</xsl:text>
                            <xsl:value-of select="generate-id(namespace::a) eq generate-id(namespace::a)"/>
                            <xsl:text>&#10;</xsl:text>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));

        DagnyTransformer heapTransformer = (DagnyTransformer) templates.newTransformer();
        StringWriter heapOut = new StringWriter();
        heapTransformer.transform(new StreamSource(xmlFile.toFile()), new StreamResult(heapOut));
        assertThat(heapTransformer.getController().initialDocument()).isInstanceOf(FlatNodeStore.class);

        String prevProp = System.getProperty(OFFHEAP_THRESHOLD_PROP);
        System.setProperty(OFFHEAP_THRESHOLD_PROP, "64");
        try {
            DagnyTransformer offheapTransformer = (DagnyTransformer) templates.newTransformer();
            StringWriter offheapOut = new StringWriter();
            offheapTransformer.transform(new StreamSource(xmlFile.toFile()), new StreamResult(offheapOut));

            assertThat(offheapTransformer.getController().initialDocument()).isInstanceOf(MemorySegmentNodeStore.class);
            assertThat(offheapOut.toString()).isEqualTo(heapOut.toString());
            assertThat(offheapOut.toString()).contains("root:=urn:default;a=urn:a;b=urn:b;xml=http://www.w3.org/XML/1998/namespace;p=root|id=true");
            assertThat(offheapOut.toString()).contains("child:a=urn:a-override;b=urn:b;c=urn:c;xml=http://www.w3.org/XML/1998/namespace;p=child|id=true");
        } finally {
            if (prevProp == null) {
                System.clearProperty(OFFHEAP_THRESHOLD_PROP);
            } else {
                System.setProperty(OFFHEAP_THRESHOLD_PROP, prevProp);
            }
        }
    }

    @Test
    void namespaceAxisWorksInStreamableMode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="yes" on-no-match="shallow-skip"/>
                    <xsl:output method="text"/>
                    <xsl:template match="item">
                        <xsl:value-of select="@id"/>
                        <xsl:text>:</xsl:text>
                        <xsl:value-of select="namespace::p"/>
                        <xsl:text>,</xsl:text>
                        <xsl:value-of select="count(namespace::*)"/>
                        <xsl:text>;</xsl:text>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <items xmlns:p="urn:outer">
                    <item id="1"/>
                    <item id="2" xmlns:p="urn:inner" xmlns:q="urn:q"/>
                </items>
                """;

        String result = transform(new DagnyTransformerFactory(), xslt, xml);
        assertThat(result).isEqualTo("1:urn:outer,2;2:urn:inner,3;");
    }

    @Test
    void disabledNamespaceAxisRaisesXpst0010AndRespectsUseWhenAndNamespaceNodeTest() throws Exception {
        DagnyTransformerFactory disabledFactory = new DagnyTransformerFactory();
        disabledFactory.setAttribute("supports-namespace-axis", false);

        String selectAxisXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/*">
                        <xsl:value-of select="count(namespace::*)"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> disabledFactory.newTemplates(new StreamSource(new StringReader(selectAxisXslt))))
                .isInstanceOf(TransformerConfigurationException.class)
                .satisfies(e -> {
                    Throwable cause = rootCause(e);
                    assertThat(cause).isInstanceOf(StaticError.class);
                    assertThat(((StaticError) cause).getErrorCode()).isEqualTo("XPST0010");
                });

        String patternAxisXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="namespace::a">matched</xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> disabledFactory.newTemplates(new StreamSource(new StringReader(patternAxisXslt))))
                .isInstanceOf(TransformerConfigurationException.class)
                .satisfies(e -> {
                    Throwable cause = rootCause(e);
                    assertThat(cause).isInstanceOf(StaticError.class);
                    assertThat(((StaticError) cause).getErrorCode()).isEqualTo("XPST0010");
                });

        // Guarding namespace:: with use-when and using match="namespace-node()" must still succeed
        String guardedXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output method="text"/>
                    <xsl:template match="namespace-node()">ns</xsl:template>
                    <xsl:template match="/*">
                        <xsl:value-of use-when="system-property('xsl:supports-namespace-axis') = 'yes'" select="count(namespace::*)"/>
                        <xsl:value-of use-when="system-property('xsl:supports-namespace-axis') = 'no'" select="'fallback'"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(transform(disabledFactory, guardedXslt, "<r xmlns:a='urn:a'/>")).isEqualTo("fallback");

        // Dynamic xsl:evaluate using namespace:: when disabled fails with XTDE3160 wrapping XPST0010
        String dynamicXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/*">
                        <xsl:evaluate xpath="'count(namespace::*)'" context-item="."/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(disabledFactory, dynamicXslt, "<r xmlns:a='urn:a'/>"))
                .hasMessageContaining("XTDE3160")
                .hasStackTraceContaining("XPST0010");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Templates;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

class DagnyTransformerFactoryTest {

    @Test
    void testFactoryInstantiationAndSpiLookup() {
        TransformerFactory factory = new DagnyTransformerFactory();
        assertThat(factory).isNotNull();

        TransformerFactory spiFactory = TransformerFactory.newInstance(
                "de.lyca.dagny.jaxp.DagnyTransformerFactory",
                DagnyTransformerFactory.class.getClassLoader()
        );
        assertThat(spiFactory).isInstanceOf(DagnyTransformerFactory.class);
    }

    @Test
    void testTransformViaJaxp() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <response>
                            <greeting><xsl:value-of select="user/name"/></greeting>
                        </response>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = """
                <user>
                    <name>Dagny User</name>
                </user>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        assertThat(transformer).isNotNull();

        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        String result = writer.toString();
        assertThat(result).contains("<response>");
        assertThat(result).contains("<greeting>Dagny User</greeting>");
        assertThat(result).contains("</response>");
    }

    @Test
    void testTemplatesReuseAcrossMultipleTransformers() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <card id="{@id}">
                            <title><xsl:value-of select="item/title"/></title>
                        </card>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformerFactory factory = new DagnyTransformerFactory();
        Templates templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));
        assertThat(templates).isNotNull();

        // Run transformation 1
        Transformer t1 = templates.newTransformer();
        StringWriter w1 = new StringWriter();
        t1.transform(new StreamSource(new StringReader("<item><title>Item One</title></item>")), new StreamResult(w1));
        assertThat(w1.toString()).contains("<title>Item One</title>");

        // Run transformation 2
        Transformer t2 = templates.newTransformer();
        StringWriter w2 = new StringWriter();
        t2.transform(new StreamSource(new StringReader("<item><title>Item Two</title></item>")), new StreamResult(w2));
        assertThat(w2.toString()).contains("<title>Item Two</title>");
    }

    @Test
    void testNewTemplatesFromStreamSourceWithFileUri(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path xsltFile = tempDir.resolve("test.xsl");
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <ok/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        java.nio.file.Files.writeString(xsltFile, xslt);
        TransformerFactory factory = new DagnyTransformerFactory();
        StreamSource src = new StreamSource(xsltFile.toFile());
        Templates templates = factory.newTemplates(src);
        assertThat(templates).isNotNull();
    }

    @Test
    void testScopedNamePoolIsolation() throws Exception {
        DagnyTransformerFactory f1 = new DagnyTransformerFactory();
        DagnyTransformerFactory f2 = new DagnyTransformerFactory();

        assertThat(f1.getNamePool()).isNotNull();
        assertThat(f2.getNamePool()).isNotNull();
        assertThat(f1.getNamePool()).isNotSameAs(f2.getNamePool());

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTemplates t1 = (DagnyTemplates) f1.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTemplates t2 = (DagnyTemplates) f2.newTemplates(new StreamSource(new StringReader(xslt)));

        assertThat(f1.getNamePool().isFrozen()).isFalse();
        assertThat(f2.getNamePool().isFrozen()).isFalse();
        assertThat(t1.getNamePool().isFrozen()).isTrue();
        assertThat(t2.getNamePool().isFrozen()).isTrue();
        assertThat(t1.getNamePool()).isNotSameAs(f1.getNamePool());
        assertThat(t2.getNamePool()).isNotSameAs(f2.getNamePool());

        DagnyTransformer tr1 = (DagnyTransformer) t1.newTransformer();
        DagnyTransformer tr2 = (DagnyTransformer) t2.newTransformer();

        assertThat(tr1.getNamePool()).isNotSameAs(t1.getNamePool()).matches(p -> p.isDescendantOf(t1.getNamePool()));
        assertThat(tr2.getNamePool()).isNotSameAs(t2.getNamePool()).matches(p -> p.isDescendantOf(t2.getNamePool()));
    }

    @Test
    void testExplicitNamePoolPropagation() throws Exception {
        NamePool customPool = new NamePool();
        DagnyTransformerFactory factory = new DagnyTransformerFactory(customPool);
        assertThat(factory.getNamePool()).isSameAs(customPool);

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <target-element attr="hello"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<input-element input-attr='val'/>";

        DagnyTemplates templates = (DagnyTemplates) factory.newTemplates(new StreamSource(new StringReader(xslt)));
        DagnyTransformer transformer = (DagnyTransformer) templates.newTransformer();
        assertThat(templates.getNamePool().isFrozen()).isTrue();
        NamePool preTransformOverlay = transformer.getNamePool();
        assertThat(preTransformOverlay).isNotSameAs(templates.getNamePool());
        assertThat(preTransformOverlay.isDescendantOf(templates.getNamePool())).isTrue();

        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader(xml)), new StreamResult(writer));

        assertThat(writer.toString()).contains("<target-element");
        assertThat(customPool.findLocalNameCode("input-element")).isEqualTo(-1);
        assertThat(templates.getNamePool().findLocalNameCode("input-element")).isEqualTo(-1);
        assertThat(preTransformOverlay.findLocalNameCode("input-element")).isGreaterThanOrEqualTo(0);
        NamePool postTransformOverlay = transformer.getNamePool();
        assertThat(postTransformOverlay).isNotSameAs(preTransformOverlay);
        assertThat(postTransformOverlay.findLocalNameCode("input-element")).isEqualTo(-1);
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Verify Controller.current() remains unbound outside transform scope")
    void testNoControllerLeakAfterTransform() throws Exception {
        assertThat(de.lyca.dagny.runtime.transform.Controller.current()).isNull();

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>test</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformerFactory factory = new DagnyTransformerFactory();
        Transformer transformer = factory.newTransformer(new StreamSource(new StringReader(xslt)));
        StringWriter writer = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));

        assertThat(writer.toString()).contains("<out>test</out>");
        assertThat(de.lyca.dagny.runtime.transform.Controller.current()).isNull();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Default collation stack is popped symmetrically on normal completion and exception")
    void testDefaultCollationPoppedSymmetrically() throws Exception {
        String okXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                    <xsl:template match="/">
                        <eq><xsl:value-of select="'A' = 'a'"/></eq>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String errXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                    <xsl:template match="/">
                        <out>ok</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        DagnyTransformer okTr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(okXslt)));
        StringWriter writer = new StringWriter();
        okTr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));
        assertThat(writer.toString()).contains("<eq>true</eq>");
        assertThat(okTr.controller().defaultCollationStack()).isEmpty();

        DagnyTransformer errTr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(errXslt)));
        errTr.setParameter("initial-mode", "missing-mode");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                errTr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);
        assertThat(errTr.controller().defaultCollationStack()).isEmpty();
    }

    @Test
    @org.junit.jupiter.api.DisplayName("Template-level bytecode unwinds stacks on exception inside xsl:try and uncaught template errors")
    void testTemplateStackUnwindingOnTryCatchAndUncaughtError() throws Exception {
        String tryXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:call-template name="fail-template">
                                    <xsl:with-param name="p" select="'val'" tunnel="yes"/>
                                </xsl:call-template>
                                <xsl:catch>recovered</xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                    <xsl:template name="fail-template" as="xs:string"
                                  default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                        <xsl:param name="p" tunnel="yes"/>
                        <xsl:message terminate="yes">abort:<xsl:value-of select="$p"/></xsl:message>
                        <xsl:sequence select="'unreachable'"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        DagnyTransformer tr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(tryXslt)));
        StringWriter writer = new StringWriter();
        tr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(writer));
        assertThat(writer.toString()).contains("<out>recovered</out>");
        assertThat(tr.controller().defaultCollationStack()).isEmpty();
        assertThat(tr.controller().templateFrameStack()).isEmpty();
        assertThat(tr.controller().messageDepth()).isZero();
        assertThat(tr.controller().temporaryOutputDepth()).isZero();
        assertThat(tr.controller().modeStack()).containsExactly("#default");

        String uncaughtXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"
                                  default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                        <xsl:message terminate="yes">boom</xsl:message>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        DagnyTransformer uncaughtTr = (DagnyTransformer) factory.newTransformer(new StreamSource(new StringReader(uncaughtXslt)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                uncaughtTr.transform(new StreamSource(new StringReader("<root/>")), new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class);
        assertThat(uncaughtTr.controller().defaultCollationStack()).isEmpty();
        assertThat(uncaughtTr.controller().templateFrameStack()).isEmpty();
        assertThat(uncaughtTr.controller().messageDepth()).isZero();
        assertThat(uncaughtTr.controller().temporaryOutputDepth()).isZero();
    }

    @Test
    void testConcurrentCompilationAndExecutionOnVirtualThreads() throws Exception {
        DagnyTransformerFactory sharedFactory = new DagnyTransformerFactory();
        List<String> stylesheets = List.of(
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <s0>
                            <xsl:iterate select="1 to 4">
                                <xsl:param name="acc" select="0"/>
                                <xsl:on-completion><xsl:value-of select="$acc"/></xsl:on-completion>
                                <xsl:next-iteration>
                                    <xsl:with-param name="acc" select="$acc + ."/>
                                </xsl:next-iteration>
                            </xsl:iterate>
                        </s0>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <s1>
                            <xsl:merge>
                                <xsl:merge-source select="/root/a" sort-before-merge="yes">
                                    <xsl:merge-key select="@k"/>
                                </xsl:merge-source>
                                <xsl:merge-action>
                                    <g k="{current-merge-key()}"><xsl:value-of select="string-join(current-merge-group(), ',')"/></g>
                                </xsl:merge-action>
                            </xsl:merge>
                        </s1>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="s" streamable="yes"/>
                    <xsl:template match="/" mode="s">
                        <s2><xsl:value-of select="root/item[1]"/></s2>
                    </xsl:template>
                    <xsl:template match="/">
                        <xsl:apply-templates select="." mode="s"/>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="urn:test" exclude-result-prefixes="f">
                    <xsl:function name="f:triple" cache="yes">
                        <xsl:param name="n"/>
                        <xsl:sequence select="$n * 3"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <s3><xsl:value-of select="f:triple(7) + f:triple(7)"/></s3>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/"
                                  default-collation="http://www.w3.org/2005/xpath-functions/collation/html-ascii-case-insensitive">
                        <s4><xsl:value-of select="'Foo' = 'FOO'"/></s4>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <s5>
                            <xsl:try>
                                <xsl:value-of select="1 div 0"/>
                                <xsl:catch><xsl:text>caught</xsl:text></xsl:catch>
                            </xsl:try>
                        </s5>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <s6>
                            <xsl:for-each-group select="/root/a" group-by="@k">
                                <xsl:value-of select="concat(current-grouping-key(), ':', count(current-group()), ';')"/>
                            </xsl:for-each-group>
                        </s6>
                    </xsl:template>
                </xsl:stylesheet>
                """,
                """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <s7>
                            <xsl:text>ok-</xsl:text>
                            <xsl:value-of select="count(/root/a)"/>
                        </s7>
                    </xsl:template>
                </xsl:stylesheet>
                """
        );
        List<String> expectedSnippets = List.of(
                "<s0>10</s0>",
                "<s1><g k=\"1\">x,z</g><g k=\"2\">y</g></s1>",
                "<s2>alpha</s2>",
                "<s3>42</s3>",
                "<s4>true</s4>",
                "<s5>caught</s5>",
                "<s6>1:2;2:1;</s6>",
                "<s7>ok-3</s7>"
        );
        String inputXml = "<root><a k=\"1\">x</a><a k=\"2\">y</a><a k=\"1\">z</a><item>alpha</item></root>";

        int workers = stylesheets.size();
        CyclicBarrier barrier = new CyclicBarrier(workers);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>(workers);
            for (int i = 0; i < workers; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    barrier.await();
                    Templates templates = sharedFactory.newTemplates(new StreamSource(new StringReader(stylesheets.get(idx))));
                    Transformer transformer = templates.newTransformer();
                    StringWriter out = new StringWriter();
                    transformer.transform(new StreamSource(new StringReader(inputXml)), new StreamResult(out));
                    return out.toString();
                }));
            }
            for (int i = 0; i < workers; i++) {
                assertThat(futures.get(i).get()).contains(expectedSnippets.get(i));
            }
        }
    }

    @Test
    void testConcurrentNewTemplatesWithUriResolverAndStaticParamsOnVirtualThreads() throws Exception {
        DagnyTransformerFactory sharedFactory = new DagnyTransformerFactory();
        int workers = 24;
        sharedFactory.setURIResolver((href, base) -> {
            if (href != null && href.startsWith("urn:mod:")) {
                String id = href.substring("urn:mod:".length());
                String included = """
                        <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                            <xsl:template name="emit-mod-%s">
                                <mod>%s</mod>
                            </xsl:template>
                        </xsl:stylesheet>
                        """.formatted(id, id);
                return new StreamSource(new StringReader(included), href);
            }
            return null;
        });
        sharedFactory.setStaticParameters(java.util.Map.of(
                "env", de.lyca.dagny.runtime.xdm.StringValue.of("prod")
        ));

        CyclicBarrier barrier = new CyclicBarrier(workers);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<String>> futures = new ArrayList<>(workers);
            for (int i = 0; i < workers; i++) {
                final int idx = i;
                String mainXslt = """
                        <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                            <xsl:param name="env" static="yes" select="'dev'"/>
                            <xsl:include href="urn:mod:%d"/>
                            <xsl:template match="/">
                                <res id="%d" env="{$env}">
                                    <xsl:call-template name="emit-mod-%d"/>
                                </res>
                            </xsl:template>
                        </xsl:stylesheet>
                        """.formatted(idx, idx, idx);
                futures.add(executor.submit(() -> {
                    barrier.await();
                    Templates templates = sharedFactory.newTemplates(
                            new StreamSource(new StringReader(mainXslt), "urn:main:" + idx));
                    StringWriter out = new StringWriter();
                    templates.newTransformer().transform(
                            new StreamSource(new StringReader("<root/>")), new StreamResult(out));
                    return out.toString();
                }));
            }
            for (int i = 0; i < workers; i++) {
                assertThat(futures.get(i).get())
                        .contains("id=\"" + i + "\"")
                        .contains("env=\"prod\"")
                        .contains("<mod>" + i + "</mod>");
            }
        }

        // Concurrent updates to URIResolver and staticParameters alongside newTemplates() must remain lock-free and race-safe
        DagnyTransformerFactory mutatingFactory = new DagnyTransformerFactory();
        String simpleXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" static="yes" select="'init'"/>
                    <xsl:template match="/"><v><xsl:value-of select="$p"/></v></xsl:template>
                </xsl:stylesheet>
                """;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>();
            for (int t = 0; t < 16; t++) {
                final int tid = t;
                tasks.add(executor.submit(() -> {
                    for (int iter = 0; iter < 5; iter++) {
                        mutatingFactory.setURIResolver((h, b) -> null);
                        mutatingFactory.setStaticParameters(java.util.Map.of(
                                "p", de.lyca.dagny.runtime.xdm.StringValue.of("v-" + tid + "-" + iter)));
                        Templates tpl = mutatingFactory.newTemplates(new StreamSource(new StringReader(simpleXslt)));
                        assertThat(tpl).isNotNull();
                    }
                    return null;
                }));
            }
            for (Future<?> f : tasks) {
                f.get();
            }
        }
    }
}

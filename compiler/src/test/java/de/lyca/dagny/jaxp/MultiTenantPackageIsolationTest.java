// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp;

import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import org.junit.jupiter.api.Test;

import javax.xml.transform.Templates;
import javax.xml.transform.TransformerException;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MultiTenantPackageIsolationTest {

    private static final String PKG_URI = "http://example.com/tenant-pkg";
    private static final String PKG_VERSION = "1.0";

    private static String tenantPackageXml(String marker) {
        return """
                <xsl:package version="3.0"
                             name="http://example.com/tenant-pkg"
                             package-version="1.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:t="http://example.com/tenant-ns"
                             exclude-result-prefixes="t">
                    <xsl:function name="t:identify" visibility="public">
                        <xsl:sequence select="'%s'"/>
                    </xsl:function>
                    <xsl:template name="main" visibility="public">
                        <pkg-result>%s</pkg-result>
                    </xsl:template>
                </xsl:package>
                """.formatted(marker, marker);
    }

    @Test
    void concurrentVirtualThreadsIsolateUsePackageAndFnTransformAcrossFactories() throws Exception {
        String usePackageAndFnTransformXslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:t="http://example.com/tenant-ns"
                                exclude-result-prefixes="t">
                    <xsl:use-package name="http://example.com/tenant-pkg" package-version="1.0"/>
                    <xsl:template match="/">
                        <out>
                            <use-pkg><xsl:value-of select="t:identify()"/></use-pkg>
                            <fn-pkg><xsl:copy-of select="transform(map {
                                'package-name': 'http://example.com/tenant-pkg',
                                'package-version': '1.0',
                                'initial-template': QName('', 'main'),
                                'delivery-format': 'raw'
                            })?output"/></fn-pkg>
                            <nested-fn><xsl:copy-of select="transform(map {
                                'stylesheet-text': '&lt;xsl:stylesheet version=&quot;3.0&quot; xmlns:xsl=&quot;http://www.w3.org/1999/XSL/Transform&quot;&gt;&lt;xsl:template name=&quot;inner&quot;&gt;&lt;xsl:copy-of select=&quot;transform(map { ''package-name'': ''http://example.com/tenant-pkg'', ''package-version'': ''1.0'', ''initial-template'': QName('''', ''main''), ''delivery-format'': ''raw'' })?output&quot;/&gt;&lt;/xsl:template&gt;&lt;/xsl:stylesheet&gt;',
                                'initial-template': QName('', 'inner'),
                                'delivery-format': 'raw'
                            })?output"/></nested-fn>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        int iterations = 16;
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<List<String>> tenantA = executor.submit(() -> {
                barrier.await();
                DagnyTransformerFactory factoryA = new DagnyTransformerFactory();
                factoryA.registerPackage(PKG_URI, PKG_VERSION, tenantPackageXml("tenant-A"), "urn:tenant-a:pkg");
                Templates tplA = factoryA.newTemplates(new StreamSource(new StringReader(usePackageAndFnTransformXslt)));
                List<String> results = new ArrayList<>(iterations);
                for (int i = 0; i < iterations; i++) {
                    StringWriter sw = new StringWriter();
                    tplA.newTransformer().transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(sw));
                    results.add(sw.toString());
                }
                return results;
            });

            Future<List<String>> tenantB = executor.submit(() -> {
                barrier.await();
                DagnyTransformerFactory factoryB = new DagnyTransformerFactory();
                factoryB.registerPackage(PKG_URI, PKG_VERSION, tenantPackageXml("tenant-B"), "urn:tenant-b:pkg");
                Templates tplB = factoryB.newTemplates(new StreamSource(new StringReader(usePackageAndFnTransformXslt)));
                List<String> results = new ArrayList<>(iterations);
                for (int i = 0; i < iterations; i++) {
                    StringWriter sw = new StringWriter();
                    tplB.newTransformer().transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(sw));
                    results.add(sw.toString());
                }
                return results;
            });

            for (String outA : tenantA.get()) {
                assertThat(outA)
                        .contains("<use-pkg>tenant-A</use-pkg>")
                        .contains("<fn-pkg><pkg-result>tenant-A</pkg-result></fn-pkg>")
                        .contains("<nested-fn><pkg-result>tenant-A</pkg-result></nested-fn>")
                        .doesNotContain("tenant-B");
            }
            for (String outB : tenantB.get()) {
                assertThat(outB)
                        .contains("<use-pkg>tenant-B</use-pkg>")
                        .contains("<fn-pkg><pkg-result>tenant-B</pkg-result></fn-pkg>")
                        .contains("<nested-fn><pkg-result>tenant-B</pkg-result></nested-fn>")
                        .doesNotContain("tenant-A");
            }
        }

        // A third, clean factory must NOT see packages registered in tenantA or tenantB
        DagnyTransformerFactory cleanFactory = new DagnyTransformerFactory();
        String fnTransformOnlyXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:copy-of select="transform(map {
                            'package-name': 'http://example.com/tenant-pkg',
                            'package-version': '1.0',
                            'initial-template': QName('', 'main'),
                            'delivery-format': 'raw'
                        })?output"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Templates cleanTpl = cleanFactory.newTemplates(new StreamSource(new StringReader(fnTransformOnlyXslt)));
        assertThatThrownBy(() -> cleanTpl.newTransformer().transform(
                new StreamSource(new StringReader("<doc/>")),
                new StreamResult(new StringWriter())))
                .isInstanceOf(TransformerException.class)
                .hasMessageContaining("FOXT0002");
    }

    @Test
    void nestedUsePackageInsideFnTransformInheritsFactoryRegistry() throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        factory.registerPackage(PKG_URI, PKG_VERSION, tenantPackageXml("inherited-ok"), "urn:inherited:pkg");

        String callerXslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:copy-of select="transform(map {
                            'stylesheet-text': '&lt;xsl:stylesheet version=&quot;3.0&quot; xmlns:xsl=&quot;http://www.w3.org/1999/XSL/Transform&quot; xmlns:t=&quot;http://example.com/tenant-ns&quot; exclude-result-prefixes=&quot;t&quot;&gt;&lt;xsl:use-package name=&quot;http://example.com/tenant-pkg&quot; package-version=&quot;1.0&quot;/&gt;&lt;xsl:template match=&quot;/&quot;&gt;&lt;v&gt;&lt;xsl:value-of select=&quot;t:identify()&quot;/&gt;&lt;/v&gt;&lt;/xsl:template&gt;&lt;/xsl:stylesheet&gt;',
                            'source-node': .,
                            'delivery-format': 'raw'
                        })?output"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Templates tpl = factory.newTemplates(new StreamSource(new StringReader(callerXslt)));
        StringWriter sw = new StringWriter();
        tpl.newTransformer().transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(sw));
        assertThat(sw.toString()).contains("<v>inherited-ok</v>");
    }

    @Test
    void packageSnapshotIsImmutableAndOverridableViaTransformOptions() throws Exception {
        DagnyTransformerFactory factory = new DagnyTransformerFactory();
        factory.registerPackage(PKG_URI, "1.0", tenantPackageXml("v1"), "urn:pkg:v1");

        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:copy-of select="transform(map {
                            'package-name': 'http://example.com/tenant-pkg',
                            'package-version': '*',
                            'initial-template': QName('', 'main'),
                            'delivery-format': 'raw'
                        })?output"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Templates v1Templates = factory.newTemplates(new StreamSource(new StringReader(xslt)));

        // Register v2.0 on the same factory AFTER v1Templates was compiled
        factory.registerPackage(PKG_URI, "2.0", tenantPackageXml("v2"), "urn:pkg:v2");

        // v1Templates continues to see its immutable snapshot (v1)
        StringWriter sw1 = new StringWriter();
        v1Templates.newTransformer().transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(sw1));
        assertThat(sw1.toString()).contains("<pkg-result>v1</pkg-result>");

        // Snapshot is strictly read-only
        PackageRegistry snapshot = factory.packageRegistrySnapshot();
        assertThat(snapshot.isReadOnly()).isTrue();
        assertThatThrownBy(() -> snapshot.register("urn:other", "1.0", "<xsl:package/>", "urn:other"))
                .isInstanceOf(UnsupportedOperationException.class);

        // TransformOptions can override the active PackageRegistry for a single transformation
        PackageRegistry customRegistry = new PackageRegistry();
        customRegistry.register(PKG_URI, "1.0", tenantPackageXml("override-tenant"), "urn:pkg:override");
        DagnyTransformer transformer = (DagnyTransformer) v1Templates.newTransformer();
        transformer.setOptions(transformer.options().toBuilder().packageRegistry(customRegistry).build());
        StringWriter swOverride = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(swOverride));
        assertThat(swOverride.toString()).contains("<pkg-result>override-tenant</pkg-result>");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class W3cEnvironmentResolverTest {

    @Test
    void resolvesGlobalCatalogEnvironmentAndNamedRoleSources(@TempDir Path tempDir) throws Exception {
        Path docsDir = tempDir.resolve("docs");
        Files.createDirectories(docsDir);
        Files.writeString(docsDir.resolve("works.xml"), "<works><employee name='Alice'/></works>");
        Files.writeString(docsDir.resolve("staff.xml"), "<staff><person name='Bob'/></staff>");

        Files.writeString(tempDir.resolve("catalog.xml"), """
                <catalog xmlns="http://www.w3.org/2012/10/xslt-test-catalog">
                    <environment name="works">
                        <source role="." file="docs/works.xml"/>
                    </environment>
                    <environment name="works-and-staff">
                        <source role="$works" file="docs/works.xml"/>
                        <source role="$staff" file="docs/staff.xml"/>
                    </environment>
                </catalog>
                """);

        Path nestedDir = tempDir.resolve("fn/count");
        Files.createDirectories(nestedDir);
        Path testSet = nestedDir.resolve("_count.xml");
        Files.writeString(testSet, """
                <test-set xmlns="http://www.w3.org/2012/10/xslt-test-catalog" name="fn-count">
                    <test-case name="global-env-principal">
                        <environment ref="works"/>
                        <test>
                            <stylesheet><![CDATA[
                                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                    <xsl:template match="/">
                                        <out><xsl:value-of select="works/employee/@name"/></out>
                                    </xsl:template>
                                </xsl:stylesheet>
                            ]]></stylesheet>
                        </test>
                        <result><assert-xml><![CDATA[<out>Alice</out>]]></assert-xml></result>
                    </test-case>
                    <test-case name="global-env-named-sources">
                        <environment ref="works-and-staff"/>
                        <test>
                            <stylesheet><![CDATA[
                                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                    <xsl:param name="works"/>
                                    <xsl:param name="staff"/>
                                    <xsl:template name="main">
                                        <out><xsl:value-of select="concat($works/works/employee/@name, '-', $staff/staff/person/@name)"/></out>
                                    </xsl:template>
                                </xsl:stylesheet>
                            ]]></stylesheet>
                            <initial-template name="main"/>
                        </test>
                        <result><assert-xml><![CDATA[<out>Alice-Bob</out>]]></assert-xml></result>
                    </test-case>
                </test-set>
                """);

        W3cCatalogLoader loader = new W3cCatalogLoader();
        List<W3cTestCase> cases = loader.load(testSet.toFile());
        assertThat(cases).hasSize(2);
        assertThat(cases.get(0).inputFile()).isEqualTo(docsDir.resolve("works.xml").toFile());
        assertThat(cases.get(1).inputFile()).isNull();
        assertThat(cases.get(1).sourceParams()).containsKeys("works", "staff");

        W3cTestSuiteRunner runner = new W3cTestSuiteRunner();
        TestReport report = runner.run(cases);
        assertThat(report.passedCount()).isEqualTo(2);
        assertThat(report.failedCount()).isEqualTo(0);
    }

    @Test
    void ignoresContextAndCollectionSourcesAsPrincipalSource(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("bad.xml"), "<unclosed>");
        Files.writeString(tempDir.resolve("col.xml"), "<col/>");
        Path testSet = tempDir.resolve("_doc-ctx.xml");
        Files.writeString(testSet, """
                <test-set xmlns="http://www.w3.org/2012/10/xslt-test-catalog" name="doc-ctx">
                    <test-case name="ctx-resource-only">
                        <environment>
                            <collection uri="c.cxn"><source uri="col.xml" file="col.xml"/></collection>
                            <source uri="id/bad.xml" file="bad.xml" context="dynamic-expression-context"/>
                        </environment>
                        <test>
                            <stylesheet><![CDATA[
                                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                    <xsl:template name="main">
                                        <xsl:try><xsl:sequence select="doc('id/bad.xml')"/><xsl:catch><ok/></xsl:catch></xsl:try>
                                    </xsl:template>
                                </xsl:stylesheet>
                            ]]></stylesheet>
                            <initial-template name="main"/>
                        </test>
                        <result><assert>/ok</assert></result>
                    </test-case>
                </test-set>
                """);

        List<W3cTestCase> cases = new W3cCatalogLoader().load(testSet.toFile());
        assertThat(cases).hasSize(1);
        assertThat(cases.get(0).inputFile()).isNull();
        assertThat(cases.get(0).resources()).containsKey("id/bad.xml");
        TestReport report = new W3cTestSuiteRunner().run(cases);
        assertThat(report.passedCount()).isEqualTo(1);
    }
}

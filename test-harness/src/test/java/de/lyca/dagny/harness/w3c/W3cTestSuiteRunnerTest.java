// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class W3cTestSuiteRunnerTest {

    @Test
    void testCatalogLoader() throws Exception {
        String catalogXml = """
                <test-set name="xslt3-basic">
                    <test-case id="test-001">
                        <description>Simple template matching root</description>
                        <stylesheet><![CDATA[
                            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                <xsl:template match="/">
                                    <out>Hello</out>
                                </xsl:template>
                            </xsl:stylesheet>
                        ]]></stylesheet>
                        <input><![CDATA[<dummy/>]]></input>
                        <result><![CDATA[<out>Hello</out>]]></result>
                    </test-case>
                    <test-case id="test-002">
                        <description>Value-of test</description>
                        <stylesheet><![CDATA[
                            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                <xsl:template match="/">
                                    <val><xsl:value-of select="doc/msg"/></val>
                                </xsl:template>
                            </xsl:stylesheet>
                        ]]></stylesheet>
                        <input><![CDATA[<doc><msg>World</msg></doc>]]></input>
                        <result><![CDATA[<val>World</val>]]></result>
                    </test-case>
                </test-set>
                """;

        W3cCatalogLoader loader = new W3cCatalogLoader();
        List<W3cTestCase> testCases = loader.load(new StringReader(catalogXml));

        assertThat(testCases).hasSize(2);
        assertThat(testCases.get(0).id()).isEqualTo("test-001");
        assertThat(testCases.get(0).description()).isEqualTo("Simple template matching root");
        assertThat(testCases.get(1).id()).isEqualTo("test-002");
    }

    @Test
    void testRunAllPassingTests() throws Exception {
        String catalogXml = """
                <test-set name="xslt3-passing">
                    <test-case id="tc-pass-1">
                        <description>Constant greeting</description>
                        <stylesheet><![CDATA[
                            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                <xsl:template match="/">
                                    <h1>Success</h1>
                                </xsl:template>
                            </xsl:stylesheet>
                        ]]></stylesheet>
                        <input><![CDATA[<root/>]]></input>
                        <result><![CDATA[<h1>Success</h1>]]></result>
                    </test-case>
                </test-set>
                """;

        W3cCatalogLoader loader = new W3cCatalogLoader();
        List<W3cTestCase> testCases = loader.load(new StringReader(catalogXml));

        W3cTestSuiteRunner runner = new W3cTestSuiteRunner();
        TestReport report = runner.run(testCases);

        assertThat(report.totalCount()).isEqualTo(1);
        assertThat(report.passedCount()).isEqualTo(1);
        assertThat(report.failedCount()).isEqualTo(0);
        assertThat(report.isAllPassed()).isTrue();
    }

    @Test
    void testDetectFailureOnMismatch() throws Exception {
        String catalogXml = """
                <test-set name="xslt3-failing">
                    <test-case id="tc-fail-1">
                        <description>Mismatch test</description>
                        <stylesheet><![CDATA[
                            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                                <xsl:template match="/">
                                    <expected>ActualContent</expected>
                                </xsl:template>
                            </xsl:stylesheet>
                        ]]></stylesheet>
                        <input><![CDATA[<root/>]]></input>
                        <result><![CDATA[<expected>DifferentContent</expected>]]></result>
                    </test-case>
                </test-set>
                """;

        W3cCatalogLoader loader = new W3cCatalogLoader();
        List<W3cTestCase> testCases = loader.load(new StringReader(catalogXml));

        W3cTestSuiteRunner runner = new W3cTestSuiteRunner();
        TestReport report = runner.run(testCases);

        assertThat(report.totalCount()).isEqualTo(1);
        assertThat(report.passedCount()).isEqualTo(0);
        assertThat(report.failedCount()).isEqualTo(1);
        assertThat(report.isAllPassed()).isFalse();
    }
}

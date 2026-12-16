// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.io.TempDir;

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

    @Test
    void testSecondaryPackageRegistersDeclaredNameWhenCatalogUriDiffers(@TempDir Path tempDir) throws Exception {
        // Alphabetically earlier sibling with same package name but without public template t
        Path badSibling = tempDir.resolve("a-sibling.xsl");
        Files.writeString(badSibling, """
                <xsl:package name="http://example.org/pkg-103" package-version="1.0.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="t" visibility="private">bad</xsl:template>
                </xsl:package>
                """);

        // Explicit secondary package referenced with a different catalog uri
        Path goodSecondary = tempDir.resolve("z-target.xsl");
        Files.writeString(goodSecondary, """
                <xsl:package name="http://example.org/pkg-103" package-version="1.0.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="t" visibility="public">good</xsl:template>
                </xsl:package>
                """);

        Path principal = tempDir.resolve("principal.xsl");
        Files.writeString(principal, """
                <xsl:package name="http://example.org/principal" package-version="1.0.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:use-package name="http://example.org/pkg-103" package-version="1.0.0">
                        <xsl:accept component="template" names="t" visibility="public"/>
                    </xsl:use-package>
                    <xsl:template name="xsl:initial-template" visibility="public">
                        <out><xsl:call-template name="t"/></out>
                    </xsl:template>
                </xsl:package>
                """);

        W3cTestCase tc = new W3cTestCase(
                "secondary-declared-name-test",
                "Registers secondary package by declared name even if catalog uri differs",
                null,
                principal.toFile(),
                null,
                null,
                "<out>good</out>",
                new XmlAssertion("<out>good</out>"),
                null,
                null,
                Map.of(),
                Map.of(),
                principal.toUri().toASCIIString(),
                null,
                List.of(new SecondaryPackageRef(
                        "http://example.org/mismatched-catalog-uri",
                        "1.0.0",
                        goodSecondary.toFile(),
                        null,
                        goodSecondary.toUri().toASCIIString())),
                false,
                null,
                null,
                null,
                false,
                List.of(),
                List.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                false,
                false,
                false,
                null,
                null
        );

        TestResult result = new W3cTestSuiteRunner().runTestCase(tc);
        assertThat(result.success()).as(result.errorMessage()).isTrue();
    }
}

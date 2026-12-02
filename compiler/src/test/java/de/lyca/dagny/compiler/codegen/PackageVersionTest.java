// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.xslt.loader.PackageVersion;
import de.lyca.dagny.compiler.xslt.loader.VersionRanges;
import de.lyca.dagny.jaxp.DagnyTransformerFactory;
import java.io.StringReader;
import java.io.StringWriter;
import javax.xml.transform.Transformer;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import org.junit.jupiter.api.Test;

class PackageVersionTest {

    @Test
    void testValidPackageWithoutVersion() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" declared-modes="no" version="3.0">
                    <xsl:template match="/">
                        <out>Package without version</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Package without version</out>");
    }

    @Test
    void testValidPackageWithVersion() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1.0.4-beta" declared-modes="no" version="3.0">
                    <xsl:template match="/">
                        <out>Package with version</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Package with version</out>");
    }

    @Test
    void testPackageVersionNotAllowedOnStylesheet() {
        String xsl = """
                <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    package-version="1.0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0090");
    }

    @Test
    void testInvalidPackageVersionFormat() {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1..0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:package>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0020");
    }

    @Test
    void testPackageBackwardsCompatibilityMode() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" package-version="1.0" version="2.0" declared-modes="no">
                    <xsl:template match="/">
                        <out>Backwards compat</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Backwards compat</out>");
    }

    @Test
    void testPackageDisallowedXslAttribute() {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:simple" xsl:package-version="1.0" version="3.0">
                    <xsl:template match="/"/>
                </xsl:package>
                """;
        assertThatThrownBy(() -> new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl))))
                .isInstanceOf(Exception.class)
                .hasMessageContaining("XTSE0090");
    }

    @Test
    void testPackageVersionComparisonAndRanges() {
        PackageVersion v1 = PackageVersion.parse("1.0");
        PackageVersion v1_0_0 = PackageVersion.parse("1.0.0");
        PackageVersion v1_0_1 = PackageVersion.parse("1.0.1");
        PackageVersion v1_0_1_alpha = PackageVersion.parse("1.0.1-alpha");
        PackageVersion v2_0 = PackageVersion.parse("2.0");

        assertThat(v1.compareTo(v1_0_0)).isEqualTo(0);
        assertThat(v1_0_1.compareTo(v1_0_0)).isGreaterThan(0);
        assertThat(v1_0_1_alpha.compareTo(v1_0_1)).isLessThan(0);
        assertThat(v2_0.compareTo(v1_0_1)).isGreaterThan(0);

        VersionRanges rAny = VersionRanges.parse("*");
        assertThat(rAny.matches(v1)).isTrue();
        assertThat(rAny.matches(null)).isTrue();

        VersionRanges rPrefix = VersionRanges.parse("1.*");
        assertThat(rPrefix.matches(v1_0_1)).isTrue();
        assertThat(rPrefix.matches(v2_0)).isFalse();

        VersionRanges rPlus = VersionRanges.parse("1.0.1+");
        assertThat(rPlus.matches(v1_0_0)).isFalse();
        assertThat(rPlus.matches(v1_0_1)).isTrue();
        assertThat(rPlus.matches(v2_0)).isTrue();

        VersionRanges rInterval = VersionRanges.parse("1.0 to 1.5");
        assertThat(rInterval.matches(v1_0_1)).isTrue();
        assertThat(rInterval.matches(v2_0)).isFalse();
    }
    @Test
    void testWildcardExposeWithPrivateTemplate() throws Exception {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:pkg-expose" declared-modes="no" version="3.0">
                    <xsl:expose component="template" names="*" visibility="public"/>
                    <xsl:template name="main" visibility="public">
                        <out>Main result</out>
                    </xsl:template>
                    <xsl:template name="helper" visibility="private">
                        <out>Helper</out>
                    </xsl:template>
                </xsl:package>
                """;
        Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
        transformer.setParameter("initial-template", "main");
        StringWriter out = new StringWriter();
        transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(out));
        assertThat(out.toString()).contains("<out>Main result</out>");
    }

    @Test
    void testPrivateInitialTemplateThrowsXTDE0040() {
        String xsl = """
                <xsl:package xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    name="urn:pkg-private-initial" declared-modes="no" version="3.0">
                    <xsl:template name="main" visibility="private">
                        <out>Should not run</out>
                    </xsl:template>
                </xsl:package>
                """;
        assertThatThrownBy(() -> {
            Transformer transformer = new DagnyTransformerFactory().newTransformer(new StreamSource(new StringReader(xsl)));
            transformer.setParameter("initial-template", "main");
            transformer.transform(new StreamSource(new StringReader("<doc/>")), new StreamResult(new StringWriter()));
        }).isInstanceOf(Exception.class)
          .hasMessageContaining("XTDE0040");
    }
}

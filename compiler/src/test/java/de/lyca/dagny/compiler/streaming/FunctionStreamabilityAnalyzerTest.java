// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.StaticError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionStreamabilityAnalyzerTest {

    private final XsltLoader loader = new XsltLoader();

    private void assertValid(String body) throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                """ + body + "\n</xsl:stylesheet>";
        assertThat(loader.load(new StringReader(xslt))).isNotNull();
    }

    private void assertStaticError(String body, String expectedCode) {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                """ + body + "\n</xsl:stylesheet>";
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo(expectedCode));
    }

    @Test
    void testAbsorbingFunctionValidCases() throws Exception {
        assertValid("""
                <xsl:function name="f:sum-items" streamability="absorbing" as="xs:integer">
                  <xsl:param name="nodes" as="node()*"/>
                  <xsl:sequence select="count($nodes/item)"/>
                </xsl:function>
                <xsl:function name="f:label-and-text" streamability="absorbing" as="xs:string">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="concat(local-name($n), ':', $n/@id, ':', string($n))"/>
                </xsl:function>
                <xsl:function name="f:via-map" streamability="absorbing" as="xs:string">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="concat($n ! name(), ':', string($n/title))"/>
                </xsl:function>
                <xsl:function name="f:via-instructions" streamability="absorbing">
                  <xsl:param name="n" as="element()"/>
                  <xsl:choose>
                    <xsl:when test="$n/@kind = 'a'"><xsl:value-of select="$n/title"/></xsl:when>
                    <xsl:otherwise><xsl:copy-of select="$n/summary"/></xsl:otherwise>
                  </xsl:choose>
                </xsl:function>
                """);
    }

    @Test
    void testAbsorbingFunctionViolationsThrowXTSE3430() {
        assertStaticError("""
                <xsl:function name="f:bad-ungrounded" streamability="absorbing">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/item"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-two-consuming" streamability="absorbing">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="concat(string($n/a), string($n/b))"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-probe-and-consume" streamability="absorbing">
                  <xsl:param name="n" as="element()?"/>
                  <xsl:sequence select="if (exists($n)) then string($n/a) else ''"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-for-return" streamability="absorbing">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="for $i in 1 to 2 return string($n/a)"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-two-insts" streamability="absorbing">
                  <xsl:param name="n" as="element()"/>
                  <out a="{$n/a}"><xsl:value-of select="$n/b"/></out>
                </xsl:function>
                """, "XTSE3430");
    }

    @Test
    void testInspectionFunctionValidAndViolations() throws Exception {
        assertValid("""
                <xsl:function name="f:inspect-id" streamability="inspection" as="xs:string">
                  <xsl:param name="n" as="element()?"/>
                  <xsl:sequence select="string($n/@id)"/>
                </xsl:function>
                <xsl:function name="f:inspect-if" streamability="inspection" as="xs:string">
                  <xsl:param name="n" as="element()?"/>
                  <xsl:if test="exists($n)"><xsl:value-of select="local-name($n)"/></xsl:if>
                </xsl:function>
                """);

        assertStaticError("""
                <xsl:function name="f:bad-inspect-consuming" streamability="inspection">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="string($n/title)"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-inspect-ungrounded" streamability="inspection">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n"/>
                </xsl:function>
                """, "XTSE3430");
    }

    @Test
    void testFilterFunctionValidAndViolations() throws Exception {
        assertValid("""
                <xsl:function name="f:only-active" streamability="filter" as="element()?">
                  <xsl:param name="n" as="element()?"/>
                  <xsl:sequence select="$n[@active = 'yes']"/>
                </xsl:function>
                <xsl:function name="f:choose-filter" streamability="filter" as="element()?">
                  <xsl:param name="n" as="element()?"/>
                  <xsl:choose>
                    <xsl:when test="$n/@active = 'yes'"><xsl:sequence select="$n"/></xsl:when>
                    <xsl:otherwise><xsl:sequence select="()"/></xsl:otherwise>
                  </xsl:choose>
                </xsl:function>
                """);

        assertStaticError("""
                <xsl:function name="f:bad-filter-grounded" streamability="filter">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="string($n/@id)"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-filter-consuming" streamability="filter">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/child"/>
                </xsl:function>
                """, "XTSE3430");
    }

    @Test
    void testShallowDescentDeepDescentAscentAndUnclassified() throws Exception {
        assertValid("""
                <xsl:function name="f:children" streamability="shallow-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/item"/>
                </xsl:function>
                <xsl:function name="f:descendants" streamability="deep-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n//item"/>
                </xsl:function>
                <xsl:function name="f:up" streamability="ascent" as="node()?">
                  <xsl:param name="n" as="node()"/>
                  <xsl:sequence select="$n/parent::*"/>
                </xsl:function>
                <xsl:function name="f:up-attr" streamability="ascent" as="xs:string">
                  <xsl:param name="n" as="node()"/>
                  <xsl:sequence select="string($n/ancestor::section/@id)"/>
                </xsl:function>
                <xsl:function name="f:any" streamability="unclassified">
                  <xsl:param name="n" as="node()*"/>
                  <xsl:sequence select="$n/following-sibling::*"/>
                </xsl:function>
                """);

        assertStaticError("""
                <xsl:function name="f:bad-shallow-crawling" streamability="shallow-descent">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n//item"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-deep-grounded" streamability="deep-descent">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="string($n//item)"/>
                </xsl:function>
                """, "XTSE3430");

        assertStaticError("""
                <xsl:function name="f:bad-ascent-down" streamability="ascent">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/child::item"/>
                </xsl:function>
                """, "XTSE3430");
    }

    @ParameterizedTest
    @ValueSource(strings = {"inspection", "filter", "shallow-descent", "deep-descent", "ascent"})
    void testNonAbsorbingFunctionRejectsMultiItemFirstParam(String category) {
        assertStaticError("""
                <xsl:function name="f:multi" streamability="%s">
                  <xsl:param name="n" as="node()*"/>
                  <xsl:sequence select="$n"/>
                </xsl:function>
                """.formatted(category), "XTSE3430");
    }

    @Test
    void testZeroArityAndUnknownStreamabilityErrors() {
        assertStaticError("""
                <xsl:function name="f:zero" streamability="inspection">
                  <xsl:sequence select="1"/>
                </xsl:function>
                """, "XTSE3155");

        assertStaticError("""
                <xsl:function name="f:unknown" streamability="invalid-cat">
                  <xsl:param name="n" as="node()"/>
                  <xsl:sequence select="$n"/>
                </xsl:function>
                """, "XTSE0020");
    }

    @Test
    void testCallingStreamableAndUnclassifiedFunctionsInStreamableMode() throws Exception {
        assertValid("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:abs" streamability="absorbing" as="xs:string">
                  <xsl:param name="n" as="element()"/>
                  <xsl:param name="sep" as="xs:string"/>
                  <xsl:sequence select="concat($sep, string($n/title))"/>
                </xsl:function>
                <xsl:function name="f:insp" streamability="inspection" as="xs:string">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="string($n/@id)"/>
                </xsl:function>
                <xsl:function name="f:flt" streamability="filter" as="element()?">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n[@active = 'yes']"/>
                </xsl:function>
                <xsl:function name="f:sdesc" streamability="shallow-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/item"/>
                </xsl:function>
                <xsl:function name="f:ddesc" streamability="deep-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n//item"/>
                </xsl:function>
                <xsl:function name="f:asc" streamability="ascent" as="node()?">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n/.."/>
                </xsl:function>
                <xsl:function name="f:atomic" streamability="unclassified" as="xs:string">
                  <xsl:param name="s" as="xs:string"/>
                  <xsl:sequence select="upper-case($s)"/>
                </xsl:function>
                <xsl:template match="a" mode="s">
                  <out id="{f:insp(.)}" up="{f:asc(.)/@id}"><xsl:value-of select="f:abs(f:flt(.), '-')"/></out>
                </xsl:template>
                <xsl:template match="b" mode="s">
                  <xsl:apply-templates select="f:sdesc(.)" mode="s"/>
                </xsl:template>
                <xsl:template match="c" mode="s">
                  <xsl:copy-of select="f:ddesc(.)"/>
                </xsl:template>
                <xsl:template match="d" mode="s">
                  <xsl:value-of select="f:atomic(title)"/>
                </xsl:template>
                """);

        // deep-descent returns CRAWLING, so apply-templates on it must be rejected with XTSE3430!
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:ddesc" streamability="deep-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n//item"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:apply-templates select="f:ddesc(.)" mode="s"/>
                </xsl:template>
                """, "XTSE3430");

        // Passing crawling argument to absorbing / filter / shallow-descent -> XTSE3430
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:abs" streamability="absorbing" as="xs:string">
                  <xsl:param name="n" as="element()*"/>
                  <xsl:sequence select="string($n)"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:value-of select="f:abs(.//item)"/>
                </xsl:template>
                """, "XTSE3430");

        // Passing climbing argument to deep-descent -> XTSE3430
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:ddesc" streamability="deep-descent" as="element()*">
                  <xsl:param name="n" as="element()"/>
                  <xsl:sequence select="$n//item"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:copy-of select="f:ddesc(..)"/>
                </xsl:template>
                """, "XTSE3430");

        // Passing ungrounded second argument to streamable function -> XTSE3430
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:abs2" streamability="absorbing" as="xs:string">
                  <xsl:param name="a" as="element()"/>
                  <xsl:param name="b" as="element()"/>
                  <xsl:sequence select="string($a)"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:value-of select="f:abs2(., .)"/>
                </xsl:template>
                """, "XTSE3430");

        // Passing streamed node to non-streamable function with node() param -> XTSE3430
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:plain">
                  <xsl:param name="n" as="node()"/>
                  <xsl:sequence select="string($n)"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:value-of select="f:plain(.)"/>
                </xsl:template>
                """, "XTSE3430");

        // Multiple consuming arguments to unclassified function -> XTSE3430
        assertStaticError("""
                <xsl:mode name="s" streamable="yes"/>
                <xsl:function name="f:pair">
                  <xsl:param name="a" as="xs:string"/>
                  <xsl:param name="b" as="xs:string"/>
                  <xsl:sequence select="concat($a, $b)"/>
                </xsl:function>
                <xsl:template match="c" mode="s">
                  <xsl:value-of select="f:pair(a, b)"/>
                </xsl:template>
                """, "XTSE3430");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xslt.loader.CompileOptions;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.AttributeSetDefinition;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StaticError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.InputSource;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamabilityCheckerTest {

    private final XsltLoader loader = new XsltLoader();

    private Stylesheet loadWithFallback(String xslt) throws Exception {
        CompileOptions options = CompileOptions.builder()
                .streamingFallbackPolicy(StreamingFallbackPolicy.FALLBACK_TO_NON_STREAMING)
                .build();
        return loader.load(new InputSource(new StringReader(xslt)), null, options);
    }

    @Test
    void testApplyTemplatesCrawlingSelectInStreamableModeThrowsXTSE3430() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="s" streamable="yes"/>
                    <xsl:template match="chap" mode="s">
                        <chap>
                            <xsl:apply-templates select=".//section" mode="s"/>
                        </chap>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> {
                    StaticError se = (StaticError) e;
                    assertThat(se.getErrorCode()).isEqualTo("XTSE3430");
                });
    }

    @Test
    void testAbsorbingFunctionNotGroundedThrowsXTSE3430() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="http://www.w3.org/xslt30tests/functions" xmlns:xs="http://www.w3.org/2001/XMLSchema">
                  <xsl:function name="f:get-inherited-attribute-value-004" streamability="absorbing">
                    <xsl:param name="element" as="node()?"/>
                    <xsl:param name="attribute-name" as="xs:string"/>
                    <xsl:sequence select="
                      if (empty($element)) then ()
                      else if (exists($element/@*[local-name() = $attribute-name]))
                      then string($element/@*[local-name() = $attribute-name])
                      else $element"/>
                  </xsl:function>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> {
                    StaticError se = (StaticError) e;
                    assertThat(se.getErrorCode()).isEqualTo("XTSE3430");
                });
    }

    @Test
    void testValidSingleStageStreamingSucceeds() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="s" streamable="yes"/>
                    <xsl:template match="book" mode="s">
                        <out id="{@id}">
                            <xsl:value-of select="title"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThat(loader.load(new StringReader(xslt))).isNotNull();
    }

    @Test
    void testPositionalPredicateInStreamablePatternThrowsXTSE3430() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="yes"/>
                    <xsl:template match="p[1]"/>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
    }

    @Test
    void testNumberOnStreamedNodeThrowsXTSE3430() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="yes"/>
                    <xsl:template match="v">
                        <xsl:copy>
                            <xsl:number/>
                        </xsl:copy>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
    }

    @Test
    void testFallbackDowngradesNonStreamableModeAndKeepsValidStreamableMode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="bad" streamable="yes"/>
                    <xsl:mode name="good" streamable="yes"/>
                    <xsl:template match="p[1]" mode="bad"/>
                    <xsl:template match="book" mode="good">
                        <out><xsl:value-of select="title"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet sheet = loadWithFallback(xslt);
        assertThat(sheet.modes())
                .anyMatch(m -> "bad".equals(m.name()) && !m.streamable())
                .anyMatch(m -> "good".equals(m.name()) && m.streamable());
    }

    @Test
    void testFallbackDowngradesNonStreamableAccumulatorAndDependentModeAndSourceDocument() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:accumulator name="acc" initial-value="count(item)" streamable="yes">
                        <xsl:accumulator-rule match="item" select="$value + 1"/>
                    </xsl:accumulator>
                    <xsl:mode name="m" streamable="yes" use-accumulators="#all"/>
                    <xsl:template name="main">
                        <xsl:source-document href="doc.xml" streamable="yes" use-accumulators="acc">
                            <xsl:apply-templates mode="m"/>
                        </xsl:source-document>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet sheet = loadWithFallback(xslt);
        assertThat(sheet.accumulators()).hasSize(1);
        assertThat(sheet.accumulators().getFirst().streamable()).isFalse();
        assertThat(sheet.modes()).anyMatch(m -> "m".equals(m.name()) && !m.streamable());
        SourceDocumentInstruction srcDoc = sheet.templates().getFirst().body().stream()
                .filter(SourceDocumentInstruction.class::isInstance)
                .map(SourceDocumentInstruction.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(srcDoc.streamable()).isEqualTo("no");
    }

    @Test
    void testFallbackDowngradesNonGroundedAbsorbingFunction() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn">
                    <xsl:function name="f:echo" streamability="absorbing">
                        <xsl:param name="el" as="node()?"/>
                        <xsl:sequence select="$el"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;

        Stylesheet sheet = loadWithFallback(xslt);
        assertThat(sheet.functions()).hasSize(1);
        assertThat(sheet.functions().getFirst().streamability()).isEqualTo("unclassified");
    }

    @Test
    void testFallbackDowngradesNonStreamableMergeSource() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template name="main">
                        <xsl:merge>
                            <xsl:merge-source name="s1" for-each-item="doc('a.xml')" select=".//item" streamable="yes">
                                <xsl:merge-key select="@id"/>
                            </xsl:merge-source>
                            <xsl:merge-action>
                                <out/>
                            </xsl:merge-action>
                        </xsl:merge>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet sheet = loadWithFallback(xslt);
        MergeInstruction merge = sheet.templates().getFirst().body().stream()
                .filter(MergeInstruction.class::isInstance)
                .map(MergeInstruction.class::cast)
                .findFirst()
                .orElseThrow();
        assertThat(merge.sources()).hasSize(1);
        assertThat(merge.sources().getFirst().streamable()).isEqualTo("no");
    }

    @Test
    void testFallbackStillReportsStaticAndSyntaxErrors() {
        String zeroArityStreamableFn = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn">
                    <xsl:function name="f:zero" streamability="absorbing">
                        <xsl:sequence select="1"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loadWithFallback(zeroArityStreamableFn))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3155"));

        String unknownStreamability = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                  xmlns:f="urn:test:fn">
                    <xsl:function name="f:bad" streamability="bogus">
                        <xsl:param name="x"/>
                        <xsl:sequence select="$x"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loadWithFallback(unknownStreamability))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE0020"));

        String invalidXpath = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode streamable="yes"/>
                    <xsl:template match="p">
                        <xsl:value-of select="1 + ("/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> loadWithFallback(invalidXpath))
                .isInstanceOf(Exception.class);
    }

    private void assertXTSE3430(String xslt) {
        assertThatThrownBy(() -> loader.load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> assertThat(((StaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
    }

    @Test
    void testStreamableAccumulatorsPreAndPostDescentAndViolations() throws Exception {
        String valid = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:accumulator name="a" initial-value="0" streamable="yes">
                    <xsl:accumulator-rule match="item" phase="start" select="$value + number(@n)"/>
                    <xsl:accumulator-rule match="item" phase="end" select="$value + accumulator-after('a')"/>
                    <xsl:accumulator-rule match="text()" select="$value + string-length(.)"/>
                  </xsl:accumulator>
                  <xsl:mode streamable="yes" use-accumulators="a"/>
                  <xsl:template match="item">
                    <out before="{accumulator-before('a')}">
                      <xsl:value-of select="title"/>
                      <after><xsl:value-of select="accumulator-after('a')"/></after>
                    </out>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(loader.load(new StringReader(valid))).isNotNull();

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:accumulator name="bad" initial-value="0" streamable="yes">
                    <xsl:accumulator-rule match="item" phase="start" select="$value + count(child)"/>
                  </xsl:accumulator>
                </xsl:stylesheet>
                """);

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:accumulator name="bad2" initial-value="0" streamable="yes">
                    <xsl:accumulator-rule match="item" select="."/>
                  </xsl:accumulator>
                </xsl:stylesheet>
                """);

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:accumulator name="bad3" initial-value="0" streamable="yes">
                    <xsl:accumulator-rule match="item"><xsl:value-of select="a"/><xsl:value-of select="b"/></xsl:accumulator-rule>
                  </xsl:accumulator>
                </xsl:stylesheet>
                """);
    }

    @Test
    void testForkIterateMergeAndForEachGroupStreamability() throws Exception {
        String valid = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template name="main">
                    <xsl:source-document href="doc.xml" streamable="yes">
                      <xsl:fork>
                        <xsl:sequence><a v="{count(item)}"/></xsl:sequence>
                        <xsl:sequence><b v="{sum(item/@n)}"/></xsl:sequence>
                      </xsl:fork>
                    </xsl:source-document>
                    <xsl:source-document href="doc.xml" streamable="yes">
                      <xsl:iterate select="catalog/item">
                        <xsl:param name="total" select="0"/>
                        <xsl:next-iteration>
                          <xsl:with-param name="total" select="$total + number(price)"/>
                        </xsl:next-iteration>
                        <xsl:on-completion><sum><xsl:value-of select="$total"/></sum></xsl:on-completion>
                      </xsl:iterate>
                    </xsl:source-document>
                    <xsl:source-document href="doc.xml" streamable="yes">
                      <xsl:for-each-group select="catalog/item" group-adjacent="@cat">
                        <g k="{current-grouping-key()}"><xsl:value-of select="count(current-group())"/></g>
                      </xsl:for-each-group>
                    </xsl:source-document>
                    <xsl:merge>
                      <xsl:merge-source name="s1" for-each-item="doc('a.xml')" select="catalog/item" streamable="yes">
                        <xsl:merge-key select="@id"/>
                      </xsl:merge-source>
                      <xsl:merge-action><out/></xsl:merge-action>
                    </xsl:merge>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(loader.load(new StringReader(valid))).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "<xsl:value-of select='a'/><xsl:value-of select='b'/>",
            "<xsl:variable name='x' select='item'/><xsl:value-of select='1'/>",
            "<xsl:sequence select='item'/>",
            "<out><xsl:sequence select='..'/></out>",
            "<xsl:value-of select='following-sibling::x'/>",
            "<xsl:copy-of select='following-sibling::x'/>",
            "<xsl:number value='count(item)'/>",
            "<out a='{title}' b='{author}'/>",
            "<xsl:assert test='exists(a)' select='string(b)'/>",
            "<xsl:map><xsl:map-entry key=\"'k'\" select='item'/></xsl:map>",
            "<xsl:map><xsl:map-entry key='string(a)' select='string(b)'/></xsl:map>",
            "<xsl:fork><xsl:sequence select='a'/><xsl:sequence select='b'/></xsl:fork>",
            "<xsl:for-each select='.//item'><xsl:value-of select='title'/></xsl:for-each>",
            "<xsl:iterate select='.//item'><xsl:value-of select='title'/></xsl:iterate>",
            "<xsl:iterate select='item'><xsl:param name='p'/><xsl:next-iteration><xsl:with-param name='p' select='.'/></xsl:next-iteration></xsl:iterate>",
            "<xsl:for-each-group select='item' group-by='title'><g/></xsl:for-each-group>",
            "<xsl:for-each-group select='item' group-adjacent='title'><g/></xsl:for-each-group>",
            "<xsl:for-each-group select='item' group-by='@k'><xsl:sort select='@k'/><g/></xsl:for-each-group>",
            "<xsl:for-each-group select='item' group-by='@k'><xsl:copy select='@k'><xsl:copy-of select='current-group()'/></xsl:copy></xsl:for-each-group>"
    })
    void testStreamableTemplateInstructionViolationsThrowXTSE3430(String templateBody) {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:mode streamable="yes"/>
                  <xsl:template match="root">
                """ + templateBody + """
                  </xsl:template>
                </xsl:stylesheet>
                """;
        assertXTSE3430(xslt);
    }

    @Test
    void testBackwardsCompatibleModeAndAttributeSetsAndMergeSortBeforeMerge() throws Exception {
        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:mode streamable="yes"/>
                  <xsl:template match="root" version="1.0"><out/></xsl:template>
                </xsl:stylesheet>
                """);

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:attribute-set name="bad" streamable="yes">
                    <xsl:attribute name="a" select="title"/>
                  </xsl:attribute-set>
                </xsl:stylesheet>
                """);

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:attribute-set name="nonstream" streamable="no">
                    <xsl:attribute name="a" select="'1'"/>
                  </xsl:attribute-set>
                  <xsl:mode streamable="yes"/>
                  <xsl:template match="root">
                    <xsl:element name="out" use-attribute-sets="nonstream"/>
                  </xsl:template>
                </xsl:stylesheet>
                """);

        assertXTSE3430("""
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template name="main">
                    <xsl:merge>
                      <xsl:merge-source name="s1" for-each-item="doc('a.xml')" select="catalog/item"
                                        streamable="yes" sort-before-merge="yes">
                        <xsl:merge-key select="@id"/>
                      </xsl:merge-source>
                      <xsl:merge-action><out/></xsl:merge-action>
                    </xsl:merge>
                  </xsl:template>
                </xsl:stylesheet>
                """);

        String fallbackSheet = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:attribute-set name="asBad" streamable="yes">
                    <xsl:attribute name="a" select="title"/>
                  </xsl:attribute-set>
                  <xsl:mode name="m1" streamable="yes"/>
                  <xsl:template match="p[1]" mode="#all"/>
                  <xsl:variable name="v">
                    <xsl:if test="true()">
                      <xsl:source-document href="d.xml" streamable="yes">
                        <xsl:apply-templates mode="m1"/>
                      </xsl:source-document>
                    </xsl:if>
                  </xsl:variable>
                </xsl:stylesheet>
                """;
        Stylesheet downgraded = loadWithFallback(fallbackSheet);
        assertThat(downgraded.attributeSets())
                .extracting(AttributeSetDefinition::streamable)
                .containsExactly(false);
        assertThat(downgraded.modes()).anyMatch(m -> "m1".equals(m.name()) && !m.streamable());
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xslt.loader.CompileOptions;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;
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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError se = (XsltStaticError) e;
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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError se = (XsltStaticError) e;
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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE3430"));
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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE3155"));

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
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> assertThat(((XsltStaticError) e).getErrorCode()).isEqualTo("XTSE0020"));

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
}

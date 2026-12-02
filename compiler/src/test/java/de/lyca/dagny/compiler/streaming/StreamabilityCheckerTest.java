// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.streaming;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StreamabilityCheckerTest {

    private final XsltLoader loader = new XsltLoader();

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
}

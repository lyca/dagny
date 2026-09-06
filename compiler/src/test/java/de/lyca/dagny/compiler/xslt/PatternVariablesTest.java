package de.lyca.dagny.compiler.xslt;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XsltStaticError;
import java.io.StringReader;
import org.junit.jupiter.api.Test;

class PatternVariablesTest {

    @Test
    void testUndeclaredVariableInPatternThrowsXPST0008() {
        String xslt = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:template match="foo[$undeclared = 1]">
                    <out/>
                </xsl:template>
            </xsl:stylesheet>
            """;

        XsltStaticError err = assertThrows(XsltStaticError.class, () ->
                new XsltLoader().load(new StringReader(xslt), "test.xsl")
        );
        assertTrue(err.getMessage().contains("XPST0008"), "Expected XPST0008 but got: " + err.getMessage());
    }

    @Test
    void testDeclaredGlobalVariableInPatternAllowed() {
        String xslt = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:variable name="globalVar" select="1"/>
                <xsl:template match="foo[$globalVar = 1]">
                    <out/>
                </xsl:template>
            </xsl:stylesheet>
            """;

        assertDoesNotThrow(() ->
                new XsltLoader().load(new StringReader(xslt), "test.xsl")
        );
    }

    @Test
    void testPatternRangeVariablesAllowed() {
        String xslt = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                <xsl:template match="item[some $x in ./elem satisfies $x = 'a']">
                    <out/>
                </xsl:template>
                <xsl:template match="item[for $n in ancestor::* return $n]">
                    <out2/>
                </xsl:template>
            </xsl:stylesheet>
            """;

        assertDoesNotThrow(() ->
                new XsltLoader().load(new StringReader(xslt), "test.xsl")
        );
    }
}

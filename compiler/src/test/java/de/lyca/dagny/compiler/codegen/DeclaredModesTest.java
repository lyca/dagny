// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.runtime.error.XsltStaticError;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

public class DeclaredModesTest {

    @Test
    public void testDeclaredModesInvalidBooleanXTSE0020() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="invalid">
                    <xsl:template match="/"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE0020", err.errorCode());
    }

    @Test
    public void testDeclaredModesOnStylesheetUndeclaredTemplateXTSE3085() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="yes">
                    <xsl:template match="item" mode="foo">
                        <item-out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE3085", err.errorCode());
    }

    @Test
    public void testDeclaredModesOnStylesheetUndeclaredApplyTemplatesXTSE3085() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="yes">
                    <xsl:template name="main">
                        <xsl:apply-templates select="item" mode="bar"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE3085", err.errorCode());
    }

    @Test
    public void testPackageDefaultsToDeclaredModesYes() {
        String xslt = """
                <xsl:package version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="custom">
                        <item-out/>
                    </xsl:template>
                </xsl:package>
                """;
        XsltLoader loader = new XsltLoader();
        XsltStaticError err = assertThrows(XsltStaticError.class, () -> loader.load(new StringReader(xslt)));
        assertEquals("XTSE3085", err.errorCode());
    }

    @Test
    public void testPackageWithDeclaredModesNoAllowsUndeclared() {
        String xslt = """
                <xsl:package version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="no">
                    <xsl:template match="item" mode="custom">
                        <item-out/>
                    </xsl:template>
                </xsl:package>
                """;
        XsltLoader loader = new XsltLoader();
        assertDoesNotThrow(() -> loader.load(new StringReader(xslt)));
    }

    @Test
    public void testDeclaredModesSatisfiedByXslMode() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="yes">
                    <xsl:mode name="validMode"/>
                    <xsl:template match="item" mode="validMode">
                        <xsl:apply-templates select="sub" mode="validMode"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertDoesNotThrow(() -> loader.load(new StringReader(xslt)));
    }

    @Test
    public void testDeclaredModesUnnamedModeSatisfiedByEmptyXslMode() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="yes">
                    <xsl:mode/>
                    <xsl:template match="item">
                        <xsl:apply-templates select="sub"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertDoesNotThrow(() -> loader.load(new StringReader(xslt)));
    }

    @Test
    public void testCurrentModeOnApplyTemplatesAllowed() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" declared-modes="yes">
                    <xsl:mode name="m"/>
                    <xsl:template match="item" mode="m">
                        <xsl:apply-templates select="sub" mode="#current"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        assertDoesNotThrow(() -> loader.load(new StringReader(xslt)));
    }
}

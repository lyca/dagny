package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class XsltExceptionTest {

    @Test
    void testStaticErrorHierarchyAndCodes() {
        XsltStaticError error = new XsltStaticError("XTSE0210", "Circular xsl:include detected");
        assertThat(error).isInstanceOf(XsltException.class);
        assertThat(error.errorCode()).isEqualTo("XTSE0210");
        assertThat(error.getErrorCode()).isEqualTo("XTSE0210");
        assertThat(error.getMessage()).contains("[XTSE0210]");
        assertThat(error.getMessage()).contains("Circular xsl:include detected");
    }

    @Test
    void testDynamicErrorHierarchyAndCodes() {
        XsltDynamicError error = new XsltDynamicError("XTDE0540", "Ambiguous template match");
        assertThat(error).isInstanceOf(XsltException.class);
        assertThat(error.errorCode()).isEqualTo("XTDE0540");
        assertThat(error.getMessage()).contains("[XTDE0540]");
    }

    @Test
    void testTypeErrorHierarchyAndCodes() {
        XsltTypeError error = new XsltTypeError("XPTY0004", "Type mismatch");
        assertThat(error).isInstanceOf(XsltException.class);
        assertThat(error.errorCode()).isEqualTo("XPTY0004");
        assertThat(error.getMessage()).contains("[XPTY0004]");
    }

    @Test
    void testStaticErrorRaisedOnInvalidMode() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" mode="">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError se = (XsltStaticError) e;
                    assertThat(se.errorCode()).isEqualTo("XTSE0550");
                });
    }

    @Test
    void testStaticErrorRaisedOnFunctionWithoutNamespace() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:function name="myFunc">
                        <xsl:sequence select="42"/>
                    </xsl:function>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(XsltStaticError.class)
                .satisfies(e -> {
                    XsltStaticError se = (XsltStaticError) e;
                    assertThat(se.errorCode()).isEqualTo("XTSE0740");
                });
    }

    @Test
    void testDynamicErrorRaisedOnMessageTerminate() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:message terminate="yes" error-code="err:ERR001">Fatal abort</xsl:message>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        assertThatThrownBy(() -> compiled.transform(store, serializer))
                .isInstanceOf(XsltDynamicError.class)
                .satisfies(e -> {
                    XsltDynamicError de = (XsltDynamicError) e;
                    assertThat(de.errorCode()).contains("ERR001");
                });
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.fn.NodePathFunctions;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XsCastHelper;


public class XsltExceptionTest {

    @Test
    void testStaticErrorHierarchyAndCodes() {
        StaticError error = new StaticError("XTSE0210", "Circular xsl:include detected");
        assertThat(error).isInstanceOf(XPathException.class);
        assertThat(error.errorCode()).isEqualTo("XTSE0210");
        assertThat(error.getErrorCode()).isEqualTo("XTSE0210");
        assertThat(error.getMessage()).contains("[XTSE0210]");
        assertThat(error.getMessage()).contains("Circular xsl:include detected");
    }

    @Test
    void testDynamicErrorHierarchyAndCodes() {
        DynamicError error = new DynamicError("XTDE0540", "Ambiguous template match");
        assertThat(error).isInstanceOf(XPathException.class);
        assertThat(error.errorCode()).isEqualTo("XTDE0540");
        assertThat(error.getMessage()).contains("[XTDE0540]");
    }

    @Test
    void testTypeErrorHierarchyAndCodes() {
        TypeError error = new TypeError("XPTY0004", "Type mismatch");
        assertThat(error).isInstanceOf(XPathException.class);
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
                .isInstanceOf(StaticError.class)
                .satisfies(e -> {
                    StaticError se = (StaticError) e;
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
                .isInstanceOf(StaticError.class)
                .satisfies(e -> {
                    StaticError se = (StaticError) e;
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
                .isInstanceOf(DynamicError.class)
                .satisfies(e -> {
                    DynamicError de = (DynamicError) e;
                    assertThat(de.errorCode()).contains("ERR001");
                });
    }
    @Test
    void testSealedXPathExceptionHierarchyAndExhaustiveSwitch() {
        XPathException se = new StaticError("XTSE0010", "Static failure");
        XPathException de = new DynamicError("XTDE0020", "Dynamic failure");
        XPathException te = new TypeError("XPTY0004", "Type failure");

        assertThat(classify(se)).isEqualTo("static");
        assertThat(classify(de)).isEqualTo("dynamic");
        assertThat(classify(te)).isEqualTo("type");
    }

    private static String classify(XPathException ex) {
        return switch (ex) {
            case StaticError s -> "static";
            case DynamicError d -> "dynamic";
            case TypeError t -> "type";
        };
    }

    @Test
    void testStructuredQNameParsingsAndEquivalence() {
        StructuredQName standard = StructuredQName.fromErrorCode("XTSE1650");
        assertThat(standard.prefix()).isEqualTo("err");
        assertThat(standard.uri()).isEqualTo("http://www.w3.org/2005/xqt-errors");
        assertThat(standard.localName()).isEqualTo("XTSE1650");
        assertThat(standard.eqName()).isEqualTo("Q{http://www.w3.org/2005/xqt-errors}XTSE1650");
        assertThat(standard.clarkName()).isEqualTo("{http://www.w3.org/2005/xqt-errors}XTSE1650");

        StructuredQName fromClark = StructuredQName.fromErrorCode("{http://www.w3.org/2005/xqt-errors}XTSE1650");
        assertThat(fromClark).isEqualTo(standard);

        StructuredQName fromEq = StructuredQName.fromErrorCode("Q{http://www.w3.org/2005/xqt-errors}XTSE1650");
        assertThat(fromEq).isEqualTo(standard);

        QNameValue qv = standard.toQNameValue();
        assertThat(qv.localName()).isEqualTo("XTSE1650");
        assertThat(qv.namespaceUri()).isEqualTo("http://www.w3.org/2005/xqt-errors");
        assertThat(StructuredQName.fromQName(qv)).isEqualTo(standard);
    }

    @Test
    void testSourceLocationFormattingAndNodeExtraction() {
        SourceLocation loc = SourceLocation.of("test.xsl", 15, 3);
        assertThat(loc.isKnown()).isTrue();
        assertThat(loc.toString()).isEqualTo("test.xsl:15:3");

        StaticError err = new StaticError(StructuredQName.fromErrorCode("XTSE0010"), loc, "Parse error");
        assertThat(err.location()).isEqualTo(loc);
        assertThat(err.getMessage()).contains("test.xsl:15:3: [XTSE0010] Parse error");
    }

    @Test
    void testImportSchemaRaisesXTSE1650() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:import-schema namespace="http://example.com/schema"/>
                    <xsl:template match="/">
                        <out/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(StaticError.class)
                .satisfies(e -> {
                    XPathException xe = (XPathException) e;
                    assertThat(xe.errorCode()).isEqualTo("XTSE1650");
                });
    }

    @Test
    void testDynamicErrorPreservesErrorObject() {
        Sequence errVal = Sequence.of(StringValue.of("payload"));
        DynamicError err = new DynamicError(StructuredQName.fromErrorCode("FOER0000"), SourceLocation.UNKNOWN, "Error occurred", errVal, null);
        assertThat(err.errorObject()).isEqualTo(errVal);
    }

    @Test
    void testXsCastHelperAndNodePathFunctionsThrowTypeErrorForXPTY0004() {
        assertThatThrownBy(() -> XsCastHelper.castSequence(Sequence.empty(), AtomicType.INTEGER, false, null))
                .isInstanceOf(TypeError.class)
                .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("XPTY0004"));

        assertThatThrownBy(() -> NodePathFunctions.name(IntegerValue.of(42)))
                .isInstanceOf(TypeError.class)
                .satisfies(e -> assertThat(((TypeError) e).errorCode()).isEqualTo("XPTY0004"));
    }
}

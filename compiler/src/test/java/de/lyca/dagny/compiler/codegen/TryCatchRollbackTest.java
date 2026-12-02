// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TryCatchRollbackTest {

    public record TransformResult(String primaryOutput, Map<String, String> resultDocuments) {}

    @Test
    @DisplayName("4.1.1 Nested xsl:try / xsl:catch blocks (3+ levels) with partial output on each level")
    void testNestedTryCatchWithPartialOutputOnEachLevel() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <l1-partial>L1-active</l1-partial>
                                <xsl:try>
                                    <l2-partial>L2-active</l2-partial>
                                    <xsl:try>
                                        <l3-partial>L3-active</l3-partial>
                                        <xsl:message terminate="yes" select="'L3 dynamic failure'"/>
                                        <l3-unreached/>
                                        <xsl:catch>
                                            <l3-recovered>Caught at level 3</l3-recovered>
                                        </xsl:catch>
                                    </xsl:try>
                                    <l2-after-l3/>
                                    <xsl:catch>
                                        <l2-unreached/>
                                    </xsl:catch>
                                </xsl:try>
                                <l1-after-l2/>
                                <xsl:catch>
                                    <l1-unreached/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        assertThat(res.primaryOutput()).contains("<l1-partial>L1-active</l1-partial>");
        assertThat(res.primaryOutput()).contains("<l2-partial>L2-active</l2-partial>");
        assertThat(res.primaryOutput()).contains("<l3-recovered>Caught at level 3</l3-recovered>");
        assertThat(res.primaryOutput()).contains("<l2-after-l3></l2-after-l3>");
        assertThat(res.primaryOutput()).contains("<l1-after-l2></l1-after-l2>");

        // Verify that l3-partial was rolled back and never made it into the output
        assertThat(res.primaryOutput()).doesNotContain("L3-active");
        assertThat(res.primaryOutput()).doesNotContain("l3-partial");
        assertThat(res.primaryOutput()).doesNotContain("l3-unreached");
        assertThat(res.primaryOutput()).doesNotContain("l2-unreached");
        assertThat(res.primaryOutput()).doesNotContain("l1-unreached");
    }

    @Test
    @DisplayName("4.1.2 xsl:try preceded by multiple complex local variables and attributes (slot safety)")
    void testTryCatchPrecededByManyComplexVariables() throws Exception {
        String xml = "<root><item>alpha</item></root>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="v1"><v1-node>1</v1-node></xsl:variable>
                        <xsl:variable name="v2"><v2-node>2</v2-node></xsl:variable>
                        <xsl:variable name="v3"><v3-node>3</v3-node></xsl:variable>
                        <xsl:variable name="v4"><v4-node>4</v4-node></xsl:variable>
                        <xsl:variable name="v5"><v5-node>5</v5-node></xsl:variable>
                        <xsl:variable name="v6"><v6-node>6</v6-node></xsl:variable>
                        <xsl:variable name="v7"><v7-node>7</v7-node></xsl:variable>
                        <xsl:variable name="v8"><v8-node>8</v8-node></xsl:variable>
                        <out>
                            <xsl:attribute name="attr-a">
                                <xsl:value-of select="concat($v1, '-', $v2, '-', $v3)"/>
                            </xsl:attribute>
                            <xsl:attribute name="attr-b">
                                <xsl:value-of select="concat($v4, '-', $v5, '-', $v6)"/>
                            </xsl:attribute>
                            <xsl:try>
                                <xsl:variable name="inner-var"><inner-node>99</inner-node></xsl:variable>
                                <partial-content><xsl:value-of select="$inner-var"/></partial-content>
                                <xsl:message terminate="yes" select="'Trigger error'"/>
                                <xsl:catch>
                                    <caught-ok>
                                        <xsl:value-of select="concat('vars:', $v1, $v2, $v3, $v4, $v5, $v6, $v7, $v8)"/>
                                    </caught-ok>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        assertThat(res.primaryOutput()).contains("attr-a=\"1-2-3\"");
        assertThat(res.primaryOutput()).contains("attr-b=\"4-5-6\"");
        assertThat(res.primaryOutput()).contains("<caught-ok>vars:12345678</caught-ok>");
        assertThat(res.primaryOutput()).doesNotContain("partial-content");
        assertThat(res.primaryOutput()).doesNotContain("99");
    }

    @Test
    @DisplayName("4.1.3 xsl:result-document inside xsl:try discarded on dynamic error and re-writable in xsl:catch without XTDE1490")
    void testResultDocumentInsideTryDiscardedOnDynamicErrorAndRewrittenInCatch() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <main-out>
                            <xsl:try>
                                <xsl:result-document href="secondary-doc.xml">
                                    <discarded-content>Should never be saved</discarded-content>
                                </xsl:result-document>
                                <xsl:message terminate="yes" select="'Fail after result document'"/>
                                <xsl:catch>
                                    <!-- Rewrite to the exact same URI in catch -->
                                    <xsl:result-document href="secondary-doc.xml">
                                        <recovered-content>Successfully written in catch</recovered-content>
                                    </xsl:result-document>
                                    <catch-status>Recovered</catch-status>
                                </xsl:catch>
                            </xsl:try>
                        </main-out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        assertThat(res.primaryOutput()).contains("<catch-status>Recovered</catch-status>");

        // The secondary result document must contain the catch-written content, NOT the discarded content
        assertThat(res.resultDocuments()).containsKey("secondary-doc.xml");
        String secContent = res.resultDocuments().get("secondary-doc.xml");
        assertThat(secContent).contains("<recovered-content>Successfully written in catch</recovered-content>");
        assertThat(secContent).doesNotContain("discarded-content");
    }

    @Test
    @DisplayName("4.1.4 Error in the middle of open xsl:result-document restores main serializer in xsl:catch")
    void testErrorInsideOpenResultDocumentRestoresMainSerializerInCatch() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <main-out>
                            <xsl:try>
                                <xsl:result-document href="unclosed-sec.xml">
                                    <in-sec>Opening doc...</in-sec>
                                    <xsl:message terminate="yes" select="'Crash while writing secondary doc'"/>
                                    <in-sec-unreached/>
                                </xsl:result-document>
                                <xsl:catch>
                                    <!-- In catch, write to primary serializer -->
                                    <primary-recovery>Handled crash in secondary doc</primary-recovery>
                                </xsl:catch>
                            </xsl:try>
                        </main-out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        // Primary serializer gets the recovery message
        assertThat(res.primaryOutput()).contains("<primary-recovery>Handled crash in secondary doc</primary-recovery>");
        // Unclosed secondary doc was completely discarded
        assertThat(res.resultDocuments()).doesNotContainKey("unclosed-sec.xml");
    }

    @Test
    @DisplayName("4.1.5 rollback-output='no' vs rollback-output='yes' semantics")
    void testRollbackOutputNoVsYes() throws Exception {
        String xml = "<root/>";

        // 1. rollback-output="yes" (default): partial output discarded, catch succeeds
        String xsltYes = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try rollback-output="yes">
                                <partial-yes>Must be discarded</partial-yes>
                                <xsl:message terminate="yes" select="'Boom'"/>
                                <xsl:catch>
                                    <catch-yes>Recovered</catch-yes>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformResult resYes = transform(xml, xsltYes);
        assertThat(resYes.primaryOutput()).contains("<catch-yes>Recovered</catch-yes>");
        assertThat(resYes.primaryOutput()).doesNotContain("partial-yes");

        // 2. rollback-output="no": when error occurs AFTER unrecoverable output was produced,
        // XTDE3530 dynamic error must be thrown per W3C XSLT 3.0 §8.4
        String xsltNoWithOutput = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try rollback-output="no">
                                <partial-no>Unrecoverable write</partial-no>
                                <xsl:message terminate="yes" select="'Boom'"/>
                                <xsl:catch>
                                    <catch-no>Cannot catch because recovery disabled</catch-no>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(xml, xsltNoWithOutput))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE3530");

        // 3. rollback-output="no": when error occurs BEFORE any output was produced,
        // catch clause can execute because tree state didn't need recovery
        String xsltNoWithoutOutput = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try rollback-output="no">
                                <xsl:message terminate="yes" select="'Boom before output'"/>
                                <partial-unreached/>
                                <xsl:catch>
                                    <clean-recovery>NoErrorOutput</clean-recovery>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformResult resNoClean = transform(xml, xsltNoWithoutOutput);
        assertThat(resNoClean.primaryOutput()).contains("<clean-recovery>NoErrorOutput</clean-recovery>");
    }

    @Test
    @DisplayName("4.1.6 xsl:try rollback-output='yes' preserves structural attributes/namespaces on commit and discards on rollback")
    void testTryStructuralAttributesAndNamespaces() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try rollback-output="yes">
                                <xsl:attribute name="bad">should-rollback</xsl:attribute>
                                <xsl:namespace name="badns" select="'urn:bad'"/>
                                <xsl:message terminate="yes" select="'fail'"/>
                                <xsl:catch>
                                    <xsl:attribute name="recovered">true</xsl:attribute>
                                </xsl:catch>
                            </xsl:try>
                            <xsl:try rollback-output="yes">
                                <xsl:namespace name="p" select="'urn:good'"/>
                                <xsl:attribute name="p:attr" namespace="urn:extra">val</xsl:attribute>
                                <child/>
                                <xsl:catch/>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        assertThat(res.primaryOutput())
                .contains("recovered=\"true\"")
                .contains("xmlns:p=\"urn:good\"")
                .contains("xmlns:p_0=\"urn:extra\"")
                .contains("p_0:attr=\"val\"")
                .contains("<child></child>")
                .doesNotContain("should-rollback")
                .doesNotContain("urn:bad");
    }

    @Test
    @DisplayName("4.1.7 xsl:try rollback-output='yes' enforces XTDE0410 after child content and XTDE3530 in CaptureSerializer")
    void testTryAttributeAfterChildAndCaptureSerializerRollbackNo() throws Exception {
        String xml = "<root/>";
        String xsltXtde0410 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out>
                            <xsl:try rollback-output="yes">
                                <child/>
                                <xsl:attribute name="late">fail</xsl:attribute>
                                <xsl:catch errors="err:XTDE0410" xmlns:err="http://www.w3.org/2005/xqt-errors">
                                    <caught code="{$err:code}"/>
                                </xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        TransformResult res0410 = transform(xml, xsltXtde0410);
        assertThat(res0410.primaryOutput()).contains("XTDE0410");

        String xsltXtde3530InVar = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="v">
                            <xsl:try rollback-output="no">
                                <partial/>
                                <xsl:message terminate="yes" select="'boom'"/>
                                <xsl:catch><recovered/></xsl:catch>
                            </xsl:try>
                        </xsl:variable>
                        <xsl:sequence select="$v"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> transform(xml, xsltXtde3530InVar))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE3530");
    }

    @Test
    @DisplayName("4.1.8 xsl:try rollback-output='yes' preserves disable-output-escaping across top-level, elements, and nested xsl:try")
    void testTryPreservesDisableOutputEscaping() throws Exception {
        String xml = "<root/>";
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:param name="p" select="1"/>
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:value-of select="'&amp;lt;'" disable-output-escaping="yes"/>
                                <z><xsl:value-of select="'&amp;gt;'" disable-output-escaping="yes"/></z>
                                <xsl:try>
                                    <xsl:value-of select="'&amp;amp;'" disable-output-escaping="yes"/>
                                    <xsl:catch><err/></xsl:catch>
                                </xsl:try>
                                <xsl:value-of select="10 idiv $p"/>
                                <xsl:catch><err/></xsl:catch>
                            </xsl:try>
                            <xsl:variable name="inVar">
                                <xsl:try>
                                    <xsl:value-of select="'&amp;lt;'" disable-output-escaping="yes"/>
                                    <xsl:catch/>
                                </xsl:try>
                            </xsl:variable>
                            <v><xsl:value-of select="$inVar"/></v>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        TransformResult res = transform(xml, xslt);
        assertThat(res.primaryOutput()).contains("<out>&lt;<z>&gt;</z>&amp;10<v>&amp;lt;</v></out>");
    }

    private static TransformResult transform(String xml, String xslt) throws Exception {
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        FlatNodeStore xmlStore = xmlLoader.load(new StringReader(xml));

        XsltLoader xsltLoader = new XsltLoader();
        Stylesheet stylesheet = xsltLoader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);

        InMemoryResultDocumentHandler handler = new InMemoryResultDocumentHandler();
        Controller controller = new Controller();
        controller.setResultDocumentHandler(handler);

        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        controller.run(() -> {
            try {
                compiled.transform(controller, xmlStore, serializer);
            } catch (Exception e) {
                if (e instanceof RuntimeException re) throw re;
                throw new RuntimeException(e);
            }
        });

        return new TransformResult(writer.toString(), handler.getResults());
    }
}

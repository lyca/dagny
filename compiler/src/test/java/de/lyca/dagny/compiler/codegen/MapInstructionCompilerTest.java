// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MapInstructionCompilerTest {

    private String runTransform(String xslt, String xml) throws Exception {
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        BytecodeCompiler compiler = new BytecodeCompiler();
        byte[] classBytes = compiler.generateClassBytes(stylesheet, "de.lyca.dagny.generated.TestMapStylesheet");

        // Verify generated class bytes using ClassFile API
        ClassModel model = ClassFile.of().parse(classBytes);
        assertThat(ClassFile.of().verify(model)).isEmpty();

        CompiledStylesheet compiled = compiler.compile(stylesheet);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());
        compiled.transform(store, serializer);
        return writer.toString();
    }

    @Test
    @DisplayName("Direct xsl:map compilation with select expressions")
    void testMapCompilationWithSelect() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    exclude-result-prefixes="map">
                    <xsl:template match="/">
                        <xsl:variable name="m" as="item()">
                            <xsl:map>
                                <xsl:map-entry key="'city'" select="'Berlin'"/>
                                <xsl:map-entry key="'code'" select="49"/>
                            </xsl:map>
                        </xsl:variable>
                        <out>
                            <c><xsl:value-of select="$m?city"/></c>
                            <n><xsl:value-of select="$m?code"/></n>
                            <s><xsl:value-of select="map:size($m)"/></s>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<root/>");
        assertThat(out).contains("<c>Berlin</c>");
        assertThat(out).contains("<n>49</n>");
        assertThat(out).contains("<s>2</s>");
    }

    @Test
    @DisplayName("Direct xsl:map-entry compilation with sequence constructor child content")
    void testMapEntryWithChildContent() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    exclude-result-prefixes="map">
                    <xsl:template match="/">
                        <xsl:variable name="m" as="item()">
                            <xsl:map>
                                <xsl:map-entry key="'greeting'">Hello World</xsl:map-entry>
                            </xsl:map>
                        </xsl:variable>
                        <out><xsl:value-of select="$m?greeting"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<root/>");
        assertThat(out).contains("<out>Hello World</out>");
    }

    @Test
    @DisplayName("Nested xsl:map merged into parent map")
    void testNestedMapMerging() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    exclude-result-prefixes="map">
                    <xsl:template match="/">
                        <xsl:variable name="m" as="item()">
                            <xsl:map>
                                <xsl:map-entry key="'a'" select="1"/>
                                <xsl:map>
                                    <xsl:map-entry key="'b'" select="2"/>
                                </xsl:map>
                            </xsl:map>
                        </xsl:variable>
                        <out>
                            <s><xsl:value-of select="map:size($m)"/></s>
                            <b><xsl:value-of select="$m?b"/></b>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<root/>");
        assertThat(out).contains("<s>2</s>");
        assertThat(out).contains("<b>2</b>");
    }

    @Test
    @DisplayName("xsl:for-each inside xsl:map")
    void testForEachInsideMap() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                    xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                    exclude-result-prefixes="map">
                    <xsl:template match="/">
                        <xsl:variable name="m" as="item()">
                            <xsl:map>
                                <xsl:for-each select="1 to 5">
                                    <xsl:map-entry key="." select=". * 10"/>
                                </xsl:for-each>
                            </xsl:map>
                        </xsl:variable>
                        <out>
                            <s><xsl:value-of select="map:size($m)"/></s>
                            <v><xsl:value-of select="$m(3)"/></v>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String out = runTransform(xslt, "<root/>");
        assertThat(out).contains("<s>5</s>");
        assertThat(out).contains("<v>30</v>");
    }

    @Test
    @DisplayName("Duplicate keys in xsl:map throw XTDE3365")
    void testDuplicateKeyThrowsXTDE3365() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m">
                            <xsl:map>
                                <xsl:map-entry key="'dup'" select="1"/>
                                <xsl:map-entry key="'dup'" select="2"/>
                            </xsl:map>
                        </xsl:variable>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform(xslt, "<root/>"))
                .hasMessageContaining("XTDE3365");
    }

    @Test
    @DisplayName("Non-map item in xsl:map throws XTTE3375")
    void testNonMapInMapThrowsXTTE3375() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m">
                            <xsl:map>
                                <xsl:map-entry key="'a'" select="1"/>
                                <xsl:sequence select="99"/>
                            </xsl:map>
                        </xsl:variable>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform(xslt, "<root/>"))
                .hasMessageContaining("XTTE3375");
    }

    @Test
    @DisplayName("Empty key in xsl:map-entry throws XPTY0004")
    void testEmptyKeyThrowsXPTY0004() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m">
                            <xsl:map>
                                <xsl:map-entry key="()" select="1"/>
                            </xsl:map>
                        </xsl:variable>
                        <out><xsl:value-of select="$m"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        assertThatThrownBy(() -> runTransform(xslt, "<root/>"))
                .hasMessageContaining("XPTY0004");
    }
}

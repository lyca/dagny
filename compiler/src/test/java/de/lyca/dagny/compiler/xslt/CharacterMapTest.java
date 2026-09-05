package de.lyca.dagny.compiler.xslt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import org.junit.jupiter.api.Test;

public class CharacterMapTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        OutputProperties props = stylesheet.effectiveOutputProperties();
        XmlSerializer serializer = new XmlSerializer(writer, props);

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    private String runInterpreted(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        OutputProperties props = stylesheet.effectiveOutputProperties();
        XmlSerializer serializer = new XmlSerializer(writer, props);

        XsltTransformer transformer = new XsltTransformer();
        transformer.transform(stylesheet, store, serializer);
        return writer.toString();
    }

    @Test
    void testBasicCharacterMap() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output use-character-maps="html-entities"/>
                    <xsl:character-map name="html-entities">
                        <xsl:output-character character="&#169;" string="&amp;copy;"/>
                        <xsl:output-character character="&#160;" string="&amp;nbsp;"/>
                    </xsl:character-map>
                    <xsl:template match="/">
                        <out>Copyright &#169; 2026&#160;All rights reserved.</out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<out>Copyright &copy; 2026&nbsp;All rights reserved.</out>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<out>Copyright &copy; 2026&nbsp;All rights reserved.</out>");
    }

    @Test
    void testChainedCharacterMaps() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output use-character-maps="cm2"/>
                    <xsl:character-map name="cm1">
                        <xsl:output-character character="A" string="[Alpha]"/>
                    </xsl:character-map>
                    <xsl:character-map name="cm2" use-character-maps="cm1">
                        <xsl:output-character character="B" string="[Beta]"/>
                    </xsl:character-map>
                    <xsl:template match="/">
                        <result>A and B</result>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        String xml = "<root/>";
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        String res1 = runTransform(stylesheet, xml);
        assertThat(res1).contains("<result>[Alpha] and [Beta]</result>");

        String res2 = runInterpreted(stylesheet, xml);
        assertThat(res2).contains("<result>[Alpha] and [Beta]</result>");
    }

    @Test
    void testCircularCharacterMapThrows() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:output use-character-maps="cmA"/>
                    <xsl:character-map name="cmA" use-character-maps="cmB">
                        <xsl:output-character character="A" string="1"/>
                    </xsl:character-map>
                    <xsl:character-map name="cmB" use-character-maps="cmA">
                        <xsl:output-character character="B" string="2"/>
                    </xsl:character-map>
                    <xsl:template match="/"><out/></xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> new XsltLoader().load(new StringReader(xslt)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("XTSE1590");
    }
}

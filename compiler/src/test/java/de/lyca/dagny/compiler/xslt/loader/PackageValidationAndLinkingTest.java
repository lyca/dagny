// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PackageValidationAndLinkingTest {

    private static final String LIB_NS = "http://example.com/lib";
    private static final String PKG_BASE = "http://example.com/pkg/base";

    private static final String BASE_LIB = """
            <xsl:package name="http://example.com/pkg/base" package-version="1.2" version="3.0"
                         xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                         xmlns:xs="http://www.w3.org/2001/XMLSchema"
                         xmlns:lib="http://example.com/lib">
              <xsl:variable name="lib:pubVar" select="'base-v'" as="xs:string" visibility="public"/>
              <xsl:variable name="lib:finVar" select="'fin-v'" as="xs:string" visibility="final"/>
              <xsl:variable name="lib:privVar" select="'priv-v'" visibility="private"/>
              <xsl:variable name="lib:absVar" as="xs:string" visibility="abstract"/>
              <xsl:function name="lib:pubFn" as="xs:string" visibility="public">
                <xsl:param name="x" as="xs:string"/>
                <xsl:sequence select="concat('base:', $x)"/>
              </xsl:function>
              <xsl:function name="lib:finFn" as="xs:string" visibility="final">
                <xsl:param name="x" as="xs:string"/>
                <xsl:sequence select="concat('fin:', $x)"/>
              </xsl:function>
              <xsl:function name="lib:privFn" as="xs:string" visibility="private">
                <xsl:param name="x" as="xs:string"/>
                <xsl:sequence select="concat('priv:', $x)"/>
              </xsl:function>
              <xsl:function name="lib:absFn" as="xs:string" visibility="abstract">
                <xsl:param name="x" as="xs:string"/>
              </xsl:function>
              <xsl:template name="lib:pubTpl" as="xs:string" visibility="public">
                <xsl:param name="p" as="xs:string" select="'def'"/>
                <xsl:sequence select="concat('tpl:', $p)"/>
              </xsl:template>
              <xsl:template name="lib:finTpl" visibility="final">fin</xsl:template>
              <xsl:template name="lib:privTpl" visibility="private">priv</xsl:template>
              <xsl:template name="lib:absTpl" visibility="abstract"/>
              <xsl:attribute-set name="lib:privAs" visibility="private">
                <xsl:attribute name="p">priv</xsl:attribute>
              </xsl:attribute-set>
              <xsl:attribute-set name="lib:pubAs" use-attribute-sets="lib:privAs" visibility="public">
                <xsl:attribute name="a">base</xsl:attribute>
              </xsl:attribute-set>
              <xsl:attribute-set name="lib:finAs" visibility="final">
                <xsl:attribute name="f">1</xsl:attribute>
              </xsl:attribute-set>
              <xsl:attribute-set name="lib:absAs" visibility="abstract"/>
              <xsl:mode name="lib:pubMode" visibility="public"/>
              <xsl:mode name="lib:finMode" visibility="final"/>
              <xsl:template match="item" mode="lib:pubMode"><m><xsl:value-of select="."/></m></xsl:template>
              <xsl:template match="item" mode="lib:finMode"><fm><xsl:value-of select="."/></fm></xsl:template>
            </xsl:package>
            """;

    private Stylesheet load(String mainXslt, Map<String, String> packages) throws Exception {
        XsltLoader loader = new XsltLoader();
        for (var e : packages.entrySet()) {
            String[] parts = e.getKey().split("\\|", 2);
            loader.registerPackage(parts[0], parts.length > 1 ? parts[1] : "1.0", e.getValue(), "mem://" + parts[0]);
        }
        return loader.load(new StringReader(mainXslt));
    }

    private String transform(String mainXslt, Map<String, String> packages, String xml) throws Exception {
        Stylesheet sheet = load(mainXslt, packages);
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter out = new StringWriter();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(sheet);
        compiled.transform(store, new XmlSerializer(out));
        String s = out.toString();
        return s.startsWith("<?xml") && s.contains("?>") ? s.substring(s.indexOf("?>") + 2) : s;
    }

    private void assertStaticError(String mainXslt, Map<String, String> packages, String expectedCode) {
        assertThatThrownBy(() -> load(mainXslt, packages))
                .isInstanceOf(StaticError.class)
                .extracting(e -> ((StaticError) e).errorCode())
                .isEqualTo(expectedCode);
    }

    private String wrapPrincipal(String usePkgBody, String extraBody) {
        return """
                <xsl:package name="http://example.com/pkg/main" package-version="1.0" version="3.0"
                             declared-modes="no"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:xs="http://www.w3.org/2001/XMLSchema"
                             xmlns:lib="http://example.com/lib">
                  <xsl:use-package name="http://example.com/pkg/base" package-version="*">
                """ + usePkgBody + """
                  </xsl:use-package>
                """ + extraBody + """
                </xsl:package>
                """;
    }

    @Test
    void testOverridePublicAndAbstractComponentsWithOriginal() throws Exception {
        String main = wrapPrincipal("""
                <xsl:override default-mode="lib:pubMode">
                  <xsl:variable name="lib:pubVar" select="concat($xsl:original, '+ov')" as="xs:string"/>
                  <xsl:variable name="lib:absVar" select="'impl-abs'" as="xs:string"/>
                  <xsl:function name="lib:pubFn" as="xs:string">
                    <xsl:param name="x" as="xs:string"/>
                    <xsl:sequence select="concat(xsl:original($x), '+ov')"/>
                  </xsl:function>
                  <xsl:function name="lib:absFn" as="xs:string">
                    <xsl:param name="x" as="xs:string"/>
                    <xsl:sequence select="concat('abs:', $x)"/>
                  </xsl:function>
                  <xsl:template name="lib:pubTpl" as="xs:string">
                    <xsl:param name="p" as="xs:string" select="'def'"/>
                    <xsl:variable name="o" as="xs:string"><xsl:call-template name="xsl:original"><xsl:with-param name="p" select="$p"/></xsl:call-template></xsl:variable>
                    <xsl:sequence select="concat($o, '+ov')"/>
                  </xsl:template>
                  <xsl:template name="lib:absTpl">abs-tpl-ok</xsl:template>
                  <xsl:attribute-set name="lib:pubAs" use-attribute-sets="xsl:original">
                    <xsl:attribute name="b">ov</xsl:attribute>
                  </xsl:attribute-set>
                  <xsl:attribute-set name="lib:absAs">
                    <xsl:attribute name="k">v</xsl:attribute>
                  </xsl:attribute-set>
                  <xsl:template match="item"><ov><xsl:value-of select="."/></ov></xsl:template>
                </xsl:override>
                """, """
                <xsl:template match="/">
                  <out xsl:use-attribute-sets="lib:pubAs lib:absAs">
                    <v><xsl:value-of select="concat($lib:pubVar, '|', $lib:absVar)"/></v>
                    <f><xsl:value-of select="concat(lib:pubFn('hi'), '|', lib:absFn('yo'))"/></f>
                    <t><xsl:call-template name="lib:pubTpl"><xsl:with-param name="p" select="'q'"/></xsl:call-template>|<xsl:call-template name="lib:absTpl"/></t>
                    <m><xsl:apply-templates select="//item" mode="lib:pubMode"/></m>
                  </out>
                </xsl:template>
                """);

        String res = transform(main, Map.of(PKG_BASE + "|1.2", BASE_LIB), "<r><item>X</item></r>");
        assertThat(res).contains("<v>base-v+ov|impl-abs</v>")
                .contains("<f>base:hi+ov|abs:yo</f>")
                .contains("<t>tpl:q+ov|abs-tpl-ok</t>")
                .contains("<m><ov>X</ov></m>")
                .contains("a=\"base\"").contains("b=\"ov\"").contains("p=\"priv\"").contains("k=\"v\"");
    }

    @ParameterizedTest
    @CsvSource({
            "'<xsl:override><xsl:function name=\"lib:finFn\" as=\"xs:string\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:function name=\"lib:privFn\" as=\"xs:string\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:function name=\"lib:missingFn\" as=\"xs:string\"><xsl:sequence select=\"string()\"/></xsl:function></xsl:override>', XTSE3058",
            "'<xsl:override><xsl:template name=\"lib:finTpl\">x</xsl:template></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:template name=\"lib:privTpl\">x</xsl:template></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:template name=\"lib:missingTpl\">x</xsl:template></xsl:override>', XTSE3058",
            "'<xsl:override><xsl:variable name=\"lib:finVar\" select=\"''x''\" as=\"xs:string\"/></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:variable name=\"lib:privVar\" select=\"''x''\"/></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:variable name=\"lib:missingVar\" select=\"''x''\"/></xsl:override>', XTSE3058",
            "'<xsl:override><xsl:attribute-set name=\"lib:finAs\"/></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:attribute-set name=\"lib:privAs\"/></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:attribute-set name=\"lib:missingAs\"/></xsl:override>', XTSE3058",
            "'<xsl:override><xsl:template match=\"item\" mode=\"lib:finMode\"/></xsl:override>', XTSE3060",
            "'<xsl:override><xsl:template match=\"item\" mode=\"lib:noMode\"/></xsl:override>', XTSE3058",
            "'<xsl:override><xsl:template match=\"item\" mode=\"#unnamed\"/></xsl:override>', XTSE3440",
            "'<xsl:override><xsl:template match=\"item\" mode=\"#default\"/></xsl:override>', XTSE3440",
            "'<xsl:override><xsl:template match=\"item\" mode=\"#all\"/></xsl:override>', XTSE3440",
            "'<xsl:override><xsl:template match=\"item\"/></xsl:override>', XTSE3440"
    })
    void testOverrideVisibilityAndTargetErrors(String overrideXml, String expectedCode) {
        String main = wrapPrincipal(overrideXml.replace("''", "'"), "");
        assertStaticError(main, Map.of(PKG_BASE + "|1.2", BASE_LIB), expectedCode);
    }

    @Test
    void testOverrideSignatureMismatchAndDuplicateErrors() {
        Map<String, String> pkgs = Map.of(PKG_BASE + "|1.2", BASE_LIB);
        // Function return type, param type, new-each-time, cache mismatches -> XTSE3070
        assertStaticError(wrapPrincipal("<xsl:override><xsl:function name=\"lib:pubFn\" as=\"xs:integer\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"1\"/></xsl:function></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:function name=\"lib:pubFn\" as=\"xs:string\"><xsl:param name=\"x\" as=\"xs:integer\"/><xsl:sequence select=\"'a'\"/></xsl:function></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:function name=\"lib:pubFn\" as=\"xs:string\" new-each-time=\"no\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:function name=\"lib:pubFn\" as=\"xs:string\" cache=\"yes\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function></xsl:override>", ""), pkgs, "XTSE3070");
        // Template return type, context-item, missing param, tunnel mismatch, param type -> XTSE3070
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:integer\"><xsl:param name=\"p\" as=\"xs:string\"/><xsl:sequence select=\"1\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:context-item use=\"required\"/><xsl:param name=\"p\" as=\"xs:string\"/><xsl:sequence select=\"$p\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:sequence select=\"'x'\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:param name=\"p\" as=\"xs:string\" tunnel=\"yes\"/><xsl:sequence select=\"$p\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:param name=\"p\" as=\"xs:integer\"/><xsl:sequence select=\"'x'\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE3070");
        // Variable type mismatch -> XTSE3070
        assertStaticError(wrapPrincipal("<xsl:override><xsl:variable name=\"lib:pubVar\" select=\"42\" as=\"xs:integer\"/></xsl:override>", ""), pkgs, "XTSE3070");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:variable name=\"lib:pubVar\" select=\"'x'\"/></xsl:override>", ""), pkgs, "XTSE3070");
        // Duplicate overrides -> XTSE0770 / XTSE0660 / XTSE0580 / XTSE3051
        assertStaticError(wrapPrincipal("<xsl:override><xsl:function name=\"lib:pubFn\" as=\"xs:string\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function><xsl:function name=\"lib:pubFn\" as=\"xs:string\"><xsl:param name=\"x\" as=\"xs:string\"/><xsl:sequence select=\"$x\"/></xsl:function></xsl:override>", ""), pkgs, "XTSE0770");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:param name=\"p\" as=\"xs:string\"/><xsl:sequence select=\"$p\"/></xsl:template><xsl:template name=\"lib:pubTpl\" as=\"xs:string\"><xsl:param name=\"p\" as=\"xs:string\"/><xsl:sequence select=\"$p\"/></xsl:template></xsl:override>", ""), pkgs, "XTSE0660");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:variable name=\"lib:pubVar\" select=\"'a'\" as=\"xs:string\"/><xsl:variable name=\"lib:pubVar\" select=\"'b'\" as=\"xs:string\"/></xsl:override>", ""), pkgs, "XTSE0580");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:attribute-set name=\"lib:pubAs\"/><xsl:attribute-set name=\"lib:pubAs\"/></xsl:override>", ""), pkgs, "XTSE3051");
    }

    @Test
    void testAcceptWildcardsConflictsAndValidationErrors() throws Exception {
        Map<String, String> pkgs = Map.of(PKG_BASE + "|1.2", BASE_LIB);
        // Wildcard accepts (*, prefix:*, *:local) + hiding abstract components + narrowing final via wildcard
        String ok = wrapPrincipal("""
                <xsl:accept component="*" names="*" visibility="public"/>
                <xsl:accept component="function" names="lib:*" visibility="private"/>
                <xsl:accept component="variable" names="*:absVar" visibility="hidden"/>
                <xsl:accept component="function" names="lib:absFn#1" visibility="hidden"/>
                <xsl:accept component="template" names="lib:absTpl" visibility="hidden"/>
                <xsl:accept component="attribute-set" names="lib:absAs" visibility="hidden"/>
                """, "<xsl:template match=\"/\"><r><xsl:value-of select=\"concat(lib:pubFn('a'), '|', $lib:finVar)\"/></r></xsl:template>");
        assertThat(transform(ok, pkgs, "<x/>")).contains("base:a|fin-v");

        // Invalid accept attributes -> XTSE0020 / XTSE3032 / XTSE0280 / XTSE3080
        assertStaticError(wrapPrincipal("<xsl:accept component=\"bogus\" names=\"*\" visibility=\"public\"/>", ""), pkgs, "XTSE0020");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"function\" names=\"*\" visibility=\"bogus\"/>", ""), pkgs, "XTSE0020");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"function\" names=\"\" visibility=\"public\"/>", ""), pkgs, "XTSE0020");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"*\" names=\"lib:pubVar\" visibility=\"public\"/>", ""), pkgs, "XTSE3032");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"function\" names=\"nope:fn#1\" visibility=\"public\"/>", ""), pkgs, "XTSE0280");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"function\" names=\"nope:*\" visibility=\"public\"/>", ""), pkgs, "XTSE0280");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"variable\" names=\"nope:v\" visibility=\"public\"/>", ""), pkgs, "XTSE0280");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"template\" names=\"lib:absTpl\" visibility=\"abstract\"/>", ""), pkgs, "XTSE3080");
        // Calling unimplemented abstract template from top-level package -> XTSE3080
        assertStaticError(wrapPrincipal("", "<xsl:template match=\"/\"><xsl:call-template name=\"lib:absTpl\"/></xsl:template>"), pkgs, "XTSE3080");
        // Missing or private explicit accept -> XTSE3030 / XTSE3040
        assertStaticError(wrapPrincipal("<xsl:accept component=\"variable\" names=\"lib:noSuch\" visibility=\"public\"/>", ""), pkgs, "XTSE3030");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"function\" names=\"lib:noSuch#1\" visibility=\"public\"/>", ""), pkgs, "XTSE3030");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"template\" names=\"lib:noSuch\" visibility=\"public\"/>", ""), pkgs, "XTSE3030");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"attribute-set\" names=\"lib:noSuch\" visibility=\"public\"/>", ""), pkgs, "XTSE3030");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"variable\" names=\"lib:privVar\" visibility=\"public\"/>", ""), pkgs, "XTSE3040");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"variable\" names=\"lib:finVar\" visibility=\"public\"/>", ""), pkgs, "XTSE3040");
        assertStaticError(wrapPrincipal("<xsl:accept component=\"variable\" names=\"lib:absVar\" visibility=\"public\"/>", ""), pkgs, "XTSE3040");
        // Override + explicit accept conflict -> XTSE3051
        assertStaticError(wrapPrincipal("""
                <xsl:accept component="variable" names="lib:pubVar" visibility="private"/>
                <xsl:override><xsl:variable name="lib:pubVar" select="'x'" as="xs:string"/></xsl:override>
                """, ""), pkgs, "XTSE3051");
        // Invalid children in xsl:use-package and xsl:override -> XTSE0010 / XTSE3000
        assertStaticError(wrapPrincipal("<xsl:variable name=\"x\" select=\"1\"/>", ""), pkgs, "XTSE0010");
        assertStaticError(wrapPrincipal("<xsl:override>bad-text</xsl:override>", ""), pkgs, "XTSE0010");
        assertStaticError(wrapPrincipal("<xsl:override><literal/></xsl:override>", ""), pkgs, "XTSE0010");
        assertStaticError(wrapPrincipal("<xsl:override><xsl:key name=\"k\" match=\"a\" use=\"b\"/></xsl:override>", ""), pkgs, "XTSE0010");
        assertStaticError("""
                <xsl:package name="http://example.com/p" version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:use-package name=""/>
                </xsl:package>
                """, pkgs, "XTSE0010");
        assertStaticError("""
                <xsl:package name="http://example.com/p" version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:use-package name="http://example.com/pkg/base" package-version=""/>
                </xsl:package>
                """, pkgs, "XTSE3000");
        // Direct unit check on conflicting explicit accepts (XTSE3025)
        var acc1 = new AcceptDeclaration("variable", "Q{" + LIB_NS + "}pubVar", "public");
        var acc2 = new AcceptDeclaration("variable", "Q{" + LIB_NS + "}pubVar", "private");
        assertThat(PackageOverrideValidator.applyAccepts(java.util.List.of(acc1), "variable", "Q{" + LIB_NS + "}pubVar", 0, "public")).isEqualTo("public");
        assertThat(PackageOverrideValidator.getTokenPriority("*")).isEqualTo(-0.5);
        assertThat(PackageOverrideValidator.getTokenPriority("Q{u}*")).isEqualTo(-0.25);
        assertThat(PackageOverrideValidator.getTokenPriority("p:a")).isEqualTo(0.0);
        assertThat(acc1.getPriority("template", "Q{" + LIB_NS + "}pubVar", 0)).isEqualTo(Double.NEGATIVE_INFINITY);
        assertThat(PackageLinker.matchQNameExact(null, "a")).isFalse();
        assertThat(PackageLinker.matchQNameExact("p:foo", "q:foo")).isTrue();
        assertThat(PackageLinker.matchQNameExact("Q{u1}foo", "Q{u2}foo")).isFalse();
        assertThat(acc2.matches("variable", "Q{" + LIB_NS + "}pubVar", 0)).isTrue();
    }

    @Test
    void testAcceptedComponentCollisionErrorsXTSE3050() {
        Map<String, String> pkgs = Map.of(PKG_BASE + "|1.2", BASE_LIB);
        // Collisions with locally declared components
        assertStaticError(wrapPrincipal("", "<xsl:variable name=\"lib:pubVar\" select=\"'dup'\"/>"), pkgs, "XTSE3050");
        assertStaticError(wrapPrincipal("", "<xsl:function name=\"lib:pubFn\"><xsl:param name=\"x\"/><xsl:sequence select=\"$x\"/></xsl:function>"), pkgs, "XTSE3050");
        assertStaticError(wrapPrincipal("", "<xsl:template name=\"lib:pubTpl\">dup</xsl:template>"), pkgs, "XTSE3050");
        assertStaticError(wrapPrincipal("", "<xsl:attribute-set name=\"lib:pubAs\"/>"), pkgs, "XTSE3050");
        assertStaticError(wrapPrincipal("", "<xsl:mode name=\"lib:pubMode\"/>"), pkgs, "XTSE3050");

        // Duplicate accepted component from two used packages
        String base2 = BASE_LIB.replace(PKG_BASE, "http://example.com/pkg/base2");
        String dupUse = """
                <xsl:package name="http://example.com/pkg/main" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:lib="http://example.com/lib">
                  <xsl:use-package name="http://example.com/pkg/base" package-version="*"/>
                  <xsl:use-package name="http://example.com/pkg/base2" package-version="*"/>
                </xsl:package>
                """;
        assertStaticError(dupUse, Map.of(PKG_BASE + "|1.2", BASE_LIB, "http://example.com/pkg/base2|1.0", base2), "XTSE3050");
    }

    @ParameterizedTest
    @CsvSource({
            "'<xsl:expose component=\"variable\" names=\"lib:abs\" visibility=\"public\"/><xsl:variable name=\"lib:abs\" visibility=\"abstract\"/>', XTSE3010",
            "'<xsl:expose component=\"variable\" names=\"lib:pub\" visibility=\"abstract\"/><xsl:variable name=\"lib:pub\" select=\"1\" visibility=\"public\"/>', XTSE3010",
            "'<xsl:expose component=\"variable\" names=\"lib:priv\" visibility=\"public\"/><xsl:variable name=\"lib:priv\" select=\"1\" visibility=\"private\"/>', XTSE3010",
            "'<xsl:expose component=\"variable\" names=\"lib:fin\" visibility=\"public\"/><xsl:variable name=\"lib:fin\" select=\"1\" visibility=\"final\"/>', XTSE3010",
            "'<xsl:expose component=\"function\" names=\"lib:fn\" visibility=\"public\"/>', XTSE3020",
            "'<xsl:expose component=\"template\" names=\"lib:missing\" visibility=\"public\"/>', XTSE3020",
            "'<xsl:expose component=\"mode\" names=\"lib:m\" visibility=\"abstract\"/><xsl:mode name=\"lib:m\"/>', XTSE3025",
            "'<xsl:expose component=\"attribute-set\" names=\"lib:as\" visibility=\"abstract\"/><xsl:attribute-set name=\"lib:as\"/>', XTSE3025",
            "'<xsl:expose component=\"variable\" names=\"lib:v\" visibility=\"abstract\"/><xsl:variable name=\"lib:v\" select=\"1\"/>', XTSE3025",
            "'<xsl:expose component=\"variable\" names=\"*\" visibility=\"abstract\"/><xsl:variable name=\"lib:v\" select=\"1\"/>', XTSE3025"
    })
    void testExposeConflicts(String body, String expectedCode) {
        String pkg = """
                <xsl:package name="http://example.com/pkg/exp" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:lib="http://example.com/lib">
                """ + body + """
                </xsl:package>
                """;
        assertStaticError(pkg, Map.of(), expectedCode);
    }

    @Test
    void testMultiLevelChainDiamondCycleAndVersionRanges(@TempDir Path tempDir) throws Exception {
        String pkgC = """
                <xsl:package name="http://example.com/pkg/c" package-version="1.5" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:c="http://example.com/c">
                  <xsl:function name="c:val" visibility="public"><xsl:sequence select="'C-1.5'"/></xsl:function>
                </xsl:package>
                """;
        String pkgC2 = pkgC.replace("1.5", "2.1").replace("C-1.5", "C-2.1");
        String pkgB = """
                <xsl:package name="http://example.com/pkg/b" package-version="1.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:b="http://example.com/b" xmlns:c="http://example.com/c">
                  <xsl:use-package name="http://example.com/pkg/c" package-version="1.*"/>
                  <xsl:function name="b:val" visibility="public"><xsl:sequence select="concat('B:', c:val())"/></xsl:function>
                </xsl:package>
                """;
        String pkgB2 = """
                <xsl:package name="http://example.com/pkg/b2" package-version="1.0" version="3.0"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:b2="http://example.com/b2" xmlns:c="http://example.com/c">
                  <xsl:use-package name="http://example.com/pkg/c" package-version="1.0 to 2.0"/>
                  <xsl:function name="b2:val" visibility="public"><xsl:sequence select="concat('B2:', c:val())"/></xsl:function>
                </xsl:package>
                """;
        String pkgA = """
                <xsl:package name="http://example.com/pkg/a" package-version="1.0" version="3.0"
                             declared-modes="no"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                             xmlns:b="http://example.com/b" xmlns:b2="http://example.com/b2">
                  <xsl:use-package name="http://example.com/pkg/b" package-version="1.0+"/>
                  <xsl:use-package name="http://example.com/pkg/b2" package-version="*"/>
                  <xsl:template match="/"><res><xsl:value-of select="concat(b:val(), ';', b2:val())"/></res></xsl:template>
                </xsl:package>
                """;

        // Test Reader, InputStream, and File package registration + diamond dependency
        Path cFile = tempDir.resolve("pkg-c.xsl");
        Files.writeString(cFile, pkgC, StandardCharsets.UTF_8);
        XsltLoader loader = new XsltLoader();
        loader.registerPackage("http://example.com/pkg/c", "2.1",
                new ByteArrayInputStream(pkgC2.getBytes(StandardCharsets.UTF_8)), "mem://c2");
        loader.registerPackage("http://example.com/pkg/b", "1.0", new StringReader(pkgB), "mem://b");
        loader.registerPackage("http://example.com/pkg/b2", "1.0", pkgB2, "mem://b2");
        loader.registerPackage("http://example.com/pkg/c", "1.5", cFile.toFile(), cFile.toUri().toASCIIString());

        Stylesheet compiledSheet = loader.load(new StringReader(pkgA));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<x/>"));
        StringWriter out = new StringWriter();
        new BytecodeCompiler().compile(compiledSheet).transform(store, new XmlSerializer(out));
        assertThat(out.toString()).contains("B:C-1.5;B2:C-1.5");

        // Resolve C 2.1 via "2.0 to" range
        String pkgUseC2 = """
                <xsl:package name="http://example.com/pkg/u2" version="3.0" declared-modes="no"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:c="http://example.com/c">
                  <xsl:use-package name="http://example.com/pkg/c" package-version="2.0 to"/>
                  <xsl:template match="/"><r><xsl:value-of select="c:val()"/></r></xsl:template>
                </xsl:package>
                """;
        assertThat(transform(pkgUseC2, Map.of("http://example.com/pkg/c|1.5", pkgC, "http://example.com/pkg/c|2.1", pkgC2), "<x/>"))
                .contains("C-2.1");

        // Auto-scan directory for package file via baseUri
        Path mainFile = tempDir.resolve("main.xsl");
        String scanMain = """
                <xsl:package name="http://example.com/pkg/scan" version="3.0" declared-modes="no"
                             xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:c="http://example.com/c">
                  <xsl:use-package name="http://example.com/pkg/c" package-version="to 1.5"/>
                  <xsl:template match="/"><r><xsl:value-of select="c:val()"/></r></xsl:template>
                </xsl:package>
                """;
        Files.writeString(mainFile, scanMain, StandardCharsets.UTF_8);
        Stylesheet scanned = new XsltLoader().load(new StringReader(scanMain), mainFile.toUri().toASCIIString());
        assertThat(scanned.functions()).isNotEmpty();

        // Missing package & non-matching version -> XTSE3000
        assertStaticError("""
                <xsl:package name="http://example.com/m" version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:use-package name="http://example.com/pkg/c" package-version="9.9"/>
                </xsl:package>
                """, Map.of("http://example.com/pkg/c|1.5", pkgC), "XTSE3000");

        // Cyclic dependency A -> B -> A -> XTSE3005
        String cycA = """
                <xsl:package name="http://example.com/cyc/a" version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:use-package name="http://example.com/cyc/b" package-version="*"/>
                </xsl:package>
                """;
        String cycB = """
                <xsl:package name="http://example.com/cyc/b" version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:use-package name="http://example.com/cyc/a" package-version="*"/>
                </xsl:package>
                """;
        assertStaticError(cycA, Map.of("http://example.com/cyc/a|1.0", cycA, "http://example.com/cyc/b|1.0", cycB), "XTSE3005");
    }
}

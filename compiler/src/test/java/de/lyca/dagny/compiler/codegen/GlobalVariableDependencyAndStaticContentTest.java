// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.CommentInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TextInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GlobalVariableDependencyAndStaticContentTest {

    private String runXslt(String xslt, String xml) throws Exception {
        Stylesheet sheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter out = new StringWriter();
        CompiledStylesheet compiled = new BytecodeCompiler().compile(sheet);
        compiled.transform(store, new XmlSerializer(out));
        String s = out.toString();
        return s.startsWith("<?xml") && s.contains("?>") ? s.substring(s.indexOf("?>") + 2) : s;
    }

    @Test
    void testForwardReferencesAcrossFunctionsTemplatesAttributeSetsAndKeys() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="http://example.com/fn">
                  <xsl:key name="by-id" match="item" use="@id"/>
                  <xsl:variable name="vFromFn" select="f:step1(1)"/>
                  <xsl:variable name="vFromArrow" select="2 => f:step1()"/>
                  <xsl:variable name="vFromFnRef" select="let $fn := f:step1#1 return $fn(3)"/>
                  <xsl:variable name="vFromTpl"><xsl:call-template name="build-msg"/></xsl:variable>
                  <xsl:variable name="vFromAttrSet"><box xsl:use-attribute-sets="outer-set"/></xsl:variable>
                  <xsl:variable name="vFromKey" select="string(key('by-id', $keyTarget))"/>
                  <xsl:param name="baseParam" select="10"/>
                  <xsl:variable name="midVar" select="$baseParam + $leafVar"/>
                  <xsl:variable name="leafVar" select="5"/>
                  <xsl:variable name="tplSuffix" select="'-ok'"/>
                  <xsl:variable name="attrVal" select="'blue'"/>
                  <xsl:variable name="keyTarget" select="'k2'"/>

                  <xsl:function name="f:step1"><xsl:param name="n"/><xsl:sequence select="f:step2($n)"/></xsl:function>
                  <xsl:function name="f:step2"><xsl:param name="n"/><xsl:sequence select="$n + $midVar"/></xsl:function>
                  <xsl:template name="build-msg"><xsl:value-of select="concat('msg', $tplSuffix)"/></xsl:template>
                  <xsl:attribute-set name="inner-set"><xsl:attribute name="color" select="$attrVal"/></xsl:attribute-set>
                  <xsl:attribute-set name="outer-set" use-attribute-sets="inner-set"/>

                  <xsl:template match="/">
                    <out fn="{$vFromFn}" arrow="{$vFromArrow}" ref="{$vFromFnRef}"
                         tpl="{$vFromTpl}" color="{$vFromAttrSet/box/@color}" key="{$vFromKey}"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item id='k1'>one</item><item id='k2'>two</item></doc>";
        String res = runXslt(xslt, xml);
        assertThat(res).contains("fn=\"16\"").contains("arrow=\"17\"").contains("ref=\"18\"")
                .contains("tpl=\"msg-ok\"").contains("color=\"blue\"").contains("key=\"two\"");
    }

    @Test
    void testComplexInstructionAndXPathExpressionDependencyWalk() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema">
                  <xsl:variable name="vControl">
                    <xsl:choose>
                      <xsl:when test="$cFlag"><xsl:if test="$cSub"><xsl:value-of select="$cVal" separator="{$cSep}"/></xsl:if></xsl:when>
                      <xsl:otherwise><xsl:sequence select="$cFallback"/></xsl:otherwise>
                    </xsl:choose>
                  </xsl:variable>
                  <xsl:variable name="vLoop">
                    <xsl:for-each select="(2, 1)">
                      <xsl:sort select="." order="{$sOrder}" data-type="number"/>
                      <xsl:value-of select=". + $sOffset"/>
                    </xsl:for-each>
                  </xsl:variable>
                  <xsl:variable name="vGroup">
                    <xsl:for-each-group select="(1, 2, 3)" group-by=". mod $gMod">
                      <xsl:value-of select="current-grouping-key()"/>
                    </xsl:for-each-group>
                  </xsl:variable>
                  <xsl:variable name="vIter">
                    <xsl:iterate select="(1, 2)">
                      <xsl:param name="acc" select="$iInit"/>
                      <xsl:on-completion><xsl:value-of select="$acc + $iEnd"/></xsl:on-completion>
                      <xsl:choose>
                        <xsl:when test=". gt 9"><xsl:break select="$acc"/></xsl:when>
                        <xsl:otherwise><xsl:next-iteration><xsl:with-param name="acc" select="$acc + ."/></xsl:next-iteration></xsl:otherwise>
                      </xsl:choose>
                    </xsl:iterate>
                  </xsl:variable>
                  <xsl:variable name="vNodes">
                    <xsl:document>
                      <xsl:element name="{$elName}">
                        <xsl:attribute name="a" select="$elAttr"/>
                        <xsl:namespace name="p" select="'http://example.com/p'"/>
                        <xsl:comment select="$elComment"/>
                        <xsl:processing-instruction name="pi" select="$elPi"/>
                        <xsl:text expand-text="yes">{$elText}</xsl:text>
                        <xsl:copy-of select="$elCopy"/>
                      </xsl:element>
                      <xsl:where-populated><xsl:on-empty select="$elEmpty"/></xsl:where-populated>
                    </xsl:document>
                  </xsl:variable>
                  <xsl:variable name="vTry">
                    <xsl:try><xsl:value-of select="$tVal"/><xsl:catch><xsl:value-of select="$tCatch"/></xsl:catch></xsl:try>
                  </xsl:variable>
                  <xsl:variable name="vAnalyze">
                    <xsl:analyze-string select="$aSrc" regex="{$aRx}">
                      <xsl:matching-substring><xsl:value-of select="concat(., $aMatch)"/></xsl:matching-substring>
                      <xsl:non-matching-substring><xsl:value-of select="."/></xsl:non-matching-substring>
                    </xsl:analyze-string>
                  </xsl:variable>
                  <xsl:variable name="vMap" as="map(*)">
                    <xsl:map><xsl:map-entry key="$mKey" select="$mVal"/></xsl:map>
                  </xsl:variable>
                  <xsl:variable name="vXPath" select="
                    (for $i in (1, 2) return $i + $xFor)[. gt $xPred],
                    (if ($xCond) then [$xArr]?1 else -$xNeg),
                    (some $k in (1, 2) satisfies $k = $xQuant),
                    ((map { 'k': $xMap })?('k')),
                    ((1 ! (. + $xBang)) cast as xs:integer),
                    (($xCast castable as xs:integer) and ($xCast treat as xs:integer instance of xs:integer))
                  "/>
                  <xsl:variable name="vNum"><xsl:number value="$nVal" format="{$nFmt}"/></xsl:variable>

                  <!-- Declare all referenced variables AFTER their consumers -->
                  <xsl:variable name="cFlag" select="true()"/>
                  <xsl:variable name="cSub" select="true()"/>
                  <xsl:variable name="cVal" select="('A', 'B')"/>
                  <xsl:variable name="cSep" select="'-'"/>
                  <xsl:variable name="cFallback" select="'no'"/>
                  <xsl:variable name="sOrder" select="'ascending'"/>
                  <xsl:variable name="sOffset" select="10"/>
                  <xsl:variable name="gMod" select="2"/>
                  <xsl:variable name="iInit" select="100"/>
                  <xsl:variable name="iEnd" select="7"/>
                  <xsl:variable name="elName" select="'item'"/>
                  <xsl:variable name="elAttr" select="'av'"/>
                  <xsl:variable name="elComment" select="'cm'"/>
                  <xsl:variable name="elPi" select="'pv'"/>
                  <xsl:variable name="elText" select="'tx'"/>
                  <xsl:variable name="elCopy" select="'cp'"/>
                  <xsl:variable name="elEmpty" select="''"/>
                  <xsl:variable name="tVal" select="'ok'"/>
                  <xsl:variable name="tCatch" select="'err'"/>
                  <xsl:variable name="aSrc" select="'a1b'"/>
                  <xsl:variable name="aRx" select="'[0-9]'"/>
                  <xsl:variable name="aMatch" select="'!'"/>
                  <xsl:variable name="mKey" select="'mk'"/>
                  <xsl:variable name="mVal" select="99"/>
                  <xsl:variable name="xFor" select="10"/>
                  <xsl:variable name="xPred" select="10"/>
                  <xsl:variable name="xCond" select="true()"/>
                  <xsl:variable name="xArr" select="5"/>
                  <xsl:variable name="xNeg" select="3"/>
                  <xsl:variable name="xQuant" select="2"/>
                  <xsl:variable name="xMap" select="7"/>
                  <xsl:variable name="xBang" select="4"/>
                  <xsl:variable name="xCast" select="8"/>
                  <xsl:variable name="nVal" select="3"/>
                  <xsl:variable name="nFmt" select="'I'"/>

                  <xsl:template match="/">
                    <res ctrl="{$vControl}" loop="{$vLoop}" grp="{$vGroup}" iter="{$vIter}"
                         try="{$vTry}" rx="{$vAnalyze}" map="{$vMap?mk}" num="{$vNum}"
                         node="{$vNodes/item/@a}:{$vNodes/item}" xp="{string-join($vXPath ! string(.), ',')}"/>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runXslt(xslt, "<r/>");
        assertThat(res).contains("ctrl=\"A-B\"").contains("loop=\"1112\"").contains("grp=\"10\"")
                .contains("iter=\"110\"").contains("try=\"ok\"").contains("rx=\"a1!b\"")
                .contains("map=\"99\"").contains("num=\"III\"").contains("node=\"av:txcp\"")
                .contains("xp=\"11,12,5,true,7,5,true\"");
    }

    @Test
    void testLocalVariableShadowingDoesNotCreateFalseCycle() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <!-- $a uses local $b (shadowing global $b), while global $b depends on global $a -->
                  <xsl:variable name="a" select="
                    (let $b := 4 return $b)
                    + (for $b in 2 return $b)
                    + (if (some $b in 1 satisfies $b = 1) then 1 else 0)
                    + ((function($b) { $b * 3 })(2))
                  "/>
                  <xsl:variable name="aBody">
                    <xsl:variable name="b" select="5"/>
                    <xsl:value-of select="$b"/>
                  </xsl:variable>
                  <xsl:variable name="b" select="$a + number($aBody)"/>
                  <xsl:template match="/"><r><xsl:value-of select="concat($a, ':', $b)"/></r></xsl:template>
                </xsl:stylesheet>
                """;
        // Verify sorter places $a and $aBody strictly before $b (no false cycle)
        Stylesheet sheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = GlobalVariableDependencySorter.sort(
                sheet.globalVariables(), sheet.functions(), sheet.templates(), sheet.attributeSets(), sheet.namespaces());
        List<String> names = sorted.stream().map(VariableInstruction::name).toList();
        assertThat(names.indexOf("a")).isLessThan(names.indexOf("b"));
        assertThat(names.indexOf("aBody")).isLessThan(names.indexOf("b"));

        assertThat(runXslt(xslt, "<r/>")).contains("<r>13:18</r>");
    }

    @Test
    void testIndirectCycleThrowsXTDE0640AndSorterTerminatesGracefully() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:f="http://example.com/fn">
                  <xsl:variable name="a" select="f:getB()"/>
                  <xsl:variable name="b" select="$a + 1"/>
                  <xsl:function name="f:getB"><xsl:sequence select="$b + 1"/></xsl:function>
                  <xsl:template match="/"><r><xsl:value-of select="$a"/></r></xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet sheet = new XsltLoader().load(new StringReader(xslt));
        List<VariableInstruction> sorted = GlobalVariableDependencySorter.sort(
                sheet.globalVariables(), sheet.functions(), sheet.templates(), sheet.attributeSets(), sheet.namespaces());
        assertThat(sorted).hasSize(2);

        assertThatThrownBy(() -> runXslt(xslt, "<r/>"))
                .isInstanceOf(DynamicError.class)
                .extracting(e -> ((DynamicError) e).errorCode())
                .isEqualTo("XTDE0640");
    }

    @Test
    void testStaticGlobalVariablesAndQNameResolution() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:p="http://example.com/ns">
                  <xsl:variable name="p:enabled" static="yes" select="true()"/>
                  <xsl:variable name="p:label" static="yes" select="if ($p:enabled) then 'STATIC-ON' else 'OFF'"/>
                  <xsl:template match="/" use-when="$p:enabled">
                    <r><xsl:value-of select="$p:label"/></r>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        assertThat(runXslt(xslt, "<x/>")).contains("STATIC-ON");

        // Direct unit coverage for QName/prefix resolution, namespace merging, and edge cases
        assertThat(GlobalVariableDependencySorter.sort(null, Map.of())).isNull();
        VariableInstruction single = new VariableInstruction("x", "1", null, List.of(), null);
        assertThat(GlobalVariableDependencySorter.sort(List.of(single), Map.of())).containsExactly(single);

        VariableInstruction v1 = new VariableInstruction("Q{http://ns}a", "$p:b + 1", null, List.of(), null,
                null, null, false, null, false, false, false, Map.of("p", "http://ns"), null);
        VariableInstruction v2 = new VariableInstruction("{http://ns}b", "41", null, List.of(), null);
        List<VariableInstruction> ordered = GlobalVariableDependencySorter.sort(List.of(v1, v2), Map.of());
        assertThat(ordered).extracting(VariableInstruction::name).containsExactly("{http://ns}b", "Q{http://ns}a");

        assertThat(GlobalVariableDependencySorter.toStructuredQName("", Map.of())).isEqualTo(StructuredQName.of("", "", ""));
        assertThat(GlobalVariableDependencySorter.toStructuredQName("$Q{urn:x}v", Map.of()).uri()).isEqualTo("urn:x");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("xs", null)).isEqualTo("http://www.w3.org/2001/XMLSchema");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("fn", null)).isEqualTo("http://www.w3.org/2005/xpath-functions");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("math", null)).isEqualTo("http://www.w3.org/2005/xpath-functions/math");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("map", null)).isEqualTo("http://www.w3.org/2005/xpath-functions/map");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("array", null)).isEqualTo("http://www.w3.org/2005/xpath-functions/array");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("xsl", null)).isEqualTo("http://www.w3.org/1999/XSL/Transform");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("xml", null)).isEqualTo("http://www.w3.org/XML/1998/namespace");
        assertThat(GlobalVariableDependencySorter.resolvePrefix("unknown", Map.of())).isEmpty();
        assertThat(GlobalVariableDependencySorter.mergeNamespaces(null, null)).isEmpty();
        assertThat(GlobalVariableDependencySorter.mergeNamespaces(Map.of("a", "1"), null)).containsEntry("a", "1");
        assertThat(GlobalVariableDependencySorter.mergeNamespaces(null, Map.of("b", "2"))).containsEntry("b", "2");
        assertThat(GlobalVariableDependencySorter.mergeNamespaces(Map.of("a", "1"), Map.of("a", "2"))).containsEntry("a", "2");
    }

    @Test
    void testStaticContentSerializerUnitAndEndToEnd() throws Exception {
        assertThat(StaticContentSerializer.serializeStaticText(null)).isEmpty();
        assertThat(StaticContentSerializer.serializeStaticText(List.of())).isEmpty();
        assertThat(StaticContentSerializer.serializeStaticText(List.of(
                new LiteralText("hello "),
                new TextInstruction("<world & \"all\">", false),
                new CommentInstruction("ignored", null, List.of())
        ))).isEqualTo("hello <world & \"all\">");

        // End-to-end static text paths: global var, local var, param, with-param, comment, PI
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:variable name="gStatic">G<xsl:text>&amp;1</xsl:text></xsl:variable>
                  <xsl:template name="echo">
                    <xsl:param name="p1">default-p1</xsl:param>
                    <xsl:param name="p2">default-p2</xsl:param>
                    <xsl:value-of select="concat($p1, '|', $p2)"/>
                  </xsl:template>
                  <xsl:template match="/">
                    <xsl:variable name="lStatic">L<xsl:text>&lt;2</xsl:text></xsl:variable>
                    <out>
                      <xsl:comment>static-comment</xsl:comment>
                      <xsl:processing-instruction name="my-pi">pi-data</xsl:processing-instruction>
                      <v><xsl:value-of select="concat($gStatic, ':', $lStatic)"/></v>
                      <t><xsl:call-template name="echo"><xsl:with-param name="p1">passed<xsl:text>-1</xsl:text></xsl:with-param></xsl:call-template></t>
                    </out>
                  </xsl:template>
                </xsl:stylesheet>
                """;
        String res = runXslt(xslt, "<r/>");
        assertThat(res).contains("<!--static-comment-->")
                .contains("<?my-pi pi-data?>")
                .contains("<v>G&amp;1:L&lt;2</v>")
                .contains("<t>passed-1|default-p2</t>");
    }
}

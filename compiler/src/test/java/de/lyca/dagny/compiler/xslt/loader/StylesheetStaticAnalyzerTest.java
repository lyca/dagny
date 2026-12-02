// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.FilterExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.LetExpr;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.UnaryExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.model.AnalyzeStringInstruction;
import de.lyca.dagny.compiler.xslt.model.AssertInstruction;
import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.EvaluateInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachGroupInstruction;
import de.lyca.dagny.compiler.xslt.model.ForEachInstruction;
import de.lyca.dagny.compiler.xslt.model.FunctionDefinition;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.IterateInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.MergeInstruction;
import de.lyca.dagny.compiler.xslt.model.MergeKeyDefinition;
import de.lyca.dagny.compiler.xslt.model.NextIterationInstruction;
import de.lyca.dagny.compiler.xslt.model.ParamInstruction;
import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.SequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.SortInstruction;
import de.lyca.dagny.compiler.xslt.model.SourceDocumentInstruction;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.VariableInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.type.SequenceType;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StylesheetStaticAnalyzerTest {

    @Test
    void testAnalyzerPersistsResolvedNamesAndTypesAcrossDeclarationsAndInstructions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xpath-default-namespace="urn:doc"
                                exclude-result-prefixes="#all">
                    <xsl:template match="root">
                        <xsl:variable name="v" select="item"/>
                        <out attr="{$v/@code}" ns="{count(namespace::*)}">
                            <xsl:if test="$v/sub">
                                <xsl:value-of select="$v/sub"/>
                            </xsl:if>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        TemplateRule tr = stylesheet.templates().get(0);

        // Template match pattern resolved with xpath-default-namespace
        StepExpr matchStep = findFirst(tr.patternAst(), StepExpr.class);
        assertThat(matchStep).isNotNull();
        assertThat(matchStep.resolvedName()).isEqualTo(StructuredQName.of("", "urn:doc", "root"));
        assertThat(matchStep.staticType()).isNotNull();

        // Local variable has resolved StepExpr and resolves references to its local slot index (0)
        VariableInstruction varInst = (VariableInstruction) tr.body().get(0);
        StepExpr itemStep = findFirst(varInst.selectAst(), StepExpr.class);
        assertThat(itemStep).isNotNull();
        assertThat(itemStep.resolvedName()).isEqualTo(StructuredQName.of("", "urn:doc", "item"));

        LiteralResultElement outLre = (LiteralResultElement) tr.body().get(1);
        AttributeValueTemplate.ExpressionPart attrAvt =
                (AttributeValueTemplate.ExpressionPart) outLre.attributes().get("attr").parts().get(0);
        VariableRefExpr varRef = findFirst(attrAvt.ast(), VariableRefExpr.class);
        assertThat(varRef).isNotNull();
        assertThat(varRef.qname()).isEqualTo(StructuredQName.of("", "", "v"));
        assertThat(varRef.slotIndex()).isEqualTo(0);

        // Attribute step MUST NOT inherit xpath-default-namespace
        List<StepExpr> attrSteps = findAll(attrAvt.ast(), StepExpr.class);
        StepExpr codeAttr = attrSteps.get(attrSteps.size() - 1);
        assertThat(codeAttr.axis()).isEqualTo(Axis.ATTRIBUTE);
        assertThat(codeAttr.resolvedName()).isEqualTo(StructuredQName.of("", "", "code"));

        // Namespace step & function call inside AVT
        AttributeValueTemplate.ExpressionPart nsAvt =
                (AttributeValueTemplate.ExpressionPart) outLre.attributes().get("ns").parts().get(0);
        FunctionCallExpr countFn = findFirst(nsAvt.ast(), FunctionCallExpr.class);
        assertThat(countFn).isNotNull();
        assertThat(countFn.namespaceUri()).isEqualTo("http://www.w3.org/2005/xpath-functions");
        assertThat(countFn.staticType()).isEqualTo(SequenceType.INTEGER);

        // Verify end-to-end bytecode compilation and execution with resolved ASTs
        String xml = "<root xmlns='urn:doc'><item code='X42'><sub>ok</sub></item></root>";
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw, stylesheet.effectiveOutputProperties()));
        assertThat(sw.toString()).contains("<out attr=\"X42\"");
        assertThat(sw.toString()).contains(">ok</out>");
    }

    @Test
    void testPreservesNestedXpathDefaultNamespaceOverride() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="outer" xpath-default-namespace="urn:outer">
                        <xsl:if xpath-default-namespace="" test="plain">
                            <ok/>
                        </xsl:if>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        TemplateRule tr = stylesheet.templates().get(0);

        StepExpr outerStep = findFirst(tr.patternAst(), StepExpr.class);
        assertThat(outerStep.resolvedName()).isEqualTo(StructuredQName.of("", "urn:outer", "outer"));

        IfInstruction ifInst = (IfInstruction) tr.body().get(0);
        StepExpr innerStep = findFirst(ifInst.testAst(), StepExpr.class);
        assertThat(innerStep.resolvedName()).isEqualTo(StructuredQName.of("", "", "plain"));
    }

    @Test
    void testPreservesUnionTemplateBodyIdentityAndDistinctEmptyTemplates() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="a | b"><hit/></xsl:template>
                    <xsl:template match="c"/>
                    <xsl:template match="d"/>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<TemplateRule> templates = stylesheet.templates();
        assertThat(templates).hasSize(4);
        assertThat(templates.get(0).body()).isSameAs(templates.get(1).body());
        assertThat(templates.get(2).body()).isNotSameAs(templates.get(3).body());
    }

    @Test
    void testTryBlockDefersTypeErrorsToRuntime() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:err="http://www.w3.org/2005/xqt-errors"
                                exclude-result-prefixes="#all">
                    <xsl:template match="/">
                        <out>
                            <xsl:try>
                                <xsl:value-of select="1.5 to 5"/>
                                <xsl:catch errors="*">caught:<xsl:value-of select="$err:code"/></xsl:catch>
                            </xsl:try>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw, stylesheet.effectiveOutputProperties()));
        assertThat(sw.toString()).contains("<out>caught:err:XPTY0004</out>");
    }

    @Test
    void testNamedFunctionRefAndPartialAppPreserveCustomAndSchemaNamespaces() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:local="http://local/"
                                exclude-result-prefixes="xs local">
                    <xsl:function name="local:lower-case" as="xs:string">
                        <xsl:param name="x" as="xs:string"/>
                        <xsl:sequence select="concat('[', lower-case($x), ']')"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <xsl:variable name="ctor" select="xs:dateTime#1"/>
                        <xsl:variable name="q" select="function-name($ctor)"/>
                        <xsl:variable name="userRef" select="local:lower-case#1"/>
                        <xsl:variable name="partial" select="local:lower-case(?)"/>
                        <out><xsl:value-of select="namespace-uri-from-QName($q)"/>|<xsl:value-of select="$userRef('ABC')"/>|<xsl:value-of select="$partial('XYZ')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw, stylesheet.effectiveOutputProperties()));
        assertThat(sw.toString()).contains("<out>http://www.w3.org/2001/XMLSchema|[abc]|[xyz]</out>");
    }

    @Test
    void testFunctionItemComparisonRaisesFOTY0013AtRuntime() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:local="http://local/"
                                exclude-result-prefixes="xs local">
                    <xsl:function name="local:f" as="xs:integer">
                        <xsl:param name="x" as="xs:integer"/>
                        <xsl:sequence select="$x + 1"/>
                    </xsl:function>
                    <xsl:template match="/">
                        <out><xsl:value-of select="local:f#1 eq 3"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        assertThatThrownBy(() -> compiled.transform(store, new XmlSerializer(new StringWriter(), stylesheet.effectiveOutputProperties())))
                .hasMessageContaining("FOTY0013");
    }

    @Test
    void testAnalyzerResolvesAvtsAcrossAllInstructionsAndSorts() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:err="http://example.org/err"
                                xpath-default-namespace="urn:doc"
                                exclude-result-prefixes="#all">
                    <xsl:template match="root">
                        <xsl:variable name="v" select="item"/>
                        <xsl:value-of select="$v" separator="{string($v/@sep)}"/>
                        <xsl:assert test="true()" error-code="{concat('err:', $v/@err)}"/>
                        <xsl:for-each select="$v">
                            <xsl:sort select="."
                                      order="{@ord}"
                                      data-type="{@dt}"
                                      case-order="{@co}"
                                      lang="{@lg}"
                                      collation="{@col}"
                                      stable="{@st}"/>
                        </xsl:for-each>
                        <xsl:for-each-group select="$v" group-by="." collation="{$v/@gcol}">
                            <g/>
                        </xsl:for-each-group>
                        <xsl:analyze-string select="'abc'" regex="{$v/@rx}" flags="{$v/@fl}">
                            <xsl:matching-substring><m/></xsl:matching-substring>
                        </xsl:analyze-string>
                        <xsl:result-document href="out.xml" method="{$v/@meth}" indent="{$v/@ind}"/>
                        <xsl:source-document href="{$v/@src}" streamable="no"/>
                        <xsl:evaluate xpath="'1'" base-uri="{$v/@base}" schema-aware="{$v/@sa}"/>
                        <xsl:merge>
                            <xsl:merge-source select="$v">
                                <xsl:merge-key select="." lang="{$v/@ml}" order="{$v/@mo}" collation="{$v/@mc}" data-type="{$v/@md}" case-order="{$v/@mco}"/>
                            </xsl:merge-source>
                            <xsl:merge-action><k/></xsl:merge-action>
                        </xsl:merge>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        List<XsltInstruction> body = stylesheet.templates().get(0).body();

        ValueOfInstruction vo = (ValueOfInstruction) body.get(1);
        assertAvtResolved(vo.separatorTemplate(), VariableRefExpr.class, FunctionCallExpr.class);

        AssertInstruction ai = (AssertInstruction) body.get(2);
        assertAvtResolved(ai.errorCodeTemplate(), VariableRefExpr.class, FunctionCallExpr.class);

        ForEachInstruction fe = (ForEachInstruction) body.get(3);
        SortInstruction sort = fe.sorts().get(0);
        assertAvtResolved(sort.orderTemplate(), StepExpr.class, null);
        assertAvtResolved(sort.dataTypeTemplate(), StepExpr.class, null);
        assertAvtResolved(sort.caseOrderTemplate(), StepExpr.class, null);
        assertAvtResolved(sort.langTemplate(), StepExpr.class, null);
        assertAvtResolved(sort.collationTemplate(), StepExpr.class, null);
        assertAvtResolved(sort.stableTemplate(), StepExpr.class, null);

        ForEachGroupInstruction feg = (ForEachGroupInstruction) body.get(4);
        assertAvtResolved(feg.collationTemplate(), VariableRefExpr.class, null);

        AnalyzeStringInstruction asi = (AnalyzeStringInstruction) body.get(5);
        assertAvtResolved(asi.regexTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(asi.flagsTemplate(), VariableRefExpr.class, null);

        ResultDocumentInstruction rdi = (ResultDocumentInstruction) body.get(6);
        assertAvtResolved(rdi.optionTemplates().get("method"), VariableRefExpr.class, null);
        assertAvtResolved(rdi.optionTemplates().get("indent"), VariableRefExpr.class, null);

        SourceDocumentInstruction sdi = (SourceDocumentInstruction) body.get(7);
        assertAvtResolved(sdi.hrefTemplate(), VariableRefExpr.class, null);

        EvaluateInstruction evi = (EvaluateInstruction) body.get(8);
        assertAvtResolved(evi.baseUriTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(evi.schemaAwareTemplate(), VariableRefExpr.class, null);

        MergeInstruction mi = (MergeInstruction) body.get(9);
        MergeKeyDefinition mk = mi.sources().get(0).mergeKeys().get(0);
        assertAvtResolved(mk.langTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(mk.orderTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(mk.collationTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(mk.dataTypeTemplate(), VariableRefExpr.class, null);
        assertAvtResolved(mk.caseOrderTemplate(), VariableRefExpr.class, null);
    }

    @Test
    void testAssignsIsolatedSlotIndicesToLocalTemplateAndFunctionVariablesAndParams() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:local="http://local/"
                                exclude-result-prefixes="local">
                    <xsl:param name="gParam" select="'g'"/>
                    <xsl:variable name="gVar" select="'v'"/>
                    <xsl:function name="local:compute">
                        <xsl:param name="a"/>
                        <xsl:param name="b"/>
                        <xsl:variable name="sum" select="$a + $b"/>
                        <xsl:sequence select="let $k := $sum + 1 return $k"/>
                    </xsl:function>
                    <xsl:template match="root">
                        <xsl:param name="p1" select="1"/>
                        <xsl:param name="tun" tunnel="yes" select="2"/>
                        <xsl:variable name="x" select="$p1 + 10"/>
                        <xsl:variable name="x" select="$x + 20"/>
                        <xsl:value-of select="let $y := $x * 2 return $y"/>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));

        // Globals retain slotIndex -1
        assertThat(stylesheet.globalVariables()).hasSize(2);
        assertThat(stylesheet.globalVariables().get(0).slotIndex()).isEqualTo(-1);
        assertThat(stylesheet.globalVariables().get(1).slotIndex()).isEqualTo(-1);

        // Function gets isolated slot counter: params 0, 1; local variable 2; XPath let 3
        FunctionDefinition fn = stylesheet.functions().get(0);
        assertThat(fn.params().get(0).slotIndex()).isEqualTo(0);
        assertThat(fn.params().get(1).slotIndex()).isEqualTo(1);
        VariableInstruction fnSum = (VariableInstruction) fn.body().get(0);
        assertThat(fnSum.slotIndex()).isEqualTo(2);
        List<VariableRefExpr> fnRefs = findAll(fnSum.selectAst(), VariableRefExpr.class);
        assertThat(fnRefs).hasSize(2);
        assertThat(fnRefs.get(0).slotIndex()).isEqualTo(0);
        assertThat(fnRefs.get(1).slotIndex()).isEqualTo(1);
        SequenceInstruction fnRet = (SequenceInstruction) fn.body().get(1);
        LetExpr fnLet = (LetExpr) fnRet.selectAst();
        assertThat(fnLet.bindings().get(0).slotIndex()).isEqualTo(3);

        // Template gets independent slot counter starting at 0; tunnel param keeps -1; shadowed var gets distinct slot
        TemplateRule tr = stylesheet.templates().get(0);
        ParamInstruction p1 = (ParamInstruction) tr.body().get(0);
        ParamInstruction tun = (ParamInstruction) tr.body().get(1);
        VariableInstruction x1 = (VariableInstruction) tr.body().get(2);
        VariableInstruction x2 = (VariableInstruction) tr.body().get(3);
        ValueOfInstruction vo = (ValueOfInstruction) tr.body().get(4);
        assertThat(p1.slotIndex()).isEqualTo(0);
        assertThat(tun.slotIndex()).isEqualTo(-1);
        assertThat(x1.slotIndex()).isEqualTo(1);
        assertThat(x2.slotIndex()).isEqualTo(2);
        LetExpr tmplLet = (LetExpr) vo.selectAst();
        assertThat(tmplLet.bindings().get(0).slotIndex()).isEqualTo(3);
    }

    @Test
    void testFunctionParameterSlotBindingSupportsRecursionTypedParamsAndClosures() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:local="http://local/"
                                exclude-result-prefixes="xs local">
                    <xsl:function name="local:fact" as="xs:integer">
                        <xsl:param name="n" as="xs:integer"/>
                        <xsl:sequence select="if ($n le 1) then 1 else $n * local:fact($n - 1)"/>
                    </xsl:function>
                    <xsl:function name="local:adder">
                        <xsl:param name="base"/>
                        <xsl:variable name="res" as="xs:integer*">
                            <xsl:for-each select="1 to 3">
                                <xsl:variable name="f" select="function($x) { $base + $x }"/>
                                <xsl:sequence select="$f(.)"/>
                            </xsl:for-each>
                        </xsl:variable>
                        <xsl:sequence select="$res"/>
                    </xsl:function>
                    <xsl:function name="local:dyn" as="xs:integer">
                        <xsl:param name="v" as="xs:integer"/>
                        <xsl:evaluate xpath="$v + 7" as="xs:integer">
                            <xsl:with-param name="v" select="$v"/>
                        </xsl:evaluate>
                    </xsl:function>
                    <xsl:template match="/">
                        <out>
                            <xsl:value-of select="local:fact(5)"/>|<xsl:value-of select="local:adder(10)" separator=","/>|<xsl:value-of select="local:dyn(5)"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root/>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw, stylesheet.effectiveOutputProperties()));
        assertThat(sw.toString()).contains("<out>120|11,12,13|12</out>");
    }

    @Test
    void testTemplateAndIterateSlotBindingHandlesShadowingRecursionRequiredParamsErrorsAndClosures() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:template match="/">
                        <xsl:variable name="x" select="10"/>
                        <xsl:variable name="x" select="$x + 5"/>
                        <xsl:variable name="lit">abc</xsl:variable>
                        <xsl:variable name="cap" as="xs:string">
                            <xsl:value-of select="concat($lit, '-', $x)"/>
                        </xsl:variable>
                        <xsl:variable name="callRes">
                            <xsl:call-template name="rec">
                                <xsl:with-param name="n" select="4"/>
                                <xsl:with-param name="tun" select="'T'" tunnel="yes"/>
                            </xsl:call-template>
                        </xsl:variable>
                        <xsl:variable name="applyRes">
                            <xsl:apply-templates select="/root/n"/>
                        </xsl:variable>
                        <xsl:variable name="caught">
                            <xsl:try>
                                <xsl:variable name="errVal" select="1 div 0"/>
                                <xsl:value-of select="$errVal"/>
                                <xsl:catch>ERR</xsl:catch>
                            </xsl:try>
                        </xsl:variable>
                        <xsl:variable name="iterRes">
                            <xsl:iterate select="1 to 3">
                                <xsl:param name="acc" select="0" as="xs:integer"/>
                                <xsl:variable name="acc" select=". * 10"/>
                                <xsl:value-of select="$acc"/>
                                <xsl:next-iteration>
                                    <xsl:with-param name="acc" select="$acc + 1"/>
                                </xsl:next-iteration>
                                <xsl:on-completion>
                                    <xsl:value-of select="concat(':', $acc)"/>
                                </xsl:on-completion>
                            </xsl:iterate>
                        </xsl:variable>
                        <out>
                            <xsl:value-of select="concat($x, '|', $cap, '|', $callRes, '|', $applyRes, '|', $caught, '|', $iterRes)"/>
                        </out>
                    </xsl:template>

                    <xsl:template name="rec">
                        <xsl:param name="n" required="yes" as="xs:integer"/>
                        <xsl:param name="tun" tunnel="yes"/>
                        <xsl:variable name="doubled" select="$n * 2"/>
                        <xsl:choose>
                            <xsl:when test="$n le 1">
                                <xsl:value-of select="concat($doubled, $tun)"/>
                            </xsl:when>
                            <xsl:otherwise>
                                <xsl:variable name="sub">
                                    <xsl:call-template name="rec">
                                        <xsl:with-param name="n" select="$n - 1"/>
                                    </xsl:call-template>
                                </xsl:variable>
                                <xsl:value-of select="concat($doubled, ',', $sub)"/>
                            </xsl:otherwise>
                        </xsl:choose>
                    </xsl:template>

                    <xsl:template match="n">
                        <xsl:param name="def">ok</xsl:param>
                        <xsl:variable name="v" select="string(.)"/>
                        <xsl:for-each select="1 to 2">
                            <xsl:value-of select="concat($def, ':', $v, '-', .)"/>
                        </xsl:for-each>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        TemplateRule rootTpl = stylesheet.templates().get(0);
        VariableInstruction iterVar = (VariableInstruction) rootTpl.body().get(7);
        IterateInstruction iterInst = (IterateInstruction) iterVar.body().get(0);
        NextIterationInstruction nextIter = (NextIterationInstruction) iterInst.body().get(2);
        assertThat(iterInst.params().get(0).slotIndex()).isGreaterThanOrEqualTo(0);
        assertThat(nextIter.withParams().get(0).slotIndex()).isEqualTo(iterInst.params().get(0).slotIndex());

        FlatNodeStore store = new XmlTreeLoader().load(new StringReader("<root><n>z</n></root>"));
        CompiledStylesheet compiled = new BytecodeCompiler().compile(stylesheet);
        StringWriter sw = new StringWriter();
        compiled.transform(store, new XmlSerializer(sw, stylesheet.effectiveOutputProperties()));
        assertThat(sw.toString()).contains("<out>15|abc-15|8,6,4,2T|ok:z-1ok:z-2|ERR|102030:31</out>");
    }

    private static void assertAvtResolved(AttributeValueTemplate avt, Class<? extends XPathNode> expectedNode, Class<? extends XPathNode> secondNode) {
        assertThat(avt).isNotNull();
        AttributeValueTemplate.ExpressionPart ep = (AttributeValueTemplate.ExpressionPart) avt.parts().get(0);
        assertThat(ep.ast().staticType()).isNotNull();
        if (expectedNode == VariableRefExpr.class) {
            VariableRefExpr vr = findFirst(ep.ast(), VariableRefExpr.class);
            assertThat(vr).isNotNull();
            assertThat(vr.qname()).isEqualTo(StructuredQName.of("", "", "v"));
        } else if (expectedNode == StepExpr.class) {
            StepExpr se = findFirst(ep.ast(), StepExpr.class);
            assertThat(se).isNotNull();
            assertThat(se.resolvedName()).isNotNull();
        }
        if (secondNode == FunctionCallExpr.class) {
            FunctionCallExpr fn = findFirst(ep.ast(), FunctionCallExpr.class);
            assertThat(fn).isNotNull();
            assertThat(fn.namespaceUri()).isEqualTo("http://www.w3.org/2005/xpath-functions");
        }
    }

    private static <T extends XPathNode> T findFirst(XPathNode root, Class<T> type) {
        List<T> all = findAll(root, type);
        return all.isEmpty() ? null : all.get(0);
    }

    private static <T extends XPathNode> List<T> findAll(XPathNode root, Class<T> type) {
        List<T> out = new ArrayList<>();
        collect(root, type, out);
        return out;
    }

    private static <T extends XPathNode> void collect(XPathNode node, Class<T> type, List<T> out) {
        if (node == null) return;
        if (type.isInstance(node)) {
            out.add(type.cast(node));
        }
        switch (node) {
            case PathExpr pe -> {
                collect(pe.initialExpr(), type, out);
                for (StepExpr s : pe.steps()) collect(s, type, out);
            }
            case StepExpr se -> {
                for (XPathNode p : se.predicates()) collect(p, type, out);
            }
            case FunctionCallExpr fn -> {
                for (XPathNode a : fn.arguments()) collect(a, type, out);
            }
            case BinaryExpr b -> {
                collect(b.left(), type, out);
                collect(b.right(), type, out);
            }
            case UnaryExpr u -> collect(u.operand(), type, out);
            case FilterExpr f -> {
                collect(f.expr(), type, out);
                for (XPathNode p : f.predicates()) collect(p, type, out);
            }
            case SimpleMapExpr m -> {
                collect(m.left(), type, out);
                collect(m.right(), type, out);
            }
            default -> {}
        }
    }
}

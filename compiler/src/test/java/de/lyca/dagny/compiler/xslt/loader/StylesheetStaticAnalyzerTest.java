package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.compiler.xslt.model.*;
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

        // Local variable has resolved StepExpr and stays compatible with XSLT variable slot (-1)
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
        assertThat(varRef.slotIndex()).isEqualTo(-1);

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

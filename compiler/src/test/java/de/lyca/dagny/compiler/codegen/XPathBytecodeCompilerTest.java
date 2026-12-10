// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.runtime.transform.StaticContext;
import de.lyca.dagny.compiler.xpath.analyzer.StaticNameResolver;
import de.lyca.dagny.compiler.xpath.analyzer.StaticVariableScope;
import de.lyca.dagny.compiler.xpath.ast.Axis;
import de.lyca.dagny.compiler.xpath.ast.CastExpr;
import de.lyca.dagny.compiler.xpath.ast.CastableExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryExpr;
import de.lyca.dagny.compiler.xpath.ast.BinaryOp;
import de.lyca.dagny.compiler.xpath.ast.ContextItemExpr;
import de.lyca.dagny.compiler.xpath.ast.EmptySequenceExpr;
import de.lyca.dagny.compiler.xpath.ast.FunctionCallExpr;
import de.lyca.dagny.compiler.xpath.ast.ArgumentPlaceholder;
import de.lyca.dagny.compiler.xpath.ast.LiteralExpr;
import de.lyca.dagny.compiler.xpath.ast.NameTest;
import de.lyca.dagny.compiler.xpath.ast.PathExpr;
import de.lyca.dagny.compiler.xpath.ast.StepExpr;
import de.lyca.dagny.compiler.xpath.ast.VariableRefExpr;
import de.lyca.dagny.compiler.xpath.ast.WildcardTest;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class XPathBytecodeCompilerTest {

    private String runTransform(String xslt, String xml) throws Exception {
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        StylesheetConstantPool pool = new StylesheetConstantPool();
        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet, pool);

        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        compiled.transform(xmlStore, new XmlSerializer(writer));
        return writer.toString();
    }

    @Test
    @DisplayName("tryEmitDirect returns true for supported literal expressions")
    void testTryEmitDirectLiterals() {
        ClassFile cf = ClassFile.of();
        cf.build(ClassDesc.of("TestClass"), clb -> {
            clb.withMethod("test", MethodTypeDesc.of(ConstantDescs.CD_void), 0, mb -> {
                mb.withCode(cob -> {
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(StringValue.of("abc")))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(IntegerValue.of(123)))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(DoubleValue.of(4.56)))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(BooleanValue.TRUE))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(BooleanValue.FALSE))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(DecimalValue.of("99.99")))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new LiteralExpr(FloatValue.of(1.5f)))).isTrue();
                    cob.return_();
                });
            });
        });
    }

    @Test
    @DisplayName("tryEmitDirect supports built-in functions and resolved FLWOR expressions, and rejects unsupported calls or unresolved slots")
    void testTryEmitDirectFunctionsAndFlwor() {
        ClassFile cf = ClassFile.of();
        cf.build(ClassDesc.of("TestClass3"), clb -> {
            clb.withMethod("test", MethodTypeDesc.of(ConstantDescs.CD_void), 0, mb -> {
                mb.withCode(cob -> {
                    StaticNameResolver resolver = new StaticNameResolver(StaticContext.empty());
                    // Direct built-ins
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("count((1, 2))"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("not(false())"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("position()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("last()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("concat('a', 'b', 'c')"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("upper-case('dagny')"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("math:sqrt(9)"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("xs:integer('42')"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("map:size(map:entry('k', 1))"))).isTrue();

                    // Unresolved FLWOR -> false; resolved FLWOR -> true
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("let $x := 1 return $x + 2"))).isFalse();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("for $x in 1 to 3 return $x * 2"))).isFalse();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("some $x in 1 to 3 satisfies $x = 2"))).isFalse();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, resolver.resolve(XPathParser.parse("let $x := 1 return $x + 2"), new StaticVariableScope()))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, resolver.resolve(XPathParser.parse("for $x in 1 to 3 return $x * 2"), new StaticVariableScope()))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, resolver.resolve(XPathParser.parse("some $x in 1 to 3 satisfies $x = 2"), new StaticVariableScope()))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, resolver.resolve(XPathParser.parse("every $x in 1 to 3 satisfies $x > 0"), new StaticVariableScope()))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("total instance of element()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("total treat as element()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("total cast as xs:integer"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("total castable as xs:integer"))).isTrue();

                    // Context-dependent and XSLT built-ins compile directly
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("current()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("doc('test.xml')"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("resolve-uri('a.xml')"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("name()"))).isTrue();

                    // HOF partial function application and named function references compile directly
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new FunctionCallExpr(null, "concat", List.of(ArgumentPlaceholder.INSTANCE, new LiteralExpr(StringValue.of("a")))))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("upper-case#1"))).isTrue();

                    // Unsupported built-ins / unknown prefixes -> false
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new FunctionCallExpr("f", "custom", List.of()))).isFalse();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("xs:bogus('1')"))).isFalse();

                    cob.return_();
                });
            });
        });
    }

    @Test
    @DisplayName("tryEmitDirect returns true for slot-indexed variables, context items, path steps, arithmetic and comparisons")
    void testTryEmitDirectVariablesAndContext() {
        ClassFile cf = ClassFile.of();
        cf.build(ClassDesc.of("TestClass2"), clb -> {
            clb.withMethod("test", MethodTypeDesc.of(ConstantDescs.CD_void), 0, mb -> {
                mb.withCode(cob -> {
                    VariableRefExpr slotVar = new VariableRefExpr(StructuredQName.of("", "", "x"), 2);
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, slotVar)).isTrue();

                    VariableRefExpr unassignedVar = new VariableRefExpr(StructuredQName.of("", "", "y"), -1);
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, unassignedVar)).isFalse();

                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new ContextItemExpr())).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, new EmptySequenceExpr())).isTrue();

                    // Arithmetic expressions
                    BinaryExpr add = new BinaryExpr(BinaryOp.PLUS, new LiteralExpr(IntegerValue.of(1)), new LiteralExpr(IntegerValue.of(2)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, add)).isTrue();

                    BinaryExpr sub = new BinaryExpr(BinaryOp.MINUS, new LiteralExpr(IntegerValue.of(10)), slotVar);
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, sub)).isTrue();

                    BinaryExpr mul = new BinaryExpr(BinaryOp.MULTIPLY, slotVar, new LiteralExpr(DoubleValue.of(2.5)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, mul)).isTrue();

                    BinaryExpr div = new BinaryExpr(BinaryOp.DIV, slotVar, new LiteralExpr(IntegerValue.of(2)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, div)).isTrue();

                    // Comparisons
                    BinaryExpr eq = new BinaryExpr(BinaryOp.EQ, slotVar, new LiteralExpr(IntegerValue.of(42)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, eq)).isTrue();

                    BinaryExpr ne = new BinaryExpr(BinaryOp.NE, new LiteralExpr(StringValue.of("a")), new LiteralExpr(StringValue.of("b")));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, ne)).isTrue();

                    BinaryExpr valEq = new BinaryExpr(BinaryOp.EQ_V, slotVar, new LiteralExpr(IntegerValue.of(1)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, valEq)).isTrue();

                    BinaryExpr valNe = new BinaryExpr(BinaryOp.NE_V, slotVar, new LiteralExpr(IntegerValue.of(2)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, valNe)).isTrue();

                    // Integer division & remaining binary ops compile directly
                    BinaryExpr idiv = new BinaryExpr(BinaryOp.IDIV, slotVar, new LiteralExpr(IntegerValue.of(2)));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, idiv)).isTrue();

                    // Simple map, arrow, map/array constructors, and lookup compile directly
                    de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr mapExpr =
                            new de.lyca.dagny.compiler.xpath.ast.SimpleMapExpr(new ContextItemExpr(), new ContextItemExpr(), false);
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, mapExpr)).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("'abc' => upper-case()"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("map { 'a': 1, 'b': 2 }"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("[1, 2, 3]"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("array { 1 to 3 }"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("map { 'k': 42 }?k"))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("?k"))).isTrue();

                    // Dynamic function call compiles directly; inline function without pool falls back in tryEmitDirect
                    de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr dynCall =
                            new de.lyca.dagny.compiler.xpath.ast.DynamicFunctionCallExpr(
                                    new VariableRefExpr(StructuredQName.of("", "", "fn"), 1), List.of());
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, dynCall)).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("function($x) { $x + 1 }"))).isFalse();

                    // Simple path steps
                    StepExpr childStar = new StepExpr(Axis.CHILD, new WildcardTest(null), List.of());
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, childStar)).isTrue();

                    StepExpr childName = new StepExpr(Axis.CHILD, new NameTest(null, "foo"), List.of());
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, childName)).isTrue();

                    StepExpr attrName = new StepExpr(Axis.ATTRIBUTE, new NameTest(null, "id"), List.of());
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, attrName)).isTrue();

                    StepExpr attrStar = new StepExpr(Axis.ATTRIBUTE, new WildcardTest(null), List.of());
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, attrStar)).isTrue();

                    // Step with predicates now compiles directly
                    StepExpr stepWithPred = new StepExpr(Axis.CHILD, new NameTest(null, "foo"), List.of(new LiteralExpr(IntegerValue.of(1))));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, stepWithPred)).isTrue();

                    // PathExpr with single step
                    PathExpr relPath = new PathExpr(false, List.of(childName));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, relPath)).isTrue();

                    PathExpr contextPath = new PathExpr(false, new ContextItemExpr(), List.of(attrName));
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, contextPath)).isTrue();

                    cob.return_();
                });
            });
        });
    }

    @Test
    @DisplayName("Compiled stylesheet correctly evaluates arithmetic, comparisons, and path steps")
    void testCompiledXPathExpressions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <root>
                            <xsl:variable name="msg" select="'Hello World'"/>
                            <xsl:variable name="num" select="42"/>
                            <xsl:variable name="flag" select="true()"/>
                            <v1><xsl:value-of select="$msg"/></v1>
                            <v2><xsl:value-of select="$num + 8"/></v2>
                            <xsl:if test="$flag">
                                <v3>Active</v3>
                            </xsl:if>
                            <xsl:choose>
                                <xsl:when test="false()">
                                    <v4>Never</v4>
                                </xsl:when>
                                <xsl:when test="$num = 42">
                                    <v4>Answer</v4>
                                </xsl:when>
                            </xsl:choose>
                            <v5><xsl:value-of select="."/></v5>
                        </root>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<data>ContextContent</data>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<v1>Hello World</v1>");
        assertThat(out).contains("<v2>50</v2>");
        assertThat(out).contains("<v3>Active</v3>");
        assertThat(out).contains("<v4>Answer</v4>");
        assertThat(out).contains("<v5>ContextContent</v5>");
    }

    @Test
    @DisplayName("Compiled stylesheet handles empty sequence and context item fallback properly")
    void testEmptySequenceAndContextItem() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item">
                        <res>
                            <xsl:variable name="empty" select="()"/>
                            <xsl:if test="empty($empty)">
                                <is-empty>yes</is-empty>
                            </xsl:if>
                            <val><xsl:value-of select="."/></val>
                        </res>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<item>node-text</item>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<is-empty>yes</is-empty>");
        assertThat(out).contains("<val>node-text</val>");
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates multi-step paths, predicates, conditionals, unary ops, and current() in predicates")
    void testCompiledPathsPredicatesConditionalsAndCurrent() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/doc">
                        <out>
                            <neg><xsl:value-of select="-items/item[1] + 5"/></neg>
                            <cond><xsl:value-of select="if (items/item[last()] > 25) then 'big' else 'small'"/></cond>
                            <concat><xsl:value-of select="items/item[2]/@code || ':' || (10 idiv 3) || ':' || (10 mod 3)"/></concat>
                            <xsl:for-each select="refs/ref">
                                <matched id="{@target}"><xsl:value-of select="/doc/items/item[@code = current()/@target]"/></matched>
                            </xsl:for-each>
                            <slice><xsl:value-of select="/doc/items/item[position() &gt; 1][1]"/></slice>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <doc>
                    <items><item code="a">10</item><item code="b">20</item><item code="c">30</item></items>
                    <refs><ref target="c"/><ref target="a"/></refs>
                </doc>
                """;
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<neg>-5</neg>");
        assertThat(out).contains("<cond>big</cond>");
        assertThat(out).contains("<concat>b:3:1</concat>");
        assertThat(out).contains("<matched id=\"c\">30</matched><matched id=\"a\">10</matched>");
        assertThat(out).contains("<slice>20</slice>");
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates FLWOR expressions and built-in function calls directly")
    void testCompiledFlworAndBuiltInFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:math="http://www.w3.org/2005/xpath-functions/math"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="math xs">
                    <xsl:template match="/doc">
                        <out>
                            <letVal><xsl:value-of select="let $a := count(item), $b := 10 return let $a := $a + 1 return $a * $b"/></letVal>
                            <forVal><xsl:value-of select="string-join(for $i in item return concat(upper-case($i/@code), ':', normalize-space($i)), ',')"/></forVal>
                            <mathVal><xsl:value-of select="xs:integer(math:pow(2, 5))"/></mathVal>
                            <xsl:for-each select="item">
                                <xsl:if test="not(empty(@code)) and exists(.)">
                                    <entry pos="{position()}" last="{last()}" len="{string-length()}"><xsl:value-of select="normalize-space()"/></entry>
                                </xsl:if>
                            </xsl:for-each>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item code=\"a\">  alpha  </item><item code=\"b\">beta</item></doc>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<letVal>30</letVal>");
        assertThat(out).contains("<forVal>A:alpha,B:beta</forVal>");
        assertThat(out).contains("<mathVal>32</mathVal>");
        assertThat(out).contains("<entry pos=\"1\" last=\"2\" len=\"9\">alpha</entry>");
        assertThat(out).contains("<entry pos=\"2\" last=\"2\" len=\"4\">beta</entry>");
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates instance of, treat as, cast as, castable as, and quantified expressions")
    void testCompiledTypeAndQuantifiedExpressions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:s="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs s">
                    <xsl:template match="/doc">
                        <out>
                            <inst><xsl:value-of select="count(item) instance of xs:integer"/></inst>
                            <treated><xsl:value-of select="(item[1] treat as element(item))/@code"/></treated>
                            <casted><xsl:value-of select="(item[1]/@val cast as s:integer) + 5"/></casted>
                            <castable><xsl:if test="item[1]/@val castable as xs:integer and not(item[1]/@code castable as xs:integer)">ok</xsl:if></castable>
                            <someVal><xsl:if test="some $i in item satisfies $i/@val cast as xs:integer = 20">found</xsl:if></someVal>
                            <everyVal><xsl:value-of select="every $i in item satisfies $i/@val castable as xs:integer"/></everyVal>
                            <currQuant><xsl:for-each select="item[1]"><xsl:value-of select="some $x in ../item satisfies $x/@code = current()/@code"/></xsl:for-each></currQuant>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item code=\"a\" val=\"10\"/><item code=\"b\" val=\"20\"/></doc>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<inst>true</inst>");
        assertThat(out).contains("<treated>a</treated>");
        assertThat(out).contains("<casted>15</casted>");
        assertThat(out).contains("<castable>ok</castable>");
        assertThat(out).contains("<someVal>found</someVal>");
        assertThat(out).contains("<everyVal>true</everyVal>");
        assertThat(out).contains("<currQuant>true</currQuant>");
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates XSLT context functions (key, grouping, regex, accumulator, introspection)")
    void testCompiledXsltContextFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="xs">
                    <xsl:key name="itemByCode" match="item" use="@code"/>
                    <xsl:accumulator name="acc" initial-value="0">
                        <xsl:accumulator-rule match="item" select="$value + 1"/>
                    </xsl:accumulator>
                    <xsl:mode use-accumulators="acc"/>
                    <xsl:template match="/doc">
                        <out>
                            <ctx name="{name()}" local="{local-name()}" children="{has-children()}" rootMatch="{root() is /}"/>
                            <byKey><xsl:value-of select="key('itemByCode', 'b')"/></byKey>
                            <currTest><xsl:value-of select="item[1]/(../item[@code = 'b']/current()/name())"/></currTest>
                            <groups>
                                <xsl:for-each-group select="item" group-by="@cat">
                                    <g key="{current-grouping-key()}" count="{count(current-group())}">
                                        <xsl:value-of select="string-join(current-group() ! concat(name(), ':', accumulator-before('acc'), '-', accumulator-after('acc')), ',')"/>
                                    </g>
                                </xsl:for-each-group>
                            </groups>
                            <regex>
                                <xsl:analyze-string select="'2026-11'" regex="^(\\d+)-(\\d+)$">
                                    <xsl:matching-substring><y><xsl:value-of select="regex-group(1)"/></y><m><xsl:value-of select="regex-group(2)"/></m></xsl:matching-substring>
                                </xsl:analyze-string>
                            </regex>
                            <intro ver="{system-property('xsl:version')}" fnAvail="{function-available('key', 2)}"
                                   elAvail="{element-available('xsl:iterate')}" tpAvail="{type-available('xs:integer')}"
                                   defColl="{string-length(default-collation()) gt 0}" ser="{serialize(item[1])}"/>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item code=\"a\" cat=\"x\">One</item><item code=\"b\" cat=\"x\">Two</item><item code=\"c\" cat=\"y\">Three</item></doc>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<ctx name=\"doc\" local=\"doc\" children=\"true\" rootMatch=\"true\"></ctx>");
        assertThat(out).contains("<byKey>Two</byKey>");
        assertThat(out).contains("<currTest>doc</currTest>");
        assertThat(out).contains("<g key=\"x\" count=\"2\">item:1-1,item:2-2</g>");
        assertThat(out).contains("<g key=\"y\" count=\"1\">item:3-3</g>");
        assertThat(out).contains("<y>2026</y><m>11</m>");
        assertThat(out).contains("ver=\"3.0\"");
        assertThat(out).contains("fnAvail=\"true\"");
        assertThat(out).contains("elAvail=\"true\"");
        assertThat(out).contains("tpAvail=\"true\"");
        assertThat(out).contains("defColl=\"true\"");
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates HOF constructs (inline closures, named refs, dynamic calls, partial application)")
    void testCompiledHigherOrderFunctions() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                xmlns:fn="http://www.w3.org/2005/xpath-functions"
                                xmlns:math="http://www.w3.org/2005/xpath-functions/math"
                                xmlns:my="urn:test:my"
                                exclude-result-prefixes="xs fn math my">
                    <xsl:function name="my:triple" as="xs:integer">
                        <xsl:param name="v" as="xs:integer"/>
                        <xsl:sequence select="$v * 3"/>
                    </xsl:function>
                    <xsl:template match="/doc">
                        <out>
                            <inlineBasic><xsl:value-of select="let $add := function($a as xs:integer, $b as xs:integer) as xs:integer { $a + $b } return $add(10, 32)"/></inlineBasic>
                            <closure><xsl:value-of select="let $factor := 10 return let $mk := function($offset as xs:integer) { function($x as xs:integer) { $x * $factor + $offset } } return $mk(5)(3)"/></closure>
                            <shadow><xsl:value-of select="string-join((let $x := 100, $f := function($x as xs:integer) { $x + 1 } return ($f(5), $x)) ! string(.), ',')"/></shadow>
                            <namedUpper><xsl:value-of select="let $u := fn:upper-case#1 return $u('dagny')"/></namedUpper>
                            <namedMath><xsl:value-of select="let $sq := math:sqrt#1 return $sq(81)"/></namedMath>
                            <namedUser><xsl:value-of select="(my:triple#1)(7)"/></namedUser>
                            <dynLookup><xsl:value-of select="let $m := map { 'k': 'v' }, $a := [10, 20, 30] return concat($m('k'), ':', $a(2))"/></dynLookup>
                            <partialFn><xsl:value-of select="let $bang := concat(?, '!') return $bang('ok')"/></partialFn>
                            <partialDyn><xsl:value-of select="let $add := function($a as xs:integer, $b as xs:integer) { $a + $b } return $add(?, 10)(5)"/></partialDyn>
                            <partialMap><xsl:value-of select="string-join(for-each(('a', 'b'), concat(?, '!')), ',')"/></partialMap>
                            <hofEach><xsl:value-of select="string-join(for-each(1 to 4, function($i) { string($i * 2) }), ',')"/></hofEach>
                            <hofFilter><xsl:value-of select="string-join(filter(('alpha', 'be', 'gamma'), function($s) { string-length($s) gt 2 }) ! upper-case(.), ',')"/></hofFilter>
                            <hofFold><xsl:value-of select="fold-left(1 to 5, 0, function($acc, $n) { $acc + $n })"/></hofFold>
                            <hofSort><xsl:value-of select="string-join(sort(('c', 'a', 'b')), '')"/></hofSort>
                            <fnLookup><xsl:value-of select="function-lookup(QName('http://www.w3.org/2005/xpath-functions', 'concat'), 2)('x', 'y')"/></fnLookup>
                            <ctxItemInClosure><xsl:value-of select="item[1]/((let $f := function($n) { concat($n/@code, '=', $n) } return $f(.)))"/></ctxItemInClosure>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item code=\"a\">one</item></doc>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<inlineBasic>42</inlineBasic>");
        assertThat(out).contains("<closure>35</closure>");
        assertThat(out).contains("<shadow>6,100</shadow>");
        assertThat(out).contains("<namedUpper>DAGNY</namedUpper>");
        assertThat(out).contains("<namedMath>9</namedMath>");
        assertThat(out).contains("<namedUser>21</namedUser>");
        assertThat(out).contains("<dynLookup>v:20</dynLookup>");
        assertThat(out).contains("<partialFn>ok!</partialFn>");
        assertThat(out).contains("<partialDyn>15</partialDyn>");
        assertThat(out).contains("<partialMap>a!,b!</partialMap>");
        assertThat(out).contains("<hofEach>2,4,6,8</hofEach>");
        assertThat(out).contains("<hofFilter>ALPHA,GAMMA</hofFilter>");
        assertThat(out).contains("<hofFold>15</hofFold>");
        assertThat(out).contains("<hofSort>abc</hofSort>");
        assertThat(out).contains("<fnLookup>xy</fnLookup>");
        assertThat(out).contains("<ctxItemInClosure>a=one</ctxItemInClosure>");
    }

    @Test
    @DisplayName("canEmitDirect guards oversized sequence, array, and map constructors beyond 250 elements")
    void testCanEmitDirectGuardsOversizedConstructors() {
        String seq250 = "(" + IntStream.rangeClosed(1, 250).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + ")";
        String seq251 = "(" + IntStream.rangeClosed(1, 251).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + ")";
        String arr250 = "[" + IntStream.rangeClosed(1, 250).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + "]";
        String arr251 = "[" + IntStream.rangeClosed(1, 251).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + "]";
        String map250 = "map { " + IntStream.rangeClosed(1, 250).mapToObj(i -> "'k" + i + "': " + i).collect(Collectors.joining(", ")) + " }";
        String map251 = "map { " + IntStream.rangeClosed(1, 251).mapToObj(i -> "'k" + i + "': " + i).collect(Collectors.joining(", ")) + " }";

        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(seq250))).isTrue();
        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(seq251))).isFalse();
        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(arr250))).isTrue();
        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(arr251))).isFalse();
        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(map250))).isTrue();
        assertThat(XPathBytecodeCompiler.canEmitDirect(XPathParser.parse(map251))).isFalse();
    }

    @Test
    @DisplayName("Compiled stylesheet evaluates oversized (500+ element) sequence, array, and map constructors without bytecode overflow")
    void testOversizedConstructorsCompileAndExecute() throws Exception {
        String seq500 = "(" + IntStream.rangeClosed(1, 500).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + ")";
        String arr500 = "[" + IntStream.rangeClosed(1, 500).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + "]";
        String map500 = "map { " + IntStream.rangeClosed(1, 500).mapToObj(i -> "'k" + i + "': " + i).collect(Collectors.joining(", ")) + " }";
        String seqWithCurrent = "(" + IntStream.rangeClosed(1, 300).mapToObj(Integer::toString).collect(Collectors.joining(", ")) + ", string(current()/@id))";

        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:array="http://www.w3.org/2005/xpath-functions/array"
                                xmlns:map="http://www.w3.org/2005/xpath-functions/map"
                                exclude-result-prefixes="array map">
                    <xsl:template match="/doc">
                        <out>
                            <seqSum><xsl:value-of select="sum(%s)"/></seqSum>
                            <seqCount><xsl:value-of select="count(%s)"/></seqCount>
                            <arrSize><xsl:value-of select="array:size(%s)"/></arrSize>
                            <arrLast><xsl:value-of select="(%s)(500)"/></arrLast>
                            <mapSize><xsl:value-of select="map:size(%s)"/></mapSize>
                            <mapLast><xsl:value-of select="(%s)?k500"/></mapLast>
                            <currLast><xsl:value-of select="(%s)[last()]"/></currLast>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(seq500, seq500, arr500, arr500, map500, map500, seqWithCurrent);

        String out = runTransform(xslt, "<doc id=\"ok\"/>");
        assertThat(out).contains("<seqSum>125250</seqSum>");
        assertThat(out).contains("<seqCount>500</seqCount>");
        assertThat(out).contains("<arrSize>500</arrSize>");
        assertThat(out).contains("<arrLast>500</arrLast>");
        assertThat(out).contains("<mapSize>500</mapSize>");
        assertThat(out).contains("<mapLast>500</mapLast>");
        assertThat(out).contains("<currLast>ok</currLast>");
    }

    @Test
    @DisplayName("Prefixed, document-node, and typed KindTest steps compile directly and filter accurately")
    void testPrefixedAndTypedKindTestSteps() throws Exception {
        Map<String, String> ns = Map.of(
                "ns", "urn:test:ns",
                "xlink", "http://www.w3.org/1999/xlink",
                "xs", "http://www.w3.org/2001/XMLSchema"
        );
        ClassFile.of().build(ClassDesc.of("TestKindTestDirect"), clb ->
                clb.withMethod("test", MethodTypeDesc.of(ConstantDescs.CD_void), 0, mb -> mb.withCode(cob -> {
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("element(ns:item)", null, ns))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("attribute(xlink:href)", null, ns))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("self::document-node(element(ns:root))", null, ns))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("element(ns:item, xs:untyped)", null, ns))).isTrue();
                    assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, XPathParser.parse("schema-element(ns:item)", null, ns))).isFalse();
                    cob.return_();
                })));

        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:ns="urn:test:ns"
                                xmlns:xlink="http://www.w3.org/1999/xlink"
                                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="ns xlink xs">
                    <xsl:template match="/">
                        <out>
                            <docMatch><xsl:value-of select="exists(self::document-node(element(ns:root)))"/></docMatch>
                            <docOther><xsl:value-of select="exists(self::document-node(element(other)))"/></docOther>
                            <nsItem><xsl:value-of select="ns:root/element(ns:item)"/></nsItem>
                            <href><xsl:value-of select="ns:root/element(ns:item)/attribute(xlink:href)"/></href>
                            <bare><xsl:value-of select="string-join(ns:root/element(bare), ',')"/></bare>
                            <untyped><xsl:value-of select="ns:root/element(ns:item, xs:untyped)"/></untyped>
                            <intCount><xsl:value-of select="count(ns:root/element(ns:item, xs:integer))"/></intCount>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = """
                <ns:root xmlns:ns="urn:test:ns" xmlns:xlink="http://www.w3.org/1999/xlink">
                    <ns:item xlink:href="https://example.org">OK</ns:item>
                    <bare xmlns="urn:test:ns">WrongNs</bare>
                    <bare>NoNs</bare>
                </ns:root>
                """;
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<docMatch>true</docMatch>");
        assertThat(out).contains("<docOther>false</docOther>");
        assertThat(out).contains("<nsItem>OK</nsItem>");
        assertThat(out).contains("<href>https://example.org</href>");
        assertThat(out).contains("<bare>NoNs</bare>");
        assertThat(out).contains("<untyped>OK</untyped>");
        assertThat(out).contains("<intCount>0</intCount>");
    }

    @Test
    @DisplayName("SequenceType pre-binding preserves custom namespace prefixes in constant-pool and direct bytecode modes")
    void testCustomPrefixSequenceTypePreBinding() throws Throwable {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:my="urn:test"
                                xmlns:myxs="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="my myxs">
                    <xsl:template match="/doc">
                        <out>
                            <instMatch><xsl:value-of select="my:item[1] instance of element(my:item)"/></instMatch>
                            <instOther><xsl:value-of select="my:item[1] instance of element(other)"/></instOther>
                            <treatVal><xsl:value-of select="(my:item[1] treat as element(my:item))/@code"/></treatVal>
                            <castableOk><xsl:value-of select="my:item[1]/@num castable as myxs:integer"/></castableOk>
                            <castVal><xsl:value-of select="(my:item[1]/@num cast as myxs:integer) + 1"/></castVal>
                            <fnType><xsl:value-of select="let $f := function($n as element(my:item)) as myxs:integer { myxs:integer($n/@num) } return $f instance of function(element(my:item)) as myxs:integer"/></fnType>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc><item xmlns=\"urn:test\" code=\"a\" num=\"41\"/></doc>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<instMatch>true</instMatch>");
        assertThat(out).contains("<instOther>false</instOther>");
        assertThat(out).contains("<treatVal>a</treatVal>");
        assertThat(out).contains("<castableOk>true</castableOk>");
        assertThat(out).contains("<castVal>42</castVal>");
        assertThat(out).contains("<fnType>true</fnType>");

        // Also verify direct bytecode emission (pool == null) preserves custom namespace binding
        Map<String, String> ns = Map.of("my", "urn:test", "myxs", "http://www.w3.org/2001/XMLSchema");
        FlatNodeStore xmlStore = new XmlTreeLoader().load(new StringReader(xml));
        int docElem = xmlStore.getDocumentElement();
        Controller ctrl = new Controller();

        for (String expr : List.of(
                "my:item instance of element(my:item)",
                "(my:item treat as element(my:item))/@code",
                "my:item/@num castable as myxs:integer"
        )) {
            XPathNode ast = XPathParser.parse(expr, null, ns);
            String clsName = "TestDirectPrefix_" + Math.abs(expr.hashCode());
            ClassDesc cd = ClassDesc.of("de.lyca.dagny.compiler.codegen", clsName);
            byte[] bytes = ClassFile.of().build(cd, clb -> clb.withMethod(
                    "eval",
                    MethodTypeDesc.of(XPathBytecodeCompiler.CD_SEQUENCE,
                            XPathBytecodeCompiler.CD_CONTROLLER, XPathBytecodeCompiler.CD_NODE_STORE, ConstantDescs.CD_int),
                    java.lang.reflect.Modifier.PUBLIC | java.lang.reflect.Modifier.STATIC,
                    mb -> mb.withCode(cob -> {
                        assertThat(XPathBytecodeCompiler.tryEmitDirect(cob, ast, 0, 1, 2)).isTrue();
                        cob.areturn();
                    })));
            Class<?> cls = MethodHandles.lookup().defineClass(bytes);
            var mh = MethodHandles.lookup().findStatic(cls, "eval",
                    MethodType.methodType(Sequence.class, Controller.class, NodeStore.class, int.class));
            Sequence res = (Sequence) mh.invokeExact(ctrl, (NodeStore) xmlStore, docElem);
            assertThat(res.head().stringValue()).isIn("true", "a");
        }
    }

    @Test
    @DisplayName("Custom XML Schema prefix in cast as and castable as pre-binds to direct TypeValidator atomic methods without String fallback")
    void testCustomXsdPrefixPreBindingInCastAndCastableBytecode() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0"
                                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                                xmlns:myxsd="http://www.w3.org/2001/XMLSchema"
                                exclude-result-prefixes="myxsd">
                    <xsl:template match="/doc">
                        <out>
                            <litInt><xsl:value-of select="'42' cast as myxsd:integer"/></litInt>
                            <litPos><xsl:value-of select="'42' cast as myxsd:positiveInteger?"/></litPos>
                            <litEmpty><xsl:value-of select="() cast as myxsd:positiveInteger?"/></litEmpty>
                            <litCastable><xsl:value-of select="'abc' castable as myxsd:date"/></litCastable>
                            <dynInt><xsl:value-of select="@num cast as myxsd:integer"/></dynInt>
                            <dynPos><xsl:value-of select="@num cast as myxsd:positiveInteger?"/></dynPos>
                            <dynCastable><xsl:value-of select="@bad castable as myxsd:date"/></dynCastable>
                            <dynCastablePos><xsl:value-of select="@num castable as myxsd:positiveInteger?"/></dynCastablePos>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        String xml = "<doc num=\"42\" bad=\"abc\"/>";
        String out = runTransform(xslt, xml);
        assertThat(out).contains("<litInt>42</litInt>");
        assertThat(out).contains("<litPos>42</litPos>");
        assertThat(out).contains("<litEmpty></litEmpty>");
        assertThat(out).contains("<litCastable>false</litCastable>");
        assertThat(out).contains("<dynInt>42</dynInt>");
        assertThat(out).contains("<dynPos>42</dynPos>");
        assertThat(out).contains("<dynCastable>false</dynCastable>");
        assertThat(out).contains("<dynCastablePos>true</dynCastablePos>");

        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        byte[] bytes = new BytecodeCompiler().generateClassBytes(
                stylesheet, "de.lyca.dagny.runtime.transform.GeneratedCustomXsdCastTest");
        ClassModel cm = ClassFile.of().parse(bytes);
        Set<String> validatorCalls = new HashSet<>();
        for (MethodModel mm : cm.methods()) {
            mm.code().ifPresent(code -> code.forEach(el -> {
                if (el instanceof InvokeInstruction inv
                        && inv.owner().asInternalName().equals("de/lyca/dagny/runtime/transform/TypeValidator")) {
                    validatorCalls.add(inv.name().stringValue());
                }
            }));
        }
        assertThat(validatorCalls).contains(
                "castToAtomicType",
                "castToAtomicItemType",
                "castableAsAtomicType",
                "castableAsAtomicItemType"
        );
        assertThat(validatorCalls).doesNotContain("castAs", "castableAs");

        StaticNameResolver customResolver = new StaticNameResolver(
                new StaticContext(null, Map.of("myxsd", "http://www.w3.org/2001/XMLSchema")));
        CastExpr resolvedCast = (CastExpr) customResolver.resolve(
                XPathParser.parse(". cast as myxsd:integer"), new StaticVariableScope());
        assertThat(resolvedCast.singleType().targetType())
                .isEqualTo("Q{http://www.w3.org/2001/XMLSchema}integer");
        assertThat(resolvedCast.singleType().resolvedAtomicType()).isEqualTo(AtomicType.INTEGER);
        assertThat(resolvedCast.singleType().resolvedItemType()).isEqualTo(AtomicItemType.INTEGER);

        CastableExpr resolvedCastable = (CastableExpr) customResolver.resolve(
                XPathParser.parse(". castable as myxsd:date"), new StaticVariableScope());
        assertThat(resolvedCastable.singleType().resolvedAtomicType()).isEqualTo(AtomicType.DATE);
        assertThat(resolvedCastable.singleType().resolvedItemType()).isEqualTo(AtomicItemType.DATE);

        StaticNameResolver shadowedResolver = new StaticNameResolver(
                new StaticContext(null, Map.of("xs", "urn:other")));
        CastExpr shadowedCast = (CastExpr) shadowedResolver.resolve(
                XPathParser.parse(". cast as xs:integer"), new StaticVariableScope());
        assertThat(shadowedCast.singleType().targetType()).isEqualTo("Q{urn:other}integer");
        assertThat(shadowedCast.singleType().resolvedAtomicType()).isNull();
        assertThat(shadowedCast.singleType().resolvedItemType()).isNull();
    }
}

package de.lyca.dagny.compiler.xpath;

import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class XPathParserTest {

    @Test
    void testParseSimplePath() {
        XPathNode ast = XPathParser.parse("/book/title");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        assertThat(path.isAbsolute()).isTrue();
        assertThat(path.steps()).hasSize(2);

        StepExpr step1 = path.steps().get(0);
        assertThat(step1.axis()).isEqualTo(Axis.CHILD);
        assertThat(step1.nodeTest()).isEqualTo(new NameTest(null, "book"));

        StepExpr step2 = path.steps().get(1);
        assertThat(step2.axis()).isEqualTo(Axis.CHILD);
        assertThat(step2.nodeTest()).isEqualTo(new NameTest(null, "title"));
    }

    @Test
    void testParseAbbreviatedAttributeAndParent() {
        XPathNode ast = XPathParser.parse("book/@id/..");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        assertThat(path.isAbsolute()).isFalse();
        assertThat(path.steps()).hasSize(3);

        StepExpr step1 = path.steps().get(0);
        assertThat(step1.axis()).isEqualTo(Axis.CHILD);
        assertThat(step1.nodeTest()).isEqualTo(new NameTest(null, "book"));

        StepExpr step2 = path.steps().get(1);
        assertThat(step2.axis()).isEqualTo(Axis.ATTRIBUTE);
        assertThat(step2.nodeTest()).isEqualTo(new NameTest(null, "id"));

        StepExpr step3 = path.steps().get(2);
        assertThat(step3.axis()).isEqualTo(Axis.PARENT);
        assertThat(step3.nodeTest()).isInstanceOf(KindTest.class);
    }

    @Test
    void testParsePredicates() {
        XPathNode ast = XPathParser.parse("book[@inStock eq \"true\"][1]");

        assertThat(ast).isInstanceOf(PathExpr.class);
        PathExpr path = (PathExpr) ast;
        StepExpr step = path.steps().get(0);
        assertThat(step.predicates()).hasSize(2);

        XPathNode pred1 = step.predicates().get(0);
        assertThat(pred1).isInstanceOf(BinaryExpr.class);
        BinaryExpr comp = (BinaryExpr) pred1;
        assertThat(comp.op()).isEqualTo(BinaryOp.EQ_V);

        XPathNode pred2 = step.predicates().get(1);
        assertThat(pred2).isInstanceOf(LiteralExpr.class);
        LiteralExpr lit = (LiteralExpr) pred2;
        assertThat(lit.value()).isEqualTo(IntegerValue.of(1));
    }

    @Test
    void testParseIfExpression() {
        XPathNode ast = XPathParser.parse("if ($flag) then \"active\" else \"inactive\"");

        assertThat(ast).isInstanceOf(IfExpr.class);
        IfExpr ifExpr = (IfExpr) ast;

        assertThat(ifExpr.condition()).isInstanceOf(VariableRefExpr.class);
        assertThat(((VariableRefExpr) ifExpr.condition()).name()).isEqualTo("flag");

        assertThat(ifExpr.thenExpr()).isEqualTo(new LiteralExpr(StringValue.of("active")));
        assertThat(ifExpr.elseExpr()).isEqualTo(new LiteralExpr(StringValue.of("inactive")));
    }

    @Test
    void testParseFunctionCall() {
        XPathNode ast = XPathParser.parse("fn:concat(\"A\", \"B\")");

        assertThat(ast).isInstanceOf(FunctionCallExpr.class);
        FunctionCallExpr call = (FunctionCallExpr) ast;
        assertThat(call.prefix()).isEqualTo("fn");
        assertThat(call.localName()).isEqualTo("concat");
        assertThat(call.arguments()).hasSize(2);
    }

    @Test
    void testParseXPath31ArrowOperator() {
        XPathNode ast = XPathParser.parse("$title => fn:normalize-space() => fn:upper-case()");

        assertThat(ast).isInstanceOf(ArrowExpr.class);
        ArrowExpr arrow2 = (ArrowExpr) ast;
        assertThat(arrow2.functionCall().localName()).isEqualTo("upper-case");

        assertThat(arrow2.target()).isInstanceOf(ArrowExpr.class);
        ArrowExpr arrow1 = (ArrowExpr) arrow2.target();
        assertThat(arrow1.functionCall().localName()).isEqualTo("normalize-space");
        assertThat(arrow1.target()).isInstanceOf(VariableRefExpr.class);
    }

    @Test
    void testParseXPath31MapAndArrayConstructor() {
        XPathNode ast = XPathParser.parse("map { \"name\": [1, 2] }");

        assertThat(ast).isInstanceOf(MapConstructorExpr.class);
        MapConstructorExpr map = (MapConstructorExpr) ast;
        assertThat(map.entries()).hasSize(1);

        MapEntry entry = map.entries().get(0);
        assertThat(entry.key()).isEqualTo(new LiteralExpr(StringValue.of("name")));
        assertThat(entry.value()).isInstanceOf(ArrayConstructorExpr.class);

        ArrayConstructorExpr array = (ArrayConstructorExpr) entry.value();
        assertThat(array.items()).hasSize(2);
    }
}

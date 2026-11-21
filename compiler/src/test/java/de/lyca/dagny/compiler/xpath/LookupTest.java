package de.lyca.dagny.compiler.xpath;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.lyca.dagny.compiler.codegen.BytecodeCompiler;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.transform.CompiledStylesheet;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.Map;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import org.junit.jupiter.api.Test;

public class LookupTest {

    private String runTransform(Stylesheet stylesheet, String xml) throws Exception {
        FlatNodeStore store = new XmlTreeLoader().load(new StringReader(xml));
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer, stylesheet.effectiveOutputProperties());

        BytecodeCompiler compiler = new BytecodeCompiler();
        CompiledStylesheet compiled = compiler.compile(stylesheet);
        compiled.transform(store, serializer);
        return writer.toString();
    }

    @Test
    void testChainedMapLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="nested" select="map { 'a': map { 'b': map { 'c': 'deep-value' } } }"/>
                        <out>
                            <res><xsl:value-of select="$nested?a?b?c"/></res>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<res>deep-value</res>");
    }

    @Test
    void testChainedMapAndArrayLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="data" select="map {
                            'users': [
                                map { 'name': 'Alice', 'role': 'admin' },
                                map { 'name': 'Bob', 'role': 'user' }
                            ]
                        }"/>
                        <out>
                            <first><xsl:value-of select="$data?users?1?name"/></first>
                            <second><xsl:value-of select="$data?users?2?role"/></second>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<first>Alice</first>");
        assertThat(outCompiled).contains("<second>user</second>");
    }

    @Test
    void testWildcardArrayAndChainedLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="list" select="[
                            map { 'id': 101, 'name': 'Item1' },
                            map { 'id': 102, 'name': 'Item2' }
                        ]"/>
                        <out>
                            <names><xsl:value-of select="$list?*?name" separator=", "/></names>
                            <ids><xsl:value-of select="$list?*?id" separator="; "/></ids>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<names>Item1, Item2</names>");
        assertThat(outCompiled).contains("<ids>101; 102</ids>");
    }


    @Test
    void testUnaryLookupInPredicates() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="employees" select="[
                            map { 'name': 'Alice', 'dept': 'IT', 'salary': 60000 },
                            map { 'name': 'Bob', 'dept': 'HR', 'salary': 45000 },
                            map { 'name': 'Charlie', 'dept': 'IT', 'salary': 75000 }
                        ]"/>
                        <out>
                            <it-folks>
                                <xsl:for-each select="($employees?*)[?dept = 'IT']">
                                    <name><xsl:value-of select="?name"/></name>
                                    <salary><xsl:value-of select="?salary"/></salary>
                                </xsl:for-each>
                            </it-folks>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<name>Alice</name><salary>60000</salary>");
        assertThat(outCompiled).contains("<name>Charlie</name><salary>75000</salary>");
        assertThat(outCompiled).doesNotContain("Bob");
    }

    @Test
    void testParenthesizedKeySpecifiers() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m" select="map { 'x': 10, 'y': 20, 'z': 30 }"/>
                        <xsl:variable name="arr" select="['first', 'second', 'third']"/>
                        <out>
                            <map-keys><xsl:value-of select="$m?(('x', 'z'))" separator="-"/></map-keys>
                            <arr-indices><xsl:value-of select="$arr?((1, 3))" separator="-"/></arr-indices>
                            <empty-key><xsl:value-of select="$m?()"/></empty-key>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<map-keys>10-30</map-keys>");
        assertThat(outCompiled).contains("<arr-indices>first-third</arr-indices>");
        assertThat(outCompiled).contains("<empty-key></empty-key>");
    }

    @Test
    void testLookupTargetTypeMismatchThrowsXPTY0004() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="'not-a-map'?key"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> {
            Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
            runCompiled(ss);
        }).satisfies(e -> {
            Throwable cause = findCauseWithErrorCode(e, "XPTY0004");
            assertThat(cause).as("Expected XPTY0004 error").isNotNull();
        });
    }

    @Test
    void testArrayLookupKeyTypeMismatchThrowsXPTY0004() {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="[1, 2, 3]?('string-key')"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """;

        assertThatThrownBy(() -> {
            Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
            runCompiled(ss);
        }).satisfies(e -> {
            Throwable cause = findCauseWithErrorCode(e, "XPTY0004");
            assertThat(cause).as("Expected XPTY0004 error").isNotNull();
        });
    }

    @Test
    void testAbsentContextUnaryLookupThrowsXPDY0002() {
        assertThatThrownBy(() -> {
            var ast = XPathParser.parse("?name");
            XPathEvaluator.eval(ast, null, -1, Map.of());
        }).satisfies(e -> {
            Throwable cause = findCauseWithErrorCode(e, "XPDY0002");
            assertThat(cause).as("Expected XPDY0002 error").isNotNull();
        });

        assertThatThrownBy(() -> {
            var ast = XPathParser.parse("?*");
            XPathEvaluator.eval(ast, null, -1, Map.of());
        }).satisfies(e -> {
            Throwable cause = findCauseWithErrorCode(e, "XPDY0002");
            assertThat(cause).as("Expected XPDY0002 error").isNotNull();
        });
    }

    @Test
    void testKeywordKeySpecifierAndSequenceLookup() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="m1" select="map { 'or': 'yes', 'and': 'both' }"/>
                        <xsl:variable name="m2" select="map { 'or': 'second' }"/>
                        <out>
                            <kw><xsl:value-of select="$m1?or || '-' || $m1?and"/></kw>
                            <seq><xsl:value-of select="($m1, $m2)?or" separator=","/></seq>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root/>");
        assertThat(outCompiled).contains("<kw>yes-both</kw>");
        assertThat(outCompiled).contains("<seq>yes,second</seq>");
    }

    @Test
    void testLookupKeyAtomizationAndErrorCodes() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <xsl:variable name="arr" select="['a', 'b', 'c']"/>
                        <xsl:variable name="m" select="map { 'k': 'val' }"/>
                        <out>
                            <arr-key><xsl:value-of select="$arr?([1, 3])" separator=","/></arr-key>
                            <node-idx><xsl:value-of select="$arr?(root/idx)"/></node-idx>
                            <node-key><xsl:value-of select="$m?(root/key)"/></node-key>
                        </out>
                    </xsl:template>
                </xsl:stylesheet>
                """;
        Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
        String outCompiled = runTransform(ss, "<root><idx>2</idx><key>k</key></root>");
        assertThat(outCompiled).contains("<arr-key>a,c</arr-key>");
        assertThat(outCompiled).contains("<node-idx>b</node-idx>");
        assertThat(outCompiled).contains("<node-key>val</node-key>");

        assertError("map {'a': 1}?(map {'b': 2})", "FOTY0013");
        assertError("[1, 2]?0", "FOAY0001");
        assertError("[1, 2]?9999999999999", "FOAY0001");
        assertError("'not-a-map'?()", "XPTY0004");
    }

    private void assertError(String expr, String expectedCode) {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/">
                        <out><xsl:value-of select="%s"/></out>
                    </xsl:template>
                </xsl:stylesheet>
                """.formatted(expr);
        assertThatThrownBy(() -> {
            Stylesheet ss = new XsltLoader().load(new StringReader(xslt));
            runCompiled(ss);
        }).satisfies(e -> {
            Throwable cause = findCauseWithErrorCode(e, expectedCode);
            assertThat(cause).as("Expected " + expectedCode + " error for " + expr).isNotNull();
        });
    }

    private void runCompiled(Stylesheet ss) throws Exception {
        runTransform(ss, "<root/>");
    }

    private static Throwable findCauseWithErrorCode(Throwable t, String code) {
        Throwable curr = t;
        while (curr != null) {
            if (curr instanceof XsltException xe && code.equals(xe.errorCode())) {
                return curr;
            }
            if (curr instanceof XsltDynamicError de && code.equals(de.errorCode())) {
                return curr;
            }
            if (curr.getMessage() != null && curr.getMessage().contains(code)) {
                return curr;
            }
            curr = curr.getCause();
        }
        return null;
    }
}

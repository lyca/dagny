// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.harness.w3c;

import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class W3cAssertionsCoverageTest {

    @Test
    void allOfAnyOfAndNotAssertionsCoverAllOverloads() {
        ResultAssertion xml = new XmlAssertion("<ok/>");
        ResultAssertion regex = new SerializationMatchesAssertion("ok");
        ResultAssertion msg = new AssertMessageAssertion(new StringValueAssertion("warn"));
        ResultAssertion count = new AssertCountAssertion(1);
        ResultAssertion err = new ErrorAssertion("XTDE0010");
        Sequence one = Sequence.of(IntegerValue.of(7));

        AllOfAssertion allOf = new AllOfAssertion(List.of(xml, regex, msg, count));
        assertThat(allOf.requiresXml()).isTrue();
        assertThat(allOf.expectedDescription()).isEqualTo("AllOf(4 assertions)");
        assertThat(allOf.matchesSuccess("<ok/>")).isFalse();
        assertThat(allOf.matchesSuccess("<ok/>", Map.of())).isFalse();
        assertThat(allOf.matchesSuccess("<ok/>", Map.of(), List.of("warn"))).isFalse();
        assertThat(allOf.matchesSuccess("<ok/>", one, Map.of(), List.of("warn"))).isTrue();
        assertThat(allOf.matchesSuccess("<no/>", one, Map.of(), List.of("warn"))).isFalse();
        assertThat(new AllOfAssertion(List.of(xml, regex)).matchesSuccess("<ok/>")).isTrue();
        assertThat(new AllOfAssertion(List.of(xml, regex)).matchesSuccess("<ok/>", Map.of())).isTrue();
        assertThat(new AllOfAssertion(List.of(xml, regex)).matchesSuccess("<ok/>", Map.of(), List.of())).isTrue();
        assertThat(new AllOfAssertion(List.of(err, new ErrorAssertion("*"))).matchesError("XTDE0010", null)).isTrue();
        assertThat(new AllOfAssertion(List.of(err, new ErrorAssertion("XTSE0020"))).matchesError("XTDE0010", null)).isFalse();
        assertThat(new AllOfAssertion(List.of(err)).matchesError("XTDE0010", null, List.of("m"))).isTrue();
        assertThat(new AllOfAssertion(List.of(regex)).requiresXml()).isFalse();

        AnyOfAssertion anyOf = new AnyOfAssertion(List.of(xml, msg, count, err));
        assertThat(anyOf.requiresXml()).isTrue();
        assertThat(anyOf.expectedDescription()).isEqualTo("AnyOf(4 options)");
        assertThat(anyOf.matchesSuccess("<no/>")).isFalse();
        assertThat(anyOf.matchesSuccess("<ok/>", Map.of())).isTrue();
        assertThat(anyOf.matchesSuccess("<no/>", Map.of(), List.of("warn"))).isTrue();
        assertThat(anyOf.matchesSuccess("<no/>", Map.of(), List.of("other"))).isFalse();
        assertThat(anyOf.matchesSuccess("<no/>", one, Map.of(), List.of())).isTrue();
        assertThat(anyOf.matchesSuccess("<no/>", Sequence.empty(), Map.of(), List.of())).isFalse();
        assertThat(anyOf.matchesError("XTDE0010", null, List.of())).isTrue();
        assertThat(anyOf.matchesError("FOER0000", null, List.of())).isFalse();
        assertThat(new AnyOfAssertion(List.of(regex)).requiresXml()).isFalse();

        NotAssertion notXml = new NotAssertion(xml);
        assertThat(notXml.expectedDescription()).startsWith("not(XML match:");
        assertThat(new NotAssertion(null).expectedDescription()).isEqualTo("not(null)");
        assertThat(notXml.matchesSuccess("<ok/>")).isFalse();
        assertThat(notXml.matchesSuccess("<other/>")).isTrue();
        assertThat(notXml.matchesSuccess("<other/>", Map.of())).isTrue();
        assertThat(notXml.matchesSuccess("<other/>", Map.of(), List.of())).isTrue();
        assertThat(notXml.matchesSuccess("<other/>", one, Map.of(), List.of())).isTrue();
        assertThat(notXml.matchesError("XTDE0010", null)).isTrue();
        assertThat(new NotAssertion(err).matchesError("XTDE0010", null, List.of())).isFalse();
    }

    @Test
    void assertEqDeepEqCountAndTypeAssertions() {
        AssertEqAssertion eqStr = new AssertEqAssertion("'42'");
        assertThat(eqStr.expectedDescription()).isEqualTo("AssertEq: '42'");
        assertThat(eqStr.matchesError("XTDE0010", null)).isFalse();
        assertThat(eqStr.matchesSuccess(null)).isFalse();
        assertThat(eqStr.matchesSuccess("<v>42</v>")).isTrue();
        assertThat(eqStr.matchesSuccess("<v>99</v>")).isFalse();
        assertThat(eqStr.matchesSuccess("<?xml version=\"1.0\"?>42")).isTrue();
        AssertEqAssertion eqNum = new AssertEqAssertion("42");
        assertThat(eqNum.matchesSuccess("", Sequence.of(IntegerValue.of(42)), Map.of(), List.of())).isTrue();
        assertThat(eqNum.matchesSuccess("", Sequence.of(IntegerValue.of(7)), Map.of(), List.of())).isFalse();
        // Sequence of >1 items fails `eq` and succeeds via `deep-equal` fallback
        AssertEqAssertion eqSeq = new AssertEqAssertion("(1, 2)");
        Sequence oneTwo = Sequence.of(IntegerValue.of(1), IntegerValue.of(2));
        assertThat(eqSeq.matchesSuccess("", oneTwo, Map.of(), List.of())).isTrue();
        assertThat(new AssertEqAssertion("???invalid").matchesSuccess("<v>1</v>")).isFalse();

        AssertDeepEqAssertion deepEq = new AssertDeepEqAssertion("(1, 2)");
        assertThat(deepEq.expectedDescription()).isEqualTo("AssertDeepEq: (1, 2)");
        assertThat(deepEq.matchesSuccess("1 2")).isFalse();
        assertThat(deepEq.matchesError("XTDE0010", null)).isFalse();
        assertThat(deepEq.matchesSuccess("", oneTwo, Map.of(), List.of())).isTrue();
        assertThat(deepEq.matchesSuccess("", Sequence.of(IntegerValue.of(1)), Map.of(), List.of())).isFalse();
        assertThat(new AssertDeepEqAssertion("1,2").matchesSuccess("1   2", null, Map.of(), List.of())).isTrue();
        assertThat(new AssertDeepEqAssertion("1,2").matchesSuccess("1 3", null, Map.of(), List.of())).isFalse();
        assertThat(new AssertDeepEqAssertion("???").matchesSuccess("???", oneTwo, Map.of(), List.of())).isTrue();
        assertThat(deepEq.matchesSuccess(null, null, Map.of(), List.of())).isFalse();

        AssertCountAssertion count2 = new AssertCountAssertion(2);
        assertThat(count2.expectedDescription()).isEqualTo("AssertCount: 2");
        assertThat(count2.matchesSuccess("anything")).isFalse();
        assertThat(count2.matchesError("ERR", null)).isFalse();
        assertThat(count2.matchesSuccess("", null, Map.of(), List.of())).isFalse();
        assertThat(count2.matchesSuccess("", oneTwo, Map.of(), List.of())).isTrue();
        assertThat(count2.matchesSuccess("", Sequence.empty(), Map.of(), List.of())).isFalse();

        AssertTypeAssertion intType = new AssertTypeAssertion("xs:integer");
        assertThat(intType.expectedDescription()).isEqualTo("AssertType: xs:integer");
        assertThat(intType.matchesSuccess("42")).isFalse();
        assertThat(intType.matchesError("ERR", null)).isFalse();
        assertThat(intType.matchesSuccess("", Sequence.of(IntegerValue.of(5)), Map.of(), List.of())).isTrue();
        assertThat(intType.matchesSuccess("", Sequence.of(StringValue.of("x")), Map.of(), List.of())).isFalse();
        assertThat(new AssertTypeAssertion("document-node()").matchesSuccess("<a/>", null, Map.of(), List.of())).isTrue();
        assertThat(intType.matchesSuccess(null, null, Map.of(), List.of())).isFalse();
        assertThat(new AssertTypeAssertion("not-a-valid-type(((").matchesSuccess("<a/>", null, Map.of(), List.of())).isFalse();
    }

    @Test
    void stringValueSerializationMatchesAndErrorAssertions() {
        StringValueAssertion exact = new StringValueAssertion("hello\nworld");
        assertThat(exact.matchesSuccess(null)).isFalse();
        assertThat(exact.matchesError("ERR", null)).isFalse();
        assertThat(exact.matchesSuccess("hello\r\nworld")).isTrue();
        assertThat(exact.matchesSuccess("<?xml version=\"1.0\"?>hello\nworld")).isTrue();
        assertThat(exact.matchesSuccess("hello   world")).isFalse();
        assertThat(exact.expectedDescription()).isEqualTo("String: \"hello\nworld\"");
        assertThat(new StringValueAssertion("a".repeat(50)).expectedDescription()).endsWith("...\"");

        StringValueAssertion norm = new StringValueAssertion("hello world", true);
        assertThat(norm.matchesSuccess("  hello   \n  world  ")).isTrue();
        assertThat(norm.matchesSuccess("<out>  hello \n  world </out>")).isTrue();
        assertThat(norm.matchesSuccess("<broken")).isFalse();
        assertThat(norm.matchesSuccess("wrong", Sequence.of(StringValue.of("  hello  world ")), Map.of(), List.of())).isTrue();
        assertThat(exact.matchesSuccess("wrong", Sequence.of(StringValue.of("hello\nworld")), Map.of(), List.of())).isTrue();
        assertThat(exact.matchesSuccess("wrong", Sequence.empty(), Map.of(), List.of())).isFalse();
        assertThat(exact.matchesSuccess("wrong", null, Map.of(), List.of())).isFalse();

        StringValueAssertion xmlSer = new StringValueAssertion("<empty a=\"1\"/>", false, true);
        assertThat(xmlSer.matchesSuccess("<empty a=\"1\"></empty>")).isTrue();

        SerializationMatchesAssertion flagsAll = new SerializationMatchesAssertion("^hello\\s+world # comment\n$", "smix");
        assertThat(flagsAll.expectedDescription()).startsWith("MatchesRegex:");
        assertThat(flagsAll.matchesSuccess(null)).isFalse();
        assertThat(flagsAll.matchesError("ERR", null)).isFalse();
        assertThat(flagsAll.matchesSuccess("first\nHELLO   WORLD\nlast")).isTrue();
        assertThat(new SerializationMatchesAssertion("<tag/>").matchesSuccess("<tag></tag>")).isTrue();
        assertThat(new SerializationMatchesAssertion("^nomatch$").matchesSuccess("abc")).isFalse();

        assertThat(new ErrorAssertion(null).matchesError("ANY", null)).isTrue();
        assertThat(new ErrorAssertion("err:XTSE0010").matchesError("err:XTSE0010", null)).isTrue();
        assertThat(new ErrorAssertion("XTDE3245").matchesError("FOJS0004", null)).isTrue();
        assertThat(new ErrorAssertion("XTDE3365").matchesError("XQDY0137", null)).isTrue();
        assertThat(new ErrorAssertion("FOER0001").matchesError(null, new StaticError(null, "no code"))).isFalse();
        assertThat(new ErrorAssertion("FOER0001").matchesError(null, new RuntimeException("outer", new IllegalStateException("FOER0001")))).isTrue();
        assertThat(new ErrorAssertion("FOER0001").expectedDescription()).isEqualTo("Error code: FOER0001");
    }

    @Test
    void assertMessageAndResultDocumentAssertions() {
        AssertMessageAssertion msgXml = new AssertMessageAssertion(new StringValueAssertion("line1\nline2"));
        assertThat(msgXml.expectedDescription()).startsWith("Message: String:");
        assertThat(msgXml.matchesSuccess("line1")).isFalse();
        assertThat(msgXml.matchesSuccess("line1", Map.of())).isFalse();
        assertThat(msgXml.matchesSuccess("", Map.of(), List.of())).isFalse();
        assertThat(msgXml.matchesSuccess("", Map.of(), null)).isFalse();
        assertThat(msgXml.matchesSuccess("", Map.of(), List.of("line1", "line2"))).isTrue();
        assertThat(msgXml.matchesSuccess("", Map.of(), List.of("other"))).isFalse();
        assertThat(msgXml.matchesSuccess("", Sequence.empty(), Map.of(), List.of("line1", "line2"))).isTrue();
        assertThat(msgXml.matchesSuccess("", Sequence.empty(), Map.of(), List.of("other"))).isFalse();

        AssertMessageAssertion singleMsg = new AssertMessageAssertion(new StringValueAssertion("boom"));
        assertThat(singleMsg.matchesSuccess("", Map.of(), List.of("ok", "boom"))).isTrue();
        assertThat(singleMsg.matchesSuccess("", Sequence.empty(), Map.of(), List.of("ok", "boom"))).isTrue();
        assertThat(singleMsg.matchesError("XTMM9000", null)).isFalse();
        assertThat(singleMsg.matchesError("XTMM9000", null, List.of("boom"))).isTrue();
        assertThat(singleMsg.matchesError("XTMM9000", null, List.of("a", "b"))).isFalse();
        assertThat(msgXml.matchesError("XTMM9000", null, List.of("line1", "line2"))).isTrue();
        assertThat(new AssertMessageAssertion(new ErrorAssertion("XTMM9000")).matchesError("XTMM9000", null)).isTrue();
        assertThat(new AssertMessageAssertion(new ErrorAssertion("XTMM9000")).matchesError("XTMM9000", null, List.of())).isTrue();

        AssertMessageAssertion anyMsg = new AssertMessageAssertion(null);
        assertThat(anyMsg.expectedDescription()).isEqualTo("Message: any");
        assertThat(anyMsg.matchesSuccess("", Map.of(), List.of())).isTrue();
        assertThat(anyMsg.matchesSuccess("", Sequence.empty(), Map.of(), List.of())).isTrue();
        assertThat(anyMsg.matchesError("ERR", null)).isFalse();
        assertThat(anyMsg.matchesError("ERR", null, List.of())).isTrue();

        ResultDocumentAssertion resDoc = new ResultDocumentAssertion("out/sub.xml", new XmlAssertion("<sub/>"));
        assertThat(resDoc.expectedDescription()).startsWith("ResultDocument[out/sub.xml]:");
        assertThat(new ResultDocumentAssertion("a.xml", null).expectedDescription()).isEqualTo("ResultDocument[a.xml]: any");
        assertThat(resDoc.matchesSuccess("<sub/>")).isFalse();
        assertThat(resDoc.matchesSuccess("", null)).isFalse();
        assertThat(resDoc.matchesSuccess("", Map.of())).isFalse();
        assertThat(resDoc.matchesSuccess("", Map.of("other.xml", "<sub/>"))).isFalse();
        assertThat(resDoc.matchesSuccess("", Map.of("out/sub.xml", "<sub/>"))).isTrue();
        assertThat(resDoc.matchesSuccess("", Map.of("/tmp/dir/out/sub.xml", "<sub/>"))).isTrue();
        assertThat(resDoc.matchesSuccess("", Map.of("sub.xml", "<sub/>"))).isTrue();
        assertThat(resDoc.matchesSuccess("", Map.of("file:///tmp/out/sub.xml", "<sub/>"))).isTrue();
        assertThat(resDoc.matchesSuccess("", Map.of("file:///tmp/out/sub.xml", "<sub/>"), List.of())).isTrue();
        assertThat(resDoc.matchesSuccess("", Sequence.empty(), Map.of("file:///tmp/out/sub.xml", "<sub/>"), List.of())).isTrue();
        assertThat(resDoc.matchesSuccess("", Map.of(), List.of())).isFalse();
        assertThat(resDoc.matchesSuccess("", Sequence.empty(), Map.of(), List.of())).isFalse();
        assertThat(resDoc.matchesSuccess("", Map.of("miss.xml", "<sub/>"), List.of())).isFalse();
        assertThat(resDoc.matchesSuccess("", Sequence.empty(), Map.of("miss.xml", "<sub/>"), List.of())).isFalse();
        assertThat(new ResultDocumentAssertion("x.xml", null).matchesSuccess("", Map.of("x.xml", "<a/>"))).isFalse();
        assertThat(new ResultDocumentAssertion("x.xml", new ErrorAssertion("XTDE1490")).matchesError("XTDE1490", null)).isTrue();
        assertThat(new ResultDocumentAssertion("x.xml", new ErrorAssertion("XTDE1490")).matchesError("XTDE1490", null, List.of())).isTrue();
    }

    @Test
    void xpathAssertAndXmlAssertionEdgeCases() {
        XPathAssertAssertion reqXml = new XPathAssertAssertion("/root/item = 'ok'");
        assertThat(reqXml.requiresXml()).isTrue();
        assertThat(reqXml.matchesSuccess(null)).isFalse();
        assertThat(reqXml.matchesError("ERR", null)).isFalse();
        assertThat(reqXml.expectedDescription()).isEqualTo("XPathAssert: /root/item = 'ok'");
        assertThat(reqXml.matchesSuccess("<root><item>ok</item></root>")).isTrue();
        assertThat(new XPathAssertAssertion("$result/root/item = 'ok'").matchesSuccess("<root><item>ok</item></root>")).isTrue();

        XPathAssertAssertion rawAssert = new XPathAssertAssertion("$result = 10");
        assertThat(rawAssert.requiresXml()).isFalse();
        assertThat(rawAssert.matchesSuccess("", Sequence.of(IntegerValue.of(10)), Map.of(), List.of())).isTrue();
        assertThat(new XPathAssertAssertion("$res = 10").matchesSuccess("", Sequence.of(IntegerValue.of(10)), Map.of(), List.of())).isTrue();
        assertThat(rawAssert.matchesSuccess("no", Sequence.of(IntegerValue.of(99)), Map.of(), List.of())).isFalse();

        XPathAssertAssertion everyAssert = new XPathAssertAssertion("every $x in /root/n satisfies number($x) > 0");
        assertThat(everyAssert.matchesSuccess("<root><n>1</n><n>2</n></root>")).isTrue();
        assertThat(everyAssert.matchesSuccess("<root><n>1</n><n>-1</n></root>")).isFalse();
        assertThat(everyAssert.matchesSuccess("<root/>")).isFalse();

        // Non-XML text fallback and wrapped fragment fallback
        assertThat(new XPathAssertAssertion("normalize-space(.) = 'plain text'").matchesSuccess("<?xml version=\"1.0\"?> plain text ")).isTrue();
        assertThat(new XPathAssertAssertion("count(a) = 2").matchesSuccess("<a/><a/>")).isTrue();
        assertThat(new XPathAssertAssertion("/a").matchesSuccess("<a/><b/>")).isTrue();
        assertThat(new XPathAssertAssertion("raw fallback text").matchesSuccess("prefix raw fallback text suffix")).isTrue();

        // XmlAssertion structural comparison & fragment fallback
        XmlAssertion xml = new XmlAssertion("<root xmlns:p=\"urn:ns\" p:a=\"1\" b=\"2\"><!-- c --><child>hi</child></root>");
        assertThat(xml.requiresXml()).isTrue();
        assertThat(xml.expectedDescription()).endsWith("...");
        assertThat(new XmlAssertion(null).matchesSuccess(null)).isTrue();
        assertThat(new XmlAssertion("<a/>").matchesSuccess(null)).isFalse();
        assertThat(xml.matchesSuccess("<root xmlns:q=\"urn:ns\" b=\"2\" q:a=\"1\"><child> hi </child></root>")).isTrue();
        assertThat(new XmlAssertion("<c><![CDATA[hi]]></c>").matchesSuccess("<c><![CDATA[  hi  ]]></c>")).isTrue();
        assertThat(xml.matchesSuccess("<root xmlns:q=\"urn:ns\" b=\"2\" q:a=\"9\"><child>hi</child></root>")).isFalse();
        assertThat(xml.matchesSuccess("<root xmlns:q=\"urn:ns\" b=\"2\"><child>hi</child></root>")).isFalse();
        assertThat(xml.matchesSuccess("<other xmlns:q=\"urn:ns\" b=\"2\" q:a=\"1\"><child>hi</child></other>")).isFalse();
        assertThat(new XmlAssertion("<a xmlns=\"urn:1\"/>").matchesSuccess("<a xmlns=\"urn:2\"/>")).isFalse();
        assertThat(new XmlAssertion("<r><a/><b/></r>").matchesSuccess("<r><a/></r>")).isFalse();
        assertThat(new XmlAssertion("<r><a>1</a></r>").matchesSuccess("<r>text</r>")).isFalse();
        // Fragment fallback (multi-root & XML declaration)
        assertThat(new XmlAssertion("<a x=\"1\" y=\"2\"/><b/>").matchesSuccess("<?xml version=\"1.0\"?><a y=\"2\" x=\"1\"/><b/>")).isTrue();
        assertThat(new XmlAssertion("<a>1</a><b>2</b>").matchesSuccess("<?xml version=\"1.0\"?><a>1</a><b>2</b>")).isTrue();
        assertThat(new XmlAssertion("<a>1</a><b>2</b>").matchesSuccess("<a>1</a><b>3</b>")).isFalse();
        assertThat(new XmlAssertion("<a/>").matchesSuccess("<<<not xml")).isFalse();
    }

    @Test
    void catalogLoaderParsesAllAssertionVariantsAndMetadata(@TempDir Path tempDir) throws Exception {
        Path expectedXml = tempDir.resolve("expected.xml");
        Files.writeString(expectedXml, "\uFEFF<out>from-file</out>", StandardCharsets.UTF_8);
        Path expectedSer = tempDir.resolve("expected.txt");
        Files.writeString(expectedSer, "serialized-text", StandardCharsets.UTF_8);

        Path catalogFile = tempDir.resolve("test-set.xml");
        Files.writeString(catalogFile, """
                <test-set xmlns="http://www.w3.org/2012/10/xslt-test-catalog"
                          xmlns:f="urn:func" xmlns:m="urn:mode" xmlns:t="urn:tmpl" name="all-assertions">
                    <dependencies>
                        <spec value="XSLT30+"/>
                        <feature value="streaming-fallback"/>
                    </dependencies>
                    <test-case name="skipped-xslt10">
                        <dependencies><spec value="XSLT10"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="skipped-schema">
                        <dependencies><feature value="schema_aware"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="skipped-pvr">
                        <dependencies><package_version_resolution value="lowest_version"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="skipped-ycv">
                        <dependencies><year_component_values satisfied="false"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="skipped-idf">
                        <dependencies><ignore_doc_failure satisfied="true"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="skipped-html">
                        <dependencies><default_html_version value="5.0"/></dependencies>
                        <test><stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet></test>
                        <result><assert-xml><a/></assert-xml></result>
                    </test-case>
                    <test-case name="full-case">
                        <description>Exercises all assertions and invocation metadata</description>
                        <dependencies>
                            <feature value="dynamic_evaluation" satisfied="false"/>
                            <feature value="streaming" satisfied="false"/>
                            <feature value="backwards_compatibility" satisfied="false"/>
                            <feature value="streaming-fallback" satisfied="false"/>
                            <default_language_for_numbering value="en"/>
                            <enable_assertions satisfied="false"/>
                        </dependencies>
                        <test>
                            <stylesheet><![CDATA[<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"/>]]></stylesheet>
                            <initial-template name="t:main"><param name="p1" select="'v1'" tunnel="yes"/></initial-template>
                            <initial-mode name="m:mode1" select="/root"><param name="mp" select="1"/></initial-mode>
                            <initial-function name="f:fn"><param select="2" as="xs:integer"/></initial-function>
                            <param name="sp" select="'s'" static="yes"/>
                            <param name="dp" select="'d'"/>
                            <output tree="no" file="out.xml"/>
                        </test>
                        <result>
                            <any-of>
                                <all-of>
                                    <assert-xml file="expected.xml" encoding="UTF-8"/>
                                    <assert-string-value normalize-space="false">from-file</assert-string-value>
                                    <assert-serialization file="expected.txt" method="text"/>
                                    <assert-serialization method="xml">&lt;a/&gt;</assert-serialization>
                                    <serialization-matches flags="i">from-file</serialization-matches>
                                    <not><error code="XTSE0010"/></not>
                                    <assert-result-document uri="sec.xml"><assert-xml>&lt;s/&gt;</assert-xml></assert-result-document>
                                    <assert-message><assert-string-value>hi</assert-string-value></assert-message>
                                    <assert-eq>42</assert-eq>
                                    <assert-type>xs:integer</assert-type>
                                    <assert-count>1</assert-count>
                                    <assert-deep-eq>(42)</assert-deep-eq>
                                </all-of>
                                <assert-error code="XTDE0010"/>
                            </any-of>
                        </result>
                    </test-case>
                </test-set>
                """, StandardCharsets.UTF_8);

        List<W3cTestCase> cases = new W3cCatalogLoader().load(catalogFile.toFile());
        assertThat(cases).hasSize(1);
        W3cTestCase tc = cases.get(0);
        assertThat(tc.id()).isEqualTo("full-case");
        assertThat(tc.initialTemplate()).isEqualTo("Q{urn:tmpl}main");
        assertThat(tc.initialMode()).isEqualTo("Q{urn:mode}mode1");
        assertThat(tc.initialModeSelect()).isEqualTo("/root");
        assertThat(tc.initialFunctionCall().name()).isEqualTo("Q{urn:func}fn");
        assertThat(tc.initialFunctionCall().params()).hasSize(1);
        assertThat(tc.staticParams()).containsEntry("sp", "'s'");
        assertThat(tc.dynamicParams()).containsEntry("dp", "'d'");
        assertThat(tc.assertionsEnabled()).isFalse();
        assertThat(tc.dynamicEvaluationEnabled()).isFalse();
        assertThat(tc.streamingEnabled()).isFalse();
        assertThat(tc.backwardsCompatibilityEnabled()).isFalse();
        assertThat(tc.streamingFallbackEnabled()).isFalse();
        assertThat(tc.defaultLanguage()).isEqualTo("en");
        assertThat(tc.assertion().matchesError("XTDE0010", null)).isTrue();
    }
}

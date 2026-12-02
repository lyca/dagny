// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.AttributeValueTemplate;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TextNodeCompilerTest {

    @Test
    void testStripWhitespaceSiblingOfInstruction() {
        List<XsltInstruction> body = new ArrayList<>(List.of(
                new LiteralText("   \n\t  "),
                new ValueOfInstruction("$x", null, false),
                new LiteralText("\n   ")
        ));
        TemplateRule rule = new TemplateRule("match", null, 0.0, null, "test", body, 0, 0, 0, null, null, "private", false);
        Stylesheet stylesheet = new Stylesheet("3.0", Map.of(), List.of(rule), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");

        TextNodeCompiler.stripWhitespace(stylesheet);

        assertThat(rule.body()).hasSize(1);
        assertThat(rule.body().get(0)).isInstanceOf(ValueOfInstruction.class);
    }

    @Test
    void testKeepNonWhitespaceText() {
        List<XsltInstruction> body = new ArrayList<>(List.of(
                new LiteralText("prefix"),
                new ValueOfInstruction("$x", null, false),
                new LiteralText("suffix")
        ));
        TemplateRule rule = new TemplateRule("match", null, 0.0, null, "test", body, 0, 0, 0, null, null, "private", false);
        Stylesheet stylesheet = new Stylesheet("3.0", Map.of(), List.of(rule), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");

        TextNodeCompiler.stripWhitespace(stylesheet);

        assertThat(rule.body()).hasSize(3);
        assertThat(((LiteralText) rule.body().get(0)).text()).isEqualTo("prefix");
        assertThat(((LiteralText) rule.body().get(2)).text()).isEqualTo("suffix");
    }

    @Test
    void testPreserveSpaceRespectsXmlSpace() {
        AttributeValueTemplate xmlSpace = AttributeValueTemplate.parse("preserve");
        List<XsltInstruction> children = new ArrayList<>(List.of(
                new LiteralText("   \n  "),
                new ValueOfInstruction("$x", null, false)
        ));
        LiteralResultElement lre = new LiteralResultElement(null, "pre", "", List.of(), Map.of("xml:space", xmlSpace), Map.of(), children);
        List<XsltInstruction> body = new ArrayList<>(List.of(lre));

        TemplateRule rule = new TemplateRule("match", null, 0.0, null, "test", body, 0, 0, 0, null, null, "private", false);
        Stylesheet stylesheet = new Stylesheet("3.0", Map.of(), List.of(rule), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");

        TextNodeCompiler.stripWhitespace(stylesheet);

        // Within <pre xml:space="preserve">, whitespace is retained
        assertThat(lre.children()).hasSize(2);
        assertThat(lre.children().get(0)).isInstanceOf(LiteralText.class);
    }

    @Test
    void testPreserveSpaceRespectsXslPreserveSpace() {
        List<XsltInstruction> children = new ArrayList<>(List.of(
                new LiteralText("   \n  "),
                new ValueOfInstruction("$x", null, false)
        ));
        LiteralResultElement lre = new LiteralResultElement(null, "code", "", List.of(), Map.of(), Map.of(), children);
        List<XsltInstruction> body = new ArrayList<>(List.of(lre));

        WhitespaceRule preserveRule = new WhitespaceRule(false, "", "code", 0.0, 0, 0);
        TemplateRule rule = new TemplateRule("match", null, 0.0, null, "test", body, 0, 0, 0, null, null, "private", false);
        Stylesheet stylesheet = new Stylesheet("3.0", Map.of(), List.of(rule), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(preserveRule), "#default");

        TextNodeCompiler.stripWhitespace(stylesheet);

        // Within <code> matched by xsl:preserve-space, whitespace is retained
        assertThat(lre.children()).hasSize(2);
        assertThat(lre.children().get(0)).isInstanceOf(LiteralText.class);
    }

    @Test
    void testWhitespaceWithoutXsltInstructionKeptInLre() {
        List<XsltInstruction> innerChildren = new ArrayList<>(List.of(new LiteralText("content")));
        LiteralResultElement childElement = new LiteralResultElement(null, "span", "", List.of(), Map.of(), Map.of(), innerChildren);

        List<XsltInstruction> children = new ArrayList<>(List.of(
                new LiteralText("   \n  "),
                childElement,
                new LiteralText("\n   ")
        ));
        LiteralResultElement parentElement = new LiteralResultElement(null, "div", "", List.of(), Map.of(), Map.of(), children);
        List<XsltInstruction> body = new ArrayList<>(List.of(parentElement));

        TemplateRule rule = new TemplateRule("match", null, 0.0, null, "test", body, 0, 0, 0, null, null, "private", false);
        Stylesheet stylesheet = new Stylesheet("3.0", Map.of(), List.of(rule), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), "#default");

        TextNodeCompiler.stripWhitespace(stylesheet);

        // Sibling of LiteralResultElement only (no XSLT instructions inside <div>) -> whitespace kept!
        assertThat(parentElement.children()).hasSize(3);
    }
}

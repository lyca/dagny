// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.compiler.xslt.dispatch.TemplateDispatcher;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TemplateDispatcherTest {

    private FlatNodeStore xmlStore;
    private int docId;
    private int bookId;
    private int titleId;
    private int textId;
    private int commentId;
    private int attrId;

    @BeforeEach
    void setUp() throws Exception {
        String xml = """
                <catalog>
                  <book id="1">
                    <title>Dagny</title>
                    <!-- Draft note -->
                  </book>
                </catalog>
                """;
        XmlTreeLoader xmlLoader = new XmlTreeLoader();
        xmlStore = xmlLoader.load(new StringReader(xml));

        docId = xmlStore.getDocumentNode();
        int catalogId = xmlStore.getFirstChild(docId);
        int child = xmlStore.getFirstChild(catalogId);
        while (child != -1 && xmlStore.getLocalName(child) == null) {
            child = xmlStore.getNextSibling(child);
        }
        bookId = child;
        attrId = xmlStore.getFirstAttribute(bookId);

        int bChild = xmlStore.getFirstChild(bookId);
        while (bChild != -1 && !"title".equals(xmlStore.getLocalName(bChild))) {
            bChild = xmlStore.getNextSibling(bChild);
        }
        titleId = bChild;
        textId = xmlStore.getFirstChild(titleId);

        int cChild = xmlStore.getNextSibling(titleId);
        while (cChild != -1 && xmlStore.getNodeKind(cChild) != 4 /* COMMENT */) {
            cChild = xmlStore.getNextSibling(cChild);
        }
        commentId = cChild;
    }

    @Test
    void testExactNameMatching() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="catalog" name="catalogTpl"/>
                    <xsl:template match="book" name="bookTpl"/>
                    <xsl:template match="title" name="titleTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult result = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(result.isBuiltIn()).isFalse();
        assertThat(result.rule().name()).isEqualTo("bookTpl");

        DispatchResult titleResult = dispatcher.dispatch(xmlStore, titleId, null);
        assertThat(titleResult.isBuiltIn()).isFalse();
        assertThat(titleResult.rule().name()).isEqualTo("titleTpl");
    }

    @Test
    void testPriorityResolution() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="1.0" name="lowPriority"/>
                    <xsl:template match="book" priority="3.5" name="highPriority"/>
                    <xsl:template match="book" priority="2.0" name="midPriority"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult result = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(result.isBuiltIn()).isFalse();
        assertThat(result.rule().name()).isEqualTo("highPriority");
    }

    @Test
    void testDeclarationOrderResolutionForEqualPriority() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="use-last"/>
                    <xsl:template match="book" name="firstBook"/>
                    <xsl:template match="book" name="secondBook"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult result = dispatcher.dispatch(xmlStore, bookId, null);
        // Both have default priority 0.0, later one wins
        assertThat(result.isBuiltIn()).isFalse();
        assertThat(result.rule().name()).isEqualTo("secondBook");
    }

    @Test
    void testRootAndKindTestMatching() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="/" name="rootTpl"/>
                    <xsl:template match="text()" name="textTpl"/>
                    <xsl:template match="comment()" name="commentTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult docRes = dispatcher.dispatch(xmlStore, docId, null);
        assertThat(docRes.rule().name()).isEqualTo("rootTpl");

        DispatchResult textRes = dispatcher.dispatch(xmlStore, textId, null);
        assertThat(textRes.rule().name()).isEqualTo("textTpl");

        DispatchResult commentRes = dispatcher.dispatch(xmlStore, commentId, null);
        assertThat(commentRes.rule().name()).isEqualTo("commentTpl");
    }

    @Test
    void testBuiltInTemplateFallbacks() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <!-- No templates defined, all should hit built-in rules -->
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        // Document and element hit built-in apply-templates on child::node()
        DispatchResult docRes = dispatcher.dispatch(xmlStore, docId, null);
        assertThat(docRes.isBuiltIn()).isTrue();
        assertThat(docRes.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);

        DispatchResult elemRes = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(elemRes.isBuiltIn()).isTrue();
        assertThat(elemRes.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);

        // Text hits built-in value-of string value
        DispatchResult textRes = dispatcher.dispatch(xmlStore, textId, null);
        assertThat(textRes.isBuiltIn()).isTrue();
        assertThat(textRes.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.VALUE_OF_STRING);

        // Comment hits built-in no-op
        DispatchResult commentRes = dispatcher.dispatch(xmlStore, commentId, null);
        assertThat(commentRes.isBuiltIn()).isTrue();
        assertThat(commentRes.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.NO_OP);
    }

    @Test
    void testModeFiltering() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" mode="toc" name="tocBook"/>
                    <xsl:template match="book" name="defaultBook"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult defaultRes = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(defaultRes.rule().name()).isEqualTo("defaultBook");

        DispatchResult tocRes = dispatcher.dispatch(xmlStore, bookId, "toc");
        assertThat(tocRes.rule().name()).isEqualTo("tocBook");
    }

    @Test
    void testSpecificVsWildcardPriority() throws Exception {
        // 1. Wildcard has higher explicit priority than specific element
        String xslt1 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="1.0" name="specificBook"/>
                    <xsl:template match="*" priority="5.0" name="wildcardHigh"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet s1 = loader.load(new StringReader(xslt1));
        TemplateDispatcher d1 = new TemplateDispatcher(s1);

        DispatchResult res1 = d1.dispatch(xmlStore, bookId, null);
        assertThat(res1.rule().name()).isEqualTo("wildcardHigh");

        // 2. Specific element has higher priority than wildcard
        String xslt2 = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="10.0" name="specificHigh"/>
                    <xsl:template match="*" priority="5.0" name="wildcardLow"/>
                </xsl:stylesheet>
                """;
        Stylesheet s2 = loader.load(new StringReader(xslt2));
        TemplateDispatcher d2 = new TemplateDispatcher(s2);

        DispatchResult res2 = d2.dispatch(xmlStore, bookId, null);
        assertThat(res2.rule().name()).isEqualTo("specificHigh");
    }

    @Test
    void testWildcardFallbackWhenSpecificMisses() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="other" name="otherTpl"/>
                    <xsl:template match="*" name="wildcardTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult res = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(res.rule().name()).isEqualTo("wildcardTpl");
    }

    @Test
    void testAttributeMatchingAndWildcard() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="@id" name="attrIdTpl"/>
                    <xsl:template match="@*" name="attrWildcardTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult res = dispatcher.dispatch(xmlStore, attrId, null);
        assertThat(res.rule().name()).isEqualTo("attrIdTpl");
    }

    @Test
    void testDispatchImportsPrecedenceFiltering() throws Exception {
        TemplateRule imported = new TemplateRule("book", null, 1.0, null, "importedBook", null, 0);
        TemplateRule importing = new TemplateRule("book", null, 2.0, null, "importingBook", null, 1);
        Stylesheet ss = new Stylesheet("3.0", Map.of(), List.of(imported, importing));
        TemplateDispatcher dispatcher = new TemplateDispatcher(ss);

        // Regular dispatch hits importing (precedence 1)
        DispatchResult normal = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(normal.rule().name()).isEqualTo("importingBook");

        // dispatchImports from precedence 1 must find imported rule at precedence 0
        DispatchResult importedRes = dispatcher.dispatchImports(xmlStore, bookId, null, 1, 0);
        assertThat(importedRes.rule().name()).isEqualTo("importedBook");

        // dispatchImports from precedence 0 hits built-in fallback
        DispatchResult fallback = dispatcher.dispatchImports(xmlStore, bookId, null, 0, 0);
        assertThat(fallback.isBuiltIn()).isTrue();
    }

    @Test
    void testDispatchNextMatchSequence() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="3.0" name="firstMatch"/>
                    <xsl:template match="book" priority="2.0" name="secondMatch"/>
                    <xsl:template match="*" priority="1.0" name="thirdMatch"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        // 1. Initial dispatch -> firstMatch (prio 3.0)
        DispatchResult r1 = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(r1.rule().name()).isEqualTo("firstMatch");

        // 2. Next match -> secondMatch (prio 2.0)
        DispatchResult r2 = dispatcher.dispatchNextMatch(xmlStore, bookId, null, r1.rule());
        assertThat(r2.rule().name()).isEqualTo("secondMatch");

        // 3. Next match -> thirdMatch (wildcard, prio 1.0)
        DispatchResult r3 = dispatcher.dispatchNextMatch(xmlStore, bookId, null, r2.rule());
        assertThat(r3.rule().name()).isEqualTo("thirdMatch");

        // 4. Next match -> built-in
        DispatchResult r4 = dispatcher.dispatchNextMatch(xmlStore, bookId, null, r3.rule());
        assertThat(r4.isBuiltIn()).isTrue();
    }

    @Test
    void testDispatchNextMatchSkipsSameDeclarationUnionPattern() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book | *" priority="2.0"/>
                    <xsl:template match="*" priority="1.0" name="wildcardTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        DispatchResult r1 = dispatcher.dispatch(xmlStore, bookId, null);
        assertThat(r1.rule().priority()).isEqualTo(2.0);

        // Next match should skip the other branch of union pattern and advance to wildcardTpl
        DispatchResult r2 = dispatcher.dispatchNextMatch(xmlStore, bookId, null, r1.rule());
        assertThat(r2.rule().name()).isEqualTo("wildcardTpl");
    }

    @Test
    void testOnMultipleMatchFailXTDE0540() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-multiple-match="fail"/>
                    <xsl:template match="book" priority="2.0" name="bookA"/>
                    <xsl:template match="book" priority="2.0" name="bookB"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        assertThatThrownBy(() -> dispatcher.dispatch(xmlStore, bookId, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0540");
    }

    @Test
    void testOnNoMatchFailXTDE0555() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode on-no-match="fail"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        // Document node still allows built-in apply-templates children even with fail
        DispatchResult docRes = dispatcher.dispatch(xmlStore, docId, null);
        assertThat(docRes.isBuiltIn()).isTrue();

        // Element node with no match fails with XTDE0555
        assertThatThrownBy(() -> dispatcher.dispatch(xmlStore, bookId, null))
                .isInstanceOf(XsltDynamicError.class)
                .hasMessageContaining("XTDE0555");
    }

    @Test
    void testOnNoMatchSkipPolicies() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:mode name="deep" on-no-match="deep-skip"/>
                    <xsl:mode name="shallow" on-no-match="shallow-skip"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);

        // deep-skip: elements are NO_OP
        DispatchResult deepElem = dispatcher.dispatch(xmlStore, bookId, "deep");
        assertThat(deepElem.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.NO_OP);

        // shallow-skip: elements are APPLY_TEMPLATES_CHILDREN, text is NO_OP
        DispatchResult shallowElem = dispatcher.dispatch(xmlStore, bookId, "shallow");
        assertThat(shallowElem.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.APPLY_TEMPLATES_CHILDREN);

        DispatchResult shallowText = dispatcher.dispatch(xmlStore, textId, "shallow");
        assertThat(shallowText.builtInAction()).isEqualTo(DispatchResult.BuiltInAction.NO_OP);
    }
}

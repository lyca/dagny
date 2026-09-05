package de.lyca.dagny.compiler.xslt;

import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.compiler.xslt.dispatch.TemplateDispatcher;
import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.StringReader;

import static org.assertj.core.api.Assertions.assertThat;

class TemplateDispatcherTest {

    private FlatNodeStore xmlStore;
    private int docId;
    private int bookId;
    private int titleId;
    private int textId;
    private int commentId;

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
}

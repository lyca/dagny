// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.loader.XsltLoader;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.compiler.xslt.model.TemplateRule;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import de.lyca.dagny.runtime.nodestore.NamePool;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RuleBookTest {

    private static TemplateRule createRule(String name, double priority, int importPrecedence, int declarationId, List<XsltInstruction> body) {
        return new TemplateRule("item", null, priority, null, name, body != null ? body : new ArrayList<>(), importPrecedence, 0, declarationId, null, null, "private", false);
    }

    private static TemplateRule createRule(String name, double priority, int declarationId) {
        return createRule(name, priority, 0, declarationId, new ArrayList<>());
    }

    @Test
    void testRuleBookBucketsAndSorting() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" priority="1.0" name="bookLow"/>
                    <xsl:template match="book" priority="3.0" name="bookHigh"/>
                    <xsl:template match="book" priority="2.0" name="bookMid"/>
                    <xsl:template match="*" priority="0.5" name="elemWildcard"/>
                    <xsl:template match="@id" priority="1.0" name="attrId"/>
                    <xsl:template match="@*" priority="0.0" name="attrWildcard"/>
                    <xsl:template match="text()" name="textTpl"/>
                    <xsl:template match="/" name="rootTpl"/>
                    <xsl:template match="comment()" name="commentTpl"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();
        assertThat(defaultSet).isNotNull();

        // Specific element bucket for "book"
        int bookFp = pool.getFingerprint("", "book");
        RuleChain bookChain = defaultSet.getElementRules(bookFp);
        assertThat(bookChain.size()).isEqualTo(3);
        // Pre-sorted by priority descending
        assertThat(bookChain.get(0).rule().name()).isEqualTo("bookHigh");
        assertThat(bookChain.get(1).rule().name()).isEqualTo("bookMid");
        assertThat(bookChain.get(2).rule().name()).isEqualTo("bookLow");
        // Different priorities -> no conflicts
        assertThat(bookChain.hasConflicts()).isFalse();
        assertThat(bookChain.get(0).hasConflict()).isFalse();

        // Element wildcards
        assertThat(defaultSet.elementWildcards().size()).isEqualTo(1);
        assertThat(defaultSet.elementWildcards().get(0).rule().name()).isEqualTo("elemWildcard");

        // Attribute buckets
        int attrFp = pool.getFingerprint("", "id");
        RuleChain attrChain = defaultSet.getAttributeRules(attrFp);
        assertThat(attrChain.size()).isEqualTo(1);
        assertThat(attrChain.get(0).rule().name()).isEqualTo("attrId");
        assertThat(defaultSet.attributeWildcards().size()).isEqualTo(1);
        assertThat(defaultSet.attributeWildcards().get(0).rule().name()).isEqualTo("attrWildcard");

        // NodeKind-specific buckets
        assertThat(defaultSet.textRules().size()).isEqualTo(1);
        assertThat(defaultSet.textRules().get(0).rule().name()).isEqualTo("textTpl");

        assertThat(defaultSet.documentRules().size()).isEqualTo(1);
        assertThat(defaultSet.documentRules().get(0).rule().name()).isEqualTo("rootTpl");

        assertThat(defaultSet.commentRules().size()).isEqualTo(1);
        assertThat(defaultSet.commentRules().get(0).rule().name()).isEqualTo("commentTpl");
    }

    @Test
    void testAllModeMerging() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="book" mode="#default" name="defaultBook"/>
                    <xsl:template match="book" mode="toc" name="tocBook"/>
                    <xsl:template match="section" mode="#all" name="allSection"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        int sectionFp = pool.getFingerprint("", "section");
        int bookFp = pool.getFingerprint("", "book");

        // 1. In #default mode:
        ModeRuleSet defaultSet = ruleBook.getModeRuleSet("#default");
        assertThat(defaultSet.getElementRules(bookFp).size()).isEqualTo(1);
        assertThat(defaultSet.getElementRules(bookFp).get(0).rule().name()).isEqualTo("defaultBook");
        // Merged #all rule is present!
        assertThat(defaultSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(defaultSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");

        // 2. In "toc" mode:
        ModeRuleSet tocSet = ruleBook.getModeRuleSet("toc");
        assertThat(tocSet.getElementRules(bookFp).size()).isEqualTo(1);
        assertThat(tocSet.getElementRules(bookFp).get(0).rule().name()).isEqualTo("tocBook");
        // Merged #all rule is present!
        assertThat(tocSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(tocSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");

        // 3. In unannounced/dynamic mode:
        ModeRuleSet dynamicSet = ruleBook.getModeRuleSet("unannouncedMode");
        // Merged #all rule is also present!
        assertThat(dynamicSet.getElementRules(sectionFp).size()).isEqualTo(1);
        assertThat(dynamicSet.getElementRules(sectionFp).get(0).rule().name()).isEqualTo("allSection");
        // But not "book"
        assertThat(dynamicSet.getElementRules(bookFp).isEmpty()).isTrue();
    }

    @Test
    void testRuleChainConcatAndIteration() {
        RuleEntry r1 = new RuleEntry(0, new TemplateRule("a", null, 1.0, null, "a", null), 0);
        RuleEntry r2 = new RuleEntry(1, new TemplateRule("b", null, 2.0, null, "b", null), 1);

        RuleChain c1 = RuleChain.of(r1);
        RuleChain c2 = RuleChain.of(r2);
        RuleChain combined = c1.concat(c2);

        assertThat(combined.size()).isEqualTo(2);
        assertThat(combined.get(0)).isEqualTo(r1);
        assertThat(combined.get(1)).isEqualTo(r2);

        int count = 0;
        for (RuleEntry entry : combined) {
            count++;
        }
        assertThat(count).isEqualTo(2);
    }

    @Test
    void testStrictBucketSorting() {
        // Precedence DESC, Priority DESC, DeclarationOrder DESC
        RuleEntry r1 = new RuleEntry(0, createRule("p1", 1.0, 1, 1, null), null, 1, 1.0, 1);
        RuleEntry r2 = new RuleEntry(1, createRule("p2", 0.5, 2, 2, null), null, 2, 0.5, 2);
        RuleEntry r3 = new RuleEntry(2, createRule("p0_high", 3.0, 0, 3, null), null, 0, 3.0, 3);
        RuleEntry r4 = new RuleEntry(3, createRule("p0_low_early", 1.0, 0, 4, null), null, 0, 1.0, 4);
        RuleEntry r5 = new RuleEntry(4, createRule("p0_low_late", 1.0, 0, 5, null), null, 0, 1.0, 10);

        List<RuleEntry> list = new ArrayList<>(List.of(r1, r2, r3, r4, r5));
        RuleChain chain = RuleChain.sortAndMarkConflicts(list);

        // Expected order:
        // 1. r2 (importPrecedence = 2)
        // 2. r1 (importPrecedence = 1)
        // 3. r3 (importPrecedence = 0, priority = 3.0)
        // 4. r5 (importPrecedence = 0, priority = 1.0, declarationOrder = 10)
        // 5. r4 (importPrecedence = 0, priority = 1.0, declarationOrder = 4)
        assertThat(chain.get(0).templateIndex()).isEqualTo(1);
        assertThat(chain.get(1).templateIndex()).isEqualTo(0);
        assertThat(chain.get(2).templateIndex()).isEqualTo(2);
        assertThat(chain.get(3).templateIndex()).isEqualTo(4);
        assertThat(chain.get(4).templateIndex()).isEqualTo(3);
    }

    @Test
    void testPrecomputedConflictMarkingDifferentDeclarations() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item" priority="1.0" name="itemFirst"/>
                    <xsl:template match="item" priority="1.0" name="itemSecond"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        int itemFp = pool.getFingerprint("", "item");
        RuleChain chain = ruleBook.defaultModeRuleSet().getElementRules(itemFp);

        assertThat(chain.size()).isEqualTo(2);
        assertThat(chain.hasConflicts()).isTrue();

        RuleEntry top = chain.get(0);
        RuleEntry second = chain.get(1);

        // Top is last in declaration order (itemSecond)
        assertThat(top.rule().name()).isEqualTo("itemSecond");
        assertThat(second.rule().name()).isEqualTo("itemFirst");

        // Both are marked with the same conflict group ID
        assertThat(top.hasConflict()).isTrue();
        assertThat(second.hasConflict()).isTrue();
        assertThat(top.conflictGroupId()).isEqualTo(second.conflictGroupId());
        assertThat(top.conflictGroupId()).isGreaterThanOrEqualTo(0);

        // They conflict with each other
        assertThat(top.conflictsWith(second)).isTrue();
        assertThat(second.conflictsWith(top)).isTrue();

        List<RuleEntry> group = chain.getConflictGroup(top.conflictGroupId());
        assertThat(group).containsExactly(top, second);
    }

    @Test
    void testNoConflictWhenSameDeclarationUnionPattern() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="item[@type='a'] | item[@code='b']" priority="1.0"/>
                </xsl:stylesheet>
                """;
        XsltLoader loader = new XsltLoader();
        Stylesheet stylesheet = loader.load(new StringReader(xslt));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);

        int itemFp = pool.getFingerprint("", "item");
        RuleChain chain = ruleBook.defaultModeRuleSet().getElementRules(itemFp);

        assertThat(chain.size()).isEqualTo(2);
        // Derived from the same template rule -> no error under XSLT 3.0 §6.7.2!
        assertThat(chain.hasConflicts()).isFalse();
        assertThat(chain.get(0).hasConflict()).isFalse();
        assertThat(chain.get(1).hasConflict()).isFalse();
        assertThat(chain.get(0).conflictGroupId()).isEqualTo(-1);
        assertThat(chain.get(1).conflictGroupId()).isEqualTo(-1);
        assertThat(chain.get(0).conflictsWith(chain.get(1))).isFalse();
    }

    @Test
    void testMixedConflictAndNonConflictInSameBucket() {
        TemplateRule t1 = createRule("t1", 2.0, 1);
        TemplateRule t2 = createRule("t2", 2.0, 2);
        TemplateRule t3 = createRule("t3", 1.0, 3);
        TemplateRule t4 = createRule("t4", 0.5, 4);
        TemplateRule t5 = createRule("t5", 0.5, 5);

        RuleEntry r1 = new RuleEntry(0, t1, null, 0, 2.0, 1);
        RuleEntry r2 = new RuleEntry(1, t2, null, 0, 2.0, 2);
        RuleEntry r3 = new RuleEntry(2, t3, null, 0, 1.0, 3);
        RuleEntry r4 = new RuleEntry(3, t4, null, 0, 0.5, 4);
        RuleEntry r5 = new RuleEntry(4, t5, null, 0, 0.5, 5);

        RuleChain chain = RuleChain.sortAndMarkConflicts(new ArrayList<>(List.of(r1, r2, r3, r4, r5)));

        assertThat(chain.size()).isEqualTo(5);
        assertThat(chain.hasConflicts()).isTrue();

        // Priority 2.0 group (entries 0 and 1)
        RuleEntry g1_a = chain.get(0);
        RuleEntry g1_b = chain.get(1);
        assertThat(g1_a.priority()).isEqualTo(2.0);
        assertThat(g1_b.priority()).isEqualTo(2.0);
        assertThat(g1_a.hasConflict()).isTrue();
        assertThat(g1_b.hasConflict()).isTrue();
        assertThat(g1_a.conflictGroupId()).isEqualTo(g1_b.conflictGroupId());

        // Priority 1.0 single rule (entry 2) -> no conflict
        RuleEntry g2 = chain.get(2);
        assertThat(g2.priority()).isEqualTo(1.0);
        assertThat(g2.hasConflict()).isFalse();
        assertThat(g2.conflictGroupId()).isEqualTo(-1);

        // Priority 0.5 group (entries 3 and 4)
        RuleEntry g3_a = chain.get(3);
        RuleEntry g3_b = chain.get(4);
        assertThat(g3_a.priority()).isEqualTo(0.5);
        assertThat(g3_b.priority()).isEqualTo(0.5);
        assertThat(g3_a.hasConflict()).isTrue();
        assertThat(g3_b.hasConflict()).isTrue();
        assertThat(g3_a.conflictGroupId()).isEqualTo(g3_b.conflictGroupId());

        // Distinct conflict group IDs between the 2.0 group and 0.5 group
        assertThat(g1_a.conflictGroupId()).isNotEqualTo(g3_a.conflictGroupId());

        // Cross-group rules do not conflict
        assertThat(g1_a.conflictsWith(g3_a)).isFalse();
        assertThat(g1_a.conflictsWith(g2)).isFalse();
    }

    @Test
    void testMixedDeclarationsWithinSamePriorityGroup() {
        // Template A has union subpatterns A1 and A2 sharing body instance
        List<XsltInstruction> sharedBody = new ArrayList<>();
        TemplateRule tA1 = createRule("tA1", 1.0, 0, 10, sharedBody);
        TemplateRule tA2 = createRule("tA2", 1.0, 0, 10, sharedBody);
        // Template B has a different body and declaration
        TemplateRule tB = createRule("tB", 1.0, 0, 20, new ArrayList<>());

        RuleEntry rA1 = new RuleEntry(0, tA1, null, 0, 1.0, 1);
        RuleEntry rA2 = new RuleEntry(1, tA2, null, 0, 1.0, 2);
        RuleEntry rB = new RuleEntry(2, tB, null, 0, 1.0, 3);

        RuleChain chain = RuleChain.sortAndMarkConflicts(new ArrayList<>(List.of(rA1, rA2, rB)));

        // All 3 get the conflict group ID because there are competing declarations
        assertThat(chain.hasConflicts()).isTrue();
        for (RuleEntry re : chain) {
            assertThat(re.hasConflict()).isTrue();
            assertThat(re.conflictGroupId()).isEqualTo(chain.get(0).conflictGroupId());
        }

        // rA1 and rA2 share declaration, so they do NOT conflict with each other
        RuleEntry eA1 = chain.get(2); // declOrder 1
        RuleEntry eA2 = chain.get(1); // declOrder 2
        RuleEntry eB = chain.get(0);  // declOrder 3
        assertThat(eA1.conflictsWith(eA2)).isFalse();
        assertThat(eA2.conflictsWith(eA1)).isFalse();

        // But eB conflicts with both eA1 and eA2!
        assertThat(eB.conflictsWith(eA1)).isTrue();
        assertThat(eB.conflictsWith(eA2)).isTrue();
    }

    @Test
    void testImportPrecedencePreventsConflict() {
        TemplateRule imported = createRule("imported", 1.0, 0, 1, null);
        TemplateRule importing = createRule("importing", 1.0, 1, 2, null);

        RuleEntry rImp = new RuleEntry(0, imported, null, 0, 1.0, 1);
        RuleEntry rMain = new RuleEntry(1, importing, null, 1, 1.0, 2);

        RuleChain chain = RuleChain.sortAndMarkConflicts(new ArrayList<>(List.of(rImp, rMain)));

        // Importing rule has precedence 1 > precedence 0 -> no conflict!
        assertThat(chain.get(0).importPrecedence()).isEqualTo(1);
        assertThat(chain.get(1).importPrecedence()).isEqualTo(0);
        assertThat(chain.hasConflicts()).isFalse();
        assertThat(chain.get(0).hasConflict()).isFalse();
        assertThat(chain.get(1).hasConflict()).isFalse();
    }

    @Test
    void testUnionAndPredicateDefaultPrioritiesViaLoaderAndRuleBook() throws Exception {
        String xslt = """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                    <xsl:template match="a | b/c"/>
                    <xsl:template match="d | e/f" priority="2.0"/>
                    <xsl:template match=".[@id]"/>
                </xsl:stylesheet>
                """;
        Stylesheet stylesheet = new XsltLoader().load(new StringReader(xslt));
        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);
        ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();

        RuleChain aChain = defaultSet.getElementRules(pool.getFingerprint("", "a"));
        assertThat(aChain.size()).isEqualTo(1);
        assertThat(aChain.get(0).priority()).isEqualTo(0.0);

        RuleChain cChain = defaultSet.getElementRules(pool.getFingerprint("", "c"));
        assertThat(cChain.size()).isEqualTo(1);
        assertThat(cChain.get(0).priority()).isEqualTo(0.5);

        RuleChain dChain = defaultSet.getElementRules(pool.getFingerprint("", "d"));
        assertThat(dChain.size()).isEqualTo(1);
        assertThat(dChain.get(0).priority()).isEqualTo(2.0);

        RuleChain fChain = defaultSet.getElementRules(pool.getFingerprint("", "f"));
        assertThat(fChain.size()).isEqualTo(1);
        assertThat(fChain.get(0).priority()).isEqualTo(2.0);

        assertThat(defaultSet.anyNodeRules().size()).isEqualTo(1);
        assertThat(defaultSet.anyNodeRules().get(0).priority()).isEqualTo(1.0);
    }

    @Test
    void testProgrammaticUnsplitUnionSplitsAndComputesPerBranchPriority() {
        TemplateRule unsplit = new TemplateRule("a | b/c", null, Double.NaN, null, "unsplit", new ArrayList<>());
        TemplateRule pred = new TemplateRule(".[@id]", null, Double.NaN, null, "pred", new ArrayList<>());
        Stylesheet stylesheet = new Stylesheet("3.0", java.util.Map.of(), List.of(unsplit, pred));

        NamePool pool = NamePool.getDefault();
        RuleBook ruleBook = RuleBook.fromStylesheet(stylesheet, pool);
        ModeRuleSet defaultSet = ruleBook.defaultModeRuleSet();

        RuleChain aChain = defaultSet.getElementRules(pool.getFingerprint("", "a"));
        assertThat(aChain.size()).isEqualTo(1);
        assertThat(aChain.get(0).priority()).isEqualTo(0.0);

        RuleChain cChain = defaultSet.getElementRules(pool.getFingerprint("", "c"));
        assertThat(cChain.size()).isEqualTo(1);
        assertThat(cChain.get(0).priority()).isEqualTo(0.5);

        assertThat(defaultSet.anyNodeRules().size()).isEqualTo(1);
        assertThat(defaultSet.anyNodeRules().get(0).priority()).isEqualTo(1.0);
    }
}

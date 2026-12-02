// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.model.ApplyImportsInstruction;
import de.lyca.dagny.compiler.xslt.model.BreakInstruction;
import de.lyca.dagny.compiler.xslt.model.ConditionalSequenceInstruction;
import de.lyca.dagny.compiler.xslt.model.FallbackInstruction;
import de.lyca.dagny.compiler.xslt.model.ForkInstruction;
import de.lyca.dagny.compiler.xslt.model.IfInstruction;
import de.lyca.dagny.compiler.xslt.model.LiteralResultElement;
import de.lyca.dagny.compiler.xslt.model.LiteralText;
import de.lyca.dagny.compiler.xslt.model.NextMatchInstruction;
import de.lyca.dagny.compiler.xslt.model.OnCompletionInstruction;
import de.lyca.dagny.compiler.xslt.model.OnEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.OnNonEmptyInstruction;
import de.lyca.dagny.compiler.xslt.model.ValueOfInstruction;
import de.lyca.dagny.compiler.xslt.model.WherePopulatedInstruction;
import de.lyca.dagny.compiler.xslt.model.XsltInstruction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class BytecodeSizeEstimatorTest {

    @Test
    @DisplayName("Estimates simple text and value-of instructions")
    void testSimpleInstructions() {
        BytecodeSizeEstimator estimator = new BytecodeSizeEstimator();

        LiteralText text = new LiteralText("hello");
        int textCost = estimator.estimate(text);
        assertThat(textCost).isEqualTo(25);
        assertThat(estimator.isCached(text)).isTrue();

        ValueOfInstruction val = new ValueOfInstruction("foo", null, false, " ", List.of(text));
        int valCost = estimator.estimate(val);
        assertThat(valCost).isEqualTo(45 + 25);
        assertThat(estimator.isCached(val)).isTrue();
    }

    @Test
    @DisplayName("Bottom-up memoization populates cache for all sub-nodes in tree")
    void testBottomUpMemoization() {
        BytecodeSizeEstimator estimator = new BytecodeSizeEstimator();

        LiteralText text1 = new LiteralText("t1");
        LiteralText text2 = new LiteralText("t2");
        ValueOfInstruction val = new ValueOfInstruction("x", null, false, " ", List.of(text1));
        IfInstruction ifInst = new IfInstruction("test", null, List.of(val, text2));
        LiteralResultElement lre = new LiteralResultElement(
                null, "div", null, Map.of(), List.of(ifInst)
        );

        int totalCost = estimator.estimate(lre);

        assertThat(totalCost).isGreaterThan(0);
        assertThat(estimator.isCached(lre)).isTrue();
        assertThat(estimator.isCached(ifInst)).isTrue();
        assertThat(estimator.isCached(val)).isTrue();
        assertThat(estimator.isCached(text1)).isTrue();
        assertThat(estimator.isCached(text2)).isTrue();

        // Exact match from cache in O(1)
        assertThat(estimator.estimate(ifInst)).isEqualTo(estimator.cache().get(ifInst));
        assertThat(estimator.estimate(val)).isEqualTo(estimator.cache().get(val));
    }

    @Test
    @DisplayName("InstructionChunker reuses memoized estimates from BytecodeSizeEstimator")
    void testChunkerReusesMemoizedEstimates() {
        BytecodeSizeEstimator estimator = new BytecodeSizeEstimator();

        LiteralText text = new LiteralText("chunk test");
        LiteralResultElement lre1 = new LiteralResultElement(null, "div", null, Map.of(), List.of(text));
        LiteralResultElement lre2 = new LiteralResultElement(null, "span", null, Map.of(), List.of(text));

        List<XsltInstruction> instructions = List.of(lre1, lre2);

        // Pre-estimate
        int total = estimator.estimate(instructions);
        assertThat(total).isGreaterThan(0);
        assertThat(estimator.isCached(lre1)).isTrue();
        assertThat(estimator.isCached(lre2)).isTrue();

        // Partition with the same estimator should hit cache for each instruction
        List<List<XsltInstruction>> parts = InstructionChunker.partition(instructions, 80, estimator);
        assertThat(parts).hasSize(2);
        assertThat(parts.get(0)).containsExactly(lre1);
        assertThat(parts.get(1)).containsExactly(lre2);
    }

    @Test
    @DisplayName("Estimates previously missing instruction types correctly")
    void testPreviouslyMissingInstructionTypes() {
        BytecodeSizeEstimator estimator = new BytecodeSizeEstimator();

        LiteralText text = new LiteralText("body");
        ForkInstruction fork = new ForkInstruction(List.of(text), List.of());
        assertThat(estimator.estimate(fork)).isEqualTo(40 + 25);

        ConditionalSequenceInstruction csi = new ConditionalSequenceInstruction(List.of(text));
        assertThat(estimator.estimate(csi)).isEqualTo(40 + 25);

        FallbackInstruction fb = new FallbackInstruction(List.of(text));
        assertThat(estimator.estimate(fb)).isEqualTo(20 + 25);

        OnCompletionInstruction oc = new OnCompletionInstruction("select", null, List.of(text));
        assertThat(estimator.estimate(oc)).isEqualTo(40 + 25);

        ApplyImportsInstruction ai = new ApplyImportsInstruction(List.of());
        assertThat(estimator.estimate(ai)).isEqualTo(60);

        NextMatchInstruction nm = new NextMatchInstruction(List.of(), List.of(text));
        assertThat(estimator.estimate(nm)).isEqualTo(60 + 25);
    }

    @Test
    @DisplayName("InstructionChunker.hasBreak detects break in newly supported containers")
    void testHasBreakInContainers() {
        BreakInstruction brk = new BreakInstruction(null, null, List.of());

        ForkInstruction forkWithBreak = new ForkInstruction(List.of(brk), List.of());
        assertThat(InstructionChunker.hasBreak(forkWithBreak)).isTrue();

        ConditionalSequenceInstruction csiWithBreak = new ConditionalSequenceInstruction(List.of(brk));
        assertThat(InstructionChunker.hasBreak(csiWithBreak)).isTrue();

        WherePopulatedInstruction wpWithBreak = new WherePopulatedInstruction(List.of(brk));
        assertThat(InstructionChunker.hasBreak(wpWithBreak)).isTrue();

        OnEmptyInstruction oeWithBreak = new OnEmptyInstruction(null, null, List.of(brk));
        assertThat(InstructionChunker.hasBreak(oeWithBreak)).isTrue();

        OnNonEmptyInstruction oneWithBreak = new OnNonEmptyInstruction(null, null, List.of(brk));
        assertThat(InstructionChunker.hasBreak(oneWithBreak)).isTrue();

        FallbackInstruction fbWithBreak = new FallbackInstruction(List.of(brk));
        assertThat(InstructionChunker.hasBreak(fbWithBreak)).isTrue();
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

import de.lyca.dagny.runtime.error.SourceLocation;

/**
 * Common interface for all compiled XSLT instructions.
 */
public sealed interface XsltInstruction permits
        ApplyTemplatesInstruction,
        ValueOfInstruction,
        ForEachInstruction,
        ForEachGroupInstruction,
        SortInstruction,
        IfInstruction,
        ChooseInstruction,
        VariableInstruction,
        ParamInstruction,
        WithParamInstruction,
        LiteralResultElement,
        LiteralText,
        CallTemplateInstruction,
        ElementInstruction,
        AttributeInstruction,
        NamespaceInstruction,
        TextInstruction,
        CopyInstruction,
        CopyOfInstruction,
        SequenceInstruction,
        MessageInstruction,
        TryCatchInstruction,
        IterateInstruction,
        NextIterationInstruction,
        BreakInstruction,
        OnCompletionInstruction,
        EvaluateInstruction,
        ApplyImportsInstruction,
        NextMatchInstruction,
        ResultDocumentInstruction,
        FallbackInstruction,
        UnsupportedInstruction,
        CommentInstruction,
        ProcessingInstructionInstruction,
        OnEmptyInstruction,
        OnNonEmptyInstruction,
        ConditionalSequenceInstruction,
        WherePopulatedInstruction,
        AssertInstruction,
        NumberInstruction,
        DocumentInstruction,
        MapInstruction,
        MapEntryInstruction,
        AnalyzeStringInstruction,
        MergeInstruction,
        SourceDocumentInstruction,
        ForkInstruction {

    default SourceLocation location() {
        return SourceLocation.UNKNOWN;
    }
}

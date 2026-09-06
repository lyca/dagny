package de.lyca.dagny.compiler.xslt.model;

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
        ConditionalSequenceInstruction {
}

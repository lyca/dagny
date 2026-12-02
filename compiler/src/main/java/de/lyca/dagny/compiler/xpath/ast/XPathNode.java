// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.type.SequenceType;

/**
 * Root sealed interface for all XPath 3.1 Abstract Syntax Tree (AST) nodes.
 */
public sealed interface XPathNode permits
        ArgumentPlaceholder, ArrayConstructorExpr, ArrowExpr, BinaryExpr,
        CastExpr, CastableExpr, ContextItemExpr, DynamicFunctionCallExpr,
        EmptySequenceExpr, FilterExpr, ForExpr, FunctionCallExpr,
        IfExpr, InlineFunctionExpr, InstanceOfExpr, LetExpr,
        LiteralExpr, LookupExpr, MapConstructorExpr, NamedFunctionRefExpr,
        PathExpr, QuantifiedExpr, SequenceConstructorExpr, SimpleMapExpr,
        StepExpr, TreatExpr, UnaryExpr, VariableRefExpr, WildcardExpr {

    /**
     * Der ermittelte statische Ergebnistyp des Ausdrucks.
     */
    SequenceType staticType();

    /**
     * Quellposition für präzise Fehlermeldungen (SourceLocation).
     */
    SourceLocation location();
}

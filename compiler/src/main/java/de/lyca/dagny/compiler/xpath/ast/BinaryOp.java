// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

public enum BinaryOp {
    OR,
    AND,
    // General comparisons
    EQ,
    NE,
    LT,
    LE,
    GT,
    GE,
    // Value comparisons
    EQ_V,
    NE_V,
    LT_V,
    LE_V,
    GT_V,
    GE_V,
    // Node comparisons
    IS,
    NODE_BEFORE,
    NODE_AFTER,
    // String concat
    CONCAT,
    // Range
    TO,
    // Arithmetic
    PLUS,
    MINUS,
    MULTIPLY,
    DIV,
    IDIV,
    MOD,
    // Set operations
    UNION,
    INTERSECT,
    EXCEPT,
    // Simple map
    BANG
}

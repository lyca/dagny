// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

/**
 * Sealed marker interface for the four W3C XDM numeric atomic types:
 * {@link IntegerItem} ({@code xs:integer}), {@link DecimalValue} ({@code xs:decimal}),
 * {@link FloatValue} ({@code xs:float}), and {@link DoubleValue} ({@code xs:double}).
 */
public sealed interface NumericItem extends AtomicItem
        permits IntegerItem, DecimalValue, FloatValue, DoubleValue {
}

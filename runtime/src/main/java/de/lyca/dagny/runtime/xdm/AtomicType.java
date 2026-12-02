// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

/**
 * Primitive XML Schema and XDM atomic types.
 */
public enum AtomicType {
    STRING,
    BOOLEAN,
    INTEGER,
    DECIMAL,
    DOUBLE,
    FLOAT,
    DATE_TIME,
    DATE,
    TIME,
    DURATION,
    DAY_TIME_DURATION,
    YEAR_MONTH_DURATION,
    G_YEAR_MONTH,
    G_YEAR,
    G_MONTH_DAY,
    G_DAY,
    G_MONTH,
    HEX_BINARY,
    BASE64_BINARY,
    ANY_URI,
    QNAME,
    UNTYPED_ATOMIC
}

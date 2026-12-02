// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

import java.util.Objects;

/**
 * Represents an XPath 3.1 SingleType target for {@code cast as} and {@code castable as}.
 */
public record SingleType(String targetType, boolean allowsEmpty) {
    public SingleType {
        Objects.requireNonNull(targetType, "targetType must not be null");
    }
}

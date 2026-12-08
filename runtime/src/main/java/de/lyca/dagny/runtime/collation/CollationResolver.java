// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.collation;

import java.net.URI;

/**
 * Functional hook for resolving processor- or execution-specific collation URIs
 * per {@link de.lyca.dagny.runtime.transform.Controller} or compilation scope.
 */
@FunctionalInterface
public interface CollationResolver {

    /**
     * Resolves the given collation URI to a {@link Collation}, or returns {@code null}
     * if this resolver does not handle the URI.
     */
    Collation resolve(URI uri);
}

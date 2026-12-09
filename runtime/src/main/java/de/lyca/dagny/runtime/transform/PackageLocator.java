// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Immutable handle to a factory-scoped package registry snapshot carried through
 * {@link Executable} and {@link Controller} for runtime {@code fn:transform()} package resolution
 * without coupling {@code :runtime} to {@code :compiler}.
 */
public interface PackageLocator {
    PackageLocator EMPTY = new PackageLocator() {};
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.loader;

/**
 * Filter that determines whether whitespace text nodes should be stripped
 * for an element matching a given namespace URI and local name.
 */
@FunctionalInterface
public interface WhitespaceFilter {
    boolean shouldStrip(String uri, String localName);
}

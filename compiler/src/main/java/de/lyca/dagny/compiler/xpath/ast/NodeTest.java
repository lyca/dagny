// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

/**
 * Marker interface for XPath node tests (name tests, kind tests, wildcards).
 */
public sealed interface NodeTest permits NameTest, WildcardTest, KindTest {
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

public record NameTest(String prefix, String localName, String uri) implements NodeTest {
    public NameTest(String prefix, String localName) {
        this(prefix, localName, null);
    }
}

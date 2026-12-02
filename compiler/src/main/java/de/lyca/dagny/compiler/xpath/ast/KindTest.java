// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xpath.ast;

public record KindTest(byte kind, String name, String typeName, KindTest elementTest, boolean isSchema) implements NodeTest {
    public KindTest(byte kind) {
        this(kind, null, null, null, false);
    }

    public KindTest(byte kind, String name, String typeName) {
        this(kind, name, typeName, null, false);
    }

    public KindTest(byte kind, String name, String typeName, boolean isSchema) {
        this(kind, name, typeName, null, isSchema);
    }

    public KindTest(byte kind, KindTest elementTest) {
        this(kind,
                elementTest != null ? elementTest.name() : null,
                elementTest != null ? elementTest.typeName() : null,
                elementTest,
                elementTest != null && elementTest.isSchema());
    }
}

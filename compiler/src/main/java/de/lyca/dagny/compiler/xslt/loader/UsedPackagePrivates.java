// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.loader;

import java.util.HashSet;
import java.util.Set;

public record UsedPackagePrivates(
        Set<String> functions,
        Set<String> templates,
        Set<String> variables,
        Set<String> attributeSets
) {
    public UsedPackagePrivates() {
        this(new HashSet<>(), new HashSet<>(), new HashSet<>(), new HashSet<>());
    }
}

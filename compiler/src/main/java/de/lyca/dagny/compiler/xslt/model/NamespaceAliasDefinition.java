// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.model;

public record NamespaceAliasDefinition(
        String stylesheetPrefix,
        String resultPrefix,
        String stylesheetUri,
        String resultUri,
        int importPrecedence
) {}

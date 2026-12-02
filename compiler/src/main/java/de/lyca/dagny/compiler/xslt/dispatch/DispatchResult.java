// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.compiler.xslt.dispatch;

import de.lyca.dagny.compiler.xslt.model.TemplateRule;

/**
 * Result of template dispatch resolution for an XDM node.
 */
public record DispatchResult(TemplateRule rule, BuiltInAction builtInAction) {

    public boolean isBuiltIn() {
        return rule == null;
    }

    public static DispatchResult userRule(TemplateRule rule) {
        return new DispatchResult(rule, null);
    }

    public static DispatchResult builtIn(BuiltInAction action) {
        return new DispatchResult(null, action);
    }

    public enum BuiltInAction {
        APPLY_TEMPLATES_CHILDREN,
        VALUE_OF_STRING,
        NO_OP
    }
}

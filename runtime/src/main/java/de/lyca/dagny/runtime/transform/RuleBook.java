// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import java.util.List;

/**
 * Dispatch table and rule lookup registry for templates in a stylesheet.
 */
public interface RuleBook {

    /**
     * Returns the ordered list of template rules matching the requested mode.
     *
     * @param mode the mode name, or "#default" / "#unnamed"
     * @return the template rules registered for this mode
     */
    List<TemplateRule> rulesForMode(String mode);

    /**
     * Returns an empty, immutable RuleBook.
     */
    static RuleBook empty() {
        return mode -> List.of();
    }
}

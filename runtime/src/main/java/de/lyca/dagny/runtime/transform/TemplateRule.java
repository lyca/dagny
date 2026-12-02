// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Common runtime interface for compiled or interpreted XSLT template rules.
 */
public interface TemplateRule {

    /**
     * Optional QName or symbol identifying this template rule.
     */
    String name();

    /**
     * The mode in which this rule applies, or "#default" / "#all".
     */
    String mode();

    /**
     * The static priority assigned to this rule.
     */
    double priority();

    /**
     * Import precedence of the defining stylesheet module.
     */
    int importPrecedence();

    /**
     * Minimum import precedence this rule considers.
     */
    int minImportPrecedence();

    /**
     * Unique declaration order index within the stylesheet.
     */
    int declarationId();
}

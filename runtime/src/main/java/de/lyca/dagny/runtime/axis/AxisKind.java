// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.axis;

/**
 * The 13 XPath axes in the runtime module.
 */
public enum AxisKind {
    CHILD,
    DESCENDANT,
    ATTRIBUTE,
    SELF,
    DESCENDANT_OR_SELF,
    FOLLOWING_SIBLING,
    FOLLOWING,
    NAMESPACE,
    PARENT,
    ANCESTOR,
    PRECEDING_SIBLING,
    PRECEDING,
    ANCESTOR_OR_SELF
}

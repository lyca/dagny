// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

/**
 * Callback notified whenever {@code <xsl:message>} emits a message during transformation.
 */
@FunctionalInterface
public interface MessageListener {
    void onMessage(String message);
}

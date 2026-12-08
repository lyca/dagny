// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;

/**
 * Exception raised during XDM evaluation, coercion, or casting.
 */
public class XdmException extends DynamicError {

    public XdmException(String errorCode, String message) {
        super(errorCode, message);
    }

    public XdmException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}

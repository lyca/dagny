// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Represents an XSLT or XPath static error (XTSE / XPST).
 * Retained for backwards compatibility; prefer {@link StaticError}.
 */
public class XsltStaticError extends StaticError {

    public XsltStaticError(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    public XsltStaticError(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message);
    }

    public XsltStaticError(String errorCode, SourceLocation location, String message) {
        super(errorCode, location, message);
    }

    public XsltStaticError(String errorCode, SourceLocation location, String message, Throwable cause) {
        super(errorCode, location, message, cause);
    }

    public XsltStaticError(String errorCode, String message) {
        super(errorCode, message);
    }

    public XsltStaticError(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}

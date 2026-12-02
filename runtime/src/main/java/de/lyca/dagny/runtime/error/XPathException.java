// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.error;

import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.Sequence;

/**
 * Base sealed exception for XPath 3.1 and XSLT 3.0 errors.
 * Permits only {@link StaticError}, {@link DynamicError}, and {@link TypeError}.
 */
public sealed abstract class XPathException extends XsltException
        permits StaticError, DynamicError, TypeError {

    protected XPathException(StructuredQName code, SourceLocation location, String message, Sequence errorObject, Throwable cause) {
        super(code, location, message, errorObject, cause);
    }

    protected XPathException(StructuredQName code, SourceLocation location, String message) {
        super(code, location, message, EmptySequence.INSTANCE, null);
    }

    protected XPathException(String errorCode, SourceLocation location, String message) {
        super(StructuredQName.fromErrorCode(errorCode), location, message, EmptySequence.INSTANCE, null);
    }

    protected XPathException(String errorCode, String message) {
        super(errorCode, message);
    }

    protected XPathException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}

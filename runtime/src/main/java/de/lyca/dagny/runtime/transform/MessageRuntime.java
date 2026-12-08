// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

/**
 * Runtime helper for xsl:message and xsl:assert processing.
 */
public final class MessageRuntime {
    private MessageRuntime() {}

    public static String formatSequence(Sequence seq) {
        return formatSequence(seq, " ");
    }

    public static String formatSequence(Sequence seq, String separator) {
        if (seq == null || seq.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item itm = it.next();
            if (!first && separator != null) sb.append(separator);
            first = false;
            if (itm != null) {
                try {
                    sb.append(itm.stringValue());
                } catch (Exception e) {
                    sb.append(itm.toString());
                }
            }
        }
        return sb.toString();
    }

    public static String combineMessage(String selectMsg, String bodyMsg) {
        if (selectMsg != null && !selectMsg.isEmpty() && bodyMsg != null && !bodyMsg.isEmpty()) {
            return selectMsg + bodyMsg;
        }
        return selectMsg != null && !selectMsg.isEmpty() ? selectMsg : (bodyMsg != null ? bodyMsg : "");
    }

    public static void emitMessage(Controller controller, String message, String terminate, String errorCode) {
        String trimmedTerm = terminate != null ? terminate.trim() : "";
        if (!trimmedTerm.isEmpty() && !trimmedTerm.equalsIgnoreCase("yes") && !trimmedTerm.equalsIgnoreCase("no")
                && !trimmedTerm.equalsIgnoreCase("true") && !trimmedTerm.equalsIgnoreCase("false")
                && !trimmedTerm.equals("1") && !trimmedTerm.equals("0")) {
            throw new XsltDynamicError("XTDE0030", "Invalid boolean value for terminate attribute on xsl:message: " + terminate);
        }
        boolean term = "yes".equalsIgnoreCase(trimmedTerm) || "true".equalsIgnoreCase(trimmedTerm) || "1".equals(trimmedTerm);
        MessageListener listener = controller != null ? controller.messageListener() : null;
        if (listener != null) {
            listener.onMessage(message != null ? message : "");
        }
        if (term) {
            String code = errorCode != null && !errorCode.isBlank() ? errorCode.trim() : "XTMM9000";
            if (!isValidQNameOrEQName(code)) {
                code = "XTMM9000";
            }
            throw new XsltDynamicError(code, message != null ? message : "Transformation terminated by xsl:message");
        }
    }

    public static void executeAssert(Controller controller, boolean testResult, String message, String errorCode) {
        if (!controller.assertionsEnabled()) return;
        if (!testResult) {
            String code = errorCode != null && !errorCode.isBlank() ? errorCode.trim() : "XTMM9001";
            if (!isValidQNameOrEQName(code)) {
                code = "XTMM9001";
            }
            throw new XsltDynamicError(code, message != null ? message : "Assertion failed");
        }
    }

    public static boolean isValidQNameOrEQName(String s) {
        if (s == null || s.isBlank()) return false;
        s = s.trim();
        if (s.startsWith("Q{")) {
            int close = s.indexOf('}');
            if (close < 0) return false;
            String local = s.substring(close + 1);
            return isValidNCName(local);
        }
        int colon = s.indexOf(':');
        if (colon < 0) {
            return isValidNCName(s);
        }
        return isValidNCName(s.substring(0, colon)) && isValidNCName(s.substring(colon + 1));
    }

    public static boolean isValidNCName(String s) {
        if (s == null || s.isEmpty()) return false;
        if (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_') return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_' && c != '-' && c != '.') return false;
        }
        return true;
    }

    public static void enterMessage(Controller ctrl) {
        if (ctrl != null) ctrl.setMessageDepth(ctrl.messageDepth() + 1);
    }

    public static void exitMessage(Controller ctrl) {
        if (ctrl != null) ctrl.setMessageDepth(Math.max(0, ctrl.messageDepth() - 1));
    }

    public static boolean isInMessage(Controller ctrl) {
        return ctrl != null && ctrl.messageDepth() > 0;
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.SourceLocationResolver;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

/**
 * Helper binding XSLT 3.0 catch error variables ({@code $err:*}) and matching catch error codes.
 */
final class TransformErrorHelper {

    private TransformErrorHelper() {}

    static String bindErrorVariables(Throwable t, Controller ctrl) {
        String msg = t != null ? t.getMessage() : "";
        if (msg == null) msg = "";
        String desc = msg;
        Sequence errVal = Sequence.empty();
        Sequence errMod = Sequence.empty();
        Sequence errLine = Sequence.empty();
        Sequence errCol = Sequence.empty();

        StructuredQName sqn;
        if (t instanceof XsltException xe) {
            sqn = xe.code() != null ? xe.code() : StructuredQName.fromErrorCode(xe.errorCode());
            if (xe.errorObject() != null && !xe.errorObject().isEmpty()) errVal = xe.errorObject();
            if (xe.location() != null && xe.location().isKnown()) {
                if (xe.location().moduleUri() != null && !xe.location().moduleUri().isEmpty()) {
                    errMod = Sequence.of(StringValue.of(xe.location().moduleUri()));
                }
                if (xe.location().line() >= 0) errLine = Sequence.of(IntegerValue.of(xe.location().line()));
                if (xe.location().column() >= 0) errCol = Sequence.of(IntegerValue.of(xe.location().column()));
            }
            desc = stripCodePrefix(t.getMessage(), sqn);
        } else if (t instanceof XPathException xpe) {
            sqn = StructuredQName.fromErrorCode(xpe.errorCode());
            desc = stripCodePrefix(t.getMessage(), sqn);
        } else {
            String candidateCode = null;
            int colonIdx = msg.indexOf(':');
            if (colonIdx > 0) {
                String c = msg.substring(0, colonIdx).trim();
                if (!c.contains(" ") && c.length() < 50) {
                    candidateCode = c;
                    desc = msg.substring(colonIdx + 1).trim();
                }
            }
            sqn = candidateCode != null ? StructuredQName.fromErrorCode(candidateCode) : StructuredQName.fromErrorCode("FOER0000");
        }

        if (errMod.isEmpty() || errLine.isEmpty() || errCol.isEmpty()) {
            CompiledStylesheet activeStylesheet = ctrl != null ? ctrl.activeCompiledStylesheet() : null;
            Class<?> activeClass = activeStylesheet != null ? activeStylesheet.getClass() : null;
            Throwable cur = t;
            while (cur != null) {
                for (StackTraceElement ste : cur.getStackTrace()) {
                    String cn = ste.getClassName();
                    String fn = ste.getFileName();
                    int ln = ste.getLineNumber();
                    boolean isGenerated = SourceLocationResolver.isGeneratedStylesheetClassName(cn);
                    boolean isXsltFile = fn != null && (fn.endsWith(".xsl") || fn.endsWith(".xslt") || fn.endsWith(".xml"));
                    if (isGenerated || isXsltFile) {
                        if (activeClass != null && cn.equals(activeClass.getName()) && ln > 0) {
                            SourceLocation mapped = SourceLocationResolver.resolveFromClass(activeClass, ste.getMethodName(), ln);
                            if (mapped != null && mapped.isKnown()) {
                                if (errMod.isEmpty() && mapped.moduleUri() != null && !mapped.moduleUri().isEmpty()) {
                                    errMod = Sequence.of(StringValue.of(mapped.moduleUri()));
                                }
                                if (errLine.isEmpty() && mapped.line() > 0) {
                                    errLine = Sequence.of(IntegerValue.of(mapped.line()));
                                }
                                if (errCol.isEmpty() && mapped.column() >= 0) {
                                    errCol = Sequence.of(IntegerValue.of(mapped.column()));
                                }
                                if (!errLine.isEmpty()) break;
                            }
                        }
                        if (errMod.isEmpty()) {
                            String mod = SourceLocationResolver.resolveModuleUri(fn);
                            if (mod != null && !mod.isEmpty()) {
                                errMod = Sequence.of(StringValue.of(mod));
                            }
                        }
                        if (errLine.isEmpty() && ln > 0) {
                            errLine = Sequence.of(IntegerValue.of(ln));
                        }
                        if (!errLine.isEmpty()) break;
                    }
                }
                if (!errMod.isEmpty() && !errLine.isEmpty() && !errCol.isEmpty()) break;
                cur = cur.getCause();
            }
        }
        if (errLine.isEmpty() || errMod.isEmpty() || errCol.isEmpty()) {
            SourceLocation stackLoc = SourceLocationResolver.resolveFromStack();
            if (stackLoc.isKnown()) {
                if (errLine.isEmpty() && stackLoc.line() > 0) {
                    errLine = Sequence.of(IntegerValue.of(stackLoc.line()));
                }
                if (errMod.isEmpty() && stackLoc.moduleUri() != null && !stackLoc.moduleUri().isEmpty()) {
                    errMod = Sequence.of(StringValue.of(stackLoc.moduleUri()));
                }
                if (errCol.isEmpty() && stackLoc.column() >= 0) {
                    errCol = Sequence.of(IntegerValue.of(stackLoc.column()));
                }
            }
        }
        if (errMod.isEmpty() && ctrl != null && ctrl.activeCompiledStylesheet() != null) {
            String base = ctrl.activeCompiledStylesheet().baseUri();
            if (base != null && !base.isEmpty()) {
                errMod = Sequence.of(StringValue.of(base));
            }
        }

        QNameValue qname = sqn.toQNameValue();
        Sequence qnameSeq = Sequence.of(qname);
        Sequence descSeq = Sequence.of(StringValue.of(desc != null ? desc : ""));
        for (String pfx : new String[]{"err:", "Q{http://www.w3.org/2005/xqt-errors}", ""}) {
            ctrl.bindVariable(pfx + "code", qnameSeq);
            ctrl.bindVariable(pfx + "description", descSeq);
            ctrl.bindVariable(pfx + "value", errVal);
            ctrl.bindVariable(pfx + "module", errMod);
            ctrl.bindVariable(pfx + "line-number", errLine);
            ctrl.bindVariable(pfx + "column-number", errCol);
            ctrl.bindVariable(pfx + "additional", Sequence.empty());
        }
        return qname.toEQName();
    }

    private static String stripCodePrefix(String desc, StructuredQName sqn) {
        String rawCode = sqn != null ? sqn.localName() : null;
        if (desc != null && rawCode != null) {
            if (desc.startsWith("[" + rawCode + "] ")) {
                return desc.substring(rawCode.length() + 3).trim();
            } else if (desc.startsWith(rawCode + ": ")) {
                return desc.substring(rawCode.length() + 2).trim();
            } else if (desc.contains("[" + rawCode + "] ")) {
                int idx = desc.indexOf("[" + rawCode + "] ");
                return desc.substring(idx + rawCode.length() + 3).trim();
            }
        }
        return desc;
    }

    static boolean matchesErrorCode(String errorCode, String errorsPattern) {
        if (errorsPattern == null || errorsPattern.isEmpty() || "*".equals(errorsPattern.trim())) return true;
        String errUri = "";
        String errLocal = errorCode != null ? errorCode : "";
        if (errorCode != null) {
            if (errorCode.startsWith("Q{") && errorCode.contains("}")) {
                int closeIdx = errorCode.indexOf('}');
                errUri = errorCode.substring(2, closeIdx);
                errLocal = errorCode.substring(closeIdx + 1);
            } else if (errorCode.contains(":")) {
                int colonIdx = errorCode.indexOf(':');
                String pfx = errorCode.substring(0, colonIdx);
                errLocal = errorCode.substring(colonIdx + 1);
                errUri = "err".equals(pfx) ? "http://www.w3.org/2005/xqt-errors" : "";
            }
        }

        for (String pat : errorsPattern.split("\\s+")) {
            if ("*".equals(pat)) return true;
            if (pat.startsWith("*:") && pat.substring(2).equals(errLocal)) return true;
            if (pat.startsWith("Q{") && pat.contains("}")) {
                int closeIdx = pat.indexOf('}');
                String patUri = pat.substring(2, closeIdx);
                String patLocal = pat.substring(closeIdx + 1);
                if (patUri.equals(errUri) && ("*".equals(patLocal) || patLocal.equals(errLocal))) {
                    return true;
                }
            } else if (pat.contains(":")) {
                int colonIdx = pat.indexOf(':');
                String patPfx = pat.substring(0, colonIdx);
                String patLocal = pat.substring(colonIdx + 1);
                String patUri = "err".equals(patPfx) ? "http://www.w3.org/2005/xqt-errors" : "";
                if (patUri.equals(errUri) && ("*".equals(patLocal) || patLocal.equals(errLocal))) {
                    return true;
                }
            } else {
                if (errUri.isEmpty() && pat.equals(errLocal)) {
                    return true;
                }
            }
        }
        return false;
    }
}

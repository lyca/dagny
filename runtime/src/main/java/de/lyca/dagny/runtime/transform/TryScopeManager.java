package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.xdm.Item;

import java.io.StringWriter;

/**
 * Handles transactional xsl:try scope execution, output buffering,
 * commit, and rollback for Controller.
 */
public final class TryScopeManager {

    private TryScopeManager() {}

    public static XmlSerializer enterTryScope(Controller ctrl, XmlSerializer current, boolean rollbackOutput) {
        StringWriter sw = null;
        XmlSerializer bufferSer = null;
        if (rollbackOutput) {
            sw = new StringWriter();
            OutputProperties p = current != null && current.getProperties() != null
                    ? current.getProperties()
                    : (ctrl.serializer() != null && ctrl.serializer().getProperties() != null
                            ? ctrl.serializer().getProperties()
                            : OutputProperties.DEFAULT);
            OutputProperties sanitized = new OutputProperties(
                    p.method(), p.byteOrderMark(), p.cdataSectionElements(), p.doctypePublic(), p.doctypeSystem(),
                    p.encoding(), p.indent(), p.mediaType(), true, "omit", p.version(),
                    p.characterMaps(), p.escapeUriAttributes(), p.isMethodExplicit(), p.includeContentType(),
                    p.htmlVersion(), p.allowDuplicateNames()
            );
            boolean hasAs = current instanceof CaptureSerializer cs && cs.hasAsType();
            boolean replayMode = !(current instanceof CaptureSerializer cs) || cs.isReplayMode();
            bufferSer = new CaptureSerializer(sw, hasAs, sanitized, current, replayMode);
        }

        int mutations = current != null ? current.contentMutationCount() : 0;
        TryScope scope = new TryScope(
                rollbackOutput,
                current,
                sw,
                bufferSer,
                ctrl.captureStackSnapshot(),
                mutations
        );
        ctrl.tryScopeStack().push(scope);
        ctrl.pushScope();

        return rollbackOutput ? bufferSer : current;
    }

    public static XmlSerializer enterTryScope(Controller ctrl, XmlSerializer current) {
        return enterTryScope(ctrl, current, true);
    }

    public static XmlSerializer commitTryScope(Controller ctrl) {
        if (ctrl.tryScopeStack().isEmpty()) {
            return ctrl.serializer();
        }
        TryScope scope = ctrl.tryScopeStack().pop();
        ctrl.popScope();

        if (scope.rollbackOutput() && scope.bufferSerializer() instanceof CaptureSerializer bufCs && scope.origSerializer() != null) {
            if (bufCs.isReplayMode()) {
                bufCs.replayTo(scope.origSerializer());
            } else if (scope.origSerializer() instanceof CaptureSerializer origCs) {
                for (Item itm : bufCs.getCapturedItems()) {
                    origCs.recordItem(itm);
                }
            } else {
                bufCs.emitComplexContent(scope.origSerializer());
            }
        }

        if (!ctrl.tryScopeStack().isEmpty()) {
            ctrl.tryScopeStack().peek().openedResultDocuments().addAll(scope.openedResultDocuments());
        }

        return scope.origSerializer();
    }

    public static XmlSerializer rollbackTryScope(Controller ctrl, Throwable t) {
        if (ctrl.tryScopeStack().isEmpty()) {
            return ctrl.serializer();
        }
        TryScope scope = ctrl.tryScopeStack().pop();

        if (!scope.rollbackOutput()
                && scope.origSerializer() != null
                && scope.origSerializer().contentMutationCount() > scope.mutationCountSnapshot()) {
            throw new XsltDynamicError("XTDE3530",
                    "Cannot recover state of result tree in xsl:try because rollback-output is disabled and output was written");
        }

        ctrl.restoreStackSnapshot(scope.stackSnapshot());

        if (scope.rollbackOutput()) {
            ResultDocumentHandler handler = ctrl.resultDocumentHandler();
            if (handler != null) {
                for (String href : scope.openedResultDocuments()) {
                    try {
                        handler.discardResultDocument(href);
                    } catch (Exception ignored) {}
                }
            }
        } else {
            if (!ctrl.tryScopeStack().isEmpty()) {
                ctrl.tryScopeStack().peek().openedResultDocuments().addAll(scope.openedResultDocuments());
            }
        }

        ctrl.pushScope();
        return scope.origSerializer();
    }
}

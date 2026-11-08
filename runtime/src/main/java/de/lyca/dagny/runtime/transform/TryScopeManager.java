package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.serializer.OutputProperties;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

/**
 * Handles transactional xsl:try scope execution, output buffering,
 * commit, and rollback for Controller.
 */
public final class TryScopeManager {

    private TryScopeManager() {}

    public static XmlSerializer enterTryScope(Controller ctrl, XmlSerializer current, boolean rollbackOutput) {
        java.io.StringWriter sw = null;
        XmlSerializer bufferSer = null;
        if (rollbackOutput) {
            sw = new java.io.StringWriter();
            OutputProperties p = current != null && current.getProperties() != null
                    ? current.getProperties()
                    : (ctrl.serializer() != null && ctrl.serializer().getProperties() != null
                            ? ctrl.serializer().getProperties()
                            : OutputProperties.DEFAULT);
            OutputProperties sanitized = new OutputProperties(
                    p.method(), p.byteOrderMark(), p.cdataSectionElements(), p.doctypePublic(), p.doctypeSystem(),
                    p.encoding(), p.indent(), p.mediaType(), true, p.standalone(), p.version(),
                    p.characterMaps(), p.escapeUriAttributes(), p.isMethodExplicit(), p.includeContentType(),
                    p.htmlVersion(), p.allowDuplicateNames()
            );
            if (current instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer cs) {
                bufferSer = new de.lyca.dagny.runtime.serializer.CaptureSerializer(sw, cs.hasAsType(), sanitized);
            } else {
                bufferSer = new XmlSerializer(sw, sanitized);
            }
        }

        int mutations = current != null ? current.contentMutationCount() : 0;
        TryScope scope = new TryScope(
                rollbackOutput,
                current,
                sw,
                bufferSer,
                ctrl.frameCount(),
                ctrl.serializerStack().size(),
                ctrl.resultDocUriStack().size(),
                ctrl.baseUriStack().size(),
                ctrl.defaultCollationStack().size(),
                ctrl.temporaryOutputDepth(),
                ctrl.messageDepth(),
                ctrl.primaryWrittenByResultDoc(),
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

        if (scope.rollbackOutput() && scope.bufferSerializer() != null && scope.origSerializer() != null) {
            if (scope.origSerializer() instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer origCs && scope.bufferSerializer() instanceof de.lyca.dagny.runtime.serializer.CaptureSerializer bufCs) {
                for (de.lyca.dagny.runtime.xdm.Item itm : bufCs.getCapturedItems()) {
                    origCs.recordItem(itm);
                }
            } else if (scope.bufferWriter() != null) {
                String bufferedText = scope.bufferWriter().toString();
                if (!bufferedText.isEmpty()) {
                    scope.origSerializer().characters(bufferedText, true);
                }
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

        while (ctrl.frameCount() > scope.frameDepth()) {
            ctrl.popFrame();
        }
        while (ctrl.serializerStack().size() > scope.serializerStackDepth()) {
            ctrl.serializerStack().pop();
        }
        while (ctrl.resultDocUriStack().size() > scope.resultDocUriStackDepth()) {
            ctrl.resultDocUriStack().pop();
        }
        while (ctrl.baseUriStack().size() > scope.baseUriStackDepth()) {
            ctrl.baseUriStack().pop();
        }
        while (ctrl.defaultCollationStack().size() > scope.defaultCollationStackDepth()) {
            ctrl.defaultCollationStack().pop();
        }
        ctrl.setTemporaryOutputDepth(scope.temporaryOutputDepth());
        ctrl.setMessageDepth(scope.messageDepth());
        ctrl.setPrimaryWrittenByResultDoc(scope.primaryWrittenByResultDoc());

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

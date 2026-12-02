// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.SequenceTypeParser;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static de.lyca.dagny.runtime.transform.TransformRuntime.getController;

/**
 * Helper class handling template frame push/pop, import/next-match precedence validation,
 * and template return sequence coercion for TransformRuntime.
 */
public final class RuntimeTemplateHelper {

    private static final Map<String, SequenceType> SEQUENCE_TYPE_CACHE = new ConcurrentHashMap<>();

    private RuntimeTemplateHelper() {}

    public static void enterTemplate(Controller controller, int contextNode, int precedence, int minPrecedence, int ruleRank, int declId, double priority, String asTypeStr) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.frameCount() > 5000) {
            throw new XsltDynamicError("XTDE0640", "Exceeded maximum template recursion depth (circular dependency detected)");
        }
        int effPrec = !ctrl.precedenceStack().isEmpty() ? ctrl.precedenceStack().peek() : precedence;
        int effMinPrec = !ctrl.minPrecedenceStack().isEmpty() ? ctrl.minPrecedenceStack().peek() : minPrecedence;
        int effRank = !ctrl.ruleRankStack().isEmpty() ? ctrl.ruleRankStack().peek() : -1;
        int effDeclId = !ctrl.declarationIdStack().isEmpty() ? ctrl.declarationIdStack().peek() : declId;
        double effPriority = !ctrl.priorityStack().isEmpty() ? ctrl.priorityStack().peek() : priority;
        int effNode = !ctrl.templateContextNodeStack().isEmpty() ? ctrl.templateContextNodeStack().peek() : -1;

        ctrl.precedenceStack().push(ruleRank >= 0 ? precedence : effPrec);
        ctrl.minPrecedenceStack().push(ruleRank >= 0 ? minPrecedence : effMinPrec);
        ctrl.ruleRankStack().push(ruleRank >= 0 ? ruleRank : effRank);
        ctrl.declarationIdStack().push(ruleRank >= 0 ? declId : effDeclId);
        ctrl.priorityStack().push(ruleRank >= 0 ? priority : effPriority);
        ctrl.templateContextNodeStack().push(ruleRank >= 0 ? contextNode : effNode);
        ctrl.focusResetStack().push(ruleRank >= 0 ? false : (!ctrl.focusResetStack().isEmpty() ? ctrl.focusResetStack().peek() : false));
        ctrl.pushMergeContext(Controller.MergeGroup.ABSENT);
        ctrl.pushGroupingContext(ruleRank >= 0
                ? Controller.GroupingContext.ABSENT
                : (!ctrl.groupingStack().isEmpty() ? ctrl.groupingStack().peek() : Controller.GroupingContext.ABSENT));
        ctrl.pushTemplateFrame(16);
        Deque<Map<String, Sequence>> pendingStack = ctrl.pendingParamsStack();
        if (!pendingStack.isEmpty()) {
            for (Map.Entry<String, Sequence> e : pendingStack.peek().entrySet()) {
                ctrl.currentFrame().setParam(e.getKey(), e.getValue());
            }
        }
        pendingStack.push(new HashMap<>());
        SequenceType asType = (asTypeStr != null && !asTypeStr.isBlank())
                ? SEQUENCE_TYPE_CACHE.computeIfAbsent(asTypeStr.trim(), SequenceTypeParser::parse)
                : null;
        ctrl.templateFrameStack().push(new TemplateFrame(asType, asType != null ? new ArrayList<>() : null));
    }

    public static void validateApplyImportsContext(Controller controller, int contextNode) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.isFocusReset()) {
            throw new XsltDynamicError("XTDE0560", "Context item is absent for xsl:apply-imports");
        }
        int currentRank = !ctrl.ruleRankStack().isEmpty() ? ctrl.ruleRankStack().peek() : -1;
        if (currentRank < 0) {
            throw new XsltDynamicError("XTDE0560", "No current template rule found for xsl:apply-imports");
        }
        int expectedNode = !ctrl.templateContextNodeStack().isEmpty() ? ctrl.templateContextNodeStack().peek() : -1;
        if (expectedNode != -1 && contextNode != expectedNode) {
            throw new XsltDynamicError("XTDE0560", "Context item for xsl:apply-imports (" + contextNode + ") is not the same as the context item for current template rule (" + expectedNode + ")");
        }
    }

    public static void validateNextMatchContext(Controller controller, int contextNode) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.isFocusReset()) {
            throw new XsltDynamicError("XTDE0560", "Context item is absent for xsl:next-match");
        }
        int currentRank = !ctrl.ruleRankStack().isEmpty() ? ctrl.ruleRankStack().peek() : -1;
        if (currentRank < 0) {
            throw new XsltDynamicError("XTDE0560", "No current template rule found for xsl:next-match");
        }
        int expectedNode = !ctrl.templateContextNodeStack().isEmpty() ? ctrl.templateContextNodeStack().peek() : -1;
        if (expectedNode != -1 && contextNode != expectedNode) {
            throw new XsltDynamicError("XTDE0560", "Context item for xsl:next-match (" + contextNode + ") is not the same as the context item for current template rule (" + expectedNode + ")");
        }
    }

    public static void exitTemplate(Controller controller, XmlSerializer serializer) {
        Controller ctrl = controller != null ? controller : getController();
        if (!ctrl.templateContextNodeStack().isEmpty()) ctrl.templateContextNodeStack().pop();
        if (!ctrl.focusResetStack().isEmpty()) ctrl.focusResetStack().pop();
        TemplateFrame frame = !ctrl.templateFrameStack().isEmpty() ? ctrl.templateFrameStack().pop() : null;
        if (!ctrl.precedenceStack().isEmpty()) ctrl.precedenceStack().pop();
        if (!ctrl.minPrecedenceStack().isEmpty()) ctrl.minPrecedenceStack().pop();
        if (!ctrl.ruleRankStack().isEmpty()) ctrl.ruleRankStack().pop();
        if (!ctrl.declarationIdStack().isEmpty()) ctrl.declarationIdStack().pop();
        if (!ctrl.priorityStack().isEmpty()) ctrl.priorityStack().pop();
        ctrl.popMergeContext();
        ctrl.popGroupingContext();
        ctrl.popFrame();
        if (!ctrl.pendingParamsStack().isEmpty()) {
            ctrl.pendingParamsStack().pop();
        }

        if (frame != null && frame.asType() != null) {
            List<Item> items = frame.outputItems();
            Sequence result = items != null ? Sequence.of(items.toArray(Item[]::new)) : Sequence.empty();
            SequenceType st = frame.asType();
            Sequence coerced = TypeValidator.validateAndCoerceTemplateReturn("template return", result, st);
            List<Item> itemsToPropagate = new ArrayList<>();
            SequenceIterator it = coerced.iterate();
            while (it.hasNext()) {
                itemsToPropagate.add(it.next());
            }
            boolean propagated = false;
            if (!(serializer instanceof CaptureSerializer)) {
                Deque<TemplateFrame> frameStack = ctrl.templateFrameStack();
                if (!frameStack.isEmpty()) {
                    for (TemplateFrame parentFrame : frameStack) {
                        if (parentFrame != null) {
                            if (parentFrame.barrier()) break;
                            if (parentFrame.outputItems() != null) {
                                parentFrame.outputItems().addAll(itemsToPropagate);
                                if (frame.hasDoe()) parentFrame.setHasDoe(true);
                                propagated = true;
                                break;
                            }
                        }
                    }
                }
            }
            if (!propagated && serializer != null) {
                if (serializer instanceof CaptureSerializer cs) {
                    cs.recordSequence(coerced);
                } else {
                    for (Item itm : itemsToPropagate) {
                        boolean doe = (itm instanceof DoeStringValue) || (frame != null && frame.hasDoe());
                        if (doe && (!(itm instanceof NodeItem ni) || ni.nodeKind() == NodeKind.TEXT)) {
                            serializer.characters(itm.stringValue(), true);
                            serializer.resetAtomicState();
                        } else {
                            CopyRuntime.emitSequenceItem(itm, serializer);
                        }
                    }
                }
            }
        }
    }

    public static void abortTemplate(Controller controller) {
        Controller ctrl = controller != null ? controller : getController();
        if (!ctrl.templateContextNodeStack().isEmpty()) ctrl.templateContextNodeStack().pop();
        if (!ctrl.focusResetStack().isEmpty()) ctrl.focusResetStack().pop();
        if (!ctrl.templateFrameStack().isEmpty()) ctrl.templateFrameStack().pop();
        if (!ctrl.precedenceStack().isEmpty()) ctrl.precedenceStack().pop();
        if (!ctrl.minPrecedenceStack().isEmpty()) ctrl.minPrecedenceStack().pop();
        if (!ctrl.ruleRankStack().isEmpty()) ctrl.ruleRankStack().pop();
        if (!ctrl.declarationIdStack().isEmpty()) ctrl.declarationIdStack().pop();
        if (!ctrl.priorityStack().isEmpty()) ctrl.priorityStack().pop();
        ctrl.popMergeContext();
        ctrl.popGroupingContext();
        ctrl.popFrame();
        if (!ctrl.pendingParamsStack().isEmpty()) ctrl.pendingParamsStack().pop();
    }

    public static boolean isNextMatchCandidate(int ruleRank, int ruleDeclId, double rulePriority) {
        Controller ctrl = getController();
        int currentRank = !ctrl.ruleRankStack().isEmpty() ? ctrl.ruleRankStack().peek() : -1;
        if (currentRank < 0) return false;
        if (ruleRank <= currentRank) return false;
        int currentDeclId = !ctrl.declarationIdStack().isEmpty() ? ctrl.declarationIdStack().peek() : -1;
        Deque<Double> pStack = ctrl.priorityStack();
        double currentPriority = pStack.isEmpty() ? Double.NEGATIVE_INFINITY : pStack.peek();
        if (ruleDeclId >= 0 && ruleDeclId == currentDeclId && Double.compare(rulePriority, currentPriority) == 0) {
            return false;
        }
        return true;
    }

    public static void raiseMultipleMatchError(String mode, int contextNode) {
        throw new XsltDynamicError("XTDE0540", "Multiple matching template rules with equal priority and precedence in mode " + (mode != null ? mode : "#default"));
    }

    public static void raiseNoMatchError(String mode, int contextNode) {
        throw new XsltDynamicError("XTDE0555", "No matching template rule found for mode " + (mode != null ? mode : "#default") + " and on-no-match='fail'");
    }

    public static void raiseNoCurrentTemplateRuleError() {
        throw new XsltDynamicError("XTDE0560", "No current template rule found for xsl:next-match or xsl:apply-imports");
    }

    public static int getCurrentPrecedence() {
        Deque<Integer> s = getController().precedenceStack();
        return !s.isEmpty() ? s.peek() : -1;
    }

    public static void enterTemplateRuleAbsent() {
        Controller ctrl = getController();
        ctrl.precedenceStack().push(-1);
        ctrl.ruleRankStack().push(-1);
    }

    public static void exitTemplateRuleAbsent() {
        Controller ctrl = getController();
        if (!ctrl.precedenceStack().isEmpty()) ctrl.precedenceStack().pop();
        if (!ctrl.ruleRankStack().isEmpty()) ctrl.ruleRankStack().pop();
    }

    public static int getCurrentMinPrecedence() {
        Deque<Integer> s = getController().minPrecedenceStack();
        return !s.isEmpty() ? s.peek() : 0;
    }

    public static int getCurrentRuleRank() {
        Deque<Integer> s = getController().ruleRankStack();
        return !s.isEmpty() ? s.peek() : -1;
    }

    public static int getCurrentDeclarationId() {
        Deque<Integer> s = getController().declarationIdStack();
        return !s.isEmpty() ? s.peek() : -1;
    }

    public static double getCurrentPriority() {
        Deque<Double> s = getController().priorityStack();
        return !s.isEmpty() ? s.peek() : Double.NEGATIVE_INFINITY;
    }

    public static void recordTemplateItems(Deque<TemplateFrame> templateFrameStack, Sequence seq) {
        if (seq == null || seq.isEmpty()) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) break;
                if (frame.outputItems() != null) {
                    SequenceIterator it = seq.iterate();
                    while (it.hasNext()) frame.outputItems().add(it.next());
                    break;
                }
            }
        }
    }

    public static void recordTemplateItem(Deque<TemplateFrame> templateFrameStack, Item item) {
        if (item == null) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) break;
                if (frame.outputItems() != null) {
                    frame.outputItems().add(item);
                    break;
                }
            }
        }
    }

    public static void recordTemplateText(Deque<TemplateFrame> templateFrameStack, CharSequence text, boolean disableOutputEscaping) {
        if (text == null) return;
        for (TemplateFrame frame : templateFrameStack) {
            if (frame != null) {
                if (frame.barrier()) break;
                if (frame.outputItems() != null) {
                    if (disableOutputEscaping) {
                        frame.setHasDoe(true);
                        if (!frame.outputItems().isEmpty()) {
                            Item last = frame.outputItems().get(frame.outputItems().size() - 1);
                            if (last instanceof DoeStringValue dsv) {
                                frame.outputItems().set(frame.outputItems().size() - 1, DoeStringValue.of(dsv.stringValue() + text.toString()));
                                break;
                            }
                        }
                        frame.outputItems().add(DoeStringValue.of(text.toString()));
                    } else {
                        if (!frame.outputItems().isEmpty()) {
                            Item last = frame.outputItems().get(frame.outputItems().size() - 1);
                            if (last instanceof StringValue sv && !(last instanceof DoeStringValue)) {
                                frame.outputItems().set(frame.outputItems().size() - 1, StringValue.of(sv.stringValue() + text.toString()));
                                break;
                            }
                        }
                        frame.outputItems().add(StringValue.of(text.toString()));
                    }
                    break;
                }
            }
        }
    }

    public static boolean isTemplateReturningSequence(Deque<TemplateFrame> templateFrameStack) {
        if (!templateFrameStack.isEmpty()) {
            TemplateFrame frame = templateFrameStack.peek();
            return frame != null && frame.asType() != null;
        }
        return false;
    }
}

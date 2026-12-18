// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.serializer.CaptureSerializer;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import static de.lyca.dagny.runtime.transform.TransformRuntime.getController;

/**
 * Helper class handling template frame push/pop, import/next-match precedence validation,
 * and template return sequence coercion for TransformRuntime.
 */
public final class RuntimeTemplateHelper {

    private RuntimeTemplateHelper() {}

    public static void enterTemplate(Controller controller, int contextNode, int precedence, int minPrecedence, int ruleRank, int declId, double priority, SequenceType asType) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.frameCount() > 5000) {
            throw new DynamicError("XTDE0640", "Exceeded maximum template recursion depth (circular dependency detected)");
        }
        ControllerExecutionStacks stacks = ctrl.stacks();
        FrameManager fm = ctrl.frameManager();
        if (ruleRank >= 0) {
            stacks.pushPrecedence(precedence);
            stacks.pushMinPrecedence(minPrecedence);
            stacks.pushRuleRank(ruleRank);
            stacks.pushDeclarationId(declId);
            stacks.pushPriority(priority);
            fm.pushTemplateContextNode(contextNode);
            stacks.pushFocusReset(false);
            ctrl.pushMergeContext(Controller.MergeGroup.ABSENT);
            ctrl.pushGroupingContext(Controller.GroupingContext.ABSENT);
        } else {
            stacks.pushPrecedence(stacks.peekPrecedence(precedence));
            stacks.pushMinPrecedence(stacks.peekMinPrecedence(minPrecedence));
            stacks.pushRuleRank(stacks.peekRuleRank(-1));
            stacks.pushDeclarationId(stacks.peekDeclarationId(declId));
            stacks.pushPriority(stacks.peekPriority(priority));
            fm.pushTemplateContextNode(fm.peekTemplateContextNode(-1));
            stacks.pushFocusReset(stacks.isFocusReset());
            ctrl.pushMergeContext(Controller.MergeGroup.ABSENT);
            ctrl.pushGroupingContext(!ctrl.groupingStack().isEmpty() ? ctrl.groupingStack().peek() : Controller.GroupingContext.ABSENT);
        }
        fm.pushTemplateFrame(0);
        Deque<Map<String, Sequence>> pendingStack = fm.pendingParamsStack();
        if (!pendingStack.isEmpty()) {
            Map<String, Sequence> incoming = pendingStack.peek();
            if (!incoming.isEmpty()) {
                Frame current = fm.currentFrame();
                for (Map.Entry<String, Sequence> e : incoming.entrySet()) {
                    current.setParam(e.getKey(), e.getValue());
                }
            }
        }
        pendingStack.push(Collections.emptyMap());
        fm.pushTemplateFrameEntry(asType != null ? new TemplateFrame(asType, new ArrayList<>()) : TemplateFrame.VOID);
    }

    public static void validateApplyImportsContext(Controller controller, int contextNode) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.isFocusReset()) {
            throw new DynamicError("XTDE0560", "Context item is absent for xsl:apply-imports");
        }
        int currentRank = ctrl.stacks().peekRuleRank(-1);
        if (currentRank < 0) {
            throw new DynamicError("XTDE0560", "No current template rule found for xsl:apply-imports");
        }
        int expectedNode = ctrl.frameManager().peekTemplateContextNode(-1);
        if (expectedNode != -1 && contextNode != expectedNode) {
            throw new DynamicError("XTDE0560", "Context item for xsl:apply-imports (" + contextNode + ") is not the same as the context item for current template rule (" + expectedNode + ")");
        }
    }

    public static void validateNextMatchContext(Controller controller, int contextNode) {
        Controller ctrl = controller != null ? controller : getController();
        if (ctrl.isFocusReset()) {
            throw new DynamicError("XTDE0560", "Context item is absent for xsl:next-match");
        }
        int currentRank = ctrl.stacks().peekRuleRank(-1);
        if (currentRank < 0) {
            throw new DynamicError("XTDE0560", "No current template rule found for xsl:next-match");
        }
        int expectedNode = ctrl.frameManager().peekTemplateContextNode(-1);
        if (expectedNode != -1 && contextNode != expectedNode) {
            throw new DynamicError("XTDE0560", "Context item for xsl:next-match (" + contextNode + ") is not the same as the context item for current template rule (" + expectedNode + ")");
        }
    }

    public static void exitTemplate(Controller controller, XmlSerializer serializer) {
        Controller ctrl = controller != null ? controller : getController();
        ControllerExecutionStacks stacks = ctrl.stacks();
        FrameManager fm = ctrl.frameManager();
        fm.popTemplateContextNode();
        stacks.exitFocusReset();
        TemplateFrame frame = fm.popTemplateFrameEntry();
        stacks.popPrecedence();
        stacks.popMinPrecedence();
        stacks.popRuleRank();
        stacks.popDeclarationId();
        stacks.popPriority();
        ctrl.popMergeContext();
        ctrl.popGroupingContext();
        fm.popTemplateFrame();
        if (!fm.pendingParamsStack().isEmpty()) {
            fm.pendingParamsStack().pop();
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
        ControllerExecutionStacks stacks = ctrl.stacks();
        FrameManager fm = ctrl.frameManager();
        fm.popTemplateContextNode();
        stacks.exitFocusReset();
        fm.popTemplateFrameEntry();
        stacks.popPrecedence();
        stacks.popMinPrecedence();
        stacks.popRuleRank();
        stacks.popDeclarationId();
        stacks.popPriority();
        ctrl.popMergeContext();
        ctrl.popGroupingContext();
        fm.popTemplateFrame();
        if (!fm.pendingParamsStack().isEmpty()) fm.pendingParamsStack().pop();
    }

    public static boolean isNextMatchCandidate(Controller controller, int ruleRank, int ruleDeclId, double rulePriority) {
        Controller ctrl = controller != null ? controller : getController();
        ControllerExecutionStacks stacks = ctrl.stacks();
        int currentRank = stacks.peekRuleRank(-1);
        if (currentRank < 0 || ruleRank <= currentRank) return false;
        int currentDeclId = stacks.peekDeclarationId(-1);
        double currentPriority = stacks.peekPriority(Double.NEGATIVE_INFINITY);
        if (ruleDeclId >= 0 && ruleDeclId == currentDeclId && Double.compare(rulePriority, currentPriority) == 0) {
            return false;
        }
        return true;
    }

    public static boolean isNextMatchCandidate(int ruleRank, int ruleDeclId, double rulePriority) {
        return isNextMatchCandidate(null, ruleRank, ruleDeclId, rulePriority);
    }

    public static void raiseMultipleMatchError(String mode, int contextNode) {
        throw new DynamicError("XTDE0540", "Multiple matching template rules with equal priority and precedence in mode " + (mode != null ? mode : "#default"));
    }

    public static void raiseNoMatchError(String mode, int contextNode) {
        throw new DynamicError("XTDE0555", "No matching template rule found for mode " + (mode != null ? mode : "#default") + " and on-no-match='fail'");
    }

    public static void raiseNoCurrentTemplateRuleError() {
        throw new DynamicError("XTDE0560", "No current template rule found for xsl:next-match or xsl:apply-imports");
    }

    public static int getCurrentPrecedence() {
        return getController().stacks().peekPrecedence(-1);
    }

    public static void enterTemplateRuleAbsent() {
        enterTemplateRuleAbsent(getController());
    }

    public static void enterTemplateRuleAbsent(Controller controller) {
        ControllerExecutionStacks stacks = (controller != null ? controller : getController()).stacks();
        stacks.pushPrecedence(-1);
        stacks.pushRuleRank(-1);
    }

    public static void exitTemplateRuleAbsent() {
        exitTemplateRuleAbsent(getController());
    }

    public static void exitTemplateRuleAbsent(Controller controller) {
        ControllerExecutionStacks stacks = (controller != null ? controller : getController()).stacks();
        stacks.popPrecedence();
        stacks.popRuleRank();
    }

    public static int getCurrentMinPrecedence() {
        return getController().stacks().peekMinPrecedence(0);
    }

    public static int getCurrentRuleRank() {
        return getController().stacks().peekRuleRank(-1);
    }

    public static int getCurrentRuleRank(Controller controller) {
        return (controller != null ? controller : getController()).stacks().peekRuleRank(-1);
    }

    public static int getCurrentDeclarationId() {
        return getController().stacks().peekDeclarationId(-1);
    }

    public static double getCurrentPriority() {
        return getController().stacks().peekPriority(Double.NEGATIVE_INFINITY);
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

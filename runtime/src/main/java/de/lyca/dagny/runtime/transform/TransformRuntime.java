// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.accumulator.AccumulatorRuntime;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.key.KeyRuntime;
import de.lyca.dagny.runtime.loader.WhitespaceFilter;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.AbstractVariableSequence;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * Core bytecode entry-point facade for compiled XSLT transformations.
 * Dispatches to focused domain runtime helpers without maintaining mutable static state.
 */
public final class TransformRuntime {

    private TransformRuntime() {}

    @FunctionalInterface
    public interface SequenceProducer extends BiFunction<NodeStore, Integer, Sequence> {
        Sequence produce(NodeStore store, int contextNode);
        @Override
        default Sequence apply(NodeStore store, Integer contextNode) {
            return produce(store, contextNode != null ? contextNode : NodeStore.NULL_NODE);
        }
    }

    @FunctionalInterface
    public interface InstructionExecutor {
        void execute(NodeStore store, int contextNode, XmlSerializer serializer);
    }

    @FunctionalInterface
    public interface DynamicEvaluator {
        void evaluate(NodeStore store, int contextNode, XmlSerializer serializer);
    }

    public record DynamicElementContext(Map<String, String> inScopeNamespaces, String defaultNamespace) {}

    public record ModeConfig(String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible, Map<String, Set<String>> modeAccumulators, Set<String> typedModes) {
        public ModeConfig(String[] modeNames, String[] onNoMatches, String[] onMultipleMatches, boolean backwardsCompatible) {
            this(modeNames, onNoMatches, onMultipleMatches, backwardsCompatible, Map.of(), Set.of());
        }
    }

    // --- Context, Lifecycle & Execution ---
    public static Sequence contextItem(Controller controller, NodeStore store, int contextNode) { return TransformDispatchSupport.contextItem(controller, store, contextNode); }

    public static Controller getController() {
        Controller ctrl = Controller.current();
        if (ctrl == null) throw new IllegalStateException("No Controller bound to current ScopedValue scope (Controller.CURRENT)");
        return ctrl;
    }

    public static Controller initTransform(Controller controller) { return TransformDispatchSupport.initTransform(controller); }
    public static void initTransform() { initTransform(getController()); }
    public static void cleanupTransform() { Controller ctrl = Controller.current(); if (ctrl != null) ctrl.reset(); }
    public static void setActiveStylesheet(CompiledStylesheet stylesheet) { Controller ctrl = Controller.current(); if (ctrl != null) ctrl.setActiveCompiledStylesheet(stylesheet); }
    public static CompiledStylesheet getActiveStylesheet() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.activeCompiledStylesheet() : null; }
    public static void runCompiledStylesheet(CompiledStylesheet stylesheet, NodeStore store, String mode, ExecutionEntry entry, String template, XmlSerializer serializer) { TransformDispatchSupport.runCompiledStylesheet(stylesheet, store, mode, entry, template, serializer); }

    // --- Registration & Initialization ---
    public static Integer getFunctionIndex(String className, String name, int arity) { return TransformDispatchSupport.getFunctionIndex(name, arity); }
    public static void initStylesheetFunctions(String className) { Controller ctrl = getController(); if (ctrl != null) ctrl.activeFunctions(); }
    public static void initStylesheetKeys(String className) { TransformDispatchSupport.initStylesheetKeys(); }
    public static void initStylesheetAccumulators(String className) { TransformDispatchSupport.initStylesheetAccumulators(); }
    public static WhitespaceFilter getWhitespaceFilter(String className) { Controller ctrl = getController(); return (ctrl != null && ctrl.getExecutable() != null) ? ctrl.getExecutable().whitespaceFilter() : null; }
    public static void checkModeTyped(String className, String mode) { TransformInstructionHelper.checkModeTyped(className, mode); }
    public static void initInitialDocumentAccumulators(Controller ctrl, NodeStore store, String className, String initialMode, ExecutionEntry entry) { TransformInstructionHelper.initInitialDocumentAccumulators(ctrl, store, className, initialMode, entry); }

    // --- Template Frame Operations ---
    public static void enterTemplate(Controller controller, int contextNode, int precedence, int minPrecedence, int ruleRank, int declId, double priority, SequenceType asType) { RuntimeTemplateHelper.enterTemplate(controller, contextNode, precedence, minPrecedence, ruleRank, declId, priority, asType); }
    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, int declId, double priority, SequenceType asType) { RuntimeTemplateHelper.enterTemplate(getController(), -1, precedence, minPrecedence, ruleRank, declId, priority, asType); }
    public static void enterTemplate(int precedence, int minPrecedence, int ruleRank, SequenceType asType) { RuntimeTemplateHelper.enterTemplate(getController(), -1, precedence, minPrecedence, ruleRank, -1, 0.0, asType); }
    public static void enterTemplate(int precedence, SequenceType asType) { RuntimeTemplateHelper.enterTemplate(getController(), -1, precedence, precedence, -1, -1, 0.0, asType); }
    public static void enterTemplate() { RuntimeTemplateHelper.enterTemplate(getController(), -1, 0, 0, -1, -1, 0.0, null); }
    public static void enterTemplate(Controller controller, int precedence, int minPrecedence, int ruleRank, int declId, double priority, SequenceType asType) { RuntimeTemplateHelper.enterTemplate(controller, -1, precedence, minPrecedence, ruleRank, declId, priority, asType); }
    public static void validateApplyImportsContext(Controller controller, int contextNode) { RuntimeTemplateHelper.validateApplyImportsContext(controller, contextNode); }
    public static void validateNextMatchContext(Controller controller, int contextNode) { RuntimeTemplateHelper.validateNextMatchContext(controller, contextNode); }
    public static void exitTemplate(Controller controller, XmlSerializer serializer) { RuntimeTemplateHelper.exitTemplate(controller, serializer); }
    public static void exitTemplate(XmlSerializer serializer) { exitTemplate(getController(), serializer); }
    public static void exitTemplate() { exitTemplate(getController(), null); }
    public static void abortTemplate(Controller controller) { RuntimeTemplateHelper.abortTemplate(controller); }
    public static void validateRequiredGlobalParam(Controller ctrl, String name) { TransformInstructionHelper.validateRequiredGlobalParam(ctrl, name); }
    public static void validateRequiredGlobalParam(Controller ctrl, String name, String version) { TransformInstructionHelper.validateRequiredGlobalParam(ctrl, name, version); }
    public static void captureTemplateSequence(Controller controller, XmlSerializer captureSerializer) { TransformCaptureParamHelper.captureTemplateSequence(controller, captureSerializer); }
    public static void pushTemplatePackage(String className, int templateIndex, Controller ctrl) { TransformInstructionHelper.pushTemplatePackage(className, templateIndex, ctrl); }
    public static void pushFunctionPackage(String className, int functionIndex, Controller ctrl) { TransformInstructionHelper.pushFunctionPackage(className, functionIndex, ctrl); }
    public static void popTemplatePackage(Controller ctrl) { TransformInstructionHelper.popTemplatePackage(ctrl); }
    public static void emitSequence(Sequence seq, XmlSerializer serializer) { CopyRuntime.emitSequence(seq, serializer); }

    // --- Mode Management ---
    public static void pushMode(Controller ctrl, String mode) { (ctrl != null ? ctrl : getController()).pushMode(mode); }
    public static void pushMode(String mode) { getController().pushMode(mode); }
    public static void popMode(Controller ctrl) { (ctrl != null ? ctrl : getController()).popMode(); }
    public static void popMode() { getController().popMode(); }
    public static String getCurrentMode(Controller ctrl) { return (ctrl != null ? ctrl : getController()).getCurrentMode(); }
    public static String getCurrentMode() { return getController().getCurrentMode(); }
    public static String normalizeMode(String mode) { return (mode == null || mode.isEmpty() || "#unnamed".equals(mode)) ? "#default" : mode; }
    public static String getModeOnMultipleMatch(String className, String mode) { return TransformDispatchSupport.getModeOnMultipleMatch(mode); }
    public static String getModeOnNoMatch(Controller ctrl, String className, String mode) { return TransformDispatchSupport.getModeOnNoMatch(ctrl, mode); }
    public static String getModeOnNoMatch(String className, String mode) { return TransformDispatchSupport.getModeOnNoMatch(mode); }
    public static void raiseMultipleMatchError(String mode, int contextNode) { RuntimeTemplateHelper.raiseMultipleMatchError(mode, contextNode); }
    public static void raiseNoMatchError(String mode, int contextNode) { RuntimeTemplateHelper.raiseNoMatchError(mode, contextNode); }
    public static void raiseNoCurrentTemplateRuleError() { RuntimeTemplateHelper.raiseNoCurrentTemplateRuleError(); }
    public static boolean isNextMatchCandidate(Controller ctrl, int ruleRank, int ruleDeclId, double rulePriority) { return RuntimeTemplateHelper.isNextMatchCandidate(ctrl, ruleRank, ruleDeclId, rulePriority); }
    public static boolean isNextMatchCandidate(int ruleRank, int ruleDeclId, double rulePriority) { return RuntimeTemplateHelper.isNextMatchCandidate(ruleRank, ruleDeclId, rulePriority); }
    public static int getCurrentPrecedence() { return RuntimeTemplateHelper.getCurrentPrecedence(); }
    public static void enterTemplateRuleAbsent(Controller ctrl) { RuntimeTemplateHelper.enterTemplateRuleAbsent(ctrl); }
    public static void enterTemplateRuleAbsent() { RuntimeTemplateHelper.enterTemplateRuleAbsent(); }
    public static void exitTemplateRuleAbsent(Controller ctrl) { RuntimeTemplateHelper.exitTemplateRuleAbsent(ctrl); }
    public static void exitTemplateRuleAbsent() { RuntimeTemplateHelper.exitTemplateRuleAbsent(); }
    public static int getCurrentMinPrecedence() { return RuntimeTemplateHelper.getCurrentMinPrecedence(); }
    public static int getCurrentRuleRank(Controller ctrl) { return RuntimeTemplateHelper.getCurrentRuleRank(ctrl); }
    public static int getCurrentRuleRank() { return RuntimeTemplateHelper.getCurrentRuleRank(); }
    public static int getCurrentDeclarationId() { return RuntimeTemplateHelper.getCurrentDeclarationId(); }
    public static double getCurrentPriority() { return RuntimeTemplateHelper.getCurrentPriority(); }

    // --- Scopes, Params & Variables ---
    public static void pushScope(Controller ctrl) { (ctrl != null ? ctrl : getController()).pushScope(); }
    public static void pushScope() { getController().pushScope(); }
    public static void popScope(Controller ctrl) { (ctrl != null ? ctrl : getController()).popScope(); }
    public static void popScope() { getController().popScope(); }
    public static void pushPendingParams() { getController().pushPendingParams(); }
    public static void popPendingParams() { getController().popPendingParams(); }
    public static void passParam(NodeStore store, int contextNode, String name, Object selectAst) { passParam(store, contextNode, name, selectAst, null); }
    public static void passParam(NodeStore store, int contextNode, String name, Object selectAst, SequenceType asType) { ParamAndVariableHelper.passParam(store, contextNode, name, selectAst, asType); }
    public static void passParamLiteral(String name, String text) { passParamLiteral(name, text, null); }
    public static void passParamLiteral(String name, String text, SequenceType asType) { ParamAndVariableHelper.passParamLiteral(name, text, asType); }
    public static void passParamValue(String name, Sequence val, SequenceType asType) { ParamAndVariableHelper.passParamValue(name, val, asType); }
    public static void passCapturedParam(String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.passCapturedParam(getController(), name, capturedSerializer, asType); }
    public static void passParamBody(NodeStore store, int contextNode, String name, BiFunction<NodeStore, Integer, Sequence> producer, SequenceType asType) { ParamAndVariableHelper.passParamBody(store, contextNode, name, producer, asType); }
    public static Sequence evaluateWithParam(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer) { return producer != null ? producer.apply(store, contextNode) : Sequence.empty(); }
    public static void bindParam(NodeStore store, int contextNode, String name, Object defaultSelectAst) { bindParam(store, contextNode, name, defaultSelectAst, null); }
    public static void bindParam(NodeStore store, int contextNode, String name, Object defaultSelectAst, SequenceType asType) { TransformCaptureParamHelper.bindParam(store, contextNode, name, defaultSelectAst, asType); }
    public static void bindParam(NodeStore store, int contextNode, int slotIndex, String name, Object defaultSelectAst) { bindParam(store, contextNode, slotIndex, name, defaultSelectAst, null); }
    public static void bindParam(NodeStore store, int contextNode, int slotIndex, String name, Object defaultSelectAst, SequenceType asType) { TransformCaptureParamHelper.bindParam(store, contextNode, slotIndex, name, defaultSelectAst, asType); }
    public static void bindParamLiteral(String name, String text) { bindParamLiteral(name, text, null); }
    public static void bindParamLiteral(String name, String text, SequenceType asType) { TransformCaptureParamHelper.bindParamLiteral(name, text, asType); }
    public static void bindParamLiteral(int slotIndex, String name, String text) { bindParamLiteral(slotIndex, name, text, null); }
    public static void bindParamLiteral(int slotIndex, String name, String text, SequenceType asType) { TransformCaptureParamHelper.bindParamLiteral(slotIndex, name, text, asType); }
    public static void pushTunnelParams() { ParamAndVariableHelper.pushTunnelParams(); }
    public static void popTunnelParams() { ParamAndVariableHelper.popTunnelParams(); }
    public static void passTunnelParam(NodeStore store, int contextNode, String name, Object selectAst) { passTunnelParam(store, contextNode, name, selectAst, null); }
    public static void passTunnelParam(NodeStore store, int contextNode, String name, Object selectAst, SequenceType asType) { ParamAndVariableHelper.passTunnelParam(store, contextNode, name, selectAst, asType); }
    public static void passTunnelParamLiteral(String name, String text) { passTunnelParamLiteral(name, text, null); }
    public static void passTunnelParamLiteral(String name, String text, SequenceType asType) { ParamAndVariableHelper.passTunnelParamLiteral(name, text, asType); }
    public static void passTunnelParamValue(String name, Sequence val, SequenceType asType) { ParamAndVariableHelper.passTunnelParamValue(name, val, asType); }
    public static void passCapturedTunnelParam(String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.passCapturedTunnelParam(getController(), name, capturedSerializer, asType); }
    public static void passTunnelParamBody(NodeStore store, int contextNode, String name, BiFunction<NodeStore, Integer, Sequence> producer, SequenceType asType) { ParamAndVariableHelper.passTunnelParamBody(store, contextNode, name, producer, asType); }
    public static void bindTunnelParam(NodeStore store, int contextNode, String name, Object defaultSelectAst) { bindTunnelParam(store, contextNode, name, defaultSelectAst, null); }
    public static void bindTunnelParam(NodeStore store, int contextNode, String name, Object defaultSelectAst, SequenceType asType) { ParamAndVariableHelper.bindTunnelParam(store, contextNode, name, defaultSelectAst, asType); }
    public static void bindTunnelParamLiteral(String name, String text) { bindTunnelParamLiteral(name, text, null); }
    public static void bindTunnelParamLiteral(String name, String text, SequenceType asType) { ParamAndVariableHelper.bindTunnelParamLiteral(name, text, asType); }
    public static boolean isParamBound(String name) { return ParamAndVariableHelper.isParamBound(name); }
    public static boolean isTunnelParamBound(String name) { return ParamAndVariableHelper.isTunnelParamBound(name); }
    public static void checkRequiredParam(String name) { ParamAndVariableHelper.checkRequiredParam(name); }
    public static void checkRequiredTunnelParam(String name) { ParamAndVariableHelper.checkRequiredTunnelParam(name); }
    public static void bindAbstractVariable(String name) { getController().bindVariable(name, new AbstractVariableSequence(name)); }
    public static void bindCapturedParam(String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.bindCapturedParam(getController(), name, capturedSerializer, asType); }
    public static void bindCapturedParam(int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.bindCapturedParam(getController(), slotIndex, name, capturedSerializer, asType); }
    public static void bindCapturedTunnelParam(String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.bindCapturedTunnelParam(getController(), name, capturedSerializer, asType); }
    public static void bindCapturedVariable(String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.bindCapturedVariable(getController(), name, capturedSerializer, asType); }
    public static void bindCapturedVariable(int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) { TransformCaptureParamHelper.bindCapturedVariable(getController(), slotIndex, name, capturedSerializer, asType); }
    public static void startEvaluatingVariable(String name) { ParamAndVariableHelper.startEvaluatingVariable(name); }
    public static void finishEvaluatingVariable(String name) { ParamAndVariableHelper.finishEvaluatingVariable(name); }
    public static boolean isVariableEvaluating(String name) { return ParamAndVariableHelper.isVariableEvaluating(name); }
    public static String currentlyEvaluatingVariable() { return ParamAndVariableHelper.currentlyEvaluatingVariable(); }
    public static boolean shouldEvaluateVariable(Controller ctrl, String name) { return ParamAndVariableHelper.shouldEvaluateVariable(ctrl, name); }
    public static void bindEvaluatedVariable(Controller ctrl, String name, Sequence val, SequenceType asType) { ParamAndVariableHelper.bindEvaluatedVariable(ctrl, name, val, asType); }
    public static void bindEvaluatedVariable(Controller ctrl, int slotIndex, String name, Sequence val, SequenceType asType) { ParamAndVariableHelper.bindEvaluatedVariable(ctrl, slotIndex, name, val, asType); }
    public static void handleVariableEvaluationError(Controller ctrl, String name, Throwable t) { ParamAndVariableHelper.handleVariableEvaluationError(ctrl, name, t); }
    public static void handleVariableEvaluationError(Controller ctrl, int slotIndex, String name, Throwable t) { ParamAndVariableHelper.handleVariableEvaluationError(ctrl, slotIndex, name, t); }
    public static void finishVariableEvaluation(Controller ctrl, String name) { ParamAndVariableHelper.finishVariableEvaluation(ctrl, name); }

    // --- Iteration, Focus & Loops ---
    public static void enterFocusReset(Controller ctrl) { (ctrl != null ? ctrl : getController()).enterFocusReset(); }
    public static void enterFocusReset() { getController().enterFocusReset(); }
    public static void enterFocusEstablished(Controller ctrl) { (ctrl != null ? ctrl : getController()).enterFocusEstablished(); }
    public static void enterFocusEstablished() { getController().enterFocusEstablished(); }
    public static void exitFocusReset(Controller ctrl) { (ctrl != null ? ctrl : getController()).exitFocusReset(); }
    public static void exitFocusReset() { getController().exitFocusReset(); }
    public static void pushIteration(Controller ctrl, int position, int size) { (ctrl != null ? ctrl : getController()).pushIteration(position, size); }
    public static void pushIteration(Controller ctrl, int position, int size, Item item) { (ctrl != null ? ctrl : getController()).pushIteration(position, size, item); }
    public static void pushIteration(int position, int size) { getController().pushIteration(position, size); }
    public static void pushIteration(int position, int size, Item item) { getController().pushIteration(position, size, item); }
    public static void popIteration(Controller ctrl) { (ctrl != null ? ctrl : getController()).popIteration(); }
    public static void popIteration() { getController().popIteration(); }
    public static int currentPosition() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.currentPosition() : 0; }
    public static int currentSize() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.currentSize() : 0; }
    public static Item currentIterationItem() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.currentIterationItem() : null; }
    public static ForEachExecutionState prepareForEach(Controller ctrl, NodeStore store, int contextNode, Object selectAst) { return ForEachExecutionState.prepare(ctrl, store, contextNode, selectAst); }
    public static ForEachExecutionState prepareForEach(NodeStore store, int contextNode, Object selectAst) { return ForEachExecutionState.prepare(getController(), store, contextNode, selectAst); }
    public static int[] selectNodes(Controller ctrl, NodeStore store, int contextNode, Object ast) { return TransformDispatchSupport.selectNodes(ctrl, store, contextNode, ast); }
    public static int[] selectNodes(NodeStore store, int contextNode, Object ast) { return TransformDispatchSupport.selectNodes(store, contextNode, ast); }
    public static int[] selectAttributesDirect(NodeStore store, int contextNode) { return TransformDispatchSupport.selectAttributesDirect(store, contextNode); }
    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes, Object[] sortAsts, String[] orders, String[] dataTypes, String[] collations, String[] emptyOrders) { return NodeSorter.sortNodes(store, contextNode, nodes, sortAsts, orders, dataTypes, null, null, collations, null); }
    public static int[] sortNodes(NodeStore store, int contextNode, int[] nodes, Object[] selectAsts, String[] orders, String[] dataTypes, String[] langs, String[] caseOrders, String[] collations, String defaultCollation) { return NodeSorter.sortNodes(store, contextNode, nodes, selectAsts, orders, dataTypes, langs, caseOrders, collations, defaultCollation); }
    public static int[] sortNodesResolved(NodeStore store, int contextNode, int[] nodes, Object[] selectAsts, String[] orders, String[] dataTypes, String[] langs, String[] caseOrders, String[] collations, String defaultCollation) { return NodeSorter.sortNodesResolved(store, contextNode, nodes, selectAsts, orders, dataTypes, langs, caseOrders, collations, defaultCollation); }
    public static XmlSerializer beginPerformSortCapture() { return PerformSortRuntime.beginPerformSortCapture(); }
    public static int[] finishPerformSortCapture(XmlSerializer capSer, NodeStore store) { return PerformSortRuntime.finishPerformSortCapture(capSer, store); }
    public static void emitSortedItems(int[] nodes, NodeStore store, XmlSerializer serializer) { PerformSortRuntime.emitSortedItems(nodes, store, serializer); }
    public static void pushIterateScope(Controller ctrl) { IterateRuntime.pushIterateScope(ctrl != null ? ctrl : getController()); }
    public static void pushIterateScope() { IterateRuntime.pushIterateScope(getController()); }
    public static void popIterateScope(Controller ctrl) { IterateRuntime.popIterateScope(ctrl != null ? ctrl : getController()); }
    public static void popIterateScope() { IterateRuntime.popIterateScope(getController()); }
    public static IterateRuntime.IterateExecutionState prepareIterate(NodeStore store, int contextNode, Object ast) { return IterateRuntime.prepareIterate(getController(), store, contextNode, ast); }
    public static IterateRuntime.IterateExecutionState prepareIterate(Controller ctrl, NodeStore store, int contextNode, Object ast) { return IterateRuntime.prepareIterate(ctrl, store, contextNode, ast); }
    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast) { IterateRuntime.bindIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, name, ast, null); }
    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, SequenceType asType) { IterateRuntime.bindIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, name, ast, asType); }
    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast) { IterateRuntime.bindIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, slotIndex, name, ast, null); }
    public static void bindIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) { IterateRuntime.bindIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, slotIndex, name, ast, asType); }
    public static void bindIterateParam(NodeStore store, int contextNode, String name, Object ast) { IterateRuntime.bindIterateParam(getController(), store, contextNode, name, ast, null); }
    public static void bindIterateParam(NodeStore store, int contextNode, String name, Object ast, SequenceType asType) { IterateRuntime.bindIterateParam(getController(), store, contextNode, name, ast, asType); }
    public static void bindIterateParam(NodeStore store, int contextNode, int slotIndex, String name, Object ast) { IterateRuntime.bindIterateParam(getController(), store, contextNode, slotIndex, name, ast, null); }
    public static void bindIterateParam(NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) { IterateRuntime.bindIterateParam(getController(), store, contextNode, slotIndex, name, ast, asType); }
    public static void bindIterateParamLiteral(Controller ctrl, String name, String value) { IterateRuntime.bindIterateParamLiteral(ctrl != null ? ctrl : getController(), name, value, null); }
    public static void bindIterateParamLiteral(Controller ctrl, String name, String value, SequenceType asType) { IterateRuntime.bindIterateParamLiteral(ctrl != null ? ctrl : getController(), name, value, asType); }
    public static void bindIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value) { IterateRuntime.bindIterateParamLiteral(ctrl != null ? ctrl : getController(), slotIndex, name, value, null); }
    public static void bindIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value, SequenceType asType) { IterateRuntime.bindIterateParamLiteral(ctrl != null ? ctrl : getController(), slotIndex, name, value, asType); }
    public static void bindIterateParamLiteral(String name, String value) { IterateRuntime.bindIterateParamLiteral(getController(), name, value, null); }
    public static void bindIterateParamLiteral(String name, String value, SequenceType asType) { IterateRuntime.bindIterateParamLiteral(getController(), name, value, asType); }
    public static void bindIterateParamLiteral(int slotIndex, String name, String value) { IterateRuntime.bindIterateParamLiteral(getController(), slotIndex, name, value, null); }
    public static void bindIterateParamLiteral(int slotIndex, String name, String value, SequenceType asType) { IterateRuntime.bindIterateParamLiteral(getController(), slotIndex, name, value, asType); }
    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast) { IterateRuntime.setNextIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, name, ast, null); }
    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, String name, Object ast, SequenceType asType) { IterateRuntime.setNextIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, name, ast, asType); }
    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast) { IterateRuntime.setNextIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, slotIndex, name, ast, null); }
    public static void setNextIterateParam(Controller ctrl, NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) { IterateRuntime.setNextIterateParam(ctrl != null ? ctrl : getController(), store, contextNode, slotIndex, name, ast, asType); }
    public static void setNextIterateParam(NodeStore store, int contextNode, String name, Object ast) { IterateRuntime.setNextIterateParam(getController(), store, contextNode, name, ast, null); }
    public static void setNextIterateParam(NodeStore store, int contextNode, String name, Object ast, SequenceType asType) { IterateRuntime.setNextIterateParam(getController(), store, contextNode, name, ast, asType); }
    public static void setNextIterateParam(NodeStore store, int contextNode, int slotIndex, String name, Object ast) { IterateRuntime.setNextIterateParam(getController(), store, contextNode, slotIndex, name, ast, null); }
    public static void setNextIterateParam(NodeStore store, int contextNode, int slotIndex, String name, Object ast, SequenceType asType) { IterateRuntime.setNextIterateParam(getController(), store, contextNode, slotIndex, name, ast, asType); }
    public static void setNextIterateParamLiteral(Controller ctrl, String name, String value) { IterateRuntime.setNextIterateParamLiteral(ctrl != null ? ctrl : getController(), name, value, null); }
    public static void setNextIterateParamLiteral(Controller ctrl, String name, String value, SequenceType asType) { IterateRuntime.setNextIterateParamLiteral(ctrl != null ? ctrl : getController(), name, value, asType); }
    public static void setNextIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value) { IterateRuntime.setNextIterateParamLiteral(ctrl != null ? ctrl : getController(), slotIndex, name, value, null); }
    public static void setNextIterateParamLiteral(Controller ctrl, int slotIndex, String name, String value, SequenceType asType) { IterateRuntime.setNextIterateParamLiteral(ctrl != null ? ctrl : getController(), slotIndex, name, value, asType); }
    public static void setNextIterateParamLiteral(String name, String value) { IterateRuntime.setNextIterateParamLiteral(getController(), name, value, null); }
    public static void setNextIterateParamLiteral(String name, String value, SequenceType asType) { IterateRuntime.setNextIterateParamLiteral(getController(), name, value, asType); }
    public static void setNextIterateParamLiteral(int slotIndex, String name, String value) { IterateRuntime.setNextIterateParamLiteral(getController(), slotIndex, name, value, null); }
    public static void setNextIterateParamLiteral(int slotIndex, String name, String value, SequenceType asType) { IterateRuntime.setNextIterateParamLiteral(getController(), slotIndex, name, value, asType); }
    public static void setNextIterateParamCaptured(String name, XmlSerializer capturedSerializer, SequenceType asType) { IterateRuntime.setNextIterateParamCaptured(getController(), name, capturedSerializer, asType); }
    public static void setNextIterateParamCaptured(int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) { IterateRuntime.setNextIterateParamCaptured(getController(), slotIndex, name, capturedSerializer, asType); }
    public static void setNextIterateParamCaptured(Controller ctrl, String name, XmlSerializer capturedSerializer, SequenceType asType) { IterateRuntime.setNextIterateParamCaptured(ctrl != null ? ctrl : getController(), name, capturedSerializer, asType); }
    public static void setNextIterateParamCaptured(Controller ctrl, int slotIndex, String name, XmlSerializer capturedSerializer, SequenceType asType) { IterateRuntime.setNextIterateParamCaptured(ctrl != null ? ctrl : getController(), slotIndex, name, capturedSerializer, asType); }
    public static void advanceIterateParams(Controller ctrl) { IterateRuntime.advanceIterateParams(ctrl != null ? ctrl : getController()); }
    public static void advanceIterateParams() { IterateRuntime.advanceIterateParams(getController()); }
    public static void enterIterateBody(Controller ctrl) { Controller c = ctrl != null ? ctrl : getController(); RuntimeTemplateHelper.enterTemplateRuleAbsent(c); c.pushScope(); }
    public static void enterIterateBody() { enterIterateBody(getController()); }
    public static void exitIterateBody(Controller ctrl) { Controller c = ctrl != null ? ctrl : getController(); c.popScope(); RuntimeTemplateHelper.exitTemplateRuleAbsent(c); }
    public static void exitIterateBody() { exitIterateBody(getController()); }
    public static void triggerIterateBreak(Controller ctrl) { IterateRuntime.triggerIterateBreak(ctrl != null ? ctrl : getController()); }
    public static void triggerIterateBreak() { IterateRuntime.triggerIterateBreak(getController()); }
    public static boolean isIterateBreak(Controller ctrl) { return IterateRuntime.isIterateBreak(ctrl != null ? ctrl : getController()); }
    public static boolean isIterateBreak() { return IterateRuntime.isIterateBreak(getController()); }
    public static void clearIterateBreak(Controller ctrl) { IterateRuntime.clearIterateBreak(ctrl != null ? ctrl : getController()); }
    public static void clearIterateBreak() { IterateRuntime.clearIterateBreak(getController()); }

    // --- Error Variables & Location ---
    public static String bindErrorVariables(Throwable t) { return TransformErrorHelper.bindErrorVariables(t, getController()); }
    public static boolean matchesErrorCode(String errorCode, String errorsPattern) { return TransformErrorHelper.matchesErrorCode(errorCode, errorsPattern); }
    public static boolean isCatchable(Throwable t) { return !(t instanceof XPathException xe) || xe.isCatchable(); }

    // --- Output, Buffering & Serializers ---
    public static StringWriter createBufferingWriter() { return new StringWriter(); }
    public static XmlSerializer createBufferingSerializer(StringWriter sw) { return TransformInstructionHelper.createBufferingSerializer(sw, getController()); }
    public static void flushBufferingSerializer(XmlSerializer target, StringWriter sw) { TransformInstructionHelper.flushBufferingSerializer(target, sw); }
    public static XmlSerializer enterTryScope(XmlSerializer current, boolean rollbackOutput) { return getController().enterTryScope(current, rollbackOutput); }
    public static XmlSerializer enterTryScope(XmlSerializer current) { return getController().enterTryScope(current, true); }
    public static XmlSerializer commitTryScope() { return getController().commitTryScope(); }
    public static XmlSerializer rollbackTryScope(Throwable t) { return getController().rollbackTryScope(t); }
    public static XmlSerializer createCaptureSerializer() { return createCaptureSerializer(false); }
    public static XmlSerializer createCaptureSerializer(boolean hasAsType) { return TransformDispatchSupport.createCaptureSerializer(hasAsType); }
    public static XmlSerializer createTemplateCaptureSerializer() { return TransformDispatchSupport.createTemplateCaptureSerializer(); }
    public static String finishCaptureSerializer(XmlSerializer serializer) { return TransformDispatchSupport.finishCaptureSerializer(serializer); }
    public static void enterTemporaryOutputState() { TransformDispatchSupport.enterTemporaryOutputState(); }
    public static void exitTemporaryOutputState() { TransformDispatchSupport.exitTemporaryOutputState(); }
    public static boolean isTemporaryOutputState() { return getController().temporaryOutputDepth() > 0; }
    public static void pushValueOfCaptureFrame() { getController().pushTemplateFrameEntry(new TemplateFrame(null, new ArrayList<>())); }
    public static String popValueOfCapture(String separator, String recordedText) { return TransformDispatchSupport.popValueOfCapture(separator, recordedText); }
    public static void emitText(Controller ctrl, XmlSerializer serializer, CharSequence text, boolean disableOutputEscaping) { TransformDispatchSupport.emitText(ctrl, serializer, text, disableOutputEscaping); }
    public static void emitText(XmlSerializer serializer, CharSequence text, boolean disableOutputEscaping) { TransformDispatchSupport.emitText(serializer, text, disableOutputEscaping); }
    public static void recordTemplateText(CharSequence text, boolean disableOutputEscaping) { getController().recordTemplateText(text, disableOutputEscaping); }
    public static void recordTemplateText(CharSequence text) { recordTemplateText(text, false); }
    public static void recordTemplateItem(Item item) { getController().recordTemplateItem(item); }
    public static void recordTemplateItems(Sequence seq) { getController().recordTemplateItems(seq); }
    public static boolean isTemplateReturningSequence() { return getController().isTemplateReturningSequence(); }
    public static void comment(XmlSerializer serializer, String text) { TransformDispatchSupport.comment(serializer, text); }
    public static void comment(XmlSerializer serializer, NodeStore store, int contextNode, String staticText, Object selectAst) { TransformInstructionHelper.comment(serializer, store, contextNode, staticText, selectAst); }
    public static void processingInstruction(XmlSerializer serializer, String target, String text) { TransformDispatchSupport.processingInstruction(serializer, target, text); }
    public static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode, Object nameAvt, String staticData, Object selectAst) { TransformInstructionHelper.processingInstruction(serializer, store, contextNode, nameAvt, staticData, selectAst); }
    public static void processingInstruction(XmlSerializer serializer, NodeStore store, int contextNode, String nameAvt, String staticData, Object selectAst) { processingInstruction(serializer, store, contextNode, (Object) nameAvt, staticData, selectAst); }
    public static void processingInstructionResolved(XmlSerializer serializer, NodeStore store, int contextNode, String target, String staticData, Object selectAst) { TransformInstructionHelper.processingInstructionResolved(serializer, store, contextNode, target, staticData, selectAst); }
    public static void emitNamespace(NodeStore store, int contextNode, Object prefixAvt, Object selectAst, String defaultText, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.emitNamespace(store, contextNode, prefixAvt, selectAst, defaultText, serializer); }
    public static void emitNamespace(NodeStore store, int contextNode, String prefixAvt, Object selectAst, String defaultText, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.emitNamespace(store, contextNode, prefixAvt, selectAst, defaultText, serializer); }
    public static void emitNamespaceResolved(NodeStore store, int contextNode, String prefix, Object selectAst, String defaultText, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.emitNamespaceResolved(store, contextNode, prefix, selectAst, defaultText, serializer); }
    public static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, Object nameAvt, Object namespaceAvt) { RuntimeCopyAndAttributeHelper.startElementDynamic(serializer, store, contextNode, className, elementId, nameAvt, namespaceAvt); }
    public static void startElementDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, String nameAvt, String namespaceAvt) { RuntimeCopyAndAttributeHelper.startElementDynamic(serializer, store, contextNode, className, elementId, nameAvt, namespaceAvt); }
    public static void startElementDynamicResolved(XmlSerializer serializer, NodeStore store, int contextNode, String className, int elementId, String name, String namespaceUri) { RuntimeCopyAndAttributeHelper.startElementDynamicResolved(serializer, store, contextNode, className, elementId, name, namespaceUri); }
    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, Object nameAvt, Object namespaceAvt, Object selectAst, String text) { RuntimeCopyAndAttributeHelper.attributeDynamic(serializer, store, contextNode, className, attrId, nameAvt, namespaceAvt, selectAst, text); }
    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, String nameAvt, String namespaceAvt, Object selectAst, String text) { RuntimeCopyAndAttributeHelper.attributeDynamic(serializer, store, contextNode, className, attrId, nameAvt, namespaceAvt, selectAst, text); }
    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, Object nameAvt, Object namespaceAvt, String value) { TransformInstructionHelper.attributeDynamic(serializer, store, contextNode, className, attrId, nameAvt, namespaceAvt, value); }
    public static void attributeDynamic(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, String nameAvt, String namespaceAvt, String value) { attributeDynamic(serializer, store, contextNode, className, attrId, (Object) nameAvt, (Object) namespaceAvt, value); }
    public static void attributeDynamicResolved(XmlSerializer serializer, NodeStore store, int contextNode, String className, int attrId, String name, String namespaceUri, String value) { TransformInstructionHelper.attributeDynamicResolved(serializer, store, contextNode, className, attrId, name, namespaceUri, value); }
    public static void valueOf(NodeStore store, int contextNode, Sequence seq, boolean doe, String separator, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.valueOf(store, contextNode, seq, doe, separator, serializer); }
    public static void valueOfResolved(NodeStore store, int contextNode, Sequence seq, boolean doe, String separator, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.valueOfResolved(store, contextNode, seq, doe, separator, serializer); }
    public static void valueOf(NodeStore store, int contextNode, Object selectAst, boolean doe, String separator, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.valueOf(store, contextNode, selectAst, doe, separator, serializer); }
    public static void emitMapItem(XmlSerializer serializer, MapItem map) { TransformInstructionHelper.emitMapItem(serializer, map); }
    public static void evaluateMap(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer, XmlSerializer serializer) { emitMap(store, contextNode, producer, serializer); }
    public static void emitMap(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.emitMap(store, contextNode, producer, serializer); }
    public static void emitMapEntry(NodeStore store, int contextNode, BiFunction<NodeStore, Integer, Sequence> producer, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.emitMapEntry(store, contextNode, producer, serializer); }
    public static void outputAtomicItem(XmlSerializer serializer, Item item) { RuntimeCopyAndAttributeHelper.outputAtomicItem(serializer, item); }
    public static void outputAtomicItem(int contextNode, XmlSerializer serializer) { RuntimeCopyAndAttributeHelper.outputAtomicItem(contextNode, serializer); }
    public static boolean isArrayItem(Item item) { return RuntimeCopyAndAttributeHelper.isArrayItem(item); }
    public static boolean isArrayItem(int contextNode) { return RuntimeCopyAndAttributeHelper.isArrayItem(contextNode); }
    public static boolean isMapItem(Item item) { return RuntimeCopyAndAttributeHelper.isMapItem(item); }
    public static boolean isMapItem(int contextNode) { return RuntimeCopyAndAttributeHelper.isMapItem(contextNode); }
    public static boolean isAtomicItem(Item item) { return RuntimeCopyAndAttributeHelper.isAtomicItem(item); }
    public static boolean isAtomicItem(int contextNode) { return RuntimeCopyAndAttributeHelper.isAtomicItem(contextNode); }
    public static void checkContextItemPresent(Controller controller, int contextNode) { TransformInstructionHelper.checkContextItemPresent(controller, contextNode); }
    public static CharSequence getTextRawValue(NodeStore store, int contextNode) { return TransformInstructionHelper.getTextRawValue(store, contextNode); }
    public static int getFingerprint(NodeStore store, int contextNode) { return TransformInstructionHelper.getFingerprint(store, contextNode); }
    public static byte getNodeKind(NodeStore store, int contextNode) { return TransformInstructionHelper.getNodeKind(store, contextNode); }

    // --- Dynamic Expressions, Messages & Assertions ---
    public static boolean test(Sequence sequence) { return sequence != null && XdmCoercion.effectiveBooleanValue(sequence); }
    public static boolean test(NodeStore store, int contextNode, Object ast) { return ast != null && (ast instanceof Sequence seq ? test(seq) : XdmCoercion.effectiveBooleanValue(getController().evalSequence(store, contextNode, ast))); }
    public static String evaluateAvt(NodeStore store, int contextNode, Object avtOrPattern) { return avtOrPattern == null ? "" : getController().evaluateAvt(store, contextNode, avtOrPattern); }
    public static String evaluateAvt(NodeStore store, int contextNode, String avtPattern) { return avtPattern == null ? "" : getController().evaluateAvt(store, contextNode, (Object) avtPattern); }
    public static void evaluateDynamic(NodeStore store, int contextNode, DynamicEvaluator eval, XmlSerializer serializer) { if (eval != null) eval.evaluate(store, contextNode, serializer); }
    public static String evaluateMessage(NodeStore store, int contextNode, Object ast) { return ast == null ? "" : MessageRuntime.formatSequence(getController().evalSequence(store, contextNode, ast), " "); }
    public static String evaluateString(NodeStore store, int contextNode, Object ast) { return evaluateString(store, contextNode, ast, " "); }
    public static String evaluateString(NodeStore store, int contextNode, Object ast, String separator) { return ast == null ? "" : RuntimeCopyAndAttributeHelper.constructSimpleContent(getController().evalSequence(store, contextNode, ast), separator); }
    public static String constructSimpleContent(Sequence seq, String separator) { return RuntimeCopyAndAttributeHelper.constructSimpleContent(seq, separator); }
    public static String formatSequence(Sequence seq) { return MessageRuntime.formatSequence(seq, " "); }
    public static String formatSequence(Sequence seq, String separator) { return MessageRuntime.formatSequence(seq, separator); }
    public static String combineMessage(String selectMsg, String bodyMsg) { return MessageRuntime.combineMessage(selectMsg, bodyMsg); }
    public static void emitMessage(String message, String terminate, String errorCode) { MessageRuntime.emitMessage(getController(), message, terminate, errorCode); }
    public static void executeAssert(boolean testResult, String message, String errorCode) { MessageRuntime.executeAssert(getController(), testResult, message, errorCode); }
    public static void executeAssert(NodeStore store, int contextNode, Object testAst, Object errorCodeAvt, String staticMsg, Object selectAst) { TransformInstructionHelper.executeAssert(store, contextNode, testAst, errorCodeAvt, staticMsg, selectAst); }
    public static void executeAssert(NodeStore store, int contextNode, Object testAst, String errorCodeAvt, String staticMsg, Object selectAst) { executeAssert(store, contextNode, testAst, (Object) errorCodeAvt, staticMsg, selectAst); }
    public static boolean matchesPattern(NodeStore store, int contextNode, Object patternAst) { return TransformDispatchSupport.matchesPattern(store, contextNode, patternAst); }

    // --- Synthetic Nodes & Storage Resolution ---
    public static int registerSyntheticItem(Item item) { return getController().registerSyntheticItem(item); }
    public static Item getSyntheticItem(int id) { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.getSyntheticItem(id) : null; }
    public static Item removeSyntheticItem(int id) { Controller c = getController(); return c != null ? c.removeSyntheticItem(id) : null; }
    public static NodeStore resolveStore(Controller ctrl, NodeStore store, int contextNode) {
        if (contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode)) return store;
        return (ctrl != null ? ctrl : getController()).resolveStore(store, contextNode);
    }
    public static NodeStore resolveStore(NodeStore store, int contextNode) {
        if (contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode)) return store;
        return getController().resolveStore(store, contextNode);
    }
    public static int resolveNodeId(Controller ctrl, int contextNode) {
        if (contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode)) return contextNode;
        return (ctrl != null ? ctrl : getController()).resolveNodeId(contextNode);
    }
    public static int resolveNodeId(int contextNode) {
        if (contextNode >= 0 && !TransientNodeRegistry.isSyntheticId(contextNode)) return contextNode;
        return getController().resolveNodeId(contextNode);
    }
    public static int toContextNode(NodeStore store, Item item) { return getController().toContextNode(store, item); }

    // --- Merge & AttributeSets ---
    public static void applyAttributeSets(String className, NodeStore store, int contextNode, String[] setNames, XmlSerializer serializer) { TransformDispatchSupport.applyAttributeSets(store, contextNode, setNames, serializer); }

    // --- Type Validation & Coercion ---
    public static Sequence validateAndCoerce(String name, Sequence val, SequenceType asType) { return TypeValidator.validateAndCoerce(name, val, asType, "XTTE0570"); }
    public static Sequence validateAndCoerce(String name, Sequence val, SequenceType asType, String errorCode) { return TypeValidator.validateAndCoerce(name, val, asType, errorCode); }
    public static Sequence validateAndCoerceTemplateReturn(String templateName, Sequence result, SequenceType expectedType) { return TypeValidator.validateAndCoerceTemplateReturn(templateName, result, expectedType); }
    public static Sequence validateAndCoerceTemplateReturn(String name, Sequence result, SequenceType expectedType, String errorCode) { return TypeValidator.validateAndCoerce(name, result, expectedType, errorCode); }

    // --- Collation, Base URI, Backwards Compatibility & Stylesheet State ---
    public static void pushDefaultCollation(String uri) { getController().pushDefaultCollation(uri); }
    public static void popDefaultCollation() { getController().popDefaultCollation(); }
    public static void pushBackwardsCompatible(boolean bc) {
        Controller ctrl = getController();
        if (bc && !ctrl.isBackwardsCompatibilityEnabled()) {
            throw new DynamicError("XTDE0160", "Backwards-compatible behavior is not enabled in this processor configuration");
        }
        ctrl.backwardsCompatibleStack().push(bc);
    }
    public static void popBackwardsCompatible() { if (!getController().backwardsCompatibleStack().isEmpty()) getController().backwardsCompatibleStack().pop(); }
    public static void setInstructionBackwardsCompatible(boolean bc) { pushBackwardsCompatible(bc); }
    public static void clearInstructionBackwardsCompatible() { popBackwardsCompatible(); }
    public static boolean isCurrentBackwardsCompatible() { Controller ctrl = Controller.current(); return ctrl != null && !ctrl.backwardsCompatibleStack().isEmpty() && ctrl.backwardsCompatibleStack().peek(); }
    public static void pushBaseUri(String uri) { getController().pushBaseUri(uri); }
    public static void popBaseUri(String uri) { getController().popBaseUri(uri); }
    public static String currentBaseUri() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.baseUri() : null; }
    public static void setBaseOutputUri(String uri) { getController().setBaseOutputUri(uri); }
    public static String getBaseOutputUri() { return getController().baseOutputUri(); }
    public static void pushRegexGroups(String[] groups) { getController().pushRegexGroups(groups); }
    public static void popRegexGroups() { getController().popRegexGroups(); }
    public static String regexGroup(int num) { return getController().regexGroup(num); }
    public static void setAssertionsEnabled(boolean enabled) { getController().setAssertionsEnabled(enabled); }
    public static boolean areAssertionsEnabled() { return getController().assertionsEnabled(); }
    public static void setDynamicEvaluationEnabled(boolean enabled) { getController().setDynamicEvaluationEnabled(enabled); }
    public static boolean isDynamicEvaluationEnabled() { return getController().dynamicEvaluationEnabled(); }
    public static void setRawResultSequence(Sequence seq) { getController().setRawResultSequence(seq); }
    public static Sequence getRawResultSequence() { return getController().rawResultSequence(); }
    public static void setCurrentResultDocumentHandler(ResultDocumentHandler handler) { getController().setResultDocumentHandler(handler); }
    public static void setInitialContextNode(int nodeId) { getController().setInitialContextNode(nodeId); }
    public static int getInitialContextNode(NodeStore store) { return TransformDispatchSupport.getInitialContextNode(store); }
    public static void setInitialDocument(NodeStore store) { getController().setInitialDocument(store); }
    public static void setCurrentStylesheetStore(NodeStore store) { getController().setStylesheetStore(store); }
    public static NodeStore getCurrentStylesheetStore() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.stylesheetStore() : null; }
    public static void setCurrentStylesheet(Object stylesheet) { getController().setAttachment("stylesheet", stylesheet); }
    public static Object getCurrentStylesheet() { Controller ctrl = Controller.current(); return ctrl != null ? ctrl.getAttachment("stylesheet") : null; }

    // --- Domain Runtime Delegation ---
    public static Sequence unparsedText(String href, String encoding) { return UnparsedTextRuntime.unparsedText(Controller.current(), href, encoding); }
    public static Sequence unparsedTextLines(String href, String encoding) { return UnparsedTextRuntime.unparsedTextLines(Controller.current(), href, encoding); }
    public static Sequence unparsedTextAvailable(String href, String encoding) { return UnparsedTextRuntime.unparsedTextAvailable(Controller.current(), href, encoding); }
    public static Sequence doc(Controller ctrl, String uri, NodeStore currentStore, String explicitBaseUri) { return DocumentRuntime.doc(ctrl, uri, currentStore, explicitBaseUri); }
    public static Sequence doc(String uri, NodeStore currentStore) { return DocumentRuntime.doc(Controller.current(), uri, currentStore); }
    public static Sequence currentResultDocument() { return getController().currentOutputUri(); }
    public static Sequence lookupKey(NodeStore store, int contextNode, Sequence keyNameSeq, Sequence keyValSeq, Sequence topSeq) { return KeyRuntime.lookupKey(getController(), store, contextNode, keyNameSeq, keyValSeq, topSeq); }
    public static Sequence lookupId(NodeStore store, int contextNode, Sequence idSeq, Sequence topSeq) { return KeyRuntime.lookupId(getController(), store, contextNode, idSeq, topSeq); }
    public static Sequence lookupIdref(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) { return KeyRuntime.lookupIdref(getController(), store, contextNode, idRefsSeq, topSeq); }
    public static Sequence lookupElementWithId(NodeStore store, int contextNode, Sequence idRefsSeq, Sequence topSeq) { return KeyRuntime.lookupElementWithId(getController(), store, contextNode, idRefsSeq, topSeq); }
    public static Sequence getAccumulatorValue(NodeStore store, int contextNode, String accName, boolean isAfter) { return AccumulatorRuntime.getAccumulatorValue(getController(), store, contextNode, accName, isAfter); }
    public static Sequence getCurrentGroup(NodeStore store) { return getController().getCurrentGroup(store); }
    public static Sequence getCurrentGroup() { return getController().getCurrentGroup(); }
    public static Sequence getCurrentGroupingKey() { return getController().getCurrentGroupingKey(); }
    public static void pushGroupingContext(NodeStore store, int[] group, Sequence key) { getController().pushGroupingContext(store, group, key); }
    public static void pushGroupingContext(int[] group, Sequence key) { getController().pushGroupingContext(group, key); }
    public static void popGroupingContext() { getController().popGroupingContext(); }
    public static void pushMergeContext(Controller.MergeGroup grp) { getController().pushMergeContext(grp); }
    public static void popMergeContext() { getController().popMergeContext(); }
    public static Sequence getCurrentMergeGroup(String sourceName) { return getController().getCurrentMergeGroup(sourceName); }
    public static Sequence getCurrentMergeKey() { return getController().getCurrentMergeKey(); }

    // --- Function Execution, Errors & Validation ---
    public static FunctionDefinition getFunction(String name, int arity) { return TransformDispatchSupport.getFunction(name, arity); }
    public static boolean hasFunction(String name, int arity) { return TransformDispatchSupport.hasFunction(name, arity); }
    public static FunctionDefinition getFunctionByQName(String uri, String local, int arity) { return TransformDispatchSupport.getFunctionByQName(uri, local, arity); }
    public static Sequence executeFunction(NodeStore store, int contextNode, String name, List<Sequence> args) { return TransformInstructionHelper.executeFunction(getController(), store, contextNode, name, args); }
    public static void throwAbstractFunctionError(String name) { TransformInstructionHelper.throwAbstractFunctionError(name); }
    public static void validateContextItem(Controller ctrl, NodeStore store, int contextNode, SequenceType asType, String use) { TransformInstructionHelper.validateContextItem(ctrl, store, contextNode, asType, use); }
    public static int validateGlobalContextItem(Controller ctrl, NodeStore store, int initNode, String use, SequenceType asType, boolean libraryRequired) { return TransformDispatchSupport.validateGlobalContextItem(ctrl, store, initNode, use, asType, libraryRequired); }
    public static void emitCapturedDocument(XmlSerializer captureSerializer, XmlSerializer targetSerializer) { TransformInstructionHelper.emitCapturedDocument(captureSerializer, targetSerializer); }
    public static void throwAbstractTemplateError(String name) { TransformInstructionHelper.throwAbstractTemplateError(name); }
    public static void throwInitialModePrivateOrNotFound(String name) { TransformInstructionHelper.throwInitialModePrivateOrNotFound(name); }
    public static void throwInitialTemplateNotFound(String name) { TransformInstructionHelper.throwInitialTemplateNotFound(name); }
    public static void throwInitialTemplatePrivate(String name) { TransformInstructionHelper.throwInitialTemplatePrivate(name); }
    public static void throwAbsentContextItem() { TransformInstructionHelper.throwAbsentContextItem(); }
    public static void raiseUnsupportedInstruction(String name) { TransformInstructionHelper.raiseUnsupportedInstruction(name); }
    public static void enterMessage() { MessageRuntime.enterMessage(getController()); }
    public static void exitMessage() { MessageRuntime.exitMessage(getController()); }
    public static boolean isInMessage() { return MessageRuntime.isInMessage(getController()); }
    public static boolean isValidQName(String name) { return TypeValidator.isValidQName(name); }
    public static boolean isValidNCName(String s) { return TypeValidator.isValidNCName(s); }
    public static void resetStreamCursorIfStreaming() { TransformInstructionHelper.resetStreamCursorIfStreaming(); }

    // --- Expression Bytecode Compiler Entry Points ---
    public static Sequence selectChildElements(Controller controller, NodeStore store, int contextNode) { return TransformExpressionHelper.selectChildElements(controller, store, contextNode); }
    public static Sequence selectChildByName(Controller controller, NodeStore store, int contextNode, String localName) { return TransformExpressionHelper.selectChildByName(controller, store, contextNode, localName); }
    public static Sequence selectChildByName(Controller controller, NodeStore store, int contextNode, String localName, int preResolvedFp) { return TransformExpressionHelper.selectChildByName(controller, store, contextNode, localName, preResolvedFp); }
    public static Sequence selectChildByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) { return TransformExpressionHelper.selectChildByUriAndLocalName(controller, store, contextNode, uri, localName); }
    public static Sequence selectChildByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName, int preResolvedFp) { return TransformExpressionHelper.selectChildByUriAndLocalName(controller, store, contextNode, uri, localName, preResolvedFp); }
    public static Sequence selectAttribute(Controller controller, NodeStore store, int contextNode, String localName) { return TransformExpressionHelper.selectAttribute(controller, store, contextNode, localName); }
    public static Sequence selectAttribute(Controller controller, NodeStore store, int contextNode, String localName, int preResolvedFp) { return TransformExpressionHelper.selectAttribute(controller, store, contextNode, localName, preResolvedFp); }
    public static Sequence selectAttributeByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName) { return TransformExpressionHelper.selectAttributeByUriAndLocalName(controller, store, contextNode, uri, localName); }
    public static Sequence selectAttributeByUriAndLocalName(Controller controller, NodeStore store, int contextNode, String uri, String localName, int preResolvedFp) { return TransformExpressionHelper.selectAttributeByUriAndLocalName(controller, store, contextNode, uri, localName, preResolvedFp); }
    public static Sequence selectAllAttributes(Controller controller, NodeStore store, int contextNode) { return TransformExpressionHelper.selectAllAttributes(controller, store, contextNode); }
    public static Sequence add(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.add(ctrl, left, right); }
    public static Sequence subtract(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.subtract(ctrl, left, right); }
    public static Sequence multiply(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.multiply(ctrl, left, right); }
    public static Sequence divide(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.divide(ctrl, left, right); }
    public static Sequence integerDivide(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.integerDivide(ctrl, left, right); }
    public static Sequence mod(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.mod(ctrl, left, right); }
    public static Sequence unaryPlus(Controller ctrl, Sequence seq) { return TransformExpressionHelper.unaryPlus(ctrl, seq); }
    public static Sequence negateSequence(Controller ctrl, Sequence seq) { return TransformExpressionHelper.negateSequence(ctrl, seq); }
    public static Sequence generalEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalEqual(ctrl, left, right); }
    public static Sequence generalNotEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalNotEqual(ctrl, left, right); }
    public static Sequence valueEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueEqual(ctrl, left, right); }
    public static Sequence valueNotEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueNotEqual(ctrl, left, right); }
    public static Sequence generalLessThan(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalLessThan(ctrl, left, right); }
    public static Sequence generalLessOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalLessOrEqual(ctrl, left, right); }
    public static Sequence generalGreaterThan(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalGreaterThan(ctrl, left, right); }
    public static Sequence generalGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.generalGreaterOrEqual(ctrl, left, right); }
    public static Sequence valueLessThan(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueLessThan(ctrl, left, right); }
    public static Sequence valueLessOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueLessOrEqual(ctrl, left, right); }
    public static Sequence valueGreaterThan(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueGreaterThan(ctrl, left, right); }
    public static Sequence valueGreaterOrEqual(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.valueGreaterOrEqual(ctrl, left, right); }
    @SuppressWarnings("unchecked")
    public static Sequence generalCompareWithNamespaces(Controller ctrl, Sequence left, Sequence right, String opName, Object nsMap) { return TransformExpressionHelper.generalCompareWithNamespaces(ctrl, left, right, opName, (Map<String, String>) nsMap); }
    public static Sequence concatOperator(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.concatOperator(ctrl, left, right); }
    public static Sequence range(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.range(ctrl, left, right); }
    public static Sequence union(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.union(ctrl, left, right); }
    public static Sequence intersect(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.intersect(ctrl, left, right); }
    public static Sequence except(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.except(ctrl, left, right); }
    public static Sequence nodeIs(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.nodeIs(ctrl, left, right); }
    public static Sequence nodeBefore(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.nodeBefore(ctrl, left, right); }
    public static Sequence nodeAfter(Controller ctrl, Sequence left, Sequence right) { return TransformExpressionHelper.nodeAfter(ctrl, left, right); }
    public static boolean isStreamingFocusActive(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.isStreamingFocusActive(ctrl, store, contextNode); }
    public static Sequence fnPosition(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnPosition(ctrl, store, contextNode); }
    public static Sequence fnLast(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnLast(ctrl, store, contextNode); }
    public static Sequence fnString(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnString(ctrl, store, contextNode); }
    public static Sequence fnNumber(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnNumber(ctrl, store, contextNode); }
    public static Sequence fnStringLength(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnStringLength(ctrl, store, contextNode); }
    public static Sequence fnNormalizeSpace(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnNormalizeSpace(ctrl, store, contextNode); }
    public static Sequence fnData(Controller ctrl, NodeStore store, int contextNode) { return TransformExpressionHelper.fnData(ctrl, store, contextNode); }
    public static Sequence callBuiltInFunction(Controller ctrl, String uri, String localName, Sequence[] args) { return TransformExpressionHelper.callBuiltInFunction(ctrl, uri, localName, args); }
    public static String avtPartToString(Controller ctrl, Sequence seq) { return TransformExpressionHelper.avtPartToString(ctrl, seq); }
    public static void appendAvtPart(Controller ctrl, StringBuilder sb, Sequence seq) { TransformExpressionHelper.appendAvtPart(ctrl, sb, seq); }
}

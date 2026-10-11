package de.lyca.dagny.compiler.xslt.exec;

import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;
import de.lyca.dagny.runtime.serializer.ResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.InMemoryResultDocumentHandler;
import de.lyca.dagny.runtime.serializer.OutputProperties;

import de.lyca.dagny.compiler.xslt.model.NamespaceInstruction;

import de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.error.XsltDynamicError;

import java.util.Comparator;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.XPathNode;
import de.lyca.dagny.compiler.xslt.dispatch.DispatchResult;
import de.lyca.dagny.compiler.xslt.dispatch.TemplateDispatcher;
import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.compiler.xslt.model.*;
import de.lyca.dagny.runtime.serializer.XmlSerializer;
import de.lyca.dagny.runtime.serializer.RecordingXmlSerializer;
import de.lyca.dagny.runtime.axis.AxisKind;
import de.lyca.dagny.runtime.axis.AxisNavigator;
import de.lyca.dagny.runtime.axis.NodeFilters;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NodeSequence;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.io.StringWriter;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;

/**
 * Executes XSLT 3.0 transformations over {@link NodeStore} trees.
 */
public final class XsltTransformer {

    private static final TemplateRule ABSENT_RULE = new TemplateRule(null, null, -1.0, null, null, null);
    private final Deque<TemplateRule> ruleStack = new ArrayDeque<>();
    private ResultDocumentHandler resultDocumentHandler;

    public void setResultDocumentHandler(ResultDocumentHandler handler) {
        this.resultDocumentHandler = handler;
    }


    public String transform(Stylesheet stylesheet, NodeStore store) {
        StringWriter writer = new StringWriter();
        XmlSerializer serializer = new XmlSerializer(writer);
        transform(stylesheet, store, serializer);
        return writer.toString();
    }

    public void transform(Stylesheet stylesheet, NodeStore store, XmlSerializer serializer) {
        transform(stylesheet, store, stylesheet.defaultMode(), null, serializer);
    }

    public void transform(Stylesheet stylesheet, NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        if (!Controller.CURRENT.isBound()) {
            Controller active = BytecodeRuntimeHelper.getController();
            if (resultDocumentHandler != null) {
                active.setResultDocumentHandler(resultDocumentHandler);
            }
            final Controller finalActive = active;
            try {
                ScopedValue.where(Controller.CURRENT, finalActive).run(() ->
                        doTransform(stylesheet, store, initialMode, initialTemplate, serializer));
            } finally {
                BytecodeRuntimeHelper.clearUnboundController();
            }
        } else {
            if (resultDocumentHandler != null) {
                Controller.current().setResultDocumentHandler(resultDocumentHandler);
            }
            doTransform(stylesheet, store, initialMode, initialTemplate, serializer);
        }
    }

    private void doTransform(Stylesheet stylesheet, NodeStore store, String initialMode, String initialTemplate, XmlSerializer serializer) {
        BytecodeRuntimeHelper.setCurrentKeys(stylesheet.keys());
        if (stylesheet.functions() != null) {
            for (FunctionDefinition f : stylesheet.functions()) {
                BytecodeRuntimeHelper.registerFunction(f);
            }
        }
        TemplateDispatcher dispatcher = new TemplateDispatcher(stylesheet);
        Map<String, Sequence> variables = new HashMap<>();

        // Initialize global variables
        for (VariableInstruction var : stylesheet.globalVariables()) {
            Sequence val;
            if (var.selectAst() != null) {
                val = XPathEvaluator.eval(var.selectAst(), store, store.getDocumentNode(), variables);
            } else if (var.body() != null && !var.body().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : var.body()) {
                    if (child instanceof LiteralText lt) sb.append(lt.text());
                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                }
                val = StringValue.of(sb.toString());
            } else {
                val = var.asType() != null ? Sequence.empty() : StringValue.EMPTY;
            }
            if (var.asType() != null) {
                val = BytecodeRuntimeHelper.validateAndCoerce(var.name(), val, var.asType().toString());
            }
            variables.put(var.name(), val);
        }

        TemplateRule targetRule = null;
        if (initialTemplate != null) {
            targetRule = stylesheet.findTemplateByName(initialTemplate);
            if (targetRule == null) {
                throw new XsltDynamicError("XTDE0040", "Initial template not found: " + initialTemplate);
            }
        } else if (stylesheet.templates().stream().noneMatch(t -> t.matchPattern() != null)) {
            targetRule = stylesheet.findTemplateByName("xsl:initial-template");
        }

        String effectiveMode = initialMode != null ? initialMode : stylesheet.defaultMode();
        if (targetRule != null) {
            executeInstructions(targetRule.body(), store, store.getDocumentNode(), effectiveMode,
                    dispatcher, serializer, variables, targetRule.importPrecedence(), stylesheet);
        } else {
            applyTemplates(store, store.getDocumentNode(), effectiveMode, dispatcher, serializer, variables, stylesheet);
        }
    }

    private void applyTemplates(NodeStore store, int contextNode, String mode,
                                TemplateDispatcher dispatcher, XmlSerializer serializer,
                                Map<String, Sequence> variables, Stylesheet stylesheet) {
        DispatchResult dispatch = dispatcher.dispatch(store, contextNode, mode);

        if (!dispatch.isBuiltIn()) {
            TemplateRule rule = dispatch.rule();
            ruleStack.push(rule);
            try {
                if (rule.asType() != null) {
                    BytecodeRuntimeHelper.enterTemplate(rule.importPrecedence(), rule.asType().toString());
                    try {
                        executeInstructions(rule.body(), store, contextNode, mode, dispatcher, serializer, variables, rule.importPrecedence(), stylesheet);
                    } finally {
                        BytecodeRuntimeHelper.exitTemplate(serializer);
                    }
                } else {
                    executeInstructions(rule.body(), store, contextNode, mode, dispatcher, serializer, variables, rule.importPrecedence(), stylesheet);
                }
            } finally {
                ruleStack.pop();
            }
            return;
        }

        // Handle built-in fallback actions
        switch (dispatch.builtInAction()) {
            case APPLY_TEMPLATES_CHILDREN -> {
                NodeSequence children = AxisNavigator.select(AxisKind.CHILD, store, contextNode, NodeFilters.anyNode());
                children.forEachNodeId(childId ->
                        applyTemplates(store, childId, mode, dispatcher, serializer, variables, stylesheet)
                );
            }
            case VALUE_OF_STRING -> {
                String str = store.getStringValue(contextNode);
                serializer.characters(str, false);
            }
            case NO_OP -> {
                // Ignore comments, PIs, etc.
            }
        }
    }

    private void executeInstructions(List<XsltInstruction> instructions, NodeStore store,
                                     int contextNode, String mode, TemplateDispatcher dispatcher,
                                     XmlSerializer serializer, Map<String, Sequence> variables,
                                     int currentImportPrecedence, Stylesheet stylesheet) {
        for (XsltInstruction inst : instructions) {
            executeInstruction(inst, store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
        }
    }

    private void executeInstruction(XsltInstruction inst, NodeStore store,
                                    int contextNode, String mode, TemplateDispatcher dispatcher,
                                    XmlSerializer serializer, Map<String, Sequence> variables,
                                    int currentImportPrecedence, Stylesheet stylesheet) {
        if (inst instanceof LiteralResultElement elem) {
            serializer.startElement(elem.prefix(), elem.localName(), elem.uri());
            applyAttributeSets(elem.useAttributeSets(), store, contextNode, serializer, variables, stylesheet);
            for (var entry : elem.attributes().entrySet()) {
                String attrVal = evaluateAvt(entry.getValue(), store, contextNode, variables);
                serializer.attribute(entry.getKey(), attrVal);
            }
            executeInstructions(elem.children(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            serializer.endElement(elem.prefix(), elem.localName());
        } else if (inst instanceof LiteralText text) {
            BytecodeRuntimeHelper.recordTemplateText(text.text());
            serializer.characters(text.text(), false);
        } else if (inst instanceof TextInstruction textInst) {
            BytecodeRuntimeHelper.recordTemplateText(textInst.text());
            serializer.characters(textInst.text(), textInst.disableOutputEscaping());
        } else if (inst instanceof EvaluateInstruction evalInst) {
            Map<String, Sequence> localVars = new HashMap<>(variables);
            for (WithParamInstruction wp : evalInst.withParams()) {
                Sequence val = wp.selectAst() != null
                        ? XPathEvaluator.eval(wp.selectAst(), store, contextNode, variables)
                        : Sequence.empty();
                if (wp.asType() != null) {
                    val = BytecodeRuntimeHelper.validateAndCoerce(wp.name(), val, wp.asType().toString());
                }
                localVars.put(wp.name(), val);
            }
            int targetContext = contextNode;
            if (evalInst.contextItemAst() != null) {
                Sequence targetSeq = XPathEvaluator.eval(evalInst.contextItemAst(), store, contextNode, localVars);
                if (targetSeq.head() instanceof NodeItem ni) {
                    targetContext = ni.nodeId();
                }
            }
            String dynamicQuery = evalInst.xpath();
            if (evalInst.xpathAst() != null) {
                Sequence querySeq = XPathEvaluator.eval(evalInst.xpathAst(), store, contextNode, localVars);
                if (!querySeq.isEmpty()) {
                    dynamicQuery = querySeq.head().stringValue();
                }
            }
            if (dynamicQuery != null && !dynamicQuery.isEmpty()) {
                XPathNode dynamicAst = XPathParser.parse(dynamicQuery);
                Sequence result = XPathEvaluator.eval(dynamicAst, store, targetContext, localVars);
                if (result != null && !result.isEmpty()) {
                    if (result.size() == 1) {
                        serializer.characters(result.head().stringValue(), false);
                    } else {
                        StringBuilder sb = new StringBuilder();
                        SequenceIterator it = result.iterate();
                        boolean first = true;
                        while (it.hasNext()) {
                            if (!first) sb.append(' ');
                            sb.append(it.next().stringValue());
                            first = false;
                        }
                        serializer.characters(sb.toString(), false);
                    }
                }
            }
        } else if (inst instanceof ValueOfInstruction valueOf) {
            if (valueOf.body() != null && !valueOf.body().isEmpty()) {
                de.lyca.dagny.runtime.serializer.RecordingXmlSerializer recorder = new de.lyca.dagny.runtime.serializer.RecordingXmlSerializer();
                executeInstructions(valueOf.body(), store, contextNode, mode, dispatcher, recorder, variables, currentImportPrecedence, stylesheet);
                String text = recorder.recordedText();
                BytecodeRuntimeHelper.recordTemplateText(text);
                serializer.characters(text, valueOf.disableOutputEscaping());
            } else {
                Sequence seq = XPathEvaluator.eval(valueOf.selectAst(), store, contextNode, variables);
            if (seq != null && !seq.isEmpty()) {
                BytecodeRuntimeHelper.recordTemplateItems(seq);
                if (seq.size() == 1) {
                    serializer.characters(seq.head().stringValue(), valueOf.disableOutputEscaping());
                } else {
                    String sep = valueOf.separator() != null
                            ? (valueOf.separator().contains("{")
                               ? evaluateAvt(AttributeValueTemplate.parse(valueOf.separator()), store, contextNode, variables)
                               : valueOf.separator())
                            : " ";
                    StringBuilder sb = new StringBuilder();
                    SequenceIterator it = seq.iterate();
                    boolean first = true;
                    while (it.hasNext()) {
                        if (!first) sb.append(sep);
                        sb.append(it.next().stringValue());
                        first = false;
                    }
                    serializer.characters(sb.toString(), valueOf.disableOutputEscaping());
                }
            }
            }
        } else if (inst instanceof ApplyTemplatesInstruction apply) {
            String targetMode;
            if ("#current".equals(apply.mode())) {
                targetMode = mode;
            } else if ("#unnamed".equals(apply.mode())) {
                targetMode = "#default";
            } else if (apply.mode() != null && !"#default".equals(apply.mode())) {
                targetMode = apply.mode();
            } else {
                targetMode = stylesheet.defaultMode();
            }
            if (apply.selectAst() != null) {
                Sequence seq = XPathEvaluator.eval(apply.selectAst(), store, contextNode, variables);
                if (seq instanceof NodeSequence ns) {
                    ns.forEachNodeId(nodeId ->
                            applyTemplates(store, nodeId, targetMode, dispatcher, serializer, variables, stylesheet)
                    );
                } else {
                    for (int i = 0; i < seq.size(); i++) {
                        if (seq.itemAt(i) instanceof NodeItem ni) {
                            applyTemplates(store, ni.nodeId(), targetMode, dispatcher, serializer, variables, stylesheet);
                        }
                    }
                }
            } else {
                NodeSequence children = AxisNavigator.select(AxisKind.CHILD, store, contextNode, NodeFilters.anyNode());
                children.forEachNodeId(childId ->
                        applyTemplates(store, childId, targetMode, dispatcher, serializer, variables, stylesheet)
                );
            }
        } else if (inst instanceof CallTemplateInstruction call) {
            TemplateRule target = stylesheet.templates().stream()
                    .filter(t -> call.name() != null && call.name().equals(t.name()))
                    .max(Comparator.comparingInt(TemplateRule::importPrecedence))
                    .orElse(null);
            if (target != null) {
                Map<String, Sequence> callVars = new HashMap<>(variables);
                for (WithParamInstruction wp : call.withParams()) {
                    Sequence pVal = wp.selectAst() != null
                            ? XPathEvaluator.eval(wp.selectAst(), store, contextNode, variables)
                            : Sequence.empty();
                    if (wp.asType() != null) {
                        pVal = BytecodeRuntimeHelper.validateAndCoerce(wp.name(), pVal, wp.asType().toString());
                    }
                    callVars.put(wp.name(), pVal);
                    if (wp.name() != null) {
                        if (wp.name().startsWith("Q{") && wp.name().contains("}")) {
                            callVars.putIfAbsent(wp.name().substring(wp.name().indexOf('}') + 1), pVal);
                        } else if (wp.name().contains(":")) {
                            callVars.putIfAbsent(wp.name().substring(wp.name().indexOf(':') + 1), pVal);
                        }
                    }
                }
                if (target.asType() != null) {
                    BytecodeRuntimeHelper.enterTemplate(target.importPrecedence(), target.asType().toString());
                    try {
                        executeInstructions(target.body(), store, contextNode, mode, dispatcher, serializer, callVars, target.importPrecedence(), stylesheet);
                    } finally {
                        BytecodeRuntimeHelper.exitTemplate(serializer);
                    }
                } else {
                    executeInstructions(target.body(), store, contextNode, mode, dispatcher, serializer, callVars, target.importPrecedence(), stylesheet);
                }
            }
        } else if (inst instanceof ApplyImportsInstruction applyImports) {
            if (ruleStack.isEmpty() || ruleStack.peek() == ABSENT_RULE) {
                throw new XsltDynamicError("XTDE0560", "xsl:apply-imports cannot be evaluated when there is no current template rule");
            }
            TemplateRule currentRule = ruleStack.peek();
            int callerImportPrec = currentRule.importPrecedence();
            int currentMinImportPrecedence = currentRule.minImportPrecedence();
            DispatchResult dispatch = dispatcher.dispatchImports(store, contextNode, mode, callerImportPrec, currentMinImportPrecedence);
            if (!dispatch.isBuiltIn()) {
                Map<String, Sequence> callVars = new HashMap<>(variables);
                for (WithParamInstruction wp : applyImports.withParams()) {
                    Sequence val = wp.selectAst() != null
                            ? XPathEvaluator.eval(wp.selectAst(), store, contextNode, variables)
                            : Sequence.empty();
                    if (wp.asType() != null) {
                        val = BytecodeRuntimeHelper.validateAndCoerce(wp.name(), val, wp.asType().toString());
                    }
                    callVars.put(wp.name(), val);
                }
                ruleStack.push(dispatch.rule());
                try {
                    executeInstructions(dispatch.rule().body(), store, contextNode, mode, dispatcher, serializer, callVars, dispatch.rule().importPrecedence(), stylesheet);
                } finally {
                    ruleStack.pop();
                }
            } else {
                switch (dispatch.builtInAction()) {
                    case APPLY_TEMPLATES_CHILDREN -> {
                        NodeSequence children = AxisNavigator.select(AxisKind.CHILD, store, contextNode, NodeFilters.anyNode());
                        children.forEachNodeId(childId ->
                                applyTemplates(store, childId, mode, dispatcher, serializer, variables, stylesheet)
                        );
                    }
                    case VALUE_OF_STRING -> {
                        String str = store.getStringValue(contextNode);
                        serializer.characters(str, false);
                    }
                    case NO_OP -> {}
                }
            }
        } else if (inst instanceof NextMatchInstruction nextMatch) {
            if (ruleStack.isEmpty() || ruleStack.peek() == ABSENT_RULE) {
                throw new XsltDynamicError("XTDE0560", "xsl:next-match cannot be evaluated when there is no current template rule");
            }
            TemplateRule currentRule = ruleStack.peek();
            DispatchResult dispatch = dispatcher.dispatchNextMatch(store, contextNode, mode, currentRule);
            if (!dispatch.isBuiltIn()) {
                Map<String, Sequence> callVars = new HashMap<>(variables);
                for (WithParamInstruction wp : nextMatch.withParams()) {
                    Sequence val = wp.selectAst() != null
                            ? XPathEvaluator.eval(wp.selectAst(), store, contextNode, variables)
                            : Sequence.empty();
                    if (wp.asType() != null) {
                        val = BytecodeRuntimeHelper.validateAndCoerce(wp.name(), val, wp.asType().toString());
                    }
                    callVars.put(wp.name(), val);
                }
                ruleStack.push(dispatch.rule());
                try {
                    executeInstructions(dispatch.rule().body(), store, contextNode, mode, dispatcher, serializer, callVars, dispatch.rule().importPrecedence(), stylesheet);
                } finally {
                    ruleStack.pop();
                }
            } else {
                switch (dispatch.builtInAction()) {
                    case APPLY_TEMPLATES_CHILDREN -> {
                        NodeSequence children = AxisNavigator.select(AxisKind.CHILD, store, contextNode, NodeFilters.anyNode());
                        children.forEachNodeId(childId ->
                                applyTemplates(store, childId, mode, dispatcher, serializer, variables, stylesheet)
                        );
                    }
                    case VALUE_OF_STRING -> {
                        String str = store.getStringValue(contextNode);
                        serializer.characters(str, false);
                    }
                    case NO_OP -> {}
                }
            }
        } else if (inst instanceof ForEachInstruction forEach) {
            Sequence seq = XPathEvaluator.eval(forEach.selectAst(), store, contextNode, variables);
            ruleStack.push(ABSENT_RULE);
            try {
                if (seq instanceof NodeSequence ns) {
                    ns.forEachNodeId(nodeId ->
                            executeInstructions(forEach.body(), store, nodeId, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet)
                    );
                } else {
                    for (int i = 0; i < seq.size(); i++) {
                        Item itm = seq.itemAt(i);
                        if (itm != null) {
                            int nodeId = (itm instanceof NodeItem ni)
                                    ? ni.nodeId()
                                    : BytecodeRuntimeHelper.registerSyntheticItem(itm);
                            executeInstructions(forEach.body(), store, nodeId, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
                        }
                    }
                }
            } finally {
                ruleStack.pop();
            }
        } else if (inst instanceof SequenceInstruction seq) {
            if (seq.selectAst() != null) {
                Sequence result = XPathEvaluator.eval(seq.selectAst(), store, contextNode, variables);
                if (result != null && !result.isEmpty()) {
                    BytecodeRuntimeHelper.recordTemplateItems(result);
                    if (BytecodeRuntimeHelper.isTemplateReturningSequence()) {
                        return;
                    }
                    SequenceIterator it = result.iterate();
                    boolean prevWasAtomic = false;
                    while (it.hasNext()) {
                        Item item = it.next();
                        if (item instanceof NodeItem ni) {
                            BytecodeRuntimeHelper.serializeNodeSubtree(store, ni.nodeId(), serializer);
                            prevWasAtomic = false;
                        } else {
                            if (prevWasAtomic) {
                                serializer.characters(" ", false);
                            }
                            serializer.characters(item.stringValue(), false);
                            prevWasAtomic = true;
                        }
                    }
                }
            }
            if (seq.children() != null && !seq.children().isEmpty()) {
                executeInstructions(seq.children(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            }
        } else if (inst instanceof IfInstruction ifInst) {
            Sequence testRes = XPathEvaluator.eval(ifInst.testAst(), store, contextNode, variables);
            if (XdmCoercion.effectiveBooleanValue(testRes)) {
                executeInstructions(ifInst.body(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            }
        } else if (inst instanceof ChooseInstruction choose) {
            boolean matched = false;
            for (var when : choose.whenClauses()) {
                Sequence testRes = XPathEvaluator.eval(when.testAst(), store, contextNode, variables);
                if (XdmCoercion.effectiveBooleanValue(testRes)) {
                    executeInstructions(when.body(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
                    matched = true;
                    break;
                }
            }
            if (!matched && !choose.otherwise().isEmpty()) {
                executeInstructions(choose.otherwise(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            }
        } else if (inst instanceof ElementInstruction dynElem) {
            String fullName = evaluateAvt(AttributeValueTemplate.parse(dynElem.nameAvt()), store, contextNode, variables);
            String prefix = "";
            String local = fullName;
            int colon = fullName.indexOf(':');
            if (colon > 0) {
                prefix = fullName.substring(0, colon);
                local = fullName.substring(colon + 1);
            }
            serializer.startElement(prefix, local);
            applyAttributeSets(dynElem.useAttributeSets(), store, contextNode, serializer, variables, stylesheet);
            executeInstructions(dynElem.children(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            serializer.endElement(prefix, local);
        } else if (inst instanceof CopyInstruction copyInst) {
            boolean canHaveChildren = BytecodeRuntimeHelper.copyStart(store, contextNode, copyInst.copyNamespaces(), serializer);
            if (canHaveChildren) {
                applyAttributeSets(copyInst.useAttributeSets(), store, contextNode, serializer, variables, stylesheet);
                executeInstructions(copyInst.children(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
                BytecodeRuntimeHelper.copyEnd(store, contextNode, serializer);
            }
        } else if (inst instanceof CopyOfInstruction copyOfInst) {
            XPathNode ast = copyOfInst.selectAst() != null ? copyOfInst.selectAst() : (copyOfInst.select() != null ? XPathParser.parse(copyOfInst.select()) : null);
            BytecodeRuntimeHelper.copyOf(store, contextNode, ast, copyOfInst.copyNamespaces(), serializer);
        } else if (inst instanceof CommentInstruction commentInst) {
            String staticVal = "";
            XPathNode selectAst = commentInst.selectAst() != null ? commentInst.selectAst() : (commentInst.select() != null ? XPathParser.parse(commentInst.select()) : null);
            if (selectAst == null && commentInst.children() != null) {
                for (XsltInstruction c : commentInst.children()) {
                    if (c instanceof ValueOfInstruction voi) {
                        selectAst = voi.selectAst() != null ? voi.selectAst() : (voi.select() != null ? XPathParser.parse(voi.select()) : null);
                        break;
                    } else if (c instanceof LiteralText lt) {
                        staticVal += lt.text();
                    } else if (c instanceof TextInstruction ti) {
                        staticVal += ti.text();
                    }
                }
            }
            BytecodeRuntimeHelper.comment(serializer, store, contextNode, staticVal, selectAst);
        } else if (inst instanceof ProcessingInstructionInstruction piInst) {
            String staticVal = "";
            XPathNode selectAst = piInst.selectAst() != null ? piInst.selectAst() : (piInst.select() != null ? XPathParser.parse(piInst.select()) : null);
            if (selectAst == null && piInst.children() != null) {
                for (XsltInstruction c : piInst.children()) {
                    if (c instanceof ValueOfInstruction voi) {
                        selectAst = voi.selectAst() != null ? voi.selectAst() : (voi.select() != null ? XPathParser.parse(voi.select()) : null);
                        break;
                    } else if (c instanceof LiteralText lt) {
                        staticVal += lt.text();
                    } else if (c instanceof TextInstruction ti) {
                        staticVal += ti.text();
                    }
                }
            }
            BytecodeRuntimeHelper.processingInstruction(serializer, store, contextNode, piInst.nameAvt(), staticVal, selectAst);
        } else if (inst instanceof ConditionalSequenceInstruction condSeq) {
            de.lyca.dagny.runtime.serializer.RecordingXmlSerializer recorder = new de.lyca.dagny.runtime.serializer.RecordingXmlSerializer();
            boolean hasOnNonEmpty = false;
            List<XsltInstruction> regularInsts = new ArrayList<>();
            List<XsltInstruction> onEmptyInsts = new ArrayList<>();
            for (XsltInstruction child : condSeq.instructions()) {
                if (child instanceof OnEmptyInstruction) {
                    onEmptyInsts.add(child);
                } else if (child instanceof OnNonEmptyInstruction) {
                    hasOnNonEmpty = true;
                } else {
                    regularInsts.add(child);
                }
            }

            executeInstructions(regularInsts, store, contextNode, mode, dispatcher, recorder, variables, currentImportPrecedence, stylesheet);
            if (recorder.hasContent()) {
                if (!hasOnNonEmpty) {
                    recorder.replay(serializer);
                } else {
                    List<XsltInstruction> execList = new ArrayList<>();
                    for (XsltInstruction child : condSeq.instructions()) {
                        if (child instanceof OnNonEmptyInstruction onne) {
                            if (onne.select() != null) {
                                execList.add(new ValueOfInstruction(onne.select(), null, false));
                            } else {
                                execList.addAll(onne.children());
                            }
                        } else if (!(child instanceof OnEmptyInstruction)) {
                            execList.add(child);
                        }
                    }
                    executeInstructions(execList, store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
                }
            } else {
                List<XsltInstruction> execList = new ArrayList<>();
                for (XsltInstruction child : onEmptyInsts) {
                    if (child instanceof OnEmptyInstruction one) {
                        if (one.select() != null) {
                            execList.add(new ValueOfInstruction(one.select(), null, false));
                        } else {
                            execList.addAll(one.children());
                        }
                    }
                }
                executeInstructions(execList, store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            }
        } else if (inst instanceof WherePopulatedInstruction wp) {
            for (XsltInstruction child : wp.children()) {
                de.lyca.dagny.runtime.serializer.RecordingXmlSerializer itemRecorder = new de.lyca.dagny.runtime.serializer.RecordingXmlSerializer();
                executeInstructions(List.of(child), store, contextNode, mode, dispatcher, itemRecorder, variables, currentImportPrecedence, stylesheet);
                if (itemRecorder.isPopulated()) {
                    itemRecorder.replay(serializer);
                }
            }
        } else if (inst instanceof MessageInstruction msg) {
            String selectVal = null;
            if (msg.selectAst() != null) {
                Sequence seq = XPathEvaluator.eval(msg.selectAst(), store, contextNode, variables);
                selectVal = !seq.isEmpty() ? seq.head().stringValue() : "";
            } else if (msg.select() != null) {
                XPathNode ast = XPathParser.parse(msg.select());
                Sequence seq = XPathEvaluator.eval(ast, store, contextNode, variables);
                selectVal = !seq.isEmpty() ? seq.head().stringValue() : "";
            }
            String bodyVal = null;
            if (msg.body() != null && !msg.body().isEmpty()) {
                RecordingXmlSerializer recorder = new RecordingXmlSerializer();
                executeInstructions(msg.body(), store, contextNode, mode, dispatcher, recorder, variables, currentImportPrecedence, stylesheet);
                bodyVal = recorder.recordedText();
            }
            String message = BytecodeRuntimeHelper.combineMessage(selectVal, bodyVal);
            String termVal = msg.terminateAvt() != null ? BytecodeRuntimeHelper.evaluateAvt(store, contextNode, msg.terminateAvt()) : "no";
            String codeVal = msg.errorCodeAvt() != null ? BytecodeRuntimeHelper.evaluateAvt(store, contextNode, msg.errorCodeAvt()) : null;
            BytecodeRuntimeHelper.emitMessage(message, termVal, codeVal);
        } else if (inst instanceof NumberInstruction num) {
            XPathNode valAst = num.valueAst() != null ? num.valueAst() : (num.value() != null ? XPathParser.parse(num.value()) : null);
            XPathNode selAst = num.selectAst() != null ? num.selectAst() : (num.select() != null ? XPathParser.parse(num.select()) : null);
            XPathNode cntAst = num.countAst() != null ? num.countAst() : (num.count() != null ? XPathParser.parse(num.count()) : null);
            XPathNode frmAst = num.fromAst() != null ? num.fromAst() : (num.from() != null ? XPathParser.parse(num.from()) : null);
            BytecodeRuntimeHelper.executeNumber(serializer, store, contextNode,
                    valAst, selAst, num.level(), cntAst, frmAst,
                    num.formatAvt(), num.langAvt(), num.letterValueAvt(), num.ordinalAvt(),
                    num.startAtAvt(), num.groupingSeparatorAvt(), num.groupingSizeAvt(),
                    num.backwardsCompatible());
        } else if (inst instanceof AssertInstruction assertInst) {
            String staticVal = "";
            XPathNode selectAst = assertInst.selectAst() != null ? assertInst.selectAst() : (assertInst.select() != null ? XPathParser.parse(assertInst.select()) : null);
            if (selectAst == null && assertInst.children() != null) {
                for (XsltInstruction c : assertInst.children()) {
                    if (c instanceof ValueOfInstruction voi) {
                        selectAst = voi.selectAst() != null ? voi.selectAst() : (voi.select() != null ? XPathParser.parse(voi.select()) : null);
                        break;
                    } else if (c instanceof LiteralText lt) {
                        staticVal += lt.text();
                    } else if (c instanceof TextInstruction ti) {
                        staticVal += ti.text();
                    }
                }
            }
            XPathNode testAst = assertInst.testAst() != null ? assertInst.testAst() : (assertInst.test() != null ? XPathParser.parse(assertInst.test()) : null);
            BytecodeRuntimeHelper.executeAssert(store, contextNode, testAst, assertInst.errorCodeAvt(), staticVal, selectAst);
        } else if (inst instanceof ResultDocumentInstruction rd) {
            String href = evaluateAvt(AttributeValueTemplate.parse(rd.hrefAvt() != null ? rd.hrefAvt() : ""), store, contextNode, variables);
            OutputProperties baseProps = stylesheet.effectiveOutputProperties(rd.format());
            OutputProperties effectiveProps = new OutputProperties(
                    rd.method() != null ? rd.method() : baseProps.method(),
                    baseProps.byteOrderMark(),
                    baseProps.cdataSectionElements(),
                    baseProps.doctypePublic(),
                    baseProps.doctypeSystem(),
                    rd.encoding() != null ? rd.encoding() : baseProps.encoding(),
                    rd.indent() != null ? "yes".equalsIgnoreCase(rd.indent()) : baseProps.indent(),
                    baseProps.mediaType(),
                    rd.omitXmlDeclaration() != null ? "yes".equalsIgnoreCase(rd.omitXmlDeclaration()) : baseProps.omitXmlDeclaration(),
                    baseProps.standalone(),
                    baseProps.version(),
                    baseProps.characterMaps(),
                    baseProps.escapeUriAttributes(),
                    rd.method() != null || baseProps.isMethodExplicit(),
                    baseProps.includeContentType()
            );
            ResultDocumentHandler handler = resultDocumentHandler;
            if (handler == null) {
                handler = new InMemoryResultDocumentHandler();
                this.resultDocumentHandler = handler;
            }
            try {
                XmlSerializer secSerializer = handler.openResultDocument(href, effectiveProps);
                executeInstructions(rd.children(), store, contextNode, mode, dispatcher, secSerializer, variables, currentImportPrecedence, stylesheet);
                handler.closeResultDocument(href, secSerializer);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        } else if (inst instanceof NamespaceInstruction nsInst) {
            String prefix = evaluateAvt(AttributeValueTemplate.parse(nsInst.nameAvt()), store, contextNode, variables);
            String uri;
            if (nsInst.selectAst() != null) {
                Sequence seq = XPathEvaluator.eval(nsInst.selectAst(), store, contextNode, variables);
                uri = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
            } else if (nsInst.select() != null && !nsInst.select().isEmpty()) {
                XPathNode ast = XPathParser.parse(nsInst.select());
                Sequence seq = XPathEvaluator.eval(ast, store, contextNode, variables);
                uri = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
            } else if (nsInst.children() != null && !nsInst.children().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : nsInst.children()) {
                    if (child instanceof LiteralText lt) sb.append(lt.text());
                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                    else if (child instanceof ValueOfInstruction voi) {
                        XPathNode ast = voi.selectAst() != null ? voi.selectAst() : (voi.select() != null ? XPathParser.parse(voi.select()) : null);
                        Sequence seq = ast != null ? XPathEvaluator.eval(ast, store, contextNode, variables) : Sequence.empty();
                        if (seq != null && !seq.isEmpty()) sb.append(seq.head().stringValue());
                    }
                }
                uri = sb.toString();
            } else {
                uri = "";
            }
            serializer.namespace(prefix, uri);
        } else if (inst instanceof AttributeInstruction attrInst) {
            String name = evaluateAvt(AttributeValueTemplate.parse(attrInst.nameAvt()), store, contextNode, variables);
            String val;
            if (attrInst.selectAst() != null) {
                Sequence seq = XPathEvaluator.eval(attrInst.selectAst(), store, contextNode, variables);
                val = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
            } else if (attrInst.select() != null && !attrInst.select().isEmpty()) {
                XPathNode ast = XPathParser.parse(attrInst.select());
                Sequence seq = XPathEvaluator.eval(ast, store, contextNode, variables);
                val = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
            } else if (attrInst.children() != null && !attrInst.children().isEmpty()) {
                de.lyca.dagny.runtime.serializer.RecordingXmlSerializer recorder = new de.lyca.dagny.runtime.serializer.RecordingXmlSerializer();
                executeInstructions(attrInst.children(), store, contextNode, mode, dispatcher, recorder, variables, currentImportPrecedence, stylesheet);
                val = recorder.recordedText();
            } else {
                val = "";
            }
            serializer.attribute(name, val);
        } else if (inst instanceof ParamInstruction param) {
            String local = null;
            if (param.name() != null) {
                if (param.name().startsWith("Q{") && param.name().contains("}")) {
                    local = param.name().substring(param.name().indexOf('}') + 1);
                } else if (param.name().contains(":")) {
                    local = param.name().substring(param.name().indexOf(':') + 1);
                }
            }
            if (variables.containsKey(param.name())) {
                Sequence val = variables.get(param.name());
                if (param.asType() != null) {
                    val = BytecodeRuntimeHelper.validateAndCoerce(param.name(), val, param.asType().toString());
                    variables.put(param.name(), val);
                }
                if (local != null) {
                    variables.putIfAbsent(local, val);
                }
            } else if (local != null && variables.containsKey(local)) {
                Sequence val = variables.get(local);
                if (param.asType() != null) {
                    val = BytecodeRuntimeHelper.validateAndCoerce(param.name(), val, param.asType().toString());
                }
                variables.put(param.name(), val);
            } else {
                if (param.required()) {
                    throw new XsltDynamicError("XTDE0700", "Required parameter not supplied: " + param.name());
                }
                Sequence val = param.selectAst() != null
                        ? XPathEvaluator.eval(param.selectAst(), store, contextNode, variables)
                        : (param.asType() != null ? Sequence.empty() : StringValue.EMPTY);
                if (param.asType() != null) {
                    val = BytecodeRuntimeHelper.validateAndCoerce(param.name(), val, param.asType().toString());
                }
                variables.put(param.name(), val);
                if (local != null) {
                    variables.putIfAbsent(local, val);
                }
            }
        } else if (inst instanceof VariableInstruction var) {
            Sequence val;
            if (var.selectAst() != null) {
                val = XPathEvaluator.eval(var.selectAst(), store, contextNode, variables);
            } else if (var.body() != null && !var.body().isEmpty()) {
                StringBuilder sb = new StringBuilder();
                for (XsltInstruction child : var.body()) {
                    if (child instanceof LiteralText lt) sb.append(lt.text());
                    else if (child instanceof TextInstruction ti) sb.append(ti.text());
                }
                val = StringValue.of(sb.toString());
            } else {
                val = var.asType() != null ? Sequence.empty() : StringValue.EMPTY;
            }
            if (var.asType() != null) {
                val = BytecodeRuntimeHelper.validateAndCoerce(var.name(), val, var.asType().toString());
            }
            variables.put(var.name(), val);
            if (var.name() != null) {
                if (var.name().startsWith("Q{") && var.name().contains("}")) {
                    variables.putIfAbsent(var.name().substring(var.name().indexOf('}') + 1), val);
                } else if (var.name().contains(":")) {
                    variables.putIfAbsent(var.name().substring(var.name().indexOf(':') + 1), val);
                }
            }
        } else if (inst instanceof ForkInstruction fork) {
            if (fork.children() != null) {
                executeInstructions(fork.children(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
            }
        } else if (inst instanceof FallbackInstruction fb) {
            executeInstructions(fb.instructions(), store, contextNode, mode, dispatcher, serializer, variables, currentImportPrecedence, stylesheet);
        } else if (inst instanceof UnsupportedInstruction ui) {
            throw new XsltDynamicError("XTDE1450", "Unknown instruction executed without fallback: " + ui.name());
        }
    }

    private String evaluateAvt(AttributeValueTemplate avt, NodeStore store, int contextNode, Map<String, Sequence> vars) {
        if (!avt.hasExpressions()) {
            StringBuilder sb = new StringBuilder();
            for (var part : avt.parts()) {
                if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                    sb.append(lit.text());
                }
            }
            return sb.toString();
        }

        StringBuilder sb = new StringBuilder();
        for (var part : avt.parts()) {
            if (part instanceof AttributeValueTemplate.LiteralPart lit) {
                sb.append(lit.text());
            } else if (part instanceof AttributeValueTemplate.ExpressionPart expr) {
                if (expr.ast() == null || expr.expr().isEmpty()) {
                    continue;
                }
                Sequence seq = XPathEvaluator.eval(expr.ast(), store, contextNode, vars);
                seq = de.lyca.dagny.runtime.xdm.XdmCoercion.atomize(seq);
                var it = seq.iterate();
                boolean first = true;
                while (it.hasNext()) {
                    if (!first) sb.append(' ');
                    sb.append(it.next().stringValue());
                    first = false;
                }
            }
        }
        return sb.toString();
    }

    private void applyAttributeSets(List<String> setNames, NodeStore store, int contextNode,
                                    XmlSerializer serializer, Map<String, Sequence> variables, Stylesheet stylesheet) {
        if (setNames == null || setNames.isEmpty() || stylesheet == null || stylesheet.attributeSets() == null) return;
        for (String setName : setNames) {
            if (setName != null && !setName.isBlank()) {
                applyAttributeSet(setName.trim(), store, contextNode, serializer, variables, stylesheet);
            }
        }
    }

    private void applyAttributeSet(String setName, NodeStore store, int contextNode,
                                   XmlSerializer serializer, Map<String, Sequence> variables, Stylesheet stylesheet) {
        List<AttributeSetDefinition> matching = new ArrayList<>();
        for (AttributeSetDefinition def : stylesheet.attributeSets()) {
            if (def.name().equals(setName)) {
                matching.add(def);
            }
        }
        matching.sort(Comparator.comparingInt(AttributeSetDefinition::importPrecedence));

        for (AttributeSetDefinition def : matching) {
            if (def.useAttributeSets() != null) {
                for (String used : def.useAttributeSets()) {
                    applyAttributeSet(used, store, contextNode, serializer, variables, stylesheet);
                }
            }
            for (AttributeInstruction attr : def.attributes()) {
                String name = evaluateAvt(AttributeValueTemplate.parse(attr.nameAvt()), store, contextNode, variables);
                String val;
                if (attr.selectAst() != null) {
                    Sequence seq = XPathEvaluator.eval(attr.selectAst(), store, contextNode, variables);
                    val = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
                } else if (attr.select() != null && !attr.select().isEmpty()) {
                    XPathNode ast = XPathParser.parse(attr.select());
                    Sequence seq = XPathEvaluator.eval(ast, store, contextNode, variables);
                    val = (seq != null && !seq.isEmpty()) ? seq.head().stringValue() : "";
                } else if (attr.children() != null && !attr.children().isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    for (XsltInstruction child : attr.children()) {
                        if (child instanceof LiteralText lt) sb.append(lt.text());
                        else if (child instanceof TextInstruction ti) sb.append(ti.text());
                    }
                    val = sb.toString();
                } else {
                    val = "";
                }
                serializer.attribute(name, val);
            }
        }
    }
}

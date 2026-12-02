// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.List;

/**
 * Runtime wrapper binding a declared stylesheet function to its compiled JVM bytecode method
 * ({@code CompiledStylesheet.invokeFunction(index, controller, args)}).
 */
public final class ExecutableFunction implements FunctionDefinition {

    private final int index;
    private final String name;
    private final String namespaceUri;
    private final int arity;
    private final String visibility;
    private final String declaredVisibility;
    private final boolean cached;
    private final String streamability;
    private final List<SequenceType> parameterTypes;
    private final SequenceType returnType;
    private volatile CompiledStylesheet compiled;

    public ExecutableFunction(
            int index,
            String name,
            String namespaceUri,
            int arity,
            String visibility,
            String declaredVisibility,
            boolean cached,
            String streamability,
            List<SequenceType> parameterTypes,
            SequenceType returnType
    ) {
        this.index = index;
        this.name = name;
        this.namespaceUri = namespaceUri != null ? namespaceUri : "";
        this.arity = arity;
        this.visibility = visibility != null ? visibility : "private";
        this.declaredVisibility = declaredVisibility;
        this.cached = cached;
        this.streamability = streamability != null ? streamability : "unclassified";
        this.parameterTypes = parameterTypes != null ? List.copyOf(parameterTypes) : List.of();
        this.returnType = returnType != null ? returnType : SequenceType.ANY;
    }

    public int index() {
        return index;
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public String namespaceUri() {
        return namespaceUri;
    }

    @Override
    public int arity() {
        return arity;
    }

    @Override
    public String visibility() {
        return visibility;
    }

    @Override
    public String declaredVisibility() {
        return declaredVisibility;
    }

    @Override
    public boolean cached() {
        return cached;
    }

    @Override
    public String streamability() {
        return streamability;
    }

    @Override
    public List<SequenceType> parameterTypes() {
        return parameterTypes;
    }

    @Override
    public SequenceType returnType() {
        return returnType;
    }

    public CompiledStylesheet compiled() {
        return compiled;
    }

    public void bind(CompiledStylesheet compiledStylesheet) {
        this.compiled = compiledStylesheet;
    }

    @Override
    public Sequence invoke(NodeStore store, int contextNode, List<Sequence> args, Controller ctrl) {
        Controller effCtrl = ctrl != null ? ctrl : TransformRuntime.getController();
        CompiledStylesheet target = this.compiled;
        if (target == null && effCtrl != null) {
            target = effCtrl.activeCompiledStylesheet();
        }
        if (target == null) {
            target = TransformRuntime.getActiveStylesheet();
        }
        if (target == null) {
            return Sequence.empty();
        }
        Sequence[] argArray = (args != null && !args.isEmpty())
                ? args.toArray(Sequence[]::new)
                : TransformFunctionHelper.EMPTY_ARGS;
        return target.invokeFunction(index, effCtrl, argArray);
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.transform;

import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.xdm.Item;

import java.util.List;

/**
 * Execution frame for template return value capture and type coercion.
 */
public final class TemplateFrame {

    public static final TemplateFrame VOID = new TemplateFrame(null, null, false);
    public static final TemplateFrame BARRIER = new TemplateFrame(null, null, true);

    private final SequenceType asType;
    private final List<Item> outputItems;
    private final boolean barrier;
    private boolean hasDoe;

    public TemplateFrame(SequenceType asType, List<Item> outputItems, boolean barrier) {
        this.asType = asType;
        this.outputItems = outputItems;
        this.barrier = barrier;
        this.hasDoe = false;
    }

    public TemplateFrame(SequenceType asType, List<Item> outputItems) {
        this(asType, outputItems, false);
    }

    public SequenceType asType() {
        return asType;
    }

    public List<Item> outputItems() {
        return outputItems;
    }

    public boolean barrier() {
        return barrier;
    }

    public boolean hasDoe() {
        return hasDoe;
    }

    public void setHasDoe(boolean hasDoe) {
        this.hasDoe = hasDoe;
    }
}

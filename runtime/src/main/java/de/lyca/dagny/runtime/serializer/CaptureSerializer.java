package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;

import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * CaptureSerializer records serialized trees or captures dynamic sequences during template
 * and variable evaluation. It enforces HTML/XHTML output method rules: suppresses XML declarations
 * and follows HTML5 self-closing / empty tag rules.
 */
public class CaptureSerializer extends XmlSerializer {
    private final StringWriter sw;
    private final boolean hasAsType;
    private Sequence capturedSequence = null;
    private final List<Item> capturedItems = new ArrayList<>();

    public CaptureSerializer(StringWriter sw, boolean hasAsType) {
        this(sw, hasAsType, resolveDefaultOutputProperties());
    }

    public CaptureSerializer(StringWriter sw, boolean hasAsType, OutputProperties properties) {
        super(sw, sanitizeCaptureProperties(properties));
        this.sw = sw;
        this.hasAsType = hasAsType;
        setTemporaryOutputState(true);
    }

    public CaptureSerializer(StringWriter sw) {
        this(sw, false);
    }

    private static OutputProperties resolveDefaultOutputProperties() {
        Controller ctrl = Controller.current();
        if (ctrl != null) {
            XmlSerializer primary = ctrl.serializer();
            if (primary != null && primary.getProperties() != null) {
                return primary.getProperties();
            }
            return ctrl.resolveOutputProperties(null, null, null);
        }
        return OutputProperties.DEFAULT;
    }

    private static OutputProperties sanitizeCaptureProperties(OutputProperties properties) {
        OutputProperties p = properties != null ? properties : OutputProperties.DEFAULT;
        return new OutputProperties(
                p.method(),
                p.byteOrderMark(),
                p.cdataSectionElements(),
                p.doctypePublic(),
                p.doctypeSystem(),
                p.encoding(),
                p.indent(),
                p.mediaType(),
                true, // CaptureSerializer always suppresses XML declaration header for temporary captured trees
                p.standalone(),
                p.version(),
                p.characterMaps(),
                p.escapeUriAttributes(),
                p.isMethodExplicit(),
                p.includeContentType()
        );
    }

    public boolean hasAsType() {
        return hasAsType;
    }

    @Override
    public void item(Item item) {
        recordItem(item);
    }

    public void recordItem(Item item) {
        if (!hasAsType) return;
        if (item != null) {
            capturedItems.add(item);
            this.capturedSequence = Sequence.of(capturedItems.toArray(Item[]::new));
        }
    }

    public void recordSequence(Sequence seq) {
        if (!hasAsType) return;
        if (seq != null && !seq.isEmpty()) {
            SequenceIterator it = seq.iterate();
            while (it.hasNext()) {
                capturedItems.add(it.next());
            }
            this.capturedSequence = Sequence.of(capturedItems.toArray(Item[]::new));
        }
    }

    public void setCapturedSequence(Sequence seq) {
        if (!hasAsType) return;
        this.capturedSequence = seq;
    }

    public Sequence getCapturedSequence() {
        return capturedSequence;
    }

    @Override
    public void attribute(String name, String value) {
        if (isInsideTag()) {
            super.attribute(name, value);
        } else if (isInsideElement()) {
            throw new XsltDynamicError("XTDE0410", "Cannot write attribute outside of start tag or after child nodes have been written");
        } else if (!hasAsType) {
            throw new XsltDynamicError("XTDE0420", "Cannot create attribute node as child of a document node");
        } else {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            int colon = name.indexOf(":");
            String prefix = colon > 0 ? name.substring(0, colon) : "";
            String local = colon > 0 ? name.substring(colon + 1) : name;
            int attrId = b.addRootAttribute(prefix, "", local, value != null ? value : "");
            FlatNodeStore attrStore = b.build();
            recordItem(NodeItem.of(attrStore, attrId));
        }
    }

    @Override
    public void namespace(String prefix, String uri) {
        if (isInsideTag()) {
            super.namespace(prefix, uri);
        } else if (isInsideElement()) {
            throw new XsltDynamicError("XTDE0410", "Cannot write namespace declaration outside of start tag or after child nodes have been written");
        } else if (!hasAsType) {
            throw new XsltDynamicError("XTDE0420", "Cannot create namespace node as child of a document node");
        } else {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            int nsId = b.addRootNamespace(prefix, uri);
            FlatNodeStore nsStore = b.build();
            recordItem(NodeItem.of(nsStore, nsId));
        }
    }

    @Override
    public void comment(CharSequence text) {
        if (isInsideTag()) {
            super.comment(text);
        } else if (hasAsType) {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            int cId = b.addRootComment(text != null ? text : "");
            FlatNodeStore commentStore = b.build();
            recordItem(NodeItem.of(commentStore, cId));
        } else {
            super.comment(text);
        }
    }

    @Override
    public void processingInstruction(String target, CharSequence data) {
        if (isInsideTag()) {
            super.processingInstruction(target, data);
        } else if (hasAsType) {
            FlatNodeStoreBuilder b = FlatNodeStore.builder();
            int piId = b.addRootProcessingInstruction(target != null ? target : "", data != null ? data : "");
            FlatNodeStore piStore = b.build();
            recordItem(NodeItem.of(piStore, piId));
        } else {
            super.processingInstruction(target, data);
        }
    }

    @Override
    public String toString() {
        return sw.toString();
    }
}

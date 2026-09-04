package de.lyca.dagny.compiler.codegen;

import de.lyca.dagny.compiler.xslt.exec.XsltTransformer;
import de.lyca.dagny.compiler.xslt.model.Stylesheet;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.serializer.XmlSerializer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Runtime execution bridge for byte-code compiled stylesheets.
 */
public final class BytecodeTransformerBridge {

    private static final Map<Long, Stylesheet> STYLESHEETS = new ConcurrentHashMap<>();
    private static final XsltTransformer TRANSFORMER = new XsltTransformer();
    private static final AtomicLong ID_GEN = new AtomicLong(1);

    private BytecodeTransformerBridge() {}

    public static long register(Stylesheet stylesheet) {
        long id = ID_GEN.getAndIncrement();
        STYLESHEETS.put(id, stylesheet);
        return id;
    }

    public static void execute(long stylesheetId, NodeStore store, XmlSerializer serializer) {
        Stylesheet stylesheet = STYLESHEETS.get(stylesheetId);
        if (stylesheet != null) {
            TRANSFORMER.transform(stylesheet, store, serializer);
        }
    }
}

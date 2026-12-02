// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.jaxp.xpath;

import de.lyca.dagny.runtime.fn.BuiltInFunctions;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BigIntegerValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FloatValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.NumericItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.namespace.QName;
import javax.xml.xpath.XPathConstants;
import javax.xml.xpath.XPathEvaluationResult;
import javax.xml.xpath.XPathEvaluationResult.XPathResultType;
import javax.xml.xpath.XPathExpressionException;
import javax.xml.xpath.XPathNodes;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Converts XDM 3.1 {@link Sequence} values to/from Java and JAXP result types
 * ({@link XPathConstants}, typed {@link Class}, {@link XPathEvaluationResult},
 * variable values, and {@link javax.xml.xpath.XPathFunction} arguments).
 */
public final class DagnyXPathResultConverter {

    private DagnyXPathResultConverter() {}

    public static Object toJaxpQNameResult(Sequence seq, QName returnType, Map<Integer, Node> domNodes)
            throws XPathExpressionException {
        if (returnType == null) {
            throw new NullPointerException("returnType must not be null");
        }
        if (XPathConstants.STRING.equals(returnType)) {
            return toStringResult(seq);
        }
        if (XPathConstants.NUMBER.equals(returnType)) {
            return toNumberResult(seq);
        }
        if (XPathConstants.BOOLEAN.equals(returnType)) {
            return toBooleanResult(seq);
        }
        if (XPathConstants.NODE.equals(returnType)) {
            return toSingleNodeResult(seq, domNodes);
        }
        if (XPathConstants.NODESET.equals(returnType)) {
            return toNodeListResult(seq, domNodes);
        }
        throw new IllegalArgumentException("Unsupported XPath returnType QName: " + returnType);
    }

    @SuppressWarnings("unchecked")
    public static <T> T toTypedResult(Sequence seq, Class<T> type, Map<Integer, Node> domNodes)
            throws XPathExpressionException {
        if (type == null) {
            throw new NullPointerException("type must not be null");
        }
        if (type == String.class || type == CharSequence.class) {
            return (T) toStringResult(seq);
        }
        if (type == Boolean.class || type == boolean.class) {
            return (T) toBooleanResult(seq);
        }
        if (type == Double.class || type == double.class) {
            return (T) toNumberResult(seq);
        }
        if (type == Integer.class || type == int.class) {
            return (T) Integer.valueOf((int) toIntegerNumber(seq));
        }
        if (type == Long.class || type == long.class) {
            return (T) Long.valueOf(toIntegerNumber(seq));
        }
        if (type == Float.class || type == float.class) {
            return (T) Float.valueOf(toNumberResult(seq).floatValue());
        }
        if (type == BigDecimal.class) {
            return (T) toBigDecimal(seq);
        }
        if (type == BigInteger.class) {
            return (T) toBigInteger(seq);
        }
        if (type == Number.class) {
            return (T) toJavaNumber(seq);
        }
        if (type == Node.class) {
            return (T) toSingleNodeResult(seq, domNodes);
        }
        if (type == NodeList.class || type == XPathNodes.class) {
            return (T) toNodeListResult(seq, domNodes);
        }
        if (type == Sequence.class) {
            return (T) (seq != null ? seq : Sequence.empty());
        }
        if (type == Item.class) {
            if (seq == null || seq.isEmpty()) {
                return null;
            }
            if (seq.size() > 1) {
                throw new XPathExpressionException("Expected single Item, got sequence of size " + seq.size());
            }
            return (T) seq.head();
        }
        if (type == XPathEvaluationResult.class) {
            return (T) toEvaluationResult(seq, domNodes);
        }
        if (type == List.class) {
            return (T) sequenceToJavaList(seq, domNodes);
        }
        if (type == Map.class) {
            return (T) toJavaMap(seq, domNodes);
        }
        if (type == Object.class) {
            return (T) toEvaluationResult(seq, domNodes).value();
        }
        throw new IllegalArgumentException("Unsupported XPath result Class: " + type.getName());
    }

    public static XPathEvaluationResult<?> toEvaluationResult(Sequence seq, Map<Integer, Node> domNodes)
            throws XPathExpressionException {
        Sequence eff = seq != null ? seq : Sequence.empty();
        if (eff.isEmpty()) {
            return new SimpleResult<>(XPathResultType.NODESET, DagnyDomNodeList.EMPTY);
        }
        if (allNodes(eff)) {
            return new SimpleResult<>(XPathResultType.NODESET, toNodeListResult(eff, domNodes));
        }
        if (eff.size() == 1) {
            Item head = eff.head();
            if (head instanceof BooleanValue bv) {
                return new SimpleResult<>(XPathResultType.BOOLEAN, bv.asBoolean());
            }
            if (head instanceof NumericItem ni) {
                return new SimpleResult<>(XPathResultType.NUMBER, ni.asDouble());
            }
            if (head instanceof AtomicItem) {
                return new SimpleResult<>(XPathResultType.STRING, head.stringValue());
            }
        }
        return new SimpleResult<>(XPathResultType.ANY, eff);
    }

    public static List<Object> toXPathFunctionArgs(List<Sequence> args, Map<Integer, Node> domNodes)
            throws XPathExpressionException {
        if (args == null || args.isEmpty()) {
            return List.of();
        }
        List<Object> javaArgs = new ArrayList<>(args.size());
        for (Sequence arg : args) {
            javaArgs.add(toXPathFunctionArg(arg, domNodes));
        }
        return javaArgs;
    }

    public static Sequence toSequence(Object val, NamePool namePool) throws XPathExpressionException {
        if (val == null) {
            return Sequence.empty();
        }
        if (val instanceof Sequence s) {
            return s;
        }
        if (val instanceof NodeStore ns) {
            int doc = ns.getDocumentNode();
            return doc >= 0 ? NodeItem.of(ns, doc) : Sequence.empty();
        }
        if (val instanceof DagnyDomNode ddn) {
            return NodeItem.of(ddn.nodeStore(), ddn.nodeId());
        }
        if (val instanceof Node domNode) {
            DagnyDomBridge.DomLoadedStore loaded = DagnyDomBridge.fromDomNode(domNode, namePool);
            return NodeItem.of(loaded.store(), loaded.contextNodeId());
        }
        if (val instanceof NodeList nl) {
            int len = nl.getLength();
            if (len == 0) {
                return Sequence.empty();
            }
            Item[] items = new Item[len];
            for (int i = 0; i < len; i++) {
                Sequence single = toSequence(nl.item(i), namePool);
                items[i] = single.head();
            }
            return Sequence.of(items);
        }
        if (val instanceof Boolean b) {
            return BooleanValue.of(b);
        }
        if (val instanceof Integer i) {
            return IntegerValue.of(i);
        }
        if (val instanceof Long l) {
            return IntegerValue.of(l);
        }
        if (val instanceof Short s) {
            return IntegerValue.of(s.longValue());
        }
        if (val instanceof Byte b) {
            return IntegerValue.of(b.longValue());
        }
        if (val instanceof BigInteger bi) {
            return BigIntegerValue.of(bi);
        }
        if (val instanceof BigDecimal bd) {
            return DecimalValue.of(bd);
        }
        if (val instanceof Float f) {
            return FloatValue.of(f);
        }
        if (val instanceof Double d) {
            return DoubleValue.of(d);
        }
        if (val instanceof Number n) {
            return DoubleValue.of(n.doubleValue());
        }
        if (val instanceof CharSequence cs) {
            return StringValue.of(cs.toString());
        }
        if (val instanceof Iterable<?> col) {
            List<Item> items = new ArrayList<>();
            for (Object elem : col) {
                Sequence s = toSequence(elem, namePool);
                SequenceIterator it = s.iterate();
                while (it.hasNext()) {
                    items.add(it.next());
                }
            }
            return items.isEmpty() ? Sequence.empty() : Sequence.of(items.toArray(Item[]::new));
        }
        if (val instanceof Object[] arr) {
            return toSequence(Arrays.asList(arr), namePool);
        }
        if (val instanceof Map<?, ?> map) {
            MapItem.Builder mb = MapItem.builder();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                Sequence kSeq = toSequence(entry.getKey(), namePool);
                if (kSeq.head() != null) {
                    mb.put(kSeq.head(), toSequence(entry.getValue(), namePool));
                }
            }
            return mb.build();
        }
        return StringValue.of(val.toString());
    }

    private static Object toXPathFunctionArg(Sequence seq, Map<Integer, Node> domNodes) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return null;
        }
        if (allNodes(seq)) {
            return seq.size() == 1
                    ? toSingleNodeResult(seq, domNodes)
                    : toNodeListResult(seq, domNodes);
        }
        if (seq.size() == 1) {
            return itemToJava(seq.head(), domNodes);
        }
        return sequenceToJavaList(seq, domNodes);
    }

    private static Object itemToJava(Item item, Map<Integer, Node> domNodes) {
        if (item == null) return null;
        if (item instanceof NodeItem ni) return DagnyDomBridge.toDomNode(ni.nodeStore(), ni.nodeId(), domNodes);
        if (item instanceof BooleanValue bv) return bv.asBoolean();
        if (item instanceof NumericItem ni) return ni.asDouble();
        if (item instanceof MapItem mi) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (var e : mi.asMap().entrySet()) {
                out.put(itemToJava(e.getKey(), domNodes), unwrapJavaSeq(e.getValue(), domNodes));
            }
            return Collections.unmodifiableMap(out);
        }
        if (item instanceof ArrayItem ai) {
            List<Object> out = new ArrayList<>(ai.arrayLength());
            for (int i = 1; i <= ai.arrayLength(); i++) {
                out.add(unwrapJavaSeq(ai.get(i), domNodes));
            }
            return Collections.unmodifiableList(out);
        }
        return item.stringValue();
    }

    private static Object unwrapJavaSeq(Sequence seq, Map<Integer, Node> domNodes) {
        if (seq == null || seq.isEmpty()) return null;
        if (seq.size() == 1) return itemToJava(seq.head(), domNodes);
        return sequenceToJavaList(seq, domNodes);
    }

    private static List<Object> sequenceToJavaList(Sequence seq, Map<Integer, Node> domNodes) {
        if (seq == null || seq.isEmpty()) return List.of();
        if (seq.size() == 1 && seq.head() instanceof ArrayItem ai) {
            List<Object> list = new ArrayList<>(ai.arrayLength());
            for (int i = 1; i <= ai.arrayLength(); i++) {
                list.add(unwrapJavaSeq(ai.get(i), domNodes));
            }
            return Collections.unmodifiableList(list);
        }
        List<Object> list = new ArrayList<>(seq.size());
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            list.add(itemToJava(it.next(), domNodes));
        }
        return Collections.unmodifiableList(list);
    }

    private static Map<Object, Object> toJavaMap(Sequence seq, Map<Integer, Node> domNodes) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return Map.of();
        }
        if (seq.size() == 1 && seq.head() instanceof MapItem mi) {
            Map<Object, Object> out = new LinkedHashMap<>();
            for (var e : mi.asMap().entrySet()) {
                out.put(itemToJava(e.getKey(), domNodes), unwrapJavaSeq(e.getValue(), domNodes));
            }
            return Collections.unmodifiableMap(out);
        }
        throw new XPathExpressionException("Expected single map item, got: " + seq);
    }

    private static String toStringResult(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return "";
        }
        try {
            return seq.head().stringValue();
        } catch (RuntimeException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static Double toNumberResult(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return Double.NaN;
        }
        try {
            Item head = seq.head();
            if (head instanceof NumericItem ni) {
                return ni.asDouble();
            }
            Sequence numSeq = BuiltInFunctions.number(head);
            if (!numSeq.isEmpty() && numSeq.head() instanceof NumericItem ni) {
                return ni.asDouble();
            }
            return Double.NaN;
        } catch (RuntimeException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static long toIntegerNumber(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            throw new XPathExpressionException("Cannot convert empty sequence to integer/long");
        }
        Item head = seq.head();
        if (head instanceof IntegerValue iv) {
            return iv.asLong();
        }
        if (head instanceof BigIntegerValue biv) {
            return biv.asBigInteger().longValueExact();
        }
        if (head instanceof NumericItem ni) {
            return (long) ni.asDouble();
        }
        try {
            return Double.valueOf(head.stringValue().trim()).longValue();
        } catch (NumberFormatException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static BigDecimal toBigDecimal(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            throw new XPathExpressionException("Cannot convert empty sequence to BigDecimal");
        }
        Item head = seq.head();
        if (head instanceof DecimalValue dv) return dv.value();
        if (head instanceof IntegerItem ii) return new BigDecimal(ii.asBigInteger());
        try {
            return new BigDecimal(head.stringValue().trim());
        } catch (NumberFormatException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static BigInteger toBigInteger(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            throw new XPathExpressionException("Cannot convert empty sequence to BigInteger");
        }
        Item head = seq.head();
        if (head instanceof IntegerItem ii) return ii.asBigInteger();
        try {
            return new BigInteger(head.stringValue().trim());
        } catch (NumberFormatException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static Number toJavaNumber(Sequence seq) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return Double.NaN;
        }
        Item head = seq.head();
        if (head instanceof IntegerValue iv) return iv.asLong();
        if (head instanceof BigIntegerValue biv) return biv.asBigInteger();
        if (head instanceof DecimalValue dv) return dv.value();
        if (head instanceof FloatValue fv) return fv.asFloat();
        if (head instanceof DoubleValue dv) return dv.asDouble();
        return toNumberResult(seq);
    }

    private static Boolean toBooleanResult(Sequence seq) throws XPathExpressionException {
        try {
            return XdmCoercion.effectiveBooleanValue(seq);
        } catch (RuntimeException e) {
            throw new XPathExpressionException(e);
        }
    }

    private static Node toSingleNodeResult(Sequence seq, Map<Integer, Node> domNodes) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return null;
        }
        Item head = seq.head();
        if (head instanceof NodeItem ni) {
            return DagnyDomBridge.toDomNode(ni.nodeStore(), ni.nodeId(), domNodes);
        }
        throw new XPathExpressionException("Expected node item, got: " + head.getClass().getSimpleName());
    }

    private static DagnyDomNodeList toNodeListResult(Sequence seq, Map<Integer, Node> domNodes) throws XPathExpressionException {
        if (seq == null || seq.isEmpty()) {
            return DagnyDomNodeList.EMPTY;
        }
        List<Node> nodes = new ArrayList<>(seq.size());
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                nodes.add(DagnyDomBridge.toDomNode(ni.nodeStore(), ni.nodeId(), domNodes));
            } else if (item != null) {
                throw new XPathExpressionException("Expected node-set, found non-node item: " + item);
            }
        }
        return new DagnyDomNodeList(nodes);
    }

    private static boolean allNodes(Sequence seq) {
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            if (!(it.next() instanceof NodeItem)) {
                return false;
            }
        }
        return true;
    }

    private record SimpleResult<T>(XPathResultType type, T value) implements XPathEvaluationResult<T> {}
}

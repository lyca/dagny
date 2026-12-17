// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.xdm;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.type.AnyItemType;
import de.lyca.dagny.runtime.type.AnyNodeType;
import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.ItemType;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TextTest;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NodeStore;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.IntConsumer;

/**
 * Highly optimized sequence of nodes backed by a primitive {@code int[]} array.
 * Eliminates object allocation during XPath navigation.
 */
public final class NodeSequence implements Sequence {

    private static final int[] EMPTY_INT_ARRAY = new int[0];

    private final NodeStore nodeStore;
    private volatile int[] nodeIds;
    private final int singleNodeId;
    private final int count;
    private final boolean canonical;

    public NodeSequence(NodeStore nodeStore, int[] nodeIds, int count) {
        this(nodeStore, nodeIds, count, count <= 1);
    }

    private NodeSequence(NodeStore nodeStore, int[] nodeIds, int count, boolean canonical) {
        this.nodeStore = Objects.requireNonNull(nodeStore, "nodeStore must not be null");
        this.nodeIds = Objects.requireNonNull(nodeIds, "nodeIds must not be null");
        if (count < 0 || count > nodeIds.length) {
            throw new IllegalArgumentException("Invalid count: " + count + ", array length: " + nodeIds.length);
        }
        this.singleNodeId = count == 1 ? nodeIds[0] : NodeStore.NULL_NODE;
        this.count = count;
        this.canonical = canonical || count <= 1;
    }

    private NodeSequence(NodeStore nodeStore, int singleNodeId) {
        this.nodeStore = Objects.requireNonNull(nodeStore, "nodeStore must not be null");
        this.nodeIds = null;
        this.singleNodeId = singleNodeId;
        this.count = 1;
        this.canonical = true;
    }

    public static NodeSequence of(NodeStore nodeStore, int[] nodeIds, int count) {
        return new NodeSequence(nodeStore, nodeIds, count, count <= 1);
    }

    /**
     * Creates a canonical single-node sequence without allocating a backing {@code int[]} array.
     */
    public static NodeSequence ofSingle(NodeStore nodeStore, int nodeId) {
        return new NodeSequence(nodeStore, nodeId);
    }

    /**
     * Wraps a node ID array that is guaranteed to be strictly ascending in document order and deduplicated.
     * <p>
     * Contract: {@code nodeIds[0..count-1]} MUST be strictly ascending in document order (consistent with
     * {@link NodeStore#compareDocumentOrder(int, int)}), contain no duplicates, and MUST NOT be mutated after
     * this call. Read-only sharing of a finalized {@code IntBucket} buffer is safe because {@code NodeSequence}
     * never mutates {@code nodeIds}.
     */
    public static NodeSequence ofCanonical(NodeStore nodeStore, int[] nodeIds, int count) {
        return new NodeSequence(nodeStore, nodeIds, count, true);
    }

    public static NodeSequence empty(NodeStore nodeStore) {
        return new NodeSequence(nodeStore, EMPTY_INT_ARRAY, 0, true);
    }

    /**
     * Sorts and deduplicates an array of node IDs in document order for the given store.
     */
    public static NodeSequence sortAndDeduplicate(NodeStore store, int[] ids, int length) {
        if (length <= 0) {
            return empty(store);
        }
        if (length == 1) {
            return ofSingle(store, ids[0]);
        }

        if (!hasVirtualNamespace(ids, length)) {
            Arrays.sort(ids, 0, length);
        } else {
            primitiveSort(ids, 0, length - 1, store);
        }

        int uniqueCount = 1;
        for (int i = 1; i < length; i++) {
            if (ids[i] != ids[uniqueCount - 1]) {
                ids[uniqueCount++] = ids[i];
            }
        }
        int[] trimmed = uniqueCount == ids.length ? ids : Arrays.copyOf(ids, uniqueCount);
        return new NodeSequence(store, trimmed, uniqueCount, true);
    }

    private static boolean hasVirtualNamespace(int[] ids, int length) {
        for (int i = 0; i < length; i++) {
            if (FlatNodeStore.isVirtualNamespace(ids[i])) {
                return true;
            }
        }
        return false;
    }

    private static int compareOrder(NodeStore store, int a, int b) {
        if (a == b) {
            return 0;
        }
        if (!FlatNodeStore.isVirtualNamespace(a) && !FlatNodeStore.isVirtualNamespace(b)) {
            return Integer.compare(a, b);
        }
        return store.compareDocumentOrder(a, b);
    }

    private static void primitiveSort(int[] arr, int low, int high, NodeStore store) {
        if (low >= high) return;
        if (high - low < 16) {
            for (int i = low + 1; i <= high; i++) {
                int key = arr[i];
                int j = i - 1;
                while (j >= low && store.compareDocumentOrder(arr[j], key) > 0) {
                    arr[j + 1] = arr[j];
                    j--;
                }
                arr[j + 1] = key;
            }
            return;
        }
        int mid = (low + high) >>> 1;
        int pivot = arr[mid];
        int i = low, j = high;
        while (i <= j) {
            while (store.compareDocumentOrder(arr[i], pivot) < 0) i++;
            while (store.compareDocumentOrder(arr[j], pivot) > 0) j--;
            if (i <= j) {
                int temp = arr[i];
                arr[i] = arr[j];
                arr[j] = temp;
                i++;
                j--;
            }
        }
        if (low < j) primitiveSort(arr, low, j, store);
        if (i < high) primitiveSort(arr, i, high, store);
    }

    public NodeStore nodeStore() {
        return nodeStore;
    }

    public int[] nodeIds() {
        int[] ids = this.nodeIds;
        if (ids == null) {
            ids = new int[] { singleNodeId };
            this.nodeIds = ids;
        }
        return ids;
    }

    public boolean isCanonical() {
        return canonical;
    }

    public boolean isSortedAndDeduplicated() {
        if (canonical || count <= 1) {
            return true;
        }
        for (int i = 0; i < count - 1; i++) {
            int a = nodeIds[i];
            int b = nodeIds[i + 1];
            if (FlatNodeStore.isVirtualNamespace(a) || FlatNodeStore.isVirtualNamespace(b)) {
                if (nodeStore.compareDocumentOrder(a, b) >= 0) {
                    return false;
                }
            } else if (a >= b) {
                return false;
            }
        }
        return true;
    }

    public NodeSequence toCanonicalNodeSequence() {
        if (isSortedAndDeduplicated()) {
            return canonical ? this : new NodeSequence(nodeStore, nodeIds, count, true);
        }
        return sortAndDeduplicate(nodeStore, Arrays.copyOf(nodeIds, count), count);
    }

    public NodeSequence union(NodeSequence other) {
        Objects.requireNonNull(other, "other must not be null");
        if (this.nodeStore != other.nodeStore) {
            throw new IllegalArgumentException("Cannot compute union across different NodeStores");
        }
        if (this.count == 0) {
            return other.toCanonicalNodeSequence();
        }
        if (other.count == 0) {
            return this.toCanonicalNodeSequence();
        }
        NodeSequence left = this.toCanonicalNodeSequence();
        NodeSequence right = other.toCanonicalNodeSequence();
        int[] a = left.nodeIds();
        int[] b = right.nodeIds();
        int lenA = left.count;
        int lenB = right.count;
        int[] out = new int[lenA + lenB];
        int i = 0, j = 0, k = 0;

        if (!hasVirtualNamespace(a, lenA) && !hasVirtualNamespace(b, lenB)) {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                if (va < vb) {
                    out[k++] = va;
                    i++;
                } else if (vb < va) {
                    out[k++] = vb;
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        } else {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                int cmp = compareOrder(nodeStore, va, vb);
                if (cmp < 0) {
                    out[k++] = va;
                    i++;
                } else if (cmp > 0) {
                    out[k++] = vb;
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        }

        if (i < lenA) {
            int rem = lenA - i;
            System.arraycopy(a, i, out, k, rem);
            k += rem;
        } else if (j < lenB) {
            int rem = lenB - j;
            System.arraycopy(b, j, out, k, rem);
            k += rem;
        }
        int[] trimmed = k == out.length ? out : Arrays.copyOf(out, k);
        return new NodeSequence(nodeStore, trimmed, k, true);
    }

    public NodeSequence intersect(NodeSequence other) {
        Objects.requireNonNull(other, "other must not be null");
        if (this.nodeStore != other.nodeStore) {
            throw new IllegalArgumentException("Cannot compute intersect across different NodeStores");
        }
        if (this.count == 0 || other.count == 0) {
            return empty(nodeStore);
        }
        NodeSequence left = this.toCanonicalNodeSequence();
        NodeSequence right = other.toCanonicalNodeSequence();
        int[] a = left.nodeIds();
        int[] b = right.nodeIds();
        int lenA = left.count;
        int lenB = right.count;
        int[] out = new int[Math.min(lenA, lenB)];
        int i = 0, j = 0, k = 0;

        if (!hasVirtualNamespace(a, lenA) && !hasVirtualNamespace(b, lenB)) {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                if (va < vb) {
                    i++;
                } else if (vb < va) {
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        } else {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                int cmp = compareOrder(nodeStore, va, vb);
                if (cmp < 0) {
                    i++;
                } else if (cmp > 0) {
                    j++;
                } else {
                    out[k++] = va;
                    i++;
                    j++;
                }
            }
        }

        if (k == 0) {
            return empty(nodeStore);
        }
        int[] trimmed = k == out.length ? out : Arrays.copyOf(out, k);
        return new NodeSequence(nodeStore, trimmed, k, true);
    }

    public NodeSequence except(NodeSequence other) {
        Objects.requireNonNull(other, "other must not be null");
        if (this.nodeStore != other.nodeStore) {
            throw new IllegalArgumentException("Cannot compute except across different NodeStores");
        }
        if (this.count == 0) {
            return empty(nodeStore);
        }
        if (other.count == 0) {
            return this.toCanonicalNodeSequence();
        }
        NodeSequence left = this.toCanonicalNodeSequence();
        NodeSequence right = other.toCanonicalNodeSequence();
        int[] a = left.nodeIds();
        int[] b = right.nodeIds();
        int lenA = left.count;
        int lenB = right.count;
        int[] out = new int[lenA];
        int i = 0, j = 0, k = 0;

        if (!hasVirtualNamespace(a, lenA) && !hasVirtualNamespace(b, lenB)) {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                if (va < vb) {
                    out[k++] = va;
                    i++;
                } else if (vb < va) {
                    j++;
                } else {
                    i++;
                    j++;
                }
            }
        } else {
            while (i < lenA && j < lenB) {
                int va = a[i];
                int vb = b[j];
                int cmp = compareOrder(nodeStore, va, vb);
                if (cmp < 0) {
                    out[k++] = va;
                    i++;
                } else if (cmp > 0) {
                    j++;
                } else {
                    i++;
                    j++;
                }
            }
        }

        if (i < lenA) {
            int rem = lenA - i;
            System.arraycopy(a, i, out, k, rem);
            k += rem;
        }
        if (k == 0) {
            return empty(nodeStore);
        }
        int[] trimmed = k == out.length ? out : Arrays.copyOf(out, k);
        return new NodeSequence(nodeStore, trimmed, k, true);
    }

    public void forEachNodeId(IntConsumer consumer) {
        if (count == 0) {
            return;
        }
        int[] ids = this.nodeIds;
        if (ids == null) {
            consumer.accept(singleNodeId);
            return;
        }
        for (int i = 0; i < count; i++) {
            consumer.accept(ids[i]);
        }
    }

    @Override
    public int size() {
        return count;
    }

    @Override
    public boolean isEmpty() {
        return count == 0;
    }

    /**
     * Returns the first node ID in this non-empty sequence without materializing a backing array or {@link NodeItem}.
     */
    public int firstNodeId() {
        if (count == 0) {
            return NodeStore.NULL_NODE;
        }
        int[] ids = this.nodeIds;
        return ids != null ? ids[0] : singleNodeId;
    }

    @Override
    public Item head() {
        if (count == 0) {
            return null;
        }
        int[] ids = this.nodeIds;
        return new NodeItem(nodeStore, ids != null ? ids[0] : singleNodeId);
    }

    @Override
    public Item itemAt(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException("index: " + index + ", size: " + count);
        }
        int[] ids = this.nodeIds;
        return new NodeItem(nodeStore, ids != null ? ids[index] : singleNodeId);
    }

    @Override
    public SequenceIterator iterate() {
        return new SequenceIterator() {
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < count;
            }

            @Override
            public Item next() {
                return itemAt(cursor++);
            }
        };
    }

    /**
     * Atomizes this node sequence to a sequence of {@link UntypedAtomic} items.
     */
    public Sequence atomize() {
        if (count == 0) {
            return Sequence.empty();
        }
        if (count == 1) {
            int[] ids = this.nodeIds;
            int id = ids != null ? ids[0] : singleNodeId;
            byte kind = nodeStore.getNodeKind(id);
            if (kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT || kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION || kind == de.lyca.dagny.runtime.nodestore.NodeKind.NAMESPACE) {
                return StringValue.of(nodeStore.getStringValue(id));
            }
            return UntypedAtomic.of(nodeStore.getStringValue(id));
        }
        Item[] items = new Item[count];
        for (int i = 0; i < count; i++) {
            byte kind = nodeStore.getNodeKind(nodeIds[i]);
            if (kind == de.lyca.dagny.runtime.nodestore.NodeKind.COMMENT || kind == de.lyca.dagny.runtime.nodestore.NodeKind.PROCESSING_INSTRUCTION || kind == de.lyca.dagny.runtime.nodestore.NodeKind.NAMESPACE) {
                items[i] = StringValue.of(nodeStore.getStringValue(nodeIds[i]));
            } else {
                items[i] = UntypedAtomic.of(nodeStore.getStringValue(nodeIds[i]));
            }
        }
        return Sequence.of(items);
    }

    /**
     * Atomizes this node sequence and casts each item directly to the target atomic type.
     */
    public Sequence atomize(String targetType) {
        if (count == 0) {
            return Sequence.empty();
        }
        if (targetType == null || targetType.isEmpty() || "untypedAtomic".equals(targetType) || "xs:untypedAtomic".equals(targetType)) {
            return atomize();
        }
        String baseType = targetType.trim();
        if (baseType.endsWith("?") || baseType.endsWith("*") || baseType.endsWith("+")) {
            baseType = baseType.substring(0, baseType.length() - 1).trim();
        }
        if (count == 1) {
            int[] ids = this.nodeIds;
            int id = ids != null ? ids[0] : singleNodeId;
            return Sequence.of(castStringToTargetType(nodeStore.getStringValue(id), baseType));
        }
        Item[] items = new Item[count];
        for (int i = 0; i < count; i++) {
            items[i] = castStringToTargetType(nodeStore.getStringValue(nodeIds[i]), baseType);
        }
        return Sequence.of(items);
    }

    /**
     * Atomizes this node sequence and casts each item directly to the resolved ItemType.
     */
    public Sequence atomize(ItemType targetType) {
        if (count == 0) {
            return Sequence.empty();
        }
        if (targetType == null || targetType == AnyItemType.INSTANCE || targetType instanceof AnyNodeType || targetType == AtomicItemType.UNTYPED_ATOMIC) {
            return atomize();
        }
        if (targetType instanceof AtomicItemType ait) {
            if (count == 1) {
                int[] ids = this.nodeIds;
                int id = ids != null ? ids[0] : singleNodeId;
                return Sequence.of(castStringToTargetType(nodeStore.getStringValue(id), ait));
            }
            Item[] items = new Item[count];
            for (int i = 0; i < count; i++) {
                items[i] = castStringToTargetType(nodeStore.getStringValue(nodeIds[i]), ait);
            }
            return Sequence.of(items);
        }
        return atomize();
    }

    /**
     * Atomizes this node sequence with type checking against a target SequenceType.
     * If this sequence is empty, it is accepted without exception if the target SequenceType
     * allows zero items (? or *).
     */
    public Sequence atomize(SequenceType targetType) {
        return atomize(targetType, "XTTE0570");
    }

    public Sequence atomize(SequenceType targetType, String errorCode) {
        if (targetType == null) {
            return atomize();
        }
        if (count == 0) {
            if (targetType.allowsEmpty()) {
                return Sequence.empty();
            }
            throw new TypeError(errorCode != null ? errorCode : "XTTE0570",
                    "Empty sequence () does not match required type " + targetType);
        }
        ItemType itemType = targetType.itemType();
        Sequence atomized = atomize(itemType);
        if (!targetType.matches(atomized)) {
            if (itemType instanceof TextTest) {
                return atomized;
            }
            throw new TypeError(errorCode != null ? errorCode : "XTTE0570",
                    "Sequence (" + atomized + ") does not match required type " + targetType);
        }
        return atomized;
    }

    public static Item castStringToTargetType(String raw, AtomicItemType targetType) {
        if (raw == null) return UntypedAtomic.of("");
        if (targetType == null || targetType == AtomicItemType.UNTYPED_ATOMIC) {
            return UntypedAtomic.of(raw);
        }
        return castStringByLocalName(raw, targetType.localName(), targetType.typeName());
    }

    /**
     * Casts an untyped string token into the designated primitive type using Java 25 Pattern Matching.
     */
    public static Item castStringToTargetType(String raw, String targetType) {
        if (raw == null) return UntypedAtomic.of("");
        String type = targetType != null ? targetType.trim() : "xs:untypedAtomic";
        if (type.startsWith("Q{http://www.w3.org/2001/XMLSchema}")) {
            type = type.substring("Q{http://www.w3.org/2001/XMLSchema}".length());
        } else if (type.startsWith("xs:") || type.startsWith("xsd:")) {
            type = type.substring(type.indexOf(':') + 1);
        }
        return castStringByLocalName(raw, type, targetType);
    }

    private static Item castStringByLocalName(String raw, String type, String displayType) {
        String str = raw.trim();
        try {
            return switch (type) {
                case "duration" -> DurationValue.parse(str, AtomicType.DURATION);
                case "dayTimeDuration" -> DurationValue.parse(str, AtomicType.DAY_TIME_DURATION);
                case "yearMonthDuration" -> DurationValue.parse(str, AtomicType.YEAR_MONTH_DURATION);
                case "date" -> DateValue.of(str);
                case "dateTime" -> DateTimeValue.of(str);
                case "dateTimeStamp" -> XsCastHelper.castAtomicItem(UntypedAtomic.of(raw), "dateTimeStamp", java.util.Map.of());
                case "time" -> TimeValue.of(str);
                case "gYearMonth" -> GregorianValue.parse(str, AtomicType.G_YEAR_MONTH);
                case "gYear" -> GregorianValue.parse(str, AtomicType.G_YEAR);
                case "gMonthDay" -> GregorianValue.parse(str, AtomicType.G_MONTH_DAY);
                case "gDay" -> GregorianValue.parse(str, AtomicType.G_DAY);
                case "gMonth" -> GregorianValue.parse(str, AtomicType.G_MONTH);
                case "hexBinary" -> BinaryValue.parseHex(raw);
                case "base64Binary" -> BinaryValue.parseBase64(raw);
                case "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
                     "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
                     "positiveInteger" -> XsCastHelper.castAtomicItem(UntypedAtomic.of(raw), type, java.util.Map.of());
                case "decimal" -> DecimalValue.of(new BigDecimal(str));
                case "float" -> {
                    if ("INF".equals(str)) yield FloatValue.of(Float.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield FloatValue.of(Float.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield FloatValue.NaN;
                    yield FloatValue.of(Float.parseFloat(str));
                }
                case "double" -> {
                    if ("INF".equals(str)) yield DoubleValue.of(Double.POSITIVE_INFINITY);
                    if ("-INF".equals(str)) yield DoubleValue.of(Double.NEGATIVE_INFINITY);
                    if ("NaN".equals(str)) yield DoubleValue.NaN;
                    yield DoubleValue.of(Double.parseDouble(str));
                }
                case "numeric" -> XdmCoercion.castToNumeric(UntypedAtomic.of(raw));
                case "boolean" -> BooleanValue.of("true".equals(str) || "1".equals(str));
                case "anyURI" -> AnyUriValue.of(str);
                case "string", "normalizedString", "token", "language", "NMTOKEN", "Name", "NCName", "ID", "IDREF", "ENTITY" ->
                        XsCastHelper.castToStringSubtype(raw, type);
                case "untypedAtomic" -> UntypedAtomic.of(raw);
                case "QName" -> {
                    int colon = str.indexOf(':');
                    yield colon > 0 ? QNameValue.of(str.substring(0, colon), "", str.substring(colon + 1)) : QNameValue.of("", "", str);
                }
                default -> UntypedAtomic.of(raw);
            };
        } catch (DynamicError de) {
            throw de;
        } catch (Exception e) {
            if ("date".equals(type) || "dateTime".equals(type) || "duration".equals(type)
                    || "dayTimeDuration".equals(type) || "yearMonthDuration".equals(type) || "time".equals(type)) {
                throw new DynamicError("FODT0001", "Invalid " + type + ": " + raw, e);
            }
            throw new DynamicError("FORG0001", "Invalid lexical value '" + raw + "' for type " + displayType, e);
        }
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.HofRuntimeHelper;
import de.lyca.dagny.runtime.json.JsonParser;
import de.lyca.dagny.runtime.json.JsonToXmlConverter;
import de.lyca.dagny.runtime.json.XmlToJsonConverter;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.AtomicType;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.mapMerge;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.requireStringOrUntyped;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.stringJoin;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.toDouble;

public final class MapArrayFunctions {
    private MapArrayFunctions() {}

    // --- Map Functions ---
    public static Sequence mapEntry(Sequence key, Sequence value) {
        if (key instanceof StringValue sv) {
            return MapItem.of(sv, value != null ? value : EmptySequence.INSTANCE);
        }
        if (key == null || key.isEmpty()) {
            throw new TypeError("XPTY0004", "Map key cannot be empty in map:entry");
        }
        if (key.size() > 1) {
            throw new TypeError("XPTY0004", "Map key cannot contain multiple items in map:entry");
        }
        if (key.head() instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item in map:entry");
        }
        Sequence atomKey = XdmCoercion.atomize(key);
        if (atomKey.size() != 1) {
            throw new TypeError("XPTY0004", "Map key must atomize to a single atomic value in map:entry");
        }
        Item keyItem = atomKey.head();
        if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map:entry");
        }
        return MapItem.of(keyItem, value != null ? value : EmptySequence.INSTANCE);
    }

    public static Sequence mapGet(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq instanceof MapItem mapItem && keySeq instanceof StringValue sv) {
            return mapItem.get(sv);
        }
        if (mapSeq == null || mapSeq.size() != 1 || !(mapSeq.head() instanceof MapItem mapItem)) {
            throw new TypeError("XPTY0004", "First argument to map:get must be a single map item");
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Key argument to map:get cannot be empty");
        }
        if (keySeq.size() > 1) {
            throw new TypeError("XPTY0004", "Key argument to map:get cannot contain multiple items");
        }
        if (keySeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem)) {
            throw new TypeError("XPTY0004", "Key argument to map:get cannot be a function item");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1 || !(atomKey.head() instanceof AtomicItem)) {
            throw new TypeError("XPTY0004", "Key argument to map:get must atomize to a single atomic value");
        }
        return mapItem.get(atomKey.head());
    }

    public static Sequence mapPut(Sequence mapSeq, Sequence keySeq, Sequence valueSeq) {
        if (mapSeq instanceof MapItem mapItem && keySeq instanceof StringValue sv) {
            return mapItem.put(sv, valueSeq != null ? valueSeq : EmptySequence.INSTANCE);
        }
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            throw new TypeError("XPTY0004", "Expected map item in map:put");
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Map key cannot be empty in map:put");
        }
        if (keySeq.size() > 1) {
            throw new TypeError("XPTY0004", "Map key cannot contain multiple items in map:put");
        }
        if (keySeq.head() instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function item in map:put");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1) {
            throw new TypeError("XPTY0004", "Map key must atomize to a single atomic value in map:put");
        }
        Item keyItem = atomKey.head();
        if (!(keyItem instanceof AtomicItem) || keyItem instanceof FunctionItem) {
            throw new TypeError("XPTY0004", "Map key cannot be a function or non-atomic item in map:put");
        }
        return mapItem.put(keyItem, valueSeq != null ? valueSeq : EmptySequence.INSTANCE);
    }

    public static Sequence mapContains(Sequence mapSeq, Sequence keySeq) {
        if (mapSeq instanceof MapItem mapItem && keySeq instanceof StringValue sv) {
            return BooleanValue.of(mapItem.contains(sv));
        }
        if (mapSeq == null || mapSeq.size() != 1 || !(mapSeq.head() instanceof MapItem mapItem)) {
            throw new TypeError("XPTY0004", "First argument to map:contains must be a single map item");
        }
        if (keySeq == null || keySeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Key argument to map:contains cannot be empty");
        }
        if (keySeq.size() > 1) {
            throw new TypeError("XPTY0004", "Key argument to map:contains cannot contain multiple items");
        }
        if (keySeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem)) {
            throw new TypeError("XPTY0004", "Key argument to map:contains cannot be a function item");
        }
        Sequence atomKey = XdmCoercion.atomize(keySeq);
        if (atomKey.size() != 1 || !(atomKey.head() instanceof AtomicItem)) {
            throw new TypeError("XPTY0004", "Key argument to map:contains must atomize to a single atomic value");
        }
        return BooleanValue.of(mapItem.contains(atomKey.head()));
    }

    public static Sequence mapRemove(Sequence mapSeq, Sequence keysSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        if (keysSeq == null || keysSeq.isEmpty()) {
            return mapItem;
        }
        MapItem current = mapItem;
        SequenceIterator it = keysSeq.iterate();
        while (it.hasNext()) {
            Item key = it.next();
            if (key instanceof FunctionItem) {
                throw new TypeError("XPTY0004", "Key in map:remove cannot be a function item");
            }
            Sequence atomKey = XdmCoercion.atomize(Sequence.of(key));
            if (atomKey.size() == 1) {
                current = current.remove(atomKey.head());
            }
        }
        return current;
    }

    public static Sequence mapKeys(Sequence mapSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return EmptySequence.INSTANCE;
        }
        Sequence.Builder builder = Sequence.builder();
        for (Item k : mapItem.keys()) {
            builder.add(k);
        }
        return builder.build();
    }

    public static Sequence mapSize(Sequence mapSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || !(mapSeq.head() instanceof MapItem mapItem)) {
            return IntegerValue.ZERO;
        }
        return IntegerValue.of(mapItem.mapSize());
    }

    public static Sequence mapMerge(Sequence mapsSeq) {
        return mapMerge(mapsSeq, null);
    }

    public static Sequence mapMerge(Sequence mapsSeq, Sequence options) {
        if (mapsSeq == null || mapsSeq.isEmpty()) {
            return MapItem.EMPTY;
        }
        String duplicates = "use-first";
        if (options != null && !options.isEmpty() && options.head() instanceof MapItem optMap) {
            Sequence dupSeq = optMap.get(StringValue.of("duplicates"));
            if (dupSeq != null && !dupSeq.isEmpty()) {
                duplicates = dupSeq.head().stringValue().trim();
            }
        }
        final String dupPolicy = duplicates;
        MapItem.Builder builder = MapItem.builder();
        SequenceIterator it = mapsSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof MapItem mapItem)) {
                throw new TypeError("XPTY0004", "Operand in map:merge must be a map, found: " + item);
            }
            if ("use-last".equals(dupPolicy)) {
                mapItem.forEachEntry(builder::put);
            } else if ("combine".equals(dupPolicy)) {
                mapItem.forEachEntry((k, v) -> {
                    Sequence existing = builder.get(k);
                    builder.put(k, existing == null ? v : Sequence.concat(existing, v));
                });
            } else if ("reject".equals(dupPolicy)) {
                mapItem.forEachEntry((k, v) -> {
                    if (builder.containsKey(k)) {
                        throw new DynamicError("FOJS0003", "Duplicate key found in map:merge: " + k.item());
                    }
                    builder.put(k, v);
                });
            } else { // "use-first" (default)
                mapItem.forEachEntry((k, v) -> {
                    if (!builder.containsKey(k)) {
                        builder.put(k, v);
                    }
                });
            }
        }
        return builder.build();
    }

    public static Sequence mapForEach(Sequence mapSeq, Sequence actionSeq) {
        if (mapSeq == null || mapSeq.isEmpty() || actionSeq == null || actionSeq.isEmpty()) {
            return Sequence.empty();
        }
        Item mapItem = mapSeq.head();
        if (!(mapItem instanceof MapItem mi)) {
            throw new TypeError("XPTY0004", "First argument to map:for-each must be a map, found: " + mapItem);
        }
        Item actionItem = actionSeq.head();
        if (!(actionItem instanceof FunctionItem fi)) {
            throw new TypeError("XPTY0004", "Second argument to map:for-each must be a function, found: " + actionItem);
        }
        List<Item> result = new ArrayList<>();
        Controller ctrl = (fi instanceof HofRuntimeHelper.ControllerAwareCallable) ? Controller.current() : null;
        HofRuntimeHelper.ControllerAwareCallable direct = (ctrl != null) ? (HofRuntimeHelper.ControllerAwareCallable) fi : null;
        mi.forEachEntry((k, v) -> {
            Sequence res = direct != null ? direct.invoke2(ctrl, k.item(), v) : fi.invoke2(k.item(), v);
            if (res != null && !res.isEmpty()) {
                if (res instanceof Item single) {
                    result.add(single);
                } else {
                    SequenceIterator it = res.iterate();
                    while (it.hasNext()) {
                        result.add(it.next());
                    }
                }
            }
        });
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence mapFind(Sequence input, Sequence keySeq) {
        if (input == null || input.isEmpty() || keySeq == null || keySeq.isEmpty()) {
            return Sequence.empty();
        }
        Item key = keySeq.head();
        Sequence.Builder builder = Sequence.builder();
        collectMapFind(input, key, builder);
        return builder.build();
    }

    private static void collectMapFind(Sequence seq, Item key, Sequence.Builder builder) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof MapItem mapItem) {
                if (mapItem.contains(key)) {
                    builder.addSequence(mapItem.get(key));
                }
                for (Sequence val : mapItem.asMap().values()) {
                    collectMapFind(val, key, builder);
                }
            }
        }
    }

    // --- Array Functions ---
    public static Sequence arraySize(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return IntegerValue.ZERO;
        }
        return IntegerValue.of(arrayItem.arrayLength());
    }

    public static Sequence arrayGet(Sequence arraySeq, Sequence posSeq) {
        if (arraySeq == null || arraySeq.size() != 1 || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "First argument to array:get must be a single array");
        }
        return arrayItem.invoke(List.of(posSeq != null ? posSeq : Sequence.empty()));
    }

    public static Sequence arrayPut(Sequence arraySeq, Sequence posSeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "Expected array in array:put");
        }
        int pos = (int) Math.round(toDouble(posSeq));
        return arrayItem.put(pos, member != null ? member : Sequence.empty());
    }

    public static Sequence arrayAppend(Sequence arraySeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "Expected array in array:append");
        }
        return arrayItem.append(member != null ? member : Sequence.empty());
    }

    public static Sequence arrayInsertBefore(Sequence arraySeq, Sequence posSeq, Sequence member) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "Expected array in array:insert-before");
        }
        int pos = (int) Math.round(Double.parseDouble(posSeq.head().stringValue()));
        return arrayItem.insertBefore(pos, member != null ? member : Sequence.empty());
    }

    public static Sequence arrayRemove(Sequence arraySeq, Sequence posSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "Expected array in array:remove");
        }
        List<Integer> positions = new ArrayList<>();
        SequenceIterator it = posSeq.iterate();
        while (it.hasNext()) {
            positions.add((int) Math.round(Double.parseDouble(it.next().stringValue())));
        }
        positions.sort(Collections.reverseOrder());
        ArrayItem result = arrayItem;
        for (int p : positions) {
            result = result.remove(p);
        }
        return result;
    }

    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        int start = (int) Math.round(toDouble(startSeq));
        return arrayItem.subarray(start, arrayItem.arrayLength() - start + 1);
    }

    public static Sequence arraySubarray(Sequence arraySeq, Sequence startSeq, Sequence lenSeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        int start = (int) Math.round(toDouble(startSeq));
        int len = (int) Math.round(toDouble(lenSeq));
        return arrayItem.subarray(start, len);
    }

    public static Sequence arrayHead(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return Sequence.empty();
        }
        return arrayItem.get(1);
    }

    public static Sequence arrayTail(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.size() != 1 || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            throw new TypeError("XPTY0004", "Argument to array:tail must be a single array");
        }
        if (arrayItem.isEmptyArray()) {
            throw new DynamicError("FOAY0001", "array:tail called on empty array");
        }
        if (arrayItem.arrayLength() == 1) return ArrayItem.EMPTY;
        return arrayItem.subarray(2, arrayItem.arrayLength() - 1);
    }

    public static Sequence arrayReverse(Sequence arraySeq) {
        if (arraySeq == null || arraySeq.isEmpty() || !(arraySeq.head() instanceof ArrayItem arrayItem)) {
            return ArrayItem.EMPTY;
        }
        List<Sequence> rev = new ArrayList<>(arrayItem.members());
        Collections.reverse(rev);
        return new ArrayItem(rev);
    }

    public static Sequence arrayJoin(Sequence arraysSeq) {
        if (arraysSeq == null || arraysSeq.isEmpty()) {
            return ArrayItem.EMPTY;
        }
        List<Sequence> all = new ArrayList<>();
        SequenceIterator it = arraysSeq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem arr) {
                all.addAll(arr.members());
            }
        }
        return new ArrayItem(all);
    }

    public static Sequence arrayFlatten(Sequence input) {
        if (input == null || input.isEmpty()) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        flattenInput(input, builder);
        return builder.build();
    }

    private static void flattenInput(Sequence seq, Sequence.Builder builder) {
        if (seq == null || seq.isEmpty()) return;
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof ArrayItem arr) {
                for (Sequence member : arr.members()) {
                    flattenInput(member, builder);
                }
            } else {
                builder.add(item);
            }
        }
    }

    public static Sequence stringJoin(Sequence seq) {
        return stringJoin(seq, StringValue.EMPTY);
    }

    public static Sequence stringToCodepoints(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        String str = requireStringOrUntyped(arg);
        int len = str.length();
        if (len == 0) {
            return Sequence.empty();
        }
        Sequence.Builder builder = Sequence.builder();
        for (int i = 0; i < len; ) {
            int cp = str.codePointAt(i);
            builder.add(IntegerValue.of(cp));
            i += Character.charCount(cp);
        }
        return builder.build();
    }

    public static Sequence codepointsToString(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return StringValue.EMPTY;
        }
        Sequence atom = XdmCoercion.atomize(arg);
        if (atom.isEmpty()) {
            return StringValue.EMPTY;
        }
        int size = atom.size();
        StringBuilder sb = size > 0 ? new StringBuilder(size) : new StringBuilder();
        SequenceIterator it = atom.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof UntypedAtomic ua) {
                item = XdmCoercion.castAs(ua, AtomicType.INTEGER);
            }
            if (!(item instanceof IntegerItem ii)) {
                throw new TypeError("XPTY0004",
                        "Arguments to fn:codepoints-to-string must be xs:integer, got " + item.getClass().getSimpleName());
            }
            BigInteger bi = ii.asBigInteger();
            if (bi.compareTo(BigInteger.ONE) < 0 || bi.compareTo(BigInteger.valueOf(0x10FFFFL)) > 0) {
                throw new DynamicError("FOCH0001", "Invalid XML code point in codepoints-to-string: " + bi);
            }
            int cp = bi.intValueExact();
            if (!isValidXmlCodePoint(cp)) {
                throw new DynamicError("FOCH0001", "Invalid XML code point in codepoints-to-string: " + cp);
            }
            sb.appendCodePoint(cp);
        }
        return StringValue.of(sb.toString());
    }

    private static boolean isValidXmlCodePoint(long cp) {
        return (cp >= 0x1 && cp <= 0xD7FF)
                || (cp >= 0xE000 && cp <= 0xFFFD)
                || (cp >= 0x10000 && cp <= 0x10FFFF);
    }

    public static Sequence stringJoin(Sequence seq, Sequence sepSeq) {
        if (sepSeq == null || sepSeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Separator argument to fn:string-join must be a single xs:string");
        }
        String sep = requireStringOrUntyped(sepSeq);
        if (seq == null || seq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Sequence atom = XdmCoercion.atomize(seq);
        if (atom.isEmpty()) {
            return StringValue.EMPTY;
        }
        StringBuilder sb = new StringBuilder();
        SequenceIterator it = atom.iterate();
        boolean first = true;
        while (it.hasNext()) {
            if (!first) sb.append(sep);
            sb.append(it.next().stringValue());
            first = false;
        }
        return StringValue.of(sb.toString());
    }

    // --- JSON Functions ---
    public static Sequence parseJson(Sequence jsonSeq) {
        return JsonParser.parse(jsonSeq);
    }

    public static Sequence parseJson(Sequence jsonSeq, Sequence optionsSeq) {
        return JsonParser.parse(jsonSeq, optionsSeq);
    }

    public static Sequence jsonToXml(Sequence jsonSeq) {
        return JsonToXmlConverter.convert(jsonSeq, null);
    }

    public static Sequence jsonToXml(Sequence jsonSeq, Sequence optionsSeq) {
        return JsonToXmlConverter.convert(jsonSeq, optionsSeq);
    }

    public static Sequence xmlToJson(Sequence nodeSeq) {
        return XmlToJsonConverter.convert(nodeSeq, null);
    }

    public static Sequence xmlToJson(Sequence nodeSeq, Sequence optionsSeq) {
        return XmlToJsonConverter.convert(nodeSeq, optionsSeq);
    }


}

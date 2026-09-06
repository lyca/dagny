package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.xdm.Sequence;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fast O(1) registry and dispatcher for XPath/XQuery functions.
 */
public final class FunctionRegistry {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";
    public static final String MAP_URI = "http://www.w3.org/2005/xpath-functions/map";
    public static final String ARRAY_URI = "http://www.w3.org/2005/xpath-functions/array";

    private final Map<FunctionKey, XPathFunction> functions = new ConcurrentHashMap<>();

    public FunctionRegistry() {}

    public static FunctionRegistry standard() {
        FunctionRegistry registry = new FunctionRegistry();
        registry.registerStandardFunctions();
        return registry;
    }

    public void register(String uri, String localName, int arity, XPathFunction fn) {
        Objects.requireNonNull(localName, "localName must not be null");
        Objects.requireNonNull(fn, "fn must not be null");
        functions.put(new FunctionKey(uri, localName, arity), fn);
    }

    public XPathFunction lookup(String uri, String localName, int arity) {
        String u = uri;
        if ("map".equals(uri)) {
            u = MAP_URI;
        } else if ("array".equals(uri)) {
            u = ARRAY_URI;
        } else if (uri == null || uri.isEmpty() || "fn".equals(uri)) {
            u = FN_URI;
        }
        if ("concat".equals(localName) && arity >= 2 && FN_URI.equals(u)) {
            return BuiltInFunctions::concat;
        }
        XPathFunction fn = functions.get(new FunctionKey(u, localName, arity));
        if (fn == null && !u.equals(uri)) {
            fn = functions.get(new FunctionKey(uri, localName, arity));
        }
        return fn;
    }

    private void registerStandardFunctions() {
        // Array functions
        register(ARRAY_URI, "size", 1, args -> BuiltInFunctions.arraySize(args[0]));
        register(ARRAY_URI, "get", 2, args -> BuiltInFunctions.arrayGet(args[0], args[1]));
        register(ARRAY_URI, "put", 3, args -> BuiltInFunctions.arrayPut(args[0], args[1], args[2]));
        register(ARRAY_URI, "append", 2, args -> BuiltInFunctions.arrayAppend(args[0], args[1]));
        register(ARRAY_URI, "subarray", 2, args -> BuiltInFunctions.arraySubarray(args[0], args[1]));
        register(ARRAY_URI, "subarray", 3, args -> BuiltInFunctions.arraySubarray(args[0], args[1], args[2]));
        register(ARRAY_URI, "head", 1, args -> BuiltInFunctions.arrayHead(args[0]));
        register(ARRAY_URI, "tail", 1, args -> BuiltInFunctions.arrayTail(args[0]));
        register(ARRAY_URI, "reverse", 1, args -> BuiltInFunctions.arrayReverse(args[0]));
        register(ARRAY_URI, "join", 1, args -> BuiltInFunctions.arrayJoin(args[0]));
        register(ARRAY_URI, "flatten", 1, args -> BuiltInFunctions.arrayFlatten(args[0]));
        // Map functions
        register(MAP_URI, "merge", 1, args -> BuiltInFunctions.mapMerge(args[0]));
        register(MAP_URI, "merge", 2, args -> BuiltInFunctions.mapMerge(args[0], args[1]));
        register(MAP_URI, "entry", 2, args -> BuiltInFunctions.mapEntry(args[0], args[1]));
        register(MAP_URI, "get", 2, args -> BuiltInFunctions.mapGet(args[0], args[1]));
        register(MAP_URI, "put", 3, args -> BuiltInFunctions.mapPut(args[0], args[1], args[2]));
        register(MAP_URI, "contains", 2, args -> BuiltInFunctions.mapContains(args[0], args[1]));
        register(MAP_URI, "remove", 2, args -> BuiltInFunctions.mapRemove(args[0], args[1]));
        register(MAP_URI, "keys", 1, args -> BuiltInFunctions.mapKeys(args[0]));
        register(MAP_URI, "size", 1, args -> BuiltInFunctions.mapSize(args[0]));
        register(MAP_URI, "find", 2, args -> BuiltInFunctions.mapFind(args[0], args[1]));
        // String functions
        register(FN_URI, "string", 0, args -> BuiltInFunctions.string(null));
        register(FN_URI, "string", 1, args -> BuiltInFunctions.string(args[0]));
        register(FN_URI, "string-join", 1, args -> BuiltInFunctions.stringJoin(args[0]));
        register(FN_URI, "string-join", 2, args -> BuiltInFunctions.stringJoin(args[0], args[1]));
        register(FN_URI, "concat", 2, args -> BuiltInFunctions.concat(args[0], args[1]));
        register(FN_URI, "concat", 3, args -> BuiltInFunctions.concat(args[0], args[1], args[2]));
        register(FN_URI, "concat", 4, args -> BuiltInFunctions.concat(args[0], args[1], args[2], args[3]));
        register(FN_URI, "substring", 2, args -> BuiltInFunctions.substring(args[0], args[1]));
        register(FN_URI, "substring", 3, args -> BuiltInFunctions.substring(args[0], args[1], args[2]));
        register(FN_URI, "string-length", 0, args -> BuiltInFunctions.stringLength(null));
        register(FN_URI, "string-length", 1, args -> BuiltInFunctions.stringLength(args[0]));
        register(FN_URI, "normalize-space", 0, args -> BuiltInFunctions.normalizeSpace(null));
        register(FN_URI, "normalize-space", 1, args -> BuiltInFunctions.normalizeSpace(args[0]));
        register(FN_URI, "contains", 2, args -> BuiltInFunctions.contains(args[0], args[1]));
        register(FN_URI, "starts-with", 2, args -> BuiltInFunctions.startsWith(args[0], args[1]));
        register(FN_URI, "ends-with", 2, args -> BuiltInFunctions.endsWith(args[0], args[1]));
        register(FN_URI, "matches", 2, args -> BuiltInFunctions.matches(args[0], args[1]));
        register(FN_URI, "replace", 3, args -> BuiltInFunctions.replace(args[0], args[1], args[2]));
        register(FN_URI, "upper-case", 1, args -> BuiltInFunctions.upperCase(args[0]));
        register(FN_URI, "lower-case", 1, args -> BuiltInFunctions.lowerCase(args[0]));

        // Boolean functions
        register(FN_URI, "boolean", 1, args -> BuiltInFunctions.booleanFn(args[0]));
        register(FN_URI, "not", 1, args -> BuiltInFunctions.not(args[0]));
        register(FN_URI, "true", 0, args -> BuiltInFunctions.trueFn());
        register(FN_URI, "false", 0, args -> BuiltInFunctions.falseFn());

        // Sequence functions
        register(FN_URI, "count", 1, args -> BuiltInFunctions.count(args[0]));
        register(FN_URI, "empty", 1, args -> BuiltInFunctions.empty(args[0]));
        register(FN_URI, "exists", 1, args -> BuiltInFunctions.exists(args[0]));
        register(FN_URI, "head", 1, args -> BuiltInFunctions.head(args[0]));
        register(FN_URI, "tail", 1, args -> BuiltInFunctions.tail(args[0]));

        // Numeric functions
        register(FN_URI, "number", 0, args -> BuiltInFunctions.number(null));
        register(FN_URI, "number", 1, args -> BuiltInFunctions.number(args[0]));
        register(FN_URI, "abs", 1, args -> BuiltInFunctions.abs(args[0]));
        register(FN_URI, "round", 1, args -> BuiltInFunctions.round(args[0]));
        register(FN_URI, "floor", 1, args -> BuiltInFunctions.floor(args[0]));
        register(FN_URI, "ceiling", 1, args -> BuiltInFunctions.ceiling(args[0]));
        register(FN_URI, "sum", 1, args -> BuiltInFunctions.sum(args[0]));
        register(FN_URI, "sum", 2, args -> BuiltInFunctions.sum(args[0], args[1]));

        // Higher-Order functions
        register(FN_URI, "for-each", 2, args -> BuiltInFunctions.forEach(args[0], args[1]));
        register(FN_URI, "filter", 2, args -> BuiltInFunctions.filter(args[0], args[1]));
        register(FN_URI, "fold-left", 3, args -> BuiltInFunctions.foldLeft(args[0], args[1], args[2]));
        register(FN_URI, "fold-right", 3, args -> BuiltInFunctions.foldRight(args[0], args[1], args[2]));
        register(FN_URI, "for-each-pair", 3, args -> BuiltInFunctions.forEachPair(args[0], args[1], args[2]));

        // Introspection / Static context functions
        register(FN_URI, "system-property", 1, args -> BuiltInFunctions.systemProperty(args[0]));
        register(FN_URI, "function-available", 1, args -> BuiltInFunctions.functionAvailable(args[0]));
        register(FN_URI, "function-available", 2, args -> BuiltInFunctions.functionAvailable(args[0], args[1]));
        register(FN_URI, "element-available", 1, args -> BuiltInFunctions.elementAvailable(args[0]));
        register(FN_URI, "type-available", 1, args -> BuiltInFunctions.typeAvailable(args[0]));
        register(FN_URI, "regex-group", 1, args -> Sequence.empty());
    }

    private record FunctionKey(String uri, String localName, int arity) {
        FunctionKey {
            uri = (uri == null || uri.isEmpty() || "fn".equals(uri)) ? FN_URI : uri;
        }
    }
}

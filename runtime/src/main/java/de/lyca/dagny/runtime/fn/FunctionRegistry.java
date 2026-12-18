// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.transform.ContextFunctionRuntimeHelper;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.TypeValidator;

import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.EmptySequence;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.XsCastHelper;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.TypeError;

import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fast O(1) registry and dispatcher for XPath/XQuery functions.
 */
public final class FunctionRegistry {

    public static final String FN_URI = "http://www.w3.org/2005/xpath-functions";
    public static final String MATH_URI = "http://www.w3.org/2005/xpath-functions/math";
    public static final String MAP_URI = "http://www.w3.org/2005/xpath-functions/map";
    public static final String ARRAY_URI = "http://www.w3.org/2005/xpath-functions/array";
    public static final String XS_URI = "http://www.w3.org/2001/XMLSchema";
    public static final String EXSL_COMMON_URI = "http://exslt.org/common";

    private static final FunctionRegistry STANDARD_SHARED = createStandardShared();

    private final Map<FunctionKey, XPathFunction> functions;
    private final Map<FunctionKey, SequenceType> returnTypes;

    public FunctionRegistry() {
        this(new ConcurrentHashMap<>(), new ConcurrentHashMap<>());
    }

    private FunctionRegistry(Map<FunctionKey, XPathFunction> functions, Map<FunctionKey, SequenceType> returnTypes) {
        this.functions = functions;
        this.returnTypes = returnTypes;
    }

    private static FunctionRegistry createStandardShared() {
        FunctionRegistry builder = new FunctionRegistry(new HashMap<>(512), new HashMap<>());
        builder.registerStandardFunctions();
        return new FunctionRegistry(Map.copyOf(builder.functions), Map.copyOf(builder.returnTypes));
    }

    /**
     * Returns an immutable, thread-safe shared registry containing all standard XPath/XSLT functions.
     * Any attempt to call {@link #register} on the returned instance throws {@link UnsupportedOperationException}.
     */
    public static FunctionRegistry standardShared() {
        return STANDARD_SHARED;
    }

    /**
     * Returns a fresh mutable registry pre-populated with all standard XPath/XSLT functions.
     */
    public static FunctionRegistry standard() {
        return new FunctionRegistry(
                new ConcurrentHashMap<>(STANDARD_SHARED.functions),
                new ConcurrentHashMap<>(STANDARD_SHARED.returnTypes));
    }

    public void register(String uri, String localName, int arity, XPathFunction fn) {
        register(uri, localName, arity, fn, null);
    }

    public void register(String uri, String localName, int arity, XPathFunction fn, SequenceType returnType) {
        Objects.requireNonNull(localName, "localName must not be null");
        Objects.requireNonNull(fn, "fn must not be null");
        FunctionKey key = new FunctionKey(normalizeUri(uri), localName, arity);
        functions.put(key, fn);
        if (returnType != null) {
            returnTypes.put(key, returnType);
        }
    }

    public static String normalizeUri(String uri) {
        if ("map".equals(uri)) {
            return MAP_URI;
        } else if ("array".equals(uri)) {
            return ARRAY_URI;
        } else if ("math".equals(uri)) {
            return MATH_URI;
        } else if ("xs".equals(uri) || "xsd".equals(uri)) {
            return XS_URI;
        } else if (uri == null || uri.isEmpty() || "fn".equals(uri) || "xpath".equals(uri)) {
            return FN_URI;
        }
        return uri;
    }

    public SequenceType lookupReturnType(String uri, String localName, int arity) {
        String u = normalizeUri(uri);
        if ("concat".equals(localName) && arity >= 2 && FN_URI.equals(u)) {
            return SequenceType.STRING;
        }
        SequenceType rt = returnTypes.get(new FunctionKey(u, localName, arity));
        if (rt == null && !u.equals(uri)) {
            rt = returnTypes.get(new FunctionKey(uri, localName, arity));
        }
        if (rt != null) {
            return rt;
        }
        return lookupStandardReturnType(u, localName, arity);
    }

    private SequenceType lookupStandardReturnType(String u, String localName, int arity) {
        if (XS_URI.equals(u) && arity == 1) {
            return switch (localName) {
                case "long", "short", "byte", "integer", "int", "nonNegativeInteger", "positiveInteger",
                     "nonPositiveInteger", "negativeInteger", "unsignedLong", "unsignedInt",
                     "unsignedShort", "unsignedByte" -> SequenceType.INTEGER_OPTIONAL;
                case "double" -> SequenceType.DOUBLE_OPTIONAL;
                case "float" -> SequenceType.FLOAT_OPTIONAL;
                case "decimal" -> SequenceType.DECIMAL_OPTIONAL;
                case "numeric" -> SequenceType.NUMERIC_OPTIONAL;
                case "string", "token", "normalizedString", "language", "NMTOKEN", "Name", "NCName",
                     "ID", "IDREF", "ENTITY" -> SequenceType.STRING_OPTIONAL;
                case "NMTOKENS", "IDREFS", "ENTITIES" -> SequenceType.STRING_STAR;
                case "boolean" -> SequenceType.BOOLEAN_OPTIONAL;
                case "date" -> SequenceType.DATE_OPTIONAL;
                case "time" -> SequenceType.TIME_OPTIONAL;
                case "dateTime" -> SequenceType.DATE_TIME_OPTIONAL;
                case "dateTimeStamp" -> new SequenceType(AtomicItemType.DATE_TIME_STAMP, Occurrence.ZERO_OR_ONE);
                case "duration" -> SequenceType.DURATION_OPTIONAL;
                case "yearMonthDuration" -> SequenceType.YEAR_MONTH_DURATION_OPTIONAL;
                case "dayTimeDuration" -> SequenceType.DAY_TIME_DURATION_OPTIONAL;
                case "gYearMonth" -> SequenceType.G_YEAR_MONTH_OPTIONAL;
                case "gYear" -> SequenceType.G_YEAR_OPTIONAL;
                case "gMonthDay" -> SequenceType.G_MONTH_DAY_OPTIONAL;
                case "gDay" -> SequenceType.G_DAY_OPTIONAL;
                case "gMonth" -> SequenceType.G_MONTH_OPTIONAL;
                case "hexBinary" -> SequenceType.HEX_BINARY_OPTIONAL;
                case "base64Binary" -> SequenceType.BASE64_BINARY_OPTIONAL;
                case "anyURI" -> SequenceType.ANY_URI_OPTIONAL;
                case "QName" -> SequenceType.QNAME_OPTIONAL;
                case "untypedAtomic" -> new SequenceType(AtomicItemType.UNTYPED_ATOMIC, Occurrence.ZERO_OR_ONE);
                case "error" -> SequenceType.ERROR_OPTIONAL;
                default -> SequenceType.ANY_ATOMIC_TYPE_OPTIONAL;
            };
        }
        if (MATH_URI.equals(u)) {
            return "pi".equals(localName) ? SequenceType.DOUBLE : SequenceType.DOUBLE_OPTIONAL;
        }
        if (MAP_URI.equals(u)) {
            return switch (localName) {
                case "merge", "entry", "put", "remove" -> SequenceType.MAP;
                case "contains" -> SequenceType.BOOLEAN;
                case "size" -> SequenceType.INTEGER;
                case "keys" -> SequenceType.ANY_ATOMIC_TYPE_STAR;
                case "find" -> SequenceType.ARRAY;
                default -> SequenceType.ANY;
            };
        }
        if (ARRAY_URI.equals(u)) {
            return switch (localName) {
                case "size" -> SequenceType.INTEGER;
                case "put", "append", "insert-before", "remove", "subarray", "tail", "reverse", "join",
                     "filter", "for-each", "for-each-pair", "sort" -> SequenceType.ARRAY;
                case "flatten" -> SequenceType.ITEM_STAR;
                default -> SequenceType.ANY;
            };
        }
        if (FN_URI.equals(u)) {
            return switch (localName) {
                case "boolean", "not", "true", "false", "empty", "exists", "contains",
                     "starts-with", "ends-with", "matches", "deep-equal", "has-children",
                     "codepoint-equal", "function-available", "element-available", "type-available",
                     "contains-token" -> SequenceType.BOOLEAN;
                case "nilled" -> SequenceType.BOOLEAN_OPTIONAL;
                case "count", "position", "last", "string-length", "function-arity" -> SequenceType.INTEGER;
                case "compare", "year-from-dateTime", "month-from-dateTime", "day-from-dateTime",
                     "hours-from-dateTime", "minutes-from-dateTime", "year-from-date", "month-from-date",
                     "day-from-date", "hours-from-time", "minutes-from-time", "years-from-duration",
                     "months-from-duration", "days-from-duration", "hours-from-duration", "minutes-from-duration" -> SequenceType.INTEGER_OPTIONAL;
                case "seconds-from-dateTime", "seconds-from-time", "seconds-from-duration" -> SequenceType.DECIMAL_OPTIONAL;
                case "string", "codepoints-to-string", "string-join", "substring", "substring-before",
                     "substring-after", "translate", "normalize-space", "replace", "upper-case",
                     "lower-case", "generate-id", "name", "local-name", "system-property",
                     "regex-group", "default-collation", "normalize-unicode", "format-date",
                     "format-dateTime", "format-time", "format-number", "format-integer", "concat" -> SequenceType.STRING;
                case "default-language" -> new SequenceType(AtomicItemType.LANGUAGE, Occurrence.EXACTLY_ONE);
                case "local-name-from-QName", "prefix-from-QName", "xml-to-json" -> SequenceType.STRING_OPTIONAL;
                case "tokenize" -> SequenceType.STRING_STAR;
                case "string-to-codepoints", "index-of" -> SequenceType.INTEGER_STAR;
                case "number" -> SequenceType.DOUBLE;
                case "abs", "round", "round-half-to-even", "floor", "ceiling", "avg", "sum", "min", "max" -> SequenceType.NUMERIC_OPTIONAL;
                case "current-dateTime" -> SequenceType.DATE_TIME;
                case "current-date" -> SequenceType.DATE;
                case "current-time" -> SequenceType.TIME;
                case "implicit-timezone" -> SequenceType.DAY_TIME_DURATION;
                case "dateTime", "adjust-dateTime-to-timezone", "parse-ietf-date" -> SequenceType.DATE_TIME_OPTIONAL;
                case "adjust-date-to-timezone" -> SequenceType.DATE_OPTIONAL;
                case "adjust-time-to-timezone" -> SequenceType.TIME_OPTIONAL;
                case "timezone-from-dateTime", "timezone-from-date", "timezone-from-time" -> SequenceType.DAY_TIME_DURATION_OPTIONAL;
                case "QName" -> SequenceType.QNAME;
                case "node-name", "resolve-QName", "function-name" -> SequenceType.QNAME_OPTIONAL;
                case "namespace-uri", "document-uri", "base-uri", "static-base-uri", "resolve-uri",
                     "encode-for-uri", "iri-to-uri", "escape-html-uri", "namespace-uri-from-QName",
                     "namespace-uri-for-prefix" -> SequenceType.ANY_URI_OPTIONAL;
                case "root", "parse-xml", "parse-xml-fragment" -> SequenceType.NODE_OPTIONAL;
                case "outermost", "innermost" -> SequenceType.NODE_STAR;
                case "json-to-xml" -> SequenceType.ELEMENT_STAR;
                case "analyze-string" -> new SequenceType(de.lyca.dagny.runtime.type.ElementTest.ANY, Occurrence.EXACTLY_ONE);
                case "collection" -> SequenceType.NODE_STAR;
                case "uri-collection" -> new SequenceType(AtomicItemType.ANY_URI, Occurrence.ZERO_OR_MORE);
                case "transform" -> SequenceType.MAP;
                case "data", "distinct-values" -> SequenceType.ANY_ATOMIC_TYPE_STAR;
                case "error" -> SequenceType.EMPTY;
                default -> SequenceType.ANY;
            };
        }
        return SequenceType.ANY;
    }

    public boolean contains(String uri, String localName, int arity) {
        return lookup(uri, localName, arity) != null;
    }

    public XPathFunction lookup(String uri, String localName, int arity) {
        String u = normalizeUri(uri);
        if ("concat".equals(localName) && arity >= 2 && FN_URI.equals(u)) {
            return BuiltInFunctions::concat;
        }
        XPathFunction fn = functions.get(new FunctionKey(u, localName, arity));
        if (fn == null && !u.equals(uri)) {
            fn = functions.get(new FunctionKey(uri, localName, arity));
        }
        if (fn == null && (XS_URI.equals(u) || "xs".equals(uri) || "xsd".equals(uri)) && arity == 1) {
            if (!XsCastHelper.isValidConstructorType(localName)) {
                return null;
            }
            if ("NMTOKENS".equals(localName) || "IDREFS".equals(localName) || "ENTITIES".equals(localName)) {
                return args -> XsCastHelper.constructListType(args[0], localName);
            }
            return args -> {
                Controller ctrl = Controller.current();
                Map<String, String> ns = ctrl != null ? ctrl.stylesheetNamespaces() : null;
                return XsCastHelper.castSequence(args[0], localName, true, ns);
            };
        }
        return fn;
    }

    private void registerStandardFunctions() {
        // Array functions
        register(ARRAY_URI, "size", 1, args -> BuiltInFunctions.arraySize(args[0]));
        register(ARRAY_URI, "get", 2, args -> BuiltInFunctions.arrayGet(args[0], args[1]));
        register(ARRAY_URI, "put", 3, args -> BuiltInFunctions.arrayPut(args[0], args[1], args[2]));
        register(ARRAY_URI, "append", 2, args -> BuiltInFunctions.arrayAppend(args[0], args[1]));
        register(ARRAY_URI, "insert-before", 3, args -> BuiltInFunctions.arrayInsertBefore(args[0], args[1], args[2]));
        register(ARRAY_URI, "remove", 2, args -> BuiltInFunctions.arrayRemove(args[0], args[1]));
        register(ARRAY_URI, "subarray", 2, args -> BuiltInFunctions.arraySubarray(args[0], args[1]));
        register(ARRAY_URI, "subarray", 3, args -> BuiltInFunctions.arraySubarray(args[0], args[1], args[2]));
        register(ARRAY_URI, "head", 1, args -> BuiltInFunctions.arrayHead(args[0]));
        register(ARRAY_URI, "tail", 1, args -> BuiltInFunctions.arrayTail(args[0]));
        register(ARRAY_URI, "reverse", 1, args -> BuiltInFunctions.arrayReverse(args[0]));
        register(ARRAY_URI, "join", 1, args -> BuiltInFunctions.arrayJoin(args[0]));
        register(ARRAY_URI, "flatten", 1, args -> BuiltInFunctions.arrayFlatten(args[0]));
        register(ARRAY_URI, "filter", 2, args -> ArrayHofFunctions.filter(args[0], args[1]));
        register(ARRAY_URI, "for-each", 2, args -> ArrayHofFunctions.forEach(args[0], args[1]));
        register(ARRAY_URI, "for-each-pair", 3, args -> ArrayHofFunctions.forEachPair(args[0], args[1], args[2]));
        register(ARRAY_URI, "fold-left", 3, args -> ArrayHofFunctions.foldLeft(args[0], args[1], args[2]));
        register(ARRAY_URI, "fold-right", 3, args -> ArrayHofFunctions.foldRight(args[0], args[1], args[2]));
        register(ARRAY_URI, "sort", 1, args -> ArrayHofFunctions.sort(args[0]));
        register(ARRAY_URI, "sort", 2, args -> ArrayHofFunctions.sort(args[0], args[1]));
        register(ARRAY_URI, "sort", 3, args -> ArrayHofFunctions.sort(args[0], args[1], args[2]));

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
        register(MAP_URI, "for-each", 2, args -> BuiltInFunctions.mapForEach(args[0], args[1]));

        // XML Schema 1-arg constructor functions (pre-registered to avoid per-call lookup & lambda allocation)
        for (AtomicItemType ait : AtomicItemType.values()) {
            if (ait == AtomicItemType.ANY_ATOMIC_TYPE || ait == AtomicItemType.NOTATION) {
                continue;
            }
            String local = ait.localName();
            if (ait == AtomicItemType.QNAME) {
                register(XS_URI, local, 1, args -> {
                    Controller ctrl = Controller.current();
                    Map<String, String> ns = ctrl != null ? ctrl.stylesheetNamespaces() : null;
                    return XsCastHelper.castSequence(args[0], de.lyca.dagny.runtime.xdm.AtomicType.QNAME, true, ns);
                });
            } else {
                de.lyca.dagny.runtime.xdm.AtomicType prim = XsCastHelper.toPrimitiveAtomicType(local);
                if (prim != null) {
                    register(XS_URI, local, 1, args -> XsCastHelper.castSequence(args[0], prim, true, null));
                } else {
                    register(XS_URI, local, 1, args -> XsCastHelper.castSequence(args[0], ait, true, null));
                }
            }
        }
        register(XS_URI, "NMTOKENS", 1, args -> XsCastHelper.constructListType(args[0], "NMTOKENS"));
        register(XS_URI, "IDREFS", 1, args -> XsCastHelper.constructListType(args[0], "IDREFS"));
        register(XS_URI, "ENTITIES", 1, args -> XsCastHelper.constructListType(args[0], "ENTITIES"));

        // Accumulator functions
        register(FN_URI, "accumulator-before", 1, args -> {
            throw new de.lyca.dagny.runtime.error.DynamicError("XPDY0002", "Context item is absent for accumulator-before()");
        });
        register(FN_URI, "accumulator-after", 1, args -> {
            throw new de.lyca.dagny.runtime.error.DynamicError("XPDY0002", "Context item is absent for accumulator-after()");
        });

        // Node / Identifier functions
        register(FN_URI, "generate-id", 0, args -> BuiltInFunctions.generateId(null));
        register(FN_URI, "generate-id", 1, args -> BuiltInFunctions.generateId(args[0]));
        register(FN_URI, "lang", 2, args -> ContextFunctionRuntimeHelper.fnLang2(args[0], args[1]));
        register(FN_URI, "id", 2, args -> ContextFunctionRuntimeHelper.fnId2(
                Controller.current(), null, NodeStore.NULL_NODE, args[0], args[1] != null ? args[1] : Sequence.empty()));
        register(FN_URI, "element-with-id", 2, args -> ContextFunctionRuntimeHelper.fnElementWithId2(
                Controller.current(), null, NodeStore.NULL_NODE, args[0], args[1] != null ? args[1] : Sequence.empty()));
        register(FN_URI, "idref", 2, args -> ContextFunctionRuntimeHelper.fnIdref2(
                Controller.current(), null, NodeStore.NULL_NODE, args[0], args[1] != null ? args[1] : Sequence.empty()));

        // String functions
        register(FN_URI, "string", 0, args -> BuiltInFunctions.string(null));
        register(FN_URI, "string", 1, args -> BuiltInFunctions.string(args[0]));
        register(FN_URI, "string-to-codepoints", 1, args -> BuiltInFunctions.stringToCodepoints(args[0]));
        register(FN_URI, "codepoints-to-string", 1, args -> BuiltInFunctions.codepointsToString(args[0]));
        register(FN_URI, "string-join", 1, args -> BuiltInFunctions.stringJoin(args[0]));
        register(FN_URI, "string-join", 2, args -> BuiltInFunctions.stringJoin(args[0], args[1]));
        register(FN_URI, "concat", 2, args -> BuiltInFunctions.concat(args[0], args[1]));
        register(FN_URI, "concat", 3, args -> BuiltInFunctions.concat(args[0], args[1], args[2]));
        register(FN_URI, "concat", 4, args -> BuiltInFunctions.concat(args[0], args[1], args[2], args[3]));
        register(FN_URI, "substring", 2, args -> BuiltInFunctions.substring(args[0], args[1]));
        register(FN_URI, "substring", 3, args -> BuiltInFunctions.substring(args[0], args[1], args[2]));
        register(FN_URI, "compare", 2, args -> BuiltInFunctions.compare(args[0], args[1]));
        register(FN_URI, "compare", 3, args -> BuiltInFunctions.compare(args[0], args[1], args[2]));
        register(FN_URI, "substring-before", 2, args -> BuiltInFunctions.substringBefore(args[0], args[1]));
        register(FN_URI, "substring-before", 3, args -> BuiltInFunctions.substringBefore(args[0], args[1], args[2]));
        register(FN_URI, "substring-after", 2, args -> BuiltInFunctions.substringAfter(args[0], args[1]));
        register(FN_URI, "substring-after", 3, args -> BuiltInFunctions.substringAfter(args[0], args[1], args[2]));
        register(FN_URI, "translate", 3, args -> BuiltInFunctions.translate(args[0], args[1], args[2]));
        register(FN_URI, "QName", 2, args -> constructQName(args[0], args[1]));
        register(FN_URI, "string-length", 0, args -> BuiltInFunctions.stringLength(null));
        register(FN_URI, "string-length", 1, args -> BuiltInFunctions.stringLength(args[0]));
        register(FN_URI, "normalize-space", 0, args -> BuiltInFunctions.normalizeSpace(null));
        register(FN_URI, "normalize-space", 1, args -> BuiltInFunctions.normalizeSpace(args[0]));
        register(FN_URI, "contains", 2, args -> BuiltInFunctions.contains(args[0], args[1]));
        register(FN_URI, "contains", 3, args -> BuiltInFunctions.contains(args[0], args[1], args[2]));
        register(FN_URI, "starts-with", 2, args -> BuiltInFunctions.startsWith(args[0], args[1]));
        register(FN_URI, "starts-with", 3, args -> BuiltInFunctions.startsWith(args[0], args[1], args[2]));
        register(FN_URI, "ends-with", 2, args -> BuiltInFunctions.endsWith(args[0], args[1]));
        register(FN_URI, "ends-with", 3, args -> BuiltInFunctions.endsWith(args[0], args[1], args[2]));
        register(FN_URI, "matches", 2, args -> BuiltInFunctions.matches(args[0], args[1]));
        register(FN_URI, "matches", 3, args -> BuiltInFunctions.matches(args[0], args[1], args[2]));
        register(FN_URI, "replace", 3, args -> BuiltInFunctions.replace(args[0], args[1], args[2]));
        register(FN_URI, "replace", 4, args -> BuiltInFunctions.replace(args[0], args[1], args[2], args[3]));
        register(FN_URI, "tokenize", 1, args -> BuiltInFunctions.tokenize(args[0]));
        register(FN_URI, "tokenize", 2, args -> BuiltInFunctions.tokenize(args[0], args[1]));
        register(FN_URI, "tokenize", 3, args -> BuiltInFunctions.tokenize(args[0], args[1], args[2]));
        register(FN_URI, "analyze-string", 2, args -> AnalyzeStringFunction.analyzeString(args[0], args[1], null));
        register(FN_URI, "analyze-string", 3, args -> AnalyzeStringFunction.analyzeString(args[0], args[1], args[2]));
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
        register(FN_URI, "reverse", 1, args -> BuiltInFunctions.reverse(args[0]));
        register(FN_URI, "tail", 1, args -> BuiltInFunctions.tail(args[0]));
        register(FN_URI, "subsequence", 2, args -> BuiltInFunctions.subsequence(args[0], args[1]));
        register(FN_URI, "subsequence", 3, args -> BuiltInFunctions.subsequence(args[0], args[1], args[2]));
        register(FN_URI, "remove", 2, args -> BuiltInFunctions.remove(args[0], args[1]));
        register(FN_URI, "insert-before", 3, args -> BuiltInFunctions.insertBefore(args[0], args[1], args[2]));
        register(FN_URI, "index-of", 2, args -> BuiltInFunctions.indexOf(args[0], args[1]));
        register(FN_URI, "index-of", 3, args -> BuiltInFunctions.indexOf(args[0], args[1], args[2]));
        register(FN_URI, "distinct-values", 1, args -> BuiltInFunctions.distinctValues(args[0]));
        register(FN_URI, "distinct-values", 2, args -> BuiltInFunctions.distinctValues(args[0], args[1]));

        // Numeric functions
        register(FN_URI, "number", 0, args -> BuiltInFunctions.number(null));
        register(FN_URI, "number", 1, args -> BuiltInFunctions.number(args[0]));
        register(FN_URI, "abs", 1, args -> BuiltInFunctions.abs(args[0]));
        register(FN_URI, "round", 1, args -> BuiltInFunctions.round(args[0]));
        register(FN_URI, "round", 2, args -> BuiltInFunctions.round(args[0], args[1]));
        register(FN_URI, "round-half-to-even", 1, args -> BuiltInFunctions.roundHalfToEven(args[0], null));
        register(FN_URI, "round-half-to-even", 2, args -> BuiltInFunctions.roundHalfToEven(args[0], args[1]));
        register(FN_URI, "floor", 1, args -> BuiltInFunctions.floor(args[0]));
        register(FN_URI, "ceiling", 1, args -> BuiltInFunctions.ceiling(args[0]));
        register(FN_URI, "avg", 1, args -> BuiltInFunctions.avg(args[0]));
        register(FN_URI, "sum", 1, args -> BuiltInFunctions.sum(args[0]));
        register(FN_URI, "sum", 2, args -> BuiltInFunctions.sum(args[0], args[1]));
        register(FN_URI, "min", 1, args -> BuiltInFunctions.min(args[0]));
        register(FN_URI, "min", 2, args -> BuiltInFunctions.min(args[0], args[1]));
        register(FN_URI, "max", 1, args -> BuiltInFunctions.max(args[0]));
        register(FN_URI, "max", 2, args -> BuiltInFunctions.max(args[0], args[1]));
        register(FN_URI, "sort", 1, args -> BuiltInFunctions.sort(args[0]));
        register(FN_URI, "sort", 2, args -> BuiltInFunctions.sort(args[0], args[1]));
        register(FN_URI, "sort", 3, args -> BuiltInFunctions.sort(args[0], args[1], args[2]));

        // Formatting functions
        register(FN_URI, "format-number", 2, args -> BuiltInFunctions.formatNumber(args[0], args[1], null));
        register(FN_URI, "format-number", 3, args -> BuiltInFunctions.formatNumber(args[0], args[1], args[2]));

        // Higher-Order functions
        register(FN_URI, "for-each", 2, args -> BuiltInFunctions.forEach(args[0], args[1]));
        register(FN_URI, "filter", 2, args -> BuiltInFunctions.filter(args[0], args[1]));
        register(FN_URI, "fold-left", 3, args -> BuiltInFunctions.foldLeft(args[0], args[1], args[2]));
        register(FN_URI, "fold-right", 3, args -> BuiltInFunctions.foldRight(args[0], args[1], args[2]));
        register(FN_URI, "for-each-pair", 3, args -> BuiltInFunctions.forEachPair(args[0], args[1], args[2]));
        register(FN_URI, "function-name", 1, args -> BuiltInFunctions.functionName(args[0]));
        register(FN_URI, "function-arity", 1, args -> BuiltInFunctions.functionArity(args[0]));
        register(FN_URI, "apply", 2, args -> BuiltInFunctions.apply(args[0], args[1]));
        register(FN_URI, "format-integer", 2, args -> IntegerFormatter.formatInteger(args[0], args[1], null));
        register(FN_URI, "format-integer", 3, args -> IntegerFormatter.formatInteger(args[0], args[1], args[2]));
        register(FN_URI, "deep-equal", 2, args -> BuiltInFunctions.deepEqual(args[0], args[1]));
        register(FN_URI, "deep-equal", 3, args -> BuiltInFunctions.deepEqual(args[0], args[1], args[2]));

        // Node / Tree Navigation and Copying
        register(FN_URI, "copy-of", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "copy-of", 1, args -> BuiltInFunctions.copyOf(args[0]));
        register(FN_URI, "snapshot", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "snapshot", 1, args -> BuiltInFunctions.snapshot(args[0]));
        register(FN_URI, "outermost", 1, args -> BuiltInFunctions.outermost(args[0]));
        register(FN_URI, "innermost", 1, args -> BuiltInFunctions.innermost(args[0]));
        register(FN_URI, "has-children", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "has-children", 1, args -> BuiltInFunctions.hasChildren(args[0]));
        register(FN_URI, "path", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "path", 1, args -> BuiltInFunctions.path(args[0]));
        register(FN_URI, "root", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "root", 1, args -> BuiltInFunctions.root(args[0]));
        register(FN_URI, "base-uri", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "base-uri", 1, args -> BuiltInFunctions.baseUri(args[0]));
        register(FN_URI, "static-base-uri", 0, args -> {
            Controller c = Controller.current();
            String base = c != null ? c.baseUri() : null;
            return (base != null && !base.isEmpty()) ? AnyUriValue.of(base) : Sequence.empty();
        });
        register(FN_URI, "resolve-uri", 1, args -> {
            Controller c = Controller.current();
            String base = c != null ? c.baseUri() : null;
            if (base == null) throw new DynamicError("FONS0005", "Base URI is absent in static context");
            return BuiltInFunctions.resolveUri(args[0], StringValue.of(base));
        });
        register(FN_URI, "resolve-uri", 2, args -> BuiltInFunctions.resolveUri(args[0], args[1]));
        register(FN_URI, "encode-for-uri", 1, args -> BuiltInFunctions.encodeForUri(args[0]));
        register(FN_URI, "iri-to-uri", 1, args -> BuiltInFunctions.iriToUri(args[0]));
        register(FN_URI, "escape-html-uri", 1, args -> BuiltInFunctions.escapeHtmlUri(args[0]));
        register(FN_URI, "current-output-uri", 0, args -> BuiltInFunctions.currentOutputUri());
        register(FN_URI, "current-group", 0, args -> BuiltInFunctions.currentGroup());
        register(FN_URI, "current-grouping-key", 0, args -> BuiltInFunctions.currentGroupingKey());
        register(FN_URI, "current-merge-group", 0, args -> BuiltInFunctions.currentMergeGroup());
        register(FN_URI, "current-merge-group", 1, args -> BuiltInFunctions.currentMergeGroup(args[0]));
        register(FN_URI, "current-merge-key", 0, args -> BuiltInFunctions.currentMergeKey());
        register(FN_URI, "node-name", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "node-name", 1, args -> BuiltInFunctions.nodeName(args[0]));
        register(FN_URI, "name", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "name", 1, args -> BuiltInFunctions.name(args[0]));
        register(FN_URI, "local-name", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "local-name", 1, args -> BuiltInFunctions.localName(args[0]));
        register(FN_URI, "namespace-uri", 0, args -> { throw new DynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "namespace-uri", 1, args -> BuiltInFunctions.namespaceUri(args[0]));
        register(FN_URI, "in-scope-prefixes", 1, args -> BuiltInFunctions.inScopePrefixes(args[0]));
        register(FN_URI, "namespace-uri-for-prefix", 2, args -> BuiltInFunctions.namespaceUriForPrefix(args[0], args[1]));

        // String / Token / Collation
        register(FN_URI, "contains-token", 2, args -> BuiltInFunctions.containsToken(args[0], args[1], null));
        register(FN_URI, "contains-token", 3, args -> BuiltInFunctions.containsToken(args[0], args[1], args[2]));
        register(FN_URI, "collation-key", 1, args -> BuiltInFunctions.collationKey(args[0], null));
        register(FN_URI, "collation-key", 2, args -> BuiltInFunctions.collationKey(args[0], args[1]));
        register(FN_URI, "default-collation", 0, args -> BuiltInFunctions.defaultCollation());
        register(FN_URI, "default-language", 0, args -> ContextFunctionRuntimeHelper.fnDefaultLanguage(Controller.current()));

        // Random / Environment / Modules
        register(FN_URI, "random-number-generator", 0, args -> UriCollectionAndMiscFunctions.randomNumberGenerator());
        register(FN_URI, "random-number-generator", 1, args -> UriCollectionAndMiscFunctions.randomNumberGenerator(args[0]));
        register(FN_URI, "environment-variable", 1, args -> UriCollectionAndMiscFunctions.environmentVariable(args[0]));
        register(FN_URI, "available-environment-variables", 0, args -> UriCollectionAndMiscFunctions.availableEnvironmentVariables());
        register(FN_URI, "load-xquery-module", 1, args -> { throw new DynamicError("FOQM0006", "No XQuery processor is available"); });
        register(FN_URI, "load-xquery-module", 2, args -> { throw new DynamicError("FOQM0006", "No XQuery processor is available"); });
        register(FN_URI, "collection", 0, args -> BuiltInFunctions.collection());
        register(FN_URI, "collection", 1, args -> BuiltInFunctions.collection(args[0]));
        register(FN_URI, "uri-collection", 0, args -> BuiltInFunctions.uriCollection());
        register(FN_URI, "uri-collection", 1, args -> BuiltInFunctions.uriCollection(args[0]));
        register(FN_URI, "transform", 1, args -> BuiltInFunctions.transform(args[0]));

        // Introspection / Static context functions
        // Sequence cardinality functions
        register(FN_URI, "zero-or-one", 1, args -> BuiltInFunctions.zeroOrOne(args[0]));
        register(FN_URI, "one-or-more", 1, args -> BuiltInFunctions.oneOrMore(args[0]));
        register(FN_URI, "exactly-one", 1, args -> BuiltInFunctions.exactlyOne(args[0]));
        register(FN_URI, "unordered", 1, args -> BuiltInFunctions.unordered(args[0]));

        // String normalization
        register(FN_URI, "codepoint-equal", 2, args -> BuiltInFunctions.codepointEqual(args[0], args[1]));
        register(FN_URI, "normalize-unicode", 1, args -> BuiltInFunctions.normalizeUnicode(args[0], null));
        register(FN_URI, "normalize-unicode", 2, args -> BuiltInFunctions.normalizeUnicode(args[0], args[1]));

        // Accessor / Node functions
        register(FN_URI, "document-uri", 0, args -> {
            throw new DynamicError("XPDY0002", "Context item is absent for fn:document-uri#0");
        });
        register(FN_URI, "document-uri", 1, args -> BuiltInFunctions.documentUri(args[0]));
        register(FN_URI, "nilled", 0, args -> {
            throw new DynamicError("XPDY0002", "Context item is absent for fn:nilled#0");
        });
        register(FN_URI, "nilled", 1, args -> BuiltInFunctions.nilled(args[0]));

        // Introspection / Static context functions
        register("", "current", 0, args -> {
            throw new DynamicError("XTDE1360", "Context item is absent for current()");
        });
        register(FN_URI, "current", 0, args -> {
            throw new DynamicError("XTDE1360", "Context item is absent for fn:current()");
        });
        register(FN_URI, "available-system-properties", 0, args -> BuiltInFunctions.availableSystemProperties());
        register(FN_URI, "unparsed-entity-uri", 1, args -> {
            throw new DynamicError("XTDE1370", "Context item is absent for fn:unparsed-entity-uri#1");
        });
        register(FN_URI, "unparsed-entity-uri", 2, args -> BuiltInFunctions.unparsedEntityUri(args[0], args[1]));
        register(FN_URI, "unparsed-entity-public-id", 1, args -> {
            throw new DynamicError("XTDE1380", "Context item is absent for fn:unparsed-entity-public-id#1");
        });
        register(FN_URI, "unparsed-entity-public-id", 2, args -> BuiltInFunctions.unparsedEntityPublicId(args[0], args[1]));
        register(FN_URI, "system-property", 1, args -> BuiltInFunctions.systemProperty(args[0]));
        register(FN_URI, "function-available", 1, args -> BuiltInFunctions.functionAvailable(args[0]));
        register(FN_URI, "function-available", 2, args -> BuiltInFunctions.functionAvailable(args[0], args[1]));
        register(FN_URI, "element-available", 1, args -> BuiltInFunctions.elementAvailable(args[0]));
        register(FN_URI, "type-available", 1, args -> BuiltInFunctions.typeAvailable(args[0]));
        register(FN_URI, "regex-group", 1, args -> BuiltInFunctions.regexGroup(args[0]));
        register(EXSL_COMMON_URI, "node-set", 1, args -> args[0] != null ? args[0] : Sequence.empty());

        // Math functions
        register(MATH_URI, "pi", 0, args -> DoubleValue.of(Math.PI));
        register(MATH_URI, "exp", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.exp(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "exp10", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.pow(10, BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "log", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.log(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "log10", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.log10(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "pow", 2, args -> MathFunctions.pow(args[0], args[1]));
        register(MATH_URI, "sqrt", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.sqrt(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "sin", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.sin(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "cos", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.cos(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "tan", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.tan(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "asin", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.asin(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "acos", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.acos(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "atan", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return DoubleValue.of(Math.atan(BuiltInFunctions.toDouble(args[0])));
        });
        register(MATH_URI, "atan2", 2, args -> {
            double y = BuiltInFunctions.toDouble(args[0]);
            double x = BuiltInFunctions.toDouble(args[1]);
            return DoubleValue.of(Math.atan2(y, x));
        });

        // JSON functions
        register(FN_URI, "parse-json", 1, args -> BuiltInFunctions.parseJson(args[0]));
        register(FN_URI, "parse-json", 2, args -> BuiltInFunctions.parseJson(args[0], args[1]));
        register(FN_URI, "json-to-xml", 1, args -> BuiltInFunctions.jsonToXml(args[0]));
        register(FN_URI, "json-to-xml", 2, args -> BuiltInFunctions.jsonToXml(args[0], args[1]));
        register(FN_URI, "xml-to-json", 1, args -> BuiltInFunctions.xmlToJson(args[0]));
        register(FN_URI, "xml-to-json", 2, args -> BuiltInFunctions.xmlToJson(args[0], args[1]));

        // Data functions
        register(FN_URI, "data", 1, args -> XdmCoercion.atomize(args[0]));
        register(FN_URI, "data", 0, args -> Sequence.empty());

        // QName inspection functions
        register(FN_URI, "local-name-from-QName", 1, args -> BuiltInFunctions.localNameFromQName(args[0]));
        register(FN_URI, "namespace-uri-from-QName", 1, args -> BuiltInFunctions.namespaceUriFromQName(args[0]));
        register(FN_URI, "prefix-from-QName", 1, args -> BuiltInFunctions.prefixFromQName(args[0]));
        register(FN_URI, "resolve-QName", 2, args -> BuiltInFunctions.resolveQName(args[0], args[1]));

        // Date/Time functions
        register(FN_URI, "implicit-timezone", 0, args -> BuiltInFunctions.implicitTimezone());
        register(FN_URI, "year-from-dateTime", 1, args -> BuiltInFunctions.yearFromDateTime(args[0]));
        register(FN_URI, "month-from-dateTime", 1, args -> BuiltInFunctions.monthFromDateTime(args[0]));
        register(FN_URI, "day-from-dateTime", 1, args -> BuiltInFunctions.dayFromDateTime(args[0]));
        register(FN_URI, "hours-from-dateTime", 1, args -> BuiltInFunctions.hoursFromDateTime(args[0]));
        register(FN_URI, "minutes-from-dateTime", 1, args -> BuiltInFunctions.minutesFromDateTime(args[0]));
        register(FN_URI, "seconds-from-dateTime", 1, args -> BuiltInFunctions.secondsFromDateTime(args[0]));
        register(FN_URI, "timezone-from-dateTime", 1, args -> BuiltInFunctions.timezoneFromDateTime(args[0]));

        register(FN_URI, "year-from-date", 1, args -> BuiltInFunctions.yearFromDate(args[0]));
        register(FN_URI, "month-from-date", 1, args -> BuiltInFunctions.monthFromDate(args[0]));
        register(FN_URI, "day-from-date", 1, args -> BuiltInFunctions.dayFromDate(args[0]));
        register(FN_URI, "timezone-from-date", 1, args -> BuiltInFunctions.timezoneFromDate(args[0]));

        register(FN_URI, "hours-from-time", 1, args -> BuiltInFunctions.hoursFromTime(args[0]));
        register(FN_URI, "minutes-from-time", 1, args -> BuiltInFunctions.minutesFromTime(args[0]));
        register(FN_URI, "seconds-from-time", 1, args -> BuiltInFunctions.secondsFromTime(args[0]));
        register(FN_URI, "timezone-from-time", 1, args -> BuiltInFunctions.timezoneFromTime(args[0]));

        register(FN_URI, "years-from-duration", 1, args -> BuiltInFunctions.yearsFromDuration(args[0]));
        register(FN_URI, "months-from-duration", 1, args -> BuiltInFunctions.monthsFromDuration(args[0]));
        register(FN_URI, "days-from-duration", 1, args -> BuiltInFunctions.daysFromDuration(args[0]));
        register(FN_URI, "hours-from-duration", 1, args -> BuiltInFunctions.hoursFromDuration(args[0]));
        register(FN_URI, "minutes-from-duration", 1, args -> BuiltInFunctions.minutesFromDuration(args[0]));
        register(FN_URI, "seconds-from-duration", 1, args -> BuiltInFunctions.secondsFromDuration(args[0]));

        register(FN_URI, "parse-xml", 1, args -> BuiltInFunctions.parseXml(args[0]));
        register(FN_URI, "parse-xml-fragment", 1, args -> ParseXmlFragmentFunction.parseXmlFragment(args[0]));
        register(FN_URI, "trace", 1, args -> BuiltInFunctions.trace(args[0], Sequence.empty()));
        register(FN_URI, "trace", 2, args -> BuiltInFunctions.trace(args[0], args[1]));
        register(FN_URI, "dateTime", 2, args -> BuiltInFunctions.dateTime(args[0], args[1]));
        register(FN_URI, "parse-ietf-date", 1, args -> IetfDateParser.parseIetfDate(args[0]));
        register(FN_URI, "current-dateTime", 0, args -> BuiltInFunctions.currentDateTime());
        register(FN_URI, "current-date", 0, args -> BuiltInFunctions.currentDate());
        register(FN_URI, "current-time", 0, args -> BuiltInFunctions.currentTime());
        register(FN_URI, "adjust-dateTime-to-timezone", 1, args -> BuiltInFunctions.adjustDateTimeToTimezone(args[0], BuiltInFunctions.implicitTimezone()));
        register(FN_URI, "adjust-dateTime-to-timezone", 2, args -> BuiltInFunctions.adjustDateTimeToTimezone(args[0], args[1]));
        register(FN_URI, "adjust-date-to-timezone", 1, args -> BuiltInFunctions.adjustDateToTimezone(args[0], BuiltInFunctions.implicitTimezone()));
        register(FN_URI, "adjust-date-to-timezone", 2, args -> BuiltInFunctions.adjustDateToTimezone(args[0], args[1]));
        register(FN_URI, "adjust-time-to-timezone", 1, args -> BuiltInFunctions.adjustTimeToTimezone(args[0], BuiltInFunctions.implicitTimezone()));
        register(FN_URI, "adjust-time-to-timezone", 2, args -> BuiltInFunctions.adjustTimeToTimezone(args[0], args[1]));
        register(FN_URI, "format-date", 2, args -> BuiltInFunctions.formatDate(args[0], args[1], null, null, null));
        register(FN_URI, "format-date", 3, args -> BuiltInFunctions.formatDate(args[0], args[1], args[2], null, null));
        register(FN_URI, "format-date", 4, args -> BuiltInFunctions.formatDate(args[0], args[1], args[2], args[3], null));
        register(FN_URI, "format-date", 5, args -> BuiltInFunctions.formatDate(args[0], args[1], args[2], args[3], args[4]));

        register(FN_URI, "format-dateTime", 2, args -> BuiltInFunctions.formatDateTime(args[0], args[1], null, null, null));
        register(FN_URI, "format-dateTime", 3, args -> BuiltInFunctions.formatDateTime(args[0], args[1], args[2], null, null));
        register(FN_URI, "format-dateTime", 4, args -> BuiltInFunctions.formatDateTime(args[0], args[1], args[2], args[3], null));
        register(FN_URI, "format-dateTime", 5, args -> BuiltInFunctions.formatDateTime(args[0], args[1], args[2], args[3], args[4]));

        register(FN_URI, "format-time", 2, args -> BuiltInFunctions.formatTime(args[0], args[1], null, null, null));
        register(FN_URI, "format-time", 3, args -> BuiltInFunctions.formatTime(args[0], args[1], args[2], null, null));
        register(FN_URI, "format-time", 4, args -> BuiltInFunctions.formatTime(args[0], args[1], args[2], args[3], null));
        register(FN_URI, "format-time", 5, args -> BuiltInFunctions.formatTime(args[0], args[1], args[2], args[3], args[4]));

        register(FN_URI, "error", 0, args -> {
            StructuredQName code = StructuredQName.of("err", StructuredQName.ERR_NAMESPACE, "FOER0000");
            throw new DynamicError(code, SourceLocation.UNKNOWN, "Evaluation of fn:error()");
        });
        register(FN_URI, "error", 1, args -> {
            StructuredQName code = extractErrorCode(args[0]);
            throw new DynamicError(code, SourceLocation.UNKNOWN, "Evaluation of fn:error()");
        });
        register(FN_URI, "error", 2, args -> {
            StructuredQName code = extractErrorCode(args[0]);
            String desc = (args[1] != null && !args[1].isEmpty()) ? args[1].head().stringValue() : "";
            throw new DynamicError(code, SourceLocation.UNKNOWN, desc);
        });
        register(FN_URI, "error", 3, args -> {
            StructuredQName code = extractErrorCode(args[0]);
            String desc = (args[1] != null && !args[1].isEmpty()) ? args[1].head().stringValue() : "";
            Sequence errObj = (args[2] != null) ? args[2] : EmptySequence.INSTANCE;
            throw new DynamicError(code, SourceLocation.UNKNOWN, desc, errObj, null);
        });
    }

    private static Sequence constructQName(Sequence uriArg, Sequence qnameArg) {
        Sequence uriAtom = uriArg != null ? XdmCoercion.atomize(uriArg) : Sequence.empty();
        String uri = "";
        if (!uriAtom.isEmpty()) {
            if (uriAtom.size() != 1) {
                throw new TypeError("XPTY0004", "First argument to fn:QName must be zero or one xs:string");
            }
            Item uHead = uriAtom.head();
            if (!(uHead instanceof StringValue || uHead instanceof UntypedAtomic || uHead instanceof AnyUriValue)) {
                throw new TypeError("XPTY0004", "First argument to fn:QName must be xs:string?, found: " + uHead);
            }
            uri = uHead.stringValue();
        }
        Sequence qAtom = qnameArg != null ? XdmCoercion.atomize(qnameArg) : Sequence.empty();
        if (qAtom.size() != 1) {
            throw new TypeError("XPTY0004", "Second argument to fn:QName must be a single xs:string");
        }
        Item qHead = qAtom.head();
        if (!(qHead instanceof StringValue || qHead instanceof UntypedAtomic || qHead instanceof AnyUriValue)) {
            throw new TypeError("XPTY0004", "Second argument to fn:QName must be xs:string, found: " + qHead);
        }
        String qname = qHead.stringValue();
        int colon = qname.indexOf(':');
        String prefix = "";
        String local = qname;
        if (colon >= 0) {
            prefix = qname.substring(0, colon);
            local = qname.substring(colon + 1);
            if (!TypeValidator.isValidNCName(prefix) || !TypeValidator.isValidNCName(local)) {
                throw new DynamicError("FOCA0002", "Invalid lexical QName: '" + qname + "'");
            }
            if (uri.isEmpty()) {
                throw new DynamicError("FOCA0002", "Prefixed QName requires non-empty namespace URI: '" + qname + "'");
            }
        } else if (!TypeValidator.isValidNCName(local)) {
            throw new DynamicError("FOCA0002", "Invalid lexical QName: '" + qname + "'");
        }
        return QNameValue.of(prefix, uri, local);
    }

    private static StructuredQName extractErrorCode(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return StructuredQName.of("err", StructuredQName.ERR_NAMESPACE, "FOER0000");
        }
        Item head = arg.head();
        if (head instanceof QNameValue qv) {
            return StructuredQName.fromQName(qv);
        }
        throw new TypeError("XPTY0004", "First argument to fn:error must be an xs:QName, found: " + head);
    }

    private record FunctionKey(String uri, String localName, int arity) {
        FunctionKey {
            uri = (uri == null || uri.isEmpty() || "fn".equals(uri)) ? FN_URI : uri;
        }
    }
}

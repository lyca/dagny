// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.ElementTest;
import de.lyca.dagny.runtime.type.FunctionTest;
import de.lyca.dagny.runtime.type.MapTest;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import de.lyca.dagny.runtime.type.TypedFunctionTest;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Standard W3C XPath/F&amp;O 3.1 and XSLT 3.0 parameter/return type signatures
 * for built-in functions, used for {@code FunctionItem} subtyping in {@code instance of} / {@code treat as}.
 */
public final class BuiltinFunctionSignatures {

    public record Signature(List<SequenceType> paramTypes, SequenceType returnType) {}

    private static final SequenceType MAP_STAR = new SequenceType(MapTest.ANY, Occurrence.ZERO_OR_MORE);
    private static final SequenceType ARRAY_STAR = new SequenceType(de.lyca.dagny.runtime.type.ArrayTest.ANY, Occurrence.ZERO_OR_MORE);
    private static final SequenceType FN_OPTIONAL = new SequenceType(FunctionTest.ANY, Occurrence.ZERO_OR_ONE);
    private static final SequenceType ITEM_PRED = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ITEM), SequenceType.BOOLEAN), Occurrence.EXACTLY_ONE);
    private static final SequenceType ITEM_MAPPER = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ITEM), SequenceType.ANY), Occurrence.EXACTLY_ONE);
    private static final SequenceType PAIR_MAPPER = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ITEM, SequenceType.ITEM), SequenceType.ANY), Occurrence.EXACTLY_ONE);
    private static final SequenceType FOLD_FN = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ANY, SequenceType.ITEM), SequenceType.ANY), Occurrence.EXACTLY_ONE);
    private static final SequenceType SORT_KEY_FN = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ITEM), SequenceType.ANY_ATOMIC_TYPE_STAR), Occurrence.EXACTLY_ONE);
    private static final SequenceType ARRAY_PRED = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ANY), SequenceType.BOOLEAN), Occurrence.EXACTLY_ONE);
    private static final SequenceType ARRAY_MAPPER = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ANY), SequenceType.ANY), Occurrence.EXACTLY_ONE);
    private static final SequenceType ARRAY_SORT_KEY = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ANY), SequenceType.ANY_ATOMIC_TYPE_STAR), Occurrence.EXACTLY_ONE);
    private static final SequenceType MAP_FOR_EACH_FN = new SequenceType(
            new TypedFunctionTest(List.of(SequenceType.ANY_ATOMIC_TYPE, SequenceType.ANY), SequenceType.ANY), Occurrence.EXACTLY_ONE);
    private static final SequenceType ELEMENT = new SequenceType(ElementTest.ANY, Occurrence.EXACTLY_ONE);
    private static final SequenceType ELEMENT_OPT = new SequenceType(ElementTest.ANY, Occurrence.ZERO_OR_ONE);
    private static final SequenceType DOCUMENT_OPT = new SequenceType(de.lyca.dagny.runtime.type.DocumentTest.ANY, Occurrence.ZERO_OR_ONE);
    private static final SequenceType ANY_URI_STAR = new SequenceType(AtomicItemType.ANY_URI, Occurrence.ZERO_OR_MORE);

    private record Key(String uri, String local, int arity) {}

    private static final Map<Key, Signature> SIGNATURES = buildSignatures();

    private BuiltinFunctionSignatures() {}

    public static Signature lookup(String uri, String localName, int arity) {
        if (localName == null || arity < 0) return null;
        String normUri = FunctionRegistry.normalizeUri(uri);
        if (FunctionRegistry.XS_URI.equals(normUri) && arity == 1) {
            return lookupXsConstructor(localName);
        }
        if (FunctionRegistry.FN_URI.equals(normUri) && "concat".equals(localName) && arity >= 2) {
            return new Signature(Collections.nCopies(arity, SequenceType.ANY_ATOMIC_TYPE_OPTIONAL), SequenceType.STRING);
        }
        return SIGNATURES.get(new Key(normUri, localName, arity));
    }

    private static Signature lookupXsConstructor(String localName) {
        SequenceType ret = switch (localName) {
            case "NMTOKENS" -> new SequenceType(AtomicItemType.NMTOKEN, Occurrence.ZERO_OR_MORE);
            case "IDREFS" -> new SequenceType(AtomicItemType.IDREF, Occurrence.ZERO_OR_MORE);
            case "ENTITIES" -> new SequenceType(AtomicItemType.ENTITY, Occurrence.ZERO_OR_MORE);
            default -> {
                AtomicItemType itemType = AtomicItemType.fromSchemaTypeName(localName);
                yield itemType != null ? new SequenceType(itemType, Occurrence.ZERO_OR_ONE) : SequenceType.ANY_ATOMIC_TYPE_OPTIONAL;
            }
        };
        return new Signature(List.of(SequenceType.ANY_ATOMIC_TYPE_OPTIONAL), ret);
    }

    private static void put(Map<Key, Signature> m, String uri, String local, SequenceType ret, SequenceType... params) {
        m.put(new Key(uri, local, params.length), new Signature(List.of(params), ret));
    }

    private static Map<Key, Signature> buildSignatures() {
        Map<Key, Signature> m = new HashMap<>();
        String fn = FunctionRegistry.FN_URI;
        String math = FunctionRegistry.MATH_URI;
        String map = FunctionRegistry.MAP_URI;
        String arr = FunctionRegistry.ARRAY_URI;

        // Node / Context functions
        put(m, fn, "node-name", SequenceType.QNAME_OPTIONAL);
        put(m, fn, "node-name", SequenceType.QNAME_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "nilled", SequenceType.BOOLEAN_OPTIONAL);
        put(m, fn, "nilled", SequenceType.BOOLEAN_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "string", SequenceType.STRING);
        put(m, fn, "string", SequenceType.STRING, SequenceType.ITEM_OPTIONAL);
        put(m, fn, "data", SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "data", SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY);
        put(m, fn, "base-uri", SequenceType.ANY_URI_OPTIONAL);
        put(m, fn, "base-uri", SequenceType.ANY_URI_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "document-uri", SequenceType.ANY_URI_OPTIONAL);
        put(m, fn, "document-uri", SequenceType.ANY_URI_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "static-base-uri", SequenceType.ANY_URI_OPTIONAL);
        put(m, fn, "name", SequenceType.STRING);
        put(m, fn, "name", SequenceType.STRING, SequenceType.NODE_OPTIONAL);
        put(m, fn, "local-name", SequenceType.STRING);
        put(m, fn, "local-name", SequenceType.STRING, SequenceType.NODE_OPTIONAL);
        put(m, fn, "namespace-uri", SequenceType.ANY_URI);
        put(m, fn, "namespace-uri", SequenceType.ANY_URI, SequenceType.NODE_OPTIONAL);
        put(m, fn, "root", SequenceType.NODE_OPTIONAL);
        put(m, fn, "root", SequenceType.NODE_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "path", SequenceType.STRING_OPTIONAL);
        put(m, fn, "path", SequenceType.STRING_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "has-children", SequenceType.BOOLEAN);
        put(m, fn, "has-children", SequenceType.BOOLEAN, SequenceType.NODE_OPTIONAL);
        put(m, fn, "generate-id", SequenceType.STRING);
        put(m, fn, "generate-id", SequenceType.STRING, SequenceType.NODE_OPTIONAL);
        put(m, fn, "position", SequenceType.INTEGER);
        put(m, fn, "last", SequenceType.INTEGER);
        put(m, fn, "number", SequenceType.DOUBLE);
        put(m, fn, "number", SequenceType.DOUBLE, SequenceType.ANY_ATOMIC_TYPE_OPTIONAL);
        put(m, fn, "lang", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL);
        put(m, fn, "lang", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.NODE);
        put(m, fn, "id", SequenceType.ELEMENT_STAR, SequenceType.STRING_STAR);
        put(m, fn, "id", SequenceType.ELEMENT_STAR, SequenceType.STRING_STAR, SequenceType.NODE);
        put(m, fn, "element-with-id", SequenceType.ELEMENT_STAR, SequenceType.STRING_STAR);
        put(m, fn, "element-with-id", SequenceType.ELEMENT_STAR, SequenceType.STRING_STAR, SequenceType.NODE);
        put(m, fn, "idref", SequenceType.NODE_STAR, SequenceType.STRING_STAR);
        put(m, fn, "idref", SequenceType.NODE_STAR, SequenceType.STRING_STAR, SequenceType.NODE);
        put(m, fn, "outermost", SequenceType.NODE_STAR, SequenceType.NODE_STAR);
        put(m, fn, "innermost", SequenceType.NODE_STAR, SequenceType.NODE_STAR);
        put(m, fn, "in-scope-prefixes", SequenceType.STRING_STAR, ELEMENT);
        put(m, fn, "namespace-uri-for-prefix", SequenceType.ANY_URI_OPTIONAL, SequenceType.STRING_OPTIONAL, ELEMENT);

        // Numeric & Boolean
        put(m, fn, "abs", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL);
        put(m, fn, "ceiling", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL);
        put(m, fn, "floor", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL);
        put(m, fn, "round", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL);
        put(m, fn, "round", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL, SequenceType.INTEGER);
        put(m, fn, "round-half-to-even", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL);
        put(m, fn, "round-half-to-even", SequenceType.NUMERIC_OPTIONAL, SequenceType.NUMERIC_OPTIONAL, SequenceType.INTEGER);
        put(m, fn, "true", SequenceType.BOOLEAN);
        put(m, fn, "false", SequenceType.BOOLEAN);
        put(m, fn, "boolean", SequenceType.BOOLEAN, SequenceType.ANY);
        put(m, fn, "not", SequenceType.BOOLEAN, SequenceType.ANY);

        // String functions
        put(m, fn, "codepoints-to-string", SequenceType.STRING, SequenceType.INTEGER_STAR);
        put(m, fn, "string-to-codepoints", SequenceType.INTEGER_STAR, SequenceType.STRING_OPTIONAL);
        put(m, fn, "compare", SequenceType.INTEGER_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "compare", SequenceType.INTEGER_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "codepoint-equal", SequenceType.BOOLEAN_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "string-join", SequenceType.STRING, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "string-join", SequenceType.STRING, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.STRING);
        put(m, fn, "substring", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.DOUBLE);
        put(m, fn, "substring", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.DOUBLE, SequenceType.DOUBLE);
        put(m, fn, "string-length", SequenceType.INTEGER);
        put(m, fn, "string-length", SequenceType.INTEGER, SequenceType.STRING_OPTIONAL);
        put(m, fn, "normalize-space", SequenceType.STRING);
        put(m, fn, "normalize-space", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "normalize-unicode", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "normalize-unicode", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "upper-case", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "lower-case", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "translate", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "contains", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "contains", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "starts-with", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "starts-with", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "ends-with", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "ends-with", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "substring-before", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "substring-before", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "substring-after", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "substring-after", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "matches", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "matches", SequenceType.BOOLEAN, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "replace", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "replace", SequenceType.STRING, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "tokenize", SequenceType.STRING_STAR, SequenceType.STRING_OPTIONAL);
        put(m, fn, "tokenize", SequenceType.STRING_STAR, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "tokenize", SequenceType.STRING_STAR, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "analyze-string", ELEMENT, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "analyze-string", ELEMENT, SequenceType.STRING_OPTIONAL, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "contains-token", SequenceType.BOOLEAN, SequenceType.STRING_STAR, SequenceType.STRING);
        put(m, fn, "contains-token", SequenceType.BOOLEAN, SequenceType.STRING_STAR, SequenceType.STRING, SequenceType.STRING);
        put(m, fn, "encode-for-uri", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "iri-to-uri", SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "escape-html-uri", SequenceType.STRING, SequenceType.STRING_OPTIONAL);

        // Sequence, HOF, QName, URI, Date/Time, JSON/XML
        put(m, fn, "empty", SequenceType.BOOLEAN, SequenceType.ANY);
        put(m, fn, "exists", SequenceType.BOOLEAN, SequenceType.ANY);
        put(m, fn, "head", SequenceType.ITEM_OPTIONAL, SequenceType.ANY);
        put(m, fn, "tail", SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "insert-before", SequenceType.ANY, SequenceType.ANY, SequenceType.INTEGER, SequenceType.ANY);
        put(m, fn, "remove", SequenceType.ANY, SequenceType.ANY, SequenceType.INTEGER);
        put(m, fn, "reverse", SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "subsequence", SequenceType.ANY, SequenceType.ANY, SequenceType.DOUBLE);
        put(m, fn, "subsequence", SequenceType.ANY, SequenceType.ANY, SequenceType.DOUBLE, SequenceType.DOUBLE);
        put(m, fn, "unordered", SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "distinct-values", SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "distinct-values", SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.STRING);
        put(m, fn, "index-of", SequenceType.INTEGER_STAR, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY_ATOMIC_TYPE);
        put(m, fn, "index-of", SequenceType.INTEGER_STAR, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY_ATOMIC_TYPE, SequenceType.STRING);
        put(m, fn, "deep-equal", SequenceType.BOOLEAN, SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "deep-equal", SequenceType.BOOLEAN, SequenceType.ANY, SequenceType.ANY, SequenceType.STRING);
        put(m, fn, "zero-or-one", SequenceType.ITEM_OPTIONAL, SequenceType.ANY);
        put(m, fn, "one-or-more", SequenceType.ITEM_PLUS, SequenceType.ANY);
        put(m, fn, "exactly-one", SequenceType.ITEM, SequenceType.ANY);
        put(m, fn, "count", SequenceType.INTEGER, SequenceType.ANY);
        put(m, fn, "avg", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "max", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "max", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.STRING);
        put(m, fn, "min", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "min", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.STRING);
        put(m, fn, "sum", SequenceType.ANY_ATOMIC_TYPE, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, fn, "sum", SequenceType.ANY_ATOMIC_TYPE_OPTIONAL, SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.ANY_ATOMIC_TYPE_OPTIONAL);
        put(m, fn, "for-each", SequenceType.ANY, SequenceType.ANY, ITEM_MAPPER);
        put(m, fn, "filter", SequenceType.ANY, SequenceType.ANY, ITEM_PRED);
        put(m, fn, "fold-left", SequenceType.ANY, SequenceType.ANY, SequenceType.ANY, FOLD_FN);
        put(m, fn, "fold-right", SequenceType.ANY, SequenceType.ANY, SequenceType.ANY, FOLD_FN);
        put(m, fn, "for-each-pair", SequenceType.ANY, SequenceType.ANY, SequenceType.ANY, PAIR_MAPPER);
        put(m, fn, "sort", SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "sort", SequenceType.ANY, SequenceType.ANY, SequenceType.STRING_OPTIONAL);
        put(m, fn, "sort", SequenceType.ANY, SequenceType.ANY, SequenceType.STRING_OPTIONAL, SORT_KEY_FN);
        put(m, fn, "apply", SequenceType.ANY, SequenceType.FUNCTION, SequenceType.ARRAY);
        put(m, fn, "function-name", SequenceType.QNAME_OPTIONAL, SequenceType.FUNCTION);
        put(m, fn, "function-arity", SequenceType.INTEGER, SequenceType.FUNCTION);
        put(m, fn, "function-lookup", FN_OPTIONAL, SequenceType.QNAME, SequenceType.INTEGER);
        put(m, fn, "resolve-uri", SequenceType.ANY_URI_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "resolve-uri", SequenceType.ANY_URI_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "QName", SequenceType.QNAME, SequenceType.STRING_OPTIONAL, SequenceType.STRING);
        put(m, fn, "resolve-QName", SequenceType.QNAME_OPTIONAL, SequenceType.STRING_OPTIONAL, ELEMENT);
        put(m, fn, "prefix-from-QName", new SequenceType(AtomicItemType.NCNAME, Occurrence.ZERO_OR_ONE), SequenceType.QNAME_OPTIONAL);
        put(m, fn, "local-name-from-QName", new SequenceType(AtomicItemType.NCNAME, Occurrence.ZERO_OR_ONE), SequenceType.QNAME_OPTIONAL);
        put(m, fn, "namespace-uri-from-QName", SequenceType.ANY_URI_OPTIONAL, SequenceType.QNAME_OPTIONAL);
        put(m, fn, "parse-xml", DOCUMENT_OPT, SequenceType.STRING_OPTIONAL);
        put(m, fn, "parse-xml-fragment", DOCUMENT_OPT, SequenceType.STRING_OPTIONAL);
        put(m, fn, "parse-json", SequenceType.ITEM_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "parse-json", SequenceType.ITEM_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.MAP);
        put(m, fn, "json-doc", SequenceType.ITEM_OPTIONAL, SequenceType.STRING_OPTIONAL);
        put(m, fn, "json-doc", SequenceType.ITEM_OPTIONAL, SequenceType.STRING_OPTIONAL, SequenceType.MAP);
        put(m, fn, "json-to-xml", DOCUMENT_OPT, SequenceType.STRING_OPTIONAL);
        put(m, fn, "json-to-xml", DOCUMENT_OPT, SequenceType.STRING_OPTIONAL, SequenceType.MAP);
        put(m, fn, "xml-to-json", SequenceType.STRING_OPTIONAL, SequenceType.NODE_OPTIONAL);
        put(m, fn, "xml-to-json", SequenceType.STRING_OPTIONAL, SequenceType.NODE_OPTIONAL, SequenceType.MAP);
        put(m, fn, "collection", SequenceType.ANY);
        put(m, fn, "collection", SequenceType.ANY, SequenceType.STRING_OPTIONAL);
        put(m, fn, "uri-collection", ANY_URI_STAR);
        put(m, fn, "uri-collection", ANY_URI_STAR, SequenceType.STRING_OPTIONAL);
        put(m, fn, "trace", SequenceType.ANY, SequenceType.ANY);
        put(m, fn, "trace", SequenceType.ANY, SequenceType.ANY, SequenceType.STRING);
        put(m, fn, "format-integer", SequenceType.STRING, SequenceType.INTEGER_OPTIONAL, SequenceType.STRING);
        put(m, fn, "format-integer", SequenceType.STRING, SequenceType.INTEGER_OPTIONAL, SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "format-number", SequenceType.STRING, SequenceType.NUMERIC_OPTIONAL, SequenceType.STRING);
        put(m, fn, "format-number", SequenceType.STRING, SequenceType.NUMERIC_OPTIONAL, SequenceType.STRING, SequenceType.STRING_OPTIONAL);
        put(m, fn, "default-collation", SequenceType.STRING);
        put(m, fn, "default-language", new SequenceType(AtomicItemType.LANGUAGE, Occurrence.EXACTLY_ONE));
        put(m, fn, "implicit-timezone", SequenceType.DAY_TIME_DURATION);
        put(m, fn, "current-dateTime", SequenceType.DATE_TIME);
        put(m, fn, "current-date", SequenceType.DATE);
        put(m, fn, "current-time", SequenceType.TIME);
        put(m, fn, "transform", SequenceType.MAP, SequenceType.MAP);

        // Math functions
        put(m, math, "pi", SequenceType.DOUBLE);
        for (String name : List.of("exp", "exp10", "log", "log10", "sqrt", "sin", "cos", "tan", "asin", "acos", "atan")) {
            put(m, math, name, SequenceType.DOUBLE_OPTIONAL, SequenceType.DOUBLE_OPTIONAL);
        }
        put(m, math, "pow", SequenceType.DOUBLE_OPTIONAL, SequenceType.DOUBLE_OPTIONAL, SequenceType.NUMERIC);
        put(m, math, "atan2", SequenceType.DOUBLE, SequenceType.DOUBLE, SequenceType.DOUBLE);

        // Map functions
        put(m, map, "size", SequenceType.INTEGER, SequenceType.MAP);
        put(m, map, "keys", SequenceType.ANY_ATOMIC_TYPE_STAR, SequenceType.MAP);
        put(m, map, "contains", SequenceType.BOOLEAN, SequenceType.MAP, SequenceType.ANY_ATOMIC_TYPE);
        put(m, map, "get", SequenceType.ANY, SequenceType.MAP, SequenceType.ANY_ATOMIC_TYPE);
        put(m, map, "put", SequenceType.MAP, SequenceType.MAP, SequenceType.ANY_ATOMIC_TYPE, SequenceType.ANY);
        put(m, map, "entry", SequenceType.MAP, SequenceType.ANY_ATOMIC_TYPE, SequenceType.ANY);
        put(m, map, "remove", SequenceType.MAP, SequenceType.MAP, SequenceType.ANY_ATOMIC_TYPE_STAR);
        put(m, map, "merge", SequenceType.MAP, MAP_STAR);
        put(m, map, "merge", SequenceType.MAP, MAP_STAR, SequenceType.MAP);
        put(m, map, "find", SequenceType.ARRAY, SequenceType.ANY, SequenceType.ANY_ATOMIC_TYPE);
        put(m, map, "for-each", SequenceType.ANY, SequenceType.MAP, MAP_FOR_EACH_FN);

        // Array functions
        put(m, arr, "size", SequenceType.INTEGER, SequenceType.ARRAY);
        put(m, arr, "get", SequenceType.ANY, SequenceType.ARRAY, SequenceType.INTEGER);
        put(m, arr, "put", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.INTEGER, SequenceType.ANY);
        put(m, arr, "append", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.ANY);
        put(m, arr, "subarray", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.INTEGER);
        put(m, arr, "subarray", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.INTEGER, SequenceType.INTEGER);
        put(m, arr, "remove", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.INTEGER_STAR);
        put(m, arr, "insert-before", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.INTEGER, SequenceType.ANY);
        put(m, arr, "head", SequenceType.ANY, SequenceType.ARRAY);
        put(m, arr, "tail", SequenceType.ARRAY, SequenceType.ARRAY);
        put(m, arr, "reverse", SequenceType.ARRAY, SequenceType.ARRAY);
        put(m, arr, "join", SequenceType.ARRAY, ARRAY_STAR);
        put(m, arr, "flatten", SequenceType.ANY, SequenceType.ANY);
        put(m, arr, "filter", SequenceType.ARRAY, SequenceType.ARRAY, ARRAY_PRED);
        put(m, arr, "for-each", SequenceType.ARRAY, SequenceType.ARRAY, ARRAY_MAPPER);
        put(m, arr, "for-each-pair", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.ARRAY, PAIR_MAPPER);
        put(m, arr, "fold-left", SequenceType.ANY, SequenceType.ARRAY, SequenceType.ANY, FOLD_FN);
        put(m, arr, "fold-right", SequenceType.ANY, SequenceType.ARRAY, SequenceType.ANY, FOLD_FN);
        put(m, arr, "sort", SequenceType.ARRAY, SequenceType.ARRAY);
        put(m, arr, "sort", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.STRING_OPTIONAL);
        put(m, arr, "sort", SequenceType.ARRAY, SequenceType.ARRAY, SequenceType.STRING_OPTIONAL, ARRAY_SORT_KEY);
        return m;
    }
}

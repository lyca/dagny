package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.transform.Controller;

import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;

import de.lyca.dagny.runtime.type.AtomicItemType;
import de.lyca.dagny.runtime.type.Occurrence;
import de.lyca.dagny.runtime.type.SequenceType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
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

    private final Map<FunctionKey, XPathFunction> functions = new ConcurrentHashMap<>();
    private final Map<FunctionKey, SequenceType> returnTypes = new ConcurrentHashMap<>();

    public FunctionRegistry() {}

    public static FunctionRegistry standard() {
        FunctionRegistry registry = new FunctionRegistry();
        registry.registerStandardFunctions();
        return registry;
    }

    public void register(String uri, String localName, int arity, XPathFunction fn) {
        register(uri, localName, arity, fn, null);
    }

    public void register(String uri, String localName, int arity, XPathFunction fn, SequenceType returnType) {
        Objects.requireNonNull(localName, "localName must not be null");
        Objects.requireNonNull(fn, "fn must not be null");
        functions.put(new FunctionKey(normalizeUri(uri), localName, arity), fn);
        if (returnType != null) {
            returnTypes.put(new FunctionKey(normalizeUri(uri), localName, arity), returnType);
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
                case "string", "token", "normalizedString", "NMTOKEN", "Name", "NCName" -> SequenceType.STRING_OPTIONAL;
                case "boolean" -> SequenceType.BOOLEAN_OPTIONAL;
                case "date" -> SequenceType.DATE_OPTIONAL;
                case "time" -> SequenceType.TIME_OPTIONAL;
                case "dateTime" -> SequenceType.DATE_TIME_OPTIONAL;
                case "duration" -> SequenceType.DURATION_OPTIONAL;
                case "yearMonthDuration" -> SequenceType.YEAR_MONTH_DURATION_OPTIONAL;
                case "dayTimeDuration" -> SequenceType.DAY_TIME_DURATION_OPTIONAL;
                case "anyURI" -> SequenceType.ANY_URI_OPTIONAL;
                case "QName" -> SequenceType.QNAME_OPTIONAL;
                case "untypedAtomic" -> new SequenceType(AtomicItemType.UNTYPED_ATOMIC, Occurrence.ZERO_OR_ONE);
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

    private static String normalizeTz(String tz) {
        if (tz == null) return "";
        if ("+00:00".equals(tz) || "-00:00".equals(tz)) return "Z";
        return tz;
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
            return args -> {
                if ("numeric".equals(localName)) {
                    Sequence atomized = XdmCoercion.atomize(args[0]);
                    if (atomized.isEmpty()) {
                        return Sequence.empty();
                    }
                    if (atomized.size() > 1) {
                        throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:numeric");
                    }
                    return XdmCoercion.castToNumeric((AtomicItem) atomized.head());
                }
                if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
                if (args[0].size() > 1) {
                    throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:" + localName);
                }
                String s = args[0].head().stringValue().trim();
                try {
                    return switch (localName) {
                        case "long", "short", "byte", "integer", "int", "nonNegativeInteger", "positiveInteger",
                             "nonPositiveInteger", "negativeInteger", "unsignedLong", "unsignedInt",
                             "unsignedShort", "unsignedByte" -> IntegerValue.of(Long.parseLong(s));
                        case "double" -> DoubleValue.of(BuiltInFunctions.toDouble(args[0]));
                        case "float" -> FloatValue.of((float) BuiltInFunctions.toDouble(args[0]));
                        case "decimal" -> DecimalValue.of(new BigDecimal(s));
                        case "boolean" -> BooleanValue.of(Boolean.parseBoolean(s) || "1".equals(s));
                        case "date" -> {
                            Item item = args[0].head();
                            if (item instanceof DateTimeValue dtv) {
                                yield DateValue.of(dtv.asLocalDateTime().toLocalDate(), dtv.offset());
                            }
                            if (item instanceof DateValue dv) {
                                yield dv;
                            }
                            yield DateValue.of(s);
                        }
                        case "time" -> {
                            Item item = args[0].head();
                            if (item instanceof DateTimeValue dtv) {
                                yield TimeValue.of(dtv.asLocalDateTime().toLocalTime(), dtv.offset());
                            }
                            if (item instanceof TimeValue tv) {
                                yield tv;
                            }
                            yield TimeValue.of(s);
                        }
                        case "dateTime" -> {
                            Item item = args[0].head();
                            if (item instanceof DateValue dv) {
                                yield DateTimeValue.of(dv.asLocalDate().atStartOfDay(), dv.offset());
                            }
                            if (item instanceof DateTimeValue dtv) {
                                yield dtv;
                            }
                            yield DateTimeValue.of(s);
                        }
                        case "duration" -> DurationValue.parse(s, AtomicType.DURATION);
                        case "yearMonthDuration" -> DurationValue.parse(s, AtomicType.YEAR_MONTH_DURATION);
                        case "dayTimeDuration" -> DurationValue.parse(s, AtomicType.DAY_TIME_DURATION);
                        case "gYear" -> {
                            Item item = args[0].head();
                            String tz = "";
                            int yr;
                            if (item instanceof DateTimeValue dtv) {
                                yr = dtv.asLocalDateTime().getYear();
                                tz = DateValue.formatOffset(dtv.offset());
                            } else if (item instanceof DateValue dv) {
                                yr = dv.asLocalDate().getYear();
                                tz = DateValue.formatOffset(dv.offset());
                            } else {
                                Matcher m = Pattern.compile("^(-?[0-9]{4,})(Z|[+-]\\d{2}:\\d{2})?$").matcher(s);
                                if (!m.matches()) {
                                    throw new XsltDynamicError("FORG0001", "Invalid xs:gYear: " + s);
                                }
                                yr = Integer.parseInt(m.group(1));
                                tz = normalizeTz(m.group(2));
                            }
                            String yrStr = yr < 0 ? String.format("-%04d", -yr) : String.format("%04d", yr);
                            yield StringValue.of(yrStr + tz);
                        }
                        case "gYearMonth" -> {
                            Item item = args[0].head();
                            String tz = "";
                            int yr;
                            int mo;
                            if (item instanceof DateTimeValue dtv) {
                                yr = dtv.asLocalDateTime().getYear();
                                mo = dtv.asLocalDateTime().getMonthValue();
                                tz = DateValue.formatOffset(dtv.offset());
                            } else if (item instanceof DateValue dv) {
                                yr = dv.asLocalDate().getYear();
                                mo = dv.asLocalDate().getMonthValue();
                                tz = DateValue.formatOffset(dv.offset());
                            } else {
                                Matcher m = Pattern.compile("^(-?[0-9]{4,})-(0[1-9]|1[0-2])(Z|[+-]\\d{2}:\\d{2})?$").matcher(s);
                                if (!m.matches()) {
                                    throw new XsltDynamicError("FORG0001", "Invalid xs:gYearMonth: " + s);
                                }
                                yr = Integer.parseInt(m.group(1));
                                mo = Integer.parseInt(m.group(2));
                                tz = normalizeTz(m.group(3));
                            }
                            String yrStr = yr < 0 ? String.format("-%04d", -yr) : String.format("%04d", yr);
                            yield StringValue.of(yrStr + "-" + String.format("%02d", mo) + tz);
                        }
                        case "gMonth" -> {
                            Item item = args[0].head();
                            String tz = "";
                            int mo;
                            if (item instanceof DateTimeValue dtv) {
                                mo = dtv.asLocalDateTime().getMonthValue();
                                tz = DateValue.formatOffset(dtv.offset());
                            } else if (item instanceof DateValue dv) {
                                mo = dv.asLocalDate().getMonthValue();
                                tz = DateValue.formatOffset(dv.offset());
                            } else {
                                Matcher m = Pattern.compile("^--(0[1-9]|1[0-2])(Z|[+-]\\d{2}:\\d{2})?$").matcher(s);
                                if (!m.matches()) {
                                    throw new XsltDynamicError("FORG0001", "Invalid xs:gMonth: " + s);
                                }
                                mo = Integer.parseInt(m.group(1));
                                tz = normalizeTz(m.group(2));
                            }
                            yield StringValue.of("--" + String.format("%02d", mo) + tz);
                        }
                        case "gMonthDay" -> {
                            Item item = args[0].head();
                            String tz = "";
                            int mo;
                            int dy;
                            if (item instanceof DateTimeValue dtv) {
                                mo = dtv.asLocalDateTime().getMonthValue();
                                dy = dtv.asLocalDateTime().getDayOfMonth();
                                tz = DateValue.formatOffset(dtv.offset());
                            } else if (item instanceof DateValue dv) {
                                mo = dv.asLocalDate().getMonthValue();
                                dy = dv.asLocalDate().getDayOfMonth();
                                tz = DateValue.formatOffset(dv.offset());
                            } else {
                                Matcher m = Pattern.compile("^--(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])(Z|[+-]\\d{2}:\\d{2})?$").matcher(s);
                                if (!m.matches()) {
                                    throw new XsltDynamicError("FORG0001", "Invalid xs:gMonthDay: " + s);
                                }
                                mo = Integer.parseInt(m.group(1));
                                dy = Integer.parseInt(m.group(2));
                                tz = normalizeTz(m.group(3));
                            }
                            yield StringValue.of("--" + String.format("%02d", mo) + "-" + String.format("%02d", dy) + tz);
                        }
                        case "gDay" -> {
                            Item item = args[0].head();
                            String tz = "";
                            int dy;
                            if (item instanceof DateTimeValue dtv) {
                                dy = dtv.asLocalDateTime().getDayOfMonth();
                                tz = DateValue.formatOffset(dtv.offset());
                            } else if (item instanceof DateValue dv) {
                                dy = dv.asLocalDate().getDayOfMonth();
                                tz = DateValue.formatOffset(dv.offset());
                            } else {
                                Matcher m = Pattern.compile("^---(0[1-9]|[12][0-9]|3[01])(Z|[+-]\\d{2}:\\d{2})?$").matcher(s);
                                if (!m.matches()) {
                                    throw new XsltDynamicError("FORG0001", "Invalid xs:gDay: " + s);
                                }
                                dy = Integer.parseInt(m.group(1));
                                tz = normalizeTz(m.group(2));
                            }
                            yield StringValue.of("---" + String.format("%02d", dy) + tz);
                        }

                        case "hexBinary" -> {
                            String hex = s.replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
                            if (!hex.matches("^[0-9A-F]*$") || hex.length() % 2 != 0) {
                                throw new XsltDynamicError("FORG0001", "Invalid xs:hexBinary: " + s);
                            }
                            yield StringValue.of(hex);
                        }
                        case "token" -> StringValue.of(args[0].head().stringValue().replaceAll("\\s+", " ").trim());
                        case "normalizedString" -> StringValue.of(args[0].head().stringValue().replaceAll("[\\r\\n\\t]", " "));
                        case "QName" -> QNameValue.of(s);
                        case "NMTOKENS", "IDREFS", "ENTITIES" -> {
                            if (s.isEmpty()) yield Sequence.empty();
                            String[] tokens = s.split("\\s+");
                            Sequence.Builder b = Sequence.builder();
                            for (String t : tokens) {
                                if (!t.isEmpty()) b.add(StringValue.of(t));
                            }
                            yield b.build();
                        }
                        default -> StringValue.of(args[0].head().stringValue());
                    };
                } catch (XsltDynamicError e) {
                    throw e;
                } catch (Exception e) {
                    throw new XsltDynamicError("FORG0001", "Invalid value for xs:" + localName + ": " + s, e);
                }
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

        // Accumulator functions
        register(FN_URI, "accumulator-before", 1, args -> {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XPDY0002", "Context item is absent for accumulator-before()");
        });
        register(FN_URI, "accumulator-after", 1, args -> {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("XPDY0002", "Context item is absent for accumulator-after()");
        });

        // Node / Identifier functions
        register(FN_URI, "generate-id", 0, args -> BuiltInFunctions.generateId(null));
        register(FN_URI, "generate-id", 1, args -> BuiltInFunctions.generateId(args[0]));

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
        register(FN_URI, "QName", 2, args -> {
            String uri = args[0].isEmpty() ? "" : args[0].head().stringValue();
            String qname = args[1].isEmpty() ? "" : args[1].head().stringValue();
            String prefix = "";
            String local = qname;
            int colon = qname.indexOf(':');
            if (colon > 0) {
                prefix = qname.substring(0, colon);
                local = qname.substring(colon + 1);
            }
            return QNameValue.of(prefix, uri, local);
        });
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
        register(FN_URI, "copy-of", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "copy-of", 1, args -> BuiltInFunctions.copyOf(args[0]));
        register(FN_URI, "snapshot", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "snapshot", 1, args -> BuiltInFunctions.snapshot(args[0]));
        register(FN_URI, "outermost", 1, args -> BuiltInFunctions.outermost(args[0]));
        register(FN_URI, "innermost", 1, args -> BuiltInFunctions.innermost(args[0]));
        register(FN_URI, "has-children", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "has-children", 1, args -> BuiltInFunctions.hasChildren(args[0]));
        register(FN_URI, "path", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "path", 1, args -> BuiltInFunctions.path(args[0]));
        register(FN_URI, "root", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "root", 1, args -> BuiltInFunctions.root(args[0]));
        register(FN_URI, "base-uri", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "base-uri", 1, args -> BuiltInFunctions.baseUri(args[0]));
        register(FN_URI, "static-base-uri", 0, args -> {
            Controller c = Controller.current();
            String base = c != null ? c.baseUri() : null;
            return (base != null && !base.isEmpty()) ? AnyUriValue.of(base) : Sequence.empty();
        });
        register(FN_URI, "resolve-uri", 1, args -> {
            Controller c = Controller.current();
            String base = c != null ? c.baseUri() : null;
            if (base == null) throw new XsltDynamicError("FONS0005", "Base URI is absent in static context");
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
        register(FN_URI, "node-name", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "node-name", 1, args -> BuiltInFunctions.nodeName(args[0]));
        register(FN_URI, "name", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "name", 1, args -> BuiltInFunctions.name(args[0]));
        register(FN_URI, "local-name", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "local-name", 1, args -> BuiltInFunctions.localName(args[0]));
        register(FN_URI, "namespace-uri", 0, args -> { throw new XsltDynamicError("XPDY0002", "Context item is absent"); });
        register(FN_URI, "namespace-uri", 1, args -> BuiltInFunctions.namespaceUri(args[0]));
        register(FN_URI, "in-scope-prefixes", 1, args -> BuiltInFunctions.inScopePrefixes(args[0]));
        register(FN_URI, "namespace-uri-for-prefix", 2, args -> BuiltInFunctions.namespaceUriForPrefix(args[0], args[1]));

        // String / Token / Collation
        register(FN_URI, "contains-token", 2, args -> BuiltInFunctions.containsToken(args[0], args[1], null));
        register(FN_URI, "contains-token", 3, args -> BuiltInFunctions.containsToken(args[0], args[1], args[2]));
        register(FN_URI, "collation-key", 1, args -> BuiltInFunctions.collationKey(args[0], null));
        register(FN_URI, "collation-key", 2, args -> BuiltInFunctions.collationKey(args[0], args[1]));
        register(FN_URI, "default-collation", 0, args -> BuiltInFunctions.defaultCollation());

        // Random / Environment / Modules
        register(FN_URI, "random-number-generator", 0, args -> BuiltInFunctions.randomNumberGenerator(null));
        register(FN_URI, "random-number-generator", 1, args -> BuiltInFunctions.randomNumberGenerator(args[0]));
        register(FN_URI, "environment-variable", 1, args -> BuiltInFunctions.environmentVariable(args[0]));
        register(FN_URI, "available-environment-variables", 0, args -> BuiltInFunctions.availableEnvironmentVariables());
        register(FN_URI, "load-xquery-module", 1, args -> { throw new XsltDynamicError("FOQM0006", "No XQuery processor is available"); });
        register(FN_URI, "load-xquery-module", 2, args -> { throw new XsltDynamicError("FOQM0006", "No XQuery processor is available"); });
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
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:document-uri#0");
        });
        register(FN_URI, "document-uri", 1, args -> BuiltInFunctions.documentUri(args[0]));
        register(FN_URI, "nilled", 0, args -> {
            throw new XsltDynamicError("XPDY0002", "Context item is absent for fn:nilled#0");
        });
        register(FN_URI, "nilled", 1, args -> BuiltInFunctions.nilled(args[0]));

        // Introspection / Static context functions
        register("", "current", 0, args -> {
            throw new XsltDynamicError("XTDE1360", "Context item is absent for current()");
        });
        register(FN_URI, "current", 0, args -> {
            throw new XsltDynamicError("XTDE1360", "Context item is absent for fn:current()");
        });
        register(FN_URI, "available-system-properties", 0, args -> BuiltInFunctions.availableSystemProperties());
        register(FN_URI, "unparsed-entity-uri", 1, args -> {
            throw new XsltDynamicError("XTDE1370", "Context item is absent for fn:unparsed-entity-uri#1");
        });
        register(FN_URI, "unparsed-entity-uri", 2, args -> BuiltInFunctions.unparsedEntityUri(args[0], args[1]));
        register(FN_URI, "unparsed-entity-public-id", 1, args -> {
            throw new XsltDynamicError("XTDE1380", "Context item is absent for fn:unparsed-entity-public-id#1");
        });
        register(FN_URI, "unparsed-entity-public-id", 2, args -> BuiltInFunctions.unparsedEntityPublicId(args[0], args[1]));
        register(FN_URI, "system-property", 1, args -> BuiltInFunctions.systemProperty(args[0]));
        register(FN_URI, "function-available", 1, args -> BuiltInFunctions.functionAvailable(args[0]));
        register(FN_URI, "function-available", 2, args -> BuiltInFunctions.functionAvailable(args[0], args[1]));
        register(FN_URI, "element-available", 1, args -> BuiltInFunctions.elementAvailable(args[0]));
        register(FN_URI, "type-available", 1, args -> BuiltInFunctions.typeAvailable(args[0]));
        register(FN_URI, "regex-group", 1, args -> BuiltInFunctions.regexGroup(args[0]));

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
        register(MATH_URI, "pow", 2, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            double x = BuiltInFunctions.toDouble(args[0]);
            double y = BuiltInFunctions.toDouble(args[1]);
            return DoubleValue.of(Math.pow(x, y));
        });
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

        // XML Schema atomic constructor functions
        register(XS_URI, "integer", 1, args -> {
            IntegerValue iv = toIntegerValue(args[0]);
            return iv != null ? iv : Sequence.empty();
        });
        register(XS_URI, "int", 1, args -> {
            IntegerValue iv = toIntegerValue(args[0]);
            return iv != null ? iv : Sequence.empty();
        });
        register(XS_URI, "long", 1, args -> {
            IntegerValue iv = toIntegerValue(args[0]);
            return iv != null ? iv : Sequence.empty();
        });
        register(XS_URI, "short", 1, args -> {
            IntegerValue iv = toIntegerValue(args[0]);
            return iv != null ? iv : Sequence.empty();
        });
        register(XS_URI, "byte", 1, args -> {
            IntegerValue iv = toIntegerValue(args[0]);
            return iv != null ? iv : Sequence.empty();
        });
        register(XS_URI, "string", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return BuiltInFunctions.string(args[0]);
        });
        register(XS_URI, "boolean", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            String s = args[0].head().stringValue().trim();
            return BooleanValue.of(Boolean.parseBoolean(s) || "1".equals(s));
        });
        register(XS_URI, "double", 1, args -> {
            DoubleValue dv = toDoubleValue(args[0]);
            return dv != null ? dv : Sequence.empty();
        });
        register(XS_URI, "float", 1, args -> {
            FloatValue fv = toFloatValue(args[0]);
            return fv != null ? fv : Sequence.empty();
        });
        register(XS_URI, "decimal", 1, args -> {
            DecimalValue dv = toDecimalValue(args[0]);
            return dv != null ? dv : Sequence.empty();
        });
        register(XS_URI, "date", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:date");
            }
            Item item = args[0].head();
            if (item instanceof DateTimeValue dtv) {
                return DateValue.of(dtv.asLocalDateTime().toLocalDate(), dtv.offset());
            }
            if (item instanceof DateValue dv) {
                return dv;
            }
            try {
                return DateValue.of(item.stringValue().trim());
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:date: " + item.stringValue(), e);
            }
        });
        register(XS_URI, "time", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:time");
            }
            Item item = args[0].head();
            if (item instanceof DateTimeValue dtv) {
                return TimeValue.of(dtv.asLocalDateTime().toLocalTime(), dtv.offset());
            }
            if (item instanceof TimeValue tv) {
                return tv;
            }
            try {
                return TimeValue.of(item.stringValue().trim());
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:time: " + item.stringValue(), e);
            }
        });
        register(XS_URI, "dateTime", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:dateTime");
            }
            Item item = args[0].head();
            if (item instanceof DateValue dv) {
                return DateTimeValue.of(dv.asLocalDate().atStartOfDay(), dv.offset());
            }
            if (item instanceof DateTimeValue dtv) {
                return dtv;
            }
            try {
                return DateTimeValue.of(item.stringValue().trim());
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:dateTime: " + item.stringValue(), e);
            }
        });
        register(XS_URI, "duration", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:duration");
            }
            try {
                return DurationValue.parse(args[0].head().stringValue().trim(), AtomicType.DURATION);
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:duration: " + args[0].head().stringValue(), e);
            }
        });
        register(XS_URI, "yearMonthDuration", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:yearMonthDuration");
            }
            try {
                return DurationValue.parse(args[0].head().stringValue().trim(), AtomicType.YEAR_MONTH_DURATION);
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:yearMonthDuration: " + args[0].head().stringValue(), e);
            }
        });
        register(XS_URI, "dayTimeDuration", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            if (args[0].size() > 1) {
                throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:dayTimeDuration");
            }
            try {
                return DurationValue.parse(args[0].head().stringValue().trim(), AtomicType.DAY_TIME_DURATION);
            } catch (XsltDynamicError e) {
                throw e;
            } catch (Exception e) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:dayTimeDuration: " + args[0].head().stringValue(), e);
            }
        });
        register(XS_URI, "anyURI", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return AnyUriValue.of(args[0].head().stringValue());
        });
        register(XS_URI, "hexBinary", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            String s = args[0].head().stringValue().trim().replaceAll("\\s+", "").toUpperCase(java.util.Locale.ROOT);
            if (!s.matches("^[0-9A-F]*$") || s.length() % 2 != 0) {
                throw new XsltDynamicError("FORG0001", "Invalid xs:hexBinary: " + args[0].head().stringValue());
            }
            return StringValue.of(s);
        });
        register(XS_URI, "token", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return StringValue.of(args[0].head().stringValue().replaceAll("\\s+", " ").trim());
        });
        register(XS_URI, "normalizedString", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return StringValue.of(args[0].head().stringValue().replaceAll("[\\r\\n\\t]", " "));
        });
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
        register(XS_URI, "untypedAtomic", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return UntypedAtomic.of(args[0].head().stringValue());
        });
        register(XS_URI, "QName", 1, args -> {
            if (args[0] == null || args[0].isEmpty()) return Sequence.empty();
            return QNameValue.of(args[0].head().stringValue().trim());
        });
    }

    private static StructuredQName extractErrorCode(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return StructuredQName.of("err", StructuredQName.ERR_NAMESPACE, "FOER0000");
        }
        Item head = arg.head();
        if (head instanceof QNameValue qv) {
            return StructuredQName.fromQName(qv);
        }
        throw new XsltTypeError("XPTY0004", "First argument to fn:error must be an xs:QName, found: " + head);
    }

    private record FunctionKey(String uri, String localName, int arity) {
        FunctionKey {
            uri = (uri == null || uri.isEmpty() || "fn".equals(uri)) ? FN_URI : uri;
        }
    }

    private static IntegerValue toIntegerValue(Sequence seq) {
        if (seq == null || seq.isEmpty()) return null;
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:integer");
        }
        Item item = seq.head();
        if (item instanceof IntegerValue iv) {
            return iv;
        } else if (item instanceof DoubleValue dv) {
            double d = dv.value();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new XsltDynamicError("FOCA0005", "Cannot cast NaN or Infinity to xs:integer");
            }
            return IntegerValue.of((long) d);
        } else if (item instanceof FloatValue fv) {
            float f = fv.value();
            if (Float.isNaN(f) || Float.isInfinite(f)) {
                throw new XsltDynamicError("FOCA0005", "Cannot cast NaN or Infinity to xs:integer");
            }
            return IntegerValue.of((long) f);
        } else if (item instanceof DecimalValue dec) {
            return IntegerValue.of(dec.value().toBigInteger().longValue());
        } else if (item instanceof BooleanValue bv) {
            return IntegerValue.of(bv.asBoolean() ? 1 : 0);
        }
        String s = item.stringValue().trim();
        try {
            return IntegerValue.of(Long.parseLong(s));
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FORG0001", "Cannot cast '" + s + "' to xs:integer");
        }
    }

    private static DoubleValue toDoubleValue(Sequence seq) {
        if (seq == null || seq.isEmpty()) return null;
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:double");
        }
        Item item = seq.head();
        if (item instanceof DoubleValue dv) return dv;
        if (item instanceof FloatValue fv) return DoubleValue.of(fv.value());
        if (item instanceof IntegerItem iv) return DoubleValue.of(iv.asDouble());
        if (item instanceof DecimalValue dv) return DoubleValue.of(dv.asDouble());
        if (item instanceof BooleanValue bv) return DoubleValue.of(bv.asBoolean() ? 1.0 : 0.0);
        String s = item.stringValue().trim();
        if ("INF".equals(s) || "+INF".equals(s)) return DoubleValue.of(Double.POSITIVE_INFINITY);
        if ("-INF".equals(s)) return DoubleValue.of(Double.NEGATIVE_INFINITY);
        if ("NaN".equals(s)) return DoubleValue.of(Double.NaN);
        try {
            return DoubleValue.of(Double.parseDouble(s));
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FORG0001", "Cannot cast '" + s + "' to xs:double");
        }
    }

    private static FloatValue toFloatValue(Sequence seq) {
        if (seq == null || seq.isEmpty()) return null;
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:float");
        }
        Item item = seq.head();
        if (item instanceof FloatValue fv) return fv;
        if (item instanceof DoubleValue dv) return FloatValue.of((float) dv.value());
        if (item instanceof IntegerItem iv) return FloatValue.of((float) iv.asDouble());
        if (item instanceof DecimalValue dv) return FloatValue.of((float) dv.asDouble());
        if (item instanceof BooleanValue bv) return FloatValue.of(bv.asBoolean() ? 1.0f : 0.0f);
        String s = item.stringValue().trim();
        if ("INF".equals(s) || "+INF".equals(s)) return FloatValue.of(Float.POSITIVE_INFINITY);
        if ("-INF".equals(s)) return FloatValue.of(Float.NEGATIVE_INFINITY);
        if ("NaN".equals(s)) return FloatValue.of(Float.NaN);
        try {
            return FloatValue.of(Float.parseFloat(s));
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FORG0001", "Cannot cast '" + s + "' to xs:float");
        }
    }

    private static DecimalValue toDecimalValue(Sequence seq) {
        if (seq == null || seq.isEmpty()) return null;
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Sequence of more than one item cannot be cast to xs:decimal");
        }
        Item item = seq.head();
        if (item instanceof DecimalValue dv) return dv;
        if (item instanceof IntegerItem iv) return DecimalValue.of(iv.asBigDecimal());
        if (item instanceof DoubleValue dv) {
            double d = dv.value();
            if (Double.isNaN(d) || Double.isInfinite(d)) {
                throw new XsltDynamicError("FOCA0005", "Cannot cast NaN or Infinity to xs:decimal");
            }
            return DecimalValue.of(BigDecimal.valueOf(d));
        }
        if (item instanceof FloatValue fv) {
            float f = fv.value();
            if (Float.isNaN(f) || Float.isInfinite(f)) {
                throw new XsltDynamicError("FOCA0005", "Cannot cast NaN or Infinity to xs:decimal");
            }
            return DecimalValue.of(BigDecimal.valueOf(f));
        }
        if (item instanceof BooleanValue bv) return DecimalValue.of(bv.asBoolean() ? BigDecimal.ONE : BigDecimal.ZERO);
        String s = item.stringValue().trim();
        try {
            return DecimalValue.of(new BigDecimal(s));
        } catch (NumberFormatException e) {
            throw new XsltDynamicError("FORG0001", "Cannot cast '" + s + "' to xs:decimal");
        }
    }
}

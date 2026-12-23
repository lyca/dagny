// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.FunctionDefinition;
import de.lyca.dagny.runtime.transform.TypeValidator;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.StringValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Runtime implementations for XSLT/XPath system and introspection functions:
 * {@code system-property}, {@code available-system-properties},
 * {@code function-available}, {@code element-available}, and {@code type-available}.
 */
public final class FunctionIntrospectionHelper {

    public record ProcessorCapabilities(
            boolean streamingEnabled,
            boolean dynamicEvaluationEnabled,
            boolean backwardsCompatibilityEnabled,
            boolean namespaceAxisEnabled
    ) {
        public static final ProcessorCapabilities DEFAULT = new ProcessorCapabilities(true, true, true, true);

        public ProcessorCapabilities withStreamingEnabled(boolean enabled) {
            return new ProcessorCapabilities(enabled, dynamicEvaluationEnabled, backwardsCompatibilityEnabled, namespaceAxisEnabled);
        }

        public ProcessorCapabilities withDynamicEvaluationEnabled(boolean enabled) {
            return new ProcessorCapabilities(streamingEnabled, enabled, backwardsCompatibilityEnabled, namespaceAxisEnabled);
        }

        public ProcessorCapabilities withBackwardsCompatibilityEnabled(boolean enabled) {
            return new ProcessorCapabilities(streamingEnabled, dynamicEvaluationEnabled, enabled, namespaceAxisEnabled);
        }

        public ProcessorCapabilities withNamespaceAxisEnabled(boolean enabled) {
            return new ProcessorCapabilities(streamingEnabled, dynamicEvaluationEnabled, backwardsCompatibilityEnabled, enabled);
        }
    }

    public static final ScopedValue<ProcessorCapabilities> CURRENT_CAPABILITIES = ScopedValue.newInstance();

    public static ProcessorCapabilities currentCapabilities() {
        return currentCapabilities(null);
    }

    public static ProcessorCapabilities currentCapabilities(Controller ctrl) {
        Controller effCtrl = ctrl != null ? ctrl : Controller.current();
        if (effCtrl != null) {
            return effCtrl.capabilities();
        }
        return CURRENT_CAPABILITIES.isBound() ? CURRENT_CAPABILITIES.get() : ProcessorCapabilities.DEFAULT;
    }

    private static final String XSLT_NS = "http://www.w3.org/1999/XSL/Transform";
    private static final String XML_NS = "http://www.w3.org/XML/1998/namespace";
    private static final String XS_NS = "http://www.w3.org/2001/XMLSchema";

    private FunctionIntrospectionHelper() {}

    private static final List<String> XSL_SYSTEM_PROPERTIES = List.of(
            "version",
            "vendor",
            "vendor-url",
            "product-name",
            "product-version",
            "is-schema-aware",
            "supports-serialization",
            "supports-backwards-compatibility",
            "supports-namespace-axis",
            "supports-streaming",
            "supports-dynamic-evaluation",
            "xpath-version",
            "xsd-version"
    );

    private static final Set<String> KNOWN_XSLT_ELEMENTS = Set.of(
            "accept", "accumulator", "accumulator-rule", "analyze-string", "apply-imports", "apply-templates",
            "assert", "attribute", "attribute-set", "break", "call-template", "catch",
            "character-map", "choose", "comment", "context-item", "copy", "copy-of",
            "decimal-format", "document", "element", "evaluate", "expose", "fallback", "for-each",
            "for-each-group", "fork", "function", "global-context-item", "if", "import",
            "import-schema", "include", "iterate", "key", "map", "map-entry", "matching-substring",
            "merge", "merge-action", "merge-key", "merge-source", "message", "mode", "namespace",
            "namespace-alias", "next-iteration", "next-match", "non-matching-substring", "number",
            "on-completion", "on-empty", "on-non-empty", "otherwise", "output", "output-character",
            "override", "package", "param", "perform-sort", "preserve-space", "processing-instruction",
            "result-document", "sequence", "sort", "source-document", "strip-space", "stylesheet",
            "template", "text", "transform", "try", "use-package", "value-of", "variable",
            "when", "where-populated", "with-param"
    );

    private static final Set<String> KNOWN_SCHEMA_TYPES = Set.of(
            "anyType", "anySimpleType", "anyAtomicType", "untyped", "untypedAtomic",
            "string", "boolean", "decimal", "float", "double", "duration",
            "dateTime", "time", "date", "gYearMonth", "gYear", "gMonthDay", "gDay", "gMonth",
            "hexBinary", "base64Binary", "anyURI", "QName", "NOTATION",
            "normalizedString", "token", "language", "NMTOKEN", "NMTOKENS", "Name", "NCName",
            "ID", "IDREF", "IDREFS", "ENTITY", "ENTITIES",
            "integer", "nonPositiveInteger", "negativeInteger", "long", "int", "short", "byte",
            "nonNegativeInteger", "unsignedLong", "unsignedInt", "unsignedShort", "unsignedByte",
            "positiveInteger", "yearMonthDuration", "dayTimeDuration", "dateTimeStamp", "numeric", "error"
    );

    public static Sequence availableSystemProperties() {
        List<Item> result = new ArrayList<>(XSL_SYSTEM_PROPERTIES.size());
        for (String prop : XSL_SYSTEM_PROPERTIES) {
            result.add(QNameValue.of("xsl", XSLT_NS, prop));
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence systemProperty(Sequence propSeq, Map<String, String> inScopeNamespaces) {
        return systemProperty(propSeq, inScopeNamespaces, Controller.current());
    }

    public static Sequence systemProperty(Sequence propSeq, Map<String, String> inScopeNamespaces, Controller ctrl) {
        if (propSeq == null || propSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        Item head = propSeq.head();
        String local;
        String uri = "";
        if (head instanceof QNameValue qnv) {
            local = qnv.localName();
            uri = qnv.namespaceUri() != null ? qnv.namespaceUri() : "";
        } else {
            String prop = head.stringValue().trim();
            if (!TypeValidator.isValidEQNameOrQName(prop)) {
                throw new DynamicError("XTDE1390", "Invalid QName or EQName for system-property: " + prop);
            }
            if (prop.startsWith("Q{") && prop.contains("}")) {
                int end = prop.indexOf('}');
                uri = prop.substring(2, end);
                if (uri.contains("{")) {
                    throw new DynamicError("XTDE1390", "Invalid EQName for system-property: " + prop);
                }
                local = prop.substring(end + 1);
            } else if (prop.contains(":")) {
                int colon = prop.indexOf(':');
                String prefix = prop.substring(0, colon);
                local = prop.substring(colon + 1);
                if ("xml".equals(prefix)) {
                    uri = XML_NS;
                } else if (inScopeNamespaces != null) {
                    uri = inScopeNamespaces.get(prefix);
                    if (uri == null) {
                        throw new DynamicError("XTDE1390", "Prefix in system-property is not declared: " + prefix);
                    }
                } else if ("xsl".equals(prefix)) {
                    uri = XSLT_NS;
                } else {
                    throw new DynamicError("XTDE1390", "Prefix in system-property is not declared: " + prefix);
                }
            } else {
                local = prop;
            }
        }

        if (!XSLT_NS.equals(uri)) {
            return StringValue.EMPTY;
        }

        ProcessorCapabilities caps = currentCapabilities(ctrl);

        return switch (local) {
            case "version" -> StringValue.of("3.0");
            case "vendor" -> StringValue.of("Dagn\u00fd");
            case "vendor-url" -> StringValue.of("https://github.com/lyca/dagny");
            case "product-name" -> StringValue.of("Dagn\u00fd");
            case "product-version" -> StringValue.of("1.0.0");
            case "is-schema-aware" -> StringValue.of("no");
            case "supports-streaming" -> StringValue.of(caps.streamingEnabled() ? "yes" : "no");
            case "supports-backwards-compatibility" -> StringValue.of(caps.backwardsCompatibilityEnabled() ? "yes" : "no");
            case "supports-namespace-axis" -> StringValue.of(caps.namespaceAxisEnabled() ? "yes" : "no");
            case "supports-serialization" -> StringValue.of("yes");
            case "supports-dynamic-evaluation" -> StringValue.of(caps.dynamicEvaluationEnabled() ? "yes" : "no");
            case "supports-higher-order-functions" -> StringValue.of("yes");
            case "xpath-version" -> StringValue.of("3.1");
            case "xsd-version" -> StringValue.of("1.1");
            default -> StringValue.EMPTY;
        };
    }

    public static Sequence functionAvailable(Sequence nameSeq, Sequence aritySeq,
                                             Map<String, String> inScopeNamespaces, FunctionRegistry standardRegistry) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        if (!TypeValidator.isValidEQNameOrQName(name)) {
            throw new DynamicError("XTDE1400", "Argument to function-available() is not a valid EQName or lexical QName: " + name);
        }
        boolean hasArity = aritySeq != null && !aritySeq.isEmpty();
        int arity = hasArity ? (int) Math.round(BuiltInFunctions.toDouble(aritySeq)) : -1;
        String local;
        String uri;
        if (name.startsWith("Q{")) {
            int end = name.indexOf('}');
            uri = name.substring(2, end);
            if (uri.contains("{")) {
                throw new DynamicError("XTDE1400", "Argument to function-available() is not a valid EQName or lexical QName: " + name);
            }
            local = name.substring(end + 1);
        } else if (name.contains(":")) {
            int colon = name.indexOf(':');
            String prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
            if ("xml".equals(prefix)) {
                uri = XML_NS;
            } else if (inScopeNamespaces != null) {
                uri = inScopeNamespaces.get(prefix);
                if (uri == null) {
                    throw new DynamicError("XTDE1400", "Prefix in function-available() is not declared: " + prefix);
                }
            } else if ("fn".equals(prefix) || "xpath".equals(prefix)) {
                uri = FunctionRegistry.FN_URI;
            } else if ("map".equals(prefix)) {
                uri = FunctionRegistry.MAP_URI;
            } else if ("array".equals(prefix)) {
                uri = FunctionRegistry.ARRAY_URI;
            } else if ("math".equals(prefix)) {
                uri = FunctionRegistry.MATH_URI;
            } else if ("xs".equals(prefix)) {
                uri = FunctionRegistry.XS_URI;
            } else {
                throw new DynamicError("XTDE1400", "Prefix in function-available() is not declared: " + prefix);
            }
        } else {
            local = name;
            uri = FunctionRegistry.FN_URI;
        }
        if (hasArity && arity < 0) {
            return BooleanValue.FALSE;
        }

        if (FunctionRegistry.XS_URI.equals(uri)) {
            boolean ok = (!hasArity || arity == 1)
                    && KNOWN_SCHEMA_TYPES.contains(local)
                    && !"anyType".equals(local)
                    && !"anySimpleType".equals(local)
                    && !"anyAtomicType".equals(local)
                    && !"untyped".equals(local)
                    && !"NOTATION".equals(local);
            return BooleanValue.of(ok);
        }

        if (FunctionRegistry.FN_URI.equals(uri)
                || FunctionRegistry.MATH_URI.equals(uri)
                || FunctionRegistry.MAP_URI.equals(uri)
                || FunctionRegistry.ARRAY_URI.equals(uri)
                || FunctionRegistry.EXSL_COMMON_URI.equals(uri)) {
            if (hasArity) {
                if (standardRegistry.lookup(uri, local, arity) != null
                        || (FunctionRegistry.FN_URI.equals(uri) && isExtraSupportedFnFunction(local, arity))) {
                    return BooleanValue.TRUE;
                }
            } else {
                for (int a = 0; a <= 5; a++) {
                    if (standardRegistry.lookup(uri, local, a) != null
                            || (FunctionRegistry.FN_URI.equals(uri) && isExtraSupportedFnFunction(local, a))) {
                        return BooleanValue.TRUE;
                    }
                }
            }
        }

        Controller ctrl = Controller.current();
        if (ctrl != null && ctrl.hasActiveFunctions()) {
            for (FunctionDefinition f : ctrl.activeFunctions().values()) {
                if ("abstract".equals(f.visibility())) {
                    continue;
                }
                String fUri = f.namespaceUri() != null ? f.namespaceUri() : "";
                String fName = f.name();
                String fLocal = fName.startsWith("Q{") && fName.contains("}")
                        ? fName.substring(fName.indexOf('}') + 1)
                        : (fName.contains(":") ? fName.substring(fName.indexOf(':') + 1) : fName);
                if (Objects.equals(uri, fUri) && Objects.equals(local, fLocal) && (!hasArity || f.arity() == arity)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static boolean isExtraSupportedFnFunction(String local, int arity) {
        return switch (local) {
            case "position", "last" -> arity == 0;
            case "doc", "doc-available", "stream-available", "parse-xml-fragment" -> arity == 1;
            case "document", "id", "idref", "element-with-id", "lang",
                 "unparsed-text", "unparsed-text-lines", "unparsed-text-available",
                 "json-doc", "serialize" -> arity == 1 || arity == 2;
            case "key" -> arity == 2 || arity == 3;
            case "function-lookup" -> arity == 2;
            case "uri-collection" -> arity == 0 || arity == 1;
            default -> false;
        };
    }

    public static Sequence elementAvailable(Sequence nameSeq, Map<String, String> inScopeNamespaces) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        if (!TypeValidator.isValidEQNameOrQName(name)) {
            throw new DynamicError("XTDE1440", "Argument to element-available() is not a valid EQName or lexical QName: " + name);
        }
        String uri;
        String local;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            uri = name.substring(2, close);
            if (uri.contains("{")) {
                throw new DynamicError("XTDE1440", "Argument to element-available() is not a valid EQName: " + name);
            }
            local = name.substring(close + 1);
        } else if (name.contains(":")) {
            int colon = name.indexOf(':');
            String prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
            if ("xml".equals(prefix)) {
                uri = XML_NS;
            } else if (inScopeNamespaces != null) {
                uri = inScopeNamespaces.get(prefix);
                if (uri == null) {
                    throw new DynamicError("XTDE1440", "Prefix in element-available() is not declared: " + prefix);
                }
            } else if ("xsl".equals(prefix)) {
                uri = XSLT_NS;
            } else {
                throw new DynamicError("XTDE1440", "Prefix in element-available() is not declared: " + prefix);
            }
        } else {
            uri = inScopeNamespaces != null ? inScopeNamespaces.getOrDefault("", "") : "";
            local = name;
        }
        return BooleanValue.of((XSLT_NS.equals(uri) && KNOWN_XSLT_ELEMENTS.contains(local))
                || ("http://exslt.org/common".equals(uri) && "document".equals(local)));
    }

    public static Sequence typeAvailable(Sequence nameSeq) {
        return typeAvailable(nameSeq, null);
    }

    public static Sequence typeAvailable(Sequence nameSeq, Map<String, String> inScopeNamespaces) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            return BooleanValue.FALSE;
        }
        String name = nameSeq.head().stringValue().trim();
        if (!TypeValidator.isValidEQNameOrQName(name)) {
            throw new DynamicError("XTDE1428", "Argument to type-available() is not a valid EQName or lexical QName: " + name);
        }
        String uri;
        String local;
        if (name.startsWith("Q{")) {
            int closeIdx = name.indexOf('}');
            uri = name.substring(2, closeIdx);
            if (uri.contains("{")) {
                throw new DynamicError("XTDE1428", "Argument to type-available() is not a valid EQName: " + name);
            }
            local = name.substring(closeIdx + 1);
        } else if (name.contains(":")) {
            int colon = name.indexOf(':');
            String prefix = name.substring(0, colon);
            local = name.substring(colon + 1);
            if ("xml".equals(prefix)) {
                uri = XML_NS;
            } else if (inScopeNamespaces != null) {
                uri = inScopeNamespaces.get(prefix);
                if (uri == null) {
                    throw new DynamicError("XTDE1428", "Prefix in type-available() is not declared: " + prefix);
                }
            } else if ("xs".equals(prefix) || "xsd".equals(prefix)) {
                uri = XS_NS;
            } else {
                throw new DynamicError("XTDE1428", "Prefix in type-available() is not declared: " + prefix);
            }
        } else {
            uri = inScopeNamespaces != null ? inScopeNamespaces.getOrDefault("", "") : "";
            local = name;
        }

        if (XS_NS.equals(uri)) {
            return BooleanValue.of(KNOWN_SCHEMA_TYPES.contains(local));
        }
        return BooleanValue.FALSE;
    }
}

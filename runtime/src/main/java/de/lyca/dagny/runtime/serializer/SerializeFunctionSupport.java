// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.serializer;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.runtime.nodestore.NodeKind;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.streaming.StreamedNodeItem;
import de.lyca.dagny.runtime.transform.CopyRuntime;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DecimalValue;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.QNameValue;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;

import java.io.StringWriter;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Full XPath 3.1 F&amp;O 14.6 {@code fn:serialize($arg, $params)} runtime support,
 * including {@code map(*)} and {@code output:serialization-parameters} option parsing
 * and spec error checking ({@code XPTY0004}, {@code SEPM0016}, {@code SEPM0017}, {@code SENR0001}).
 */
public final class SerializeFunctionSupport {

    private static final Set<String> STANDARD_METHODS = Set.of("xml", "html", "xhtml", "text", "json", "adaptive");

    private SerializeFunctionSupport() {}

    public static Sequence serialize(Sequence arg) {
        if (arg != null && arg.size() == 1 && (arg.head() instanceof MapItem || arg.head() instanceof ArrayItem)) {
            return StringValue.of(JsonSerializationSupport.serializeToJson(arg.head()));
        }
        return serialize(arg, null);
    }

    public static Sequence serialize(Sequence arg, Sequence params) {
        OutputProperties props = parseParams(params);
        String method = props.method();

        if ("json".equalsIgnoreCase(method)) {
            return StringValue.of(JsonSerializationSupport.serializeJson(arg, props));
        }

        if ("adaptive".equalsIgnoreCase(method)) {
            return StringValue.of(serializeAdaptiveSequence(arg, props));
        }

        if (arg == null || arg.isEmpty()) {
            StringWriter sw = new StringWriter();
            XmlSerializer ser = new XmlSerializer(sw, props);
            ser.ensureDocumentEnded();
            return StringValue.of(sw.toString());
        }

        StringWriter sw = new StringWriter();
        XmlSerializer ser = new XmlSerializer(sw, props);
        SequenceIterator it = arg.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (item instanceof NodeItem ni) {
                byte kind = ni.nodeKind();
                if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                    throw new XsltDynamicError("SENR0001",
                            "Cannot serialize attribute or namespace node with method " + method);
                }
            } else if (item instanceof StreamedNodeItem sni) {
                byte kind = sni.nodeKind();
                if (kind == NodeKind.ATTRIBUTE || kind == NodeKind.NAMESPACE) {
                    throw new XsltDynamicError("SENR0001",
                            "Cannot serialize attribute or namespace node with method " + method);
                }
            }
            CopyRuntime.emitSequenceItem(item, ser);
        }
        ser.ensureDocumentEnded();
        return StringValue.of(sw.toString());
    }

    private static String serializeAdaptiveSequence(Sequence arg, OutputProperties props) {
        if (arg == null || arg.isEmpty()) {
            return "";
        }
        String sep = props.itemSeparator();
        if ("#absent".equals(sep)) {
            sep = "";
        } else if (sep == null) {
            sep = "\n";
        }
        StringBuilder sb = new StringBuilder();
        SequenceIterator it = arg.iterate();
        boolean first = true;
        while (it.hasNext()) {
            if (!first) {
                sb.append(sep);
            }
            first = false;
            sb.append(AdaptiveSerializationSupport.serializeAdaptive(it.next(), props));
        }
        return sb.toString();
    }

    public static OutputProperties parseParams(Sequence params) {
        if (params == null || params.isEmpty()) {
            return OutputProperties.DEFAULT.withOmitXmlDeclaration(true);
        }
        if (params.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Second argument to fn:serialize() must be empty or a single item");
        }
        Item item = params.head();
        if (item instanceof MapItem map) {
            return parseMapParams(map);
        }
        if (item instanceof NodeItem ni) {
            return parseNodeParams(ni);
        }
        throw new XsltTypeError("XPTY0004",
                "Second argument to fn:serialize() must be a map(*) or output:serialization-parameters element");
    }

    private static OutputProperties parseNodeParams(NodeItem ni) {
        NodeStore store = ni.nodeStore();
        int nodeId = ni.nodeId();
        byte kind = store.getNodeKind(nodeId);
        int rootElem = NodeStore.NULL_NODE;
        if (kind == NodeKind.DOCUMENT) {
            for (int c = store.getFirstChild(nodeId); c != NodeStore.NULL_NODE; c = store.getNextSibling(c)) {
                if (store.getNodeKind(c) == NodeKind.ELEMENT) {
                    rootElem = c;
                    break;
                }
            }
        } else if (kind == NodeKind.ELEMENT) {
            rootElem = nodeId;
        } else {
            throw new XsltTypeError("XPTY0004",
                    "Serialization parameters node must be output:serialization-parameters element or document");
        }
        if (rootElem == NodeStore.NULL_NODE
                || !SerializationParameterParser.SERIALIZATION_NS.equals(store.getUri(rootElem))
                || !"serialization-parameters".equals(store.getLocalName(rootElem))) {
            throw new XsltDynamicError("SEPM0017", "Invalid serialization-parameters element");
        }
        SerializationParameterParser.ParsedParams parsed = SerializationParameterParser.parseElement(store, rootElem);
        OutputProperties props = SerializationParameterParser.fromParsedParams(parsed);
        if (parsed.omitXmlDeclaration() == null) {
            props = props.withOmitXmlDeclaration(true);
        }
        props.validate();
        return props;
    }

    private static OutputProperties parseMapParams(MapItem map) {
        OutputProperties def = OutputProperties.DEFAULT.withOmitXmlDeclaration(true);
        String method = def.method();
        boolean methodExplicit = false;
        boolean bom = def.byteOrderMark();
        Set<String> cdataElements = new HashSet<>(def.cdataSectionElements());
        String doctypePublic = def.doctypePublic();
        String doctypeSystem = def.doctypeSystem();
        String encoding = def.encoding();
        boolean indent = def.indent();
        String mediaType = def.mediaType();
        boolean omitXmlDeclaration = def.omitXmlDeclaration();
        String standalone = def.standalone();
        String version = def.version();
        Map<String, String> charMaps = new LinkedHashMap<>(def.characterMaps());
        boolean escapeUri = def.escapeUriAttributes();
        boolean includeContentType = def.includeContentType();
        String htmlVersion = def.htmlVersion();
        boolean allowDuplicateNames = def.allowDuplicateNames();
        boolean undeclarePrefixes = def.undeclarePrefixes();
        String normalizationForm = def.normalizationForm();
        String itemSeparator = def.itemSeparator();
        Set<String> suppressIndentation = new HashSet<>(def.suppressIndentation());
        Boolean buildTree = def.buildTree();
        String jsonNodeOutputMethod = def.jsonNodeOutputMethod();

        for (Map.Entry<Item, Sequence> entry : map.asMap().entrySet()) {
            Item keyItem = entry.getKey();
            if (!(keyItem instanceof StringValue || keyItem instanceof UntypedAtomic)) {
                continue;
            }
            String key = keyItem.stringValue();
            Sequence val = entry.getValue();
            if (val == null || val.isEmpty()) {
                continue;
            }
            switch (key) {
                case "method" -> {
                    method = parseMethodValue(val, "method");
                    methodExplicit = true;
                }
                case "byte-order-mark" -> bom = requireSingleBoolean(val, key);
                case "cdata-section-elements" -> cdataElements = requireQNameSet(val, key);
                case "doctype-public" -> doctypePublic = requireSingleString(val, key);
                case "doctype-system" -> doctypeSystem = requireSingleString(val, key);
                case "encoding" -> {
                    encoding = requireSingleString(val, key);
                    if (encoding.isBlank()) {
                        throw new XsltDynamicError("SEPM0016", "Invalid empty encoding serialization parameter");
                    }
                }
                case "indent" -> indent = requireSingleBoolean(val, key);
                case "media-type" -> mediaType = requireSingleString(val, key);
                case "omit-xml-declaration" -> omitXmlDeclaration = requireSingleBoolean(val, key);
                case "standalone" -> standalone = parseStandaloneValue(val);
                case "version" -> version = requireSingleString(val, key);
                case "use-character-maps" -> charMaps = parseCharacterMaps(val);
                case "escape-uri-attributes" -> escapeUri = requireSingleBoolean(val, key);
                case "include-content-type" -> includeContentType = requireSingleBoolean(val, key);
                case "html-version" -> htmlVersion = requireSingleDecimalString(val, key);
                case "allow-duplicate-names" -> allowDuplicateNames = requireSingleBoolean(val, key);
                case "undeclare-prefixes" -> undeclarePrefixes = requireSingleBoolean(val, key);
                case "normalization-form" -> normalizationForm = requireSingleString(val, key);
                case "item-separator" -> itemSeparator = requireSingleString(val, key);
                case "suppress-indentation" -> suppressIndentation = requireQNameSet(val, key);
                case "build-tree" -> buildTree = requireSingleBoolean(val, key);
                case "json-node-output-method" -> jsonNodeOutputMethod = parseMethodValue(val, key);
                default -> {}
            }
        }

        if ("html".equalsIgnoreCase(method) && htmlVersion != null) {
            version = htmlVersion;
        }
        OutputProperties props = new OutputProperties(
                method, bom, cdataElements, doctypePublic, doctypeSystem,
                encoding, indent, mediaType, omitXmlDeclaration, standalone, version,
                charMaps, escapeUri, methodExplicit, includeContentType, htmlVersion,
                allowDuplicateNames, undeclarePrefixes, normalizationForm, itemSeparator,
                suppressIndentation, buildTree, jsonNodeOutputMethod
        );
        props.validate();
        return props;
    }

    private static boolean requireSingleBoolean(Sequence seq, String paramName) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter '" + paramName + "' requires at most one xs:boolean");
        }
        Item head = seq.head();
        if (head instanceof BooleanValue bv) {
            return bv.asBoolean();
        }
        throw new XsltTypeError("XPTY0004",
                "Parameter '" + paramName + "' expects xs:boolean?, found " + head.getClass().getSimpleName());
    }

    private static String requireSingleString(Sequence seq, String paramName) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter '" + paramName + "' requires at most one xs:string");
        }
        Item head = seq.head();
        if (head instanceof StringValue || head instanceof UntypedAtomic) {
            return head.stringValue();
        }
        throw new XsltTypeError("XPTY0004",
                "Parameter '" + paramName + "' expects xs:string?, found " + head.getClass().getSimpleName());
    }

    private static String requireSingleDecimalString(Sequence seq, String paramName) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter '" + paramName + "' requires at most one xs:decimal");
        }
        Item head = seq.head();
        if (head instanceof DecimalValue || head instanceof IntegerItem) {
            return head.stringValue();
        }
        throw new XsltTypeError("XPTY0004",
                "Parameter '" + paramName + "' expects xs:decimal?, found " + head.getClass().getSimpleName());
    }

    private static String parseMethodValue(Sequence seq, String paramName) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter '" + paramName + "' requires at most one item");
        }
        Item head = seq.head();
        String method;
        if (head instanceof StringValue || head instanceof UntypedAtomic) {
            method = head.stringValue();
            if (!STANDARD_METHODS.contains(method)) {
                throw new XsltDynamicError("SEPM0016", "Invalid serialization " + paramName + ": " + method);
            }
            return method;
        }
        if (head instanceof QNameValue qv) {
            if (qv.namespaceUri() == null || qv.namespaceUri().isEmpty()) {
                method = qv.localName();
                if (!STANDARD_METHODS.contains(method)) {
                    throw new XsltDynamicError("SEPM0016", "Invalid serialization " + paramName + ": " + method);
                }
                return method;
            }
            return "Q{" + qv.namespaceUri() + "}" + qv.localName();
        }
        throw new XsltTypeError("XPTY0004",
                "Parameter '" + paramName + "' expects (xs:string | xs:QName)?, found " + head.getClass().getSimpleName());
    }

    private static String parseStandaloneValue(Sequence seq) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter 'standalone' requires at most one item");
        }
        Item head = seq.head();
        if (head instanceof BooleanValue bv) {
            return bv.asBoolean() ? "yes" : "no";
        }
        if (head instanceof StringValue || head instanceof UntypedAtomic) {
            String s = head.stringValue();
            if ("omit".equals(s) || "yes".equals(s) || "no".equals(s)) {
                return s;
            }
            throw new XsltDynamicError("SEPM0016", "Invalid standalone value: " + s);
        }
        throw new XsltTypeError("XPTY0004",
                "Parameter 'standalone' expects (xs:boolean | xs:string)?, found " + head.getClass().getSimpleName());
    }

    private static Set<String> requireQNameSet(Sequence seq, String paramName) {
        Set<String> result = new HashSet<>();
        SequenceIterator it = seq.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            if (!(item instanceof QNameValue qv)) {
                throw new XsltTypeError("XPTY0004",
                        "Parameter '" + paramName + "' expects xs:QName*, found " + item.getClass().getSimpleName());
            }
            String uri = qv.namespaceUri();
            if (uri == null || uri.isEmpty()) {
                result.add(qv.localName());
                result.add("Q{}" + qv.localName());
            } else {
                result.add("Q{" + uri + "}" + qv.localName());
            }
        }
        return result;
    }

    private static Map<String, String> parseCharacterMaps(Sequence seq) {
        if (seq.size() > 1) {
            throw new XsltTypeError("XPTY0004", "Parameter 'use-character-maps' requires at most one map");
        }
        Item head = seq.head();
        if (!(head instanceof MapItem charMap)) {
            throw new XsltTypeError("XPTY0004",
                    "Parameter 'use-character-maps' expects map(xs:string, xs:string)?, found "
                            + head.getClass().getSimpleName());
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<Item, Sequence> entry : charMap.asMap().entrySet()) {
            Item k = entry.getKey();
            if (!(k instanceof StringValue || k instanceof UntypedAtomic)) {
                throw new XsltTypeError("XPTY0004", "Character map key must be xs:string");
            }
            String keyStr = k.stringValue();
            if (keyStr.codePointCount(0, keyStr.length()) != 1) {
                throw new XsltDynamicError("SEPM0016",
                        "Character map key must be a single character, got: " + keyStr);
            }
            Sequence valSeq = entry.getValue();
            if (valSeq == null || valSeq.size() != 1) {
                throw new XsltTypeError("XPTY0004", "Character map value must be a single xs:string");
            }
            Item v = valSeq.head();
            if (!(v instanceof StringValue || v instanceof UntypedAtomic)) {
                throw new XsltTypeError("XPTY0004", "Character map value must be xs:string");
            }
            result.put(keyStr, v.stringValue());
        }
        return result;
    }
}

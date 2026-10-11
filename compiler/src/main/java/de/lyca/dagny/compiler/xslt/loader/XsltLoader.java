package de.lyca.dagny.compiler.xslt.loader;

import de.lyca.dagny.compiler.codegen.TextNodeCompiler;

import java.io.StringReader;
import java.io.StringWriter;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;

import de.lyca.dagny.compiler.xslt.loader.PackageRegistry;
import de.lyca.dagny.compiler.xslt.loader.PackageVersion;
import de.lyca.dagny.compiler.xslt.loader.VersionRanges;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import de.lyca.dagny.compiler.xslt.model.WhitespaceRule;
import de.lyca.dagny.compiler.xslt.model.AccumulatorDefinition;
import de.lyca.dagny.compiler.xslt.model.DecimalFormatDefinition;
import de.lyca.dagny.compiler.xslt.model.AccumulatorRule;

import de.lyca.dagny.compiler.codegen.BytecodeRuntimeHelper;

import de.lyca.dagny.compiler.xslt.eval.XPathEvaluator;
import de.lyca.dagny.runtime.nodestore.NodeStore;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.xdm.XdmCoercion;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.NumericOperations;

import de.lyca.dagny.runtime.error.XsltDynamicError;
import de.lyca.dagny.runtime.error.XsltException;
import de.lyca.dagny.runtime.error.XsltStaticError;
import de.lyca.dagny.runtime.error.StaticError;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.error.XPathException;
import de.lyca.dagny.runtime.error.SourceLocation;
import de.lyca.dagny.runtime.error.StructuredQName;
import org.xml.sax.Attributes;
import org.xml.sax.Locator;
import org.xml.sax.helpers.DefaultHandler;
import org.xml.sax.ext.LexicalHandler;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.XMLReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import de.lyca.dagny.runtime.error.XsltTypeError;
import de.lyca.dagny.compiler.type.SequenceTypeParser;
import de.lyca.dagny.runtime.type.SequenceType;

import de.lyca.dagny.compiler.xslt.model.ResultDocumentInstruction;

import de.lyca.dagny.compiler.xslt.model.CharacterMapDefinition;

import de.lyca.dagny.compiler.xslt.model.OutputDefinition;
import de.lyca.dagny.runtime.collation.CollationRegistry;

import de.lyca.dagny.compiler.xpath.XPathParser;
import de.lyca.dagny.compiler.xpath.ast.*;
import de.lyca.dagny.runtime.xdm.*;
import de.lyca.dagny.compiler.xslt.model.*;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

import javax.xml.transform.Source;
import javax.xml.transform.URIResolver;
import javax.xml.transform.stream.StreamSource;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.io.Reader;
import java.util.*;

/**
 * Loads and validates XSLT 3.0 stylesheets into the compiler's semantic model.
 */
public final class XsltLoader {
    public record RawModeDeclaration(
            String name,
            int importPrecedence,
            String onNoMatch,
            String onMultipleMatch,
            Boolean warningOnNoMatch,
            Boolean warningOnMultipleMatch,
            Boolean streamable,
            String visibility,
            String useAccumulators,
            Element element
    ) {}

    private static final Set<String> ALLOWED_PACKAGE_ATTRS = Set.of(
            "id", "name", "package-version", "version", "input-type-annotations",
            "declared-modes", "default-mode", "default-validation", "default-collation",
            "extension-element-prefixes", "exclude-result-prefixes", "expand-text",
            "use-when", "xpath-default-namespace"
    );

    private static final Set<String> STANDARD_ATTRIBUTES = Set.of(
            "default-collation", "default-mode", "default-validation",
            "exclude-result-prefixes", "expand-text", "extension-element-prefixes",
            "use-when", "version", "xpath-default-namespace"
    );

    private void validateAllowedAttributes(Element elem, Set<String> allowedAttrs) {
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs == null) return;
        for (int i = 0; i < attrs.getLength(); i++) {
            Attr attr = (Attr) attrs.item(i);
            String name = attr.getName();
            if (name.startsWith("xmlns") || "xmlns".equals(name)) {
                continue;
            }
            if (name.startsWith("xml:")) {
                continue;
            }
            String uri = attr.getNamespaceURI();
            String local = attr.getLocalName() != null ? attr.getLocalName() : name;
            if (XSLT_NS.equals(uri) || name.startsWith("xsl:")) {
                throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' in XSLT namespace is not allowed on element <" + elem.getNodeName() + ">");
            }
            if (uri == null || uri.isEmpty()) {
                if (!allowedAttrs.contains(local) && !STANDARD_ATTRIBUTES.contains(local)) {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + local + "' is not permitted on element <" + elem.getNodeName() + ">");
                    }
                }
            }
        }
    }


    public static final String XSLT_NS = "http://www.w3.org/1999/XSL/Transform";

    private URIResolver uriResolver;
    private final Map<String, Sequence> staticParameters = new HashMap<>();

    public void setStaticParameters(Map<String, Sequence> params) {
        this.staticParameters.clear();
        if (params != null) {
            this.staticParameters.putAll(params);
        }
    }
    private final ThreadLocal<List<NamespaceAliasDefinition>> currentAliases = ThreadLocal.withInitial(ArrayList::new);
    private final ThreadLocal<Integer> templateDepth = ThreadLocal.withInitial(() -> 0);
    private static final java.util.concurrent.atomic.AtomicInteger TEMPLATE_DECL_COUNTER = new java.util.concurrent.atomic.AtomicInteger(1);
    private final ThreadLocal<Map<String, String>> globalContextItemDeclaration = ThreadLocal.withInitial(HashMap::new);
    private final ThreadLocal<Deque<Set<String>>> usedPackagePrivateFunctions = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Set<String>>> usedPackagePrivateTemplates = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Set<String>>> usedPackagePrivateVariables = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Set<String>>> usedPackagePrivateAttributeSets = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Boolean>> declaredModesRequiredStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Set<String>>> declaredModeNamesStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Map<String, Element>>> declaredAccumulatorsStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<String>> defaultModeStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Boolean>> expandTextStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<String>> xpathDefaultNamespaceStack = ThreadLocal.withInitial(ArrayDeque::new);
    private static final AtomicInteger INSTRUCTION_ID_COUNTER = new AtomicInteger(1);
    private final ThreadLocal<Boolean> insideConditionalConstructor = ThreadLocal.withInitial(() -> false);
    private final ThreadLocal<Deque<String>> versionStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Boolean>> isPackageStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Deque<Map<String, String>>> namespaceStack = ThreadLocal.withInitial(ArrayDeque::new);
    private final ThreadLocal<Boolean> isSecondaryPackage = ThreadLocal.withInitial(() -> false);
    private final ThreadLocal<Deque<String>> baseUriStack = ThreadLocal.withInitial(ArrayDeque::new);

    private String currentBaseUri() {
        Deque<String> stack = baseUriStack.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    private Map<String, String> currentNamespaces() {
        Deque<Map<String, String>> stack = namespaceStack.get();
        return stack.isEmpty() ? Map.of() : stack.peek();
    }
    private final PackageRegistry packageRegistry = new PackageRegistry();
    private static final ThreadLocal<Set<String>> PACKAGE_LOADING_STACK = ThreadLocal.withInitial(HashSet::new);

    public void registerPackage(String uri, String version, Object source, String systemId) {
        packageRegistry.register(uri, version, source, systemId);
    }


    private boolean isCurrentPackage() {
        Deque<Boolean> stack = isPackageStack.get();
        return !stack.isEmpty() && stack.peek();
    }

    private String currentVersion() {
        Deque<String> stack = versionStack.get();
        return stack.isEmpty() ? "3.0" : stack.peek();
    }

    private void pushVersion(String version) {
        versionStack.get().push(version != null && !version.isBlank() ? version.trim() : currentVersion());
    }

    private void popVersion() {
        Deque<String> stack = versionStack.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    private boolean isForwardsCompatible() {
        return isForwardsCompatible(null);
    }

    private boolean isForwardsCompatible(Element elem) {
        String ver = elem != null ? extractVersion(elem) : null;
        if (ver == null) {
            ver = currentVersion();
        }
        try {
            return Double.parseDouble(ver) > 3.0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private final ThreadLocal<Deque<Set<String>>> extensionNamespacesStack = ThreadLocal.withInitial(ArrayDeque::new);

    private Set<String> currentExtensionNamespaces() {
        Deque<Set<String>> stack = extensionNamespacesStack.get();
        return stack.isEmpty() ? Set.of() : stack.peek();
    }

    private static final Set<String> RESERVED_EXTENSION_NAMESPACES = Set.of(
            XSLT_NS,
            "http://www.w3.org/2001/XMLSchema",
            "http://www.w3.org/2005/xpath-functions",
            "http://www.w3.org/2005/xpath-functions/math",
            "http://www.w3.org/2005/xpath-functions/map",
            "http://www.w3.org/2005/xpath-functions/array",
            "http://www.w3.org/XML/1998/namespace"
    );

    private static final Set<String> KNOWN_TOP_LEVEL_DECLARATIONS = Set.of(
            "import", "include", "use-package", "template", "variable", "param",
            "function", "mode", "attribute-set", "key", "output", "character-map",
            "strip-space", "preserve-space", "accumulator", "decimal-format",
            "import-schema", "expose"
    );

    private void pushExtensionPrefixes(Element elem) {
        String extPrefixes = null;
        if (elem.hasAttribute("extension-element-prefixes")) {
            extPrefixes = elem.getAttribute("extension-element-prefixes");
        } else if (elem.hasAttributeNS(XSLT_NS, "extension-element-prefixes")) {
            extPrefixes = elem.getAttributeNS(XSLT_NS, "extension-element-prefixes");
        } else if (elem.hasAttribute("xsl:extension-element-prefixes")) {
            extPrefixes = elem.getAttribute("xsl:extension-element-prefixes");
        }

        Set<String> current = currentExtensionNamespaces();
        if (extPrefixes == null || extPrefixes.isBlank()) {
            extensionNamespacesStack.get().push(current);
            return;
        }

        Set<String> next = new HashSet<>(current);
        String[] prefixes = extPrefixes.trim().split("\\s+");
        for (String prefix : prefixes) {
            String uri;
            if ("#default".equals(prefix)) {
                uri = elem.lookupNamespaceURI(null);
            } else {
                uri = elem.lookupNamespaceURI(prefix);
            }
            if (uri == null) {
                throw new XsltStaticError("XTSE0020", "Undeclared prefix in extension-element-prefixes: " + prefix);
            }
            if (RESERVED_EXTENSION_NAMESPACES.contains(uri)) {
                throw new XsltStaticError("XTSE0800", "Reserved namespace cannot be used as an extension namespace: " + uri);
            }
            next.add(uri);
        }
        extensionNamespacesStack.get().push(next);
    }

    private void popExtensionPrefixes() {
        Deque<Set<String>> stack = extensionNamespacesStack.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    private String extractVersion(Element elem) {
        if (XSLT_NS.equals(elem.getNamespaceURI())) {
            if (elem.hasAttribute("version")) {
                return elem.getAttribute("version").trim();
            }
        } else {
            if (elem.hasAttributeNS(XSLT_NS, "version")) {
                return elem.getAttributeNS(XSLT_NS, "version").trim();
            } else if (elem.hasAttribute("xsl:version")) {
                return elem.getAttribute("xsl:version").trim();
            } else if (elem.hasAttribute("version")) {
                return elem.getAttribute("version").trim();
            }
        }
        return null;
    }

    private String currentXpathDefaultNamespace() {
        Deque<String> stack = xpathDefaultNamespaceStack.get();
        if (stack.isEmpty()) return null;
        String val = stack.peek();
        return (val == null || val.isEmpty()) ? null : val;
    }

    private void pushXpathDefaultNamespace(String ns) {
        xpathDefaultNamespaceStack.get().push(ns != null ? ns : "");
    }

    private void popXpathDefaultNamespace() {
        xpathDefaultNamespaceStack.get().pop();
    }

    private String extractXpathDefaultNamespace(Element elem) {
        if (XSLT_NS.equals(elem.getNamespaceURI())) {
            if (elem.hasAttribute("xpath-default-namespace")) {
                return elem.getAttribute("xpath-default-namespace").trim();
            }
        } else {
            if (elem.hasAttributeNS(XSLT_NS, "xpath-default-namespace")) {
                return elem.getAttributeNS(XSLT_NS, "xpath-default-namespace").trim();
            } else if (elem.hasAttribute("xsl:xpath-default-namespace")) {
                return elem.getAttribute("xsl:xpath-default-namespace").trim();
            } else if (elem.hasAttribute("xpath-default-namespace")) {
                return elem.getAttribute("xpath-default-namespace").trim();
            }
        }
        return null;
    }

    private XPathNode parseXPath(String expr) {
        return parseXPath(expr, currentXpathDefaultNamespace());
    }

    private XPathNode parseXPath(String expr, String defaultNs) {
        if (expr == null || expr.trim().isEmpty()) return null;
        return XPathParser.parse(expr, defaultNs, currentNamespaces());
    }

    private XPathNode parseXPathWithContext(String expr, Element elem) {
        if (expr == null || expr.trim().isEmpty()) return null;
        return XPathParser.parse(expr, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
    }

    private SequenceType parseSequenceType(String asStr, Element elem) {
        if (asStr == null || asStr.isBlank()) {
            return null;
        }
        java.util.function.Function<String, String> resolver = prefix -> {
            if (prefix == null || prefix.isEmpty()) {
                return currentXpathDefaultNamespace();
            }
            return elem != null ? elem.lookupNamespaceURI(prefix) : null;
        };
        return SequenceTypeParser.parse(asStr, resolver);
    }

    private static boolean isAbsentExpression(String expr) {
        if (expr == null || expr.isEmpty()) return true;
        int len = expr.length();
        int commentDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < len; i++) {
            char ch = expr.charAt(i);
            char next = (i + 1 < len) ? expr.charAt(i + 1) : '\0';

            if (commentDepth > 0) {
                if (ch == '(' && next == ':') {
                    commentDepth++;
                    i++;
                } else if (ch == ':' && next == ')') {
                    commentDepth--;
                    i++;
                }
                continue;
            }

            if (inSingleQuote) {
                if (ch == '\'') {
                    if (next == '\'') i++;
                    else inSingleQuote = false;
                }
                return false;
            } else if (inDoubleQuote) {
                if (ch == '"') {
                    if (next == '"') i++;
                    else inDoubleQuote = false;
                }
                return false;
            } else if (ch == '\'') {
                inSingleQuote = true;
                return false;
            } else if (ch == '"') {
                inDoubleQuote = true;
                return false;
            } else if (ch == '(' && next == ':') {
                commentDepth++;
                i++;
            } else if (!Character.isWhitespace(ch)) {
                return false;
            }
        }
        return commentDepth == 0;
    }

    private static void stripCommentsAndPIs(Node node) {
        Node child = node.getFirstChild();
        while (child != null) {
            Node next = child.getNextSibling();
            short type = child.getNodeType();
            if (type == Node.COMMENT_NODE || type == Node.PROCESSING_INSTRUCTION_NODE) {
                node.removeChild(child);
            } else if (type == Node.ELEMENT_NODE) {
                stripCommentsAndPIs(child);
            }
            child = next;
        }
    }

    private String extractExpandText(Element elem) {
        if (elem == null) return null;
        boolean isXslt = XSLT_NS.equals(elem.getNamespaceURI());
        if (isXslt) {
            if (elem.hasAttribute("expand-text")) {
                return elem.getAttribute("expand-text").trim();
            }
        }
        if (elem.hasAttributeNS(XSLT_NS, "expand-text")) {
            return elem.getAttributeNS(XSLT_NS, "expand-text").trim();
        }
        if (elem.hasAttribute("xsl:expand-text")) {
            return elem.getAttribute("xsl:expand-text").trim();
        }
        return null;
    }

    private boolean parseExpandTextValue(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid value for [xsl:]expand-text: " + val);
        }
    }

    private void expandTvtInto(Node node, String raw, List<XsltInstruction> instructions, boolean doe) {
        if (raw == null || raw.isEmpty()) return;
        int len = raw.length();
        int i = 0;
        StringBuilder currentText = new StringBuilder();

        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{') {
                if (i + 1 < len && raw.charAt(i + 1) == '{') {
                    currentText.append('{');
                    i += 2;
                } else {
                    if (!currentText.isEmpty()) {
                        instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                             : new LiteralText(currentText.toString(), isPreserveSpace(node)));
                        currentText.setLength(0);
                    }
                    int depth = 1;
                    int close = -1;
                    boolean inSingleQuote = false;
                    boolean inDoubleQuote = false;
                    int commentDepth = 0;
                    for (int j = i + 1; j < len; j++) {
                        char ch = raw.charAt(j);
                        char next = (j + 1 < len) ? raw.charAt(j + 1) : '\0';
                    
                        if (commentDepth > 0) {
                            if (ch == '(' && next == ':') {
                                commentDepth++;
                                j++;
                            } else if (ch == ':' && next == ')') {
                                commentDepth--;
                                j++;
                            }
                            continue;
                        }
                    
                        if (inSingleQuote) {
                            if (ch == '\'') {
                                if (next == '\'') {
                                    j++;
                                } else {
                                    inSingleQuote = false;
                                }
                            }
                        } else if (inDoubleQuote) {
                            if (ch == '"') {
                                if (next == '"') {
                                    j++;
                                } else {
                                    inDoubleQuote = false;
                                }
                            }
                        } else if (ch == '\'') {
                            inSingleQuote = true;
                        } else if (ch == '"') {
                            inDoubleQuote = true;
                        } else if (ch == '(' && next == ':') {
                            commentDepth++;
                            j++;
                        } else if (ch == '{') {
                            depth++;
                        } else if (ch == '}') {
                            depth--;
                            if (depth == 0) {
                                close = j;
                                break;
                            }
                        }
                    }
                    if (close == -1 || commentDepth > 0) {
                        if (node != null) {
                            Node sib = node.getNextSibling();
                            while (sib != null) {
                                if (sib.getNodeType() == Node.ELEMENT_NODE) {
                                    throw new XsltStaticError("XTSE0350", "Elements are not allowed inside text value templates: " + raw);
                                }
                                sib = sib.getNextSibling();
                            }
                        }
                        throw new XsltStaticError("XTSE0020", "Unclosed '{' in text value template: " + raw);
                    }

                    String expr = raw.substring(i + 1, close).trim();
                    if (isAbsentExpression(expr)) {
                        // Empty or comment-only TVT expression evaluates to empty sequence (produces no text)
                    } else {
                        XPathNode ast;
                        try {
                            ast = parseXPath(expr, currentXpathDefaultNamespace());
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0350", "Invalid XPath expression in text value template: " + expr, e);
                        }
                        instructions.add(new ValueOfInstruction(expr, ast, doe, " ", List.of(), null, currentBaseUri()));
                    }
                    i = close + 1;
                }
            } else if (c == '}') {
                if (i + 1 < len && raw.charAt(i + 1) == '}') {
                    currentText.append('}');
                    i += 2;
                } else {
                    throw new XsltStaticError("XTSE0020", "Unmatched '}' in text value template: " + raw);
                }
            } else {
                currentText.append(c);
                i++;
            }
        }
        if (!currentText.isEmpty()) {
            instructions.add(doe ? new TextInstruction(currentText.toString(), true)
                                 : new LiteralText(currentText.toString(), isPreserveSpace(node)));
        }
    }

    private void addTextNode(Node node, List<XsltInstruction> instructions) {
        String text = node.getNodeValue();
        if (!text.isBlank() || isPreserveSpace(node)) {
            if (node.getNodeType() == Node.TEXT_NODE && Boolean.TRUE.equals(expandTextStack.get().peek())) {
                expandTvtInto(node, text, instructions, false);
            } else {
                instructions.add(new LiteralText(text));
            }
        }
    }

    private static boolean isPreserveSpace(Node node) {
        Node curr = node;
        while (curr != null) {
            if (curr instanceof Element el) {
                if (el.hasAttribute("xml:space")) {
                    return "preserve".equals(el.getAttribute("xml:space"));
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

    private boolean parseDisableOutputEscaping(String val) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid value for disable-output-escaping: " + val);
        }
    }

    private void parseTextInto(Element elem, List<XsltInstruction> instructions) {
        validateAllowedAttributes(elem, Set.of("disable-output-escaping"));
        NodeList textChildren = elem.getChildNodes();
        for (int i = 0; i < textChildren.getLength(); i++) {
            if (textChildren.item(i).getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "Element <" + textChildren.item(i).getNodeName() + "> is not permitted inside xsl:text");
            }
        }
        boolean doe = false;
        if (elem.hasAttribute("disable-output-escaping")) {
            String val = elem.getAttribute("disable-output-escaping").trim();
            doe = parseDisableOutputEscaping(val);
        }

        boolean expandText = Boolean.TRUE.equals(expandTextStack.get().peek());
        if (elem.hasAttribute("expand-text")) {
            String val = elem.getAttribute("expand-text").trim();
            expandText = parseExpandTextValue(val);
        } else if (elem.hasAttributeNS(XSLT_NS, "expand-text")) {
            String val = elem.getAttributeNS(XSLT_NS, "expand-text").trim();
            expandText = parseExpandTextValue(val);
        } else if (elem.hasAttribute("xsl:expand-text")) {
            String val = elem.getAttribute("xsl:expand-text").trim();
            expandText = parseExpandTextValue(val);
        }

        String content = elem.getTextContent();
        if (expandText) {
            expandTvtInto(elem, content, instructions, doe);
        } else {
            instructions.add(new TextInstruction(content, doe));
        }
    }

    public void setURIResolver(URIResolver uriResolver) {
        this.uriResolver = uriResolver;
    }

    public URIResolver getURIResolver() {
        return this.uriResolver;
    }

    public Stylesheet load(Reader reader) throws Exception {
        return load(new InputSource(reader), null);
    }

    public Stylesheet load(Reader reader, String systemId) throws Exception {
        InputSource is = new InputSource(reader);
        is.setSystemId(systemId);
        return load(is, systemId);
    }

    public Stylesheet load(InputStream inputStream) throws Exception {
        return load(new InputSource(inputStream), null);
    }

    public Stylesheet load(InputStream inputStream, String systemId) throws Exception {
        InputSource is = new InputSource(inputStream);
        is.setSystemId(systemId);
        return load(is, systemId);
    }

    public Stylesheet load(InputSource source) throws Exception {
        return load(source, source.getSystemId());
    }

    public Stylesheet load(InputSource source, String systemId) throws Exception {
        Set<String> visitedUris = new HashSet<>();
        AtomicInteger precedenceCounter = new AtomicInteger(0);
        globalContextItemDeclaration.get().clear();
        List<RawModeDeclaration> allRawModes = new ArrayList<>();
        Stylesheet sheet = loadInternal(source, systemId, visitedUris, precedenceCounter, allRawModes, false);
        return sheet;
    }

    private Stylesheet loadInternal(InputSource source, String systemId, Set<String> visitedUris, AtomicInteger precedenceCounter, List<RawModeDeclaration> allRawModes, boolean isImported) throws Exception {
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source.getSystemId() != null ? source.getSystemId() : "");
        if (!canonicalUri.isEmpty()) {
            if (!visitedUris.add(canonicalUri)) {
                throw new IllegalArgumentException("XTSE0210: Circular xsl:import or xsl:include detected: " + canonicalUri);
            }
        }
        baseUriStack.get().push(canonicalUri);

        Document doc;
        try {
            doc = parseDocumentWithLocation(source, canonicalUri);
            stripCommentsAndPIs(doc);
            doc.normalize();
        } catch (Exception e) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", "Failed to parse imported stylesheet: " + e.getMessage(), e);
            }
            throw e;
        }

        Element root = doc.getDocumentElement();
        String rootXmlBase = root.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (rootXmlBase == null || rootXmlBase.isEmpty()) {
            rootXmlBase = root.getAttribute("xml:base");
        }
        if (rootXmlBase != null && !rootXmlBase.isEmpty()) {
            canonicalUri = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(canonicalUri, rootXmlBase);
            if (!baseUriStack.get().isEmpty()) {
                baseUriStack.get().pop();
            }
            baseUriStack.get().push(canonicalUri);
        }
        if (!XSLT_NS.equals(root.getNamespaceURI()) ||
                (!"stylesheet".equals(root.getLocalName()) && !"transform".equals(root.getLocalName()) && !"package".equals(root.getLocalName()))) {
            if (isImported) {
                throw new XsltStaticError("XTSE0165", "Imported document root element must be <xsl:stylesheet> or <xsl:transform>");
            }
            String xslVersion = root.getAttributeNS(XSLT_NS, "version");
            if (xslVersion.isEmpty()) {
                xslVersion = root.getAttribute("xsl:version");
            }
            if (!xslVersion.isEmpty()) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                DocumentBuilder builder = factory.newDocumentBuilder();
                Document newDoc = builder.newDocument();
                Element newRoot = newDoc.createElementNS(XSLT_NS, "xsl:stylesheet");
                newRoot.setAttribute("version", xslVersion);
                if (root.hasAttributeNS(XSLT_NS, "expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttributeNS(XSLT_NS, "expand-text"));
                } else if (root.hasAttribute("xsl:expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttribute("xsl:expand-text"));
                } else if (root.hasAttribute("expand-text")) {
                    newRoot.setAttribute("expand-text", root.getAttribute("expand-text"));
                }
                Element tmpl = newDoc.createElementNS(XSLT_NS, "xsl:template");
                tmpl.setAttribute("match", "/");
                Node importedRoot = newDoc.importNode(root, true);
                tmpl.appendChild(importedRoot);
                newRoot.appendChild(tmpl);
                newDoc.appendChild(newRoot);
                doc = newDoc;
                root = newRoot;
            } else {
                throw new XsltStaticError("XTSE0150", "Simplified stylesheet module must have an xsl:version attribute");
            }
        }

        String version = root.getAttribute("version");
        if (version.isEmpty()) {
            version = root.getAttributeNS(XSLT_NS, "version");
        }
        if (version.isEmpty()) {
            version = root.getAttribute("xsl:version");
        }
        if (version.isEmpty() && XSLT_NS.equals(root.getNamespaceURI())) {
            throw new XsltStaticError("XTSE0010", "Stylesheet root element must have a 'version' attribute");
        }
        if (version.isEmpty()) {
            version = "3.0";
        } else {
            try {
                Double.parseDouble(version);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0110", "Invalid version attribute value: " + version);
            }
        }
        pushVersion(version);
        pushExtensionPrefixes(root);

        Map<String, Sequence> staticVars = new HashMap<>(staticParameters);
        FlatNodeStore dummyStore = loadDomToStore(root.getOwnerDocument());
        BytecodeRuntimeHelper.setCurrentStylesheetStore(dummyStore);
        preprocessStylesheet(root, staticVars, dummyStore);

        boolean rootExpand = false;
        if (root.hasAttribute("expand-text")) {
            rootExpand = parseExpandTextValue(root.getAttribute("expand-text").trim());
        } else if (root.hasAttributeNS(XSLT_NS, "expand-text")) {
            rootExpand = parseExpandTextValue(root.getAttributeNS(XSLT_NS, "expand-text").trim());
        } else if (root.hasAttribute("xsl:expand-text")) {
            rootExpand = parseExpandTextValue(root.getAttribute("xsl:expand-text").trim());
        }
        expandTextStack.get().push(rootExpand);
        String rootXpathNs = extractXpathDefaultNamespace(root);
        pushXpathDefaultNamespace(rootXpathNs);
        getInScopeDefaultCollation(root);
        try {

        Map<String, String> namespaces = new HashMap<>();
        NamedNodeMap rootAttrs = root.getAttributes();
        for (int i = 0; i < rootAttrs.getLength(); i++) {
            Node attr = rootAttrs.item(i);
            if (attr.getNodeName().startsWith("xmlns:")) {
                namespaces.put(attr.getLocalName(), attr.getNodeValue());
            } else if ("xmlns".equals(attr.getNodeName())) {
                namespaces.put("", attr.getNodeValue());
            }
        }

        namespaceStack.get().push(namespaces);
        boolean isPackage = "package".equals(root.getLocalName());
        if (isImported && isPackage) {
            throw new XsltStaticError("XTSE0165", "Cannot import a package module (root element is <xsl:package>)");
        }
        isPackageStack.get().push(isPackage);
        if (!isPackage && root.hasAttribute("package-version")) {
            if (!isForwardsCompatible(root)) {
                throw new XsltStaticError("XTSE0090", "package-version attribute is not allowed on <xsl:" + root.getLocalName() + ">");
            }
        }
        if (isPackage) {
            NamedNodeMap pkgAttrs = root.getAttributes();
            for (int i = 0; i < pkgAttrs.getLength(); i++) {
                Node attr = pkgAttrs.item(i);
                String attrName = attr.getNodeName();
                String uri = attr.getNamespaceURI();
                String local = attr.getLocalName();
                if (attrName.startsWith("xmlns") || "xmlns".equals(attrName)) continue;
                if (XSLT_NS.equals(uri) || attrName.startsWith("xsl:")) {
                    throw new XsltStaticError("XTSE0090", "Attribute in XSLT namespace not allowed on xsl:package: " + attrName);
                }
                if (uri == null || uri.isEmpty()) {
                    if (!ALLOWED_PACKAGE_ATTRS.contains(local != null ? local : attrName)) {
                        throw new XsltStaticError("XTSE0090", "Attribute not allowed on xsl:package: " + attrName);
                    }
                }
            }
            if (root.hasAttribute("name")) {
                String pkgName = root.getAttribute("name");
                if (!pkgName.isEmpty() && !isValidURI(pkgName)) {
                    throw new XsltStaticError("XTSE0020", "Invalid URI in package name: " + pkgName);
                }
            }
            if (root.hasAttribute("package-version")) {
                String pv = root.getAttribute("package-version");
                validatePackageVersion(pv);
            }
        } else {
            validateAllowedAttributes(root, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"));
        }
        boolean isDeclaredModesRequired = isPackage;
        if (root.hasAttribute("declared-modes")) {
            String dm = root.getAttribute("declared-modes").trim();
            if (!isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        declaredModesRequiredStack.get().push(isDeclaredModesRequired);
        Set<String> declaredModeNames = new HashSet<>();
        declaredModeNamesStack.get().push(declaredModeNames);

        String defaultMode = root.hasAttribute("default-mode")
                ? root.getAttribute("default-mode").trim()
                : (root.hasAttributeNS(XSLT_NS, "default-mode")
                        ? root.getAttributeNS(XSLT_NS, "default-mode").trim()
                        : "#default");
        if (root.hasAttribute("default-mode") || root.hasAttributeNS(XSLT_NS, "default-mode")) {
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", "invalid default-mode: " + defaultMode);
            } else if (!"#default".equals(defaultMode)) {
                defaultMode = resolveQName(root, defaultMode);
            }
        }

        defaultModeStack.get().push(defaultMode);

        List<Element> importElements = new ArrayList<>();
        List<Element> otherElements = new ArrayList<>();
        boolean seenNonImport = false;

        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            Element elem = (Element) child;
            if (XSLT_NS.equals(elem.getNamespaceURI())) {
                String localName = elem.getLocalName();
                if ("import".equals(localName)) {
                    if (seenNonImport && Double.parseDouble(currentVersion()) < 3.0) {
                        throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    importElements.add(elem);
                } else {
                    if (!isStaticVariableOrParam(elem)) {
                        seenNonImport = true;
                    }
                    otherElements.add(elem);
                }
            } else {
                seenNonImport = true;
                otherElements.add(elem);
            }
        }

        usedPackagePrivateFunctions.get().push(new HashSet<>());
        usedPackagePrivateTemplates.get().push(new HashSet<>());
        usedPackagePrivateVariables.get().push(new HashSet<>());
        usedPackagePrivateAttributeSets.get().push(new HashSet<>());

        List<TemplateRule> templates = new ArrayList<>();
        List<VariableInstruction> globalVariables = new ArrayList<>();
        List<FunctionDefinition> functions = new ArrayList<>();
        Set<String> declaredFunctionKeys = new HashSet<>();
        List<ModeDeclaration> modes = new ArrayList<>();
        List<AttributeSetDefinition> attributeSets = new ArrayList<>();
        List<KeyDefinition> keys = new ArrayList<>();
        List<NamespaceAliasDefinition> namespaceAliases = new ArrayList<>();
        List<OutputDefinition> outputs = new ArrayList<>();
        List<CharacterMapDefinition> characterMaps = new ArrayList<>();
        List<WhitespaceRule> whitespaceRules = new ArrayList<>();
        List<AccumulatorDefinition> accumulators = new ArrayList<>();
        List<DecimalFormatDefinition> decimalFormats = new ArrayList<>();
        Map<String, Element> declaredAccumulators = new HashMap<>();
        declaredAccumulatorsStack.get().push(declaredAccumulators);
        List<ExposeDeclaration> exposeDeclarations = new ArrayList<>();
        int declarationOrder = 0;
        int globalContextItemCount = 0;
        currentAliases.get().clear();
        Map<String, ModeDeclaration> declaredModes = new HashMap<>();

        Set<String> declaredFunctions = new HashSet<>();
        Set<String> declaredTemplates = new HashSet<>();
        Set<String> declaredVariables = new HashSet<>();
        Set<String> declaredParamNames = new HashSet<>();
        List<XsltInstruction> localModuleInstructions = new ArrayList<>();
        Set<String> declaredAttributeSets = new HashSet<>();
        Set<String> acceptedFunctions = new HashSet<>();
        Set<String> acceptedTemplates = new HashSet<>();
        Set<String> acceptedVariables = new HashSet<>();
        Set<String> acceptedAttributeSets = new HashSet<>();
        Set<String> acceptedModeNames = new HashSet<>();

        if (isImported) {
            for (Element elem : otherElements) {
                if (XSLT_NS.equals(elem.getNamespaceURI()) && "use-package".equals(elem.getLocalName())) {
                    throw new XsltStaticError("XTSE3008", "xsl:use-package cannot appear in an imported stylesheet module");
                }
            }
        }

        // 1. Process imports in post-order precedence assignment
        int minImportPrecedence = precedenceCounter.get() + 1;
        for (Element importElem : importElements) {
            validateAllowedAttributes(importElem, Set.of("href"));
            String href = importElem.getAttribute("href").trim();
            if (href.isEmpty()) {
                throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:import");
            }
            InputSource importSource = resolveSource(href, canonicalUri);
            Stylesheet imported = loadInternal(importSource, importSource.getSystemId(), visitedUris, precedenceCounter, allRawModes, true);

            namespaces.putAll(imported.namespaces());
            templates.addAll(imported.templates());
            globalVariables.addAll(imported.globalVariables());
            functions.addAll(imported.functions());
            attributeSets.addAll(imported.attributeSets());
            keys.addAll(imported.keys());
            namespaceAliases.addAll(imported.namespaceAliases());
            outputs.addAll(imported.outputs());
            characterMaps.addAll(imported.characterMaps());
            whitespaceRules.addAll(imported.whitespaceRules());
            currentAliases.get().addAll(imported.namespaceAliases());
            accumulators.addAll(imported.accumulators());
            decimalFormats.addAll(imported.decimalFormats());
            for (AccumulatorDefinition ad : imported.accumulators()) {
                declaredAccumulators.put(ad.qnameKey(), null);
                declaredAccumulators.put(ad.name(), null);
            }
            for (RawModeDeclaration rmd : allRawModes) {
                declaredModeNamesStack.get().peek().add(rmd.name());
            }
        }

        // 1b. Pre-process includes to load all imports from included stylesheets before assigning this module's precedence
        Map<String, Document> parsedIncludeDocs = new HashMap<>();
        List<Stylesheet> includedImports = new ArrayList<>();
        Set<String> visitedIncludes = new HashSet<>();
        for (Element elem : otherElements) {
            if (XSLT_NS.equals(elem.getNamespaceURI()) && "include".equals(elem.getLocalName())) {
                preloadIncludedImports(elem, canonicalUri, visitedIncludes, visitedUris, precedenceCounter, allRawModes, parsedIncludeDocs, includedImports);
            }
        }
        for (Stylesheet imported : includedImports) {
            namespaces.putAll(imported.namespaces());
            templates.addAll(imported.templates());
            globalVariables.addAll(imported.globalVariables());
            functions.addAll(imported.functions());
            attributeSets.addAll(imported.attributeSets());
            keys.addAll(imported.keys());
            namespaceAliases.addAll(imported.namespaceAliases());
            outputs.addAll(imported.outputs());
            characterMaps.addAll(imported.characterMaps());
            whitespaceRules.addAll(imported.whitespaceRules());
            currentAliases.get().addAll(imported.namespaceAliases());
            accumulators.addAll(imported.accumulators());
            decimalFormats.addAll(imported.decimalFormats());
            for (AccumulatorDefinition ad : imported.accumulators()) {
                declaredAccumulators.put(ad.qnameKey(), null);
                declaredAccumulators.put(ad.name(), null);
            }
            for (RawModeDeclaration rmd : allRawModes) {
                declaredModeNamesStack.get().peek().add(rmd.name());
            }
        }

        // 2. Precedence for this stylesheet level
        int thisPrecedence = precedenceCounter.incrementAndGet();
        if (importElements.isEmpty() && includedImports.isEmpty()) {
            minImportPrecedence = thisPrecedence;
        }

        // Pass 1: collect all modes from includes and mode declarations
        for (Element elem : otherElements) {
            if (XSLT_NS.equals(elem.getNamespaceURI())) {
                String localName = elem.getLocalName();
                if ("include".equals(localName)) {
                    validateAllowedAttributes(elem, Set.of("href"));
                    String href = elem.getAttribute("href").trim();
                    if (href.isEmpty()) {
                        throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:include");
                    }
                    InputSource incSource = resolveSource(href, currentBaseUri());
                    Stylesheet included = loadIncluded(incSource, incSource.getSystemId(), visitedUris, thisPrecedence, minImportPrecedence, allRawModes,
                            declaredFunctions, declaredTemplates, declaredVariables, declaredAttributeSets,
                            acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets, acceptedModeNames, parsedIncludeDocs);
                    namespaces.putAll(included.namespaces());
                    templates.addAll(included.templates());
                    globalVariables.addAll(included.globalVariables());
                    functions.addAll(included.functions());
                    attributeSets.addAll(included.attributeSets());
                    keys.addAll(included.keys());
                    namespaceAliases.addAll(included.namespaceAliases());
                    outputs.addAll(included.outputs());
                    characterMaps.addAll(included.characterMaps());
                    whitespaceRules.addAll(included.whitespaceRules());
                    accumulators.addAll(included.accumulators());
                    decimalFormats.addAll(included.decimalFormats());
                    for (AccumulatorDefinition ad : included.accumulators()) {
                        declaredAccumulators.put(ad.qnameKey(), null);
                        declaredAccumulators.put(ad.name(), null);
                    }
                    for (RawModeDeclaration rmd : allRawModes) {
                        declaredModeNamesStack.get().peek().add(rmd.name());
                    }
                } else if ("accumulator".equals(localName)) {
                    AccumulatorDefinition accDef = parseAccumulator(elem, thisPrecedence);
                    declaredAccumulators.put(accDef.qnameKey(), elem);
                    declaredAccumulators.put(accDef.name(), elem);
                    accumulators.add(accDef);
                } else if ("mode".equals(localName)) {
                    RawModeDeclaration rawMode = parseRawMode(elem, thisPrecedence);
                    allRawModes.add(rawMode);
                    declaredModeNamesStack.get().peek().add(rawMode.name());
                    declaredModeNames.add(rawMode.name());
                }
            }
        }

        // Pass 2: Process all other top-level elements
        for (Element elem : otherElements) {
            if (XSLT_NS.equals(elem.getNamespaceURI())) {
                String localName = elem.getLocalName();
                if ("include".equals(localName) || "mode".equals(localName) || "accumulator".equals(localName)) {
                    // Already processed in Pass 1
                    continue;
                } else if ("use-package".equals(localName)) {
                    processUsePackage(elem, defaultMode, thisPrecedence, minImportPrecedence,
                            templates, globalVariables, functions, attributeSets, modes, canonicalUri, declaredFunctionKeys,
                            acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets, acceptedModeNames,
                            declaredFunctions, declaredTemplates, declaredVariables, declaredAttributeSets, declaredModeNames);
                } else if ("global-context-item".equals(localName)) {
                    globalContextItemCount++;
                    if (globalContextItemCount > 1) {
                        throw new XsltStaticError("XTSE3087", "More than one xsl:global-context-item declaration in stylesheet module");
                    }
                    String use = elem.hasAttribute("use") ? elem.getAttribute("use").trim() : "absent";
                    if (!use.isEmpty() && !Set.of("required", "optional", "absent").contains(use)) {
                        throw new XsltStaticError("XTSE0020", "Invalid use attribute on xsl:global-context-item: " + use);
                    }
                    String as = elem.getAttribute("as").trim();
                    if (elem.hasAttribute("as") && as.isEmpty()) {
                        throw new XsltStaticError("XTSE0020", "as attribute on xsl:global-context-item cannot be empty");
                    }
                    if ("absent".equals(use) && elem.hasAttribute("as")) {
                        throw new XsltStaticError("XTSE3089", "as attribute is not allowed when use absent on xsl:global-context-item");
                    }
                    Map<String, String> gciMap = globalContextItemDeclaration.get();
                    if (gciMap.containsKey("use")) {
                        String prevUse = gciMap.get("use");
                        String prevAs = gciMap.getOrDefault("as", "");
                        if (!prevUse.equals(use) || !prevAs.replaceAll("\s+", "").equals(as.replaceAll("\s+", ""))) {
                            throw new XsltStaticError("XTSE3087", "Inconsistent xsl:global-context-item declarations across modules");
                        }
                    } else {
                        gciMap.put("use", use);
                        gciMap.put("as", as);
                    }
                } else if ("expose".equals(localName)) {
                    if (!isPackage) {
                        throw new XsltStaticError("XTSE0010", "xsl:expose is only allowed within xsl:package");
                    }
                    NamedNodeMap expAttrs = elem.getAttributes();
                    for (int a = 0; a < expAttrs.getLength(); a++) {
                        Node at = expAttrs.item(a);
                        String atName = at.getNodeName();
                        if (!atName.startsWith("xmlns") && !atName.startsWith("xml:")) {
                            if (!"component".equals(atName) && !"names".equals(atName) && !"visibility".equals(atName) && !"version".equals(atName) && !isForwardsCompatible(elem)) {
                                throw new XsltStaticError("XTSE0090", "Attribute '" + atName + "' not allowed on xsl:expose");
                            }
                        }
                    }
                    if (!elem.hasAttribute("component")) {
                        throw new XsltStaticError("XTSE0020", "xsl:expose requires component attribute");
                    }
                    String comp = elem.getAttribute("component").trim();
                    if (!Set.of("template", "function", "variable", "attribute-set", "mode", "*").contains(comp)) {
                        throw new XsltStaticError("XTSE0020", "Invalid component in xsl:expose: " + comp);
                    }
                    if (!elem.hasAttribute("visibility")) {
                        throw new XsltStaticError("XTSE0020", "xsl:expose requires visibility attribute");
                    }
                    String vis = elem.getAttribute("visibility").trim();
                    if (!Set.of("public", "private", "final", "abstract").contains(vis)) {
                        throw new XsltStaticError("XTSE0020", "Invalid visibility in xsl:expose: " + vis);
                    }
                    if ("mode".equals(comp) && "abstract".equals(vis)) {
                        throw new XsltStaticError("XTSE3025", "component '" + comp + "' cannot have visibility='abstract' in xsl:expose");
                    }
                    if ("mode".equals(comp) && !Set.of("public", "private", "final").contains(vis)) {
                        throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='" + vis + "' in xsl:expose");
                    }
                    if (!elem.hasAttribute("names")) {
                        throw new XsltStaticError("XTSE0020", "names attribute missing in xsl:expose");
                    }
                    String namesStr = elem.getAttribute("names").trim();
                    if (namesStr.isEmpty()) {
                        throw new XsltStaticError("XTSE0020", "names attribute missing or empty in xsl:expose");
                    }
                    if (namesStr.contains("#unnamed")) {
                        throw new XsltStaticError("XTSE0020", "Invalid name in xsl:expose: #unnamed");
                    }
                    String[] rawTokens = namesStr.split("\\s+");
                    List<String> tokens = new ArrayList<>();
                    for (String tok : rawTokens) {
                        if (tok.isEmpty()) continue;
                        if ("*".equals(comp) && !tok.contains("*")) {
                            throw new XsltStaticError("XTSE3022", "xsl:expose with component='*' requires wildcard in each token of names attribute: " + tok);
                        }
                        if (tok.contains(":")) {
                            String prefix = tok.substring(0, tok.indexOf(':'));
                            if (!"*".equals(prefix) && !tok.startsWith("Q{")) {
                                String uri = elem.lookupNamespaceURI(prefix);
                                if (uri == null) {
                                    throw new XsltStaticError("XTSE0020", "Undeclared prefix in xsl:expose names: " + prefix);
                                }
                            }
                        }
                        if ("template".equals(comp) && tok.contains("#")) {
                            throw new XsltStaticError("XTSE3020", "Template name in xsl:expose must not specify arity: " + tok);
                        }

                        if (!"function".equals(comp) && !"*".equals(comp) && tok.contains("#")) {
                            throw new XsltStaticError("XTSE3020", "Arity is not allowed for component '" + comp + "': " + tok);
                        }
                        tokens.add(tok);
                    }
                    exposeDeclarations.add(new ExposeDeclaration(comp, tokens, vis));
                } else if ("stylesheet".equals(localName) || "transform".equals(localName)) {
                    if (isPackage) {
                        throw new XsltStaticError("XTSE0010", "xsl:" + localName + " is not allowed inside xsl:package");
                    }
                } else if ("template".equals(localName)) {
                    if (elem.hasAttribute("name")) {
                        String tName = resolveQName(elem, elem.getAttribute("name").trim());
                        if (acceptedTemplates.contains(tName)) {
                            throw new XsltStaticError("XTSE3050", "Declared template collides with accepted template from used package: " + tName);
                        }
                        declaredTemplates.add(tName);
                    }
                    if (elem.hasAttribute("mode")) {
                        String modeAttr = elem.getAttribute("mode").trim();
                        for (String mTok : modeAttr.split("\\s+")) {
                            if (!mTok.isEmpty()) {
                                String m = resolveModeQName(elem, mTok);
                                if (acceptedModeNames.contains(m)) {
                                    throw new XsltStaticError("XTSE3050", "Template rule outside xsl:override cannot specify accepted mode: " + m);
                                }
                            }
                        }
                    }
                    List<TemplateRule> parsedRules = parseTemplate(elem, defaultMode, thisPrecedence, minImportPrecedence);
                    templates.addAll(parsedRules);
                    for (TemplateRule tr : parsedRules) {
                        localModuleInstructions.addAll(tr.body());
                    }
                } else if ("character-map".equals(localName)) {
                    characterMaps.add(parseCharacterMap(elem, thisPrecedence));
                } else if ("output".equals(localName)) {
                    outputs.add(parseOutput(elem, thisPrecedence));
                } else if ("namespace-alias".equals(localName)) {
                    NamespaceAliasDefinition alias = parseNamespaceAlias(elem, thisPrecedence);
                    namespaceAliases.add(alias);
                    currentAliases.get().add(alias);
                } else if ("key".equals(localName)) {
                    KeyDefinition kd = parseKey(elem);
                    for (KeyDefinition existingKd : keys) {
                        if (existingKd.name().equals(kd.name())) {
                            if (existingKd.composite() != kd.composite()) {
                                throw new XsltStaticError("XTSE1222", "All declarations of key '" + kd.name() + "' must have the same value for the composite attribute");
                            }
                            String c1 = existingKd.collation() != null ? existingKd.collation() : CollationRegistry.CODEPOINT_URI;
                            String c2 = kd.collation() != null ? kd.collation() : CollationRegistry.CODEPOINT_URI;
                            if (!c1.equals(c2)) {
                                throw new XsltStaticError("XTSE1220", "All declarations of key '" + kd.name() + "' must have the same collation: " + c1 + " vs " + c2);
                            }
                        }
                    }
                    keys.add(kd);
                } else if ("attribute-set".equals(localName)) {
                    String asName = resolveQName(elem, elem.getAttribute("name").trim());
                    if (acceptedAttributeSets.contains(asName)) {
                        throw new XsltStaticError("XTSE3050", "Declared attribute-set collides with accepted attribute-set from used package: " + asName);
                    }
                    declaredAttributeSets.add(asName);
                    AttributeSetDefinition parsedAsd = parseAttributeSet(elem, thisPrecedence);
                    attributeSets.add(parsedAsd);
                    localModuleInstructions.addAll(parsedAsd.attributes());
                } else if ("variable".equals(localName) || "param".equals(localName)) {
                    String vName = resolveQName(elem, elem.getAttribute("name").trim());
                    if ("param".equals(localName)) {
                        declaredParamNames.add(vName);
                    }
                    if (acceptedVariables.contains(vName)) {
                        throw new XsltStaticError("XTSE3050", "Declared variable collides with accepted variable from used package: " + vName);
                    }
                    declaredVariables.add(vName);
                    VariableInstruction parsedVi = parseVariable(elem);
                    globalVariables.add(parsedVi);
                    localModuleInstructions.add(parsedVi);
                } else if ("function".equals(localName)) {
                    FunctionDefinition func = parseFunction(elem);
                    String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
                    String fLocal = extractLocalName(func.name());
                    String fEq = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal;
                    String fKey = fEq + "#" + func.arity();
                    if (acceptedFunctions.contains(fKey)) {
                        throw new XsltStaticError("XTSE3050", "Declared function collides with accepted function from used package: " + fKey);
                    }
                    declaredFunctions.add(fKey);
                    if (!declaredFunctionKeys.add(fKey)) {
                        throw new XsltStaticError("XTSE0770", "Duplicate function declaration with same name and arity: " + fKey);
                    }
                    functions.add(func);
                    localModuleInstructions.addAll(func.body());
                } else if ("strip-space".equals(localName)) {
                    parseStripOrPreserveSpace(elem, true, whitespaceRules, thisPrecedence, declarationOrder++);
                } else if ("preserve-space".equals(localName)) {
                    parseStripOrPreserveSpace(elem, false, whitespaceRules, thisPrecedence, declarationOrder++);

                
                } else if ("decimal-format".equals(localName)) {
                    decimalFormats.add(parseDecimalFormat(elem, thisPrecedence));
                } else if ("import-schema".equals(localName)) {
                    throw new StaticError("XTSE1650", SourceLocation.fromNode(elem), "A non-schema-aware processor does not support xsl:import-schema");
                } else if ("stylesheet".equals(localName) || "transform".equals(localName) || "package".equals(localName)) {
                    throw new XsltStaticError("XTSE0010", "Nested <xsl:" + localName + "> is not allowed");
                } else {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0010", "Unknown top-level declaration: <xsl:" + localName + ">");
                    }
                }
            }
        }

        if (!canonicalUri.isEmpty()) {
            visitedUris.remove(canonicalUri);
        }

        validateNoCircularAttributeSets(attributeSets);
        validateAttributeSetReferences(attributeSets, templates, functions, globalVariables);
        validateNoCircularCharacterMaps(characterMaps);
        validateCallTemplates(templates, functions);
        validateWhitespaceRules(whitespaceRules);
        Set<String> visibleTemplates = new HashSet<>(declaredTemplates);
        visibleTemplates.addAll(acceptedTemplates);
        Set<String> visibleFunctions = new HashSet<>(declaredFunctions);
        visibleFunctions.addAll(acceptedFunctions);
        validatePatternVariables(templates, keys, globalVariables, visibleFunctions);
        visibleFunctions.addAll(acceptedFunctions);
        Set<String> visibleVariables = new HashSet<>(declaredVariables);
        visibleVariables.addAll(acceptedVariables);
        Set<String> visibleAttributeSets = new HashSet<>(declaredAttributeSets);
        visibleAttributeSets.addAll(acceptedAttributeSets);
        checkNoPrivateInInstructions(localModuleInstructions, getInScopeNamespaces(root), visibleTemplates, visibleFunctions, visibleVariables, visibleAttributeSets);
        if (isDeclaredModesRequired && defaultMode != null && !"#default".equals(defaultMode)) {
            if (!declaredModeNames.contains(defaultMode)) {
                throw new XsltStaticError("XTSE3085", "Default mode '" + defaultMode + "' is not declared in an xsl:mode declaration");
            }
        }
        boolean isBc = false;
        try {
            isBc = Double.parseDouble(version) < 3.0;
        } catch (Exception ignored) {}
        for (RawModeDeclaration rmd : allRawModes) {
            if (rmd.useAccumulators() != null && !rmd.useAccumulators().isEmpty()) {
                String[] tokens = rmd.useAccumulators().split("\\s+");
                for (String token : tokens) {
                    if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) {
                        continue;
                    }
                    String qnameKey;
                    if (token.startsWith("Q{")) {
                        qnameKey = token;
                    } else if (token.contains(":")) {
                        String p = token.substring(0, token.indexOf(':'));
                        String l = token.substring(token.indexOf(':') + 1);
                        String u = rmd.element() != null ? rmd.element().lookupNamespaceURI(p) : null;
                        if (u == null) {
                            throw new XsltStaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                        }
                        qnameKey = "Q{" + u + "}" + l;
                    } else {
                        qnameKey = token;
                    }
                    if (!declaredAccumulators.containsKey(qnameKey) && !declaredAccumulators.containsKey(token)) {
                        boolean found = false;
                        for (AccumulatorDefinition acc : accumulators) {
                            if (acc.name().equals(token) || acc.qnameKey().equals(qnameKey)) {
                                found = true;
                                break;
                            }
                        }
                        if (!found) {
                            throw new XsltStaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared in the package");
                        }
                    }
                }
            }
        }
        List<ModeDeclaration> mergedLocalModes = mergeModeDeclarations(allRawModes, isBc);
        for (ModeDeclaration m : mergedLocalModes) {
            boolean exists = false;
            for (ModeDeclaration mm : modes) {
                if (mm.name().equals(m.name())) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                modes.add(m);
            }
        }
        Set<String> explicitModeNames = new HashSet<>();
        for (ModeDeclaration m : modes) {
            explicitModeNames.add(m.name());
        }
        Set<String> existingModes = new HashSet<>(explicitModeNames);
        for (TemplateRule tr : templates) {
            if (tr.mode() != null && !tr.mode().isEmpty() && !"#default".equals(tr.mode()) && !"#unnamed".equals(tr.mode()) && !"#all".equals(tr.mode())) {
                if (existingModes.add(tr.mode())) {
                    modes.add(new ModeDeclaration(tr.mode(), null, null, false, false, false, null));
                }
            }
        }
        validateAndApplyExpose(root, exposeDeclarations, templates, functions, globalVariables, attributeSets, modes, isPackage, declaredParamNames, acceptedTemplates, acceptedFunctions, acceptedVariables, acceptedAttributeSets, acceptedModeNames);
        for (int mi = 0; mi < modes.size(); mi++) {
            ModeDeclaration md = modes.get(mi);
            if (md.visibility() == null && !acceptedModeNames.contains(md.name())) {
                // If it was not explicit, and declaredModes is false (e.g. package without declared-modes, or declared-modes="false"),
                // it is an eligible initial mode -> public for initial mode validation purposes.
                String defaultVis = "#default".equals(md.name()) ? "private" : (!isDeclaredModesRequired ? "public" : "private");
                modes.set(mi, new ModeDeclaration(md.name(), md.onNoMatch(), md.onMultipleMatch(), md.warningOnNoMatch(), md.warningOnMultipleMatch(), md.streamable(), defaultVis));
            }
        }
        if (!isImported) {
            // Validate accumulators for duplicate declarations with the same highest import precedence (XTSE3350)
            Map<String, List<AccumulatorDefinition>> accsByKey = new HashMap<>();
            for (AccumulatorDefinition ad : accumulators) {
                accsByKey.computeIfAbsent(ad.qnameKey(), k -> new ArrayList<>()).add(ad);
            }
            for (List<AccumulatorDefinition> group : accsByKey.values()) {
                if (group.size() > 1) {
                    int maxPrec = group.stream().mapToInt(AccumulatorDefinition::importPrecedence).max().orElse(0);
                    long countAtMax = group.stream().filter(ad -> ad.importPrecedence() == maxPrec).count();
                    if (countAtMax > 1) {
                        throw new XsltStaticError("XTSE3350", "Duplicate xsl:accumulator declaration: " + group.get(0).name());
                    }
                }
            }
        }

        String pkgName = isPackage && root.hasAttribute("name") ? root.getAttribute("name") : null;
        String pkgVer = isPackage && root.hasAttribute("package-version") ? root.getAttribute("package-version") : null;
        if (!isImported) {
            validateDecimalFormats(decimalFormats);
        }
        Stylesheet stylesheet = new Stylesheet(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode, canonicalUri, dummyStore, isPackage, pkgName, pkgVer, exposeDeclarations, isDeclaredModesRequired, accumulators, decimalFormats, getInScopeDefaultCollation(root));
        TextNodeCompiler.stripWhitespace(stylesheet);
        if (!isImported) {
            de.lyca.dagny.compiler.streaming.StreamabilityChecker.checkStylesheet(stylesheet);
        }
        return stylesheet;
        } finally {
            if (!baseUriStack.get().isEmpty()) baseUriStack.get().pop();
            if (!usedPackagePrivateFunctions.get().isEmpty()) usedPackagePrivateFunctions.get().pop();
            if (!usedPackagePrivateTemplates.get().isEmpty()) usedPackagePrivateTemplates.get().pop();
            if (!usedPackagePrivateVariables.get().isEmpty()) usedPackagePrivateVariables.get().pop();
            if (!usedPackagePrivateAttributeSets.get().isEmpty()) usedPackagePrivateAttributeSets.get().pop();
            popExtensionPrefixes();
            popVersion();
            popXpathDefaultNamespace();
            if (!expandTextStack.get().isEmpty()) expandTextStack.get().pop();
            if (!declaredModesRequiredStack.get().isEmpty()) declaredModesRequiredStack.get().pop();
            if (!declaredModeNamesStack.get().isEmpty()) declaredModeNamesStack.get().pop();
            if (!declaredAccumulatorsStack.get().isEmpty()) declaredAccumulatorsStack.get().pop();
            if (!defaultModeStack.get().isEmpty()) defaultModeStack.get().pop();
            if (!namespaceStack.get().isEmpty()) namespaceStack.get().pop();
            if (!isPackageStack.get().isEmpty()) isPackageStack.get().pop();
        }
    }

    private void preloadIncludedImports(
            Element includeElem,
            String baseUri,
            Set<String> visitedIncludes,
            Set<String> visitedUris,
            AtomicInteger precedenceCounter,
            List<RawModeDeclaration> allRawModes,
            Map<String, Document> parsedDocs,
            List<Stylesheet> collectedImports
    ) throws Exception {
        validateAllowedAttributes(includeElem, Set.of("href"));
        String href = includeElem.getAttribute("href").trim();
        if (href.isEmpty()) {
            throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:include");
        }
        InputSource incSource = resolveSource(href, baseUri);
        String canonicalUri = incSource.getSystemId() != null && !incSource.getSystemId().isEmpty() ? incSource.getSystemId() : href;
        if (!canonicalUri.isEmpty()) {
            if (!visitedIncludes.add(canonicalUri)) {
                throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + canonicalUri);
            }
        }
        try {
            Document doc;
            if (parsedDocs.containsKey(canonicalUri)) {
                doc = parsedDocs.get(canonicalUri);
            } else {
                try {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    DocumentBuilder builder = factory.newDocumentBuilder();
                    doc = builder.parse(incSource);
                    stripCommentsAndPIs(doc);
                    doc.normalize();
                    try {
                        preprocessNode(doc.getDocumentElement(), staticParameters.isEmpty() ? Collections.emptyMap() : staticParameters, new de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder().build(), false, new HashSet<>(), false);
                    } catch (Exception ignored) {}
                    parsedDocs.put(canonicalUri, doc);
                } catch (Exception e) {
                    throw new XsltStaticError("XTSE0165", "Failed to parse included stylesheet: " + e.getMessage(), e);
                }
            }

            Element root = doc.getDocumentElement();
            if ("package".equals(root.getLocalName())) {
                throw new XsltStaticError("XTSE0165", "Cannot include a package module (root element is <xsl:package>)");
            }
            if (!XSLT_NS.equals(root.getNamespaceURI()) ||
                    (!"stylesheet".equals(root.getLocalName()) && !"transform".equals(root.getLocalName()))) {
                throw new XsltStaticError("XTSE0165", "Root element must be <xsl:stylesheet> or <xsl:transform>");
            }

            NodeList children = root.getChildNodes();
            boolean seenNonImport = false;
            List<Element> importElems = new ArrayList<>();
            List<Element> nestedIncludeElems = new ArrayList<>();

            String incVer = root.getAttribute("version");
            double incVerVal = incVer.isEmpty() ? Double.parseDouble(currentVersion()) : Double.parseDouble(incVer);
            for (int i = 0; i < children.getLength(); i++) {
                Node child = children.item(i);
                if (child.getNodeType() != Node.ELEMENT_NODE) continue;
                Element elem = (Element) child;
                if (XSLT_NS.equals(elem.getNamespaceURI())) {
                    String local = elem.getLocalName();
                    if ("import".equals(local)) {
                        if (seenNonImport && incVerVal < 3.0) {
                            throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                        }
                        importElems.add(elem);
                    } else {
                        if (!isStaticVariableOrParam(elem)) {
                            seenNonImport = true;
                        }
                        if ("include".equals(local)) {
                            validateAllowedAttributes(elem, Set.of("href"));
                            nestedIncludeElems.add(elem);
                        }
                    }
                } else {
                    seenNonImport = true;
                }
            }

            for (Element impElem : importElems) {
                String impHref = impElem.getAttribute("href").trim();
                if (impHref.isEmpty()) {
                    throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:import");
                }
                InputSource impSource = resolveSource(impHref, canonicalUri);
                Stylesheet imported = loadInternal(impSource, impSource.getSystemId(), visitedUris, precedenceCounter, allRawModes, true);
                collectedImports.add(imported);
            }

            for (Element nestedInc : nestedIncludeElems) {
                preloadIncludedImports(nestedInc, canonicalUri, visitedIncludes, visitedUris, precedenceCounter, allRawModes, parsedDocs, collectedImports);
            }
        } finally {
            if (!canonicalUri.isEmpty()) {
                visitedIncludes.remove(canonicalUri);
            }
        }
    }

    private Stylesheet loadIncluded(InputSource source, String systemId, Set<String> visitedUris, int precedence, int minImportPrecedence, List<RawModeDeclaration> allRawModes,
                                    Set<String> declaredFunctions, Set<String> declaredTemplates, Set<String> declaredVariables, Set<String> declaredAttributeSets,
                                    Set<String> acceptedFunctions, Set<String> acceptedTemplates, Set<String> acceptedVariables, Set<String> acceptedAttributeSets, Set<String> acceptedModeNames,
                                    Map<String, Document> parsedDocs) throws Exception {
        String canonicalUri = systemId != null && !systemId.isEmpty() ? systemId : (source.getSystemId() != null ? source.getSystemId() : "");
        if (!canonicalUri.isEmpty()) {
            if (!visitedUris.add(canonicalUri)) {
                throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + canonicalUri);
            }
        }
        baseUriStack.get().push(canonicalUri);

        Document doc;
        if (parsedDocs != null && parsedDocs.containsKey(canonicalUri)) {
            doc = parsedDocs.get(canonicalUri);
        } else {
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                DocumentBuilder builder = factory.newDocumentBuilder();
                doc = builder.parse(source);
                stripCommentsAndPIs(doc);
                doc.normalize();
                try {
                    preprocessNode(doc.getDocumentElement(), staticParameters.isEmpty() ? Collections.emptyMap() : staticParameters, new de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder().build(), false, new HashSet<>(), false);
                } catch (Exception ignored) {}
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0165", "Failed to parse included stylesheet: " + e.getMessage(), e);
            }
        }

        Element root = doc.getDocumentElement();
        String incXmlBase = root.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (incXmlBase == null || incXmlBase.isEmpty()) {
            incXmlBase = root.getAttribute("xml:base");
        }
        if (incXmlBase != null && !incXmlBase.isEmpty()) {
            canonicalUri = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(canonicalUri, incXmlBase);
            if (!baseUriStack.get().isEmpty()) {
                baseUriStack.get().pop();
            }
            baseUriStack.get().push(canonicalUri);
        }
        if ("package".equals(root.getLocalName())) {
            throw new XsltStaticError("XTSE0165", "Cannot include a package module (root element is <xsl:package>)");
        }
        if (!XSLT_NS.equals(root.getNamespaceURI()) ||
                (!"stylesheet".equals(root.getLocalName()) && !"transform".equals(root.getLocalName()))) {
            throw new XsltStaticError("XTSE0165", "Root element must be <xsl:stylesheet> or <xsl:transform>");
        }
        validateAllowedAttributes(root, Set.of("id", "version", "default-mode", "default-validation", "default-collation", "input-type-annotations", "extension-element-prefixes", "exclude-result-prefixes", "expand-text", "use-when", "xpath-default-namespace", "declared-modes"));

        String version = root.getAttribute("version");
        if (version.isEmpty()) {
            version = "3.0";
        } else {
            try {
                Double.parseDouble(version);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0110", "Invalid version attribute value: " + version);
            }
        }

        boolean rootExpand = false;
        if (root.hasAttribute("expand-text")) {
            rootExpand = parseExpandTextValue(root.getAttribute("expand-text").trim());
        }
        expandTextStack.get().push(rootExpand);
        String rootXpathNs = extractXpathDefaultNamespace(root);
        pushXpathDefaultNamespace(rootXpathNs);
        try {

        Map<String, String> namespaces = new HashMap<>();
        NamedNodeMap rootAttrs = root.getAttributes();
        for (int i = 0; i < rootAttrs.getLength(); i++) {
            Node attr = rootAttrs.item(i);
            if (attr.getNodeName().startsWith("xmlns:")) {
                namespaces.put(attr.getLocalName(), attr.getNodeValue());
            } else if ("xmlns".equals(attr.getNodeName())) {
                namespaces.put("", attr.getNodeValue());
            }
        }

        boolean isPackage = "package".equals(root.getLocalName());
        boolean isDeclaredModesRequired = isPackage;
        if (root.hasAttribute("declared-modes")) {
            String dm = root.getAttribute("declared-modes").trim();
            if (!isBooleanLiteral(dm)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for declared-modes attribute: '" + dm + "'");
            }
            isDeclaredModesRequired = "yes".equals(dm) || "true".equals(dm) || "1".equals(dm);
        }
        declaredModesRequiredStack.get().push(isDeclaredModesRequired);
        Set<String> declaredModeNames = new HashSet<>();
        declaredModeNamesStack.get().push(declaredModeNames);

        String defaultMode = root.hasAttribute("default-mode")
                ? root.getAttribute("default-mode").trim()
                : (root.hasAttributeNS(XSLT_NS, "default-mode")
                        ? root.getAttributeNS(XSLT_NS, "default-mode").trim()
                        : "#default");
        if (root.hasAttribute("default-mode") || root.hasAttributeNS(XSLT_NS, "default-mode")) {
            if (defaultMode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "default-mode attribute cannot be empty");
            }
            if ("#current".equals(defaultMode) || "#all".equals(defaultMode)) {
                throw new XsltStaticError("XTSE0550", "default-mode cannot be " + defaultMode);
            }
            if ("#unnamed".equals(defaultMode)) {
                defaultMode = "#default";
            } else if (!"#default".equals(defaultMode) && !isValidQName(defaultMode)) {
                throw new XsltStaticError("XTSE0020", "invalid default-mode: " + defaultMode);
            }
        }

        List<TemplateRule> templates = new ArrayList<>();
        List<VariableInstruction> globalVariables = new ArrayList<>();
        List<FunctionDefinition> functions = new ArrayList<>();
        Set<String> declaredFunctionKeys = new HashSet<>();
        List<ModeDeclaration> modes = new ArrayList<>();
        List<AttributeSetDefinition> attributeSets = new ArrayList<>();
        List<KeyDefinition> keys = new ArrayList<>();
        List<NamespaceAliasDefinition> namespaceAliases = new ArrayList<>();
        List<OutputDefinition> outputs = new ArrayList<>();
        List<CharacterMapDefinition> characterMaps = new ArrayList<>();
        List<WhitespaceRule> whitespaceRules = new ArrayList<>();
        List<ExposeDeclaration> exposeDeclarations = new ArrayList<>();
        int declarationOrder = 0;
        int globalContextItemCount = 0;
        currentAliases.get().clear();
        Map<String, ModeDeclaration> declaredModes = new HashMap<>();
        Map<String, Element> declaredAccumulators = new HashMap<>();
        List<AccumulatorDefinition> accumulators = new ArrayList<>();
        List<DecimalFormatDefinition> decimalFormats = new ArrayList<>();
        declaredAccumulatorsStack.get().push(declaredAccumulators);

        boolean seenNonImport = false;
        NodeList children = root.getChildNodes();
        String incVer2 = root.getAttribute("version");
        double incVerVal2 = incVer2.isEmpty() ? Double.parseDouble(currentVersion()) : Double.parseDouble(incVer2);
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element elem = (Element) child;
            if (XSLT_NS.equals(elem.getNamespaceURI())) {
                String localName = elem.getLocalName();
                if ("import".equals(localName)) {
                    if (isPackage) {
                        throw new XsltStaticError("XTSE0010", "xsl:import is not allowed in xsl:package");
                    }
                    if (seenNonImport && incVerVal2 < 3.0) {
                        throw new XsltStaticError("XTSE0210", "xsl:import must appear before any other declaration besides xsl:import");
                    }
                    // Valid xsl:import in included stylesheet was preloaded by preloadIncludedImports
                    continue;
                }
                if (!isStaticVariableOrParam(elem)) {
                    seenNonImport = true;
                }
                if ("include".equals(localName)) {
                    validateAllowedAttributes(elem, Set.of("href"));
                    String href = elem.getAttribute("href").trim();
                    if (href.isEmpty()) {
                        throw new XsltStaticError("XTSE0165", "href attribute missing on xsl:include");
                    }
                    InputSource incSource = resolveSource(href, currentBaseUri());
                    Stylesheet incStylesheet = loadIncluded(incSource, incSource.getSystemId(), visitedUris, precedence, minImportPrecedence, allRawModes,
                            declaredFunctions, declaredTemplates, declaredVariables, declaredAttributeSets,
                            acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets, acceptedModeNames, parsedDocs);
                    namespaces.putAll(incStylesheet.namespaces());
                    templates.addAll(incStylesheet.templates());
                    globalVariables.addAll(incStylesheet.globalVariables());
                    functions.addAll(incStylesheet.functions());
                    attributeSets.addAll(incStylesheet.attributeSets());
                    keys.addAll(incStylesheet.keys());
                    namespaceAliases.addAll(incStylesheet.namespaceAliases());
                    outputs.addAll(incStylesheet.outputs());
                    characterMaps.addAll(incStylesheet.characterMaps());
                    whitespaceRules.addAll(incStylesheet.whitespaceRules());
                    currentAliases.get().addAll(incStylesheet.namespaceAliases());
                    accumulators.addAll(incStylesheet.accumulators());
                    decimalFormats.addAll(incStylesheet.decimalFormats());
                    for (AccumulatorDefinition ad : incStylesheet.accumulators()) {
                        declaredAccumulators.put(ad.qnameKey(), null);
                        declaredAccumulators.put(ad.name(), null);
                    }
                    for (RawModeDeclaration rmd : allRawModes) {
                        declaredModeNamesStack.get().peek().add(rmd.name());
                    }
                } else if ("use-package".equals(localName)) {
                    processUsePackage(elem, defaultMode, precedence, minImportPrecedence,
                            templates, globalVariables, functions, attributeSets, modes, canonicalUri, declaredFunctionKeys,
                            acceptedFunctions, acceptedTemplates, acceptedVariables, acceptedAttributeSets, acceptedModeNames,
                            declaredFunctions, declaredTemplates, declaredVariables, declaredAttributeSets, declaredModeNames);
                } else if ("character-map".equals(localName)) {
                    characterMaps.add(parseCharacterMap(elem, precedence));
                } else if ("output".equals(localName)) {
                    outputs.add(parseOutput(elem, precedence));
                } else if ("namespace-alias".equals(localName)) {
                    NamespaceAliasDefinition alias = parseNamespaceAlias(elem, precedence);
                    namespaceAliases.add(alias);
                    currentAliases.get().add(alias);
                } else if ("template".equals(localName)) {
                    templates.addAll(parseTemplate(elem, defaultMode, precedence, minImportPrecedence));
                } else if ("variable".equals(localName) || "param".equals(localName)) {
                    globalVariables.add(parseVariable(elem));
                } else if ("function".equals(localName)) {
                    FunctionDefinition func = parseFunction(elem);
                    String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
                    String fLocal = extractLocalName(func.name());
                    String fEq = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal;
                    String fKey = fEq + "#" + func.arity();
                    if (acceptedFunctions.contains(fKey)) {
                        throw new XsltStaticError("XTSE3050", "Declared function collides with accepted function from used package: " + fKey);
                    }
                    declaredFunctions.add(fKey);
                    if (!declaredFunctionKeys.add(fKey)) {
                        throw new XsltStaticError("XTSE0770", "Duplicate function declaration with same name and arity: " + fKey);
                    }
                    functions.add(func);
                } else if ("global-context-item".equals(localName)) {
                    globalContextItemCount++;
                    if (globalContextItemCount > 1) {
                        throw new XsltStaticError("XTSE3087", "More than one xsl:global-context-item declaration in stylesheet module");
                    }
                    String use = elem.hasAttribute("use") ? elem.getAttribute("use").trim() : "absent";
                    if (!use.isEmpty() && !Set.of("required", "optional", "absent").contains(use)) {
                        throw new XsltStaticError("XTSE0020", "Invalid use attribute on xsl:global-context-item: " + use);
                    }
                    String as = elem.getAttribute("as").trim();
                    if (elem.hasAttribute("as") && as.isEmpty()) {
                        throw new XsltStaticError("XTSE0020", "as attribute on xsl:global-context-item cannot be empty");
                    }
                    if ("absent".equals(use) && elem.hasAttribute("as")) {
                        throw new XsltStaticError("XTSE3089", "as attribute is not allowed when use absent on xsl:global-context-item");
                    }
                    Map<String, String> gciMap = globalContextItemDeclaration.get();
                    if (gciMap.containsKey("use")) {
                        String prevUse = gciMap.get("use");
                        String prevAs = gciMap.getOrDefault("as", "");
                        if (!prevUse.equals(use) || !prevAs.replaceAll("\s+", "").equals(as.replaceAll("\s+", ""))) {
                            throw new XsltStaticError("XTSE3087", "Inconsistent xsl:global-context-item declarations across modules");
                        }
                    } else {
                        gciMap.put("use", use);
                        gciMap.put("as", as);
                    }
                } else if ("expose".equals(localName)) {
                    throw new XsltStaticError("XTSE0010", "xsl:expose is only allowed within top-level xsl:package");
                } else if ("accumulator".equals(localName)) {
                    AccumulatorDefinition accDef = parseAccumulator(elem, precedence);
                    declaredAccumulators.put(accDef.qnameKey(), elem);
                    declaredAccumulators.put(accDef.name(), elem);
                    accumulators.add(accDef);
                } else if ("mode".equals(localName)) {
                    RawModeDeclaration rawMode = parseRawMode(elem, precedence);
                    allRawModes.add(rawMode);
                    declaredModeNamesStack.get().peek().add(rawMode.name());
                } else if ("decimal-format".equals(localName)) {
                    decimalFormats.add(parseDecimalFormat(elem, precedence));
                } else if ("import-schema".equals(localName)) {
                    throw new StaticError("XTSE1650", SourceLocation.fromNode(elem), "A non-schema-aware processor does not support xsl:import-schema");
                } else if ("attribute-set".equals(localName)) {
                    String asName = resolveQName(elem, elem.getAttribute("name").trim());
                    if (acceptedAttributeSets.contains(asName)) {
                        throw new XsltStaticError("XTSE3050", "Declared attribute-set collides with accepted attribute-set from used package: " + asName);
                    }
                    declaredAttributeSets.add(asName);
                    AttributeSetDefinition parsedAsd = parseAttributeSet(elem, precedence);
                    attributeSets.add(parsedAsd);
                } else if ("key".equals(localName)) {
                    KeyDefinition kd = parseKey(elem);
                    for (KeyDefinition existingKd : keys) {
                        if (existingKd.name().equals(kd.name())) {
                            if (existingKd.composite() != kd.composite()) {
                                throw new XsltStaticError("XTSE1222", "All declarations of key '" + kd.name() + "' must have the same value for the composite attribute");
                            }
                            String c1 = existingKd.collation() != null ? existingKd.collation() : CollationRegistry.CODEPOINT_URI;
                            String c2 = kd.collation() != null ? kd.collation() : CollationRegistry.CODEPOINT_URI;
                            if (!c1.equals(c2)) {
                                throw new XsltStaticError("XTSE1220", "All declarations of key '" + kd.name() + "' must have the same collation: " + c1 + " vs " + c2);
                            }
                        }
                    }
                    keys.add(kd);
                } else if ("strip-space".equals(localName)) {
                    parseStripOrPreserveSpace(elem, true, whitespaceRules, precedence, declarationOrder++);
                } else if ("preserve-space".equals(localName)) {
                    parseStripOrPreserveSpace(elem, false, whitespaceRules, precedence, declarationOrder++);
                } else if ("stylesheet".equals(localName) || "transform".equals(localName) || "package".equals(localName)) {
                    throw new XsltStaticError("XTSE0010", "Nested <xsl:" + localName + "> is not allowed");
                } else {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0010", "Unknown top-level declaration: <xsl:" + localName + ">");
                    }
                }
            } else {
                seenNonImport = true;
            }
        }

        if (!canonicalUri.isEmpty()) {
            visitedUris.remove(canonicalUri);
        }

        validateNoCircularAttributeSets(attributeSets);
        validateNoCircularCharacterMaps(characterMaps);
        validateCallTemplates(templates, functions);
        validatePatternVariables(templates, keys, globalVariables, declaredFunctions);
        Stylesheet included = new Stylesheet(version, namespaces, templates, globalVariables, functions, modes, attributeSets, keys, namespaceAliases, outputs, characterMaps, whitespaceRules, defaultMode).withAccumulators(accumulators).withDecimalFormats(decimalFormats);
        TextNodeCompiler.stripWhitespace(included);
        return included;
        } finally {
            if (!declaredAccumulatorsStack.get().isEmpty()) declaredAccumulatorsStack.get().pop();
            if (!baseUriStack.get().isEmpty()) baseUriStack.get().pop();
            popExtensionPrefixes();
            popVersion();
            popXpathDefaultNamespace();
            expandTextStack.get().pop();
        }
    }

    private InputSource resolveSource(String href, String baseUri) throws Exception {
        if (uriResolver != null) {
            Source source = uriResolver.resolve(href, baseUri);
            if (source != null) {
                if (source instanceof StreamSource ss) {
                    if (ss.getReader() != null) {
                        InputSource is = new InputSource(ss.getReader());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : href);
                        return is;
                    }
                    if (ss.getInputStream() != null) {
                        InputSource is = new InputSource(ss.getInputStream());
                        is.setSystemId(ss.getSystemId() != null ? ss.getSystemId() : href);
                        return is;
                    }
                }
                if (source.getSystemId() != null) {
                    href = source.getSystemId();
                }
            }
        }

        if (baseUri != null && !baseUri.isEmpty()) {
            try {
                URI base = new URI(baseUri);
                URI resolved = base.resolve(href);
                if ("file".equals(resolved.getScheme())) {
                    File file = new File(resolved);
                    if (file.exists()) {
                        InputSource is = new InputSource(new FileInputStream(file));
                        is.setSystemId(resolved.toString());
                        return is;
                    }
                }
                URL url = resolved.toURL();
                InputSource is = new InputSource(url.openStream());
                is.setSystemId(url.toString());
                return is;
            } catch (Exception ignored) {}
        }

        File file = new File(href);
        if (file.exists()) {
            InputSource is = new InputSource(new FileInputStream(file));
            is.setSystemId(file.toURI().toString());
            return is;
        }

        try {
            URL url = new URL(href);
            InputSource is = new InputSource(url.openStream());
            is.setSystemId(url.toString());
            return is;
        } catch (Exception e) {
            throw new XsltStaticError("XTSE0165", "Cannot resolve stylesheet module: " + href + (baseUri != null ? " (baseUri: " + baseUri + ")" : ""), e);
        }
    }

    private List<TemplateRule> parseTemplate(Element elem, String defaultMode, int importPrecedence, int minImportPrecedence) {
        String tmplNs = extractXpathDefaultNamespace(elem);
        String prevNs = currentXpathDefaultNamespace();
        String activeNs = tmplNs != null ? (tmplNs.isEmpty() ? null : tmplNs) : prevNs;
        pushXpathDefaultNamespace(activeNs);
        String tmplVer = extractVersion(elem);
        if (tmplVer != null) pushVersion(tmplVer);
        pushExtensionPrefixes(elem);
        String tmplXmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (tmplXmlBase == null || tmplXmlBase.isEmpty()) {
            tmplXmlBase = elem.getAttribute("xml:base");
        }
        boolean pushedTmplBaseUri = false;
        if (tmplXmlBase != null && !tmplXmlBase.isEmpty()) {
            String cur = currentBaseUri();
            String newBase = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(cur, tmplXmlBase);
            baseUriStack.get().push(newBase);
            pushedTmplBaseUri = true;
        }
        String elemDefMode = null;
        if (elem.hasAttribute("default-mode")) {
            elemDefMode = elem.getAttribute("default-mode").trim();
        } else if (elem.hasAttributeNS(XSLT_NS, "default-mode")) {
            elemDefMode = elem.getAttributeNS(XSLT_NS, "default-mode").trim();
        } else if (elem.hasAttribute("xsl:default-mode")) {
            elemDefMode = elem.getAttribute("xsl:default-mode").trim();
        }
        if (elemDefMode != null) {
            defaultMode = resolveModeQName(elem, elemDefMode);
            defaultModeStack.get().push(defaultMode);
        }
        try {
            return parseTemplateInternal(elem, defaultMode, importPrecedence, minImportPrecedence);
        } finally {
            if (pushedTmplBaseUri) {
                baseUriStack.get().pop();
            }
            if (elemDefMode != null) {
                defaultModeStack.get().pop();
            }
            popExtensionPrefixes();
            if (tmplVer != null) popVersion();
            popXpathDefaultNamespace();
        }
    }

    private String resolveModeQName(Element elem, String mode) {
        if (mode == null || mode.isEmpty()) return mode;
        mode = mode.trim();
        if ("#unnamed".equals(mode)) return "#unnamed";
        if ("#default".equals(mode)) {
            return !defaultModeStack.get().isEmpty() ? defaultModeStack.get().peek() : "#default";
        }
        if ("#all".equals(mode) || "#current".equals(mode)) return mode;
        return resolveQName(elem, mode);
    }

    public static String resolveQName(Element elem, String qname) {
        if (qname == null || qname.isEmpty()) return qname;
        qname = qname.trim();
        if (qname.startsWith("Q{")) {
            int close = qname.indexOf('}');
            if (close >= 0) {
                String uri = qname.substring(2, close);
                String local = qname.substring(close + 1).trim();
                if (!isValidNCName(local)) {
                    throw new XsltStaticError("XTSE0020", "Invalid local name in EQName: '" + local + "'");
                }
                if (uri.isEmpty()) {
                    return local;
                }
                return "Q{" + uri + "}" + local;
            }
            return qname;
        }
        int colon = qname.indexOf(':');
        if (colon > 0) {
            String prefix = qname.substring(0, colon);
            String local = qname.substring(colon + 1);
            if (!isValidNCName(prefix) || !isValidNCName(local) || local.contains(":")) {
                throw new XsltStaticError("XTSE0020", "Invalid QName: '" + qname + "'");
            }
            String uri = elem != null ? elem.lookupNamespaceURI(prefix) : null;
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            } else {
                throw new XsltStaticError("XTSE0280", "Undeclared prefix '" + prefix + "' in QName '" + qname + "'");
            }
        }
        if (colon == 0 || !isValidNCName(qname)) {
            throw new XsltStaticError("XTSE0020", "Invalid NCName/QName: '" + qname + "'");
        }
        return qname;
    }

    private List<TemplateRule> parseTemplateInternal(Element elem, String defaultMode, int importPrecedence, int minImportPrecedence) {
        validateAllowedAttributes(elem, Set.of("match", "name", "priority", "mode", "as", "visibility"));
        if (!elem.hasAttribute("name") && !elem.hasAttribute("match")) {
            throw new XsltStaticError("XTSE0500", "xsl:template must have a match or name attribute");
        }
        if (!elem.hasAttribute("name") && elem.hasAttribute("visibility")) {
            throw new XsltStaticError("XTSE0500", "visibility attribute on xsl:template is only allowed when name is specified");
        }
        String visibility = null;
        if (elem.hasAttribute("visibility")) {
            visibility = elem.getAttribute("visibility").trim();
            if (!VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility value on xsl:template: " + visibility);
            }
        }
        String match = elem.hasAttribute("match") ? elem.getAttribute("match").trim() : null;
        if (match != null) {
            validatePatternStaticWhole(match, Double.parseDouble(currentVersion()) >= 3.0, elem);
        }
        String name = elem.hasAttribute("name") ? resolveQName(elem, elem.getAttribute("name")) : null;
        if (name != null && name.startsWith("Q{" + XSLT_NS + "}") && !name.equals("Q{" + XSLT_NS + "}initial-template")) {
            throw new XsltStaticError("XTSE0080", "xsl:template name cannot be in XSLT namespace: " + name);
        }
        String modeAttr = elem.hasAttribute("mode") ? elem.getAttribute("mode").trim() : defaultMode;
        if (elem.hasAttribute("mode") && modeAttr.isEmpty()) {
            throw new XsltStaticError("XTSE0550", "mode attribute on xsl:template cannot be empty");
        }
        // Normalize any whitespace chars (tabs, newlines, carriage returns) to space
        String trimmedMode = modeAttr.trim();
        String[] rawModes = trimmedMode.isEmpty() ? new String[0] : trimmedMode.split("[ \t\r\n\u00A0\u2007\u202F]+");
        Set<String> seen = new HashSet<>();
        List<String> modes = new ArrayList<>();
        boolean hasAll = false;
        for (String m : rawModes) {
            if ("#current".equals(m)) {
                throw new XsltStaticError("XTSE0550", "#current cannot be used in xsl:template mode attribute");
            }
            if ("#all".equals(m)) {
                hasAll = true;
            }
            if (!seen.add(m)) {
                throw new XsltStaticError("XTSE0550", "duplicate token '" + m + "' in mode attribute");
            }
            if (!"#all".equals(m) && !"#default".equals(m) && !"#unnamed".equals(m)) {
                if (!isValidQName(m)) {
                    throw new XsltStaticError("XTSE0550", "Invalid mode token: " + m);
                }
            }
            String resolved;
            if ("#all".equals(m)) {
                resolved = "#all";
            } else if ("#unnamed".equals(m)) {
                resolved = "#default";
            } else if ("#default".equals(m)) {
                resolved = defaultMode;
            } else {
                resolved = resolveModeQName(elem, m);
            }
            modes.add(resolved);
        }
        if (hasAll && modes.size() > 1) {
            throw new XsltStaticError("XTSE0550", "#all cannot appear together with any other mode");
        }

        boolean checkDeclaredModes = !declaredModesRequiredStack.get().isEmpty() && declaredModesRequiredStack.get().peek();
        Set<String> declaredNames = !declaredModeNamesStack.get().isEmpty() ? declaredModeNamesStack.get().peek() : Set.of();
        if (match != null && checkDeclaredModes) {
            for (String m : modes) {
                if (!"#all".equals(m) && !declaredNames.contains(m)) {
                    throw new XsltStaticError("XTSE3085", "Mode '" + m + "' used on xsl:template is not declared");
                }
            }
        }

        int declId = TEMPLATE_DECL_COUNTER.incrementAndGet();
        int contextItemCount = 0;
        boolean contextItemAbsent = false;
        String contextItemUse = null;
        String contextItemAs = null;
        NodeList tmplChildren = elem.getChildNodes();
        for (int i = 0; i < tmplChildren.getLength(); i++) {
            Node n = tmplChildren.item(i);
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element cElem = (Element) n;
            if (XSLT_NS.equals(cElem.getNamespaceURI())) {
                String cName = cElem.getLocalName();
                if ("context-item".equals(cName)) {
                    contextItemCount++;
                    if (contextItemCount > 1) {
                        throw new XsltStaticError("XTSE0010", "Only one xsl:context-item declaration allowed in xsl:template");
                    }
                    String use = cElem.hasAttribute("use") ? cElem.getAttribute("use").trim() : "required";
                    if (!Set.of("required", "optional", "absent").contains(use)) {
                        throw new XsltStaticError("XTSE0020", "Invalid use attribute on xsl:context-item: " + use);
                    }
                    if (!elem.hasAttribute("name") && !"required".equals(use)) {
                        throw new XsltStaticError("XTSE0020", "If the containing xsl:template element has no name attribute then the only permitted value for use is \"required\"");
                    }
                    String as = cElem.getAttribute("as").trim();
                    if (cElem.hasAttribute("as")) {
                        if (as.isEmpty()) {
                            throw new XsltStaticError("XTSE0020", "as attribute on xsl:context-item cannot be empty");
                        }
                        if (as.endsWith("?") || as.endsWith("*") || as.endsWith("+")) {
                            throw new XsltStaticError("XTSE0020", "Occurrence indicator not allowed in xsl:context-item/@as: " + as);
                        }
                        try {
                            parseSequenceType(as, cElem);
                        } catch (Exception e) {
                            throw new XsltStaticError("XTSE0020", "Invalid sequence type in xsl:context-item/@as: " + as, e);
                        }
                    }
                    if ("absent".equals(use) && cElem.hasAttribute("as")) {
                        throw new XsltStaticError("XTSE3089", "as attribute is not allowed when use absent on xsl:global-context-item");
                    }
                    contextItemUse = use;
                    if (cElem.hasAttribute("as")) {
                        contextItemAs = as;
                    }
                    if ("absent".equals(use)) {
                        contextItemAbsent = true;
                    }
                }
            }
        }

        SequenceType asType = null;
        if (elem.hasAttribute("as")) {
            String asStr = elem.getAttribute("as").trim();
            if (asStr.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "The 'as' attribute on xsl:template must not be empty");
            }
            try {
                asType = parseSequenceType(asStr, elem);
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0020", "Invalid sequence type in 'as' attribute of xsl:template: " + asStr, e);
            }
        }

        List<XsltInstruction> body;
        templateDepth.set(templateDepth.get() + 1);
        try {
            body = parseInstructionList(elem);
        } finally {
            templateDepth.set(templateDepth.get() - 1);
        }

        String defaultCollation = getInScopeDefaultCollation(elem);
        boolean backwardsCompatible = false;
        try {
            backwardsCompatible = Double.parseDouble(currentVersion()) < 2.0;
        } catch (Exception ignored) {}
        List<TemplateRule> rules = new ArrayList<>();
        if (match == null) {
            for (String mode : modes) {
                rules.add(new TemplateRule(null, null, 0.0, mode, name, body, importPrecedence, minImportPrecedence, declId, asType, currentXpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, currentBaseUri(), backwardsCompatible));
            }
            return rules;
        }

        List<String> subPatterns = splitUnionPatterns(match);

        boolean hasExplicitPriority = elem.hasAttribute("priority");
        for (String subPattern : subPatterns) {
            XPathNode patternAst;
            try {
                patternAst = XPathParser.parse(subPattern, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + subPattern, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + subPattern, e);
            }
            validateMatchPatternAst(patternAst, elem);
            double priority;
            if (hasExplicitPriority) {
                priority = Double.parseDouble(elem.getAttribute("priority").trim());
            } else {
                priority = PriorityCalculator.calculateDefaultPriority(patternAst);
            }
            int ruleDeclId = hasExplicitPriority ? declId : TEMPLATE_DECL_COUNTER.incrementAndGet();
            for (String mode : modes) {
                rules.add(new TemplateRule(subPattern, patternAst, priority, mode, name, body, importPrecedence, minImportPrecedence, ruleDeclId, asType, currentXpathDefaultNamespace(), visibility, contextItemAbsent, contextItemUse, contextItemAs, defaultCollation, currentBaseUri(), backwardsCompatible));
            }
        }
        return rules;
    }

    public static List<String> splitUnionPatterns(String match) {
        List<String> result = new ArrayList<>();
        int bracketDepth = 0;
        int parenDepth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        int start = 0;

        for (int i = 0; i < match.length(); i++) {
            char c = match.charAt(i);
            if (c == '\'' && !inDoubleQuote) inSingleQuote = !inSingleQuote;
            else if (c == '"' && !inSingleQuote) inDoubleQuote = !inDoubleQuote;
            else if (!inSingleQuote && !inDoubleQuote) {
                if (c == '[') bracketDepth++;
                else if (c == ']') bracketDepth--;
                else if (c == '(') parenDepth++;
                else if (c == ')') parenDepth--;
                else if (c == '|' && bracketDepth == 0 && parenDepth == 0) {
                    result.add(match.substring(start, i).trim());
                    start = i + 1;
                }
            }
        }
        result.add(match.substring(start).trim());
        return result;
    }

    private List<XsltInstruction> parseInstructionList(Element parent) {
        Boolean previousExpand = expandTextStack.get().peek();
        Boolean currentExpand = previousExpand;
        String pExpVal = extractExpandText(parent);
        if (pExpVal != null) {
            currentExpand = parseExpandTextValue(pExpVal);
        }

        expandTextStack.get().push(currentExpand);
        String parentNs = extractXpathDefaultNamespace(parent);
        String previousNs = currentXpathDefaultNamespace();
        String activeNs = parentNs != null ? (parentNs.isEmpty() ? null : parentNs) : previousNs;
        pushXpathDefaultNamespace(activeNs);
        String instDefMode = null;
        if (XSLT_NS.equals(parent.getNamespaceURI())) {
            if (parent.hasAttribute("default-mode")) {
                instDefMode = parent.getAttribute("default-mode").trim();
            }
        } else {
            if (parent.hasAttributeNS(XSLT_NS, "default-mode")) {
                instDefMode = parent.getAttributeNS(XSLT_NS, "default-mode").trim();
            } else if (parent.hasAttribute("xsl:default-mode")) {
                instDefMode = parent.getAttribute("xsl:default-mode").trim();
            }
        }
        if (instDefMode != null) {
            defaultModeStack.get().push(resolveModeQName(parent, instDefMode));
        }
        try {
            List<XsltInstruction> instructions = new ArrayList<>();
            NodeList children = parent.getChildNodes();

            boolean allowParam = XSLT_NS.equals(parent.getNamespaceURI()) && "template".equals(parent.getLocalName());
            boolean seenInstruction = false;
            for (int i = 0; i < children.getLength(); i++) {
                Node node = children.item(i);
                if (node.getNodeType() == Node.ELEMENT_NODE) {
                    Element childElem = (Element) node;
                    if (XSLT_NS.equals(childElem.getNamespaceURI()) && "text".equals(childElem.getLocalName())) {
                        seenInstruction = true;
                        parseTextInto(childElem, instructions);
                    } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "param".equals(childElem.getLocalName())) {
                        if (!allowParam || seenInstruction) {
                            throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this position");
                        }
                        instructions.add(parseParam(childElem));
                    } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "context-item".equals(childElem.getLocalName())) {
                        if (seenInstruction) {
                            throw new XsltStaticError("XTSE0010", "xsl:context-item must precede all instructions");
                        }
                        continue;
                    } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                        seenInstruction = true;
                        continue;
                    } else {
                        seenInstruction = true;
                        instructions.add(parseInstruction(childElem));
                    }
                } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
                    if (!node.getTextContent().trim().isEmpty()) {
                        seenInstruction = true;
                    }
                    addTextNode(node, instructions);
                }
            }

            boolean seenOnEmpty = false;
            boolean hasConditional = false;
            for (XsltInstruction inst : instructions) {
                if (inst instanceof OnEmptyInstruction) {
                    seenOnEmpty = true;
                    hasConditional = true;
                } else if (inst instanceof OnNonEmptyInstruction) {
                    if (seenOnEmpty) {
                        throw new XsltStaticError("XTSE0010", "xsl:on-empty must not be followed by xsl:on-non-empty");
                    }
                    hasConditional = true;
                } else {
                    if (seenOnEmpty) {
                        throw new XsltStaticError("XTSE0010", "xsl:on-empty must not be followed by any other instruction");
                    }
                }
            }
            if (hasConditional) {
                List<XsltInstruction> wrapped = new ArrayList<>();
                wrapped.add(new ConditionalSequenceInstruction(instructions));
                return wrapped;
            }
            return instructions;
        } finally {
            if (instDefMode != null) {
                defaultModeStack.get().pop();
            }
            popXpathDefaultNamespace();
            expandTextStack.get().pop();
        }
    }

    private XsltInstruction parseInstruction(Element elem) {
        String elemNs = extractXpathDefaultNamespace(elem);
        String prevNs = currentXpathDefaultNamespace();
        String activeNs = elemNs != null ? (elemNs.isEmpty() ? null : elemNs) : prevNs;
        pushXpathDefaultNamespace(activeNs);
        String elemVer = extractVersion(elem);
        if (elemVer != null) pushVersion(elemVer);
        pushExtensionPrefixes(elem);

        Boolean prevExpand = expandTextStack.get().peek();
        Boolean currentExpand = prevExpand;
        String expVal = extractExpandText(elem);
        if (expVal != null) {
            currentExpand = parseExpandTextValue(expVal);
        }
        String instXmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (instXmlBase == null || instXmlBase.isEmpty()) {
            instXmlBase = elem.getAttribute("xml:base");
        }
        boolean pushedInstBaseUri = false;
        if (instXmlBase != null && !instXmlBase.isEmpty()) {
            String cur = currentBaseUri();
            String newBase = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(cur, instXmlBase);
            baseUriStack.get().push(newBase);
            pushedInstBaseUri = true;
        }
        expandTextStack.get().push(currentExpand);
        try {
            return parseInstructionInternal(elem);
        } finally {
            if (pushedInstBaseUri) {
                baseUriStack.get().pop();
            }
            expandTextStack.get().pop();
            popExtensionPrefixes();
            if (elemVer != null) popVersion();
            popXpathDefaultNamespace();
        }
    }

    private XsltInstruction parseInstructionInternal(Element elem) {
        if (XSLT_NS.equals(elem.getNamespaceURI())) {
            return switch (elem.getLocalName()) {
                case "import" -> throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
                case "apply-templates" -> parseApplyTemplates(elem);
                case "apply-imports" -> parseApplyImports(elem);
                case "next-match" -> parseNextMatch(elem);
                case "value-of" -> parseValueOf(elem);
                case "for-each" -> parseForEach(elem);
                case "for-each-group" -> parseForEachGroup(elem);
                case "sort" -> throw new XsltStaticError("XTSE0010", "xsl:sort is not allowed in this context");
                case "if" -> parseIf(elem);
                case "choose" -> parseChoose(elem);
                case "variable" -> parseVariable(elem);
                case "param" -> throw new XsltStaticError("XTSE0010", "xsl:param is not allowed in this context");
                case "with-param" -> throw new XsltStaticError("XTSE0010", "xsl:with-param is not allowed in this context");
                case "when", "otherwise" -> throw new XsltStaticError("XTSE0010", "xsl:" + elem.getLocalName() + " is only allowed inside xsl:choose");
                case "call-template" -> parseCallTemplate(elem);
                case "sequence" -> parseSequence(elem);
                case "element" -> parseElement(elem);
                case "namespace" -> parseNamespace(elem);
                case "attribute" -> parseAttribute(elem);
                case "text" -> parseText(elem);
                case "copy" -> parseCopy(elem);
                case "copy-of" -> parseCopyOf(elem);
                case "message" -> parseMessage(elem);
                case "try" -> parseTry(elem);
                case "iterate" -> parseIterate(elem);
                case "next-iteration" -> parseNextIteration(elem);
                case "break" -> parseBreak(elem);
                case "on-completion" -> parseOnCompletion(elem);
                case "evaluate" -> parseEvaluate(elem);
                case "result-document" -> parseResultDocument(elem);
                case "document" -> parseDocument(elem);
                case "map" -> parseMap(elem);
                case "map-entry" -> parseMapEntry(elem);
                case "comment" -> parseComment(elem);
                case "processing-instruction" -> parseProcessingInstruction(elem);
                case "on-empty" -> parseOnEmpty(elem);
                case "on-non-empty" -> parseOnNonEmpty(elem);
                case "where-populated" -> parseWherePopulated(elem);
                case "assert" -> parseAssert(elem);
                case "number" -> parseNumber(elem);
                case "analyze-string" -> parseAnalyzeString(elem);
                case "merge" -> parseMerge(elem);
                case "source-document" -> parseSourceDocument(elem);
                case "fork" -> parseFork(elem);
                case "perform-sort" -> parsePerformSort(elem);
                case "fallback" -> new FallbackInstruction(List.of());
                default -> handleUnknownXsltInstruction(elem);
            };
        } else if (elem.getNamespaceURI() != null && currentExtensionNamespaces().contains(elem.getNamespaceURI())) {
            return handleExtensionInstruction(elem);
        } else {
            return parseLiteralResultElement(elem);
        }
    }

    private XsltInstruction handleUnknownXsltInstruction(Element elem) {
        if (isForwardsCompatible(elem)) {
            List<XsltInstruction> fallbacks = extractFallbacks(elem);
            if (fallbacks != null && !fallbacks.isEmpty()) {
                return new FallbackInstruction(fallbacks);
            }
            throw new XsltStaticError("XTSE0010", "Unknown XSLT instruction <xsl:" + elem.getLocalName() + "> has no xsl:fallback children");
        }
        throw new XsltStaticError("XTSE0010", "Unsupported XSLT instruction: <xsl:" + elem.getLocalName() + ">");
    }

    private XsltInstruction handleExtensionInstruction(Element elem) {
        List<XsltInstruction> fallbacks = extractFallbacks(elem);
        if (fallbacks != null) {
            return new FallbackInstruction(fallbacks);
        }
        return new UnsupportedInstruction(elem.getNodeName());
    }

    private List<XsltInstruction> extractFallbacks(Element elem) {
        List<XsltInstruction> fallbacks = null;
        NodeList nl = elem.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node child = nl.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    if (fallbacks == null) {
                        fallbacks = new ArrayList<>();
                    }
                    fallbacks.addAll(parseInstructionList(childElem));
                }
            }
        }
        return fallbacks;
    }


    private static final Set<String> ALLOWED_RESULT_DOC_ATTRS = Set.of(
            "href", "format", "validation", "type", "method", "byte-order-mark",
            "cdata-section-elements", "doctype-public", "doctype-system", "encoding",
            "escape-uri-attributes", "html-version", "include-content-type", "indent",
            "item-separator", "media-type", "normalization-form", "omit-xml-declaration",
            "standalone", "suppress-indentation", "undeclare-prefixes", "use-character-maps",
            "output-version", "build-tree", "json-node-output-method", "allow-duplicate-names", "parameter-document",
            // Standard XSLT attributes
            "default-collation", "default-mode", "default-validation", "error-code",
            "exclude-result-prefixes", "expand-text", "extension-element-prefixes",
            "use-when", "version", "xpath-default-namespace"
    );

    private ResultDocumentInstruction parseResultDocument(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                if (!ALLOWED_RESULT_DOC_ATTRS.contains(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:result-document must not have a '" + name + "' attribute");
                }
            }
        }

        String href = elem.hasAttribute("href") ? elem.getAttribute("href").trim() : null;
        String format = elem.hasAttribute("format") ? elem.getAttribute("format").trim() : null;
        String method = elem.hasAttribute("method") ? elem.getAttribute("method").trim() : null;
        String indent = elem.hasAttribute("indent") ? elem.getAttribute("indent").trim() : null;
        String omitXmlDecl = elem.hasAttribute("omit-xml-declaration") ? elem.getAttribute("omit-xml-declaration").trim() : null;
        String encoding = elem.hasAttribute("encoding") ? elem.getAttribute("encoding").trim() : null;
        String byteOrderMark = elem.hasAttribute("byte-order-mark") ? elem.getAttribute("byte-order-mark").trim() : null;
        String cdataSectionElements = elem.hasAttribute("cdata-section-elements") ? elem.getAttribute("cdata-section-elements").trim() : null;
        String doctypePublic = elem.hasAttribute("doctype-public") ? elem.getAttribute("doctype-public").trim() : null;
        String doctypeSystem = elem.hasAttribute("doctype-system") ? elem.getAttribute("doctype-system").trim() : null;
        String mediaType = elem.hasAttribute("media-type") ? elem.getAttribute("media-type").trim() : null;
        String standalone = elem.hasAttribute("standalone") ? elem.getAttribute("standalone").trim() : null;
        String outputVersion = elem.hasAttribute("output-version") ? elem.getAttribute("output-version").trim() : null;
        String useCharacterMaps = elem.hasAttribute("use-character-maps") ? elem.getAttribute("use-character-maps").trim() : null;
        String htmlVersion = elem.hasAttribute("html-version") ? elem.getAttribute("html-version").trim() : null;
        if (htmlVersion != null && !htmlVersion.contains("{")) {
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = elem.hasAttribute("allow-duplicate-names") ? elem.getAttribute("allow-duplicate-names").trim() : null;
        if (allowDuplicateNames != null && !allowDuplicateNames.contains("{")) {
            normalizeOutputBoolean(allowDuplicateNames, "allow-duplicate-names");
        }
        if (indent != null && !indent.contains("{")) {
            normalizeOutputBoolean(indent, "indent");
        }
        if (omitXmlDecl != null && !omitXmlDecl.contains("{")) {
            normalizeOutputBoolean(omitXmlDecl, "omit-xml-declaration");
        }
        if (byteOrderMark != null && !byteOrderMark.contains("{")) {
            normalizeOutputBoolean(byteOrderMark, "byte-order-mark");
        }
        if (elem.hasAttribute("escape-uri-attributes")) {
            String eua = elem.getAttribute("escape-uri-attributes").trim();
            if (!eua.contains("{")) {
                normalizeOutputBoolean(eua, "escape-uri-attributes");
            }
        }
        if (elem.hasAttribute("include-content-type")) {
            String ict = elem.getAttribute("include-content-type").trim();
            if (!ict.contains("{")) {
                normalizeOutputBoolean(ict, "include-content-type");
            }
        }
        if (doctypePublic != null && !doctypePublic.contains("{")) {
            if (!de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
                throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:result-document: " + doctypePublic);
            }
        }
        Map<String, String> inScopeNamespaces = getInScopeNamespaces(elem);
        List<XsltInstruction> children = parseInstructionList(elem);
        return new ResultDocumentInstruction(href, format, method, indent, omitXmlDecl, encoding, byteOrderMark, cdataSectionElements, doctypePublic, doctypeSystem, mediaType, standalone, outputVersion, useCharacterMaps, inScopeNamespaces, htmlVersion, allowDuplicateNames, children);
    }

    private SequenceInstruction parseSequence(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                if (!"select".equals(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:sequence must not have a '" + name + "' attribute");
                }
            }
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPathWithContext(select, elem) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3185", "xsl:sequence cannot have both a select attribute and non-empty content");
        }
        return new SequenceInstruction(select, selectAst, children);
    }

    private boolean parseBooleanAttribute(String val, String attrName) {
        if ("yes".equals(val) || "true".equals(val) || "1".equals(val)) {
            return true;
        } else if ("no".equals(val) || "false".equals(val) || "0".equals(val)) {
            return false;
        } else {
            throw new XsltStaticError("XTSE0020", "Invalid value for " + attrName + ": " + val);
        }
    }

    private void validateValidationAttribute(String rawVal, String elemName) {
        String val = rawVal != null ? rawVal.trim() : null;
        if ("strict".equals(val)) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (validation=\"" + rawVal + "\" on " + elemName + ")");
        } else if (!"preserve".equals(val) && !"strip".equals(val) && !"lax".equals(val)) {
            throw new XsltStaticError("XTSE0020", "Invalid value for validation attribute on " + elemName + ": " + rawVal);
        }
    }

    private CopyInstruction parseCopy(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        boolean copyNamespaces = true;
        boolean inheritNamespaces = true;
        String validation = null;
        String type = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select", "use-attribute-sets" -> {}
                    case "copy-namespaces" -> {
                        copyNamespaces = parseBooleanAttribute(attr.getNodeValue().trim(), "copy-namespaces");
                    }
                    case "inherit-namespaces" -> {
                        inheritNamespaces = parseBooleanAttribute(attr.getNodeValue().trim(), "inherit-namespaces");
                    }
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        validateValidationAttribute(validation, "xsl:copy");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> {
                        if (!STANDARD_ATTRIBUTES.contains(name) && !isForwardsCompatible(elem)) {
                            throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:copy>");
                        }
                    }
                }
            }
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy)");
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        if (select == null && isInsideFunction(elem) && !isInsideFocusSettingInstruction(elem)) {
            throw new XsltTypeError("XTTE0945", "xsl:copy without select inside xsl:function has no context item");
        }
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<String> useAttributeSets = parseUseAttributeSets(elem.getAttribute("use-attribute-sets"));
        List<XsltInstruction> children = parseInstructionList(elem);
        return new CopyInstruction(select, selectAst, copyNamespaces, inheritNamespaces, useAttributeSets, children);
    }

    private static boolean isInsideFunction(Node node) {
        Node curr = node != null ? node.getParentNode() : null;
        while (curr != null) {
            if (curr.getNodeType() == Node.ELEMENT_NODE) {
                String uri = curr.getNamespaceURI();
                String local = curr.getLocalName() != null ? curr.getLocalName() : curr.getNodeName();
                if (XSLT_NS.equals(uri) && "function".equals(local)) {
                    return true;
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

    private static boolean isInsideFocusSettingInstruction(Node node) {
        Node curr = node != null ? node.getParentNode() : null;
        while (curr != null) {
            if (curr.getNodeType() == Node.ELEMENT_NODE) {
                String uri = curr.getNamespaceURI();
                String local = curr.getLocalName() != null ? curr.getLocalName() : curr.getNodeName();
                if (XSLT_NS.equals(uri)) {
                    if ("for-each".equals(local) || "for-each-group".equals(local) || "iterate".equals(local)) {
                        return true;
                    }
                    if ("function".equals(local)) {
                        return false;
                    }
                }
            }
            curr = curr.getParentNode();
        }
        return false;
    }

    private CopyOfInstruction parseCopyOf(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        boolean copyNamespaces = true;
        String validation = null;
        String type = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select" -> {}
                    case "copy-namespaces" -> {
                        copyNamespaces = parseBooleanAttribute(attr.getNodeValue().trim(), "copy-namespaces");
                    }
                    case "copy-accumulators" -> {
                        parseBooleanAttribute(attr.getNodeValue().trim(), "copy-accumulators");
                    }
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        validateValidationAttribute(validation, "xsl:copy-of");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> {
                        if (!STANDARD_ATTRIBUTES.contains(name) && !isForwardsCompatible(elem)) {
                            throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:copy-of>");
                        }
                    }
                }
            }
        }
        if (!elem.hasAttribute("select")) {
            throw new XsltStaticError("XTSE0010", "xsl:copy-of requires a select attribute");
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:copy-of");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:copy-of)");
        }

        List<XsltInstruction> children = parseInstructionList(elem);
        if (!children.isEmpty()) {
            throw new XsltStaticError("XTSE0260", "xsl:copy-of element must be empty");
        }

        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = parseXPath(select);
        return new CopyOfInstruction(select, selectAst, copyNamespaces);
    }

    private Map<String, String> getInScopeNamespaces(Element elem) {
        Map<String, String> nsMap = new HashMap<>();
        Node curr = elem;
        while (curr instanceof Element e) {
            NamedNodeMap attrs = e.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                String name = attr.getNodeName();
                if ("xmlns".equals(name)) {
                    nsMap.putIfAbsent("", attr.getNodeValue());
                } else if (name.startsWith("xmlns:")) {
                    String prefix = name.substring(6);
                    nsMap.putIfAbsent(prefix, attr.getNodeValue());
                }
            }
            curr = curr.getParentNode();
        }
        return nsMap;
    }

    private Map<String, String> getLiteralResultNamespaces(Element elem) {
        Map<String, String> nsMap = getInScopeNamespaces(elem);
        Set<String> excludedPrefixes = new HashSet<>();
        boolean excludeAll = false;

        Node curr = elem;
        while (curr instanceof Element e) {
            String excl = null;
            if (XSLT_NS.equals(e.getNamespaceURI())) {
                if (e.hasAttribute("exclude-result-prefixes")) {
                    excl = e.getAttribute("exclude-result-prefixes");
                }
            } else {
                if (e.hasAttributeNS(XSLT_NS, "exclude-result-prefixes")) {
                    excl = e.getAttributeNS(XSLT_NS, "exclude-result-prefixes");
                } else if (e.hasAttribute("xsl:exclude-result-prefixes")) {
                    excl = e.getAttribute("xsl:exclude-result-prefixes");
                }
            }
            if (excl != null) {
                for (String p : excl.trim().split("\s+")) {
                    if ("#all".equals(p)) {
                        excludeAll = true;
                    } else if ("#default".equals(p)) {
                        excludedPrefixes.add("");
                    } else if (!p.isEmpty()) {
                        excludedPrefixes.add(p);
                    }
                }
            }
            curr = curr.getParentNode();
        }

        Map<String, String> result = new HashMap<>();
        String elemPrefix = elem.getPrefix() != null ? elem.getPrefix() : "";
        Set<String> usedPrefixes = new HashSet<>();
        usedPrefixes.add(elemPrefix);
        NamedNodeMap attrs = elem.getAttributes();
        if (attrs != null) {
            for (int i = 0; i < attrs.getLength(); i++) {
                Node attr = attrs.item(i);
                if (attr.getPrefix() != null && !attr.getPrefix().isEmpty() && !"xmlns".equals(attr.getPrefix())) {
                    usedPrefixes.add(attr.getPrefix());
                }
            }
        }
        for (var entry : nsMap.entrySet()) {
            String p = entry.getKey();
            String u = entry.getValue();
            if (XSLT_NS.equals(u)) {
                continue;
            }
            if (excludeAll && !usedPrefixes.contains(p)) {
                continue;
            }
            if (excludedPrefixes.contains(p) && !usedPrefixes.contains(p)) {
                continue;
            }
            result.put(p, u);
        }
        return result;
    }

    
    private NumberInstruction parseNumber(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"value".equals(aname) && !"select".equals(aname) && !"level".equals(aname)
                        && !"count".equals(aname) && !"from".equals(aname) && !"format".equals(aname)
                        && !"lang".equals(aname) && !"letter-value".equals(aname) && !"ordinal".equals(aname)
                        && !"start-at".equals(aname) && !"grouping-separator".equals(aname) && !"grouping-size".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:number>");
                    }
                }
            }
        }

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain child elements");
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getNodeValue().isBlank()) {
                    throw new XsltStaticError("XTSE0010", "<xsl:number> must not contain text content");
                }
            }
        }

        String value = elem.hasAttribute("value") ? elem.getAttribute("value").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        String level = elem.hasAttribute("level") ? elem.getAttribute("level").trim() : "single";
        String count = elem.hasAttribute("count") ? elem.getAttribute("count").trim() : null;
        String from = elem.hasAttribute("from") ? elem.getAttribute("from").trim() : null;

        if (value != null) {
            if (select != null || elem.hasAttribute("level") || count != null || from != null) {
                throw new XsltStaticError("XTSE0975", "If 'value' is present on <xsl:number>, none of 'select', 'level', 'count', or 'from' may be specified");
            }
        }

        if (elem.hasAttribute("level") && !("single".equals(level) || "multiple".equals(level) || "any".equals(level))) {
            throw new XsltStaticError("XTSE0020", "Invalid 'level' attribute on <xsl:number>: " + level);
        }

        String format = elem.hasAttribute("format") ? elem.getAttribute("format") : "1";
        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String letterValue = elem.hasAttribute("letter-value") ? elem.getAttribute("letter-value").trim() : null;
        String ordinal = elem.hasAttribute("ordinal") ? elem.getAttribute("ordinal").trim() : null;
        String startAt = elem.hasAttribute("start-at") ? elem.getAttribute("start-at").trim() : null;
        String groupingSeparator = elem.hasAttribute("grouping-separator") ? elem.getAttribute("grouping-separator").trim() : null;
        String groupingSize = elem.hasAttribute("grouping-size") ? elem.getAttribute("grouping-size").trim() : null;

        if (startAt != null && !startAt.contains("{")) {
            if (startAt.isBlank()) {
                throw new XsltStaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must not be empty");
            }
            String[] tokens = startAt.trim().split("\\s+");
            for (String tok : tokens) {
                if (!tok.matches("^[+-]?\\d+$")) {
                    throw new XsltStaticError("XTSE0020", "Attribute 'start-at' on <xsl:number> must be a whitespace-separated list of integers: " + startAt);
                }
            }
        }

        if (lang != null && !lang.contains("{")) {
            if (!lang.isEmpty() && !lang.matches("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$")) {
                throw new XsltStaticError("XTSE0020", "Attribute 'lang' on <xsl:number> must be a valid language code: " + lang);
            }
        }

        boolean backwardsCompatible = false;
        try {
            backwardsCompatible = Double.parseDouble(currentVersion()) < 2.0;
        } catch (Exception ignored) {}

        XPathNode countAst = null;
        if (count != null) {
            try {
                countAst = XPathParser.parse(count, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
                checkPatternVariables(countAst, Set.of(), Set.of());
            } catch (XsltStaticError e) {
                throw e;
            } catch (Exception ignored) {}
        }
        XPathNode fromAst = null;
        if (from != null) {
            try {
                fromAst = XPathParser.parse(from, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
                checkPatternVariables(fromAst, Set.of(), Set.of());
            } catch (XsltStaticError e) {
                throw e;
            } catch (Exception ignored) {}
        }
        XPathNode valueAst = value != null ? parseXPath(value) : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        return new NumberInstruction(value, valueAst, select, selectAst, level, count, countAst, from, fromAst, format, lang, letterValue, ordinal, startAt, groupingSeparator, groupingSize, backwardsCompatible);
    }

    private AssertInstruction parseAssert(Element elem) {
        if (!elem.hasAttribute("test")) {
            throw new XsltStaticError("XTSE0020", "Missing required 'test' attribute on <xsl:assert>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"test".equals(aname) && !"error-code".equals(aname) && !"select".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:assert>");
                    }
                }
            }
        }
        String test = elem.getAttribute("test").trim();
        XPathNode testAst = parseXPath(test);
        String errorCode = elem.hasAttribute("error-code") ? elem.getAttribute("error-code").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "<xsl:assert> cannot have both 'select' and sequence constructor children");
        }
        return new AssertInstruction(test, testAst, errorCode, select, selectAst, children);
    }

    private WherePopulatedInstruction parseWherePopulated(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!isForwardsCompatible()) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:where-populated>");
                }
            }
        }
        List<XsltInstruction> children = parseInstructionList(elem);
        return new WherePopulatedInstruction(children);
    }

    private SourceDocumentInstruction parseSourceDocument(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("href", "streamable", "use-accumulators", "validation", "type", "version").contains(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:source-document>");
                    }
                }
            }
        }

        if (!elem.hasAttribute("href")) {
            throw new XsltStaticError("XTSE0010", "xsl:source-document requires an href attribute");
        }
        String href = elem.getAttribute("href").trim();

        String streamable = elem.hasAttribute("streamable") ? elem.getAttribute("streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid boolean value for streamable on xsl:source-document: " + streamable);
        }

        String validation = elem.hasAttribute("validation") ? elem.getAttribute("validation").trim() : null;
        if (validation != null) {
            validateValidationAttribute(validation, "xsl:source-document");
        }
        String type = elem.hasAttribute("type") ? elem.getAttribute("type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:source-document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:source-document)");
        }

        String useAccumulators = elem.hasAttribute("use-accumulators") ? elem.getAttribute("use-accumulators").trim() : null;
        if (useAccumulators != null && !useAccumulators.isEmpty()) {
            Map<String, Element> decAccs = !declaredAccumulatorsStack.get().isEmpty() ? declaredAccumulatorsStack.get().peek() : Map.of();
            for (String token : useAccumulators.split("\\s+")) {
                if (token.isEmpty() || "#all".equals(token) || "#none".equals(token)) continue;
                String qnameKey;
                if (token.startsWith("Q{")) {
                    qnameKey = token;
                } else if (token.contains(":")) {
                    String p = token.substring(0, token.indexOf(':'));
                    String l = token.substring(token.indexOf(':') + 1);
                    String u = elem.lookupNamespaceURI(p);
                    if (u == null) {
                        throw new XsltStaticError("XTSE0280", "Undeclared prefix in use-accumulators: " + p);
                    }
                    qnameKey = "Q{" + u + "}" + l;
                } else {
                    qnameKey = token;
                }
                if (!decAccs.containsKey(qnameKey) && !decAccs.containsKey(token)) {
                    throw new XsltStaticError("XTSE0130", "Accumulator '" + token + "' in use-accumulators is not declared");
                }
            }
        }
        String baseUri = elem.getBaseURI();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = currentBaseUri();
        }
        List<XsltInstruction> fallbacks = extractFallbacks(elem);
        List<XsltInstruction> children = parseInstructionList(elem);

        return new SourceDocumentInstruction(href, baseUri, streamable, useAccumulators, validation, type, children, fallbacks);
    }

    private ForkInstruction parseFork(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("version", "exclude-result-prefixes", "extension-element-prefixes",
                        "xpath-default-namespace", "default-collation", "default-mode", "use-when").contains(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:fork>");
                    }
                }
            }
        }

        List<XsltInstruction> fallbacks = extractFallbacks(elem);
        List<XsltInstruction> children = parseInstructionList(elem);
        return new ForkInstruction(children, fallbacks);
    }


    private MergeInstruction parseMerge(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!isForwardsCompatible()) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge>");
                }
            }
        }

        List<MergeSourceDefinition> sources = new ArrayList<>();
        List<XsltInstruction> actionChildren = new ArrayList<>();
        List<XsltInstruction> fallbacks = null;
        boolean seenAction = false;

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element childElem = (Element) child;
            if (XSLT_NS.equals(childElem.getNamespaceURI())) {
                String localName = childElem.getLocalName();
                if ("merge-source".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:merge-source must appear before xsl:merge-action");
                    }
                    sources.add(parseMergeSource(childElem));
                } else if ("merge-action".equals(localName)) {
                    if (seenAction) {
                        throw new XsltStaticError("XTSE0010", "At most one xsl:merge-action allowed in xsl:merge");
                    }
                    seenAction = true;
                    NamedNodeMap aAttrs = childElem.getAttributes();
                    for (int a = 0; a < aAttrs.getLength(); a++) {
                        Node attr = aAttrs.item(a);
                        String aname = attr.getNodeName();
                        if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                            if (!isForwardsCompatible()) {
                                throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-action>");
                            }
                        }
                    }
                    actionChildren.addAll(parseInstructionList(childElem));
                } else if ("fallback".equals(localName)) {
                    if (!seenAction) {
                        throw new XsltStaticError("XTSE0010", "xsl:fallback can appear only after xsl:merge-action child element in xsl:merge");
                    }
                    if (fallbacks == null) {
                        fallbacks = new ArrayList<>();
                    }
                    fallbacks.addAll(parseInstructionList(childElem));
                } else {
                    throw new XsltStaticError("XTSE0010", "Unexpected child element of xsl:merge: " + localName);
                }
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:merge");
            }
        }

        if (sources.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:merge must contain at least one xsl:merge-source");
        }
        if (!seenAction) {
            throw new XsltStaticError("XTSE0010", "xsl:merge must contain an xsl:merge-action element");
        }

        // Validate consistency across merge sources
        Set<String> seenNames = new HashSet<>();
        for (MergeSourceDefinition src : sources) {
            if (src.name() != null && !src.name().isEmpty()) {
                if (!seenNames.add(src.name())) {
                    throw new XsltStaticError("XTSE3190", "Duplicate xsl:merge-source name: " + src.name());
                }
            }
        }
        int firstSourceKeyCount = sources.get(0).mergeKeys().size();
        for (MergeSourceDefinition src : sources) {
            if (src.mergeKeys().size() != firstSourceKeyCount) {
                throw new XsltStaticError("XTSE2200", "All xsl:merge-source elements within xsl:merge must have the same number of merge keys");
            }
        }

        return new MergeInstruction(sources, actionChildren, fallbacks);
    }

    private MergeSourceDefinition parseMergeSource(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("name", "for-each-item", "for-each-source", "for-each-stream", "select", "sort-before-merge", "streamable", "use-accumulators", "validation", "type").contains(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-source>");
                    }
                }
            }
        }

        String name = elem.hasAttribute("name") ? elem.getAttribute("name").trim() : null;
        if (name != null) {
            if (!isValidNCName(name) && !isValidQName(name)) {
                throw new XsltStaticError("XTSE0020", "Invalid name attribute on xsl:merge-source: " + name);
            }
        }

        String forEachItem = elem.hasAttribute("for-each-item") ? elem.getAttribute("for-each-item").trim() : null;
        String forEachSource = elem.hasAttribute("for-each-source") ? elem.getAttribute("for-each-source").trim() : (elem.hasAttribute("for-each-stream") ? elem.getAttribute("for-each-stream").trim() : null);
        if (forEachItem != null && forEachSource != null) {
            throw new XsltStaticError("XTSE3195", "Cannot specify both for-each-item and for-each-source on xsl:merge-source");
        }

        if (!elem.hasAttribute("select")) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source requires a select attribute");
        }
        String select = elem.getAttribute("select").trim();

        String sortBeforeMerge = elem.hasAttribute("sort-before-merge") ? elem.getAttribute("sort-before-merge").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(sortBeforeMerge)) {
            throw new XsltStaticError("XTSE0020", "Invalid sort-before-merge attribute on xsl:merge-source: " + sortBeforeMerge);
        }

        String streamable = elem.hasAttribute("streamable") ? elem.getAttribute("streamable").trim() : "no";
        if (!Set.of("yes", "no", "true", "false", "1", "0").contains(streamable)) {
            throw new XsltStaticError("XTSE0020", "Invalid streamable attribute on xsl:merge-source: " + streamable);
        }


        String validation = elem.hasAttribute("validation") ? elem.getAttribute("validation").trim() : null;
        if (validation != null) {
            validateValidationAttribute(validation, "xsl:merge-source");
        }
        String type = elem.hasAttribute("type") ? elem.getAttribute("type").trim() : null;
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:merge-source");
        }
        if (forEachSource == null && (validation != null || type != null)) {
            throw new XsltStaticError("XTSE0020", "The validation and type attributes must be absent if for-each-source is absent on xsl:merge-source");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:merge-source)");
        }

        List<MergeKeyDefinition> mergeKeys = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() != Node.ELEMENT_NODE) continue;
            Element childElem = (Element) child;
            if (XSLT_NS.equals(childElem.getNamespaceURI()) && "merge-key".equals(childElem.getLocalName())) {
                mergeKeys.add(parseMergeKey(childElem));
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element of xsl:merge-source: " + childElem.getLocalName());
            }
        }

        if (mergeKeys.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:merge-source must contain at least one xsl:merge-key");
        }

        String baseUri = elem.getBaseURI();
        if (baseUri == null || baseUri.isEmpty()) {
            baseUri = currentBaseUri();
        }
        XPathNode forEachItemAst = (forEachItem != null && !forEachItem.isEmpty()) ? parseXPathWithContext(forEachItem, elem) : null;
        XPathNode forEachSourceAst = (forEachSource != null && !forEachSource.isEmpty()) ? parseXPathWithContext(forEachSource, elem) : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? parseXPathWithContext(select, elem) : null;
        return new MergeSourceDefinition(name, forEachItem, forEachItemAst, forEachSource, forEachSourceAst, select, selectAst, sortBeforeMerge, streamable, validation, mergeKeys, baseUri);
    }

    private MergeKeyDefinition parseMergeKey(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!Set.of("select", "lang", "order", "collation", "data-type", "case-order").contains(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:merge-key>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3200", "xsl:merge-key cannot have both a select attribute and non-empty content");
        }
        if (select == null && children.isEmpty()) {
            select = ".";
        }

        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String order = elem.hasAttribute("order") ? elem.getAttribute("order").trim() : null;
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        String dataType = elem.hasAttribute("data-type") ? elem.getAttribute("data-type").trim() : null;

        String caseOrder = elem.hasAttribute("case-order") ? elem.getAttribute("case-order").trim() : null;
        XPathNode selectAst = (select != null && !select.isEmpty()) ? parseXPathWithContext(select, elem) : null;
        return new MergeKeyDefinition(select, selectAst, lang, order, collation, dataType, caseOrder, children);
    }

    private OnEmptyInstruction parseOnEmpty(Element elem) {
        if (insideConditionalConstructor.get()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:on-empty>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        insideConditionalConstructor.set(true);
        List<XsltInstruction> children;
        try {
            children = parseInstructionList(elem);
        } finally {
            insideConditionalConstructor.set(false);
        }
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-empty cannot have both a select attribute and non-empty content");
        }
        return new OnEmptyInstruction(select, selectAst, children);
    }

    private OnNonEmptyInstruction parseOnNonEmpty(Element elem) {
        if (insideConditionalConstructor.get()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot be contained within another xsl:on-empty or xsl:on-non-empty instruction");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:on-non-empty>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        insideConditionalConstructor.set(true);
        List<XsltInstruction> children;
        try {
            children = parseInstructionList(elem);
        } finally {
            insideConditionalConstructor.set(false);
        }
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:on-non-empty cannot have both a select attribute and non-empty content");
        }
        return new OnNonEmptyInstruction(select, selectAst, children);
    }

    private CommentInstruction parseComment(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:comment>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:comment cannot have both a select attribute and non-empty content");
        }
        return new CommentInstruction(select, selectAst, children);
    }

    private ProcessingInstructionInstruction parseProcessingInstruction(Element elem) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:processing-instruction>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"select".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:processing-instruction>");
                    }
                }
            }
        }

        String rawName = elem.getAttribute("name");
        String name = rawName.contains("{") ? rawName : resolveQName(elem, rawName);
        if (!name.contains("{")) {
            if (!isValidNCName(name) || "xml".equalsIgnoreCase(name)) {
                throw new XsltDynamicError("XTDE0890", "Invalid processing instruction name: " + name);
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:processing-instruction cannot have both a select attribute and non-empty content");
        }
        return new ProcessingInstructionInstruction(name, select, selectAst, children);
    }

    private ElementInstruction parseElement(Element elem) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:element>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"namespace".equals(aname) && !"inherit-namespaces".equals(aname)
                        && !"use-attribute-sets".equals(aname) && !"type".equals(aname) && !"validation".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:element>");
                    }
                }
            }
        }

        if (elem.hasAttribute("inherit-namespaces")) {
            String inh = elem.getAttribute("inherit-namespaces").trim();
            if (!"yes".equals(inh) && !"no".equals(inh) && !"true".equals(inh) && !"false".equals(inh) && !"1".equals(inh) && !"0".equals(inh)) {
                throw new XsltStaticError("XTSE0020", "Invalid value for inherit-namespaces: " + inh);
            }
        }

        String name = elem.getAttribute("name").trim();
        if (name.contains("#")) {
            name = name.substring(0, name.indexOf('#'));
        }
        String ns = elem.hasAttribute("namespace") ? elem.getAttribute("namespace").trim() : null;

        Map<String, String> inScopeNs = getInScopeNamespaces(elem);
        String defaultNs = currentXpathDefaultNamespace();

        if (!name.contains("{")) {
            if (!isValidQName(name)) {
                throw new XsltDynamicError("XTDE0820", "Invalid QName in xsl:element name: " + name);
            }
            if (name.equals("xmlns") || name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0830", "xsl:element name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0830", "Undeclared prefix in xsl:element name: " + prefix);
                }
            }
        }

        List<String> useAttributeSets = parseUseAttributeSets(elem.getAttribute("use-attribute-sets"));
        List<XsltInstruction> children = parseInstructionList(elem);
        return new ElementInstruction(INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, defaultNs, useAttributeSets, children);
    }

    private AttributeInstruction parseAttribute(Element elem) {
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing required attribute 'name' on <xsl:attribute>");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"namespace".equals(aname) && !"select".equals(aname)
                        && !"separator".equals(aname) && !"type".equals(aname) && !"validation".equals(aname)
                        && !STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:attribute>");
                    }
                }
            }
        }

        String name = elem.getAttribute("name").trim();
        String ns = elem.hasAttribute("namespace") ? elem.getAttribute("namespace").trim() : null;
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;

        Map<String, String> inScopeNs = getInScopeNamespaces(elem);

        if (!name.contains("{")) {
            if (!isValidQName(name)) {
                throw new XsltDynamicError("XTDE0850", "Invalid QName in xsl:attribute name: " + name);
            }
            if (name.equals("xmlns") || name.startsWith("xmlns:")) {
                throw new XsltDynamicError("XTDE0850", "xsl:attribute name cannot be 'xmlns' or start with 'xmlns:'");
            }
            if (name.contains(":") && ns == null) {
                String prefix = name.substring(0, name.indexOf(':'));
                if (!"xml".equals(prefix) && !inScopeNs.containsKey(prefix)) {
                    throw new XsltDynamicError("XTDE0860", "Undeclared prefix in xsl:attribute name: " + prefix);
                }
            }
        }

        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        return new AttributeInstruction(INSTRUCTION_ID_COUNTER.getAndIncrement(), name, ns, inScopeNs, select, selectAst, children);
    }

    private XsltInstruction parseText(Element elem) {
        List<XsltInstruction> list = new ArrayList<>();
        parseTextInto(elem, list);
        if (list.isEmpty()) return new TextInstruction("", false);
        if (list.size() == 1) return list.get(0);
        return new SequenceInstruction(null, null, list);
    }

    private NextMatchInstruction parseNextMatch(Element elem) {
        if (templateDepth.get() <= 0) {
            throw new XsltStaticError("XTSE0010", "xsl:next-match is only allowed within an xsl:template or xsl:attribute-set");
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        List<XsltInstruction> fallbacks = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI())) {
                    if ("with-param".equals(childElem.getLocalName())) {
                        withParams.add(parseWithParam(childElem));
                    } else if ("fallback".equals(childElem.getLocalName())) {
                        fallbacks.addAll(parseInstructionList(childElem));
                    }
                }
            }
        }
        return new NextMatchInstruction(withParams, fallbacks);
    }

    private ApplyImportsInstruction parseApplyImports(Element elem) {
        validateAllowedAttributes(elem, Set.of());
        if (templateDepth.get() <= 0) {
            throw new XsltStaticError("XTSE0010", "xsl:apply-imports is only allowed within an xsl:template or xsl:attribute-set");
        }
        org.w3c.dom.NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String attrName = attr.getNodeName();
            if ("xmlns".equals(attrName) || attrName.startsWith("xmlns:")) {
                continue;
            }
            if ("select".equals(attr.getLocalName()) || "mode".equals(attr.getLocalName())) {
                throw new XsltStaticError("XTSE0020", "xsl:apply-imports must not have a '" + attr.getLocalName() + "' attribute");
            }
        }

        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem));
                } else {
                    throw new XsltStaticError("XTSE0010", "xsl:apply-imports allows only xsl:with-param children, but found: " + childElem.getTagName());
                }
            }
        }
        return new ApplyImportsInstruction(withParams);
    }

    private ApplyTemplatesInstruction parseApplyTemplates(Element elem) {
        validateAllowedAttributes(elem, Set.of("select", "mode"));
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        String mode = null;
        if (elem.hasAttribute("mode")) {
            mode = elem.getAttribute("mode").trim();
            if (mode.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode attribute on xsl:apply-templates cannot be empty");
            }
            if ("#all".equals(mode)) {
                throw new XsltStaticError("XTSE0550", "#all is not allowed in xsl:apply-templates mode attribute");
            }
            if (!"#current".equals(mode) && !"#default".equals(mode) && !"#unnamed".equals(mode)) {
                if (!mode.startsWith("Q{") && (mode.contains("{") || mode.contains("}"))) {
                    throw new XsltStaticError("XTSE0020", "AVT is not allowed in xsl:apply-templates mode attribute: " + mode);
                }
                if (!isValidQName(mode)) {
                    throw new XsltStaticError("XTSE0550", "Invalid mode attribute on xsl:apply-templates: " + mode);
                }
            }
            mode = resolveModeQName(elem, mode);
        } else if (elem.hasAttribute("default-mode")) {
            mode = resolveModeQName(elem, elem.getAttribute("default-mode").trim());
        } else if (!defaultModeStack.get().isEmpty()) {
            mode = defaultModeStack.get().peek();
        }
        boolean checkApplyModes = !declaredModesRequiredStack.get().isEmpty() && declaredModesRequiredStack.get().peek();
        Set<String> declaredApplyNames = !declaredModeNamesStack.get().isEmpty() ? declaredModeNamesStack.get().peek() : Set.of();
        String currentDefMode = !defaultModeStack.get().isEmpty() ? defaultModeStack.get().peek() : "#default";
        if (checkApplyModes) {
            String effectiveMode = mode != null ? mode : currentDefMode;
            String lookupMode = "#unnamed".equals(effectiveMode) ? "#default" : effectiveMode;
            if (!"#current".equals(effectiveMode) && !declaredApplyNames.contains(lookupMode) && !declaredApplyNames.contains(effectiveMode)) {
                throw new XsltStaticError("XTSE3085", "Mode '" + effectiveMode + "' used on xsl:apply-templates is not declared");
            }
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        List<SortInstruction> sorts = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem));
                } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    sorts.add(parseSort(childElem, sorts.isEmpty()));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:sort and xsl:with-param allowed inside xsl:apply-templates, found: <" + childElem.getNodeName() + ">");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:apply-templates");
                }
            }
        }
        return new ApplyTemplatesInstruction(select, selectAst, mode, withParams, sorts, getInScopeDefaultCollation(elem));
    }

    private ParamInstruction parseParam(Element elem) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:param must have a name attribute");
        }
        String name = resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:param name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        boolean tunnel = false;
        if (elem.hasAttribute("tunnel")) {
            String t = elem.getAttribute("tunnel").trim();
            if (!isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        boolean required = false;
        if (elem.hasAttribute("required")) {
            String req = elem.getAttribute("required").trim();
            if (!isBooleanLiteral(req)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for required attribute: '" + req + "'");
            }
            required = "yes".equals(req) || "true".equals(req) || "1".equals(req);
        }
        List<XsltInstruction> body = parseInstructionList(elem);
        if (required && (select != null || !body.isEmpty())) {
            throw new XsltStaticError("XTSE0010", "xsl:param with required='yes' cannot have a select attribute or content");
        }
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : parseXPath(select);
            body = List.of();
        }
        SequenceType asType = elem.hasAttribute("as") ? parseSequenceType(elem.getAttribute("as").trim(), elem) : null;
        validateStaticSequenceType(name, asType, select, selectAst, body, true);
        return new ParamInstruction(name, select, selectAst, tunnel, required, body, asType);
    }

    private WithParamInstruction parseWithParam(Element elem) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:with-param must have a name attribute");
        }
        String name = resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:with-param name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        boolean tunnel = false;
        if (elem.hasAttribute("tunnel")) {
            String t = elem.getAttribute("tunnel").trim();
            if (!isBooleanLiteral(t)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for tunnel attribute: '" + t + "'");
            }
            tunnel = "yes".equals(t) || "true".equals(t) || "1".equals(t);
        }
        List<XsltInstruction> body = parseInstructionList(elem);
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : parseXPath(select);
            body = List.of();
        }
        boolean isParam = "param".equals(elem.getLocalName()) || "with-param".equals(elem.getLocalName());
        SequenceType asType = elem.hasAttribute("as") ? parseSequenceType(elem.getAttribute("as").trim(), elem) : null;
        validateStaticSequenceType(name, asType, select, selectAst, body, isParam);
        return new WithParamInstruction(name, select, selectAst, tunnel, body, asType);
    }

    private ValueOfInstruction parseValueOf(Element elem) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        boolean doe = false;
        if (elem.hasAttribute("disable-output-escaping")) {
            String val = elem.getAttribute("disable-output-escaping").trim();
            doe = parseDisableOutputEscaping(val);
        }
        String separator = elem.hasAttribute("separator") ? elem.getAttribute("separator") : (select != null ? " " : "");

        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                body.add(parseInstruction(childElem));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body);
            }
        }
        if (select != null && !body.isEmpty()) {
            boolean onlyFallback = true;
            for (XsltInstruction childInst : body) {
                if (!(childInst instanceof FallbackInstruction)) {
                    onlyFallback = false;
                    break;
                }
            }
            if (!onlyFallback) {
                throw new XsltStaticError("XTSE0870", "xsl:value-of cannot have both a select attribute and non-fallback children");
            }
        }

        return new ValueOfInstruction(select, selectAst, doe, separator, body, getInScopeDefaultCollation(elem), currentBaseUri());
    }

        private ForEachInstruction parsePerformSort(Element elem) {
        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = select.isEmpty() ? null : parseXPath(select);
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty()));
                    continue;
                }
                body.add(parseInstruction(childElem));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body);
            }
        }
        if (body.isEmpty()) {
            body.add(new SequenceInstruction(".", parseXPath("."), List.of()));
        }
        return new ForEachInstruction(select, selectAst, sorts, body, currentXpathDefaultNamespace(), getInScopeDefaultCollation(elem));
    }

    private ForEachInstruction parseForEach(Element elem) {
        String select = elem.getAttribute("select").trim();
        XPathNode selectAst = parseXPath(select);
        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty()));
                    continue;
                }
                body.add(parseInstruction(childElem));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body);
            }
        }
        return new ForEachInstruction(select, selectAst, sorts, body, currentXpathDefaultNamespace(), getInScopeDefaultCollation(elem));
    }

    private ForEachGroupInstruction parseForEachGroup(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String local = attr.getLocalName();
            String qname = attr.getNodeName();
            if (qname.startsWith("xmlns") || qname.startsWith("xml:")) {
                continue;
            }
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                String aname = local != null ? local : qname;
                if (!Set.of("select", "group-by", "group-adjacent", "group-starting-with", "group-ending-with",
                        "composite", "collation", "version", "use-when", "default-collation", "default-mode",
                        "xpath-default-namespace", "expand-text").contains(aname)) {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:for-each-group>");
                    }
                }
            }
        }

        String select = elem.getAttribute("select").trim();
        if (select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:for-each-group must have a non-empty select attribute");
        }
        XPathNode selectAst = parseXPath(select);
        String groupBy = elem.hasAttribute("group-by") ? elem.getAttribute("group-by").trim() : null;
        XPathNode groupByAst = groupBy != null ? parseXPath(groupBy) : null;
        String groupAdjacent = elem.hasAttribute("group-adjacent") ? elem.getAttribute("group-adjacent").trim() : null;
        XPathNode groupAdjacentAst = groupAdjacent != null ? parseXPath(groupAdjacent) : null;
        String groupStartingWith = elem.hasAttribute("group-starting-with") ? elem.getAttribute("group-starting-with").trim() : null;
        XPathNode groupStartingWithAst = null;
        if (groupStartingWith != null) {
            try {
                groupStartingWithAst = XPathParser.parse(groupStartingWith, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupStartingWith, e);
            }
            
        }

        String groupEndingWith = elem.hasAttribute("group-ending-with") ? elem.getAttribute("group-ending-with").trim() : null;
        XPathNode groupEndingWithAst = null;
        if (groupEndingWith != null) {
            try {
                groupEndingWithAst = XPathParser.parse(groupEndingWith, currentXpathDefaultNamespace(), getInScopeNamespaces(elem));
            } catch (XsltStaticError e) {
                if ("XPST0003".equals(e.getErrorCode())) {
                    throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupEndingWith, e);
                }
                throw e;
            } catch (Exception e) {
                throw new XsltStaticError("XTSE0340", "Invalid match pattern syntax: " + groupEndingWith, e);
            }
            
        }

        int groupAttrCount = (groupBy != null ? 1 : 0) + (groupAdjacent != null ? 1 : 0)
                + (groupStartingWith != null ? 1 : 0) + (groupEndingWith != null ? 1 : 0);
        if (groupAttrCount != 1) {
            throw new XsltStaticError("XTSE1080", "xsl:for-each-group must have exactly one of group-by, group-adjacent, group-starting-with, group-ending-with");
        }

        boolean composite = false;
        if (elem.hasAttribute("composite")) {
            String compVal = elem.getAttribute("composite").trim();
            if ("yes".equals(compVal) || "true".equals(compVal) || "1".equals(compVal)) {
                composite = true;
            } else if ("no".equals(compVal) || "false".equals(compVal) || "0".equals(compVal)) {
                composite = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for composite attribute: " + compVal);
            }
        }

        if (groupBy == null && groupAdjacent == null) {
            if (elem.hasAttribute("collation") || elem.hasAttribute("composite")) {
                throw new XsltStaticError("XTSE1090", "The collation and composite attributes are only allowed when group-by or group-adjacent is specified");
            }
        }

        String bindGroup = elem.hasAttribute("bind-group") ? elem.getAttribute("bind-group").trim() : null;
        String bindGroupingKey = elem.hasAttribute("bind-grouping-key") ? elem.getAttribute("bind-grouping-key").trim() : null;

        List<SortInstruction> sorts = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "sort".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:sort must precede any other content in xsl:" + elem.getLocalName());
                    }
                    sorts.add(parseSort(childElem, sorts.isEmpty()));
                    continue;
                }
                body.add(parseInstruction(childElem));
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body);
            }
        }
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        String defaultCollation = getInScopeDefaultCollation(elem);
        return new ForEachGroupInstruction(
                select, selectAst, groupBy, groupByAst, groupAdjacent, groupAdjacentAst,
                groupStartingWith, groupStartingWithAst, groupEndingWith, groupEndingWithAst,
                bindGroup, bindGroupingKey, collation, defaultCollation, composite, sorts, body
        );
    }

    private FunctionDefinition parseFunction(Element elem) {
        Boolean prevExpand = expandTextStack.get().peek();
        Boolean currentExpand = prevExpand;
        String expVal = extractExpandText(elem);
        if (expVal != null) {
            currentExpand = parseExpandTextValue(expVal);
        }
        expandTextStack.get().push(currentExpand);
        try {
            return parseFunctionInternal(elem);
        } finally {
            expandTextStack.get().pop();
        }
    }

    private FunctionDefinition parseFunctionInternal(Element elem) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").isBlank()) {
            throw new XsltStaticError("XTSE0010", "xsl:function must have a 'name' attribute");
        }
        String name = elem.getAttribute("name").trim();
        if (name.contains("#")) {
            name = name.substring(0, name.indexOf('#'));
        }
        String resolved = resolveQName(elem, name);
        String nsUri;
        String local;
        if (resolved.startsWith("Q{")) {
            int close = resolved.indexOf('}');
            nsUri = resolved.substring(2, close);
            local = resolved.substring(close + 1);
        } else {
            throw new XsltStaticError("XTSE0740", "The name of an xsl:function must have a namespace prefix: " + name);
        }

        if (XSLT_NS.equals(nsUri)
                || "http://www.w3.org/2001/XMLSchema".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/math".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/map".equals(nsUri)
                || "http://www.w3.org/2005/xpath-functions/array".equals(nsUri)) {
            throw new XsltStaticError("XTSE0080", "The name of an xsl:function cannot be in a reserved namespace: " + name);
        }
        String asTypeStr = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        SequenceType asType = asTypeStr != null ? parseSequenceType(asTypeStr, elem) : null;
        String visibility = elem.hasAttribute("visibility") ? elem.getAttribute("visibility").trim() : null;
        if (visibility != null && !VALID_VISIBILITY.contains(visibility)) {
            throw new XsltStaticError("XTSE0020", "Invalid visibility on xsl:function: " + visibility);
        }

        List<ParamInstruction> params = new ArrayList<>();
        Set<String> paramNames = new HashSet<>();
        List<XsltInstruction> body = new ArrayList<>();

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "param".equals(childElem.getLocalName())) {
                    if (!body.isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:param inside xsl:function must precede all other content");
                    }
                    if (childElem.hasAttribute("select")) {
                        throw new XsltStaticError("XTSE0760", "xsl:param inside xsl:function must not have a select attribute: " + childElem.getAttribute("name"));
                    }
                    if (childElem.hasAttribute("tunnel")) {
                        throw new XsltStaticError("XTSE0020", "xsl:param inside xsl:function must not have tunnel attribute (XTSE0760)");
                    }
                    String paramName = childElem.getAttribute("name").trim();
                    if (!paramNames.add(paramName)) {
                        throw new XsltStaticError("XTSE0770", "Duplicate parameter name in xsl:function: " + paramName);
                    }
                    ParamInstruction pi = parseParam(childElem);
                    if (pi.body() != null && !pi.body().isEmpty()) {
                        throw new XsltStaticError("XTSE0760", "xsl:param inside xsl:function must not have a body: " + paramName);
                    }
                    params.add(pi);
                } else {
                    body.add(parseInstruction(childElem));
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                addTextNode(child, body);
            }
        }

        boolean cached = false;
        if (elem.hasAttribute("cache")) {
            String c = elem.getAttribute("cache").trim();
            if ("yes".equals(c) || "true".equals(c) || "1".equals(c)) {
                cached = true;
            } else if ("no".equals(c) || "false".equals(c) || "0".equals(c)) {
                cached = false;
            } else {
                throw new XsltStaticError("XTSE0020", "Invalid cache attribute value on xsl:function: " + c);
            }
        }
        String newEachTime = elem.hasAttribute("new-each-time") ? elem.getAttribute("new-each-time").trim() : "maybe";
        return new FunctionDefinition(name, nsUri != null ? nsUri : "", asTypeStr, visibility, params, body, asType, visibility, cached, newEachTime);
    }

    private SortInstruction parseSort(Element elem) {
        return parseSort(elem, true);
    }

    private SortInstruction parseSort(Element elem, boolean isFirstSort) {
        if (elem.hasAttribute("stable")) {
            if (!isFirstSort) {
                throw new XsltStaticError("XTSE1017", "stable attribute only allowed on first xsl:sort");
            }
            String stable = elem.getAttribute("stable").trim();
            if (!"yes".equals(stable) && !"no".equals(stable) && !"true".equals(stable) && !"false".equals(stable) && !"1".equals(stable) && !"0".equals(stable)) {
                throw new XsltStaticError("XTSE0020", "invalid value for stable attribute: " + stable);
            }
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : ".";
        XPathNode selectAst = parseXPath(select);
        String order = elem.hasAttribute("order") ? elem.getAttribute("order").trim() : "ascending";
        String dataType = elem.hasAttribute("data-type") ? elem.getAttribute("data-type").trim() : "text";
        String caseOrder = elem.hasAttribute("case-order") ? elem.getAttribute("case-order").trim() : null;
        String lang = elem.hasAttribute("lang") ? elem.getAttribute("lang").trim() : null;
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : null;
        return new SortInstruction(select, selectAst, order, dataType, caseOrder, lang, collation);
    }

    private IfInstruction parseIf(Element elem) {
        validateAllowedAttributes(elem, Set.of("test"));
        if (!elem.hasAttribute("test") || elem.getAttribute("test").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:if must have a test attribute");
        }
        String test = elem.getAttribute("test").trim();
        XPathNode testAst = parseXPath(test);
        List<XsltInstruction> body = parseInstructionList(elem);
        return new IfInstruction(test, testAst, body);
    }

    private ChooseInstruction parseChoose(Element elem) {
        validateAllowedAttributes(elem, Set.of());
        List<ChooseInstruction.WhenClause> whenClauses = new ArrayList<>();
        List<XsltInstruction> otherwise = List.of();
        boolean seenOtherwise = false;

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (!XSLT_NS.equals(childElem.getNamespaceURI())) {
                    throw new XsltStaticError("XTSE0010", "Element <" + childElem.getNodeName() + "> is not permitted inside xsl:choose");
                }
                String local = childElem.getLocalName();
                if ("when".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:when cannot follow xsl:otherwise");
                    }
                    validateAllowedAttributes(childElem, Set.of("test"));
                    if (!childElem.hasAttribute("test") || childElem.getAttribute("test").trim().isEmpty()) {
                        throw new XsltStaticError("XTSE0010", "xsl:when must have a test attribute");
                    }
                    String test = childElem.getAttribute("test").trim();
                    XPathNode testAst = parseXPath(test);
                    whenClauses.add(new ChooseInstruction.WhenClause(test, testAst, parseInstructionList(childElem)));
                } else if ("otherwise".equals(local)) {
                    if (seenOtherwise) {
                        throw new XsltStaticError("XTSE0010", "xsl:choose can have at most one xsl:otherwise");
                    }
                    validateAllowedAttributes(childElem, Set.of());
                    seenOtherwise = true;
                    otherwise = parseInstructionList(childElem);
                } else {
                    throw new XsltStaticError("XTSE0010", "Element <xsl:" + local + "> is not permitted inside xsl:choose");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text is not permitted inside xsl:choose");
                }
            }
        }
        if (whenClauses.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:choose must contain at least one xsl:when clause");
        }
        return new ChooseInstruction(whenClauses, otherwise);
    }

    private VariableInstruction parseVariable(Element elem) {
        String varXmlBase = elem.getAttributeNS("http://www.w3.org/XML/1998/namespace", "base");
        if (varXmlBase == null || varXmlBase.isEmpty()) {
            varXmlBase = elem.getAttribute("xml:base");
        }
        boolean pushedVarBaseUri = false;
        if (varXmlBase != null && !varXmlBase.isEmpty()) {
            String cur = currentBaseUri();
            String newBase = de.lyca.dagny.runtime.nodestore.FlatNodeStore.resolveUriString(cur, varXmlBase);
            baseUriStack.get().push(newBase);
            pushedVarBaseUri = true;
        }
        try {
            if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
                throw new XsltStaticError("XTSE0010", "xsl:" + elem.getLocalName() + " must have a name attribute");
            }
            Node parentNode = elem.getParentNode();
            boolean isTopLevel = parentNode != null &&
                    (XSLT_NS.equals(parentNode.getNamespaceURI()) &&
                            Set.of("stylesheet", "transform", "package").contains(parentNode.getLocalName()));
            if (isTopLevel && "param".equals(elem.getLocalName()) && elem.hasAttribute("tunnel")) {
                throw new XsltStaticError("XTSE0020", "xsl:param as stylesheet parameter cannot have tunnel attribute");
            }
            String name = resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:variable name cannot be in XSLT namespace: " + name);
        }
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> body = parseInstructionList(elem);
        if (select == null && body != null && body.size() == 1 && body.get(0) instanceof SequenceInstruction seq && seq.select() != null && (seq.children() == null || seq.children().isEmpty())) {
            select = seq.select();
            selectAst = seq.selectAst() != null ? seq.selectAst() : parseXPath(select);
            body = List.of();
        }
        boolean isParam = "param".equals(elem.getLocalName()) || "with-param".equals(elem.getLocalName());
        SequenceType asType = elem.hasAttribute("as") ? parseSequenceType(elem.getAttribute("as").trim(), elem) : null;
        String asTypeStr = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        String visibility = elem.hasAttribute("visibility") ? elem.getAttribute("visibility").trim() : null;
        if (visibility == null && isCurrentPackage() && isParam && !"with-param".equals(elem.getLocalName())) {
            parentNode = elem.getParentNode();
            boolean inOverride = parentNode != null && "override".equals(parentNode.getLocalName());
            if (!inOverride) {
                visibility = "public";
            }
        }
        if (visibility != null) {
            if (!VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility on variable: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                if (!isCurrentPackage()) {
                    throw new XsltStaticError("XTSE0020", "visibility='abstract' on variable only allowed at package level");
                }
                if (select != null || (body != null && !body.isEmpty())) {
                    throw new XsltStaticError("XTSE3025", "abstract variable must not have select or body");
                }
            }
        }
        if (!"abstract".equals(visibility)) {
            validateStaticSequenceType(name, asType, select, selectAst, body, isParam);
        }
        String elemVer = extractVersion(elem);
        boolean backwardsCompatible = false;
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        } else {
            try {
                backwardsCompatible = Double.parseDouble(currentVersion()) < 2.0;
            } catch (Exception ignored) {}
        }
        return new VariableInstruction(name, select, selectAst, body, asType, visibility, asTypeStr, false, currentBaseUri(), backwardsCompatible);
        } finally {
            if (pushedVarBaseUri) {
                baseUriStack.get().pop();
            }
        }
    }

    private void validateStaticSequenceType(String name, SequenceType asType, String select, XPathNode selectAst, List<XsltInstruction> body, boolean isParam) {
        if (asType == null) {
            return;
        }

        if (select == null && (body == null || body.isEmpty())) {
            if (!isParam && !asType.allowsEmpty()) {
                throw new XsltTypeError("XTTE0570",
                        "Default value () of variable $" + name + " does not match declared type " + asType);
            }
            return;
        }

        if (selectAst != null) {
            Sequence staticVal = inferStaticSequence(selectAst);
            if (staticVal != null) {
                if (staticVal.isEmpty()) {
                    if (asType.allowsEmpty()) {
                        return;
                    }
                    String errCode = isParam ? "XTTE0590" : "XTTE0570";
                    throw new XsltTypeError(errCode,
                            "Static value () of " + (isParam ? "param $" : "variable $") + name + " does not match declared type " + asType);
                }
                if (!asType.matches(staticVal)) {
                    String errCode = isParam ? "XTTE0590" : "XTTE0570";
                    try {
                        BytecodeRuntimeHelper.validateAndCoerce(name, staticVal, asType.toString(), errCode);
                    } catch (Exception e) {
                        throw new XsltTypeError(errCode,
                                "Static value (" + staticVal + ") of $" + name + " does not match declared type " + asType);
                    }
                }
            }
        }
    }

    private Sequence inferStaticSequence(XPathNode node) {
        if (node == null) {
            return null;
        }
        if (node instanceof EmptySequenceExpr) {
            return Sequence.empty();
        }
        if (node instanceof LiteralExpr lit) {
            return lit.value();
        }
        if (node instanceof SequenceConstructorExpr seq) {
            Sequence.Builder builder = Sequence.builder();
            for (XPathNode child : seq.items()) {
                Sequence s = inferStaticSequence(child);
                if (s == null) {
                    return null;
                }
                builder.addSequence(s);
            }
            return builder.build();
        }
        if (node instanceof UnaryExpr unary) {
            Sequence operand = inferStaticSequence(unary.operand());
            if (operand instanceof AtomicItem ai && NumericOperations.isNumeric(ai)) {
                if (unary.op() == UnaryOp.MINUS) {
                    try {
                        return NumericOperations.negate(ai);
                    } catch (Exception ignored) {
                        return null;
                    }
                } else if (unary.op() == UnaryOp.PLUS) {
                    return ai;
                }
            }
        }
        if (node instanceof BinaryExpr binary) {
            Sequence leftSeq = inferStaticSequence(binary.left());
            Sequence rightSeq = inferStaticSequence(binary.right());
            if (leftSeq instanceof AtomicItem left && rightSeq instanceof AtomicItem right &&
                    NumericOperations.isNumeric(left) && NumericOperations.isNumeric(right)) {
                try {
                    return switch (binary.op()) {
                        case PLUS -> NumericOperations.add(left, right);
                        case MINUS -> NumericOperations.subtract(left, right);
                        case MULTIPLY -> NumericOperations.multiply(left, right);
                        case DIV -> NumericOperations.divide(left, right);
                        case IDIV -> NumericOperations.integerDivide(left, right);
                        case MOD -> NumericOperations.mod(left, right);
                        default -> null;
                    };
                } catch (Exception ignored) {
                    return null;
                }
            }
            if (binary.op() == BinaryOp.CONCAT && leftSeq != null && rightSeq != null && !leftSeq.isEmpty() && !rightSeq.isEmpty()) {
                return StringValue.of(leftSeq.head().stringValue() + rightSeq.head().stringValue());
            }
        }
        return null;
    }

    private CallTemplateInstruction parseCallTemplate(Element elem) {
        validateAllowedAttributes(elem, Set.of("name"));
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:call-template must have a name attribute");
        }
        String name = resolveQName(elem, elem.getAttribute("name"));
        if (name != null && name.startsWith("Q{" + XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:call-template name cannot be in XSLT namespace: " + name);
        }
        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                if (XSLT_NS.equals(child.getNamespaceURI()) && "with-param".equals(child.getLocalName())) {
                    withParams.add(parseWithParam((Element) child));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:with-param allowed inside xsl:call-template, found: <" + child.getNodeName() + ">");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:call-template");
                }
            }
        }
        return new CallTemplateInstruction(name, withParams);
    }

    private LiteralResultElement parseLiteralResultElement(Element elem) {
        String prefix = elem.getPrefix();
        String localName = elem.getLocalName();
        String uri = elem.getNamespaceURI();

        for (NamespaceAliasDefinition alias : currentAliases.get()) {
            if ((prefix != null && prefix.equals(alias.stylesheetPrefix())) ||
                    (uri != null && uri.equals(alias.stylesheetUri()))) {
                prefix = alias.resultPrefix().isEmpty() ? null : alias.resultPrefix();
                uri = alias.resultUri();
                break;
            }
        }

        List<String> useAttributeSets = List.of();
        Map<String, AttributeValueTemplate> attributes = new LinkedHashMap<>();
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            if (attr.getNodeName().startsWith("xmlns")) {
                continue;
            }
            if (XSLT_NS.equals(attr.getNamespaceURI()) || attr.getNodeName().startsWith("xsl:")) {
                String local = attr.getLocalName() != null ? attr.getLocalName() :
                        (attr.getNodeName().startsWith("xsl:") ? attr.getNodeName().substring(4) : attr.getNodeName());
                if ("use-attribute-sets".equals(local)) {
                    useAttributeSets = parseUseAttributeSets(attr.getNodeValue());
                    continue;
                }
                if ("default-validation".equals(local) || "validation".equals(local)) {
                    validateValidationAttribute(attr.getNodeValue(), "xsl:" + local);
                    continue;
                }
                if ("type".equals(local)) {
                    throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (xsl:type on literal result element)");
                }
                if ("inherit-namespaces".equals(local)) {
                    parseBooleanAttribute(attr.getNodeValue().trim(), "xsl:inherit-namespaces");
                    continue;
                }
                if ("expand-text".equals(local) || "xpath-default-namespace".equals(local) ||
                        "default-mode".equals(local) || "default-collation".equals(local) ||
                        "version".equals(local) || "exclude-result-prefixes".equals(local) ||
                        "extension-element-prefixes".equals(local) || "use-when".equals(local) ||
                        "on-empty".equals(local)) {
                    continue;
                }
                if (isForwardsCompatible(elem)) {
                    continue;
                }
                throw new XsltStaticError("XTSE0805", "Unknown XSLT attribute on literal result element: " + attr.getNodeName());
            }
            String attrName = attr.getNodeName();
            String attrPrefix = attr.getPrefix();
            String attrUri = attr.getNamespaceURI();
            for (NamespaceAliasDefinition alias : currentAliases.get()) {
                if ((attrPrefix != null && attrPrefix.equals(alias.stylesheetPrefix())) ||
                        (attrUri != null && attrUri.equals(alias.stylesheetUri()))) {
                    String local = attr.getLocalName() != null ? attr.getLocalName() : attrName;
                    attrName = alias.resultPrefix().isEmpty() ? local : alias.resultPrefix() + ":" + local;
                    break;
                }
            }
            attributes.put(attrName, AttributeValueTemplate.parse(attr.getNodeValue(), currentXpathDefaultNamespace(), getInScopeNamespaces(elem)));
        }

        Map<String, String> inScopeNs = getLiteralResultNamespaces(elem);
        List<XsltInstruction> children = parseInstructionList(elem);
        Boolean backwardsCompatible = null;
        String elemVer = extractVersion(elem);
        if (elemVer != null && !elemVer.isEmpty()) {
            try {
                backwardsCompatible = Double.parseDouble(elemVer) < 2.0;
            } catch (Exception ignored) {}
        }
        return new LiteralResultElement(prefix, localName, uri, useAttributeSets, attributes, inScopeNs, children, getInScopeDefaultCollation(elem), currentBaseUri(), backwardsCompatible);
    }

    private NamespaceAliasDefinition parseNamespaceAlias(Element elem, int precedence) {
        String stylesheetPrefix = elem.getAttribute("stylesheet-prefix").trim();
        String resultPrefix = elem.getAttribute("result-prefix").trim();
        if ("#default".equals(stylesheetPrefix)) stylesheetPrefix = "";
        if ("#default".equals(resultPrefix)) resultPrefix = "";

        String stylesheetUri = elem.lookupNamespaceURI(stylesheetPrefix.isEmpty() ? null : stylesheetPrefix);
        String resultUri = elem.lookupNamespaceURI(resultPrefix.isEmpty() ? null : resultPrefix);
        return new NamespaceAliasDefinition(stylesheetPrefix, resultPrefix, stylesheetUri, resultUri, precedence);
    }

    private NamespaceInstruction parseNamespace(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"select".equals(aname) && !STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!isForwardsCompatible(elem)) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:namespace>");
                    }
                }
            }
        }
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0020", "Missing name attribute on xsl:namespace");
        }
        String name = elem.getAttribute("name").trim();
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE0910", "xsl:namespace cannot have both a select attribute and non-fallback children");
        }
        if (!name.contains("{")) {
            if ("xmlns".equals(name) || (!name.isEmpty() && !isValidNCName(name))) {
                throw new XsltDynamicError("XTDE0920", "Invalid namespace name: " + name);
            }
        }
        XPathNode selectAst = (select != null && !select.isEmpty()) ? parseXPathWithContext(select, elem) : null;
        return new NamespaceInstruction(name, select, selectAst, children);
    }

    private CharacterMapDefinition parseCharacterMap(Element elem, int precedence) {
        String name = elem.getAttribute("name").trim();
        if (name.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "Missing name attribute on xsl:character-map");
        }
        List<String> useCharMaps = new ArrayList<>();
        if (elem.hasAttribute("use-character-maps")) {
            for (String s : elem.getAttribute("use-character-maps").trim().split("\\s+")) {
                if (!s.isEmpty()) useCharMaps.add(s);
            }
        }
        Map<Character, String> mappings = new HashMap<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE && XSLT_NS.equals(child.getNamespaceURI())) {
                Element childElem = (Element) child;
                if ("output-character".equals(childElem.getLocalName())) {
                    String character = childElem.getAttribute("character");
                    String string = childElem.getAttribute("string");
                    if (character.isEmpty()) {
                        throw new XsltStaticError("XTSE0020", "character attribute on xsl:output-character cannot be empty");
                    }
                    mappings.put(character.charAt(0), string);
                }
            }
        }
        return new CharacterMapDefinition(name, useCharMaps, mappings, precedence);
    }

    private void validateNoCircularCharacterMaps(List<CharacterMapDefinition> maps) {
        if (maps == null || maps.isEmpty()) return;
        Map<String, List<String>> adj = new HashMap<>();
        for (CharacterMapDefinition cmd : maps) {
            adj.putIfAbsent(cmd.name(), new ArrayList<>());
            if (cmd.useCharacterMaps() != null) {
                adj.get(cmd.name()).addAll(cmd.useCharacterMaps());
            }
        }
        Set<String> visited = new HashSet<>();
        Set<String> recStack = new HashSet<>();
        for (String name : adj.keySet()) {
            if (hasCircularCharMap(name, adj, visited, recStack)) {
                throw new IllegalArgumentException("XTSE1590: Circular character-map reference detected involving " + name);
            }
        }
    }

    private boolean hasCircularCharMap(String current, Map<String, List<String>> adj, Set<String> visited, Set<String> recStack) {
        if (recStack.contains(current)) return true;
        if (visited.contains(current)) return false;
        visited.add(current);
        recStack.add(current);
        List<String> neighbors = adj.get(current);
        if (neighbors != null) {
            for (String neighbor : neighbors) {
                if (hasCircularCharMap(neighbor, adj, visited, recStack)) return true;
            }
        }
        recStack.remove(current);
        return false;
    }


    private void parseStripOrPreserveSpace(Element elem, boolean strip, List<WhitespaceRule> whitespaceRules, int precedence, int declOrder) {
        validateAllowedAttributes(elem, Set.of("elements"));
        if (!elem.hasAttribute("elements")) {
            throw new XsltStaticError("XTSE0010", "Missing required attribute 'elements' on <xsl:" + elem.getLocalName() + ">");
        }
        String elementsAttr = elem.getAttribute("elements").trim();
        if (elementsAttr.isEmpty()) {
            return;
        }

        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String name = attr.getNodeName();
            if (!"elements".equals(name) && !name.startsWith("xmlns") && !name.startsWith("xml:") && !STANDARD_ATTRIBUTES.contains(name)) {
                if (!isForwardsCompatible(elem)) {
                    throw new XsltStaticError("XTSE0090", "Attribute '" + name + "' not allowed on <xsl:" + elem.getLocalName() + ">");
                }
            }
        }

        String[] tokens = elementsAttr.split("\\s+");
        String defaultNs = currentXpathDefaultNamespace();
        for (String token : tokens) {
            token = token.trim();
            if (token.isEmpty()) continue;

            String nsUri;
            String local;
            double priority;

            if ("*".equals(token)) {
                nsUri = null;
                local = null;
                priority = -0.5;
            } else if (token.startsWith("*:") && token.length() > 2) {
                nsUri = null;
                local = token.substring(2);
                priority = -0.25;
            } else if (token.startsWith("Q{")) {
                int closeBrace = token.indexOf("}");
                if (closeBrace < 0) {
                    throw new XsltStaticError("XTSE0280", "Malformed URI qualified name in elements: " + token);
                }
                String uri = token.substring(2, closeBrace);
                String rest = token.substring(closeBrace + 1);
                if ("*".equals(rest)) {
                    nsUri = uri;
                    local = null;
                    priority = -0.25;
                } else {
                    nsUri = uri;
                    local = rest;
                    priority = 0.0;
                }
            } else if (token.contains(":")) {
                int colon = token.indexOf(":");
                String prefix = token.substring(0, colon);
                String rest = token.substring(colon + 1);
                String uri = resolvePrefixForNameTest(elem, prefix);
                if (uri == null) {
                    throw new XsltStaticError("XTSE0280", "Undeclared prefix in NameTest: " + prefix);
                }
                if ("*".equals(rest)) {
                    nsUri = uri;
                    local = null;
                    priority = -0.25;
                } else {
                    nsUri = uri;
                    local = rest;
                    priority = 0.0;
                }
            } else {
                nsUri = defaultNs != null ? defaultNs : "";
                local = token;
                priority = 0.0;
            }

            whitespaceRules.add(new WhitespaceRule(strip, nsUri, local, priority, precedence, declOrder));
        }
    }

    private String resolvePrefixForNameTest(Element elem, String prefix) {
        return elem.lookupNamespaceURI(prefix);
    }

    private String expandStaticAvt(String raw, Map<String, Sequence> staticVars, NodeStore dummyStore) {
        if (raw == null || !raw.contains("{")) return raw;
        StringBuilder sb = new StringBuilder();
        int len = raw.length();
        int i = 0;
        while (i < len) {
            char c = raw.charAt(i);
            if (c == '{') {
                if (i + 1 < len && raw.charAt(i + 1) == '{') {
                    sb.append('{');
                    i += 2;
                } else {
                    int close = raw.indexOf('}', i + 1);
                    if (close == -1) {
                        throw new XsltStaticError("XTSE0350", "Unclosed AVT in shadow attribute: " + raw);
                    }
                    String expr = raw.substring(i + 1, close).trim();
                    XPathNode ast = parseXPath(expr, currentXpathDefaultNamespace());
                    Sequence s = XPathEvaluator.eval(ast, dummyStore, -1, staticVars);
                    sb.append(s.head() != null ? s.head().stringValue() : "");
                    i = close + 1;
                }
            } else if (c == '}') {
                if (i + 1 < len && raw.charAt(i + 1) == '}') {
                    sb.append('}');
                    i += 2;
                } else {
                    throw new XsltStaticError("XTSE0370", "Unmatched right curly brace in shadow attribute: " + raw);
                }
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }
    private void validateWhitespaceRules(List<WhitespaceRule> rules) {
        for (int i = 0; i < rules.size(); i++) {
            WhitespaceRule r1 = rules.get(i);
            for (int j = i + 1; j < rules.size(); j++) {
                WhitespaceRule r2 = rules.get(j);
                if (r1.importPrecedence() == r2.importPrecedence()
                        && r1.strip() != r2.strip()
                        && java.util.Objects.equals(r1.namespaceUri(), r2.namespaceUri())
                        && java.util.Objects.equals(r1.localName(), r2.localName())) {
                    throw new XsltStaticError("XTSE0270", "Conflicting xsl:strip-space and xsl:preserve-space declarations for "
                            + (r1.localName() == null ? "*" : r1.localName()) + " at import precedence " + r1.importPrecedence());
                }
            }
        }
    }
    private DocumentInstruction parseDocument(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        String validation = null;
        String type = null;
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                switch (name) {
                    case "validation" -> {
                        validation = attr.getNodeValue().trim();
                        validateValidationAttribute(validation, "xsl:document");
                    }
                    case "type" -> {
                        type = attr.getNodeValue().trim();
                    }
                    default -> throw new XsltStaticError("XTSE0020", "xsl:document must not have a '" + name + "' attribute");
                }
            }
        }
        if (type != null && validation != null) {
            throw new XsltStaticError("XTSE1505", "Cannot specify both type and validation attributes on xsl:document");
        }
        if (type != null) {
            throw new XsltStaticError("XTSE1660", "Basic XSLT processor does not support schema-awareness (type attribute on xsl:document)");
        }
        List<XsltInstruction> children = parseInstructionList(elem);
        return new DocumentInstruction(validation, type, children);
    }

    private MapInstruction parseMap(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                throw new XsltStaticError("XTSE0020", "xsl:map must not have a '" + name + "' attribute");
            }
        }
        List<XsltInstruction> children = parseInstructionList(elem);
        return new MapInstruction(children);
    }

    private MapEntryInstruction parseMapEntry(Element elem) {
        if (!elem.hasAttribute("key")) {
            throw new XsltStaticError("XTSE0020", "xsl:map-entry must have a key attribute");
        }
        String key = elem.getAttribute("key").trim();
        if (key.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "key attribute on xsl:map-entry cannot be empty");
        }
        XPathNode keyAst = parseXPath(key);
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        if (select != null && !children.isEmpty()) {
            throw new XsltStaticError("XTSE3280", "xsl:map-entry cannot have both select attribute and sequence constructor content");
        }
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                if (!"key".equals(name) && !"select".equals(name)) {
                    throw new XsltStaticError("XTSE0020", "xsl:map-entry must not have a '" + name + "' attribute");
                }
            }
        }
        return new MapEntryInstruction(key, keyAst, select, selectAst, children);
    }

        private AnalyzeStringInstruction parseAnalyzeString(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        String select = null;
        XPathNode selectAst = null;
        String regex = null;
        String flags = null;

        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String uri = attr.getNamespaceURI();
            String name = attr.getLocalName() != null ? attr.getLocalName() : attr.getNodeName();
            if (uri == null || uri.isEmpty() || XSLT_NS.equals(uri)) {
                switch (name) {
                    case "select" -> {
                        select = attr.getNodeValue().trim();
                        selectAst = parseXPath(select);
                    }
                    case "regex" -> regex = attr.getNodeValue();
                    case "flags" -> flags = attr.getNodeValue();
                    default -> throw new XsltStaticError("XTSE0020", "xsl:analyze-string must not have a '" + name + "' attribute");
                }
            }
        }

        if (select == null || select.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a select attribute");
        }
        if (regex == null) {
            throw new XsltStaticError("XTSE0020", "xsl:analyze-string requires a regex attribute");
        }

        List<XsltInstruction> matching = null;
        List<XsltInstruction> nonMatching = null;
        List<XsltInstruction> fallbacks = new ArrayList<>();

        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                String uri = childElem.getNamespaceURI();
                String local = childElem.getLocalName() != null ? childElem.getLocalName() : childElem.getNodeName();

                if (XSLT_NS.equals(uri)) {
                    if ("matching-substring".equals(local)) {
                        if (matching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:matching-substring");
                        }
                        if (nonMatching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:matching-substring must precede xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new XsltStaticError("XTSE0010", "xsl:matching-substring cannot appear after xsl:fallback");
                        }
                        matching = parseInstructionList(childElem);
                    } else if ("non-matching-substring".equals(local)) {
                        if (nonMatching != null) {
                            throw new XsltStaticError("XTSE0010", "xsl:analyze-string can have at most one xsl:non-matching-substring");
                        }
                        if (!fallbacks.isEmpty()) {
                            throw new XsltStaticError("XTSE0010", "xsl:non-matching-substring cannot appear after xsl:fallback");
                        }
                        nonMatching = parseInstructionList(childElem);
                    } else if ("fallback".equals(local)) {
                        fallbacks.add(new FallbackInstruction(parseInstructionList(childElem)));
                    } else {
                        throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + local);
                    }
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child element of xsl:analyze-string: " + childElem.getTagName());
                }
            } else if (child.getNodeType() == Node.TEXT_NODE) {
                String textVal = child.getNodeValue();
                if (textVal != null && !textVal.isBlank()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed in xsl:analyze-string");
                }
            }
        }

        if (matching == null && nonMatching == null) {
            throw new XsltStaticError("XTSE1130", "xsl:analyze-string must have at least one xsl:matching-substring or xsl:non-matching-substring");
        }

        return new AnalyzeStringInstruction(select, selectAst, regex, flags,
                matching != null ? matching : List.of(),
                nonMatching != null ? nonMatching : List.of(),
                fallbacks);
    }

    private static String normalizeOutputBoolean(String val, String attrName) {
        if (val == null) return null;
        String trimmed = val.trim();
        if ("yes".equals(trimmed) || "true".equals(trimmed) || "1".equals(trimmed)) {
            return "yes";
        }
        if ("no".equals(trimmed) || "false".equals(trimmed) || "0".equals(trimmed)) {
            return "no";
        }
        throw new XsltStaticError("XTSE0020", "Invalid " + attrName + " value: " + val);
    }

    private static String normalizeOutputStandalone(String val) {
        if (val == null) return null;
        String trimmed = val.trim();
        if ("omit".equals(trimmed)) return "omit";
        if ("yes".equals(trimmed) || "true".equals(trimmed) || "1".equals(trimmed)) {
            return "yes";
        }
        if ("no".equals(trimmed) || "false".equals(trimmed) || "0".equals(trimmed)) {
            return "no";
        }
        throw new XsltStaticError("XTSE0020", "Invalid standalone value: " + val);
    }

private OutputDefinition parseOutput(Element elem, int precedence) {
        String name = elem.hasAttribute("name") ? elem.getAttribute("name").trim() : null;
        if (name != null && !name.isEmpty()) {
            if (name.contains(":") && !name.startsWith("Q{")) {
                String pfx = name.substring(0, name.indexOf(":"));
                String loc = name.substring(name.indexOf(":") + 1);
                String uri = elem.lookupNamespaceURI(pfx);
                if (uri != null) {
                    name = "Q{" + uri + "}" + loc;
                }
            }
        }
        String method = elem.hasAttribute("method") ? elem.getAttribute("method").trim() : null;
        String byteOrderMark = elem.hasAttribute("byte-order-mark") ? elem.getAttribute("byte-order-mark").trim() : null;
        Set<String> cdata = new HashSet<>();
        if (elem.hasAttribute("cdata-section-elements")) {
            for (String s : elem.getAttribute("cdata-section-elements").trim().split("\\s+")) {
                if (!s.isEmpty()) cdata.add(s);
            }
        }
        String doctypePublic = elem.hasAttribute("doctype-public") ? elem.getAttribute("doctype-public").trim() : null;
        String doctypeSystem = elem.hasAttribute("doctype-system") ? elem.getAttribute("doctype-system").trim() : null;
        String encoding = elem.hasAttribute("encoding") ? elem.getAttribute("encoding").trim() : null;
        String indent = elem.hasAttribute("indent") ? elem.getAttribute("indent").trim() : null;
        String mediaType = elem.hasAttribute("media-type") ? elem.getAttribute("media-type").trim() : null;
        String omitXmlDecl = elem.hasAttribute("omit-xml-declaration") ? elem.getAttribute("omit-xml-declaration").trim() : null;
        String standalone = elem.hasAttribute("standalone") ? elem.getAttribute("standalone").trim() : null;
        String ver = elem.hasAttribute("version") ? elem.getAttribute("version").trim() : null;
        List<String> charMaps = new ArrayList<>();
        if (elem.hasAttribute("use-character-maps")) {
            for (String s : elem.getAttribute("use-character-maps").trim().split("\\s+")) {
                if (!s.isEmpty()) charMaps.add(s);
            }
        }
        String escapeUri = elem.hasAttribute("escape-uri-attributes") ? elem.getAttribute("escape-uri-attributes").trim() : null;
        String includeContentType = elem.hasAttribute("include-content-type") ? elem.getAttribute("include-content-type").trim() : null;
        String htmlVersion = elem.hasAttribute("html-version") ? elem.getAttribute("html-version").trim() : null;
        if (htmlVersion != null) {
            try {
                new java.math.BigDecimal(htmlVersion);
            } catch (NumberFormatException e) {
                throw new XsltStaticError("XTSE0020", "Invalid html-version: " + htmlVersion);
            }
        }
        String allowDuplicateNames = elem.hasAttribute("allow-duplicate-names") ? elem.getAttribute("allow-duplicate-names").trim() : null;
        allowDuplicateNames = normalizeOutputBoolean(allowDuplicateNames, "allow-duplicate-names");

        byteOrderMark = normalizeOutputBoolean(byteOrderMark, "byte-order-mark");
        escapeUri = normalizeOutputBoolean(escapeUri, "escape-uri-attributes");
        includeContentType = normalizeOutputBoolean(includeContentType, "include-content-type");
        indent = normalizeOutputBoolean(indent, "indent");
        omitXmlDecl = normalizeOutputBoolean(omitXmlDecl, "omit-xml-declaration");
        standalone = normalizeOutputStandalone(standalone);

        if (doctypePublic != null && !de.lyca.dagny.runtime.serializer.XmlSerializer.isValidPubid(doctypePublic)) {
            throw new XsltStaticError("XTSE0020", "Invalid doctype-public in xsl:output: " + doctypePublic);
        }

        if (elem.hasAttribute("undeclare-prefixes")) {
            String undecl = normalizeOutputBoolean(elem.getAttribute("undeclare-prefixes"), "undeclare-prefixes");
            if ("yes".equals(undecl) && "1.0".equals(ver)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SEPM0010", "undeclare-prefixes='yes' cannot be used with version='1.0'");
            }
        }
        if (elem.hasAttribute("normalization-form")) {
            String nf = elem.getAttribute("normalization-form").trim();
            if (!"NFC".equalsIgnoreCase(nf) && !"NFD".equalsIgnoreCase(nf) && !"NFKC".equalsIgnoreCase(nf) && !"NFKD".equalsIgnoreCase(nf) && !"none".equalsIgnoreCase(nf)) {
                throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0011", "Unsupported normalization-form: " + nf);
            }
        }
        if ("html".equalsIgnoreCase(method) && elem.hasAttribute("version") && ver != null && !"4.0".equals(ver) && !"4.01".equals(ver) && !"5.0".equals(ver) && !"5".equals(ver)) {
            throw new de.lyca.dagny.runtime.error.XsltDynamicError("SESU0013", "Unsupported HTML version: " + ver);
        }

        return new OutputDefinition(name, method, byteOrderMark, cdata, doctypePublic, doctypeSystem, encoding, indent, mediaType, omitXmlDecl, standalone, ver, charMaps, precedence, escapeUri, includeContentType, htmlVersion, allowDuplicateNames);
    }

    private KeyDefinition parseKey(Element elem) {
        validateAllowedAttributes(elem, Set.of("name", "match", "use", "composite", "collation"));
        String rawName = elem.getAttribute("name").trim();
        if (rawName.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing name attribute on xsl:key");
        }
        String name = resolveQName(elem, rawName);
        if (name.startsWith("Q{" + XSLT_NS + "}")) {
            throw new XsltStaticError("XTSE0080", "xsl:key name cannot be in XSLT namespace: " + name);
        }
        String match = elem.getAttribute("match").trim();
        if (match.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing match attribute on xsl:key");
        }
        if (containsUnquotedBrace(match)) {
            throw new XsltStaticError("XTSE0340", "Unquoted curly brace in key match pattern: " + match);
        }
        String use = elem.getAttribute("use").trim();
        List<XsltInstruction> body = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                body.add(parseInstruction((Element) child));
            }
        }
        if (use.isEmpty() && body.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "Missing use attribute or content on xsl:key");
        }
        if (!use.isEmpty() && !body.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "xsl:key cannot have both use attribute and content");
        }
        XPathNode matchAst = parseXPath(match);
        XPathNode useAst = !use.isEmpty() ? parseXPath(use) : null;
        boolean composite = false;
        if (elem.hasAttribute("composite")) {
            String compVal = elem.getAttribute("composite").trim();
            composite = parseBooleanAttribute(compVal, "composite");
        }
        String collation = elem.hasAttribute("collation") ? elem.getAttribute("collation").trim() : getInScopeDefaultCollation(elem);
        if (collation != null && !CollationRegistry.isRecognized(collation)) {
            throw new XsltStaticError("XTSE1210", "Unrecognized collation on xsl:key: " + collation);
        }
        return new KeyDefinition(name, match, matchAst, use, useAst, composite, collation, !body.isEmpty());
    }

    private AttributeSetDefinition parseAttributeSet(Element elem, int precedence) {
        templateDepth.set(templateDepth.get() + 1);
        try {
        validateAllowedAttributes(elem, Set.of("name", "use-attribute-sets", "visibility", "streamable"));
        String rawName = elem.getAttribute("name").trim();
        if (rawName.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "name attribute missing on xsl:attribute-set");
        }
        String name = resolveQName(elem, rawName);
        List<String> useAttributeSets = parseUseAttributeSets(elem.getAttribute("use-attribute-sets"));
        List<AttributeInstruction> attributes = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "attribute".equals(childElem.getLocalName())) {
                    attributes.add(parseAttribute(childElem));
                } else {
                    throw new XsltStaticError("XTSE0010", "Only xsl:attribute is allowed inside xsl:attribute-set, found: <" + childElem.getNodeName() + ">");
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                if (!child.getTextContent().trim().isEmpty()) {
                    throw new XsltStaticError("XTSE0010", "Non-whitespace text is not allowed inside xsl:attribute-set");
                }
            }
        }
        String visibility = elem.hasAttribute("visibility") ? elem.getAttribute("visibility").trim() : null;
        if (visibility != null) {
            if (!VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "Invalid visibility on xsl:attribute-set: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                if (!isCurrentPackage()) {
                    throw new XsltStaticError("XTSE0020", "xsl:attribute-set visibility='abstract' only allowed in xsl:package");
                }
                if (!attributes.isEmpty() || !useAttributeSets.isEmpty()) {
                    throw new XsltStaticError("XTSE3025", "abstract xsl:attribute-set cannot have content or use-attribute-sets");
                }
            }
        }
        return new AttributeSetDefinition(name, useAttributeSets, attributes, precedence, visibility);
        } finally {
            templateDepth.set(templateDepth.get() - 1);
        }
    }

    private static List<String> parseUseAttributeSets(String attrVal) {
        if (attrVal == null || attrVal.trim().isEmpty()) {
            return List.of();
        }
        String[] parts = attrVal.trim().split("\\s+");
        List<String> result = new ArrayList<>(parts.length);
        for (String p : parts) {
            if (!p.isEmpty()) {
                result.add(p);
            }
        }
        return result;
    }

    private void validateAttributeSetReferences(List<AttributeSetDefinition> attributeSets, List<TemplateRule> templates, List<FunctionDefinition> functions, List<VariableInstruction> variables) {
        if (attributeSets == null) return;
        Set<String> defined = new HashSet<>();
        for (AttributeSetDefinition asd : attributeSets) {
            defined.add(asd.name());
            if (asd.name().contains("}")) {
                defined.add(asd.name().substring(asd.name().indexOf('}') + 1));
            } else if (asd.name().contains(":")) {
                defined.add(asd.name().substring(asd.name().indexOf(':') + 1));
            }
        }
        for (AttributeSetDefinition asd : attributeSets) {
            for (String use : asd.useAttributeSets()) {
                if (!isAttributeSetDefined(use, defined)) {
                    throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                }
            }
        }
        for (TemplateRule tr : templates) {
            validateInstructionsAttributeSets(tr.body(), defined);
        }
        for (FunctionDefinition fd : functions) {
            validateInstructionsAttributeSets(fd.body(), defined);
        }
        for (VariableInstruction vi : variables) {
            validateInstructionsAttributeSets(vi.body(), defined);
        }
    }

    private boolean isAttributeSetDefined(String use, Set<String> defined) {
        if (defined.contains(use)) return true;
        String local = use.contains("}") ? use.substring(use.indexOf('}') + 1) : (use.contains(":") ? use.substring(use.indexOf(':') + 1) : use);
        return defined.contains(local);
    }

    private void validateInstructionsAttributeSets(List<XsltInstruction> insts, Set<String> defined) {
        if (insts == null) return;
        for (XsltInstruction inst : insts) {
            if (inst instanceof ElementInstruction el) {
                if (el.useAttributeSets() != null) {
                    for (String use : el.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(el.children(), defined);
            } else if (inst instanceof LiteralResultElement lre) {
                if (lre.useAttributeSets() != null) {
                    for (String use : lre.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(lre.children(), defined);
            } else if (inst instanceof CopyInstruction cp) {
                if (cp.useAttributeSets() != null) {
                    for (String use : cp.useAttributeSets()) {
                        if (!isAttributeSetDefined(use, defined)) {
                            throw new XsltStaticError("XTSE0710", "Attribute set not found: " + use);
                        }
                    }
                }
                validateInstructionsAttributeSets(cp.children(), defined);
            } else if (inst instanceof IfInstruction ifInst) {
                validateInstructionsAttributeSets(ifInst.body(), defined);
            } else if (inst instanceof ChooseInstruction chooseInst) {
                for (ChooseInstruction.WhenClause wc : chooseInst.whenClauses()) {
                    validateInstructionsAttributeSets(wc.body(), defined);
                }
                validateInstructionsAttributeSets(chooseInst.otherwise(), defined);
            } else if (inst instanceof ForEachInstruction fe) {
                validateInstructionsAttributeSets(fe.body(), defined);
            } else if (inst instanceof ForEachGroupInstruction feg) {
                validateInstructionsAttributeSets(feg.body(), defined);
            } else if (inst instanceof IterateInstruction iter) {
                validateInstructionsAttributeSets(iter.body(), defined);
                if (iter.onCompletion() != null) validateInstructionsAttributeSets(iter.onCompletion().body(), defined);
            } else if (inst instanceof TryCatchInstruction tc) {
                validateInstructionsAttributeSets(tc.tryBody(), defined);
                for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                    validateInstructionsAttributeSets(cc.body(), defined);
                }
            }
        }
    }

    private void validateNoCircularAttributeSets(List<AttributeSetDefinition> attributeSets) {
        Map<String, List<String>> graph = new HashMap<>();
        for (AttributeSetDefinition def : attributeSets) {
            graph.computeIfAbsent(def.name(), k -> new ArrayList<>()).addAll(def.useAttributeSets());
        }

        Set<String> visited = new HashSet<>();
        Set<String> stack = new HashSet<>();

        for (String node : graph.keySet()) {
            if (hasCycle(node, graph, visited, stack)) {
                throw new XsltStaticError("XTDE0640", "XTSE0720: Circular reference in xsl:attribute-set: " + node);
            }
        }
    }

    private boolean hasCycle(String node, Map<String, List<String>> graph, Set<String> visited, Set<String> stack) {
        if (stack.contains(node)) return true;
        if (visited.contains(node)) return false;

        visited.add(node);
        stack.add(node);

        List<String> neighbors = graph.get(node);
        if (neighbors != null) {
            for (String neighbor : neighbors) {
                if (hasCycle(neighbor, graph, visited, stack)) {
                    return true;
                }
            }
        }

        stack.remove(node);
        return false;
    }

    private static boolean isValidQName(String name) {
        if (name == null || name.isEmpty()) return false;
        if (name.startsWith("Q{")) {
            int close = name.indexOf('}');
            if (close < 2) return false;
            String local = name.substring(close + 1);
            return isValidNCName(local);
        }
        String[] parts = name.split(":", -1);
        if (parts.length > 2) return false;
        for (String part : parts) {
            if (part.isEmpty() || !isValidNCName(part)) return false;
        }
        return true;
    }

    private static boolean isValidURI(String s) {
        try {
            new java.net.URI(s);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isValidNCName(String s) {
        if (s.isEmpty() || (!Character.isLetter(s.charAt(0)) && s.charAt(0) != '_')) return false;
        for (int i = 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '.' && c != '-' && c != '_') return false;
        }
        return true;
    }

    private static final Set<String> VALID_ON_NO_MATCH = Set.of(
            "shallow-copy", "deep-copy", "text-only-copy", "shallow-skip", "deep-skip", "fail"
    );
    private static final Set<String> VALID_ON_MULTIPLE_MATCH = Set.of(
            "error", "fail", "use-last"
    );
    private static final Set<String> VALID_VISIBILITY = Set.of(
            "public", "private", "final", "abstract"
    );

    private MessageInstruction parseMessage(Element elem) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"select".equals(aname) && !"terminate".equals(aname) && !"error-code".equals(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:message>");
                    }
                }
            }
        }

        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        String terminate = elem.hasAttribute("terminate") ? elem.getAttribute("terminate").trim() : "no";
        if (!terminate.contains("{")) {
            if (!("yes".equals(terminate) || "no".equals(terminate) || "true".equals(terminate) || "false".equals(terminate) || "1".equals(terminate) || "0".equals(terminate))) {
                throw new XsltStaticError("XTSE0020", "Invalid static terminate attribute on xsl:message: " + terminate);
            }
        }
        String errorCode = elem.hasAttribute("error-code") ? elem.getAttribute("error-code").trim() : null;
        List<XsltInstruction> children = parseInstructionList(elem);
        return new MessageInstruction(select, selectAst, terminate, errorCode, children);
    }

    private TryCatchInstruction parseTry(Element elem) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        String rollback = elem.hasAttribute("rollback-output") ? elem.getAttribute("rollback-output").trim() : "yes";

        List<XsltInstruction> tryBody = new ArrayList<>();
        List<TryCatchInstruction.CatchClause> catchClauses = new ArrayList<>();

        NodeList children = elem.getChildNodes();
        boolean inCatch = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "catch".equals(childElem.getLocalName())) {
                    inCatch = true;
                    String errors = childElem.hasAttribute("errors") ? childElem.getAttribute("errors").trim() : "*";
                    String catchSelect = childElem.hasAttribute("select") ? childElem.getAttribute("select").trim() : null;
                    XPathNode catchSelectAst = catchSelect != null ? parseXPath(catchSelect) : null;
                    List<XsltInstruction> catchBody = parseInstructionList(childElem);
                    catchClauses.add(new TryCatchInstruction.CatchClause(errors, catchSelect, catchSelectAst, catchBody));
                } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    // xsl:fallback is permitted inside xsl:try (XSLT 3.0 §19.3)
                } else {
                    if (inCatch) {
                        throw new XsltStaticError("XTSE3140", "Non-catch instruction cannot follow xsl:catch in xsl:try");
                    }
                    tryBody.add(parseInstruction(childElem));
                }
            } else if (!inCatch && (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE)) {
                addTextNode(child, tryBody);
            }
        }

        if (catchClauses.isEmpty()) {
            throw new XsltStaticError("XTSE3140", "xsl:try must contain at least one xsl:catch clause");
        }

        return new TryCatchInstruction(select, selectAst, rollback, tryBody, catchClauses);
    }

    private IterateInstruction parseIterate(Element elem) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        if (select == null || select.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:iterate must have a select attribute");
        }

        List<ParamInstruction> params = new ArrayList<>();
        List<XsltInstruction> body = new ArrayList<>();
        OnCompletionInstruction onCompletion = null;

        NodeList children = elem.getChildNodes();
        boolean inBody = false;
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "param".equals(childElem.getLocalName())) {
                    if (inBody) {
                        throw new XsltStaticError("XTSE0010", "xsl:param must appear before other instructions in xsl:iterate");
                    }
                    params.add(parseParam(childElem));
                } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "on-completion".equals(childElem.getLocalName())) {
                    if (onCompletion != null) {
                        throw new XsltStaticError("XTSE0010", "xsl:iterate can contain at most one xsl:on-completion element");
                    }
                    onCompletion = parseOnCompletion(childElem);
                    inBody = true;
                } else {
                    inBody = true;
                    body.add(parseInstruction(childElem));
                }
            } else if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
                String text = child.getNodeValue();
                if (text != null && !text.isBlank()) {
                    inBody = true;
                    addTextNode(child, body);
                }
            }
        }

        XPathNode selectAst = select != null ? parseXPath(select) : null;
        return new IterateInstruction(select, selectAst, params, body, onCompletion);
    }

    private NextIterationInstruction parseNextIteration(Element elem) {
        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem));
                }
            }
        }
        return new NextIterationInstruction(withParams);
    }

    private BreakInstruction parseBreak(Element elem) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> body = parseInstructionList(elem);
        return new BreakInstruction(select, selectAst, body);
    }

    private OnCompletionInstruction parseOnCompletion(Element elem) {
        String select = elem.hasAttribute("select") ? elem.getAttribute("select").trim() : null;
        XPathNode selectAst = select != null ? parseXPath(select) : null;
        List<XsltInstruction> body = parseInstructionList(elem);
        return new OnCompletionInstruction(select, selectAst, body);
    }


        private EvaluateInstruction parseEvaluate(Element elem) {
        if (!elem.hasAttribute("xpath")) {
            throw new XsltStaticError("XTSE3160", "xsl:evaluate must have an 'xpath' attribute");
        }
        String xpath = elem.getAttribute("xpath").trim();
        XPathNode xpathAst = parseXPath(xpath);
        String contextItem = elem.hasAttribute("context-item") ? elem.getAttribute("context-item").trim() : null;
        XPathNode contextItemAst = contextItem != null ? parseXPath(contextItem) : null;
        String withParamsExpr = elem.hasAttribute("with-params") ? elem.getAttribute("with-params").trim() : null;
        XPathNode withParamsAst = withParamsExpr != null ? parseXPath(withParamsExpr) : null;
        String as = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        SequenceType asType = as != null ? parseSequenceType(as, elem) : null;
        String namespaceContext = elem.hasAttribute("namespace-context") ? elem.getAttribute("namespace-context").trim() : null;
        XPathNode namespaceContextAst = namespaceContext != null ? parseXPath(namespaceContext) : null;
        String baseUri = elem.hasAttribute("base-uri") ? elem.getAttribute("base-uri").trim() : null;
        String schemaAware = elem.hasAttribute("schema-aware") ? elem.getAttribute("schema-aware").trim() : null;

        List<WithParamInstruction> withParams = new ArrayList<>();
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                Element childElem = (Element) child;
                if (XSLT_NS.equals(childElem.getNamespaceURI()) && "with-param".equals(childElem.getLocalName())) {
                    withParams.add(parseWithParam(childElem));
                } else if (XSLT_NS.equals(childElem.getNamespaceURI()) && "fallback".equals(childElem.getLocalName())) {
                    // xsl:fallback is allowed
                } else {
                    throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:evaluate: <" + childElem.getNodeName() + ">");
                }
            }
        }
        Map<String, String> staticNamespaces = collectInScopeNamespaces(elem);
        int evalId = INSTRUCTION_ID_COUNTER.getAndIncrement();
        String xpathDefaultNs = currentXpathDefaultNamespace();
        String defaultCollation = getInScopeDefaultCollation(elem);
        EvaluateInstruction inst = new EvaluateInstruction(
                evalId,
                xpath, xpathAst,
                contextItem, contextItemAst,
                withParamsExpr, withParamsAst,
                as, asType,
                namespaceContext, namespaceContextAst,
                baseUri,
                schemaAware,
                withParams,
                staticNamespaces,
                xpathDefaultNs,
                defaultCollation
        );
        BytecodeRuntimeHelper.registerEvaluateInstruction(evalId, inst);
        return inst;
    }

    private String getInScopeDefaultCollation(Element elem) {
        Node curr = elem;
        while (curr instanceof Element e) {
            String val = null;
            if (e.hasAttribute("default-collation")) {
                val = e.getAttribute("default-collation").trim();
            } else if (e.hasAttributeNS(XSLT_NS, "default-collation")) {
                val = e.getAttributeNS(XSLT_NS, "default-collation").trim();
            } else if (e.hasAttribute("xsl:default-collation")) {
                val = e.getAttribute("xsl:default-collation").trim();
            }
            if (val != null && !val.isEmpty()) {
                return CollationRegistry.resolveFirstRecognized(val);
            }
            curr = curr.getParentNode();
        }
        return CollationRegistry.CODEPOINT_URI;
    }

    private Map<String, String> collectInScopeNamespaces(Element elem) {
        Map<String, String> result = new HashMap<>();
        Node curr = elem;
        while (curr != null && curr.getNodeType() == Node.ELEMENT_NODE) {
            NamedNodeMap attrs = curr.getAttributes();
            if (attrs != null) {
                for (int i = 0; i < attrs.getLength(); i++) {
                    Node attr = attrs.item(i);
                    String name = attr.getNodeName();
                    if (name.startsWith("xmlns:")) {
                        result.putIfAbsent(name.substring(6), attr.getNodeValue());
                    } else if ("xmlns".equals(name)) {
                        result.putIfAbsent("", attr.getNodeValue());
                    }
                }
            }
            curr = curr.getParentNode();
        }
        return result;
    }

private RawModeDeclaration parseRawMode(Element elem, int importPrecedence) {
        NodeList modeChildren = elem.getChildNodes();
        for (int c = 0; c < modeChildren.getLength(); c++) {
            Node ch = modeChildren.item(c);
            if (ch.getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + ch.getNodeName() + ">");
            }
        }

        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (!"name".equals(aname) && !"streamable".equals(aname) && !"on-no-match".equals(aname)
                        && !"on-multiple-match".equals(aname) && !"warning-on-no-match".equals(aname)
                        && !"warning-on-multiple-match".equals(aname) && !"typed".equals(aname)
                        && !"visibility".equals(aname) && !"use-accumulators".equals(aname) && !STANDARD_ATTRIBUTES.contains(aname)) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:mode>");
                    }
                }
            }
        }

        String name = "#default";
        if (elem.hasAttribute("name")) {
            name = elem.getAttribute("name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name)) {
                throw new XsltStaticError("XTSE0020", "#unnamed is not allowed as name on xsl:mode");
            } else if ("#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = resolveQName(elem, name);
            }
        }

        String onNoMatch = null;
        if (elem.hasAttribute("on-no-match")) {
            onNoMatch = elem.getAttribute("on-no-match").trim();
            if (!VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = null;
        if (elem.hasAttribute("on-multiple-match")) {
            onMultipleMatch = elem.getAttribute("on-multiple-match").trim();
            if (!VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        }

        Boolean warningOnNoMatch = null;
        if (elem.hasAttribute("warning-on-no-match")) {
            String s = elem.getAttribute("warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
            warningOnNoMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean warningOnMultipleMatch = null;
        if (elem.hasAttribute("warning-on-multiple-match")) {
            String s = elem.getAttribute("warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
            warningOnMultipleMatch = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        Boolean streamable = null;
        if (elem.hasAttribute("streamable")) {
            String s = elem.getAttribute("streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
            streamable = "yes".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
        }

        String visibility = null;
        if (elem.hasAttribute("visibility")) {
            visibility = elem.getAttribute("visibility").trim();
            if (!VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
            if ("abstract".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "xsl:mode cannot have visibility='abstract'");
            }
            if ("#default".equals(name) && !"private".equals(visibility)) {
                throw new XsltStaticError("XTSE0020", "unnamed mode can only have visibility='private'");
            }
        }

        String useAccumulators = elem.hasAttribute("use-accumulators") ? elem.getAttribute("use-accumulators").trim() : null;
        return new RawModeDeclaration(name, importPrecedence, onNoMatch, onMultipleMatch,
                warningOnNoMatch, warningOnMultipleMatch, streamable, visibility, useAccumulators, elem);
    }

    private List<ModeDeclaration> mergeModeDeclarations(List<RawModeDeclaration> rawModes, boolean isBc) {
        if (rawModes.isEmpty()) {
            return List.of();
        }

        Map<String, List<RawModeDeclaration>> grouped = new LinkedHashMap<>();
        for (RawModeDeclaration r : rawModes) {
            String norm = (r.name() == null || r.name().isEmpty() || "#unnamed".equals(r.name())) ? "#default" : r.name();
            grouped.computeIfAbsent(norm, k -> new ArrayList<>()).add(r);
        }

        List<ModeDeclaration> merged = new ArrayList<>();
        for (Map.Entry<String, List<RawModeDeclaration>> entry : grouped.entrySet()) {
            String modeName = entry.getKey();
            List<RawModeDeclaration> decls = entry.getValue();

            String effOnNoMatch = mergeProperty(
                    modeName, "on-no-match", decls,
                    RawModeDeclaration::onNoMatch, "text-only-copy"
            );

            String effOnMultipleMatch = mergeProperty(
                    modeName, "on-multiple-match", decls,
                    RawModeDeclaration::onMultipleMatch, null
            );
            if (effOnMultipleMatch == null) {
                effOnMultipleMatch = "use-last";
            }

            Boolean effWarningOnNoMatch = mergeProperty(
                    modeName, "warning-on-no-match", decls,
                    RawModeDeclaration::warningOnNoMatch, Boolean.FALSE
            );

            Boolean effWarningOnMultipleMatch = mergeProperty(
                    modeName, "warning-on-multiple-match", decls,
                    RawModeDeclaration::warningOnMultipleMatch, Boolean.TRUE
            );

            Boolean effStreamable = mergeProperty(
                    modeName, "streamable", decls,
                    RawModeDeclaration::streamable, Boolean.FALSE
            );

            String effVisibility = mergeProperty(
                    modeName, "visibility", decls,
                    RawModeDeclaration::visibility, "#default".equals(modeName) ? "private" : null
            );

            merged.add(new ModeDeclaration(
                    modeName, effOnNoMatch, effOnMultipleMatch,
                    effWarningOnNoMatch, effWarningOnMultipleMatch,
                    effStreamable, effVisibility
            ));
        }

        return merged;
    }

    private <T> T mergeProperty(
            String modeName,
            String propertyName,
            List<RawModeDeclaration> decls,
            java.util.function.Function<RawModeDeclaration, T> getter,
            T defaultValue
    ) {
        List<RawModeDeclaration> specified = decls.stream()
                .filter(d -> getter.apply(d) != null)
                .toList();
        if (specified.isEmpty()) {
            return defaultValue;
        }

        int maxPrec = specified.stream()
                .mapToInt(RawModeDeclaration::importPrecedence)
                .max()
                .orElse(0);

        List<T> atMaxPrec = specified.stream()
                .filter(d -> d.importPrecedence() == maxPrec)
                .map(getter)
                .distinct()
                .toList();

        if (atMaxPrec.size() > 1) {
            throw new XsltStaticError("XTSE0545",
                    "Conflicting values for '" + propertyName + "' attribute in xsl:mode declarations for mode '"
                            + modeName + "' at import precedence " + maxPrec + ": " + atMaxPrec);
        }

        return atMaxPrec.get(0);
    }

    private ModeDeclaration parseMode(Element elem) {
        NodeList modeChildren = elem.getChildNodes();
        for (int c = 0; c < modeChildren.getLength(); c++) {
            Node ch = modeChildren.item(c);
            if (ch.getNodeType() == Node.ELEMENT_NODE) {
                throw new XsltStaticError("XTSE0010", "xsl:mode element must be empty, found: <" + ch.getNodeName() + ">");
            }
        }
        String name = "#default";
        if (elem.hasAttribute("name")) {
            name = elem.getAttribute("name").trim();
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "mode name on xsl:mode cannot be empty");
            }
            if ("#unnamed".equals(name) || "#default".equals(name)) {
                name = "#default";
            } else if ("#current".equals(name) || "#all".equals(name)) {
                throw new XsltStaticError("XTSE0550", "" + name + " cannot be used in xsl:mode name attribute");
            } else if (!isValidQName(name)) {
                throw new XsltStaticError("XTSE0550", "Invalid mode name: " + name);
            } else {
                name = resolveQName(elem, name);
            }
        }

        String onNoMatch = "text-only-copy";
        if (elem.hasAttribute("on-no-match")) {
            onNoMatch = elem.getAttribute("on-no-match").trim();
            if (!VALID_ON_NO_MATCH.contains(onNoMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-no-match value: " + onNoMatch);
            }
        }

        String onMultipleMatch = "use-last";
        if (elem.hasAttribute("on-multiple-match")) {
            onMultipleMatch = elem.getAttribute("on-multiple-match").trim();
            if (!VALID_ON_MULTIPLE_MATCH.contains(onMultipleMatch)) {
                throw new XsltStaticError("XTSE0020", "invalid on-multiple-match value: " + onMultipleMatch);
            }
        } else if (elem.hasAttribute("warning-on-multiple-match")) {
            onMultipleMatch = "use-last";
        }

        if (elem.hasAttribute("streamable")) {
            String s = elem.getAttribute("streamable").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid streamable value: " + s);
            }
        }
        if (elem.hasAttribute("warning-on-no-match")) {
            String s = elem.getAttribute("warning-on-no-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-no-match value: " + s);
            }
        }
        if (elem.hasAttribute("warning-on-multiple-match")) {
            String s = elem.getAttribute("warning-on-multiple-match").trim();
            if (!"yes".equals(s) && !"no".equals(s) && !"true".equals(s) && !"false".equals(s) && !"1".equals(s) && !"0".equals(s)) {
                throw new XsltStaticError("XTSE0020", "invalid warning-on-multiple-match value: " + s);
            }
        }

        boolean warningOnNoMatch = "yes".equalsIgnoreCase(elem.getAttribute("warning-on-no-match"));
        boolean warningOnMultipleMatch = !"no".equalsIgnoreCase(elem.getAttribute("warning-on-multiple-match"));
        boolean streamable = "yes".equalsIgnoreCase(elem.getAttribute("streamable"));

        String visibility = "private";
        if (elem.hasAttribute("visibility")) {
            visibility = elem.getAttribute("visibility").trim();
            if (!VALID_VISIBILITY.contains(visibility)) {
                throw new XsltStaticError("XTSE0020", "invalid visibility value: " + visibility);
            }
        }

        return new ModeDeclaration(name, onNoMatch, onMultipleMatch, warningOnNoMatch, warningOnMultipleMatch, streamable, visibility);
    }


    public record AcceptDeclaration(String component, String names, String visibility) {
        public boolean matches(String compType, String qname, int arity) {
            if (!"*".equals(component) && !compType.equals(component)) {
                return false;
            }
            return matchesName(names, qname, arity);
        }

        public double getPriority(String compType, String targetQName, int arity) {
            double best = Double.NEGATIVE_INFINITY;
            String[] patterns = names.split("\\s+");
            for (String pat : patterns) {
                if (matchesSingle(pat, targetQName, arity)) {
                    double p = getTokenPriority(pat);
                    if (p > best) best = p;
                }
            }
            return best;
        }

        private static boolean matchesName(String patternList, String targetQName, int arity) {
            String[] patterns = patternList.split("\\s+");
            for (String pat : patterns) {
                if (matchesSingle(pat, targetQName, arity)) return true;
            }
            return false;
        }

        private static boolean matchesSingle(String pat, String targetQName, int arity) {
            if ("*".equals(pat)) return true;
            if (pat.contains("#")) {
                String[] fp = pat.split("#", 2);
                String fName = fp[0];
                String fArity = fp[1];
                boolean arityMatch = "*".equals(fArity) || String.valueOf(arity).equals(fArity);
                if (arityMatch) {
                    return "*".equals(fName) || matchQName(fName, targetQName);
                }
                return false;
            }
            return matchQName(pat, targetQName);
        }

        private static boolean matchQName(String pat, String target) {
            if (pat.equals(target)) return true;
            if ("*".equals(pat)) return true;
            if (pat.startsWith("Q{") && pat.endsWith("}*")) {
                String uri = pat.substring(2, pat.length() - 2);
                if (uri.isEmpty()) {
                    return !target.startsWith("Q{") && !target.contains(":");
                }
                if (target.startsWith("Q{" + uri + "}")) return true;
                return false;
            }
            if (pat.endsWith(":*")) {
                String prefix = pat.substring(0, pat.length() - 2);
                if (target.startsWith(prefix + ":")) return true;
            }
            if (pat.startsWith("*:")) {
                String local = pat.substring(2);
                String targetLocal = target.contains("}") ? target.substring(target.indexOf('}') + 1) : (target.contains(":") ? target.substring(target.indexOf(':') + 1) : target);
                return local.equals(targetLocal);
            }
            if (pat.startsWith("Q{") && !target.startsWith("Q{")) {
                if (pat.startsWith("Q{}")) {
                    return pat.substring(3).equals(target);
                }
            }
            if (!pat.startsWith("Q{") && target.startsWith("Q{}")) {
                return pat.equals(target.substring(3));
            }
            return false;
        }
    }

    private void processUsePackage(Element elem, String defaultMode, int thisPrecedence, int minImportPrecedence,
                                   List<TemplateRule> templates, List<VariableInstruction> globalVariables,
                                   List<FunctionDefinition> functions, List<AttributeSetDefinition> attributeSets,
                                   List<ModeDeclaration> modes, String baseUri, Set<String> declaredFunctionKeys,
                                   Set<String> acceptedFunctions, Set<String> acceptedTemplates,
                                   Set<String> acceptedVariables, Set<String> acceptedAttributeSets,
                                   Set<String> acceptedModeNames, Set<String> declaredFunctions,
                                   Set<String> declaredTemplates, Set<String> declaredVariables,
                                   Set<String> declaredAttributeSets, Set<String> declaredModeNames) {
        if (!elem.hasAttribute("name") || elem.getAttribute("name").trim().isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:use-package must have a non-empty name attribute");
        }
        String pkgName = elem.getAttribute("name").trim();
        VersionRanges ranges = null;
        if (elem.hasAttribute("package-version")) {
            String pv = elem.getAttribute("package-version").trim();
            if (pv.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "package-version on xsl:use-package cannot be empty");
            }
            ranges = VersionRanges.parse(pv);
        } else {
            ranges = new VersionRanges(List.of(new VersionRanges.AnyRange()));
        }

        List<AcceptDeclaration> accepts = new ArrayList<>();
        List<Element> overrideElems = new ArrayList<>();
        Map<Element, Element> ovParentMap = new HashMap<>();

        NodeList pkgChildren = elem.getChildNodes();
        for (int c = 0; c < pkgChildren.getLength(); c++) {
            Node ch = pkgChildren.item(c);
            if (ch.getNodeType() != Node.ELEMENT_NODE) continue;
            Element childEl = (Element) ch;
            if (XSLT_NS.equals(childEl.getNamespaceURI())) {
                String chName = childEl.getLocalName();
                if ("accept".equals(chName)) {
                    String comp = childEl.getAttribute("component").trim();
                    if (comp.startsWith("function#")) {
                        comp = "function";
                    }
                    if (!Set.of("template", "function", "variable", "attribute-set", "mode", "*").contains(comp)) {
                        throw new XsltStaticError("XTSE0020", "Invalid component in xsl:accept: " + comp);
                    }
                    String vis = childEl.getAttribute("visibility").trim();
                    if ("abstract".equals(vis) && !isSecondaryPackage.get()) {
                        throw new XsltStaticError("XTSE3080", "visibility='abstract' not allowed on xsl:accept in executable package");
                    }
                    if (!Set.of("public", "private", "final", "abstract", "hidden").contains(vis)) {
                        throw new XsltStaticError("XTSE0020", "Invalid visibility in xsl:accept: " + vis);
                    }
                    String names = childEl.getAttribute("names").trim();
                    if (names.isEmpty()) {
                        throw new XsltStaticError("XTSE0020", "names attribute missing or empty in xsl:accept");
                    }
                    if ("*".equals(comp) && !names.equals("*") && !names.contains(":*") && !names.contains("*")) {
                        throw new XsltStaticError("XTSE3032", "xsl:accept component=* requires wildcard in names attribute");
                    }
                    String[] rawTokens = names.split("\\s+");
                    List<String> resolvedTokens = new ArrayList<>();
                    for (String tok : rawTokens) {
                        if (!tok.isEmpty()) {
                            resolvedTokens.add(resolveAcceptToken(childEl, tok));
                        }
                    }
                    String resolvedNames = String.join(" ", resolvedTokens);
                    accepts.add(new AcceptDeclaration(comp, resolvedNames, vis));
                } else if ("override".equals(chName)) {
                    NodeList ovChildren = childEl.getChildNodes();
                    for (int oc = 0; oc < ovChildren.getLength(); oc++) {
                        Node ovNode = ovChildren.item(oc);
                        if (ovNode.getNodeType() == Node.TEXT_NODE || ovNode.getNodeType() == Node.CDATA_SECTION_NODE) {
                            if (!ovNode.getNodeValue().trim().isEmpty()) {
                                throw new XsltStaticError("XTSE0010", "Non-whitespace text not allowed inside xsl:override: " + ovNode.getNodeValue());
                            }
                            continue;
                        }
                        if (ovNode.getNodeType() != Node.ELEMENT_NODE) continue;
                        Element ovEl = (Element) ovNode;
                        if (XSLT_NS.equals(ovEl.getNamespaceURI())) {
                            String ovLocal = ovEl.getLocalName();
                            if (Set.of("function", "template", "variable", "param", "attribute-set").contains(ovLocal)) {
                                overrideElems.add(ovEl);
                                ovParentMap.put(ovEl, childEl);
                            } else {
                                throw new XsltStaticError("XTSE0010", "Invalid child inside xsl:override: <xsl:" + ovLocal + ">");
                            }
                        } else {
                            throw new XsltStaticError("XTSE0010", "Literal result element not allowed inside xsl:override: " + ovEl.getNodeName());
                        }
                    }
                } else {
                    throw new XsltStaticError("XTSE0010", "Invalid child inside xsl:use-package: <xsl:" + chName + ">");
                }
            }
        }

        // Resolve used package
        Stylesheet usedPkg = resolvePackage(pkgName, ranges, baseUri);

        Set<String> usedPkgPrivateAsNames = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            if ("private".equals(asd.visibility())) {
                usedPkgPrivateAsNames.add(asd.name());
                String asName = asd.name();
                if (asName.startsWith("Q{") && asName.contains("}")) {
                    usedPkgPrivateAsNames.add(asName.substring(asName.indexOf('}') + 1));
                } else {
                    int colon = asName.indexOf(':');
                    if (colon > 0) {
                        usedPkgPrivateAsNames.add(asName.substring(colon + 1));
                    }
                }
            }
        }
        String pkgScopePrefix = "##pkg_" + pkgName + "##";

        // Validate explicit names in xsl:accept (XTSE3030 / XTSE3040)
        for (AcceptDeclaration acc : accepts) {
            String[] tokens = acc.names().split("\\s+");
            for (String tok : tokens) {
                if (tok.isEmpty() || getTokenPriority(tok) < 0.0) continue;
                String comp = acc.component();
                if ("variable".equals(comp) || "*".equals(comp)) {
                    VariableInstruction vi = findVariableInPackage(usedPkg, tok);
                    if ("variable".equals(comp)) {
                        if (vi == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(vi.visibility()) || "hidden".equals(vi.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("function".equals(comp) || "*".equals(comp)) {
                    int arity = -1;
                    String fName = tok;
                    if (tok.contains("#")) {
                        fName = tok.substring(0, tok.indexOf('#'));
                        arity = Integer.parseInt(tok.substring(tok.indexOf('#') + 1));
                    }
                    FunctionDefinition fd = findFunctionInPackage(usedPkg, fName, arity);
                    if ("function".equals(comp)) {
                        if (fd == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(fd.visibility()) || "hidden".equals(fd.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("template".equals(comp) || "*".equals(comp)) {
                    TemplateRule tr = findTemplateInPackage(usedPkg, tok);
                    if ("template".equals(comp)) {
                        if (tr == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(tr.visibility()) || "hidden".equals(tr.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
                if ("attribute-set".equals(comp) || "*".equals(comp)) {
                    AttributeSetDefinition asd = findAttributeSetInPackage(usedPkg, tok);
                    if ("attribute-set".equals(comp)) {
                        if (asd == null) throw new XsltStaticError("XTSE3030", "Component '" + tok + "' named in xsl:accept was not found in used package");
                        if ("private".equals(asd.visibility()) || "hidden".equals(asd.visibility())) {
                            throw new XsltStaticError("XTSE3040", "Component '" + tok + "' named in xsl:accept is private in used package");
                        }
                    }
                }
            }
        }

        // Check XTSE3051: explicit accept matching override
        for (Element ovEl : overrideElems) {
            String ovLocal = ovEl.getLocalName();
            String rawName = ovEl.getAttribute("name").trim();
            String ovComp = switch (ovLocal) {
                case "function" -> "function";
                case "template" -> "template";
                case "variable" -> "variable";
                case "attribute-set" -> "attribute-set";
                default -> "";
            };
            int arity = 0;
            if ("function".equals(ovLocal)) {
                arity = ovEl.getElementsByTagNameNS(XSLT_NS, "param").getLength();
            }
            String qname = resolveQName(ovEl, rawName);
            for (AcceptDeclaration ad : accepts) {
                if ((ad.matches(ovComp, qname, arity) && ad.getPriority(ovComp, qname, arity) == 0.0)
                        || (ad.matches(ovComp, rawName, arity) && ad.getPriority(ovComp, rawName, arity) == 0.0)) {
                    throw new XsltStaticError("XTSE3051", "Component overridden in xsl:override cannot be explicitly named in xsl:accept: " + rawName);
                }
            }
        }

        // Modes:
        for (ModeDeclaration md : usedPkg.modes()) {
            String vis = md.visibility();
            if (vis == null || "private".equals(vis)) continue;
            String effectiveVis = applyAccepts(accepts, "mode", md.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) continue;
            String mEq = md.name();
            if (declaredModeNames.contains(mEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted mode collides with declared mode: " + mEq);
            }
            if (!acceptedModeNames.add(mEq)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted mode from used package: " + mEq);
            }
            modes.add(new ModeDeclaration(md.name(), md.onNoMatch(), md.onMultipleMatch(), md.warningOnNoMatch(), md.warningOnMultipleMatch(), md.streamable(), effectiveVis));
            if (!declaredModeNamesStack.get().isEmpty()) {
                declaredModeNamesStack.get().peek().add(mEq);
                declaredModeNamesStack.get().peek().add(md.name());
            }
            declaredModeNames.add(mEq);
            declaredModeNames.add(md.name());
        }

        // Process overrides
        Set<String> overriddenFuncs = new HashSet<>();
        Set<String> overriddenTemplates = new HashSet<>();
        Set<String> overriddenVars = new HashSet<>();
        Set<String> overriddenAttrSets = new HashSet<>();

        for (Element ovEl : overrideElems) {
            String ovLocal = ovEl.getLocalName();
            Element parentOverride = ovParentMap.get(ovEl);
            String ovDefMode = parentOverride != null && parentOverride.hasAttribute("default-mode")
                    ? resolveModeQName(parentOverride, parentOverride.getAttribute("default-mode").trim())
                    : null;
            String effMode = ovDefMode != null ? ovDefMode : defaultMode;

            if ("function".equals(ovLocal)) {
                String fName = ovEl.getAttribute("name").trim();
                int arity = ovEl.getElementsByTagNameNS(XSLT_NS, "param").getLength();
                String key = fName + "#" + arity;
                if (!overriddenFuncs.add(key)) {
                    throw new XsltStaticError("XTSE0770", "Duplicate override for function " + key);
                }
                String eqName = resolveQName(ovEl, fName);
                FunctionDefinition target = findFunctionInPackage(usedPkg, eqName, arity);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding function not found in used package: " + key);
                }
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final function: " + key);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private function: " + key);
                }
                String ovNewEachTime = ovEl.hasAttribute("new-each-time") ? ovEl.getAttribute("new-each-time").trim() : "maybe";
                if (!java.util.Objects.equals(target.newEachTime(), ovNewEachTime)) {
                    throw new XsltStaticError("XTSE3070", "Overriding function new-each-time does not match overridden function: " + key);
                }
                boolean ovCached = "yes".equals(ovEl.getAttribute("cache").trim()) || "true".equals(ovEl.getAttribute("cache").trim());
                if (target.cached() != ovCached) {
                    throw new XsltStaticError("XTSE3070", "Overriding function cache does not match overridden function: " + key);
                }

                String origName = fName + "_original_";
                boolean hasOrig = containsOriginal(ovEl);
                if (hasOrig) {
                    rewriteOriginalInElement(ovEl, origName);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    FunctionDefinition origCopy = new FunctionDefinition(origName, target.namespaceUri(), target.asType(), target.visibility(), target.params(), target.body(), target.asSequenceType(), target.declaredVisibility(), target.cached(), target.newEachTime());
                    functions.add(origCopy);
                }
                FunctionDefinition ovFunc = parseFunction(ovEl);
                if (!declaredFunctionKeys.add(key)) {
                    throw new XsltStaticError("XTSE0770", "Duplicate function declaration: " + key);
                }
                if (target.asType() != null && ovFunc.asType() != null && !target.asType().equals(ovFunc.asType())) {
                    throw new XsltStaticError("XTSE3070", "Overriding function return type does not match overridden function: " + key);
                }
                if (target.params() != null && ovFunc.params() != null) {
                    for (int p = 0; p < Math.min(target.params().size(), ovFunc.params().size()); p++) {
                        de.lyca.dagny.runtime.type.SequenceType tType = target.params().get(p).asType();
                        de.lyca.dagny.runtime.type.SequenceType oType = ovFunc.params().get(p).asType();
                        if (tType != null && oType != null && !java.util.Objects.equals(tType, oType)) {
                            throw new XsltStaticError("XTSE3070", "Overriding function param type does not match overridden function: " + key);
                        }
                    }
                }
                functions.add(ovFunc);
            } else if ("template".equals(ovLocal)) {
                String tName = ovEl.getAttribute("name").trim();
                if (!tName.isEmpty()) {
                    if (!overriddenTemplates.add(tName)) {
                        throw new XsltStaticError("XTSE0660", "Duplicate override for template " + tName);
                    }
                    String tEq = resolveQName(ovEl, tName);
                    TemplateRule target = findTemplateInPackage(usedPkg, tEq);
                    if (target == null) {
                        throw new XsltStaticError("XTSE3058", "Overriding template not found in used package: " + tName);
                    }
                    if ("final".equals(target.visibility())) {
                        throw new XsltStaticError("XTSE3060", "Cannot override final template: " + tName);
                    }
                    if ("private".equals(target.visibility())) {
                        throw new XsltStaticError("XTSE3060", "Cannot override private template: " + tName);
                    }
                    String origName = tName + "_original_";
                    boolean hasOrig = containsOriginal(ovEl);
                    if (hasOrig) {
                        rewriteOriginalInElement(ovEl, origName);
                    }
                    if (!"abstract".equals(target.visibility()) && hasOrig) {
                        TemplateRule origCopy = new TemplateRule(target.matchPattern(), target.patternAst(), target.priority(), target.mode(), origName, target.body(), thisPrecedence, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), target.asType(), target.xpathDefaultNamespace(), target.visibility(), target.contextItemAbsent(), target.contextItemUse(), target.contextItemAs(), target.defaultCollation(), target.baseUri());
                        templates.add(origCopy);
                    }

                    defaultModeStack.get().push(effMode != null ? effMode : "#default");
                    List<TemplateRule> ovTemplates;
                    try {
                        ovTemplates = parseTemplate(ovEl, effMode, thisPrecedence, minImportPrecedence);
                    } finally {
                        defaultModeStack.get().pop();
                    }
                    if (!ovTemplates.isEmpty()) {
                        TemplateRule ovTmpl = ovTemplates.get(0);
                        if (!java.util.Objects.equals(target.contextItemUse(), ovTmpl.contextItemUse()) ||
                                !java.util.Objects.equals(target.contextItemAs(), ovTmpl.contextItemAs())) {
                            throw new XsltStaticError("XTSE3070", "Context item declaration in overriding template does not match overridden template: " + tName);
                        }
                        List<ParamInstruction> targetParams = target.body() != null ? target.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
                        List<ParamInstruction> ovParams = ovTmpl.body() != null ? ovTmpl.body().stream().filter(i -> i instanceof ParamInstruction).map(i -> (ParamInstruction) i).toList() : List.of();
                        Map<String, ParamInstruction> ovParamMap = new HashMap<>();
                        for (ParamInstruction p : ovParams) {
                            ovParamMap.put(p.name(), p);
                        }
                        for (ParamInstruction tp : targetParams) {
                            ParamInstruction op = ovParamMap.get(tp.name());
                            if (op == null) {
                                if (!tp.tunnel()) {
                                    throw new XsltStaticError("XTSE3070", "Non-tunnel param '" + tp.name() + "' in overridden template missing from overriding template: " + tName);
                                }
                            } else {
                                if (tp.tunnel() != op.tunnel()) {
                                    throw new XsltStaticError("XTSE3070", "Param tunnel mismatch for '" + tp.name() + "' in overriding template: " + tName);
                                }
                                if (!java.util.Objects.equals(tp.asType(), op.asType())) {
                                    throw new XsltStaticError("XTSE3070", "Param type mismatch for '" + tp.name() + "' in overriding template: " + tName);
                                }
                            }
                        }
                        for (ParamInstruction op : ovParams) {
                            ParamInstruction tp = targetParams.stream().filter(p -> p.name().equals(op.name())).findFirst().orElse(null);
                            if (tp != null && tp.tunnel() != op.tunnel()) {
                                throw new XsltStaticError("XTSE3070", "Param tunnel mismatch for '" + op.name() + "' in overriding template: " + tName);
                            }
                        }
                    }
                    templates.addAll(ovTemplates);
                } else {
                    String modeAttr = ovEl.hasAttribute("mode") ? ovEl.getAttribute("mode").trim() : null;
                    if (modeAttr == null || modeAttr.isEmpty()) {
                        if (effMode == null || effMode.isEmpty() || "#unnamed".equals(effMode) || "#default".equals(effMode)) {
                            throw new XsltStaticError("XTSE3440", "Cannot override unnamed or default mode in xsl:override");
                        }
                    } else {
                        for (String mTok : modeAttr.split("\\s+")) {
                            if ("#unnamed".equals(mTok) || "#default".equals(mTok)) {
                                throw new XsltStaticError("XTSE3440", "Cannot override unnamed or default mode in xsl:override");
                            }
                            String resM = resolveModeQName(ovEl, mTok);
                            ModeDeclaration targetMode = findModeInPackage(usedPkg, resM);
                            if (targetMode == null) {
                                throw new XsltStaticError("XTSE3058", "Mode '" + resM + "' not found in used package");
                            }
                            if ("final".equals(targetMode.visibility())) {
                                throw new XsltStaticError("XTSE3060", "Cannot override final mode '" + resM + "'");
                            }
                            if ("private".equals(targetMode.visibility())) {
                                throw new XsltStaticError("XTSE3060", "Cannot override private mode '" + resM + "'");
                            }
                            if (!declaredModeNamesStack.get().isEmpty()) {
                                declaredModeNamesStack.get().peek().add(resM);
                                declaredModeNamesStack.get().peek().add(targetMode.name());
                            }
                            declaredModeNames.add(resM);
                            declaredModeNames.add(targetMode.name());
                        }
                    }
                    defaultModeStack.get().push(effMode != null ? effMode : "#default");
                    List<TemplateRule> ovTemplates;
                    try {
                        ovTemplates = parseTemplate(ovEl, effMode, thisPrecedence, minImportPrecedence);
                    } finally {
                        defaultModeStack.get().pop();
                    }
                    templates.addAll(ovTemplates);
                }
            } else if ("variable".equals(ovLocal) || "param".equals(ovLocal)) {
                String vName = ovEl.getAttribute("name").trim();
                if (!overriddenVars.add(vName)) {
                    throw new XsltStaticError("XTSE0580", "Duplicate override for variable " + vName);
                }
                String vEq = resolveQName(ovEl, vName);
                VariableInstruction target = findVariableInPackage(usedPkg, vEq);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding variable not found in used package: " + vName);
                }
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final variable: " + vName);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private variable: " + vName);
                }
                String origName = vName + "_original_";
                boolean hasOrig = containsOriginal(ovEl);
                if (hasOrig) {
                    rewriteOriginalInElement(ovEl, origName);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    VariableInstruction origCopy = new VariableInstruction(origName, target.select(), target.selectAst(), target.body(), target.asType(), target.visibility(), target.asTypeStr(), target.contextItemAbsent(), target.baseUri(), target.backwardsCompatible());
                    globalVariables.add(origCopy);
                }

                VariableInstruction ovVar = parseVariable(ovEl);
                if (target.asType() != null || ovVar.asType() != null) {
                    if (target.asType() == null || ovVar.asType() == null || !java.util.Objects.equals(target.asType(), ovVar.asType())) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable type does not match overridden variable: " + vName);
                    }
                }
                if (target.asTypeStr() != null || ovVar.asTypeStr() != null) {
                    if (target.asTypeStr() == null || ovVar.asTypeStr() == null) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable declared type does not match overridden variable: " + vName);
                    }
                    String tType = resolveQName(ovEl, target.asTypeStr().trim());
                    String oType = resolveQName(ovEl, ovVar.asTypeStr().trim());
                    if (!tType.equals(oType)) {
                        throw new XsltStaticError("XTSE3070", "Overriding variable declared type does not match overridden variable: " + vName);
                    }
                }
                globalVariables.add(ovVar);
            } else if ("attribute-set".equals(ovLocal)) {
                String asName = ovEl.getAttribute("name").trim();
                if (!overriddenAttrSets.add(asName)) {
                    throw new XsltStaticError("XTSE3051", "Duplicate override for attribute-set " + asName);
                }
                String asEq = resolveQName(ovEl, asName);
                AttributeSetDefinition target = findAttributeSetInPackage(usedPkg, asEq);
                if (target == null) {
                    throw new XsltStaticError("XTSE3058", "Overriding attribute-set not found in used package: " + asName);
                }
                if ("final".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override final attribute-set: " + asName);
                }
                if ("private".equals(target.visibility())) {
                    throw new XsltStaticError("XTSE3060", "Cannot override private attribute-set: " + asName);
                }
                String origName = asName + "_original_";
                boolean hasOrig = containsOriginal(ovEl);
                if (hasOrig) {
                    rewriteOriginalInElement(ovEl, origName);
                }
                if (!"abstract".equals(target.visibility()) && hasOrig) {
                    List<String> targetUses = new ArrayList<>();
                    if (target.useAttributeSets() != null) {
                        for (String u : target.useAttributeSets()) {
                            if (usedPkgPrivateAsNames.contains(u)) {
                                targetUses.add(pkgScopePrefix + u);
                            } else {
                                targetUses.add(u);
                            }
                        }
                    }
                    AttributeSetDefinition origCopy = new AttributeSetDefinition(origName, targetUses, target.attributes(), thisPrecedence, target.visibility());
                    attributeSets.add(origCopy);
                }
                AttributeSetDefinition ovAs = parseAttributeSet(ovEl, thisPrecedence);
                attributeSets.add(ovAs);
            }
        }

        // Import non-overridden components from usedPkg
        // Functions:
        for (FunctionDefinition fd : usedPkg.functions()) {
            int arity = fd.params() != null ? fd.params().size() : 0;
            String key = fd.name() + "#" + arity;
            if (overriddenFuncs.contains(key)) continue;
            String vis = fd.visibility();
            if ("private".equals(vis)) {
                functions.add(fd);
                String local = extractLocalName(fd.name());
                if (fd.namespaceUri() != null && !fd.namespaceUri().isEmpty()) {
                    usedPackagePrivateFunctions.get().peek().add("Q{" + fd.namespaceUri() + "}" + local + "#" + arity);
                } else {
                    usedPackagePrivateFunctions.get().peek().add(local + "#" + arity);
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String funcQName = "Q{" + fd.namespaceUri() + "}" + extractLocalName(fd.name());
            String effectiveVis = applyAccepts(accepts, "function", funcQName, arity, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), "abstract", fd.params(), fd.body(), fd.asSequenceType(), "abstract", fd.cached(), fd.newEachTime()));
                }
                continue;
            }
            String fKey = funcQName + "#" + arity;
            if (declaredFunctions.contains(fKey)) {
                throw new XsltStaticError("XTSE3050", "Accepted function collides with declared function: " + fKey);
            }
            if (!acceptedFunctions.add(fKey)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted function from used package: " + fKey);
            }
            functions.add(new FunctionDefinition(fd.name(), fd.namespaceUri(), fd.asType(), effectiveVis, fd.params(), fd.body(), fd.asSequenceType(), fd.declaredVisibility(), fd.cached(), fd.newEachTime()));
        }

        // Templates:
        for (TemplateRule tr : usedPkg.templates()) {
            if (tr.name() != null && !tr.name().isEmpty()) {
                if (isMaskedTemplate(tr, usedPkg.templates())) continue;
                if (overriddenTemplates.contains(tr.name())) continue;
                String vis = tr.visibility();
                if ("private".equals(vis)) {
                    templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "private", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri()));
                    if (tr.name() != null) {
                        if (tr.name().startsWith("Q{") && tr.name().contains("}")) {
                            usedPackagePrivateTemplates.get().peek().add(tr.name());
                            usedPackagePrivateTemplates.get().peek().add(tr.name().substring(tr.name().indexOf('}') + 1));
                        } else {
                            int colon = tr.name().indexOf(':');
                            if (colon > 0) {
                                String pfx = tr.name().substring(0, colon);
                                String local = tr.name().substring(colon + 1);
                                String uri = elem.lookupNamespaceURI(pfx);
                                if (uri != null && !uri.isEmpty()) {
                                    usedPackagePrivateTemplates.get().peek().add("Q{" + uri + "}" + local);
                                }
                                usedPackagePrivateTemplates.get().peek().add(local);
                            } else {
                                usedPackagePrivateTemplates.get().peek().add(tr.name());
                            }
                        }
                    }
                    continue;
                }
                if ("hidden".equals(vis)) {
                    continue;
                }
                if (vis == null) continue;
                String effectiveVis = applyAccepts(accepts, "template", tr.name(), 0, vis);
                if ("hidden".equals(effectiveVis)) {
                    if ("abstract".equals(vis)) {
                        templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "abstract", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri()));
                    }
                    continue;
                }
                String tEq = tr.name();
                if (declaredTemplates.contains(tEq)) {
                    throw new XsltStaticError("XTSE3050", "Accepted template collides with declared template: " + tEq);
                }
                if (!acceptedTemplates.add(tEq)) {
                    throw new XsltStaticError("XTSE3050", "Duplicate accepted template from used package: " + tEq);
                }
                templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), effectiveVis, tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri()));
            } else if (tr.matchPattern() != null) {
                String mode = tr.mode();
                if (mode == null || mode.isEmpty() || "#default".equals(mode) || "#unnamed".equals(mode)) {
                    templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), "private", tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri()));
                    continue;
                }
                ModeDeclaration md = findModeInPackage(usedPkg, mode);
                if (md != null && ("public".equals(md.visibility()) || "final".equals(md.visibility()))) {
                    String effectiveVis = applyAccepts(accepts, "mode", mode, 0, md.visibility());
                    if (!"hidden".equals(effectiveVis)) {
                        templates.add(new TemplateRule(tr.matchPattern(), tr.patternAst(), tr.priority(), tr.mode(), tr.name(), tr.body(), thisPrecedence - 1, minImportPrecedence, TEMPLATE_DECL_COUNTER.incrementAndGet(), tr.asType(), tr.xpathDefaultNamespace(), effectiveVis, tr.contextItemAbsent(), tr.contextItemUse(), tr.contextItemAs(), tr.defaultCollation(), tr.baseUri()));
                    }
                }
            }
        }

        // Global variables:
        for (VariableInstruction vi : usedPkg.globalVariables()) {
            if (overriddenVars.contains(vi.name())) continue;
            String vis = vi.visibility();
            if ("private".equals(vis)) {
                globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), vi.visibility(), vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible()));
                String vName = vi.name();
                if (vName.startsWith("Q{") && vName.contains("}")) {
                    usedPackagePrivateVariables.get().peek().add(vName);
                    usedPackagePrivateVariables.get().peek().add(vName.substring(vName.indexOf('}') + 1));
                } else {
                    int colon = vName.indexOf(':');
                    if (colon > 0) {
                        String pfx = vName.substring(0, colon);
                        String local = vName.substring(colon + 1);
                        String uri = elem.lookupNamespaceURI(pfx);
                        if (uri != null && !uri.isEmpty()) {
                            usedPackagePrivateVariables.get().peek().add("Q{" + uri + "}" + local);
                        }
                        usedPackagePrivateVariables.get().peek().add(local);
                    } else {
                        usedPackagePrivateVariables.get().peek().add(vName);
                    }
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String effectiveVis = applyAccepts(accepts, "variable", vi.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), "abstract", vi.asTypeStr(), vi.contextItemAbsent(), vi.baseUri(), vi.backwardsCompatible()));
                }
                continue;
            }
            String vEq = vi.name();
            if (declaredVariables.contains(vEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted variable collides with declared variable: " + vEq);
            }
            if (!acceptedVariables.add(vEq)) {
                throw new XsltStaticError("XTSE3050", "Duplicate accepted variable from used package: " + vEq);
            }
            globalVariables.add(new VariableInstruction(vi.name(), vi.select(), vi.selectAst(), vi.body(), vi.asType(), effectiveVis, vi.asTypeStr(), true, vi.baseUri(), vi.backwardsCompatible()));
        }

        // Attribute sets:
        Set<String> thisPkgAcceptedAttributeSets = new HashSet<>();
        for (AttributeSetDefinition asd : usedPkg.attributeSets()) {
            if (overriddenAttrSets.contains(asd.name())) continue;
            String vis = asd.visibility();
            List<String> rewrittenUses = new ArrayList<>();
            if (asd.useAttributeSets() != null) {
                for (String u : asd.useAttributeSets()) {
                    if (usedPkgPrivateAsNames.contains(u)) {
                        rewrittenUses.add(pkgScopePrefix + u);
                    } else {
                        rewrittenUses.add(u);
                    }
                }
            }
            if ("private".equals(vis)) {
                attributeSets.add(new AttributeSetDefinition(pkgScopePrefix + asd.name(), rewrittenUses, asd.attributes(), asd.importPrecedence(), asd.visibility()));
                String asName = asd.name();
                if (asName.startsWith("Q{") && asName.contains("}")) {
                    usedPackagePrivateAttributeSets.get().peek().add(asName);
                    usedPackagePrivateAttributeSets.get().peek().add(asName.substring(asName.indexOf('}') + 1));
                } else {
                    int colon = asName.indexOf(':');
                    if (colon > 0) {
                        String pfx = asName.substring(0, colon);
                        String local = asName.substring(colon + 1);
                        String uri = elem.lookupNamespaceURI(pfx);
                        if (uri != null && !uri.isEmpty()) {
                            usedPackagePrivateAttributeSets.get().peek().add("Q{" + uri + "}" + local);
                        }
                        usedPackagePrivateAttributeSets.get().peek().add(local);
                    } else {
                        usedPackagePrivateAttributeSets.get().peek().add(asName);
                    }
                }
                continue;
            }
            if ("hidden".equals(vis)) {
                continue;
            }
            if (vis == null) continue;
            String effectiveVis = applyAccepts(accepts, "attribute-set", asd.name(), 0, vis);
            if ("hidden".equals(effectiveVis)) {
                if ("abstract".equals(vis)) {
                    attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(), thisPrecedence - 1, "abstract"));
                }
                continue;
            }
            String asEq = asd.name();
            if (declaredAttributeSets.contains(asEq)) {
                throw new XsltStaticError("XTSE3050", "Accepted attribute-set collides with declared attribute-set: " + asEq);
            }
            if (!thisPkgAcceptedAttributeSets.contains(asEq)) {
                if (!acceptedAttributeSets.add(asEq)) {
                    throw new XsltStaticError("XTSE3050", "Duplicate accepted attribute-set from used package: " + asEq);
                }
                thisPkgAcceptedAttributeSets.add(asEq);
            }
            attributeSets.add(new AttributeSetDefinition(asd.name(), rewrittenUses, asd.attributes(), thisPrecedence - 1, effectiveVis));
        }


    }



    private static double getTokenPriority(String tok) {
        if ("*".equals(tok)) {
            return -0.5;
        }
        if (tok.endsWith(":*") || tok.startsWith("*:")) {
            return -0.25;
        }
        if (tok.startsWith("Q{") && tok.endsWith("}*")) {
            return -0.25;
        }
        return 0.0;
    }

    private String resolveAcceptToken(Element elem, String tok) {
        if ("*".equals(tok)) return "*";
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String uri = elem.lookupNamespaceURI(prefix);
            if (uri != null) {
                return "Q{" + uri + "}*";
            }
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        if (tok.startsWith("*:")) {
            return tok;
        }
        if (tok.contains("#")) {
            int hash = tok.indexOf('#');
            String fn = tok.substring(0, hash);
            String arity = tok.substring(hash + 1);
            if (fn.contains(":")) {
                String prefix = fn.substring(0, fn.indexOf(':'));
                String local = fn.substring(fn.indexOf(':') + 1);
                String uri = elem.lookupNamespaceURI(prefix);
                if (uri != null) {
                    return "Q{" + uri + "}" + local + "#" + arity;
                }
                throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
            }
            return tok;
        }
        if (tok.contains(":")) {
            String prefix = tok.substring(0, tok.indexOf(':'));
            String local = tok.substring(tok.indexOf(':') + 1);
            String uri = elem.lookupNamespaceURI(prefix);
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            }
            throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accept names: " + prefix);
        }
        return tok;
    }

    private String applyAccepts(List<AcceptDeclaration> accepts, String compType, String qname, int arity, String origVis) {
        double bestPriority = Double.NEGATIVE_INFINITY;
        String lastVis = null;
        Set<String> explicitVis = new LinkedHashSet<>();

        for (AcceptDeclaration ad : accepts) {
            if (ad.matches(compType, qname, arity)) {
                double prio = ad.getPriority(compType, qname, arity);
                if ("abstract".equals(origVis) && ("public".equals(ad.visibility()) || "final".equals(ad.visibility()))) {
                    if (prio < 0.0) {
                        continue; // Wildcard: treated as non-match
                    } else {
                        throw new XsltStaticError("XTSE3040", "Cannot accept abstract component " + qname + " as " + ad.visibility());
                    }
                }
                if (prio > bestPriority) {
                    bestPriority = prio;
                    lastVis = ad.visibility();
                    if (prio == 0.0) {
                        explicitVis.clear();
                        explicitVis.add(ad.visibility());
                    }
                } else if (prio == bestPriority) {
                    lastVis = ad.visibility();
                    if (prio == 0.0) {
                        explicitVis.add(ad.visibility());
                    }
                }
            }
        }

        if (explicitVis.size() > 1) {
            throw new XsltStaticError("XTSE3025", "Conflicting accept visibility for " + compType + " " + qname + ": " + explicitVis);
        }

        String effectiveVis = lastVis != null ? lastVis : ("abstract".equals(origVis) ? "abstract" : "private");
        if (effectiveVis != null && "public".equals(effectiveVis) && "final".equals(origVis)) {
            throw new XsltStaticError("XTSE3040", "Cannot widen visibility of final " + compType + " to public: " + qname);
        }
        if (effectiveVis == null) {
            effectiveVis = isCurrentPackage() ? "private" : "public";
        }
        return effectiveVis;
    }

    private static boolean containsOriginal(Node node) {
        if (node.getNodeType() == Node.ELEMENT_NODE) {
            Element el = (Element) node;
            NamedNodeMap attrs = el.getAttributes();
            for (int i = 0; i < attrs.getLength(); i++) {
                String val = attrs.item(i).getNodeValue();
                if (val != null && (val.contains("original") || val.contains("xsl:original"))) return true;
            }
            NodeList ch = el.getChildNodes();
            for (int i = 0; i < ch.getLength(); i++) {
                if (containsOriginal(ch.item(i))) return true;
            }
        } else if (node.getNodeType() == Node.TEXT_NODE || node.getNodeType() == Node.CDATA_SECTION_NODE) {
            String val = node.getNodeValue();
            if (val != null && val.contains("original")) return true;
        }
        return false;
    }

    private void rewriteOriginalInElement(Element elem, String origName) {
        NamedNodeMap attrs = elem.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node attr = attrs.item(i);
            String val = attr.getNodeValue();
            if (val != null && val.contains("original")) {
                attr.setNodeValue(rewriteOriginalString(val, origName));
            }
        }
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node ch = children.item(i);
            if (ch.getNodeType() == Node.ELEMENT_NODE) {
                Element chEl = (Element) ch;
                if (XSLT_NS.equals(chEl.getNamespaceURI()) && "call-template".equals(chEl.getLocalName())) {
                    String ctName = chEl.getAttribute("name").trim();
                    if ("xsl:original".equals(ctName) || ctName.endsWith(":original")) {
                        chEl.setAttribute("name", origName);
                    }
                }
                rewriteOriginalInElement(chEl, origName);
            } else if (ch.getNodeType() == Node.TEXT_NODE || ch.getNodeType() == Node.CDATA_SECTION_NODE) {
                String val = ch.getNodeValue();
                if (val != null && val.contains("original")) {
                    ch.setNodeValue(rewriteOriginalString(val, origName));
                }
            }
        }
    }

    private static String rewriteOriginalString(String str, String origName) {
        return str.replaceAll("\\$([a-zA-Z0-9_-]+:)?original\\b", "\\$" + java.util.regex.Matcher.quoteReplacement(origName))
                  .replaceAll("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original(?=\\s*[(#])", java.util.regex.Matcher.quoteReplacement(origName))
                  .replaceAll("(?<![a-zA-Z0-9_$-])([a-zA-Z0-9_-]+:)?original\\b", java.util.regex.Matcher.quoteReplacement(origName));
    }

    private FunctionDefinition findFunctionInPackage(Stylesheet pkg, String name, int arity) {
        String targetUri = "";
        String targetLocal = name;
        if (name.startsWith("Q{") && name.contains("}")) {
            targetUri = name.substring(2, name.indexOf('}'));
            targetLocal = name.substring(name.indexOf('}') + 1);
        }

        for (FunctionDefinition fd : pkg.functions()) {
            int fArity = fd.params() != null ? fd.params().size() : 0;
            if (arity != -1 && fArity != arity) continue;

            String fdUri = fd.namespaceUri() != null ? fd.namespaceUri() : "";
            String fdLocal = extractLocalName(fd.name());

            if (!targetUri.isEmpty()) {
                if (targetUri.equals(fdUri) && targetLocal.equals(fdLocal)) {
                    return fd;
                }
            } else {
                if (matchQNameExact(fd.name(), name)) {
                    return fd;
                }
            }
        }
        return null;
    }

    private boolean isMaskedTemplate(TemplateRule rule, List<TemplateRule> allTemplates) {
        if (rule.name() == null || rule.matchPattern() != null) {
            return false;
        }
        for (TemplateRule other : allTemplates) {
            if (other == rule || other.name() == null || other.matchPattern() != null) {
                continue;
            }
            if (matchQNameExact(other.name(), rule.name())) {
                if (other.importPrecedence() > rule.importPrecedence()) {
                    return true;
                }
                if (other.importPrecedence() == rule.importPrecedence() &&
                        !"private".equals(other.visibility()) && "private".equals(rule.visibility())) {
                    return true;
                }
            }
        }
        return false;
    }

    private TemplateRule findTemplateInPackage(Stylesheet pkg, String name) {
        TemplateRule best = null;
        for (TemplateRule tr : pkg.templates()) {
            if (tr.name() != null && matchQNameExact(tr.name(), name)) {
                if (best == null || tr.importPrecedence() > best.importPrecedence() ||
                        (tr.importPrecedence() == best.importPrecedence() && !"private".equals(tr.visibility()) && "private".equals(best.visibility()))) {
                    best = tr;
                }
            }
        }
        return best;
    }

    private VariableInstruction findVariableInPackage(Stylesheet pkg, String name) {
        for (VariableInstruction vi : pkg.globalVariables()) {
            if (matchQNameExact(vi.name(), name)) {
                return vi;
            }
        }
        return null;
    }

    private AttributeSetDefinition findAttributeSetInPackage(Stylesheet pkg, String name) {
        for (AttributeSetDefinition asd : pkg.attributeSets()) {
            if (matchQNameExact(asd.name(), name)) {
                return asd;
            }
        }
        return null;
    }

    private ModeDeclaration findModeInPackage(Stylesheet pkg, String name) {
        for (ModeDeclaration md : pkg.modes()) {
            if (matchQNameExact(md.name(), name)) {
                return md;
            }
        }
        return null;
    }

    private boolean matchQNameExact(String name1, String name2) {
        if (name1 == null || name2 == null) return false;
        if (name1.equals(name2)) return true;

        String uri1 = "", local1 = name1;
        if (name1.startsWith("Q{") && name1.contains("}")) {
            uri1 = name1.substring(2, name1.indexOf('}'));
            local1 = name1.substring(name1.indexOf('}') + 1);
        }
        String uri2 = "", local2 = name2;
        if (name2.startsWith("Q{") && name2.contains("}")) {
            uri2 = name2.substring(2, name2.indexOf('}'));
            local2 = name2.substring(name2.indexOf('}') + 1);
        }

        if (!uri1.isEmpty() || !uri2.isEmpty()) {
            return uri1.equals(uri2) && local1.equals(local2);
        }

        String pureLocal1 = local1.contains(":") ? local1.substring(local1.indexOf(':') + 1) : local1;
        String pureLocal2 = local2.contains(":") ? local2.substring(local2.indexOf(':') + 1) : local2;
        return pureLocal1.equals(pureLocal2);
    }

    public Stylesheet resolvePackage(String uri, VersionRanges ranges, String baseUri) {
        PackageRegistry.Entry entry = packageRegistry.find(uri, ranges);
        if (entry == null && baseUri != null) {
            scanDirectoryForPackages(baseUri);
            entry = packageRegistry.find(uri, ranges);
        }
        if (entry == null) {
            throw new XsltStaticError("XTSE3000", "No package matching name '" + uri + "' could be located");
        }

        Set<String> stack = PACKAGE_LOADING_STACK.get();
        if (stack.contains(entry.uri())) {
            throw new XsltStaticError("XTSE3005", "Circular package dependency: " + entry.uri());
        }

        if (entry.stylesheet() != null) {
            return entry.stylesheet();
        }

        stack.add(entry.uri());
        try {
            Stylesheet loaded = loadPackageEntry(entry);
            entry.setStylesheet(loaded);
            return loaded;
        } finally {
            stack.remove(entry.uri());
        }
    }

    private Stylesheet loadPackageEntry(PackageRegistry.Entry entry) {
        boolean oldSecondary = isSecondaryPackage.get();
        isSecondaryPackage.set(true);
        try {
            if (entry.source() instanceof File f) {
                try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
                    return load(r, f.toURI().toASCIIString());
                }
            } else if (entry.source() instanceof String xml) {
                return load(new StringReader(xml), entry.systemId());
            } else if (entry.source() instanceof Reader r) {
                return load(r, entry.systemId());
            } else if (entry.source() instanceof InputStream in) {
                return load(in, entry.systemId());
            }
            throw new XsltStaticError("XTSE3000", "Cannot load package: " + entry.uri());
        } catch (XsltException e) {
            throw e;
        } catch (Exception e) {
            throw new XsltStaticError("XTSE3000", "Failed to load package " + entry.uri() + ": " + e.getMessage(), e);
        } finally {
            isSecondaryPackage.set(oldSecondary);
        }
    }

    private void scanDirectoryForPackages(String baseUri) {
        try {
            File baseFile = null;
            if (baseUri.startsWith("file:")) {
                baseFile = new File(URI.create(baseUri));
            } else {
                baseFile = new File(baseUri);
            }
            File dir = baseFile.isDirectory() ? baseFile : baseFile.getParentFile();
            if (dir == null || !dir.isDirectory()) return;

            File[] files = dir.listFiles((d, name) -> name.endsWith(".xsl") || name.endsWith(".xslt"));
            if (files == null) return;

            for (File f : files) {
                quickRegisterPackageFile(f);
            }
        } catch (Exception ignored) {
        }
    }

    private void quickRegisterPackageFile(File f) {
        try {
            byte[] bytes = new byte[2048];
            int read;
            try (FileInputStream fis = new FileInputStream(f)) {
                read = fis.read(bytes);
            }
            if (read <= 0) return;
            String header = new String(bytes, 0, read, StandardCharsets.UTF_8);
            if (!header.contains("<xsl:package") && !header.contains("<package")) return;

            java.util.regex.Matcher mName = java.util.regex.Pattern.compile("name\\s*=\\s*\"([^\"]+)\"").matcher(header);
            if (mName.find()) {
                String pkgName = mName.group(1).trim();
                java.util.regex.Matcher mVer = java.util.regex.Pattern.compile("package-version\\s*=\\s*\"([^\"]+)\"").matcher(header);
                String pkgVer = mVer.find() ? mVer.group(1).trim() : null;
                packageRegistry.register(pkgName, pkgVer, f, f.toURI().toASCIIString());
            }
        } catch (Exception ignored) {
        }
    }

    private static void validatePackageVersion(String v) {
        if (v == null || v.isEmpty()) {
            throw new XsltStaticError("XTSE0020", "Empty package-version attribute");
        }
        // W3C syntax: Integer ("." Integer)* ("-" NamePart)?
        // Where NamePart matches NCNameChar* without characters with surrogate / private use
        int dash = v.indexOf('-');
        String numPart = dash >= 0 ? v.substring(0, dash) : v;
        String namePart = dash >= 0 ? v.substring(dash + 1) : null;

        String[] parts = numPart.split("\\.", -1);
        for (String p : parts) {
            if (p.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "Invalid integer component in package-version: " + v);
            }
            for (int i = 0; i < p.length(); i++) {
                char c = p.charAt(i);
                if (c < '0' || c > '9') {
                    throw new XsltStaticError("XTSE0020", "Invalid integer component in package-version: " + v);
                }
            }
        }
        if (namePart != null) {
            if (namePart.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "Empty name part in package-version: " + v);
            }
            for (int i = 0; i < namePart.length(); i++) {
                int cp = namePart.codePointAt(i);
                if (Character.isSupplementaryCodePoint(cp)) {
                    i++;
                }
                // Disallow private use characters, surrogates, or invalid XML NameChar
                if ((cp >= 0xE000 && cp <= 0xF8FF) || (cp >= 0xF0000 && cp <= 0xFFFFD) || (cp >= 0x100000 && cp <= 0x10FFFD)) {
                    throw new XsltStaticError("XTSE0020", "Disallowed character in package-version name part: " + v);
                }
            }
        }
    }

    private boolean isBooleanLiteral(String val) {
        return "yes".equals(val) || "no".equals(val) || "true".equals(val) || "false".equals(val) || "1".equals(val) || "0".equals(val);
    }

    private static boolean isStaticVariableOrParam(Element elem) {
        if (!XSLT_NS.equals(elem.getNamespaceURI())) return false;
        String local = elem.getLocalName();
        if (!"variable".equals(local) && !"param".equals(local)) return false;
        String st = elem.getAttribute("static").trim();
        return "yes".equals(st) || "true".equals(st) || "1".equals(st);
    }

    private Document parseXmlDocument(InputSource source) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(source);
        stripCommentsAndPIs(doc);
        doc.normalize();
        return doc;
    }

    private static FlatNodeStore loadDomToStore(Document doc) {
        if (doc == null) return FlatNodeStore.builder().build();
        try {
            org.w3c.dom.ls.DOMImplementationLS lsImpl = (org.w3c.dom.ls.DOMImplementationLS) doc.getImplementation().getFeature("LS", "3.0");
            if (lsImpl != null) {
                org.w3c.dom.ls.LSSerializer serializer = lsImpl.createLSSerializer();
                serializer.getDomConfig().setParameter("xml-declaration", false);
                String xml = serializer.writeToString(doc);
                return new XmlTreeLoader().load(new StringReader(xml));
            }
        } catch (Exception ignored) {
        }
        return FlatNodeStore.builder().build();
    }

    private void preprocessStylesheet(Element root, Map<String, Sequence> staticVars, NodeStore dummyStore) {
        Set<String> visited = new HashSet<>();
        String currentUri = currentBaseUri();
        if (currentUri != null && !currentUri.isEmpty()) {
            visited.add(currentUri);
        }
        preprocessNode(root, staticVars, dummyStore, false, visited, false);
    }

    private boolean preprocessNode(Element elem, Map<String, Sequence> staticVars, NodeStore dummyStore, boolean isTopLevel, Set<String> visitedStaticVarModules, boolean isImported) {
        // Push xpath-default-namespace if present
        boolean pushedDefaultNs = false;
        if (elem.hasAttribute("xpath-default-namespace")) {
            pushXpathDefaultNamespace(elem.getAttribute("xpath-default-namespace").trim());
            pushedDefaultNs = true;
        }

        try {
            // 1. Evaluate use-when first!
            if (elem.getParentNode() != null && elem.getParentNode().getNodeType() == Node.ELEMENT_NODE) {
                Element parent = (Element) elem.getParentNode();
                if (parent.getParentNode() instanceof Document && XSLT_NS.equals(elem.getNamespaceURI())
                        && !KNOWN_TOP_LEVEL_DECLARATIONS.contains(elem.getLocalName()) && isForwardsCompatible(elem)) {
                    elem.getParentNode().removeChild(elem);
                    return false;
                }
                // Expand shadow _use-when before evaluation
                NamedNodeMap currentAttrs = elem.getAttributes();
                Attr shadowUseWhen = null;
                for (int i = 0; i < currentAttrs.getLength(); i++) {
                    Attr a = (Attr) currentAttrs.item(i);
                    String aname = a.getName();
                    String alocal = a.getLocalName();
                    if ("_use-when".equals(aname) || (alocal != null && "_use-when".equals(alocal))) {
                        shadowUseWhen = a;
                        break;
                    }
                }
                if (shadowUseWhen != null) {
                    String expanded = BytecodeRuntimeHelper.evaluateStaticAvt(shadowUseWhen.getValue(), staticVars, dummyStore, currentXpathDefaultNamespace());
                    String targetAttr = (XSLT_NS.equals(elem.getNamespaceURI()) || shadowUseWhen.getPrefix() == null) ? "use-when" : shadowUseWhen.getPrefix() + ":use-when";
                    elem.setAttribute(targetAttr, expanded);
                    elem.removeAttributeNode(shadowUseWhen);
                }

                String useWhenExpr = null;
                Attr useWhenAttr = null;

                if (XSLT_NS.equals(elem.getNamespaceURI())) {
                    if (elem.hasAttribute("use-when")) {
                        useWhenAttr = elem.getAttributeNode("use-when");
                        useWhenExpr = useWhenAttr.getValue();
                    }
                } else {
                    if (elem.hasAttributeNS(XSLT_NS, "use-when")) {
                        useWhenAttr = elem.getAttributeNodeNS(XSLT_NS, "use-when");
                        useWhenExpr = useWhenAttr.getValue();
                    } else if (elem.hasAttribute("xsl:use-when")) {
                        useWhenAttr = elem.getAttributeNode("xsl:use-when");
                        useWhenExpr = useWhenAttr.getValue();
                    }
                }

                if (useWhenExpr != null && !useWhenExpr.isBlank()) {
                    boolean keep = evaluateUseWhen(useWhenExpr, elem, staticVars, dummyStore);
                    if (!keep) {
                        elem.getParentNode().removeChild(elem);
                        return false;
                    } else {
                        elem.removeAttributeNode(useWhenAttr);
                    }
                }

                // If kept, check forbidden xsl:use-when on XSLT elements (XTSE0090)
                if (XSLT_NS.equals(elem.getNamespaceURI())) {
                    if (elem.hasAttributeNS(XSLT_NS, "use-when") || elem.hasAttribute("xsl:use-when")) {
                        throw new XsltStaticError("XTSE0090", "xsl:use-when attribute in XSLT namespace is not allowed on XSLT elements: <xsl:" + elem.getLocalName() + ">");
                    }
                }
            }

            // 2. Preprocess included/imported stylesheet for static variables
            if (XSLT_NS.equals(elem.getNamespaceURI()) && ("include".equals(elem.getLocalName()) || "import".equals(elem.getLocalName()))) {
                if (!isTopLevel && "import".equals(elem.getLocalName())) {
                    throw new XsltStaticError("XTSE0190", "xsl:import must be a top-level element");
                }
                String href = elem.getAttribute("href").trim();
                if (!href.isEmpty()) {
                    try {
                        InputSource incSource = resolveSource(href, currentBaseUri());
                        String canonicalInc = incSource.getSystemId() != null ? incSource.getSystemId() : href;
                        Document incDoc = parseXmlDocument(incSource);
                        Element incRoot = incDoc.getDocumentElement();
                        boolean hasStaticVar = false;
                        Node testChild = incRoot.getFirstChild();
                        while (testChild != null) {
                            if (testChild.getNodeType() == Node.ELEMENT_NODE && isStaticVariableOrParam((Element) testChild)) {
                                hasStaticVar = true;
                                break;
                            }
                            testChild = testChild.getNextSibling();
                        }
                        if ("include".equals(elem.getLocalName()) && visitedStaticVarModules.contains(canonicalInc)) {
                            throw new XsltStaticError("XTSE0180", "Circular xsl:include detected: " + href);
                        }
                        if (!visitedStaticVarModules.add(canonicalInc)) {
                            if (hasStaticVar) {
                                throw new XsltStaticError("XTSE3450", "The same stylesheet module is imported or included more than once and declares a static variable: " + href);
                            }
                            return true;
                        }
                        boolean isChildImported = isImported || "import".equals(elem.getLocalName());
                        Node incChild = incRoot.getFirstChild();
                        while (incChild != null) {
                            Node nextInc = incChild.getNextSibling();
                            if (incChild.getNodeType() == Node.ELEMENT_NODE) {
                                preprocessNode((Element) incChild, staticVars, dummyStore, true, visitedStaticVarModules, isChildImported);
                            }
                            incChild = nextInc;
                        }
                    } catch (XsltStaticError e) {
                        if ("XTSE0190".equals(e.getErrorCode()) || "XTSE0180".equals(e.getErrorCode()) || "XTSE3450".equals(e.getErrorCode())) {
                            throw e;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            // 3. Literal result element shadow attribute validation & expansion
            if (!XSLT_NS.equals(elem.getNamespaceURI())) {
                NamedNodeMap attrs = elem.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Attr attr = (Attr) attrs.item(i);
                    String local = attr.getLocalName();
                    String prefix = attr.getPrefix();
                    if ((XSLT_NS.equals(attr.getNamespaceURI()) || "xsl".equals(prefix)) && local != null && local.startsWith("_") && !local.startsWith("__")) {
                        throw new XsltStaticError("XTSE0805", "Shadow attributes in XSLT namespace are not allowed on literal result elements: " + attr.getName());
                    }
                }
            } else {
                List<Attr> shadowAttrs = new ArrayList<>();
                NamedNodeMap attrs = elem.getAttributes();
                for (int i = 0; i < attrs.getLength(); i++) {
                    Attr attr = (Attr) attrs.item(i);
                    String name = attr.getName();
                    String local = attr.getLocalName();
                    if ((name.startsWith("_") && !name.startsWith("__")) || (local != null && local.startsWith("_") && !local.startsWith("__"))) {
                        shadowAttrs.add(attr);
                    }
                }
                for (Attr shadow : shadowAttrs) {
                    String expanded = BytecodeRuntimeHelper.evaluateStaticAvt(shadow.getValue(), staticVars, dummyStore, currentXpathDefaultNamespace());
                    String prefix = shadow.getPrefix();
                    String target;
                    if (prefix != null && !prefix.isEmpty()) {
                        target = prefix + ":" + shadow.getLocalName().substring(1);
                    } else {
                        target = shadow.getName().startsWith("_") ? shadow.getName().substring(1) : shadow.getLocalName().substring(1);
                    }
                    elem.setAttribute(target, expanded);
                    elem.removeAttributeNode(shadow);
                }
            }

            // 4. Recursively process children first so use-when=false children are stripped
            Node child = elem.getFirstChild();
            boolean isChildTopLevel = (elem.getParentNode() == null || elem.getParentNode().getNodeType() != Node.ELEMENT_NODE);
            while (child != null) {
                Node next = child.getNextSibling();
                if (child.getNodeType() == Node.ELEMENT_NODE) {
                    preprocessNode((Element) child, staticVars, dummyStore, isChildTopLevel, visitedStaticVarModules, isImported);
                }
                child = next;
            }

            // 5. Static variable and param handling (now that children with use-when=false have been stripped)
            if (XSLT_NS.equals(elem.getNamespaceURI()) && ("variable".equals(elem.getLocalName()) || "param".equals(elem.getLocalName()))) {
                boolean staticFlag = false;
                if (elem.hasAttribute("static")) {
                    String isStatic = elem.getAttribute("static").trim();
                    if (!isBooleanLiteral(isStatic)) {
                        throw new XsltStaticError("XTSE0020", "Invalid boolean value for static attribute: '" + isStatic + "'");
                    }
                    staticFlag = "yes".equals(isStatic) || "true".equals(isStatic) || "1".equals(isStatic);
                }
                if (staticFlag) {
                    if (!isTopLevel) {
                        throw new XsltStaticError("XTSE0010", "static='yes' is only allowed on top-level variable or param");
                    }
                    // Validate no child content
                    Node c = elem.getFirstChild();
                    while (c != null) {
                        if (c.getNodeType() == Node.ELEMENT_NODE || (c.getNodeType() == Node.TEXT_NODE && !c.getTextContent().isBlank())) {
                            if (elem.hasAttribute("select")) {
                                throw new XsltStaticError("XTSE0620", "Static variable or param with select attribute must not contain child content: " + elem.getAttribute("name"));
                            }
                            throw new XsltStaticError("XTSE0010", "Static variable or param must not contain child content: " + elem.getAttribute("name"));
                        }
                        c = c.getNextSibling();
                    }

                    String name = elem.getAttribute("name").trim();
                    if ("param".equals(elem.getLocalName())) {
                        if (elem.hasAttribute("visibility")) {
                            throw new XsltStaticError("XTSE0090", "visibility attribute is not allowed on xsl:param");
                        }
                        if (elem.hasAttribute("tunnel")) {
                            throw new XsltStaticError("XTSE0020", "tunnel attribute is not allowed on static param");
                        }
                        if ("yes".equals(elem.getAttribute("required"))) {
                            if (elem.hasAttribute("select")) {
                                throw new XsltStaticError("XTSE0010", "Parameter with required='yes' cannot specify select");
                            }
                            if (!staticParameters.containsKey(name)) {
                                throw new XsltDynamicError("XTDE0050", "Required static parameter $" + name + " was not supplied");
                            }
                        }
                        if (elem.hasAttribute("as") && !elem.hasAttribute("select")) {
                            SequenceType asType = parseSequenceType(elem.getAttribute("as").trim(), elem);
                            if (!asType.allowsEmpty() && !staticParameters.containsKey(name)) {
                                throw new XsltDynamicError("XTDE0700", "Implicitly mandatory static parameter $" + name + " was not supplied");
                            }
                        }
                    }

                    Sequence val;
                    if (staticParameters.containsKey(name)) {
                        val = staticParameters.get(name);
                    } else if (elem.hasAttribute("select")) {
                        String select = elem.getAttribute("select");
                        XPathNode ast = parseXPath(select, currentXpathDefaultNamespace());
                        val = XPathEvaluator.eval(ast, dummyStore, -1, staticVars);
                    } else {
                        val = Sequence.empty();
                    }

                    if (elem.hasAttribute("as")) {
                        SequenceType asType = parseSequenceType(elem.getAttribute("as").trim(), elem);
                        val = BytecodeRuntimeHelper.validateAndCoerce(name, val, asType.toString());
                    }

                    if (!isImported || !staticVars.containsKey(name)) {
                        staticVars.put(name, val);
                        staticVars.put("$" + name, val);
                    }
                }
            }

            return true;
        } finally {
            if (pushedDefaultNs) {
                popXpathDefaultNamespace();
            }
        }
    }

    private boolean evaluateUseWhen(String expr, Element elem, Map<String, Sequence> staticVars, NodeStore dummyStore) {
        String trimmed = expr != null ? expr.trim() : "";
        if ("true".equalsIgnoreCase(trimmed) || "1".equals(trimmed)) {
            return true;
        }
        if ("false".equalsIgnoreCase(trimmed) || "0".equals(trimmed)) {
            return false;
        }
        try {
            XPathNode ast = parseXPath(expr, currentXpathDefaultNamespace());
            Sequence result = XPathEvaluator.evalStatic(ast, staticVars);
            return XdmCoercion.effectiveBooleanValue(result);
        } catch (Exception e) {
            if (e instanceof XsltException xe && xe.errorCode() != null) {
                throw xe;
            }
            throw new XsltStaticError("XTSE0550", "Error evaluating use-when expression '" + expr + "': " + e.getMessage(), e);
        }
    }

    private void validateCallTemplates(List<TemplateRule> templates, List<FunctionDefinition> functions) {
        Map<String, TemplateRule> namedTemplates = new HashMap<>();
        for (TemplateRule tr : templates) {
            if (tr.name() != null) {
                TemplateRule prev = namedTemplates.get(tr.name());
                if (prev != null && prev.importPrecedence() == tr.importPrecedence()) {
                    if ("private".equals(prev.visibility()) && !"private".equals(tr.visibility())) {
                        namedTemplates.put(tr.name(), tr);
                        continue;
                    }
                    if (!"private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    if ("private".equals(prev.visibility()) && "private".equals(tr.visibility())) {
                        continue;
                    }
                    String errCode = isCurrentPackage() ? "XTSE3050" : "XTSE0660";
                    throw new XsltStaticError(errCode, "Duplicate named template '" + tr.name() + "' with the same import precedence");
                }
                if (prev == null || tr.importPrecedence() > prev.importPrecedence()) {
                    namedTemplates.put(tr.name(), tr);
                }
            }
        }

        for (TemplateRule tr : templates) {
            validateCallTemplatesInInstructions(tr.body(), namedTemplates);
        }
        if (functions != null) {
            for (FunctionDefinition fn : functions) {
                validateCallTemplatesInInstructions(fn.body(), namedTemplates);
            }
        }
    }

    private void validateCallTemplatesInInstructions(List<XsltInstruction> instructions, Map<String, TemplateRule> namedTemplates) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction call) {
                TemplateRule target = namedTemplates.get(call.name());
                if (target == null) {
                    throw new XsltStaticError("XTSE0650", "Named template '" + call.name() + "' does not exist");
                }
                Map<String, ParamInstruction> declaredNonTunnelParams = new HashMap<>();
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel()) {
                        declaredNonTunnelParams.put(p.name(), p);
                        if (p.name().contains(":")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf(':') + 1), p);
                        } else if (p.name().startsWith("Q{") && p.name().contains("}")) {
                            declaredNonTunnelParams.put(p.name().substring(p.name().indexOf('}') + 1), p);
                        }
                    }
                }
                if (call.withParams() != null) {
                    for (WithParamInstruction wp : call.withParams()) {
                        if (!wp.tunnel()) {
                            ParamInstruction targetParam = declaredNonTunnelParams.get(wp.name());
                            if (targetParam == null && wp.name() != null) {
                                if (wp.name().contains(":")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf(':') + 1));
                                } else if (wp.name().startsWith("Q{") && wp.name().contains("}")) {
                                    targetParam = declaredNonTunnelParams.get(wp.name().substring(wp.name().indexOf('}') + 1));
                                }
                            }
                            if (targetParam == null) {
                                throw new XsltStaticError("XTSE0680", "xsl:call-template to '" + call.name() + "' passes non-tunnel parameter '" + wp.name() + "' which is not declared by the target template");
                            }
                            if (targetParam.asType() != null && wp.selectAst() != null) {
                                Sequence staticVal = inferStaticSequence(wp.selectAst());
                                if (staticVal != null) {
                                    if (staticVal.isEmpty()) {
                                        if (!targetParam.asType().allowsEmpty()) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value () of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    } else if (!targetParam.asType().matches(staticVal)) {
                                        try {
                                            BytecodeRuntimeHelper.validateAndCoerce(wp.name(), staticVal, targetParam.asType().toString(), "XTTE0590");
                                        } catch (Exception e) {
                                            throw new XsltTypeError("XTTE0590",
                                                    "Static value (" + staticVal + ") of with-param $" + wp.name() + " does not match declared type " + targetParam.asType());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                for (XsltInstruction child : target.body()) {
                    if (child instanceof ParamInstruction p && !p.tunnel() && p.required()) {
                        boolean supplied = false;
                        if (call.withParams() != null) {
                            for (WithParamInstruction wp : call.withParams()) {
                                if (!wp.tunnel()) {
                                    String wpName = wp.name();
                                    String pName = p.name();
                                    if (wpName.equals(pName)) {
                                        supplied = true;
                                        break;
                                    }
                                    String wpLocal = wpName.contains(":") ? wpName.substring(wpName.indexOf(':') + 1) : (wpName.startsWith("Q{") && wpName.contains("}") ? wpName.substring(wpName.indexOf('}') + 1) : wpName);
                                    String pLocal = pName.contains(":") ? pName.substring(pName.indexOf(':') + 1) : (pName.startsWith("Q{") && pName.contains("}") ? pName.substring(pName.indexOf('}') + 1) : pName);
                                    if (wpLocal.equals(pLocal)) {
                                        supplied = true;
                                        break;
                                    }
                                }
                            }
                        }
                        if (!supplied) {
                            throw new XsltStaticError("XTSE0690", "xsl:call-template to '" + call.name() + "' does not supply required parameter '" + p.name() + "'");
                        }
                    }
                }
            }
            recurseCallTemplatesInInstruction(inst, namedTemplates);
        }
    }

    private void recurseCallTemplatesInInstruction(XsltInstruction inst, Map<String, TemplateRule> namedTemplates) {
        if (inst instanceof SequenceInstruction seq) {
            validateCallTemplatesInInstructions(seq.children(), namedTemplates);
        } else if (inst instanceof IfInstruction ifInst) {
            validateCallTemplatesInInstructions(ifInst.body(), namedTemplates);
        } else if (inst instanceof ChooseInstruction choose) {
            for (ChooseInstruction.WhenClause wc : choose.whenClauses()) {
                validateCallTemplatesInInstructions(wc.body(), namedTemplates);
            }
            if (choose.otherwise() != null) {
                validateCallTemplatesInInstructions(choose.otherwise(), namedTemplates);
            }
        } else if (inst instanceof ForEachInstruction fe) {
            validateCallTemplatesInInstructions(fe.body(), namedTemplates);
        } else if (inst instanceof ForEachGroupInstruction feg) {
            validateCallTemplatesInInstructions(feg.body(), namedTemplates);
        } else if (inst instanceof IterateInstruction iter) {
            validateCallTemplatesInInstructions(iter.body(), namedTemplates);
            if (iter.onCompletion() != null) {
                validateCallTemplatesInInstructions(iter.onCompletion().body(), namedTemplates);
            }
        } else if (inst instanceof TryCatchInstruction tc) {
            validateCallTemplatesInInstructions(tc.tryBody(), namedTemplates);
            for (TryCatchInstruction.CatchClause cc : tc.catchClauses()) {
                validateCallTemplatesInInstructions(cc.body(), namedTemplates);
            }
        } else if (inst instanceof LiteralResultElement lre) {
            validateCallTemplatesInInstructions(lre.children(), namedTemplates);
        } else if (inst instanceof ElementInstruction elem) {
            validateCallTemplatesInInstructions(elem.children(), namedTemplates);
        } else if (inst instanceof VariableInstruction var) {
            validateCallTemplatesInInstructions(var.body(), namedTemplates);
        } else if (inst instanceof ParamInstruction param) {
            validateCallTemplatesInInstructions(param.body(), namedTemplates);
        } else if (inst instanceof WithParamInstruction wp) {
            validateCallTemplatesInInstructions(wp.body(), namedTemplates);
        } else if (inst instanceof FallbackInstruction fb) {
            validateCallTemplatesInInstructions(fb.instructions(), namedTemplates);
        } else if (inst instanceof ForkInstruction fork) {
            validateCallTemplatesInInstructions(fork.children(), namedTemplates);
            validateCallTemplatesInInstructions(fork.fallbacks(), namedTemplates);
        }
    }


    private static boolean containsUnquotedBrace(String s) {
        if (s == null) return false;
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inSingle) {
                if (c == '\'') inSingle = false;
            } else if (inDouble) {
                if (c == '"') inDouble = false;
            } else if (c == '\'') {
                inSingle = true;
            } else if (c == '"') {
                inDouble = true;
            } else if (c == '{') {
                if (i > 0 && s.charAt(i - 1) == 'Q') {
                    int close = s.indexOf('}', i);
                    if (close != -1) {
                        i = close;
                        continue;
                    }
                }
                return true;
            } else if (c == '}') {
                return true;
            }
        }
        return false;
    }

    private void validatePatternStaticWhole(String match, boolean isXslt30, Element elem) {
        if (containsUnquotedBrace(match)) {
            throw new XsltStaticError("XTSE0340", "Unquoted curly brace in match pattern: " + match);
        }
        String trimmed = match.trim();
        if (trimmed.startsWith("/[") || trimmed.matches("^/\\s*\\[.*")) {
            throw new XsltStaticError("XTSE0340", "/ followed by predicate is not allowed in match patterns: " + match);
        }
        if (trimmed.startsWith("/key(") || trimmed.matches("^/\\s*key\\s*\\(.*")
                || trimmed.startsWith("/id(") || trimmed.matches("^/\\s*id\\s*\\(.*")
                || trimmed.startsWith("/doc(") || trimmed.matches("^/\\s*doc\\s*\\(.*")
                || trimmed.startsWith("/element-with-id(") || trimmed.matches("^/\\s*element-with-id\\s*\\(.*")) {
            throw new XsltStaticError("XTSE0340", "/ followed by function is not allowed in match patterns: " + match);
        }
        if (trimmed.equals("/..") || trimmed.startsWith("/../") || trimmed.contains("/..") || trimmed.contains("..")) {
            throw new XsltStaticError("XTSE0340", "Parent axis '..' is not allowed in match patterns: " + match);
        }
        if (trimmed.matches("^\\(\\s*\\.\\[.*\\)\\s*$")) {
            throw new XsltStaticError("XTSE0340", "Predicate pattern cannot be parenthesized: " + match);
        }
        if (trimmed.contains("|") || trimmed.contains("union")) {
            List<String> branches = splitUnionPatterns(match);
            if (branches.size() > 1) {
                for (String b : branches) {
                    String bt = b.trim();
                    if (bt.startsWith(".[") || bt.matches("^\\.\\s*\\[.*")) {
                        throw new XsltStaticError("XTSE0340", "Predicate pattern cannot be combined with union operator: " + match);
                    }
                }
            }
        }
        if (!isXslt30) {
            if (trimmed.startsWith("(") && trimmed.endsWith(")")) {
                throw new XsltStaticError("XTSE0340", "Parenthesized expressions at top level are not allowed in XSLT 2.0 match patterns: " + match);
            }
            String outsidePreds = stripPredicates(trimmed);
            if (outsidePreds.contains("$")) {
                throw new XsltStaticError("XTSE0340", "Variable references outside predicates are not allowed in XSLT 2.0 patterns: " + match);
            }
            if (outsidePreds.matches(".*\\bid\\s*\\([^'\"]+\\).*")) {
                throw new XsltStaticError("XTSE0340", "Arguments to id() in XSLT 2.0 patterns must be string literals: " + match);
            }
        }
    }

    private static String stripPredicates(String s) {
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        boolean inSingleQuote = false;
        boolean inDoubleQuote = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' && !inDoubleQuote) inSingleQuote = !inSingleQuote;
            else if (c == '"' && !inSingleQuote) inDoubleQuote = !inDoubleQuote;
            else if (!inSingleQuote && !inDoubleQuote) {
                if (c == '[') { depth++; continue; }
                else if (c == ']') { depth--; continue; }
            }
            if (depth == 0) sb.append(c);
        }
        return sb.toString();
    }

        private void validateMatchPatternAst(XPathNode patternAst, Element elem) {
        FunctionCallExpr fnCall = null;
        if (patternAst instanceof FunctionCallExpr fn) {
            fnCall = fn;
        } else if (patternAst instanceof PathExpr path && path.initialExpr() instanceof FunctionCallExpr fn) {
            fnCall = fn;
        }
        if (fnCall != null) {
            String name = fnCall.localName();
            if (!Set.of("doc", "id", "element-with-id", "key", "root").contains(name)) {
                throw new XsltStaticError("XTSE0340", "Function " + name + "() is not permitted at the start of a pattern");
            }
            if ("key".equals(name) && fnCall.arguments().size() >= 2) {
                XPathNode arg2 = fnCall.arguments().get(1);
                if (!(arg2 instanceof LiteralExpr)) {
                    throw new XsltStaticError("XTSE0340", "Second argument of key() in match pattern must be a literal: " + patternAst);
                }
            }
        }
    }

    private void checkPatternFunctions(XPathNode node, Set<String> visibleFunctions) {
        if (node == null) return;
        if (node instanceof FunctionCallExpr fn) {
            String p = fn.prefix();
            if (p != null && !p.isEmpty()) {
                if (!Set.of("fn", "xs", "math", "map", "array").contains(p)) {
                    String local = fn.localName();
                    String qname = p + ":" + local;
                    boolean found = false;
                    for (String vf : visibleFunctions) {
                        String vLocal = vf.contains("}") ? vf.substring(vf.indexOf("}") + 1) : vf;
                        if (vLocal.contains("#")) {
                            vLocal = vLocal.substring(0, vLocal.indexOf("#"));
                        }
                        if (vLocal.equals(local) || vf.equals(qname) || vf.startsWith(qname + "#")) {
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        throw new XsltStaticError("XPST0017", "Unknown function in pattern predicate: " + qname);
                    }
                }
            }
            for (XPathNode arg : fn.arguments()) checkPatternFunctions(arg, visibleFunctions);
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode pred : step.predicates()) checkPatternFunctions(pred, visibleFunctions);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkPatternFunctions(filter.expr(), visibleFunctions);
            for (XPathNode pred : filter.predicates()) checkPatternFunctions(pred, visibleFunctions);
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) checkPatternFunctions(path.initialExpr(), visibleFunctions);
            for (StepExpr s : path.steps()) checkPatternFunctions(s, visibleFunctions);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkPatternFunctions(bin.left(), visibleFunctions);
            checkPatternFunctions(bin.right(), visibleFunctions);
            return;
        }
        if (node instanceof UnaryExpr un) {
            checkPatternFunctions(un.operand(), visibleFunctions);
            return;
        }
    }

    private void validatePatternVariables(List<TemplateRule> templates, List<KeyDefinition> keys, List<VariableInstruction> globalVariables, Set<String> visibleFunctions) {
        Set<String> declaredGlobals = new HashSet<>();
        if (globalVariables != null) {
            for (VariableInstruction vi : globalVariables) {
                declaredGlobals.add(vi.name());
                int colon = vi.name().indexOf(":");
                if (colon > 0) {
                    declaredGlobals.add(vi.name().substring(colon + 1));
                }
            }
        }
        if (templates != null) {
            for (TemplateRule tr : templates) {
                if (tr.patternAst() != null) {
                    checkPatternVariables(tr.patternAst(), declaredGlobals, Set.of());
                    if (visibleFunctions != null) {
                        checkPatternFunctions(tr.patternAst(), visibleFunctions);
                    }
                }
            }
        }
        if (keys != null) {
            for (KeyDefinition key : keys) {
                if (key.matchAst() != null) {
                    checkPatternVariables(key.matchAst(), declaredGlobals, Set.of());
                }
            }
        }
    }


    private void checkNoPrivateInInstructions(
            List<XsltInstruction> instructions,
            Map<String, String> nsMap,
            Set<String> localTemplates,
            Set<String> localFunctions,
            Set<String> localVariables,
            Set<String> localAttributeSets) {
        if (instructions == null) return;
        for (XsltInstruction inst : instructions) {
            if (inst instanceof CallTemplateInstruction ct) {
                int colon = ct.name() != null ? ct.name().indexOf(':') : -1;
                String uri = (colon > 0 && nsMap != null) ? nsMap.get(ct.name().substring(0, colon)) : null;
                String local = colon > 0 ? ct.name().substring(colon + 1) : ct.name();
                String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                boolean isLocalTpl = localTemplates.contains(ct.name()) || (eq != null && localTemplates.contains(eq)) || (uri == null && localTemplates.contains(local));
                if (!isLocalTpl) {
                    if ((eq != null && usedPackagePrivateTemplates.get().peek().contains(eq)) ||
                        usedPackagePrivateTemplates.get().peek().contains(ct.name()) ||
                        (uri == null && usedPackagePrivateTemplates.get().peek().contains(local))) {
                        throw new XsltStaticError("XTSE0650", "Cannot call private template of used package: " + ct.name());
                    }
                }
                if (ct.withParams() != null) {
                    for (WithParamInstruction wp : ct.withParams()) {
                        checkNoPrivateInXPath(wp.selectAst(), nsMap, localFunctions, localVariables);
                    }
                }
            } else if (inst instanceof ValueOfInstruction val) {
                checkNoPrivateInXPath(val.selectAst(), nsMap, localFunctions, localVariables);
            } else if (inst instanceof SequenceInstruction seq) {
                checkNoPrivateInXPath(seq.selectAst(), nsMap, localFunctions, localVariables);
            } else if (inst instanceof VariableInstruction var) {
                checkNoPrivateInXPath(var.selectAst(), nsMap, localFunctions, localVariables);
                checkNoPrivateInInstructions(var.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof IfInstruction ifi) {
                checkNoPrivateInXPath(ifi.testAst(), nsMap, localFunctions, localVariables);
                checkNoPrivateInInstructions(ifi.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof ChooseInstruction ch) {
                for (var wc : ch.whenClauses()) {
                    checkNoPrivateInXPath(wc.testAst(), nsMap, localFunctions, localVariables);
                    checkNoPrivateInInstructions(wc.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
                }
                checkNoPrivateInInstructions(ch.otherwise(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof ForEachInstruction fe) {
                checkNoPrivateInXPath(fe.selectAst(), nsMap, localFunctions, localVariables);
                checkNoPrivateInInstructions(fe.body(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof ElementInstruction el) {
                if (el.useAttributeSets() != null) {
                    for (String use : el.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && usedPackagePrivateAttributeSets.get().peek().contains(eq)) ||
                                usedPackagePrivateAttributeSets.get().peek().contains(use) ||
                                (uri == null && usedPackagePrivateAttributeSets.get().peek().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(el.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof LiteralResultElement lre) {
                if (lre.useAttributeSets() != null) {
                    for (String use : lre.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && usedPackagePrivateAttributeSets.get().peek().contains(eq)) ||
                                usedPackagePrivateAttributeSets.get().peek().contains(use) ||
                                (uri == null && usedPackagePrivateAttributeSets.get().peek().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(lre.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            } else if (inst instanceof CopyInstruction cp) {
                if (cp.useAttributeSets() != null) {
                    for (String use : cp.useAttributeSets()) {
                        int colon = use.indexOf(':');
                        String uri = (colon > 0 && nsMap != null) ? nsMap.get(use.substring(0, colon)) : null;
                        String local = colon > 0 ? use.substring(colon + 1) : use;
                        String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local : null;
                        boolean isLocalAs = localAttributeSets.contains(use) || (eq != null && localAttributeSets.contains(eq)) || (uri == null && localAttributeSets.contains(local));
                        if (!isLocalAs) {
                            if ((eq != null && usedPackagePrivateAttributeSets.get().peek().contains(eq)) ||
                                usedPackagePrivateAttributeSets.get().peek().contains(use) ||
                                (uri == null && usedPackagePrivateAttributeSets.get().peek().contains(local))) {
                                throw new XsltStaticError("XTSE0710", "Cannot use private attribute-set of used package: " + use);
                            }
                        }
                    }
                }
                checkNoPrivateInInstructions(cp.children(), nsMap, localTemplates, localFunctions, localVariables, localAttributeSets);
            }
        }
    }

    private void checkNoPrivateInXPath(
            XPathNode node,
            Map<String, String> nsMap,
            Set<String> localFunctions,
            Set<String> localVariables) {
        if (node == null) return;
        if (node instanceof FunctionCallExpr fn) {
            String uri = (fn.prefix() != null && !fn.prefix().isEmpty() && nsMap != null) ? nsMap.get(fn.prefix()) : null;
            int arity = fn.arguments().size();
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + fn.localName() + "#" + arity : null;
            boolean isLocalFn = (eq != null && localFunctions.contains(eq)) || (uri == null && localFunctions.contains(fn.localName() + "#" + arity));
            if (!isLocalFn) {
                if (eq != null && usedPackagePrivateFunctions.get().peek().contains(eq)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.prefix() + ":" + fn.localName() + "#" + arity);
                }
                if (uri == null && usedPackagePrivateFunctions.get().peek().contains(fn.localName() + "#" + arity)) {
                    throw new XsltStaticError("XPST0017", "Cannot call private function of used package: " + fn.localName() + "#" + arity);
                }
            }
            for (XPathNode arg : fn.arguments()) {
                checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables);
            }
            return;
        }
        if (node instanceof NamedFunctionRefExpr nfr) {
            String fName = nfr.functionName();
            int arity = nfr.arity();
            int colon = fName.indexOf(':');
            String uri = (colon > 0 && nsMap != null) ? nsMap.get(fName.substring(0, colon)) : null;
            String local = colon > 0 ? fName.substring(colon + 1) : fName;
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + local + "#" + arity : null;
            if (eq != null && usedPackagePrivateFunctions.get().peek().contains(eq)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + fName + "#" + arity);
            }
            if (uri == null && usedPackagePrivateFunctions.get().peek().contains(local + "#" + arity)) {
                throw new XsltStaticError("XPST0017", "Cannot reference private function of used package: " + local + "#" + arity);
            }
            return;
        }
        if (node instanceof VariableRefExpr vr) {
            String uri = vr.namespaceUri();
            if (uri == null && vr.prefix() != null && !vr.prefix().isEmpty() && nsMap != null) {
                uri = nsMap.get(vr.prefix());
            }
            String eq = (uri != null && !uri.isEmpty()) ? "Q{" + uri + "}" + vr.localName() : null;
            boolean isLocalVar = (eq != null && localVariables.contains(eq)) || (uri == null && localVariables.contains(vr.localName()));
            if (!isLocalVar) {
                if (eq != null && usedPackagePrivateVariables.get().peek().contains(eq)) {
                    throw new XsltStaticError("XPST0008", "Cannot reference private variable of used package: " + vr.localName());
                }
                if (uri == null && usedPackagePrivateVariables.get().peek().contains(vr.localName())) {
                    throw new XsltStaticError("XPST0008", "Cannot reference private variable of used package: " + vr.localName());
                }
            }
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkNoPrivateInXPath(bin.left(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(bin.right(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof UnaryExpr un) {
            checkNoPrivateInXPath(un.operand(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof IfExpr ife) {
            checkNoPrivateInXPath(ife.condition(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(ife.thenExpr(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(ife.elseExpr(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof FilterExpr fe) {
            checkNoPrivateInXPath(fe.expr(), nsMap, localFunctions, localVariables);
            for (XPathNode p : fe.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof PathExpr pe) {
            if (pe.initialExpr() != null) checkNoPrivateInXPath(pe.initialExpr(), nsMap, localFunctions, localVariables);
            for (StepExpr s : pe.steps()) {
                for (XPathNode p : s.predicates()) checkNoPrivateInXPath(p, nsMap, localFunctions, localVariables);
            }
            return;
        }
        if (node instanceof ForExpr fe) {
            for (ForExpr.ForBinding b : fe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(fe.returnExpr(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof LetExpr le) {
            for (LetExpr.LetBinding b : le.bindings()) checkNoPrivateInXPath(b.assignExpr(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(le.returnExpr(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof QuantifiedExpr qe) {
            for (QuantifiedExpr.QuantBinding b : qe.bindings()) checkNoPrivateInXPath(b.inExpr(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(qe.satisfiesExpr(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof SequenceConstructorExpr sce) {
            for (XPathNode item : sce.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof ArrayConstructorExpr ace) {
            for (XPathNode item : ace.items()) checkNoPrivateInXPath(item, nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof MapConstructorExpr mce) {
            for (var entry : mce.entries()) {
                checkNoPrivateInXPath(entry.key(), nsMap, localFunctions, localVariables);
                checkNoPrivateInXPath(entry.value(), nsMap, localFunctions, localVariables);
            }
            return;
        }
        if (node instanceof SimpleMapExpr sme) {
            checkNoPrivateInXPath(sme.left(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(sme.right(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof ArrowExpr ae) {
            checkNoPrivateInXPath(ae.target(), nsMap, localFunctions, localVariables);
            checkNoPrivateInXPath(ae.functionCall(), nsMap, localFunctions, localVariables);
            return;
        }
        if (node instanceof DynamicFunctionCallExpr dfc) {
            checkNoPrivateInXPath(dfc.functionExpr(), nsMap, localFunctions, localVariables);
            for (XPathNode arg : dfc.arguments()) checkNoPrivateInXPath(arg, nsMap, localFunctions, localVariables);
            return;
        }
    }

    private void checkPatternVariables(XPathNode node, Set<String> declaredGlobals, Set<String> localScope) {
        if (node == null) return;
        if (node instanceof VariableRefExpr varRef) {
            String name = varRef.name();
            String local = varRef.localName();
            if (!localScope.contains(name) && !localScope.contains(local) &&
                !declaredGlobals.contains(name) && !declaredGlobals.contains(local)) {
                throw new XsltStaticError("XPST0008", "Variable $" + name + " used in pattern is not declared as a global variable");
            }
            return;
        }
        if (node instanceof ForExpr forExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (ForExpr.ForBinding b : forExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(forExpr.returnExpr(), declaredGlobals, currentScope);
            return;
        }
        if (node instanceof LetExpr letExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (LetExpr.LetBinding b : letExpr.bindings()) {
                checkPatternVariables(b.assignExpr(), declaredGlobals, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(letExpr.returnExpr(), declaredGlobals, currentScope);
            return;
        }
        if (node instanceof QuantifiedExpr quantExpr) {
            Set<String> currentScope = new HashSet<>(localScope);
            for (QuantifiedExpr.QuantBinding b : quantExpr.bindings()) {
                checkPatternVariables(b.inExpr(), declaredGlobals, currentScope);
                currentScope.add(b.varName());
                int c = b.varName().indexOf(":");
                if (c > 0) currentScope.add(b.varName().substring(c + 1));
            }
            checkPatternVariables(quantExpr.satisfiesExpr(), declaredGlobals, currentScope);
            return;
        }
        if (node instanceof BinaryExpr bin) {
            checkPatternVariables(bin.left(), declaredGlobals, localScope);
            checkPatternVariables(bin.right(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof UnaryExpr unary) {
            checkPatternVariables(unary.operand(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof FilterExpr filter) {
            checkPatternVariables(filter.expr(), declaredGlobals, localScope);
            for (XPathNode p : filter.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof StepExpr step) {
            for (XPathNode p : step.predicates()) {
                checkPatternVariables(p, declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof PathExpr path) {
            if (path.initialExpr() != null) {
                checkPatternVariables(path.initialExpr(), declaredGlobals, localScope);
            }
            for (StepExpr s : path.steps()) {
                checkPatternVariables(s, declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof FunctionCallExpr fn) {
            String fname = fn.localName();
            if ("current-merge-group".equals(fname)) {
                throw new XsltStaticError("XTSE3470", "current-merge-group() cannot be used within a pattern");
            }
            if ("current-merge-key".equals(fname)) {
                throw new XsltStaticError("XTSE3500", "current-merge-key() cannot be used within a pattern");
            }
            if ("current-group".equals(fname)) {
                throw new XsltStaticError("XTSE1060", "current-group() cannot be used within a pattern");
            }
            if ("current-grouping-key".equals(fname)) {
                throw new XsltStaticError("XTSE1070", "current-grouping-key() cannot be used within a pattern");
            }
            for (XPathNode arg : fn.arguments()) {
                checkPatternVariables(arg, declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof IfExpr ifExpr) {
            checkPatternVariables(ifExpr.condition(), declaredGlobals, localScope);
            checkPatternVariables(ifExpr.thenExpr(), declaredGlobals, localScope);
            checkPatternVariables(ifExpr.elseExpr(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof SequenceConstructorExpr seq) {
            for (XPathNode itm : seq.items()) {
                checkPatternVariables(itm, declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof CastExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof CastableExpr c) {
            checkPatternVariables(c.expr(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof TreatExpr t) {
            checkPatternVariables(t.expr(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof InstanceOfExpr inst) {
            checkPatternVariables(inst.expr(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof ArrowExpr arrow) {
            checkPatternVariables(arrow.target(), declaredGlobals, localScope);
            checkPatternVariables(arrow.functionCall(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof SimpleMapExpr sm) {
            checkPatternVariables(sm.left(), declaredGlobals, localScope);
            checkPatternVariables(sm.right(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof LookupExpr lk) {
            checkPatternVariables(lk.target(), declaredGlobals, localScope);
            checkPatternVariables(lk.keySpecifier(), declaredGlobals, localScope);
            return;
        }
        if (node instanceof MapConstructorExpr map) {
            for (MapEntry entry : map.entries()) {
                checkPatternVariables(entry.key(), declaredGlobals, localScope);
                checkPatternVariables(entry.value(), declaredGlobals, localScope);
            }
            return;
        }
        if (node instanceof ArrayConstructorExpr arr) {
            for (XPathNode item : arr.items()) {
                checkPatternVariables(item, declaredGlobals, localScope);
            }
            return;
        }
    }

    private void validateAndApplyExpose(
            Element rootElem,
            List<ExposeDeclaration> exposes,
            List<TemplateRule> templates,
            List<FunctionDefinition> functions,
            List<VariableInstruction> variables,
            List<AttributeSetDefinition> attributeSets,
            List<ModeDeclaration> modes,
            boolean isPackage,
            Set<String> declaredParamNames,
            Set<String> acceptedTemplates,
            Set<String> acceptedFunctions,
            Set<String> acceptedVariables,
            Set<String> acceptedAttributeSets,
            Set<String> acceptedModeNames
    ) {
        // 1. First apply and validate visibility on all declared components.
        // This ensures XTSE3010 and XTSE3025 errors take precedence over unreferenced expose tokens.
        for (int i = 0; i < templates.size(); i++) {
            TemplateRule rule = templates.get(i);
            if (rule.name() == null || rule.matchPattern() != null || acceptedTemplates.contains(rule.name())) {
                continue;
            }
            if (!usedPackagePrivateTemplates.get().isEmpty()) {
                Set<String> privTmpls = usedPackagePrivateTemplates.get().peek();
                if (privTmpls.contains(rule.name()) || privTmpls.contains(extractLocalName(rule.name()))) {
                    continue;
                }
            }
            if (isMaskedTemplate(rule, templates)) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("template", rule.name(), 0, rule.visibility(), exposes, rootElem, isPackage);
            if (!effVis.equals(rule.visibility())) {
                templates.set(i, new TemplateRule(
                        rule.matchPattern(), rule.patternAst(), rule.priority(), rule.mode(),
                        rule.name(), rule.body(), rule.importPrecedence(), rule.minImportPrecedence(), rule.declarationId(), rule.asType(),
                        rule.xpathDefaultNamespace(), effVis, rule.contextItemAbsent(), rule.contextItemUse(), rule.contextItemAs(), rule.defaultCollation(), rule.baseUri()
                ));
            }
        }

        for (int i = 0; i < functions.size(); i++) {
            FunctionDefinition func = functions.get(i);
            String fUri = func.namespaceUri() != null ? func.namespaceUri() : "";
            String fLocal = extractLocalName(func.name());
            String fKey = (!fUri.isEmpty() ? "Q{" + fUri + "}" : "") + fLocal + "#" + func.arity();
            if (acceptedFunctions.contains(fKey) || acceptedFunctions.contains(func.name() + "#" + func.arity())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("function", func.name(), func.arity(), func.declaredVisibility(), exposes, rootElem, isPackage);
            if (!effVis.equals(func.visibility())) {
                functions.set(i, new FunctionDefinition(
                        func.name(), func.namespaceUri(), func.asType(), effVis, func.params(), func.body(), func.asSequenceType(), func.declaredVisibility(), func.cached(), func.newEachTime()
                ));
            }
        }

        for (int i = 0; i < variables.size(); i++) {
            VariableInstruction v = variables.get(i);
            if (declaredParamNames.contains(v.name()) || acceptedVariables.contains(v.name())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("variable", v.name(), 0, v.visibility(), exposes, rootElem, isPackage);
            if (!effVis.equals(v.visibility())) {
                variables.set(i, new VariableInstruction(
                        v.name(), v.select(), v.selectAst(), v.body(), v.asType(), effVis, v.asTypeStr(), v.contextItemAbsent(), v.baseUri(), v.backwardsCompatible()
                ));
            }
        }

        for (int i = 0; i < attributeSets.size(); i++) {
            AttributeSetDefinition as = attributeSets.get(i);
            if (acceptedAttributeSets.contains(as.name())) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("attribute-set", as.name(), 0, as.visibility(), exposes, rootElem, isPackage);
            if (!effVis.equals(as.visibility())) {
                attributeSets.set(i, new AttributeSetDefinition(
                        as.name(), as.useAttributeSets(), as.attributes(), as.importPrecedence(), effVis
                ));
            }
        }

        for (int i = 0; i < modes.size(); i++) {
            ModeDeclaration m = modes.get(i);
            if (acceptedModeNames.contains(m.name())) {
                continue;
            }
            String norm = (m.name() == null || m.name().isEmpty() || "#unnamed".equals(m.name())) ? "#default" : m.name();
            if ("#default".equals(norm)) {
                continue;
            }
            String effVis = resolveEffectiveVisibility("mode", m.name(), 0, m.visibility(), exposes, rootElem, isPackage);
            if (!effVis.equals(m.visibility())) {
                modes.set(i, new ModeDeclaration(
                        m.name(), m.onNoMatch(), m.onMultipleMatch(), m.warningOnNoMatch(),
                        m.warningOnMultipleMatch(), m.streamable(), effVis
                ));
            }
        }

        // 2. Validate that every explicit token in xsl:expose declarations matches a declared component in the package
        for (ExposeDeclaration exp : exposes) {
            String comp = exp.component();
            for (String tok : exp.names()) {
                if (tok.contains("*")) {
                    continue;
                }
                if ("function".equals(comp) && !tok.contains("#")) {
                    throw new XsltStaticError("XTSE3020", "Function name in xsl:expose must specify arity: " + tok);
                }
                boolean found = false;
                if ("template".equals(comp) || "*".equals(comp)) {
                    String resolvedName = resolveComponentName(rootElem, tok);
                    for (TemplateRule t : templates) {
                        if (t.name() != null && t.matchPattern() == null && !acceptedTemplates.contains(t.name())) {
                            boolean isPrivateUsed = !usedPackagePrivateTemplates.get().isEmpty() &&
                                    (usedPackagePrivateTemplates.get().peek().contains(t.name()) || usedPackagePrivateTemplates.get().peek().contains(extractLocalName(t.name())));
                            if (!isPrivateUsed && !isMaskedTemplate(t, templates)) {
                                if (componentNameMatches(t.name(), resolvedName, tok)) {
                                    found = true;
                                    break;
                                }
                            }
                        }
                    }
                }
                if (!found && ("function".equals(comp) || "*".equals(comp))) {
                    int hash = tok.indexOf('#');
                    if (hash > 0) {
                        String fName = tok.substring(0, hash);
                        int arity = Integer.parseInt(tok.substring(hash + 1));
                        String resolvedFName = resolveComponentName(rootElem, fName);
                        for (FunctionDefinition f : functions) {
                            String ffUri = f.namespaceUri() != null ? f.namespaceUri() : "";
                        String ffLocal = f.name().contains(":") ? f.name().substring(f.name().indexOf(':') + 1) : f.name();
                        String ffKey = (!ffUri.isEmpty() ? "Q{" + ffUri + "}" : "") + ffLocal + "#" + f.arity();
                        if (f.arity() == arity && !acceptedFunctions.contains(ffKey) && !acceptedFunctions.contains(f.name() + "#" + f.arity()) && componentNameMatches(f.name(), resolvedFName, fName)) {
                                found = true;
                                break;
                            }
                        }
                    }
                }
                if (!found && ("variable".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootElem, tok);
                    for (VariableInstruction v : variables) {
                        if (!declaredParamNames.contains(v.name()) && !acceptedVariables.contains(v.name()) && componentNameMatches(v.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found && ("attribute-set".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootElem, tok);
                    for (AttributeSetDefinition a : attributeSets) {
                        if (!acceptedAttributeSets.contains(a.name()) && componentNameMatches(a.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found && ("mode".equals(comp) || "*".equals(comp))) {
                    String resolvedName = resolveComponentName(rootElem, tok);
                    for (ModeDeclaration m : modes) {
                        if (!acceptedModeNames.contains(m.name()) && componentNameMatches(m.name(), resolvedName, tok)) {
                            found = true;
                            break;
                        }
                    }
                }
                if (!found) {
                    throw new XsltStaticError("XTSE3020", "No declaration of " + comp + " named '" + tok + "' found in package for xsl:expose");
                }
            }
        }
    }

    private static boolean isExplicitToken(String tok) {
        return !tok.contains("*");
    }

    private String resolveEffectiveVisibility(
            String compKind,
            String compName,
            int arity,
            String declaredVis,
            List<ExposeDeclaration> exposes,
            Element rootElem,
            boolean isPackage
    ) {
        double bestExplicitPriority = Double.NEGATIVE_INFINITY;
        String explicitExposeVis = null;
        ExposeDeclaration explicitExp = null;
        String explicitTok = null;

        double bestWildcardPriority = Double.NEGATIVE_INFINITY;
        String wildcardExposeVis = null;
        ExposeDeclaration wildcardExp = null;
        String wildcardTok = null;

        for (ExposeDeclaration exp : exposes) {
            if (!exp.component().equals("*") && !exp.component().equals(compKind)) {
                continue;
            }
            for (String tok : exp.names()) {
                if (matchesToken(compKind, compName, arity, tok, rootElem)) {
                    if (isExplicitToken(tok)) {
                        double prio = 0.0 + (exp.component().equals("*") ? 0.0 : 0.05);
                        if (prio >= bestExplicitPriority) {
                            bestExplicitPriority = prio;
                            explicitExposeVis = exp.visibility();
                            explicitExp = exp;
                            explicitTok = tok;
                        }
                    } else {
                        double prio = getTokenPriority(tok) + (exp.component().equals("*") ? 0.0 : 0.05);
                        if (prio >= bestWildcardPriority) {
                            bestWildcardPriority = prio;
                            wildcardExposeVis = exp.visibility();
                            wildcardExp = exp;
                            wildcardTok = tok;
                        }
                    }
                    break;
                }
            }
        }

        // Rule 2: Explicit match in xsl:expose
        if (explicitExposeVis != null) {
            // Check XTSE3025:
            if ("abstract".equals(explicitExposeVis)) {
                if ("mode".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:mode cannot be exposed as abstract: " + compName);
                }
                if ("attribute-set".equals(compKind)) {
                    throw new XsltStaticError("XTSE3025", "xsl:attribute-set cannot be exposed as abstract: " + compName);
                }
                if (declaredVis == null || !"abstract".equals(declaredVis)) {
                    throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract when it was not declared abstract: " + compName);
                }
            }

            // Check XTSE3010: explicit exposed visibility vs declared visibility
            if (declaredVis != null) {
                if ("abstract".equals(declaredVis) && !"abstract".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot change visibility of abstract " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
                if ("public".equals(declaredVis) && "abstract".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot change visibility of public " + compKind + " '" + compName + "' to abstract");
                }
                if ("private".equals(declaredVis) && !"private".equals(explicitExposeVis) && !"hidden".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot increase visibility of private " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
                if ("final".equals(declaredVis) && !"final".equals(explicitExposeVis) && !"hidden".equals(explicitExposeVis) && !"private".equals(explicitExposeVis)) {
                    throw new XsltStaticError("XTSE3010", "Cannot increase visibility of final " + compKind + " '" + compName + "' to " + explicitExposeVis);
                }
            }
            return explicitExposeVis;
        }

        // Rule 3: Component's Declared Visibility Attribute
        if (declaredVis != null) {
            return declaredVis;
        }

        // Rules 4 & 5: Wildcard match in xsl:expose
        if (wildcardExposeVis != null) {
            if ("abstract".equals(wildcardExposeVis)) {
                throw new XsltStaticError("XTSE3025", "Cannot expose component as abstract using wildcard match: " + compName);
            }
            return wildcardExposeVis;
        }

        // Rule 6: Default fallback
        return isPackage ? "private" : "public";
    }
    private boolean matchesToken(String compKind, String compName, int arity, String tok, Element rootElem) {
        if ("*".equals(tok)) {
            return true;
        }
        if (tok.endsWith(":*")) {
            String prefix = tok.substring(0, tok.length() - 2);
            String uri = rootElem.lookupNamespaceURI(prefix);
            if (uri != null) {
                String prefixEQ = "Q{" + uri + "}";
                if (compName.startsWith(prefixEQ) || compName.startsWith(prefix + ":")) {
                    return true;
                }
            }
            return false;
        }
        if (tok.startsWith("*:")) {
            String local = tok.substring(2);
            String compLocal = extractLocalName(compName);
            return local.equals(compLocal);
        }
        if (tok.startsWith("Q{") && tok.endsWith("}*")) {
            String uri = tok.substring(2, tok.length() - 2);
            if (uri.isEmpty()) {
                return !compName.startsWith("Q{") && !compName.contains(":");
            }
            String prefixEQ = "Q{" + uri + "}";
            return compName.startsWith(prefixEQ);
        }
        if ("function".equals(compKind)) {
            int hash = tok.indexOf('#');
            if (hash > 0) {
                int expectedArity = Integer.parseInt(tok.substring(hash + 1));
                if (expectedArity != arity) {
                    return false;
                }
                String namePart = tok.substring(0, hash);
                String resolved = resolveComponentName(rootElem, namePart);
                return componentNameMatches(compName, resolved, namePart);
            }
            String resolved = resolveComponentName(rootElem, tok);
            return componentNameMatches(compName, resolved, tok);
        }
        String resolved = resolveComponentName(rootElem, tok);
        return componentNameMatches(compName, resolved, tok);
    }

    private boolean componentNameMatches(String compName, String resolvedName, String originalTok) {
        if (compName.equals(resolvedName) || compName.equals(originalTok)) {
            return true;
        }
        if (compName.startsWith("Q{") && resolvedName.startsWith("Q{")) {
            return compName.equals(resolvedName);
        }
        String compLocal = extractLocalName(compName);
        String tokLocal = extractLocalName(originalTok);
        return compLocal.equals(tokLocal);
    }

    private static String extractLocalName(String name) {
        if (name == null) return "";
        int rbrace = name.indexOf('}');
        if (rbrace >= 0) {
            return name.substring(rbrace + 1);
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            return name.substring(colon + 1);
        }
        return name;
    }

    private String resolveComponentName(Element rootElem, String name) {
        if (name.startsWith("Q{")) {
            return name;
        }
        int colon = name.indexOf(':');
        if (colon > 0) {
            String prefix = name.substring(0, colon);
            String local = name.substring(colon + 1);
            String uri = rootElem.lookupNamespaceURI(prefix);
            if (uri != null) {
                return "Q{" + uri + "}" + local;
            }
        }
        return name;
    }


    private AccumulatorDefinition parseAccumulator(Element elem, int importPrecedence) {
        NamedNodeMap aAttrs = elem.getAttributes();
        for (int a = 0; a < aAttrs.getLength(); a++) {
            Node attr = aAttrs.item(a);
            String aname = attr.getNodeName();
            if (!aname.startsWith("xmlns") && !aname.startsWith("xml:")) {
                if (aname.contains(":")) {
                    String prefix = aname.substring(0, aname.indexOf(':'));
                    String uri = elem.lookupNamespaceURI(prefix);
                    if (uri != null && !XSLT_NS.equals(uri)) {
                        continue;
                    }
                }
                if (!Set.of("name", "initial-value", "as", "streamable").contains(aname) && !aname.startsWith("_")) {
                    if (!isForwardsCompatible()) {
                        throw new XsltStaticError("XTSE0090", "Attribute '" + aname + "' not allowed on <xsl:accumulator>");
                    }
                }
            }
        }
        if (!elem.hasAttribute("name")) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator requires a name attribute");
        }
        String aName = elem.getAttribute("name").trim();
        if (!isValidQName(aName)) {
            throw new XsltStaticError("XTSE0020", "Invalid QName for xsl:accumulator name: " + aName);
        }
        if (!elem.hasAttribute("initial-value")) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator requires an initial-value attribute");
        }
        String initialValue = elem.getAttribute("initial-value").trim();

        boolean streamable = false;
        if (elem.hasAttribute("streamable")) {
            String str = elem.getAttribute("streamable").trim();
            if (!Set.of("yes", "no", "true", "false", "1", "0").contains(str)) {
                throw new XsltStaticError("XTSE0020", "Invalid boolean value for streamable on xsl:accumulator: " + str);
            }
            streamable = "yes".equals(str) || "true".equals(str) || "1".equals(str);
        }

        String qnameKey;
        if (aName.startsWith("Q{")) {
            qnameKey = aName;
        } else if (aName.contains(":")) {
            String prefix = aName.substring(0, aName.indexOf(":"));
            String local = aName.substring(aName.indexOf(":") + 1);
            String uri = elem.lookupNamespaceURI(prefix);
            if (uri == null) {
                throw new XsltStaticError("XTSE0280", "Undeclared prefix in xsl:accumulator name: " + prefix);
            }
            qnameKey = "Q{" + uri + "}" + local;
        } else {
            qnameKey = aName;
        }

        String asType = elem.hasAttribute("as") ? elem.getAttribute("as").trim() : null;
        SequenceType asSeqType = asType != null ? parseSequenceType(asType, elem) : null;
        XPathNode initAst = parseXPathWithContext(initialValue, elem);

        List<AccumulatorRule> rules = new ArrayList<>();
        NodeList rChildren = elem.getChildNodes();
        for (int rc = 0; rc < rChildren.getLength(); rc++) {
            Node rChild = rChildren.item(rc);
            if (rChild.getNodeType() != Node.ELEMENT_NODE) continue;
            Element rElem = (Element) rChild;
            if (XSLT_NS.equals(rElem.getNamespaceURI()) && "accumulator-rule".equals(rElem.getLocalName())) {
                NamedNodeMap ruleAttrs = rElem.getAttributes();
                for (int ra = 0; ra < ruleAttrs.getLength(); ra++) {
                    Node raAttr = ruleAttrs.item(ra);
                    String raName = raAttr.getNodeName();
                    if (!raName.startsWith("xmlns") && !raName.startsWith("xml:")) {
                        if (raName.contains(":")) {
                            String prefix = raName.substring(0, raName.indexOf(':'));
                            String uri = rElem.lookupNamespaceURI(prefix);
                            if (uri != null && !XSLT_NS.equals(uri)) {
                                continue;
                            }
                        }
                        if (!Set.of("match", "phase", "select").contains(raName) && !raName.startsWith("_")
                                && !STANDARD_ATTRIBUTES.contains(raName)) {
                            if (!isForwardsCompatible(rElem)) {
                                throw new XsltStaticError("XTSE0090", "Attribute '" + raName + "' not allowed on <xsl:accumulator-rule>");
                            }
                        }
                    }
                }
                if (!rElem.hasAttribute("match")) {
                    throw new XsltStaticError("XTSE0010", "xsl:accumulator-rule requires a match attribute");
                }
                String match = rElem.getAttribute("match").trim();
                if (match.contains("$value")) {
                    throw new XsltStaticError("XPST0008", "Variable $value cannot be referenced in accumulator-rule match pattern");
                }
                String phase = "start-tag";
                if (rElem.hasAttribute("phase")) {
                    String p = rElem.getAttribute("phase").trim();
                    if ("start".equals(p) || "start-tag".equals(p)) {
                        phase = "start-tag";
                    } else if ("end".equals(p) || "end-tag".equals(p)) {
                        phase = "end-tag";
                    } else {
                        throw new XsltStaticError("XTSE0020", "Invalid phase on xsl:accumulator-rule: " + p);
                    }
                }

                XPathNode matchAst = XPathParser.parse(match, currentXpathDefaultNamespace(), getInScopeNamespaces(rElem));

                String select = rElem.hasAttribute("select") ? rElem.getAttribute("select").trim() : null;
                XPathNode selectAst = select != null ? parseXPath(select) : null;
                List<XsltInstruction> body = null;

                boolean hasChildren = false;
                NodeList bodyChildren = rElem.getChildNodes();
                for (int bc = 0; bc < bodyChildren.getLength(); bc++) {
                    if (bodyChildren.item(bc).getNodeType() == Node.ELEMENT_NODE) {
                        hasChildren = true;
                        break;
                    }
                }
                if (select != null && hasChildren) {
                    throw new XsltStaticError("XTSE0010", "xsl:accumulator-rule cannot have both a select attribute and child instructions");
                }
                if (select == null && hasChildren) {
                    body = parseInstructionList(rElem);
                }

                double priority = PriorityCalculator.calculateDefaultPriority(matchAst);
                rules.add(new AccumulatorRule(match, matchAst, phase, select, selectAst, body, priority));
            } else {
                throw new XsltStaticError("XTSE0010", "Unexpected child element in xsl:accumulator: " + rElem.getLocalName());
            }
        }

        if (rules.isEmpty()) {
            throw new XsltStaticError("XTSE0010", "xsl:accumulator must have at least one xsl:accumulator-rule");
        }

        return new AccumulatorDefinition(aName, qnameKey, asType, asSeqType, initialValue, initAst, streamable, rules, importPrecedence);
    }


    private DecimalFormatDefinition parseDecimalFormat(Element elem, int precedence) {
        String name = elem.hasAttribute("name") ? elem.getAttribute("name").trim() : null;
        if (name != null) {
            if (name.isEmpty()) {
                throw new XsltStaticError("XTSE0020", "name attribute on xsl:decimal-format cannot be empty");
            }
            name = resolveQName(elem, name);
        }

        String decSep = getSingleCharAttr(elem, "decimal-separator");
        String grpSep = getSingleCharAttr(elem, "grouping-separator");
        String inf = elem.hasAttribute("infinity") ? elem.getAttribute("infinity") : null;
        String minus = getSingleCharAttr(elem, "minus-sign");
        String nan = elem.hasAttribute("NaN") ? elem.getAttribute("NaN") : null;
        String pct = getSingleCharAttr(elem, "percent");
        String perMille = getSingleCharAttr(elem, "per-mille");
        String zeroDigit = getSingleCharAttr(elem, "zero-digit");
        String digit = getSingleCharAttr(elem, "digit");
        String patSep = getSingleCharAttr(elem, "pattern-separator");
        String expSep = elem.hasAttribute("exponent-separator") ? elem.getAttribute("exponent-separator") : null;

        if (zeroDigit != null) {
            int cp = zeroDigit.codePointAt(0);
            if (Character.isDigit(cp)) {
                if (Character.getNumericValue(cp) != 0) {
                    throw new XsltStaticError("XTSE1295", "zero-digit attribute must have digit value 0");
                }
            } else {
                throw new XsltStaticError("XTSE1295", "zero-digit attribute must be a Unicode digit");
            }
        }

        // Check character conflicts (XTSE1300)
        String dS = decSep != null ? decSep : ".";
        String gS = grpSep != null ? grpSep : ",";
        String pctS = pct != null ? pct : "%";
        String pmS = perMille != null ? perMille : "‰";
        String zdS = zeroDigit != null ? zeroDigit : "0";
        String digS = digit != null ? digit : "#";
        String pS = patSep != null ? patSep : ";";
        String expS = expSep != null ? expSep : "e";

        String[] chars = {dS, gS, pctS, pmS, zdS, digS, pS, expS};
        for (int i = 0; i < chars.length; i++) {
            for (int j = i + 1; j < chars.length; j++) {
                if (chars[i].equals(chars[j])) {
                    throw new XsltStaticError("XTSE1300", "Conflicting decimal-format characters: '" + chars[i] + "'");
                }
            }
        }

        return new DecimalFormatDefinition(
                name, decSep, grpSep, inf, minus, nan, pct, perMille, zeroDigit, digit, patSep, expSep, precedence
        );
    }

    private String getSingleCharAttr(Element elem, String attrName) {
        if (!elem.hasAttribute(attrName)) return null;
        String val = elem.getAttribute(attrName);
        if (val.length() != 1) {
            throw new XsltStaticError("XTSE0020", "Attribute '" + attrName + "' on xsl:decimal-format must be a single character");
        }
        return val;
    }

    private static boolean hasConflict(String a, String b, String defaultValue) {
        String valA = a != null ? a : defaultValue;
        String valB = b != null ? b : defaultValue;
        return !valA.equals(valB);
    }

    private void validateDecimalFormats(List<DecimalFormatDefinition> dfs) {
        if (dfs == null || dfs.isEmpty()) return;
        Map<String, List<DecimalFormatDefinition>> byName = new HashMap<>();
        for (DecimalFormatDefinition df : dfs) {
            String key = df.name() != null ? df.name() : "#default";
            byName.computeIfAbsent(key, k -> new ArrayList<>()).add(df);
        }

        for (List<DecimalFormatDefinition> group : byName.values()) {
            if (group.size() <= 1) continue;
            int maxPrec = group.stream().mapToInt(DecimalFormatDefinition::importPrecedence).max().orElse(0);
            List<DecimalFormatDefinition> atMax = group.stream().filter(df -> df.importPrecedence() == maxPrec).toList();
            if (atMax.size() > 1) {
                // Check if any attribute differs
                DecimalFormatDefinition first = atMax.get(0);
                for (int i = 0; i < atMax.size(); i++) {
                    for (int j = i + 1; j < atMax.size(); j++) {
                        DecimalFormatDefinition a = atMax.get(i);
                        DecimalFormatDefinition b = atMax.get(j);
                        if (hasConflict(a.decimalSeparator(), b.decimalSeparator(), ".") ||
                            hasConflict(a.groupingSeparator(), b.groupingSeparator(), ",") ||
                            hasConflict(a.infinity(), b.infinity(), "Infinity") ||
                            hasConflict(a.minusSign(), b.minusSign(), "-") ||
                            hasConflict(a.nan(), b.nan(), "NaN") ||
                            hasConflict(a.percent(), b.percent(), "%") ||
                            hasConflict(a.perMille(), b.perMille(), "‰") ||
                            hasConflict(a.zeroDigit(), b.zeroDigit(), "0") ||
                            hasConflict(a.digit(), b.digit(), "#") ||
                            hasConflict(a.patternSeparator(), b.patternSeparator(), ";") ||
                            hasConflict(a.exponentSeparator(), b.exponentSeparator(), "e")) {
                            throw new XsltStaticError("XTSE1290", "Duplicate xsl:decimal-format declaration with conflicting attributes at same precedence: " + a.name());
                        }
                    }
                }
            }
        }
    }

    private static List<Element> collectElementsPreOrder(Element root) {
        List<Element> list = new ArrayList<>();
        collectElements(root, list);
        return list;
    }

    private static void collectElements(Element elem, List<Element> list) {
        list.add(elem);
        NodeList children = elem.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element child) {
                collectElements(child, list);
            }
        }
    }

    private static void attachSourceLocations(Document doc, byte[] bytes, String charContent, String systemId) {
        if (doc == null || doc.getDocumentElement() == null) return;
        try {
            javax.xml.stream.XMLInputFactory xif = javax.xml.stream.XMLInputFactory.newInstance();
            javax.xml.stream.XMLStreamReader reader;
            if (charContent != null) {
                reader = xif.createXMLStreamReader(new StringReader(charContent));
            } else if (bytes != null) {
                reader = xif.createXMLStreamReader(new ByteArrayInputStream(bytes));
            } else {
                return;
            }

            List<Element> elements = collectElementsPreOrder(doc.getDocumentElement());
            int idx = 0;
            int count = elements.size();

            while (reader.hasNext() && idx < count) {
                int event = reader.next();
                if (event == javax.xml.stream.XMLStreamConstants.START_ELEMENT) {
                    javax.xml.stream.Location loc = reader.getLocation();
                    Element elem = elements.get(idx++);
                    if (loc != null) {
                        elem.setUserData(SourceLocation.USER_DATA_KEY,
                                SourceLocation.of(systemId, loc.getLineNumber(), loc.getColumnNumber()), null);
                    }
                }
            }
        } catch (Exception ignored) {
            // Ignore any StAX issues during location tagging
        }
    }

    private static Document parseDocumentWithLocation(InputSource source, String systemId) throws Exception {
        byte[] bytes = null;
        String charContent = null;
        if (source.getCharacterStream() != null) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            java.io.Reader r = source.getCharacterStream();
            while ((n = r.read(buf)) != -1) {
                sb.append(buf, 0, n);
            }
            charContent = sb.toString();
        } else if (source.getByteStream() != null) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            InputStream is = source.getByteStream();
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            bytes = baos.toByteArray();
        }

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        InputSource is;
        if (charContent != null) {
            is = new InputSource(new StringReader(charContent));
        } else if (bytes != null) {
            is = new InputSource(new ByteArrayInputStream(bytes));
        } else {
            is = source;
        }
        if (systemId != null) is.setSystemId(systemId);
        Document doc = builder.parse(is);

        attachSourceLocations(doc, bytes, charContent, systemId);
        return doc;
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import com.ctc.wstx.api.WstxInputProperties;
import com.ctc.wstx.stax.WstxInputFactory;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.nodestore.FlatNodeStoreBuilder;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import org.codehaus.stax2.XMLInputFactory2;

import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.StringReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Implements XPath 3.1 {@code fn:parse-xml-fragment($arg as xs:string?) as document-node()?}.
 */
public final class ParseXmlFragmentFunction {

    private static final XMLInputFactory2 DEFAULT_FRAGMENT_FACTORY = createFragmentFactory(XmlSecurityPolicy.DEFAULT);
    private static final XMLInputFactory2 STRICT_FRAGMENT_FACTORY = createFragmentFactory(XmlSecurityPolicy.STRICT_SECURE);
    private static final Pattern TEXT_DECL_BODY = Pattern.compile(
            "^(?:[ \\t\\r\\n]+version[ \\t\\r\\n]*=[ \\t\\r\\n]*(?:\"1\\.[0-9]+\"|'1\\.[0-9]+'))?"
            + "[ \\t\\r\\n]+encoding[ \\t\\r\\n]*=[ \\t\\r\\n]*(?:\"[A-Za-z][A-Za-z0-9._-]*\"|'[A-Za-z][A-Za-z0-9._-]*')[ \\t\\r\\n]*$"
    );

    private ParseXmlFragmentFunction() {}

    private static XMLInputFactory2 createFragmentFactory(XmlSecurityPolicy policy) {
        WstxInputFactory factory = new WstxInputFactory();
        factory.setProperty(WstxInputProperties.P_INPUT_PARSING_MODE, WstxInputProperties.PARSING_MODE_FRAGMENT);
        factory.setProperty(XMLInputFactory2.SUPPORT_DTD, Boolean.FALSE);
        factory.setProperty(XMLInputFactory2.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NAMES, Boolean.TRUE);
        factory.setProperty(XMLInputFactory2.P_INTERN_NS_URIS, Boolean.TRUE);
        factory.setProperty(WstxInputProperties.P_MAX_ATTRIBUTE_SIZE, policy.maxAttributeSize());
        return factory;
    }

    private static XMLInputFactory2 fragmentFactoryFor(XmlSecurityPolicy policy) {
        if (policy == null || policy.equals(XmlSecurityPolicy.DEFAULT)) {
            return DEFAULT_FRAGMENT_FACTORY;
        }
        if (policy.equals(XmlSecurityPolicy.STRICT_SECURE)) {
            return STRICT_FRAGMENT_FACTORY;
        }
        return createFragmentFactory(policy);
    }

    public static Sequence parseXmlFragment(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        if (arg.size() > 1) {
            throw new TypeError("XPTY0004", "fn:parse-xml-fragment() argument cannot contain more than one item");
        }
        String xml = BuiltInFunctions.requireStringOrUntyped(arg);
        String body = stripAndValidateTextDecl(xml);

        Controller ctrl = Controller.current();
        NamePool pool = ctrl != null ? ctrl.namePool() : NamePool.getDefault();
        XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
        String baseUri = DocumentRuntime.currentBaseUri(ctrl);

        FlatNodeStoreBuilder builder = new FlatNodeStoreBuilder(pool);
        if (baseUri != null && !baseUri.isEmpty()) {
            builder.setBaseUri(baseUri);
        }
        builder.startDocument();

        if (body.isEmpty()) {
            builder.endDocument();
            return NodeItem.of(builder.build(), 0);
        }

        try {
            XMLStreamReader reader = fragmentFactoryFor(policy).createXMLStreamReader(new StringReader(body));
            readFragmentEvents(reader, builder, pool);
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FODC0006", "Invalid XML fragment in fn:parse-xml-fragment(): " + e.getMessage(), e);
        }

        return NodeItem.of(builder.build(), 0);
    }

    private static String stripAndValidateTextDecl(String xml) {
        if (xml.length() < 5 || !xml.regionMatches(true, 0, "<?xml", 0, 5)) {
            return xml;
        }
        if (xml.length() == 5) {
            throw new DynamicError("FODC0006", "Malformed XML text declaration");
        }
        char after = xml.charAt(5);
        if (!isXmlWhitespace(after)) {
            if (after == '?') {
                throw new DynamicError("FODC0006", "Processing instruction target 'xml' is not allowed");
            }
            // Could be a PI like <?xml-stylesheet ...?>
            return xml;
        }
        if (!xml.startsWith("<?xml")) {
            throw new DynamicError("FODC0006", "XML text declaration must use lowercase '<?xml'");
        }
        int endIdx = xml.indexOf("?>", 5);
        if (endIdx < 0) {
            throw new DynamicError("FODC0006", "Unclosed XML text declaration");
        }
        String declContent = xml.substring(5, endIdx);
        Matcher m = TEXT_DECL_BODY.matcher(declContent);
        if (!m.matches()) {
            throw new DynamicError("FODC0006", "Invalid XML text declaration in fn:parse-xml-fragment(): <?" + "xml" + declContent + "?>");
        }
        return xml.substring(endIdx + 2);
    }

    private static boolean isXmlWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static void readFragmentEvents(XMLStreamReader reader, FlatNodeStoreBuilder builder, NamePool pool)
            throws XMLStreamException {
        StringBuilder textBuffer = new StringBuilder();
        boolean hasRegularText = false;
        boolean hasCdata = false;
        int depth = 0;

        try {
            while (reader.hasNext()) {
                int eventType = reader.next();
                switch (eventType) {
                    case XMLStreamConstants.START_ELEMENT -> {
                        flushText(builder, textBuffer, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;

                        depth++;
                        int elemId = builder.startElement(reader.getPrefix(), reader.getNamespaceURI(), reader.getLocalName());
                        int nsCount = reader.getNamespaceCount();
                        for (int i = 0; i < nsCount; i++) {
                            String p = reader.getNamespacePrefix(i);
                            String u = reader.getNamespaceURI(i);
                            int pCode = pool.allocatePrefixCode(p != null ? p : "");
                            int uCode = pool.allocateUriCode(u != null ? u : "");
                            builder.addNamespaceDeclaration(elemId, pCode, uCode);
                        }
                        int attrCount = reader.getAttributeCount();
                        for (int i = 0; i < attrCount; i++) {
                            builder.addAttribute(
                                    reader.getAttributePrefix(i),
                                    reader.getAttributeNamespace(i),
                                    reader.getAttributeLocalName(i),
                                    reader.getAttributeValue(i)
                            );
                        }
                    }
                    case XMLStreamConstants.END_ELEMENT -> {
                        flushText(builder, textBuffer, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        if (depth <= 0) {
                            throw new DynamicError("FODC0006", "Unexpected closing element in fn:parse-xml-fragment()");
                        }
                        depth--;
                        builder.endElement();
                    }
                    case XMLStreamConstants.CHARACTERS, XMLStreamConstants.SPACE -> {
                        int length = reader.getTextLength();
                        if (length > 0) {
                            hasRegularText = true;
                            textBuffer.append(reader.getTextCharacters(), reader.getTextStart(), length);
                        }
                    }
                    case XMLStreamConstants.CDATA -> {
                        int length = reader.getTextLength();
                        if (length > 0) {
                            hasCdata = true;
                            textBuffer.append(reader.getTextCharacters(), reader.getTextStart(), length);
                        }
                    }
                    case XMLStreamConstants.COMMENT -> {
                        flushText(builder, textBuffer, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        builder.addComment(reader.getText());
                    }
                    case XMLStreamConstants.PROCESSING_INSTRUCTION -> {
                        String target = reader.getPITarget();
                        if ("xml".equalsIgnoreCase(target)) {
                            throw new DynamicError("FODC0006", "Processing instruction target 'xml' is not allowed in XML fragment");
                        }
                        flushText(builder, textBuffer, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        builder.addProcessingInstruction(target, reader.getPIData());
                    }
                    case XMLStreamConstants.DTD -> throw new DynamicError("FODC0006", "DOCTYPE declaration is not allowed in fn:parse-xml-fragment()");
                    case XMLStreamConstants.ENTITY_REFERENCE -> throw new DynamicError("FODC0006", "Undeclared entity reference in fn:parse-xml-fragment(): " + reader.getLocalName());
                    case XMLStreamConstants.END_DOCUMENT -> {
                        flushText(builder, textBuffer, hasCdata && !hasRegularText);
                        hasRegularText = false;
                        hasCdata = false;
                        if (depth != 0) {
                            throw new DynamicError("FODC0006", "Unclosed element in fn:parse-xml-fragment()");
                        }
                        builder.endDocument();
                    }
                    default -> {}
                }
            }
            if (depth != 0) {
                throw new DynamicError("FODC0006", "Unclosed element in fn:parse-xml-fragment()");
            }
        } finally {
            try {
                reader.close();
            } catch (XMLStreamException ignored) {
            }
        }
    }

    private static void flushText(FlatNodeStoreBuilder builder, StringBuilder textBuffer, boolean isCdata) {
        if (!textBuffer.isEmpty()) {
            builder.addText(textBuffer.toString(), -1, -1, isCdata);
            textBuffer.setLength(0);
        }
    }
}

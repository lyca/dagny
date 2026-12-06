// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

/**
 * Package-private initializer populating Tier-1 built-in URIs, prefixes, and system QNames
 * in a root {@link NamePool}.
 */
final class NamePoolBuiltIns {

    private NamePoolBuiltIns() {
    }

    static void registerAll(NamePool pool) {
        pool.registerUri(NamePool.URI_NONE, NamePool.NS_NONE);
        pool.registerUri(NamePool.URI_XML, NamePool.NS_XML);
        pool.registerUri(NamePool.URI_XMLNS, NamePool.NS_XMLNS);
        pool.registerUri(NamePool.URI_XHTML, NamePool.NS_XHTML);
        pool.registerUri(NamePool.URI_SVG, NamePool.NS_SVG);
        pool.registerUri(NamePool.URI_XSLT, NamePool.NS_XSLT);
        pool.registerUri(NamePool.URI_XPATH_FUNCTIONS, NamePool.NS_XPATH_FUNCTIONS);
        pool.registerUri(NamePool.URI_XML_SCHEMA, NamePool.NS_XML_SCHEMA);
        pool.registerUri(NamePool.URI_XML_SCHEMA_INSTANCE, NamePool.NS_XML_SCHEMA_INSTANCE);

        pool.registerPrefix(0, "");
        pool.registerPrefix(1, "xml");
        pool.registerPrefix(2, "xmlns");
        pool.registerPrefix(3, "xsl");
        pool.registerPrefix(4, "xs");
        pool.registerPrefix(5, "fn");

        pool.registerSystemName(NamePool.HTML_HTML, "", NamePool.NS_NONE, "html");
        pool.registerSystemName(NamePool.HTML_HEAD, "", NamePool.NS_NONE, "head");
        pool.registerSystemName(NamePool.HTML_BODY, "", NamePool.NS_NONE, "body");
        pool.registerSystemName(NamePool.HTML_DIV, "", NamePool.NS_NONE, "div");
        pool.registerSystemName(NamePool.HTML_SPAN, "", NamePool.NS_NONE, "span");
        pool.registerSystemName(NamePool.HTML_P, "", NamePool.NS_NONE, "p");
        pool.registerSystemName(NamePool.HTML_A, "", NamePool.NS_NONE, "a");
        pool.registerSystemName(NamePool.HTML_UL, "", NamePool.NS_NONE, "ul");
        pool.registerSystemName(NamePool.HTML_OL, "", NamePool.NS_NONE, "ol");
        pool.registerSystemName(NamePool.HTML_LI, "", NamePool.NS_NONE, "li");
        pool.registerSystemName(NamePool.HTML_TABLE, "", NamePool.NS_NONE, "table");
        pool.registerSystemName(NamePool.HTML_TR, "", NamePool.NS_NONE, "tr");
        pool.registerSystemName(NamePool.HTML_TD, "", NamePool.NS_NONE, "td");
        pool.registerSystemName(NamePool.HTML_TH, "", NamePool.NS_NONE, "th");
        pool.registerSystemName(NamePool.HTML_H1, "", NamePool.NS_NONE, "h1");
        pool.registerSystemName(NamePool.HTML_H2, "", NamePool.NS_NONE, "h2");
        pool.registerSystemName(NamePool.HTML_H3, "", NamePool.NS_NONE, "h3");
        pool.registerSystemName(NamePool.HTML_H4, "", NamePool.NS_NONE, "h4");
        pool.registerSystemName(NamePool.HTML_H5, "", NamePool.NS_NONE, "h5");
        pool.registerSystemName(NamePool.HTML_H6, "", NamePool.NS_NONE, "h6");
        pool.registerSystemName(NamePool.HTML_IMG, "", NamePool.NS_NONE, "img");
        pool.registerSystemName(NamePool.HTML_INPUT, "", NamePool.NS_NONE, "input");
        pool.registerSystemName(NamePool.HTML_FORM, "", NamePool.NS_NONE, "form");
        pool.registerSystemName(NamePool.HTML_BUTTON, "", NamePool.NS_NONE, "button");
        pool.registerSystemName(NamePool.HTML_SCRIPT, "", NamePool.NS_NONE, "script");
        pool.registerSystemName(NamePool.HTML_STYLE, "", NamePool.NS_NONE, "style");
        pool.registerSystemName(NamePool.HTML_META, "", NamePool.NS_NONE, "meta");
        pool.registerSystemName(NamePool.HTML_LINK, "", NamePool.NS_NONE, "link");

        pool.registerSystemName(NamePool.ATTR_ID, "", NamePool.NS_NONE, "id");
        pool.registerSystemName(NamePool.ATTR_CLASS, "", NamePool.NS_NONE, "class");
        pool.registerSystemName(NamePool.ATTR_STYLE, "", NamePool.NS_NONE, "style");
        pool.registerSystemName(NamePool.ATTR_NAME, "", NamePool.NS_NONE, "name");
        pool.registerSystemName(NamePool.ATTR_TYPE, "", NamePool.NS_NONE, "type");
        pool.registerSystemName(NamePool.ATTR_VALUE, "", NamePool.NS_NONE, "value");
        pool.registerSystemName(NamePool.ATTR_HREF, "", NamePool.NS_NONE, "href");
        pool.registerSystemName(NamePool.ATTR_SRC, "", NamePool.NS_NONE, "src");

        pool.registerSystemName(NamePool.XSL_STYLESHEET, "xsl", NamePool.NS_XSLT, "stylesheet");
        pool.registerSystemName(NamePool.XSL_TRANSFORM, "xsl", NamePool.NS_XSLT, "transform");
        pool.registerSystemName(NamePool.XSL_TEMPLATE, "xsl", NamePool.NS_XSLT, "template");
        pool.registerSystemName(NamePool.XSL_APPLY_TEMPLATES, "xsl", NamePool.NS_XSLT, "apply-templates");
        pool.registerSystemName(NamePool.XSL_CALL_TEMPLATE, "xsl", NamePool.NS_XSLT, "call-template");
        pool.registerSystemName(NamePool.XSL_VALUE_OF, "xsl", NamePool.NS_XSLT, "value-of");
        pool.registerSystemName(NamePool.XSL_FOR_EACH, "xsl", NamePool.NS_XSLT, "for-each");
        pool.registerSystemName(NamePool.XSL_IF, "xsl", NamePool.NS_XSLT, "if");
        pool.registerSystemName(NamePool.XSL_CHOOSE, "xsl", NamePool.NS_XSLT, "choose");
        pool.registerSystemName(NamePool.XSL_WHEN, "xsl", NamePool.NS_XSLT, "when");
        pool.registerSystemName(NamePool.XSL_OTHERWISE, "xsl", NamePool.NS_XSLT, "otherwise");
        pool.registerSystemName(NamePool.XSL_VARIABLE, "xsl", NamePool.NS_XSLT, "variable");
        pool.registerSystemName(NamePool.XSL_PARAM, "xsl", NamePool.NS_XSLT, "param");
        pool.registerSystemName(NamePool.XSL_WITH_PARAM, "xsl", NamePool.NS_XSLT, "with-param");
        pool.registerSystemName(NamePool.XSL_ELEMENT, "xsl", NamePool.NS_XSLT, "element");
        pool.registerSystemName(NamePool.XSL_ATTRIBUTE, "xsl", NamePool.NS_XSLT, "attribute");
        pool.registerSystemName(NamePool.XSL_TEXT, "xsl", NamePool.NS_XSLT, "text");
        pool.registerSystemName(NamePool.XSL_COPY, "xsl", NamePool.NS_XSLT, "copy");
        pool.registerSystemName(NamePool.XSL_COPY_OF, "xsl", NamePool.NS_XSLT, "copy-of");
        pool.registerSystemName(NamePool.XSL_SEQUENCE, "xsl", NamePool.NS_XSLT, "sequence");
        pool.registerSystemName(NamePool.XSL_OUTPUT, "xsl", NamePool.NS_XSLT, "output");

        pool.registerSystemName(NamePool.XS_STRING, "xs", NamePool.NS_XML_SCHEMA, "string");
        pool.registerSystemName(NamePool.XS_BOOLEAN, "xs", NamePool.NS_XML_SCHEMA, "boolean");
        pool.registerSystemName(NamePool.XS_DECIMAL, "xs", NamePool.NS_XML_SCHEMA, "decimal");
        pool.registerSystemName(NamePool.XS_INTEGER, "xs", NamePool.NS_XML_SCHEMA, "integer");
        pool.registerSystemName(NamePool.XS_DOUBLE, "xs", NamePool.NS_XML_SCHEMA, "double");
        pool.registerSystemName(NamePool.XS_FLOAT, "xs", NamePool.NS_XML_SCHEMA, "float");
        pool.registerSystemName(NamePool.XS_DATE, "xs", NamePool.NS_XML_SCHEMA, "date");
        pool.registerSystemName(NamePool.XS_TIME, "xs", NamePool.NS_XML_SCHEMA, "time");
        pool.registerSystemName(NamePool.XS_DATE_TIME, "xs", NamePool.NS_XML_SCHEMA, "dateTime");
        pool.registerSystemName(NamePool.XS_DURATION, "xs", NamePool.NS_XML_SCHEMA, "duration");
        pool.registerSystemName(NamePool.XS_ANY_URI, "xs", NamePool.NS_XML_SCHEMA, "anyURI");
        pool.registerSystemName(NamePool.XS_QNAME, "xs", NamePool.NS_XML_SCHEMA, "QName");
    }
}

// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Two-Tier NamePool for zero-allocation QName lookups and comparisons.
 *
 * Tier 1 (System-Pool): Predefined static constants &lt; 1024 for common HTML5, SVG,
 * XML, XSD, and XSLT names.
 * Tier 2 (Dynamic Document-Pool): Dynamic IDs starting at 1024 for document-specific names.
 */
public final class NamePool {

    public static final int NULL_NAME = -1;
    public static final int DYNAMIC_BASE = 1024;

    public static final int MAX_LOCAL_NAME_CODE = 0xFFFFF; // 20 bits: 1,048,575
    public static final int MAX_URI_CODE = 0xFFF;          // 12 bits: 4,095
    public static final int MAX_PREFIX_CODE = 0xFFFFF;     // 20 bits: 1,048,575

    // Standard Namespace URI Codes
    public static final int URI_NONE = 0;
    public static final int URI_XML = 1;
    public static final int URI_XMLNS = 2;
    public static final int URI_XHTML = 3;
    public static final int URI_SVG = 4;
    public static final int URI_XSLT = 5;
    public static final int URI_XPATH_FUNCTIONS = 6;
    public static final int URI_XML_SCHEMA = 7;
    public static final int URI_XML_SCHEMA_INSTANCE = 8;

    public static final String NS_NONE = "";
    public static final String NS_XML = "http://www.w3.org/XML/1998/namespace";
    public static final String NS_XMLNS = "http://www.w3.org/2000/xmlns/";
    public static final String NS_XHTML = "http://www.w3.org/1999/xhtml";
    public static final String NS_SVG = "http://www.w3.org/2000/svg";
    public static final String NS_XSLT = "http://www.w3.org/1999/XSL/Transform";
    public static final String NS_XPATH_FUNCTIONS = "http://www.w3.org/2005/xpath-functions";
    public static final String NS_XML_SCHEMA = "http://www.w3.org/2001/XMLSchema";
    public static final String NS_XML_SCHEMA_INSTANCE = "http://www.w3.org/2001/XMLSchema-instance";

    // System-Pool Name Codes (HTML5 elements)
    public static final int HTML_HTML = 1;
    public static final int HTML_HEAD = 2;
    public static final int HTML_BODY = 3;
    public static final int HTML_DIV = 4;
    public static final int HTML_SPAN = 5;
    public static final int HTML_P = 6;
    public static final int HTML_A = 7;
    public static final int HTML_UL = 8;
    public static final int HTML_OL = 9;
    public static final int HTML_LI = 10;
    public static final int HTML_TABLE = 11;
    public static final int HTML_TR = 12;
    public static final int HTML_TD = 13;
    public static final int HTML_TH = 14;
    public static final int HTML_H1 = 15;
    public static final int HTML_H2 = 16;
    public static final int HTML_H3 = 17;
    public static final int HTML_H4 = 18;
    public static final int HTML_H5 = 19;
    public static final int HTML_H6 = 20;
    public static final int HTML_IMG = 21;
    public static final int HTML_INPUT = 22;
    public static final int HTML_FORM = 23;
    public static final int HTML_BUTTON = 24;
    public static final int HTML_SCRIPT = 25;
    public static final int HTML_STYLE = 26;
    public static final int HTML_META = 27;
    public static final int HTML_LINK = 28;

    // System-Pool Name Codes (Standard Attributes)
    public static final int ATTR_ID = 50;
    public static final int ATTR_CLASS = 51;
    public static final int ATTR_STYLE = 52;
    public static final int ATTR_NAME = 53;
    public static final int ATTR_TYPE = 54;
    public static final int ATTR_VALUE = 55;
    public static final int ATTR_HREF = 56;
    public static final int ATTR_SRC = 57;

    // System-Pool Name Codes (XSLT Elements)
    public static final int XSL_STYLESHEET = 100;
    public static final int XSL_TRANSFORM = 101;
    public static final int XSL_TEMPLATE = 102;
    public static final int XSL_APPLY_TEMPLATES = 103;
    public static final int XSL_CALL_TEMPLATE = 104;
    public static final int XSL_VALUE_OF = 105;
    public static final int XSL_FOR_EACH = 106;
    public static final int XSL_IF = 107;
    public static final int XSL_CHOOSE = 108;
    public static final int XSL_WHEN = 109;
    public static final int XSL_OTHERWISE = 110;
    public static final int XSL_VARIABLE = 111;
    public static final int XSL_PARAM = 112;
    public static final int XSL_WITH_PARAM = 113;
    public static final int XSL_ELEMENT = 114;
    public static final int XSL_ATTRIBUTE = 115;
    public static final int XSL_TEXT = 116;
    public static final int XSL_COPY = 117;
    public static final int XSL_COPY_OF = 118;
    public static final int XSL_SEQUENCE = 119;
    public static final int XSL_OUTPUT = 120;

    // System-Pool Name Codes (Schema Types)
    public static final int XS_STRING = 200;
    public static final int XS_BOOLEAN = 201;
    public static final int XS_DECIMAL = 202;
    public static final int XS_INTEGER = 203;
    public static final int XS_DOUBLE = 204;
    public static final int XS_FLOAT = 205;
    public static final int XS_DATE = 206;
    public static final int XS_TIME = 207;
    public static final int XS_DATE_TIME = 208;
    public static final int XS_DURATION = 209;
    public static final int XS_ANY_URI = 210;
    public static final int XS_QNAME = 211;

    private static final NamePool DEFAULT_INSTANCE = new NamePool();

    public static NamePool getDefault() {
        return DEFAULT_INSTANCE;
    }

    private final NamePool parent;
    private final int parentUriBound;
    private final int parentPrefixBound;
    private final int parentLocalNameBound;
    private final int parentDynamicBound;

    private final ConcurrentHashMap<String, Integer> uriToCode = new ConcurrentHashMap<>();
    private final AtomicInteger nextUriCode;
    private volatile String[] uriArray = new String[64];

    private final ConcurrentHashMap<String, Integer> prefixToCode = new ConcurrentHashMap<>();
    private final AtomicInteger nextPrefixCode;
    private volatile String[] prefixArray = new String[64];

    private final ConcurrentHashMap<String, Integer> localNameToCode = new ConcurrentHashMap<>();
    private final AtomicInteger nextLocalNameCode;
    private volatile String[] localNameArray = new String[2048];

    private final ConcurrentHashMap<Long, Integer> qNameToCode = new ConcurrentHashMap<>();
    private final AtomicInteger nextDynamicCode;
    private volatile QNameEntry[] qNameArray = new QNameEntry[2048];

    public record QNameEntry(int prefixCode, int uriCode, int localNameCode, String prefix, String uri, String localName) {
        public int fingerprint() {
            if (localNameCode > MAX_LOCAL_NAME_CODE || uriCode > MAX_URI_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: cannot pack fingerprint (uriCode=" + uriCode + ", localNameCode=" + localNameCode + ")");
            }
            return (uriCode << 20) | (localNameCode & 0xFFFFF);
        }

        public String qName() {
            if (prefix == null || prefix.isEmpty()) {
                return localName;
            }
            return prefix + ":" + localName;
        }
    }

    public NamePool() {
        this.parent = null;
        this.parentUriBound = 0;
        this.parentPrefixBound = 0;
        this.parentLocalNameBound = 0;
        this.parentDynamicBound = 0;
        this.nextUriCode = new AtomicInteger(10);
        this.nextPrefixCode = new AtomicInteger(1);
        this.nextLocalNameCode = new AtomicInteger(1);
        this.nextDynamicCode = new AtomicInteger(DYNAMIC_BASE);
        registerBuiltInUris();
        registerBuiltInPrefixes();
        registerBuiltInNames();
    }

    private NamePool(NamePool parent) {
        this.parent = Objects.requireNonNull(parent, "parent must not be null");
        this.parentUriBound = Math.max(10, parent.nextUriCode.get());
        this.parentPrefixBound = Math.max(6, parent.nextPrefixCode.get());
        this.parentLocalNameBound = Math.max(1, parent.nextLocalNameCode.get());
        this.parentDynamicBound = Math.max(DYNAMIC_BASE, parent.nextDynamicCode.get());
        this.nextUriCode = new AtomicInteger(this.parentUriBound);
        this.nextPrefixCode = new AtomicInteger(this.parentPrefixBound);
        this.nextLocalNameCode = new AtomicInteger(this.parentLocalNameBound);
        this.nextDynamicCode = new AtomicInteger(this.parentDynamicBound);
    }

    public NamePool createChildPool() {
        return new NamePool(this);
    }

    public NamePool getParent() {
        return parent;
    }

    private synchronized void putUri(int code, String uri) {
        String[] arr = this.uriArray;
        if (code >= arr.length) {
            int newCap = Math.max(code + 64, arr.length * 2);
            arr = Arrays.copyOf(arr, newCap);
        }
        arr[code] = uri;
        this.uriArray = arr;
    }

    private synchronized void putPrefix(int code, String prefix) {
        String[] arr = this.prefixArray;
        if (code >= arr.length) {
            int newCap = Math.max(code + 64, arr.length * 2);
            arr = Arrays.copyOf(arr, newCap);
        }
        arr[code] = prefix;
        this.prefixArray = arr;
    }

    private synchronized void putLocalName(int code, String localName) {
        String[] arr = this.localNameArray;
        if (code >= arr.length) {
            int newCap = Math.max(code + 1024, arr.length * 2);
            arr = Arrays.copyOf(arr, newCap);
        }
        arr[code] = localName;
        this.localNameArray = arr;
    }

    private synchronized void putQNameEntry(int code, QNameEntry entry) {
        QNameEntry[] arr = this.qNameArray;
        if (code >= arr.length) {
            int newCap = Math.max(code + 1024, arr.length * 2);
            arr = Arrays.copyOf(arr, newCap);
        }
        arr[code] = entry;
        this.qNameArray = arr;
    }

    private void registerBuiltInUris() {
        registerUri(URI_NONE, NS_NONE);
        registerUri(URI_XML, NS_XML);
        registerUri(URI_XMLNS, NS_XMLNS);
        registerUri(URI_XHTML, NS_XHTML);
        registerUri(URI_SVG, NS_SVG);
        registerUri(URI_XSLT, NS_XSLT);
        registerUri(URI_XPATH_FUNCTIONS, NS_XPATH_FUNCTIONS);
        registerUri(URI_XML_SCHEMA, NS_XML_SCHEMA);
        registerUri(URI_XML_SCHEMA_INSTANCE, NS_XML_SCHEMA_INSTANCE);
    }

    private void registerUri(int code, String uri) {
        uriToCode.put(uri, code);
        putUri(code, uri);
    }

    private void registerBuiltInPrefixes() {
        registerPrefix(0, "");
        registerPrefix(1, "xml");
        registerPrefix(2, "xmlns");
        registerPrefix(3, "xsl");
        registerPrefix(4, "xs");
        registerPrefix(5, "fn");
        nextPrefixCode.set(6);
    }

    private void registerPrefix(int code, String prefix) {
        prefixToCode.put(prefix, code);
        putPrefix(code, prefix);
    }

    private void registerBuiltInNames() {
        registerSystemName(HTML_HTML, "", NS_NONE, "html");
        registerSystemName(HTML_HEAD, "", NS_NONE, "head");
        registerSystemName(HTML_BODY, "", NS_NONE, "body");
        registerSystemName(HTML_DIV, "", NS_NONE, "div");
        registerSystemName(HTML_SPAN, "", NS_NONE, "span");
        registerSystemName(HTML_P, "", NS_NONE, "p");
        registerSystemName(HTML_A, "", NS_NONE, "a");
        registerSystemName(HTML_UL, "", NS_NONE, "ul");
        registerSystemName(HTML_OL, "", NS_NONE, "ol");
        registerSystemName(HTML_LI, "", NS_NONE, "li");
        registerSystemName(HTML_TABLE, "", NS_NONE, "table");
        registerSystemName(HTML_TR, "", NS_NONE, "tr");
        registerSystemName(HTML_TD, "", NS_NONE, "td");
        registerSystemName(HTML_TH, "", NS_NONE, "th");
        registerSystemName(HTML_H1, "", NS_NONE, "h1");
        registerSystemName(HTML_H2, "", NS_NONE, "h2");
        registerSystemName(HTML_H3, "", NS_NONE, "h3");
        registerSystemName(HTML_H4, "", NS_NONE, "h4");
        registerSystemName(HTML_H5, "", NS_NONE, "h5");
        registerSystemName(HTML_H6, "", NS_NONE, "h6");
        registerSystemName(HTML_IMG, "", NS_NONE, "img");
        registerSystemName(HTML_INPUT, "", NS_NONE, "input");
        registerSystemName(HTML_FORM, "", NS_NONE, "form");
        registerSystemName(HTML_BUTTON, "", NS_NONE, "button");
        registerSystemName(HTML_SCRIPT, "", NS_NONE, "script");
        registerSystemName(HTML_STYLE, "", NS_NONE, "style");
        registerSystemName(HTML_META, "", NS_NONE, "meta");
        registerSystemName(HTML_LINK, "", NS_NONE, "link");

        registerSystemName(ATTR_ID, "", NS_NONE, "id");
        registerSystemName(ATTR_CLASS, "", NS_NONE, "class");
        registerSystemName(ATTR_STYLE, "", NS_NONE, "style");
        registerSystemName(ATTR_NAME, "", NS_NONE, "name");
        registerSystemName(ATTR_TYPE, "", NS_NONE, "type");
        registerSystemName(ATTR_VALUE, "", NS_NONE, "value");
        registerSystemName(ATTR_HREF, "", NS_NONE, "href");
        registerSystemName(ATTR_SRC, "", NS_NONE, "src");

        registerSystemName(XSL_STYLESHEET, "xsl", NS_XSLT, "stylesheet");
        registerSystemName(XSL_TRANSFORM, "xsl", NS_XSLT, "transform");
        registerSystemName(XSL_TEMPLATE, "xsl", NS_XSLT, "template");
        registerSystemName(XSL_APPLY_TEMPLATES, "xsl", NS_XSLT, "apply-templates");
        registerSystemName(XSL_CALL_TEMPLATE, "xsl", NS_XSLT, "call-template");
        registerSystemName(XSL_VALUE_OF, "xsl", NS_XSLT, "value-of");
        registerSystemName(XSL_FOR_EACH, "xsl", NS_XSLT, "for-each");
        registerSystemName(XSL_IF, "xsl", NS_XSLT, "if");
        registerSystemName(XSL_CHOOSE, "xsl", NS_XSLT, "choose");
        registerSystemName(XSL_WHEN, "xsl", NS_XSLT, "when");
        registerSystemName(XSL_OTHERWISE, "xsl", NS_XSLT, "otherwise");
        registerSystemName(XSL_VARIABLE, "xsl", NS_XSLT, "variable");
        registerSystemName(XSL_PARAM, "xsl", NS_XSLT, "param");
        registerSystemName(XSL_WITH_PARAM, "xsl", NS_XSLT, "with-param");
        registerSystemName(XSL_ELEMENT, "xsl", NS_XSLT, "element");
        registerSystemName(XSL_ATTRIBUTE, "xsl", NS_XSLT, "attribute");
        registerSystemName(XSL_TEXT, "xsl", NS_XSLT, "text");
        registerSystemName(XSL_COPY, "xsl", NS_XSLT, "copy");
        registerSystemName(XSL_COPY_OF, "xsl", NS_XSLT, "copy-of");
        registerSystemName(XSL_SEQUENCE, "xsl", NS_XSLT, "sequence");
        registerSystemName(XSL_OUTPUT, "xsl", NS_XSLT, "output");

        registerSystemName(XS_STRING, "xs", NS_XML_SCHEMA, "string");
        registerSystemName(XS_BOOLEAN, "xs", NS_XML_SCHEMA, "boolean");
        registerSystemName(XS_DECIMAL, "xs", NS_XML_SCHEMA, "decimal");
        registerSystemName(XS_INTEGER, "xs", NS_XML_SCHEMA, "integer");
        registerSystemName(XS_DOUBLE, "xs", NS_XML_SCHEMA, "double");
        registerSystemName(XS_FLOAT, "xs", NS_XML_SCHEMA, "float");
        registerSystemName(XS_DATE, "xs", NS_XML_SCHEMA, "date");
        registerSystemName(XS_TIME, "xs", NS_XML_SCHEMA, "time");
        registerSystemName(XS_DATE_TIME, "xs", NS_XML_SCHEMA, "dateTime");
        registerSystemName(XS_DURATION, "xs", NS_XML_SCHEMA, "duration");
        registerSystemName(XS_ANY_URI, "xs", NS_XML_SCHEMA, "anyURI");
        registerSystemName(XS_QNAME, "xs", NS_XML_SCHEMA, "QName");
    }

    private void registerSystemName(int code, String prefix, String uri, String localName) {
        int pCode = allocatePrefixCode(prefix);
        int uCode = allocateUriCode(uri);
        int lCode = allocateLocalNameCode(localName);
        long key = packKey(pCode, uCode, lCode);
        qNameToCode.put(key, code);
        putQNameEntry(code, new QNameEntry(pCode, uCode, lCode, prefix, uri, localName));
    }

    private static long packKey(int prefixCode, int uriCode, int localNameCode) {
        return (((long) prefixCode) << 42) | (((long) uriCode) << 24) | (localNameCode & 0xFFFFFFL);
    }

    public int findUriCode(String uri) {
        if (uri == null || uri.isEmpty()) {
            return URI_NONE;
        }
        Integer code = uriToCode.get(uri);
        if (code != null) {
            return code;
        }
        if (parent != null) {
            int parentCode = parent.findUriCode(uri);
            return (parentCode >= 0 && parentCode < parentUriBound) ? parentCode : -1;
        }
        return -1;
    }

    int findPrefixCode(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return 0;
        }
        Integer code = prefixToCode.get(prefix);
        if (code != null) {
            return code;
        }
        if (parent != null) {
            int parentCode = parent.findPrefixCode(prefix);
            return (parentCode >= 0 && parentCode < parentPrefixBound) ? parentCode : -1;
        }
        return -1;
    }

    public int findLocalNameCode(String localName) {
        if (localName == null) {
            return -1;
        }
        Integer code = localNameToCode.get(localName);
        if (code != null) {
            return code;
        }
        if (parent != null) {
            int parentCode = parent.findLocalNameCode(localName);
            return (parentCode >= 0 && parentCode < parentLocalNameBound) ? parentCode : -1;
        }
        return -1;
    }

    public int findFingerprint(String uri, String localName) {
        if (localName == null) {
            return -1;
        }
        int uCode = findUriCode(uri);
        if (uCode < 0) {
            return -1;
        }
        int lCode = findLocalNameCode(localName);
        if (lCode < 0) {
            return -1;
        }
        if (lCode > MAX_LOCAL_NAME_CODE || uCode > MAX_URI_CODE) {
            return -1;
        }
        return (uCode << 20) | (lCode & 0xFFFFF);
    }

    Integer findQNameCode(long key) {
        Integer code = qNameToCode.get(key);
        if (code != null) {
            return code;
        }
        if (parent != null) {
            Integer parentCode = parent.findQNameCode(key);
            return (parentCode != null && parentCode < parentDynamicBound) ? parentCode : null;
        }
        return null;
    }

    public int allocateUriCode(String uri) {
        if (uri == null || uri.isEmpty()) {
            return URI_NONE;
        }
        int existing = findUriCode(uri);
        if (existing >= 0) {
            return existing;
        }
        return uriToCode.computeIfAbsent(uri, u -> {
            int parentCode = parent != null ? parent.findUriCode(u) : -1;
            if (parentCode >= 0 && parentCode < parentUriBound) {
                return parentCode;
            }
            int c = nextUriCode.getAndIncrement();
            if (c > MAX_URI_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: uriCode " + c + " > " + MAX_URI_CODE);
            }
            putUri(c, u);
            return c;
        });
    }

    public int allocatePrefixCode(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return 0;
        }
        int existing = findPrefixCode(prefix);
        if (existing >= 0) {
            return existing;
        }
        return prefixToCode.computeIfAbsent(prefix, p -> {
            int parentCode = parent != null ? parent.findPrefixCode(p) : -1;
            if (parentCode >= 0 && parentCode < parentPrefixBound) {
                return parentCode;
            }
            int c = nextPrefixCode.getAndIncrement();
            if (c > MAX_PREFIX_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: prefixCode " + c + " > " + MAX_PREFIX_CODE);
            }
            putPrefix(c, p);
            return c;
        });
    }

    public int allocateLocalNameCode(String localName) {
        if (localName == null) {
            throw new IllegalArgumentException("localName cannot be null");
        }
        int existing = findLocalNameCode(localName);
        if (existing >= 0) {
            return existing;
        }
        return localNameToCode.computeIfAbsent(localName, l -> {
            int parentCode = parent != null ? parent.findLocalNameCode(l) : -1;
            if (parentCode >= 0 && parentCode < parentLocalNameBound) {
                return parentCode;
            }
            int c = nextLocalNameCode.getAndIncrement();
            if (c > MAX_LOCAL_NAME_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: localNameCode " + c + " > " + MAX_LOCAL_NAME_CODE);
            }
            putLocalName(c, l);
            return c;
        });
    }

    public int allocate(String prefix, String uri, String localName) {
        String p = prefix == null ? "" : prefix;
        String u = uri == null ? "" : uri;
        int pCode = allocatePrefixCode(p);
        int uCode = allocateUriCode(u);
        int lCode = allocateLocalNameCode(localName);

        long key = packKey(pCode, uCode, lCode);
        Integer existing = findQNameCode(key);
        if (existing != null) {
            return existing;
        }

        int newCode = nextDynamicCode.getAndIncrement();
        QNameEntry entry = new QNameEntry(pCode, uCode, lCode, p, u, localName);
        putQNameEntry(newCode, entry);
        Integer previous = qNameToCode.putIfAbsent(key, newCode);
        if (previous != null) {
            return previous;
        }
        return newCode;
    }

    public int allocate(String localName) {
        return allocate("", "", localName);
    }

    public QNameEntry getEntry(int nameCode) {
        QNameEntry[] arr = this.qNameArray;
        if (nameCode >= 0 && nameCode < arr.length) {
            QNameEntry entry = arr[nameCode];
            if (entry != null) {
                return entry;
            }
        }
        if (parent != null && nameCode < parentDynamicBound) {
            return parent.getEntry(nameCode);
        }
        return null;
    }

    public String getLocalName(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.localName() : null;
    }

    public String getUri(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.uri() : null;
    }

    public String getPrefix(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.prefix() : null;
    }

    public String getQName(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.qName() : null;
    }

    public int getLocalNameCode(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.localNameCode() : -1;
    }

    public int getUriCode(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.uriCode() : -1;
    }

    public int getPrefixCode(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.prefixCode() : -1;
    }

    public int getFingerprint(int nameCode) {
        QNameEntry entry = getEntry(nameCode);
        return entry != null ? entry.fingerprint() : -1;
    }

    public int getFingerprint(String uri, String localName) {
        int uCode = allocateUriCode(uri);
        int lCode = allocateLocalNameCode(localName);
        if (lCode > MAX_LOCAL_NAME_CODE || uCode > MAX_URI_CODE) {
            throw new IllegalStateException("NamePool capacity exceeded: cannot pack fingerprint (uriCode=" + uCode + ", localNameCode=" + lCode + ")");
        }
        return (uCode << 20) | (lCode & 0xFFFFF);
    }

    public String getUriByCode(int uriCode) {
        String[] arr = this.uriArray;
        if (uriCode >= 0 && uriCode < arr.length) {
            String uri = arr[uriCode];
            if (uri != null) {
                return uri;
            }
        }
        if (parent != null && uriCode < parentUriBound) {
            return parent.getUriByCode(uriCode);
        }
        return null;
    }

    public String getPrefixByCode(int prefixCode) {
        String[] arr = this.prefixArray;
        if (prefixCode >= 0 && prefixCode < arr.length) {
            String prefix = arr[prefixCode];
            if (prefix != null) {
                return prefix;
            }
        }
        if (parent != null && prefixCode < parentPrefixBound) {
            return parent.getPrefixByCode(prefixCode);
        }
        return null;
    }

    public String getLocalNameByCode(int localNameCode) {
        String[] arr = this.localNameArray;
        if (localNameCode >= 0 && localNameCode < arr.length) {
            String localName = arr[localNameCode];
            if (localName != null) {
                return localName;
            }
        }
        if (parent != null && localNameCode < parentLocalNameBound) {
            return parent.getLocalNameByCode(localNameCode);
        }
        return null;
    }
}

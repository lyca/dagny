// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.nodestore;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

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

    private NamePool parent;
    private final boolean unshared;
    private final ReentrantLock allocationLock;
    private volatile FrozenNamePool frozenSnapshot;

    private final int parentUriBound;
    private final int parentPrefixBound;
    private final int parentLocalNameBound;
    private final int parentDynamicBound;
    private FrozenNamePool parentFrozenSnapshot;

    private volatile Map<String, Integer> uriToCode;
    private final AtomicInteger nextUriCode;
    private volatile String[] uriArray;

    private volatile Map<String, Integer> prefixToCode;
    private final AtomicInteger nextPrefixCode;
    private volatile String[] prefixArray;

    private volatile Map<String, Integer> localNameToCode;
    private final AtomicInteger nextLocalNameCode;
    private volatile String[] localNameArray;

    private volatile Map<Long, Integer> qNameToCode;
    private final AtomicInteger nextDynamicCode;
    private volatile QNameEntry[] qNameArray;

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
        this.unshared = false;
        this.allocationLock = new ReentrantLock();
        this.parentUriBound = 0;
        this.parentPrefixBound = 0;
        this.parentLocalNameBound = 0;
        this.parentDynamicBound = 0;
        this.uriToCode = new ConcurrentHashMap<>();
        this.uriArray = new String[64];
        this.prefixToCode = new ConcurrentHashMap<>();
        this.prefixArray = new String[64];
        this.localNameToCode = new ConcurrentHashMap<>();
        this.localNameArray = new String[2048];
        this.qNameToCode = new ConcurrentHashMap<>();
        this.qNameArray = new QNameEntry[2048];
        this.nextUriCode = new AtomicInteger(10);
        this.nextPrefixCode = new AtomicInteger(1);
        this.nextLocalNameCode = new AtomicInteger(1);
        this.nextDynamicCode = new AtomicInteger(DYNAMIC_BASE);
        NamePoolBuiltIns.registerAll(this);
        nextPrefixCode.set(6);
    }

    private NamePool(NamePool parent, boolean unshared) {
        Objects.requireNonNull(parent, "parent must not be null");
        this.parent = parent;
        this.parentFrozenSnapshot = parent.frozenSnapshot;
        this.unshared = unshared;
        this.allocationLock = unshared ? null : new ReentrantLock();
        this.parentUriBound = parent.uriBound();
        this.parentPrefixBound = parent.prefixBound();
        this.parentLocalNameBound = parent.localNameBound();
        this.parentDynamicBound = parent.dynamicBound();
        this.nextUriCode = new AtomicInteger(this.parentUriBound);
        this.nextPrefixCode = new AtomicInteger(this.parentPrefixBound);
        this.nextLocalNameCode = new AtomicInteger(this.parentLocalNameBound);
        this.nextDynamicCode = new AtomicInteger(this.parentDynamicBound);
    }

    public NamePool createChildPool() {
        return new NamePool(this, false);
    }

    /**
     * Creates a lightweight, thread-exclusive per-transform overlay whose dynamic allocations
     * start at this pool's current bounds and avoid synchronization or {@link ConcurrentHashMap} overhead.
     */
    public NamePool createTransformOverlay() {
        return new NamePool(this, true);
    }

    public NamePool getParent() {
        return parent;
    }

    public boolean isFrozen() {
        return frozenSnapshot != null;
    }

    public boolean isUnshared() {
        return unshared;
    }

    public boolean isDescendantOf(NamePool ancestor) {
        if (ancestor == null) {
            return false;
        }
        if (this == ancestor || this.parent == ancestor) {
            return true;
        }
        NamePool cur = this.parent;
        if (cur == null) {
            return false;
        }
        for (cur = cur.parent; cur != null; cur = cur.parent) {
            if (cur == ancestor) {
                return true;
            }
        }
        return false;
    }

    /**
     * Freezes this pool into a flat, immutable {@link FrozenNamePool} snapshot covering
     * {@code [0 .. bound)}, releasing all mutable maps and parent references.
     */
    public void freeze() {
        if (this.frozenSnapshot != null) {
            return;
        }
        if (this == DEFAULT_INSTANCE) {
            throw new IllegalStateException("Cannot freeze default NamePool");
        }
        ReentrantLock lock = this.allocationLock;
        if (lock != null) {
            lock.lock();
        }
        try {
            if (this.frozenSnapshot != null) {
                return;
            }
            FrozenNamePool parentSnap = this.parentFrozenSnapshot;
            if (parentSnap != null
                    && (this.uriToCode == null || this.uriToCode.isEmpty())
                    && (this.prefixToCode == null || this.prefixToCode.isEmpty())
                    && (this.localNameToCode == null || this.localNameToCode.isEmpty())
                    && (this.qNameToCode == null || this.qNameToCode.isEmpty())
                    && this.nextUriCode.get() == this.parentUriBound
                    && this.nextPrefixCode.get() == this.parentPrefixBound
                    && this.nextLocalNameCode.get() == this.parentLocalNameBound
                    && this.nextDynamicCode.get() == this.parentDynamicBound) {
                this.frozenSnapshot = parentSnap;
            } else {
                this.frozenSnapshot = FrozenNamePool.from(this);
            }
            this.parent = null;
            this.parentFrozenSnapshot = null;
            this.uriToCode = null;
            this.prefixToCode = null;
            this.localNameToCode = null;
            this.qNameToCode = null;
            this.uriArray = null;
            this.prefixArray = null;
            this.localNameArray = null;
            this.qNameArray = null;
        } finally {
            if (lock != null) {
                lock.unlock();
            }
        }
    }

    int uriBound() {
        FrozenNamePool snap = this.frozenSnapshot;
        return snap != null ? snap.uriBound() : Math.max(10, nextUriCode.get());
    }

    int prefixBound() {
        FrozenNamePool snap = this.frozenSnapshot;
        return snap != null ? snap.prefixBound() : Math.max(6, nextPrefixCode.get());
    }

    int localNameBound() {
        FrozenNamePool snap = this.frozenSnapshot;
        return snap != null ? snap.localNameBound() : Math.max(1, nextLocalNameCode.get());
    }

    int dynamicBound() {
        FrozenNamePool snap = this.frozenSnapshot;
        return snap != null ? snap.dynamicBound() : Math.max(DYNAMIC_BASE, nextDynamicCode.get());
    }

    private Map<String, Integer> ensureUriMap() {
        Map<String, Integer> map = this.uriToCode;
        if (map == null) {
            map = unshared ? new HashMap<>(16) : new ConcurrentHashMap<>();
            this.uriToCode = map;
        }
        return map;
    }

    private Map<String, Integer> ensurePrefixMap() {
        Map<String, Integer> map = this.prefixToCode;
        if (map == null) {
            map = unshared ? new HashMap<>(16) : new ConcurrentHashMap<>();
            this.prefixToCode = map;
        }
        return map;
    }

    private Map<String, Integer> ensureLocalNameMap() {
        Map<String, Integer> map = this.localNameToCode;
        if (map == null) {
            map = unshared ? new HashMap<>(64) : new ConcurrentHashMap<>();
            this.localNameToCode = map;
        }
        return map;
    }

    private Map<Long, Integer> ensureQNameMap() {
        Map<Long, Integer> map = this.qNameToCode;
        if (map == null) {
            map = unshared ? new HashMap<>(64) : new ConcurrentHashMap<>();
            this.qNameToCode = map;
        }
        return map;
    }

    private void putUri(int code, String uri) {
        this.uriArray = setStringSlot(this.uriArray, code - parentUriBound, uri, 16, parent == null ? 64 : 16);
    }

    private void putPrefix(int code, String prefix) {
        this.prefixArray = setStringSlot(this.prefixArray, code - parentPrefixBound, prefix, 16, parent == null ? 64 : 16);
    }

    private void putLocalName(int code, String localName) {
        this.localNameArray = setStringSlot(this.localNameArray, code - parentLocalNameBound, localName, 64, parent == null ? 1024 : 64);
    }

    private static String[] setStringSlot(String[] arr, int idx, String val, int initMin, int step) {
        if (arr == null) {
            arr = new String[Math.max(initMin, idx + Math.min(32, initMin))];
        } else if (idx >= arr.length) {
            arr = Arrays.copyOf(arr, Math.max(idx + step, arr.length * 2));
        }
        arr[idx] = val;
        return arr;
    }

    private void putQNameEntry(int code, QNameEntry entry) {
        int idx = code - parentDynamicBound;
        QNameEntry[] arr = this.qNameArray;
        if (arr == null) {
            arr = new QNameEntry[Math.max(64, idx + 32)];
        } else if (idx >= arr.length) {
            int step = parent == null ? 1024 : 64;
            arr = Arrays.copyOf(arr, Math.max(idx + step, arr.length * 2));
        }
        arr[idx] = entry;
        this.qNameArray = arr;
    }

    void registerUri(int code, String uri) {
        uriToCode.put(uri, code);
        putUri(code, uri);
    }

    void registerPrefix(int code, String prefix) {
        prefixToCode.put(prefix, code);
        putPrefix(code, prefix);
    }

    void registerSystemName(int code, String prefix, String uri, String localName) {
        int pCode = allocatePrefixCode(prefix);
        int uCode = allocateUriCode(uri);
        int lCode = allocateLocalNameCode(localName);
        long key = packKey(pCode, uCode, lCode);
        qNameToCode.put(key, code);
        putQNameEntry(code, new QNameEntry(pCode, uCode, lCode, prefix, uri, localName));
    }

    static long packKey(int prefixCode, int uriCode, int localNameCode) {
        return (((long) prefixCode) << 42) | (((long) uriCode) << 24) | (localNameCode & 0xFFFFFFL);
    }

    public int findUriCode(String uri) {
        if (uri == null || uri.isEmpty()) {
            return URI_NONE;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.findUriCode(uri);
        }
        Map<String, Integer> map = this.uriToCode;
        if (map != null) {
            Integer code = map.get(uri);
            if (code != null) {
                return code;
            }
        }
        NamePool p = this.parent;
        if (p != null) {
            int parentCode = p.findUriCode(uri);
            return (parentCode >= 0 && parentCode < parentUriBound) ? parentCode : -1;
        }
        return -1;
    }

    public int findPrefixCode(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return 0;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.findPrefixCode(prefix);
        }
        Map<String, Integer> map = this.prefixToCode;
        if (map != null) {
            Integer code = map.get(prefix);
            if (code != null) {
                return code;
            }
        }
        NamePool p = this.parent;
        if (p != null) {
            int parentCode = p.findPrefixCode(prefix);
            return (parentCode >= 0 && parentCode < parentPrefixBound) ? parentCode : -1;
        }
        return -1;
    }

    public int findLocalNameCode(String localName) {
        if (localName == null) {
            return -1;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.findLocalNameCode(localName);
        }
        Map<String, Integer> map = this.localNameToCode;
        if (map != null) {
            Integer code = map.get(localName);
            if (code != null) {
                return code;
            }
        }
        NamePool p = this.parent;
        if (p != null) {
            int parentCode = p.findLocalNameCode(localName);
            return (parentCode >= 0 && parentCode < parentLocalNameBound) ? parentCode : -1;
        }
        return -1;
    }

    public int findFingerprint(String uri, String localName) {
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.findFingerprint(uri, localName);
        }
        if (localName == null) {
            return -1;
        }
        int uCode = findUriCode(uri);
        if (uCode < 0) {
            return -1;
        }
        int lCode = findLocalNameCode(localName);
        if (lCode < 0 || lCode > MAX_LOCAL_NAME_CODE || uCode > MAX_URI_CODE) {
            return -1;
        }
        return (uCode << 20) | (lCode & 0xFFFFF);
    }

    Integer findQNameCode(long key) {
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.findQNameCode(key);
        }
        Map<Long, Integer> map = this.qNameToCode;
        if (map != null) {
            Integer code = map.get(key);
            if (code != null) {
                return code;
            }
        }
        NamePool p = this.parent;
        if (p != null) {
            Integer parentCode = p.findQNameCode(key);
            return (parentCode != null && parentCode < parentDynamicBound) ? parentCode : null;
        }
        return null;
    }

    /**
     * Resolves an unqualified QName code without allocating if this pool is frozen.
     */
    public int findOrAllocateUnqualified(String localName) {
        String l = localName == null ? "" : localName;
        int lCode = findLocalNameCode(l);
        if (lCode >= 0) {
            Integer existing = findQNameCode(packKey(0, URI_NONE, lCode));
            if (existing != null) {
                return existing;
            }
        }
        if (this.frozenSnapshot != null) {
            return NULL_NAME;
        }
        return allocate("", "", l);
    }

    public int allocateUriCode(String uri) {
        if (uri == null || uri.isEmpty()) {
            return URI_NONE;
        }
        int existing = findUriCode(uri);
        if (existing >= 0) {
            return existing;
        }
        if (this.frozenSnapshot != null) {
            throw new IllegalStateException("Cannot allocate URI in frozen NamePool: " + uri);
        }
        ReentrantLock lock = this.allocationLock;
        if (lock != null) {
            lock.lock();
        }
        try {
            FrozenNamePool snap = this.frozenSnapshot;
            if (snap != null) {
                int recheck = snap.findUriCode(uri);
                if (recheck >= 0) {
                    return recheck;
                }
                throw new IllegalStateException("Cannot allocate URI in frozen NamePool: " + uri);
            }
            Map<String, Integer> map = ensureUriMap();
            Integer mapped = map.get(uri);
            if (mapped != null) {
                return mapped;
            }
            NamePool p = this.parent;
            if (p != null) {
                int parentCode = p.findUriCode(uri);
                if (parentCode >= 0 && parentCode < parentUriBound) {
                    return parentCode;
                }
            }
            int c = nextUriCode.get();
            if (c > MAX_URI_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: uriCode " + c + " > " + MAX_URI_CODE);
            }
            putUri(c, uri);
            map.put(uri, c);
            nextUriCode.set(c + 1);
            return c;
        } finally {
            if (lock != null) {
                lock.unlock();
            }
        }
    }

    public int allocatePrefixCode(String prefix) {
        if (prefix == null || prefix.isEmpty()) {
            return 0;
        }
        int existing = findPrefixCode(prefix);
        if (existing >= 0) {
            return existing;
        }
        if (this.frozenSnapshot != null) {
            throw new IllegalStateException("Cannot allocate prefix in frozen NamePool: " + prefix);
        }
        ReentrantLock lock = this.allocationLock;
        if (lock != null) {
            lock.lock();
        }
        try {
            FrozenNamePool snap = this.frozenSnapshot;
            if (snap != null) {
                int recheck = snap.findPrefixCode(prefix);
                if (recheck >= 0) {
                    return recheck;
                }
                throw new IllegalStateException("Cannot allocate prefix in frozen NamePool: " + prefix);
            }
            Map<String, Integer> map = ensurePrefixMap();
            Integer mapped = map.get(prefix);
            if (mapped != null) {
                return mapped;
            }
            NamePool p = this.parent;
            if (p != null) {
                int parentCode = p.findPrefixCode(prefix);
                if (parentCode >= 0 && parentCode < parentPrefixBound) {
                    return parentCode;
                }
            }
            int c = nextPrefixCode.get();
            if (c > MAX_PREFIX_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: prefixCode " + c + " > " + MAX_PREFIX_CODE);
            }
            putPrefix(c, prefix);
            map.put(prefix, c);
            nextPrefixCode.set(c + 1);
            return c;
        } finally {
            if (lock != null) {
                lock.unlock();
            }
        }
    }

    public int allocateLocalNameCode(String localName) {
        if (localName == null) {
            throw new IllegalArgumentException("localName cannot be null");
        }
        int existing = findLocalNameCode(localName);
        if (existing >= 0) {
            return existing;
        }
        if (this.frozenSnapshot != null) {
            throw new IllegalStateException("Cannot allocate localName in frozen NamePool: " + localName);
        }
        ReentrantLock lock = this.allocationLock;
        if (lock != null) {
            lock.lock();
        }
        try {
            FrozenNamePool snap = this.frozenSnapshot;
            if (snap != null) {
                int recheck = snap.findLocalNameCode(localName);
                if (recheck >= 0) {
                    return recheck;
                }
                throw new IllegalStateException("Cannot allocate localName in frozen NamePool: " + localName);
            }
            Map<String, Integer> map = ensureLocalNameMap();
            Integer mapped = map.get(localName);
            if (mapped != null) {
                return mapped;
            }
            NamePool p = this.parent;
            if (p != null) {
                int parentCode = p.findLocalNameCode(localName);
                if (parentCode >= 0 && parentCode < parentLocalNameBound) {
                    return parentCode;
                }
            }
            int c = nextLocalNameCode.get();
            if (c > MAX_LOCAL_NAME_CODE) {
                throw new IllegalStateException("NamePool capacity exceeded: localNameCode " + c + " > " + MAX_LOCAL_NAME_CODE);
            }
            putLocalName(c, localName);
            map.put(localName, c);
            nextLocalNameCode.set(c + 1);
            return c;
        } finally {
            if (lock != null) {
                lock.unlock();
            }
        }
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
        if (this.frozenSnapshot != null) {
            throw new IllegalStateException("Cannot allocate QName in frozen NamePool: " + localName);
        }
        ReentrantLock lock = this.allocationLock;
        if (lock != null) {
            lock.lock();
        }
        try {
            FrozenNamePool snap = this.frozenSnapshot;
            if (snap != null) {
                Integer recheck = snap.findQNameCode(key);
                if (recheck != null) {
                    return recheck;
                }
                throw new IllegalStateException("Cannot allocate QName in frozen NamePool: " + localName);
            }
            Map<Long, Integer> map = ensureQNameMap();
            Integer mapped = map.get(key);
            if (mapped != null) {
                return mapped;
            }
            NamePool par = this.parent;
            if (par != null) {
                Integer parentCode = par.findQNameCode(key);
                if (parentCode != null && parentCode < parentDynamicBound) {
                    return parentCode;
                }
            }
            int newCode = nextDynamicCode.get();
            QNameEntry entry = new QNameEntry(pCode, uCode, lCode, p, u, localName);
            putQNameEntry(newCode, entry);
            map.put(key, newCode);
            nextDynamicCode.set(newCode + 1);
            return newCode;
        } finally {
            if (lock != null) {
                lock.unlock();
            }
        }
    }

    public int allocate(String localName) {
        return allocate("", "", localName);
    }

    public QNameEntry getEntry(int nameCode) {
        if (nameCode < 0) {
            return null;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.getEntry(nameCode);
        }
        if (nameCode < parentDynamicBound) {
            FrozenNamePool pSnap = this.parentFrozenSnapshot;
            if (pSnap != null) {
                return pSnap.getEntry(nameCode);
            }
            NamePool p = this.parent;
            return p != null ? p.getEntry(nameCode) : null;
        }
        QNameEntry[] arr = this.qNameArray;
        int idx = nameCode - parentDynamicBound;
        return (arr != null && idx < arr.length) ? arr[idx] : null;
    }

    public String getLocalName(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.localName() : null; }
    public String getUri(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.uri() : null; }
    public String getPrefix(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.prefix() : null; }
    public String getQName(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.qName() : null; }
    public int getLocalNameCode(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.localNameCode() : -1; }
    public int getUriCode(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.uriCode() : -1; }
    public int getPrefixCode(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.prefixCode() : -1; }
    public int getFingerprint(int nameCode) { QNameEntry e = getEntry(nameCode); return e != null ? e.fingerprint() : -1; }

    public int getFingerprint(String uri, String localName) {
        int uCode = allocateUriCode(uri);
        int lCode = allocateLocalNameCode(localName);
        if (lCode > MAX_LOCAL_NAME_CODE || uCode > MAX_URI_CODE) {
            throw new IllegalStateException("NamePool capacity exceeded: cannot pack fingerprint (uriCode=" + uCode + ", localNameCode=" + lCode + ")");
        }
        return (uCode << 20) | (lCode & 0xFFFFF);
    }

    public String getUriByCode(int uriCode) {
        if (uriCode < 0) {
            return null;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.getUriByCode(uriCode);
        }
        if (uriCode < parentUriBound) {
            NamePool p = this.parent;
            return p != null ? p.getUriByCode(uriCode) : null;
        }
        String[] arr = this.uriArray;
        int idx = uriCode - parentUriBound;
        return (arr != null && idx < arr.length) ? arr[idx] : null;
    }

    public String getPrefixByCode(int prefixCode) {
        if (prefixCode < 0) {
            return null;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.getPrefixByCode(prefixCode);
        }
        if (prefixCode < parentPrefixBound) {
            NamePool p = this.parent;
            return p != null ? p.getPrefixByCode(prefixCode) : null;
        }
        String[] arr = this.prefixArray;
        int idx = prefixCode - parentPrefixBound;
        return (arr != null && idx < arr.length) ? arr[idx] : null;
    }

    public String getLocalNameByCode(int localNameCode) {
        if (localNameCode < 0) {
            return null;
        }
        FrozenNamePool snap = this.frozenSnapshot;
        if (snap != null) {
            return snap.getLocalNameByCode(localNameCode);
        }
        if (localNameCode < parentLocalNameBound) {
            NamePool p = this.parent;
            return p != null ? p.getLocalNameByCode(localNameCode) : null;
        }
        String[] arr = this.localNameArray;
        int idx = localNameCode - parentLocalNameBound;
        return (arr != null && idx < arr.length) ? arr[idx] : null;
    }
}

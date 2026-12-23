// SPDX-License-Identifier: Apache-2.0
// https://www.apache.org/licenses/LICENSE-2.0

package de.lyca.dagny.runtime.fn;

import de.lyca.dagny.runtime.collation.Collation;
import de.lyca.dagny.runtime.error.DynamicError;
import de.lyca.dagny.runtime.error.TypeError;
import de.lyca.dagny.runtime.loader.XmlSecurityPolicy;
import de.lyca.dagny.runtime.loader.XmlTreeLoader;
import de.lyca.dagny.runtime.nodestore.FlatNodeStore;
import de.lyca.dagny.runtime.nodestore.NamePool;
import de.lyca.dagny.runtime.transform.CompilerServices;
import de.lyca.dagny.runtime.transform.Controller;
import de.lyca.dagny.runtime.transform.DocumentRuntime;
import de.lyca.dagny.runtime.transform.DocumentUriHelper;
import de.lyca.dagny.runtime.xdm.AnyUriValue;
import de.lyca.dagny.runtime.xdm.ArrayItem;
import de.lyca.dagny.runtime.xdm.AtomicItem;
import de.lyca.dagny.runtime.xdm.BinaryValue;
import de.lyca.dagny.runtime.xdm.BooleanValue;
import de.lyca.dagny.runtime.xdm.DoeStringValue;
import de.lyca.dagny.runtime.xdm.DoubleValue;
import de.lyca.dagny.runtime.xdm.FunctionItem;
import de.lyca.dagny.runtime.xdm.IntegerItem;
import de.lyca.dagny.runtime.xdm.IntegerValue;
import de.lyca.dagny.runtime.xdm.Item;
import de.lyca.dagny.runtime.xdm.MapItem;
import de.lyca.dagny.runtime.xdm.NodeItem;
import de.lyca.dagny.runtime.xdm.Sequence;
import de.lyca.dagny.runtime.xdm.SequenceIterator;
import de.lyca.dagny.runtime.xdm.StringValue;
import de.lyca.dagny.runtime.xdm.UntypedAtomic;
import de.lyca.dagny.runtime.xdm.XdmCoercion;

import java.io.StringReader;
import java.math.BigInteger;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.Paths;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static de.lyca.dagny.runtime.fn.BuiltInFunctions.requireStringOrUntyped;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.resolveCollation;
import static de.lyca.dagny.runtime.fn.BuiltInFunctions.toDouble;

/**
 * Runtime implementations for URI, collection, sequence editing, environment, RNG, and XML parsing functions.
 */
public final class UriCollectionAndMiscFunctions {
    private static final String HEX_DIGITS = "0123456789ABCDEF";

    private UriCollectionAndMiscFunctions() {}

    public static Sequence containsToken(Sequence input, Sequence tokenSeq, Sequence collationSeq) {
        if (tokenSeq == null || tokenSeq.isEmpty()) return BooleanValue.FALSE;
        String token = trimXmlWhitespace(tokenSeq.head().stringValue());
        if (token.isEmpty() || containsXmlWhitespace(token)) {
            return BooleanValue.FALSE;
        }
        if (input == null || input.isEmpty()) return BooleanValue.FALSE;
        Collation collation = resolveCollation(collationSeq);
        SequenceIterator it = input.iterate();
        while (it.hasNext()) {
            String val = trimXmlWhitespace(it.next().stringValue());
            if (val.isEmpty()) continue;
            for (String part : splitXmlWhitespace(val)) {
                if (collation.equals(part, token)) {
                    return BooleanValue.TRUE;
                }
            }
        }
        return BooleanValue.FALSE;
    }

    private static boolean isXmlWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private static String trimXmlWhitespace(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isXmlWhitespace(s.charAt(start))) start++;
        while (end > start && isXmlWhitespace(s.charAt(end - 1))) end--;
        return s.substring(start, end);
    }

    private static boolean containsXmlWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isXmlWhitespace(s.charAt(i))) return true;
        }
        return false;
    }

    private static List<String> splitXmlWhitespace(String s) {
        List<String> tokens = new ArrayList<>();
        int len = s.length();
        int i = 0;
        while (i < len) {
            while (i < len && isXmlWhitespace(s.charAt(i))) i++;
            int start = i;
            while (i < len && !isXmlWhitespace(s.charAt(i))) i++;
            if (i > start) tokens.add(s.substring(start, i));
        }
        return tokens;
    }

    public static Sequence collationKey(Sequence keySeq, Sequence collationSeq) {
        if (keySeq == null || keySeq.isEmpty()) {
            throw new TypeError("XPTY0004", "First argument to fn:collation-key cannot be empty");
        }
        String key = requireStringOrUntyped(keySeq);
        Collation collation = resolveCollation(collationSeq);
        byte[] bytes = collation.getCollationKey(key);
        return BinaryValue.ofBase64(bytes);
    }

    public static Sequence randomNumberGenerator() {
        Controller ctrl = Controller.current();
        long seed = ctrl != null ? ctrl.randomSeed() : System.nanoTime();
        return makeRngMap(seed);
    }

    public static Sequence randomNumberGenerator(Sequence seedSeq) {
        if (seedSeq == null || seedSeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Seed argument to fn:random-number-generator cannot be empty");
        }
        if (seedSeq.size() > 1 || (seedSeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem))) {
            throw new TypeError("XPTY0004", "Seed argument to fn:random-number-generator must be a single atomic value");
        }
        Sequence atom = XdmCoercion.atomize(seedSeq);
        if (atom.size() != 1 || !(atom.head() instanceof AtomicItem)) {
            throw new TypeError("XPTY0004", "Seed argument to fn:random-number-generator must be a single atomic value");
        }
        long seed = atom.head().stringValue().hashCode();
        return makeRngMap(seed);
    }

    private static MapItem makeRngMap(long seed) {
        Random rnd = new Random(seed);
        double d = rnd.nextDouble();
        long nextSeed = rnd.nextLong();

        Map<Item, Sequence> map = new LinkedHashMap<>();
        map.put(StringValue.of("number"), DoubleValue.of(d));
        map.put(StringValue.of("next"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                return makeRngMap(nextSeed);
            }
            @Override
            public int arity() {
                return 0;
            }
        });
        map.put(StringValue.of("permute"), new FunctionItem() {
            @Override
            public Sequence invoke(List<Sequence> args) {
                if (args.isEmpty() || args.get(0).isEmpty()) return Sequence.empty();
                List<Item> items = new ArrayList<>();
                SequenceIterator it = args.get(0).iterate();
                while (it.hasNext()) items.add(it.next());
                Collections.shuffle(items, new Random(seed));
                return Sequence.of(items.toArray(Item[]::new));
            }
            @Override
            public int arity() {
                return 1;
            }
        });
        return MapItem.of(map);
    }

    public static Sequence environmentVariable(Sequence nameSeq) {
        if (nameSeq == null || nameSeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Name argument to fn:environment-variable cannot be empty");
        }
        if (nameSeq.size() > 1 || (nameSeq.head() instanceof FunctionItem fi && !(fi instanceof ArrayItem))) {
            throw new TypeError("XPTY0004", "Name argument to fn:environment-variable must be a single xs:string");
        }
        Sequence atom = XdmCoercion.atomize(nameSeq);
        if (atom.size() != 1) {
            throw new TypeError("XPTY0004", "Name argument to fn:environment-variable must be a single xs:string");
        }
        Item head = atom.head();
        if (!(head instanceof StringValue || head instanceof UntypedAtomic || head instanceof AnyUriValue || head instanceof DoeStringValue)) {
            throw new TypeError("XPTY0004", "Name argument to fn:environment-variable must be xs:string, got: " + head.getClass().getSimpleName());
        }
        String val = System.getenv(head.stringValue());
        return val != null ? StringValue.of(val) : Sequence.empty();
    }

    public static Sequence availableEnvironmentVariables() {
        Set<String> keys = System.getenv().keySet();
        List<Item> items = new ArrayList<>();
        for (String k : keys) {
            items.add(StringValue.of(k));
        }
        return Sequence.of(items.toArray(Item[]::new));
    }

    public static Sequence remove(Sequence target, Sequence posSeq) {
        if (target == null || target.isEmpty()) return Sequence.empty();
        if (posSeq == null || posSeq.isEmpty()) return target;
        long pos = (long) toDouble(posSeq);
        if (pos < 1 || pos > target.size()) return target;
        List<Item> result = new ArrayList<>();
        SequenceIterator it = target.iterate();
        long idx = 1;
        while (it.hasNext()) {
            Item item = it.next();
            if (idx != pos) {
                result.add(item);
            }
            idx++;
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    public static Sequence insertBefore(Sequence target, Sequence posSeq, Sequence inserts) {
        long pos = requireIntegerPosition(posSeq, "fn:insert-before");
        if (inserts == null || inserts.isEmpty()) return target != null ? target : Sequence.empty();
        if (target == null || target.isEmpty()) return inserts;
        List<Item> result = new ArrayList<>();
        if (pos <= 1) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
            SequenceIterator it = target.iterate();
            while (it.hasNext()) result.add(it.next());
            return Sequence.of(result.toArray(Item[]::new));
        }
        SequenceIterator it = target.iterate();
        long idx = 1;
        boolean inserted = false;
        while (it.hasNext()) {
            if (idx == pos) {
                SequenceIterator insIt = inserts.iterate();
                while (insIt.hasNext()) result.add(insIt.next());
                inserted = true;
            }
            result.add(it.next());
            idx++;
        }
        if (!inserted) {
            SequenceIterator insIt = inserts.iterate();
            while (insIt.hasNext()) result.add(insIt.next());
        }
        return Sequence.of(result.toArray(Item[]::new));
    }

    private static long requireIntegerPosition(Sequence posSeq, String fnName) {
        if (posSeq == null || posSeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Position argument to " + fnName + " must be a single xs:integer");
        }
        Sequence atom = XdmCoercion.atomize(posSeq);
        if (atom.size() != 1) {
            throw new TypeError("XPTY0004", "Position argument to " + fnName + " must be a single xs:integer");
        }
        Item item = atom.head();
        if (item instanceof IntegerValue iv) {
            return iv.asLong();
        }
        if (item instanceof IntegerItem ii) {
            BigInteger bi = ii.asBigInteger();
            if (bi.signum() <= 0) return 0L;
            if (bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) return Long.MAX_VALUE;
            return bi.longValue();
        }
        if (item instanceof UntypedAtomic ua) {
            try {
                BigInteger bi = new BigInteger(ua.stringValue().trim());
                if (bi.signum() <= 0) return 0L;
                if (bi.compareTo(BigInteger.valueOf(Integer.MAX_VALUE)) > 0) return Long.MAX_VALUE;
                return bi.longValue();
            } catch (NumberFormatException e) {
                throw new DynamicError("FORG0001", "Invalid integer position in " + fnName + ": " + ua.stringValue(), e);
            }
        }
        throw new TypeError("XPTY0004", "Position argument to " + fnName + " must be xs:integer, got " + item.getClass().getSimpleName());
    }

    public static Sequence resolveUri(Sequence relSeq, Sequence baseSeq) {
        if (relSeq == null || relSeq.isEmpty()) return Sequence.empty();
        if (relSeq.size() > 1 || (baseSeq != null && baseSeq.size() > 1)) {
            throw new TypeError("XPTY0004", "fn:resolve-uri() arguments cannot contain more than one item");
        }
        String rel = relSeq.head().stringValue();
        try {
            URI r = new URI(rel);
            if (r.isAbsolute()) {
                return AnyUriValue.of(r.toString());
            }
            if (baseSeq == null || baseSeq.isEmpty()) {
                throw new DynamicError("FONS0005", "Base URI is not provided");
            }
            String base = baseSeq.head().stringValue();
            URI b = new URI(base);
            if (!b.isAbsolute() || b.getRawFragment() != null) {
                throw new DynamicError("FORG0002", "Base URI must be absolute and without fragment: " + base);
            }
            if (b.isOpaque() && !rel.isEmpty()) {
                throw new DynamicError("FORG0002", "Cannot resolve relative URI against non-hierarchical base URI: " + base);
            }
            if (rel.isEmpty()) {
                return AnyUriValue.of(b.toString());
            }
            return AnyUriValue.of(b.resolve(r).toString());
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FORG0002", "Invalid URI: " + rel, e);
        }
    }

    public static Sequence encodeForUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = requireStringOrUntyped(uriSeq);
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if ((cp >= 'a' && cp <= 'z') || (cp >= 'A' && cp <= 'Z') || (cp >= '0' && cp <= '9')
                    || cp == '-' || cp == '_' || cp == '.' || cp == '~') {
                sb.appendCodePoint(cp);
            } else {
                appendPercentEncoded(sb, s.substring(i, i + charCount));
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence iriToUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = requireStringOrUntyped(uriSeq);
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126 || cp == ' ' || cp == '<' || cp == '>' || cp == '"'
                    || cp == '{' || cp == '}' || cp == '|' || cp == '\\' || cp == '^' || cp == '`') {
                appendPercentEncoded(sb, s.substring(i, i + charCount));
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    public static Sequence escapeHtmlUri(Sequence uriSeq) {
        if (uriSeq == null || uriSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String s = requireStringOrUntyped(uriSeq);
        StringBuilder sb = new StringBuilder();
        int len = s.length();
        for (int i = 0; i < len; ) {
            int cp = s.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (cp < 32 || cp > 126) {
                appendPercentEncoded(sb, s.substring(i, i + charCount));
            } else {
                sb.appendCodePoint(cp);
            }
            i += charCount;
        }
        return StringValue.of(sb.toString());
    }

    private static void appendPercentEncoded(StringBuilder sb, String sub) {
        byte[] bytes = sub.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            int bVal = b & 0xFF;
            sb.append('%');
            sb.append(HEX_DIGITS.charAt((bVal >> 4) & 0xF));
            sb.append(HEX_DIGITS.charAt(bVal & 0xF));
        }
    }

    public static Sequence parseXml(Sequence arg) {
        if (arg == null || arg.isEmpty()) {
            return Sequence.empty();
        }
        if (arg.size() > 1) {
            throw new TypeError("XPTY0004", "fn:parse-xml() argument cannot contain more than one item");
        }
        String xml = requireStringOrUntyped(arg);
        try {
            Controller ctrl = Controller.current();
            NamePool pool = ctrl != null ? ctrl.namePool() : NamePool.getDefault();
            String baseUri = DocumentRuntime.currentBaseUri(ctrl);
            XmlSecurityPolicy policy = ctrl != null ? ctrl.xmlSecurityPolicy() : XmlSecurityPolicy.DEFAULT;
            XmlTreeLoader loader = new XmlTreeLoader(pool, policy);
            FlatNodeStore store = loader.load(new StringReader(xml), null, null, baseUri);
            return new NodeItem(store, 0);
        } catch (DynamicError e) {
            throw e;
        } catch (Exception e) {
            throw new DynamicError("FODC0006", "Invalid XML in fn:parse-xml(): " + e.getMessage(), e);
        }
    }

    public static Sequence codepointEqual(Sequence seq1, Sequence seq2) {
        String s1 = (seq1 != null && !seq1.isEmpty()) ? requireStringOrUntyped(seq1) : null;
        String s2 = (seq2 != null && !seq2.isEmpty()) ? requireStringOrUntyped(seq2) : null;
        if (s1 == null || s2 == null) {
            return Sequence.empty();
        }
        return BooleanValue.of(s1.equals(s2));
    }

    public static Sequence normalizeUnicode(Sequence strSeq, Sequence formSeq) {
        String form = "NFC";
        if (formSeq != null) {
            if (formSeq.size() != 1) {
                throw new TypeError("XPTY0004", "Normalization form argument to fn:normalize-unicode must be a single xs:string");
            }
            form = requireStringOrUntyped(formSeq).trim().toUpperCase(Locale.ROOT);
        }
        boolean fullyNormalized = "FULLY-NORMALIZED".equals(form);
        Normalizer.Form nForm = switch (form) {
            case "", "FULLY-NORMALIZED" -> null;
            case "NFC" -> Normalizer.Form.NFC;
            case "NFD" -> Normalizer.Form.NFD;
            case "NFKC" -> Normalizer.Form.NFKC;
            case "NFKD" -> Normalizer.Form.NFKD;
            default -> throw new DynamicError("FOCH0003", "Unsupported normalization form: " + form);
        };
        if (strSeq == null || strSeq.isEmpty()) {
            return StringValue.EMPTY;
        }
        String str = requireStringOrUntyped(strSeq);
        if (fullyNormalized) {
            return StringValue.of(UnicodeNormalizer.normalizeFullyNormalized(str));
        }
        if (nForm == null) {
            return StringValue.of(str);
        }
        return StringValue.of(Normalizer.normalize(str, nForm));
    }

    public static Sequence trace(Sequence value, Sequence label) {
        String lbl = label != null && !label.isEmpty() ? label.head().stringValue() : "";
        System.err.println("trace [" + lbl + "]: " + (value != null ? value.toString() : "()"));
        return value != null ? value : Sequence.empty();
    }

    public static Sequence collection() {
        return collection(StringValue.of(""));
    }

    public static Sequence collection(Sequence uriSeq) {
        Controller ctrl = Controller.current();
        Sequence uris = uriCollection(uriSeq);
        if (uris == null || uris.isEmpty()) {
            return Sequence.empty();
        }
        List<Item> docs = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        SequenceIterator it = uris.iterate();
        while (it.hasNext()) {
            Item item = it.next();
            String u = item.stringValue();
            if (u.contains("#")) {
                List<NodeItem> resolved = new ArrayList<>();
                DocumentUriHelper.appendResolvedDocumentNodes(ctrl, null, u, null, resolved, seenKeys);
                docs.addAll(resolved);
            } else {
                Sequence doc = DocumentRuntime.doc(ctrl, u, null);
                if (doc != null && !doc.isEmpty()) {
                    docs.add(doc.head());
                }
            }
        }
        return Sequence.of(docs.toArray(new Item[0]));
    }

    public static Sequence uriCollection() {
        return uriCollection(StringValue.of(""));
    }

    public static Sequence uriCollection(Sequence uriSeq) {
        if (uriSeq != null && uriSeq.size() > 1) {
            throw new TypeError("XPTY0004", "fn:uri-collection() argument cannot contain more than one item");
        }
        Controller ctrl = Controller.current();
        String uri = (uriSeq != null && !uriSeq.isEmpty()) ? requireStringOrUntyped(uriSeq) : "";
        URI parsedUri = null;
        if (!uri.isEmpty()) {
            try {
                parsedUri = new URI(uri);
            } catch (URISyntaxException e) {
                throw new DynamicError("FODC0004", "Invalid collection URI: " + uri, e);
            }
        }
        List<String> list = ctrl != null ? ctrl.getCollectionUris(uri) : null;
        if (list == null && parsedUri != null && ctrl != null) {
            String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
            if (baseUriStr != null && !baseUriStr.isEmpty()) {
                try {
                    URI base = new URI(baseUriStr);
                    if (base.isAbsolute() && !base.isOpaque()) {
                        String resolved = base.resolve(parsedUri).toString();
                        list = ctrl.getCollectionUris(resolved);
                    }
                } catch (Exception ignored) {}
            }
        }
        if (list != null) {
            List<Item> res = new ArrayList<>(list.size());
            for (String u : list) {
                res.add(AnyUriValue.of(u));
            }
            return Sequence.of(res.toArray(new Item[0]));
        }
        if (uri.contains("?select=") && (ctrl == null || ctrl.xmlSecurityPolicy().allowsExternalResource("file"))) {
            int qIdx = uri.indexOf("?select=");
            String basePart = uri.substring(0, qIdx);
            String selectPart = uri.substring(qIdx + 8);
            int ampIdx = selectPart.indexOf("&");
            if (ampIdx >= 0) {
                selectPart = selectPart.substring(0, ampIdx);
            }
            try {
                Path dirPath;
                if (basePart.isEmpty() || ".".equals(basePart)) {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr)).getParent();
                    } else {
                        dirPath = Paths.get(".");
                    }
                } else if (basePart.startsWith("file:")) {
                    dirPath = Paths.get(new URI(basePart));
                } else {
                    String baseUriStr = DocumentRuntime.currentBaseUri(ctrl);
                    if (baseUriStr != null && !baseUriStr.isEmpty()) {
                        dirPath = Paths.get(new URI(baseUriStr).resolve(basePart));
                    } else {
                        dirPath = Paths.get(basePart);
                    }
                }
                if (Files.isDirectory(dirPath)) {
                    List<Item> res = new ArrayList<>();
                    PathMatcher matcher = dirPath.getFileSystem().getPathMatcher("glob:" + selectPart);
                    try (var stream = Files.list(dirPath)) {
                        List<Path> matching = stream.filter(p -> matcher.matches(p.getFileName())).sorted().toList();
                        for (Path p : matching) {
                            res.add(AnyUriValue.of(p.toUri().toString()));
                        }
                    }
                    return Sequence.of(res.toArray(new Item[0]));
                }
            } catch (Exception ignored) {}
        }
        throw new DynamicError("FODC0002", "Unknown collection URI: " + uri);
    }

    public static Sequence transform(Sequence optionsSeq) {
        if (optionsSeq == null || optionsSeq.isEmpty()) {
            throw new TypeError("XPTY0004", "Options parameter for fn:transform cannot be empty");
        }
        Item opt = optionsSeq.head();
        Controller ctrl = Controller.current();
        CompilerServices services = ctrl != null ? ctrl.compilerServices() : CompilerServices.defaults();
        Controller.TransformBridge bridge = services.transformBridge();
        if (bridge == null) {
            throw new DynamicError("FOXT0001", "Transform bridge not configured");
        }
        return bridge.transform(ctrl, opt);
    }
}
